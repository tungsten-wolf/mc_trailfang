"""Verify the published per-run evidence and regenerate the aggregate tables using Python 3.10+."""
import argparse
import collections
import csv
import gzip
import hashlib
import io
import math
from pathlib import Path
import statistics as stats

HERE = Path(__file__).resolve().parent
VERSIONS = ("3.78.0", "3.79.0")
OLD, NEW = VERSIONS
JARS = {OLD: "65322a40c2522d37210f116f10f80dc9c8bab49ec45f50d5b41bc89b036950c8",
        NEW: "90a1fa0f6b67395fa083c3a7d934807fbb0216a7e39ec9668c8c9d4701d392a3"}


def check(condition, text):
    if not condition:
        raise ValueError(text)


def rows(root, name):
    path = root / name
    read = gzip.open if path.suffix == ".gz" else open
    with read(path, mode="rt", encoding="utf-8-sig", newline="") as stream:
        return list(csv.DictReader(stream))


def table(path, values, write):
    stream = io.StringIO(newline="")
    writer = csv.DictWriter(stream, fieldnames=values[0], lineterminator="\n")
    writer.writeheader()
    writer.writerows(values)
    if write:
        path.write_bytes(stream.getvalue().encode("utf8"))
    else:
        check(stream.getvalue() == path.read_text(encoding="utf8"), f"Wrong aggregate file {path.name}")


def grouped(records, *columns):
    result = collections.defaultdict(list)
    for record in records:
        result[tuple(record[c] for c in columns)].append(record)
    return result


def rounded(value):
    return f"{value:.3f}".rstrip("0").rstrip(".")


def aggregate(version, group, scene, data):
    def valid(key):
        return [float(r[key]) for r in data if float(r[key]) >= 0]

    def mean(key):
        a = valid(key)
        return rounded(stats.fmean(a)) if a else ""

    def positive(key):
        return sum(float(r[key]) > 0 for r in data)

    result = dict(version=version, group=group, scene=scene, n=len(data),
                  arrivals=positive("arrived"), meanArrival=mean("arrived"), teleported=positive("ports"),
                  meanFirstPort=mean("firstPort"), meanPortDistance=mean("portDistance"),
                  burnt=positive("burnTicks"), inLava=positive("lavaTicks"), fell=positive("fallTicks"),
                  bit=positive("bites"), meanFirstBite=mean("firstBite"), hit=positive("wolfHits"),
                  ownerHit=positive("ownerHits"), meanStalled=mean("blocked"))
    for name in ("ports unsafe bites wolfHits ownerHits lost jumps wolfDamage shots struck allyHits "
                 "breakSounds whines leaks helped self guard hazard blocked").split():
        result[name] = rounded(sum(float(r[name]) for r in data))
    return result


def differences(groups):
    # Same initial lane and run number. Mob aim and target changes remain stochastic.
    result = []
    regular = {"Live", "Followup"}
    battles = {"Skirmish", "Holdout", "Relief"}
    for group, scene in sorted({(g, s) for v, g, s in groups if g in regular | battles}):
        a, b = (sorted(groups[ver, group, scene], key=lambda row: int(row["run"])) for ver in VERSIONS)
        check([row["run"] for row in a] == [row["run"] for row in b], "Unpaired encounter")
        n = len(a)
        metrics = ["wolfHits", "wolfDamage", "ownerHits", "bites", "cleared"]
        aliases = {"ownerDead": "self", "mateDead": "leaks", "packBites": "shots"}
        if group in regular:
            metrics += ["shots", "struck"]
        else:
            metrics += ["ownerDead", "packBites"]
            if a[0]["mateHp"]:
                metrics += ["mateDead", "allyHits", "helped"]
        for metric in metrics:
            def value(row):
                if metric == "cleared":
                    return int(int(row["arrived"]) >= 0)
                return float(row[aliases.get(metric, metric)])

            diff = [value(y)-value(x) for x, y in zip(a, b)]
            delta = stats.fmean(diff)
            radius = 1.96 * stats.stdev(diff) / math.sqrt(n)
            result.append(dict(group=group, scene=scene, metric=metric, n=n,
                               before=rounded(sum(map(value, a))), after=rounded(sum(map(value, b))),
                               deltaPerRun=rounded(delta), approxLow=rounded(delta-radius),
                               approxHigh=rounded(delta+radius), fewer=sum(d < 0 for d in diff),
                               same=diff.count(0), more=sum(d > 0 for d in diff)))
    return result


