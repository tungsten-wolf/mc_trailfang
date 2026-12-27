"""Verify completed compare_pack.py jobs and export counters without player or server data."""
import argparse
from collections import defaultdict
import csv
from pathlib import Path

from compare_pack import CONTROL_SUITES, ROOT, checked_log, check_returns, digest, jobs, normalized, release

# The only position samples exported are from scripted, synthetic "replay" trials.
# The field names for the wolves and the bot's total walked distance would otherwise collide.
MOTION = {"walked": "wolfDistance"}
PAIRS = ("sword", "returning", "trench", "profiles", "original", "originalBot", "script", "bot", "gate", "grove", "tracks", "life", "realtime", "replay", "switch", "causes", "parts", "partners", "transition", "matched", "terrain")
EXPECTED = {"backstep": 100, "spar": 1, "support": 1, "ward": 160, "intent": 50, "defense": 96, "body": 48,
            "range": 42, "mobs": 24}


def read(file):
    with file.open(encoding="ascii", newline="") as f:
        return list(csv.DictReader(f))


def write(target, rows):
    columns = list(dict.fromkeys(k for r in rows for k in r))
    with target.open("w", encoding="ascii", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=columns, lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def require(value, context):
    if not value:
        raise ValueError(context)


def trial_rows(dest, suite, flags):
    rows = read(dest / "results.csv")
    require(rows, dest)
    check_returns(dest, flags, rows)
    if suite in EXPECTED:
        require(len(rows) == EXPECTED[suite], (dest, len(rows)))
        if suite == "backstep":
            require([(r["scene"], int(r["run"])) for r in rows] == [("step3", i) for i in range(1, 101)], dest)
        return rows
    parts = flags.split()
    def option(key):
        return parts[parts.index(key)+1]
    size = option("--pack-sizes")
    if "--scenes" in parts:
        names = option("--scenes").split(",")
    else:
        paths = ("recorded",) if "--recorded" in parts else (option("--course"),) if "--course" in parts else (
            "orbit", "switchback", "recover")
        names = [p+n for p in paths for n in size]
    offset, repeat = int(option("--offset")), int(option("--repeat"))
    expected = {(s, i) for s in names for i in range(offset+1, offset+repeat+1)}
    actual = {(r["scene"], int(r["run"])) for r in rows}
    require(expected == actual and len(rows) == len(actual), (dest, "missing or duplicate cases"))
    samples = 221 if "--human" in parts else 181
    for option_name, filename in [("--pack-audit", "coverage"), ("--pack-motion", "footwork"),
                                  ("--pack-events", "events"), ("--pack-exposure", "exposure"),
                                  ("--server-sword", "sword")]:
        if option_name not in parts and not (filename == "coverage" and "--pack-motion" in parts):
            continue
        extra = read(dest / (filename+".csv"))
        for row, stats in zip(rows, extra, strict=True):
            if filename == "footwork":
                stats = {MOTION.get(k, k): v for k, v in stats.items()}
            require(all(row[k] == stats[k] for k in row.keys() & stats.keys()), (dest, filename, row["scene"]))
            row.update(stats)
    if suite == "profiles":
        label = option("--track-profile")
        style, reaction = label.split("-")
        log = (dest / "server.log").read_text(encoding="utf8", errors="replace")
        tag = "DUELCHECK profile "
        entries = [s.split(tag, 1)[1].split(",") for s in log.splitlines() if tag in s]
        for row, (scene, run, variant, delay) in zip(rows, entries, strict=True):
            require((scene, run, variant) == (row["scene"], row["run"], label)
                    and int(delay) in ((6, 7) if reaction == "quick" else (8, 9))
                    and row["style"] == {"push": "1", "clear": "2", "dart": "3"}[style], dest)
            row["scene"] = label + scene[-1]
            row["observedDelay"] = delay
    if suite == "returning":
        log = (dest / "server.log").read_text(encoding="utf8", errors="replace")
        tag = "DUELCHECK homecheck "
        entries = [s.split(tag, 1)[1].split(",") for s in log.splitlines() if tag in s]
        for row, parts in zip(rows, entries, strict=True):
            scene, run, during, after, stranded, back, near = parts
            require((scene, run) == (row["scene"], row["run"]) and int(during)+int(after) == int(row["ports"])
                    and 0 <= int(near) <= int(back) <= int(stranded) <= int(scene[-1]), dest)
            row.update(portsDuring=during, portsAfter=after, stranded=stranded, back=back, nearOwner=near)
    if suite in ("terrain", "trench", "returning"):
        for row, stats in zip(rows, read(dest / "terrain.csv"), strict=True):
            require((row["scene"], row["run"]) == (stats["scene"], stats["run"]), dest)
            row.update(stats)
    for r in rows:
        num = lambda k: int(r[k])
        if "near" in r:
            require(num("ticks") == samples and num("open") + num("centered") == num("near") == num("closeTicks")
                    and num("out") <= num("open") and num("late") + num("timeToBite") == num("graceFree")
                    and num("graceFree") <= num("near")
                    and sum(num(phase) for phase in ("before", "during", "after")) == num("ownerHits")
                    and sum(num(k+"Bites") for k in ("before", "during", "after")) == num("bites"),
                    (dest, r["scene"], r["run"], "coverage"))
        if "samples" in r:
            n = int(r["scene"][-1])
            require(num("samples") <= n*(samples-1) and num("pairs") <= n*(n-1)//2*samples
                    and num("reversals") <= num("turns") <= num("samples")
                    and num("overlaps") <= num("pairs") and num("both") <= num("angles") <= num("near"),
                    (dest, r["scene"], r["run"], "motion"))
        if suite == "sword":
            require(0 <= num("charged") <= num("tries") and num("unreachable") >= 0
                    and 0 <= num("shieldBlocks") <= num("shieldUp") <= num("tries")
                    and 0 <= num("ownerSweeps") <= num("ownerHits") and 0 <= num("wolfSweeps") <= num("wolfHits")
                    and num("shieldBlocks") + num("ownerHits") - num("ownerSweeps") <= num("tries")
                    and (num("ownerHits") > 0) == (float(r["damage"]) > 0)
                    and (r["scene"].startswith("shield") or num("shieldUp") == 0), (dest, "sword", r))
        if "blade" in r:
            require(num("noCover") <= num("beyond") and num("beyond") + num("cooling") <= num("blade")
                    and num("replies") <= num("windows") and num("delay") <= 18*num("replies")
                    and (num("firstSample") == -1) == (num("firstBite") == -1)
                    and abs(num("firstSample") - num("firstBite")) <= 1, (dest, "exposure", r))
            require(num("landed") == num("bites") and (num("intervals") == 0 or num("shortest") >= 18)
                    and float(r["farthest"]) <= 1.90001 and float(r["maxAngle"]) <= 40.00001
                    and float(r["maxPowerChange"]) <= 1e-6 and float(r["maxYChange"]) <= 1e-6,
                    (dest, "bite rules", r))
        if "rear" in r:
            for key in ("rear", "wait"):
                require(num(key+"Ready") <= num(key+"Square") <= num(key+"Range") <= num(key), (dest, key))
    return rows


def positions(dest, arm, trials):
    grouped = defaultdict(list)
    for line in (dest / "server.log").read_text(encoding="utf8", errors="replace").splitlines():
        if "DUELCHECK escort " not in line:
            continue
        row = line.split("DUELCHECK escort ", 1)[1].split()
        grouped[tuple(row[:3])].append(row)
    data = []
    for result in trials:
        for i in range(181):
            key = result["scene"], result["run"], str(i)
            group = grouped[key]
            require(len(group) == 3 and all(r[3] == "owner" and r[6] == "foe" and r[9] == "wolf"
                    and r[4:9] == group[0][4:9] and r[-4:] == group[0][-4:] for r in group), (dest, key))
            r = group[0]
            frame = dict(arm=arm, scene=key[0], run=key[1], tick=i, ownerX=r[4], ownerZ=r[5], foeX=r[7],
                         foeZ=r[8], ownerHits=r[-3], bites=r[-1])
            for j, wolf in enumerate(group, 1):
                frame[f"w{j}X"], frame[f"w{j}Z"] = wolf[10:12]
            if i == 180:
                require((r[-3], r[-1]) == (result["ownerHits"], result["bites"]), key)
            data.append(frame)
    return data


def previous():
    """One owner-hit count per published 3.76 arm and case. Never add these to new trials."""
    data = ROOT / "tests/results/3.76.0"
    for suite, name in (("previous", ""), ("previousBot", "bot-"), ("previousTrack", "track-")):
        fields = ["v375", "compat", "old-current", "old-curve", "current", "linear", "curve"]
        prior = {}
        for model in fields:
            for row in read(data / (name + model + ".csv")):
                key = row["scene"], row["run"]
                case = prior.setdefault(key, dict(suite=suite, scene=key[0], run=key[1]))
                require(model not in case, (suite, key))
                case[model] = row["ownerHits"]
        for row in prior.values():
            require(all(m in row for m in fields), (suite, row["scene"], row["run"]))
            yield row


def collect(root, controls, out, groups=None, diagnostic=None):
    out.mkdir(parents=True, exist_ok=True)
    tables, matched = defaultdict(list), {}
    optional = {suite for suite, batch, arm, _ in jobs()
                if suite in ("tracks", "profiles") and (root / (arm + "-" + batch)).exists()}
    if groups:
        require(groups <= {name for job in jobs() for name in job[:2]}, "Unknown suite or batch name")
    for suite, batch, arm, flags in jobs():
        if groups and groups.isdisjoint((suite, batch)):
            continue
        if suite in CONTROL_SUITES and not controls:
            require(not groups, f"{suite} requires --controls")
            continue
        # An optional suite can be omitted, but a missing batch of an otherwise
        # present suite is not a successful full export.
        if suite in ("tracks", "profiles") and not groups and suite not in optional:
            continue
        base = diagnostic if diagnostic and suite in CONTROL_SUITES else root
        dest = base / (arm + "-" + batch)
        jar, version = release(arm, controls)
        signature = (dest / "ok").read_text(encoding="ascii").strip()
        used = (dest / "args").read_text(encoding="ascii")
        used = normalized(used)
        require(signature == digest(jar) and used == flags, (dest, "stale jar or arguments"))
        bites, far, extended = checked_log(dest, version, flags)
        rows = trial_rows(dest, suite, flags)
        log = (dest / "server.log").read_text(encoding="utf8", errors="replace")
        warnings = [line for line in log.splitlines() if " WARN]: [TrailFang]" in line]
        saves = sum("Unable to save wolf locations" in line for line in warnings)
        if len(warnings) != saves:
            raise ValueError(f"Check other TrailFang warnings in {dest}")
        tables["audit"].append(dict(suite=suite, batch=batch, arm=arm, version=version, trials=len(rows),
                                    bites=bites, far=far, beyondVanilla=extended, rosterWarnings=saves, sha256=signature, options=flags))
        if suite == "realtime":
            ticks = read(dest / "timings.csv")
            expected = [(r["scene"], int(r["run"]), i) for r in rows for i in range(180)]
            actual = [(x["scene"], int(x["run"]), int(x["tick"])) for x in ticks]
            require(actual == expected and all(int(x["micros"]) > 0 for x in ticks), dest)
            tables["timings"].extend(dict(arm=arm, **x) for x in ticks)
        if suite == "replay":
            tables["positions"].extend(positions(dest, arm, rows))
        if suite in PAIRS:
            cases = [(r["scene"], r["run"], r.get("style"), r.get("observedDelay")) for r in rows]
            require(cases == matched.setdefault(batch, cases), (dest, "pairing or opponent style"))
        table = "probes" if suite in EXPECTED else suite
        for r in rows:
            tables[table].append(dict(suite=suite, batch=batch, arm=arm, **r))
    if "positions" in tables:
        paths = defaultdict(dict)
        for frame in tables["positions"]:
            key = frame["scene"], frame["run"], frame["tick"]
            paths[key][frame["arm"]] = frame["ownerX"], frame["ownerZ"]
        require(all(set(r) == {"old", "new"} and r["old"] == r["new"] for r in paths.values()),
                "The replay requires identical owner positions")
    if tables.keys() & {"causes", "original", "originalBot"}:
        tables["history"] = list(previous())
    for key, prefix in (("original", ""), ("originalBot", "bot-")):
        if key not in tables:
            continue
        reference = read(ROOT / "tests/results/3.76.0" / (prefix + "curve.csv"))
        expected = [(r["scene"], r["run"], r.get("style")) for r in reference]
        for arm in ("v75", "old", "new"):
            trials = [(r["scene"], r["run"], r.get("style")) for r in tables[key] if r["arm"] == arm]
            selected = set(trials)
            order = [x for x in expected if x in selected] if groups else expected
            require(trials == order, (key, arm, "original case order or opponent changed"))
    for name, rows in tables.items():
        write(out / (name + ".csv"), rows)
        print(name, len(rows))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("runs", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--controls", type=Path)
    parser.add_argument("--only", help="Comma-separated suites or batch names")
    parser.add_argument("--diagnostic", type=Path, help="If control runs used a separate directory")
    args = parser.parse_args()
    collect(args.runs, args.controls, args.out, set(args.only.split(",")) if args.only else None, args.diagnostic)