def regression(duels):
    result = []
    for (ver, batch, scene), values in sorted(grouped(duels, "version", "batch", "scene").items()):
        record = dict(version=ver, batch=batch, scene=scene, n=len(values))
        for key in "ownerHits wolfHits bites ports direct sweep falls pushes pours lava burn burning".split():
            a = [int(r[key]) for r in values if r[key] != ""]
            record[key] = sum(a) if a else ""
        bucket = batch in ("bucket", "bucket-follow")
        record["roundsInLava"] = sum(int(r["lava"]) > 0 for r in values) if bucket else ""
        record["roundsBurning"] = sum(int(r["burning"]) > 0 for r in values) if bucket else ""
        times = [int(r["firstAfterTurn"]) for r in values if bucket and int(r["firstAfterTurn"]) >= 0]
        record["returned"] = len(times) if bucket else ""
        record["meanReturn"] = rounded(sum(times)/len(times)) if times else ""
        result.append(record)
    return result


def skirmishes(groups):
    report = []
    for (v, batch, scene), data in sorted(groups.items()):
        if batch not in ("Skirmish", "Holdout", "Relief"):
            continue
        def count(k):
            return sum(int(r[k]) for r in data)
        def hp(k):
            values = [float(r[k]) for r in data if r[k]]
            return rounded(stats.fmean(values)) if values else ""
        report.append(dict(version=v, batch=batch, scene=scene, n=len(data),
                           ownerHits=count("ownerHits"), ownerDead=count("self"), meanOwnerHp=hp("ownerHp"),
                           mateHits=count("allyHits"), mateDead=count("leaks"), meanMateHp=hp("mateHp"),
                           meanWolfDamage=hp("wolfDamage"), assisted=count("helped"),
                           lost=count("lost"), packBites=count("shots"),
                           cleared=sum(int(r["arrived"]) > 0 for r in data), enemyLeft=count("blocked")))
    return report


def owner_checks(duels):
    """Describe the four replications separately from the first runs, paired by row in each scene."""
    result = []
    for label, suites in (("zombies", ("again-mobs1", "again-mobs2", "again-mobs3")),
                          ("ward", ("again-ward",)), ("release", ("again-release",)),
                          ("human", ("again-human",))):
        def samples(version):
            return {(r["batch"], r["scene"], r["run"]): int(r["ownerHits"]) for r in duels
                    if r["version"] == version and r["batch"] in suites}
        a, b = samples(OLD), samples(NEW)
        check(a.keys() == b.keys() and len(a)*2 == sum(r["batch"] in suites for r in duels), "Unpaired duel")
        for scene in ["ALL", *sorted({k[1] for k in a})]:
            keys = [k for k in a if scene == "ALL" or k[1] == scene]
            d = [b[k] - a[k] for k in keys]
            delta = stats.fmean(d)
            width = 1.96 * stats.stdev(d) / math.sqrt(len(d))
            result.append(dict(suite=label, scene=scene, n=len(d),
                               before=sum(a[k] for k in keys), after=sum(b[k] for k in keys),
                               deltaPerRun=rounded(delta), approxLow=rounded(delta-width),
                               approxHigh=rounded(delta+width)))
    return result


def verify_files(root, trials, duels):
    seen = {(v, b): len(t) for (v, b), t in grouped(trials+duels, "version", "batch").items()}
    adventure = rows(root, "adventure.csv")
    for (v, b), t in grouped(adventure, "version", "batch").items():
        seen[v,b] = len({r["scene"] for r in t})
    for v in VERSIONS:
        check(len({r["scene"] for r in adventure if r["version"] == v}) == 21, f"Adventure {v}")
    servers = rows(root, "servers.csv")
    check(len(servers) == 87, "Missing Paper session")
    for entry in servers:
        v, b = entry["version"], entry["batch"]
        check(seen.pop((v,b),0) == int(entry["rows"]), f"Row count {v} {b}")
        check(entry["sha256"] == JARS[v] and entry["paper"] == "26.4-64-main@fa1a15d", "Build mismatch")
    check(not seen, "Unexpected data")
    specs = rows(root, "batches.csv")
    actual = {(r["version"], r["batch"], r["scene"], int(r["run"])) for r in trials}
    expected = {(v, s["set"], scene, int(s["offset"])+i)
                for v in VERSIONS for s in specs if not int(s["disabled"]) or v == NEW
                for scene in s["scenes"].split(",") for i in range(int(s["repeat"])*int(s["cycles"]))}
    check(len(actual) == len(trials) and actual == expected, "Missing or duplicate field run")
    batches = dict(body=32, mobs=48, ward=48, defense=48, bucket=168, strand=246, release=96, human=48)
    batches["bucket-follow"] = 72
    batches.update({"again-" + name: n for name, n in
                    dict(mobs1=120, mobs2=120, mobs3=120, ward=240, release=400, human=288).items()})
    check(len(duels) == 2 * sum(batches.values()), "Missing duel")
    for v in VERSIONS:
        runs = collections.Counter(r["batch"] for r in duels if r["version"] == v)
        check(runs == batches, f"Uneven duel samples {v} {runs}")
        for batch, n in batches.items():
            identifiers = {int(r["row"]) for r in duels if r["version"] == v and r["batch"] == batch}
            check(identifiers == set(range(n)), f"Missing or repeated duel {v} {batch}")
        bucket = [r for r in duels if r["version"] == v and r["batch"] == "bucket"]
        scenes = ["pour", "splash", "bluff", "sluice", "timed", "drybridge", "shelf"]
        check(collections.Counter(r["scene"] for r in bucket) == {scene: 24 for scene in scenes},
              "Incomplete bucket trials")
        follow = [r for r in duels if r["version"] == v and r["batch"] == "bucket-follow"]
        check(collections.Counter(r["scene"] for r in follow) == {scene: 24 for scene in scenes[:3]},
              "Incomplete follow bucket trials")
        for r in bucket + follow:
            check(int(r["firstAfterTurn"]) >= -1 and all(int(r[k]) >= 0 for k in
                  ("pours", "lava", "burn", "burning", "ports", "falls", "bites")), "Bad bucket record")
            if r["scene"] == "sluice":
                check(int(r["pours"]) == 8, "Inconsistent bridge setup")
            if r["scene"] in ("bluff", "drybridge"):
                check(not any(int(r[k]) for k in ("pours", "lava", "burn", "burning")), "Bad dry control")
        locations = (root.parent, root.parent.parent.parent / "releases")
        for directory in locations:
            f = directory / f"TrailFang-{v}.jar"
            if f.exists():
                check(hashlib.sha256(f.read_bytes()).hexdigest() == JARS[v], f"Jar mismatch {f}")
    reach = rows(root, "reach.csv")
    batches = {(r["version"], r["batch"]) for r in duels}
    check(len(reach) == len(batches) == 30 and {(r["version"], r["batch"]) for r in reach} == batches,
          "Missing bite ranges")
    for r in reach:
        check(int(r["bites"]) > 0 and 0 <= int(r["longerThanVanilla"]) <= int(r["bites"])
              and int(r["far"]) == 0, "Duel reach check failed")
    extras = rows(root, "duel-details.csv.gz")
    for v in VERSIONS:
        windows = [r for r in extras if r["version"] == v and r["metric"] == "windows"]
        check(collections.Counter(r["batch"] for r in windows) == {"release": 96, "again-release": 400},
              "Missing windows")
    return len(adventure), len(extras)


def heat_checks(groups):
    """Count all placements, then split ignition by whether damage already landed in the placement tick."""
    out = []
    for (version, group, scene), runs in sorted(groups.items()):
        if group not in ("Surge", "Sudden"):
            continue
        # ALL records are the only totals. The seven timing rows partition each Sudden scene.
        split = {"ALL": runs}
        if group == "Sudden":
            for tick in range(3, 10):
                split[str(tick)] = [r for r in runs if 3 + int(r["run"]) % 7 == tick]
        for tick, items in split.items():
            def active(key):
                return sum(int(r[key]) > 0 for r in items)

            instant = active("struck")
            burning = active("burnTicks")
            after = sum(int(r["burnTicks"]) > 0 and int(r["struck"]) == 0 for r in items)
            arrivals = [int(r["arrived"]) for r in items if int(r["arrived"]) > 0]
            out.append(dict(version=version, group=group, scene=scene, placedAt=tick, n=len(items),
                            overlap=active("hazard"), instant=instant, burnt=burning, burntWithInstant=burning-after,
                            withoutInstant=len(items)-instant, burntWithoutInstant=after, inLava=active("lavaTicks"),
                            maxLavaTicks=max(int(r["lavaTicks"]) for r in items), arrived=len(arrivals),
                            meanArrival=rounded(stats.fmean(arrivals)) if arrivals else "",
                            teleported=active("ports"), lost=active("lost")))
    return out


def verify_behavior(trials):
    """Invariants for the shipped measurements. Random mob trials have no hard win threshold."""
    for row in trials:
        r = {k: float(v) for k, v in row.items() if k not in ("scene", "version", "batch") and v != ""}
        s, batch = row["scene"], row["batch"]

        def require(ok):
            check(ok, f"Unexpected {row['version']} {batch} {s} run {row['run']}")

        require((r["ports"] == 0) == (r["firstPort"] < 0))
        if batch == "Sudden":
            require(r["guard"] == 1 and r["self"] in (0, 1) and r["shots"] >= 1)
            require(r["struck"] in (0, 1) and r["hazard"] in (0, 1))
        if batch == "Surge":
            if s in ("DRIFTING", "SPILL", "SPLASH", "FALLING", "UNDERFOOT"):
                require(r["shots"] > 0)
            if s in ("DRIFTING", "FOOTSTEP"):
                require(r["guard"] == 1 and r["self"] in (0, 1))
            if s == "UNDERFOOT":
                require(r["hazard"] == 1)
            require(r["struck"] in (0, 1) and r["hazard"] in (0, 1))
        if batch in ("Broken", "Change"):
            require(r["shots"] == 1)
        if batch == "Glide":
            require(r["shots"] > 0 and r["struck"] == 0 and r["helped"] == 0)
        if batch in ("Skirmish", "Holdout", "Relief"):
            require(0 <= r["ownerHp"] <= 20 and (r["ownerHp"] == 0) == (r["self"] == 1))
            require(r["self"] == (r["hazard"] > 0) and 0 <= r["hazard"] <= 180)
            if s in ("INJURED", "EXPOSED", "ARMORED") or s.startswith("MIX"):
                require(0 <= r["mateHp"] <= 40 and (r["mateHp"] == 0) == (r["leaks"] == 1))
            else:
                require("mateHp" not in r)
        if row["version"] != NEW:
            continue
        if batch == "Off":
            if s in ("WINGS", "PLAIN"):
                require(r["firstPort"] == 61)
            elif s == "WALL":
                require(r["ports"] == 0)
            elif s in ("UP", "TWO"):
                require(r["arrived"] < 0 and not r["jumps"])
            else:
                # A hit is not required: a moving wolf can miss the shot without a dodge order.
                require(r["shots"] == 1 and r["self"] == 0)
            continue
        if batch == "Sudden":
            require(not r["lost"] and not r["fallTicks"] and r["lavaTicks"] <= 12)
            if not r["struck"]:
                require(not r["burnTicks"] and not r["lavaTicks"])
        if batch == "Surge":
            require(not r["lost"] and not r["fallTicks"])
            # The probe can put liquid directly into a moving body after this tick's AI decision.
            # Keep all of those trials in the aggregates and test escape instead of immunity.
            if s in ("FOOTSTEP", "UNDERFOOT", "SPLASH", "TRICKLE") and (r["hazard"] or r["struck"]):
                require(r["lavaTicks"] <= 12 and (r["arrived"] > 0 or r["ports"] > 0))
                continue
        if batch in ("Heat", "Park", "Change", "Broken", "Surge"):
            require(not (r["fallTicks"] or r["burnTicks"] or r["lavaTicks"] or r["lost"]))
            if s in ("PIT", "CLOSED", "TOOWIDE", "HIGH"):
                require(r["arrived"] < 0 and r["jumps"] == 0 and not r["hazard"])
            else:
                require(r["arrived"] > 0 and not r["ports"])
        if batch in ("Wings", "More", "Glide", "Normal"):
            require(not r["unsafe"] and not r["lost"])
            if s in ("WINGS", "GLIDE", "HIGHGLIDE", "CRUISE", "DRIFT"):
                require(0 < r["firstPort"] <= 25)
            if s in ("SHELF", "EMBERS", "ICEPAD", "OVERHANG", "LEAVES", "ISLAND"):
                require(r["ports"] >= 1 and r["portDistance"] > 9)
            if s == "DROPTREE":
                require(r["helped"] == 1 and not r["fallTicks"])
            if s == "PLAIN":
                require(r["firstPort"] == 61)
            if s == "STALE":
                require(r["firstPort"] >= 50)
            if s in ("NOSPOT", "OPEN", "LONGOPEN", "CANCELLED", "INTACT", "SEAT", "LEASH", "DOOR",
                     "DETACHED", "BLOCKED", "SWITCH", "RESTGLIDE", "VOIDGLIDE"):
                require(r["ports"] == 0)
            if s == "CANCELLED":
                require(r["shots"] == 1 and not r["ownerHits"])
            if s in ("WALL", "WINGWALL", "PACKWALL", "NEARWALL", "GLASS", "SIEGED"):
                require(r["ownerHits"] > 0 and r["ports"] == 1 and r["arrived"] > 0)
            if s == "PACKWALL":
                require(r["helped"] == r["self"] == 1)
            if s == "UNLOADED":
                require(0 < r["shots"] < r["guard"] <= r["self"] <= r["firstPort"] <= r["arrived"])
            if s in ("RESTGLIDE", "VOIDGLIDE"):
                require(not r["self"])
        if batch == "Sound" or s.startswith(("COAT", "PLEA")):
            require(not r["leaks"])
            if s.endswith("FAR") or s in ("SHEARS", "CRACK", "PLEASNEAK"):
                require(not r["helped"] and not r["breakSounds"])
            elif s.startswith("COAT"):
                require(r["breakSounds"] == r["helped"] == r["arrived"] == 1)
            elif s.startswith("PLEA"):
                require(r["whines"] >= 1 and r["helped"] == 1)
        if batch in ("Pack", "Normal"):
            if s in ("TDANGER", "TBARE", "TORDER", "TABSORB", "TCOAT", "THEALTHY", "TSWAP"):
                require(r["guard"] == 1)
            if s in ("TALONE", "TPLATE", "TFRAY", "TFIT", "TARMED"):
                require(r["helped"] == 1)
            if s in ("TFIT", "TSWAP"):
                require(r["hazard"] + r["helped"] == 1 and r["guard"] + r["blocked"] == 1)
            if s == "TSELF":
                require(r["self"] == 1)
            if s in ("THELD", "TLOW"):
                require(r["helped"] == r["self"] == r["guard"] == 0)
        if batch in ("Aim", "Normal") and s in ("BURN", "BRINK", "MISS", "OVER", "COVER"):
            require(not (r["lavaTicks"] or r["burnTicks"] or r["fallTicks"] or r["struck"]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="Regenerate the summary files")
    parser.add_argument("--root", type=Path, default=HERE)
    args = parser.parse_args()
    root = args.root.resolve()
    trials = rows(root, "trials.csv.gz")
    duels = rows(root, "duels.csv.gz")
    adventure, extra = verify_files(root, trials, duels)
    verify_behavior(trials)
    for r in trials:
        r["group"] = "Live" if r["batch"].startswith("Live") else r["batch"]
    groups = grouped(trials, "version", "group", "scene")
    summary = [aggregate(*keys, items) for keys, items in sorted(groups.items())]
    table(root / "summary.csv", summary, args.write)
    table(root / "heat-checks.csv", heat_checks(groups), args.write)
    table(root / "encounters.csv", differences(groups), args.write)
    table(root / "regression.csv", regression(duels), args.write)
    table(root / "skirmish.csv", skirmishes(groups), args.write)
    table(root / "owner-checks.csv", owner_checks(duels), args.write)
    print(f"OK  {len(trials)} field runs, {len(duels)} duel rows, {adventure} adventure means, "
          f"{extra} supporting duel records, {len(summary)} field groups")


if __name__ == "__main__":
    main()
