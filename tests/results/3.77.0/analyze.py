"""Recalculate paired effects from the included counts. Python 3.10+, no network."""
from collections import Counter, defaultdict
import argparse
import csv
import math
from pathlib import Path
from statistics import mean, stdev

BASE = Path(__file__).resolve().parent
ITEM = {"meal", "snack", "shield"}
CORE = ("sword", "profiles", "original", "originalBot", "script", "bot", "parts", "partners", "life", "tracks", "gate", "grove", "realtime", "switch", "options", "replay", "transition", "terrain")
FIELDS = ("ownerHits wolfHits bites closeTicks out late open graceFree beforeContact repeats "
          "screen advance angle angles both exposed sameGoal stopped turns reversals overlaps pairs "
          "samples wolfDistance hitRounds noBite before during after beforeBites duringBites afterBites "
          "tries unreachable charged shieldUp shieldBlocks damage ownerSweeps wolfSweeps away survivors endTick ownerLoss wolfLoss botLoss limit falls burns webTicks belowTicks ports").split()


def read(name):
    with (BASE / (name+".csv")).open(encoding="ascii", newline="") as f:
        return list(csv.DictReader(f))


def value(row, metric):
    if metric == "noBite":
        return int(int(row["bites"]) == 0)
    if metric == "hitRounds":
        return int(int(row["ownerHits"]) > 0)
    if metric in ("ownerLoss", "wolfLoss", "botLoss", "limit"):
        return int(row["conceded"] == metric.removesuffix("Loss"))
    return float(row[metric])


def group(rows, field="arm"):
    arms = defaultdict(dict)
    for row in rows:
        arm = row[field]
        key = row["scene"], int(row["run"])
        if key in arms[arm]:
            raise ValueError(f"Repeated {arm} {key}")
        arms[arm][key] = row
    if len({frozenset(data) for data in arms.values()}) != 1:
        raise ValueError("Unpaired trials")
    return arms


def metrics(sample):
    for m in FIELDS:
        if sample.get(m) or m in ("hitRounds", "noBite") or "conceded" in sample and (m.endswith("Loss") or m == "limit"):
            yield m


def paired(arms, before, after, keys, metric):
    # Routes of one pattern share nuisance factors (e.g. knockback resistance).
    # Keep these together instead of treating every tick or wolf as an independent draw.
    old, new = arms[before], arms[after]
    a = [value(old[k], metric) for k in keys]
    b = [value(new[k], metric) for k in keys]
    diffs = [y-x for x, y in zip(a, b)]
    clusters = defaultdict(list)
    for k, d in zip(keys, diffs):
        clusters[k[1]].append(d)
    n = len(clusters)
    delta = mean(diffs)
    # Each trial has equal weight. A style may occur in only one or two of the
    # three routes for a pattern. Use the cluster residual sum in that case.
    if len(set(map(len, clusters.values()))) == 1:
        effects = [mean(d) for d in clusters.values()]
        spread = 1.96 * stdev(effects) / math.sqrt(n) if n >= 20 else None
    else:
        residual = [math.fsum(d) - len(d)*delta for d in clusters.values()]
        spread = 1.96 * math.sqrt(n/(n-1) * math.fsum(r*r for r in residual)) / len(keys) if n >= 20 else None
    def tidy(v):
        x = round(v, 6)
        return int(x) if int(x) == x else x
    return dict(metric=metric, pairs=len(keys), patterns=n, old=tidy(math.fsum(a)), new=tidy(math.fsum(b)),
                change=tidy(math.fsum(diffs)), pct=round(100*math.fsum(diffs)/math.fsum(a), 3) if math.fsum(a) else "",
                perTrial=round(delta, 6), low=round(delta-spread, 6) if spread is not None else "",
                high=round(delta+spread, 6) if spread is not None else "", lower=sum(d < 0 for d in diffs),
                equal=diffs.count(0), higher=sum(d > 0 for d in diffs))


def selections(arms, suite):
    keys = sorted(next(iter(arms.values())))
    for n in sorted(set(k[0][-1] for k in keys)):
        part = [k for k in keys if k[0][-1] == n]
        if suite != "switch":
            yield n, "all", part
        for scene in sorted(set(k[0] for k in part)):
            yield n, scene[:-1], [k for k in part if k[0] == scene]
        if suite == "switch":
            for kind in ("switch", "repeat"):
                yield n, kind, [k for k in part if next(iter(arms.values()))[k]["batch"] == kind]
        items = [k for k in part if k[0][:-1] in ITEM]
        if items:
            yield n, "item", items
        if suite in ("causes", "script", "original", "previous"):
            yield n, "other", [k for k in part if k[0][:-1] not in ITEM | {"sprint"}]
        if n == "3" and suite in ("bot", "originalBot", "life", "partners", "profiles", "gate", "grove", "tracks"):
            samples = next(iter(arms.values()))
            for code, name in (("1", "PUSH"), ("2", "CLEAR"), ("3", "DART")):
                selected = [k for k in part if samples[k]["style"] in (code, name)]
                if selected:
                    yield n, name, selected
        if suite == "profiles":
            for reaction in ("quick", "slow"):
                selected = [k for k in part if k[0][:-1].endswith("-" + reaction)]
                if selected:
                    yield n, reaction, selected
        if n == "3" and suite in ("script", "bot"):
            cases = next(iter(arms.values()))
            for batch in sorted({cases[k]["batch"] for k in part}):
                yield n, batch, [k for k in part if cases[k]["batch"] == batch]
            if suite == "script":
                yield n, "withoutSprint", [k for k in part if k[0] != "sprint3"]
            else:
                yield n, "withoutPush", [k for k in part if cases[k]["style"] not in ("1", "PUSH")]
        if n == "3" and suite == "script":
            for rem in range(3):
                yield n, "mod3_" + str(rem), [k for k in part if k[1] % 3 == rem]
            for resistance in (0, 1):
                yield n, "resist" + str(resistance), [k for k in part if (k[1] % 4 < 2) == resistance]


def comparisons(suite):
    if suite in ("original", "originalBot", "sword"):
        return [("v75", "old"), ("v75", "new"), ("old", "new")]
    if suite == "causes":
        return [("v75", "old"), ("v75", "compat"), ("compat", "off"), ("off", "old"), ("off", "keep"),
                ("rear", "old"), ("off", "rear"), ("keep", "old"), ("old", "free"),
                ("old", "nofilter"), ("keep", "nofilter"), ("free", "nofilter")]
    if suite == "switch":
        return [("old", "disabled"), ("disabled", "new"), ("old", "new")]
    if suite in ("parts", "partners"):
        return [("old", "anchor"), ("anchor", "steps"), ("anchor", "flank"),
                ("steps", "new"), ("flank", "new"), ("old", "new")]
    if suite == "options":
        return [(k, "curves") for k in ("forecasts", "straight", "fixed", "oldintent")]
    return [("old", "new")]


def summary(suite, rows):
    arms = group(rows, "batch" if suite == "options" else "arm")
    for before, after in comparisons(suite):
        if before not in arms or after not in arms:
            if suite == "options":
                continue
            raise ValueError("Missing arm in " + suite)
        for n, scope, keys in selections(arms, suite):
            if not keys:
                continue
            selected = ["ownerHits", "wolfHits"]
            if suite in ("terrain", "sword") or scope in ("all", "item", "repeat", "switch", "sprint", "PUSH", "CLEAR", "DART", "quick", "slow"):
                selected = list(metrics(arms[before][keys[0]]))
            for field in selected:
                stats = paired(arms, before, after, keys, field)
                yield dict(suite=suite, wolves=n, scope=scope, baseline=before, candidate=after, **stats)


def history():
    cases = read("history")
    for suite in ("previous", "previousBot", "previousTrack"):
        rows = [r for r in cases if r["suite"] == suite]
        counts = []
        for row in rows:
            for arm in ("v375", "compat", "old-curve", "curve", "linear", "current"):
                counts.append(dict(arm=arm, scene=row["scene"], run=row["run"], ownerHits=row[arm]))
        arms = group(counts)
        for before, after in (("v375", "curve"), ("compat", "old-curve"), ("old-curve", "curve"),
                              ("linear", "curve"), ("current", "curve")):
            for n, scope, keys in selections(arms, suite):
                stats = paired(arms, before, after, keys, "ownerHits")
                yield dict(suite=suite, wolves=n, scope=scope, baseline=before, candidate=after, **stats)


MATCHES = (("script", "sizes", "sizes3"), ("bot", "counts", "counts3"),
           ("gate", "gateMulti", "gateThree"), ("grove", "groveMulti", "groveThree"),
           ("tracks", "tracks", ""))


def sizes():
    """One set of starts, all four pack sizes. Secondary analysis, reuses existing controls."""
    more = read("matched")
    for suite, batch, extra in MATCHES:
        if not (BASE / (suite+".csv")).is_file():
            continue
        rows = [r for r in read(suite) if r["batch"].startswith(batch)]
        rows.extend(r for r in more if r["batch"] == extra)
        if {r["scene"][-1] for r in rows} != set("1234"):
            continue
        arms = group(rows)
        starts = {}
        for arm, cases in arms.items():
            for (s, i), row in cases.items():
                key = s[:-1], i
                if starts.setdefault(key, row.get("style", "")) != row.get("style", ""):
                    raise ValueError("Changed bot style")
        if set(arms) != {"old", "new"} or len(starts)*4 != len(arms["old"]):
            raise ValueError("Missing matched pack sizes")
        for n in "1234":
            keys = [(s+n, i) for s, i in sorted(starts)]
            for metric in ("ownerHits", "wolfHits", "hitRounds", "repeats", "closeTicks", "bites", "reversals", "overlaps"):
                stats = paired(arms, "old", "new", keys, metric)
                yield dict(suite="matched-"+suite, wolves=n, scope="all", baseline="old", candidate="new", **stats)
        if suite in ("script", "bot"):
            keys = [(s+"3", i) for s, i in sorted(starts)]
            for metric in ("blade", "beyond", "cooling", "noCover", "windows", "replies", "delay"):
                stats = paired(arms, "old", "new", keys, metric)
                yield dict(suite="matched-"+suite, wolves="3", scope="all", baseline="old", candidate="new", **stats)
        for arm in ("old", "new"):
            by_size = {n: {(s, i): arms[arm][s+n, i] for s, i in starts} for n in "1234"}
            for a, b in (("1", "3"), ("2", "3"), ("3", "4")):
                stats = paired(by_size, a, b, sorted(starts), "ownerHits")
                yield dict(suite="count-"+suite, wolves=a+"-"+b, scope="all", baseline=arm+a, candidate=arm+b, **stats)


def reused(rows, cohort, variant, bot_batch):
    """A variant on exactly the main starts. Never add the reused rows to primary totals."""
    for suite, prefix in (("script", "main"), ("bot", "bot")):
        extra = [r for r in rows if r["batch"].startswith(bot_batch) == (prefix == "bot")]
        if not extra or not (BASE / (suite+".csv")).is_file():
            continue
        keys = {(r["scene"], r["run"]) for r in extra}
        data = [r for r in read(suite) if r["batch"].startswith(prefix) and (r["scene"], r["run"]) in keys]
        if not data:
            continue
        data.extend(extra)
        arms = group(data)
        if set(arms) != {"old", variant, "new"}:
            raise ValueError("Missing " + cohort + " arm in " + suite)
        for key in arms[variant]:
            if arms[variant][key].get("style", "") != arms["old"][key].get("style", ""):
                raise ValueError("Different opponent styles")
        for before, after in (("old", variant), (variant, "new")):
            for n, scope, keys in selections(arms, suite):
                if scope not in ("all", "item", "sprint", "PUSH", "CLEAR", "DART"):
                    continue
                for field in ("ownerHits", "wolfHits", "bites", "repeats", "away", "closeTicks", "overlaps", "reversals",
                              "both", "open", "exposed", "hitRounds", "noBite"):
                    stats = paired(arms, before, after, keys, field)
                    yield dict(suite=cohort+"-"+suite, wolves=n, scope=scope, baseline=before, candidate=after, **stats)


def exclude_warnings(counts):
    """A sensitivity check, leaving the original rows in the primary comparison."""
    audit_rows = read("audit")
    for suite in ("bot", "life", "partners"):
        skip = {r["batch"] for r in audit_rows if r["suite"] == suite and r["arm"] in ("old", "new")
                and int(r["rosterWarnings"])}
        if not skip or not counts[suite]:
            continue
        rows = [r for r in read(suite) if r["batch"] not in skip and r["arm"] in ("old", "new")
                and r["scene"].endswith("3")]
        if not rows:
            continue
        arms = group(rows)
        for metric in ("ownerHits", "wolfHits", "hitRounds", "bites"):
            result = paired(arms, "old", "new", sorted(arms["old"]), metric)
            yield dict(suite=suite, wolves="3", scope="withoutWarnings", baseline="old", candidate="new", **result)


def check_sword(rows):
    """A direct attack and a sweep are both real events, with different denominators."""
    for r in rows:
        tries = int(r["tries"])
        hits, swept = int(r["ownerHits"]), int(r["ownerSweeps"])
        up, blocks = int(r["shieldUp"]), int(r["shieldBlocks"])
        damage = float(r["damage"])
        if not (0 <= swept <= hits and 0 <= int(r["wolfSweeps"]) <= int(r["wolfHits"])
                and 0 <= blocks <= up <= tries and hits - swept + blocks <= tries
                and 0 <= int(r["charged"]) <= tries and int(r["unreachable"]) >= 0
                and (r["scene"] == "shield3" or up == 0)
                and math.isfinite(damage) and damage >= 0 and (damage > 0) == (hits > 0)
                and sum(int(r[k]) for k in ("before", "during", "after")) == hits):
            raise ValueError("Invalid sword result " + str((r["arm"], r["scene"], r["run"])))


def timings():
    from statistics import median
    rows = read("timings")
    for arm in ("old", "new"):
        cases = [(r["scene"], r["run"]) for r in read("realtime") if r["arm"] == arm]
        data = [r for r in rows if r["arm"] == arm]
        expected = [(s, i, t) for s, i in cases for t in range(180)]
        if [(r["scene"], r["run"], int(r["tick"])) for r in data] != expected:
            raise ValueError("Missing real-time tick samples")
        for skip in (0, 180):
            times = sorted(int(r["micros"])/1000 for r in data[skip:])
            p95 = times[math.ceil(.95*len(times))-1]
            print("Whole-server tick ms", arm, "skip", skip, "n", len(times),
                  "median", round(median(times), 3), "p95", p95, "over 50", sum(t > 50 for t in times))


def validate_replay():
    """The illustrative replay is not an additional source of aggregate trials."""
    trials = {(r["scene"], r["run"], r["arm"]): r for r in read("replay")}
    paths, last = {}, {}
    for r in read("positions"):
        case = r["scene"], r["run"], r["arm"]
        tick = int(r["tick"])
        position = r["ownerX"], r["ownerZ"]
        sample = case[:2] + (tick,)
        if position != paths.setdefault(sample, position):
            raise ValueError("Replay actors do not share the same owner path")
        old = last.get(case, (-1, 0, 0))
        hits, bites = int(r["ownerHits"]), int(r["bites"])
        if tick != old[0]+1 or hits < old[1] or bites < old[2]:
            raise ValueError("Out-of-order replay or non-monotone event counts")
        last[case] = tick, hits, bites
    if last != {k: (180, int(v["ownerHits"]), int(v["bites"])) for k, v in trials.items()}:
        raise ValueError("Replay and per-fight data disagree")


def transfers(rows):
    for r in rows:
        count = int(r["ports"])
        if not count:
            if r.get("trace"):
                raise ValueError("Trace without an event")
            continue
        if r["suite"] not in ("terrain", "trench", "returning") or r["scene"] != "ridge3":
            raise ValueError("Unexpected teleport")
        events = r["trace"].split("|")
        if len(events) != count:
            raise ValueError("Missing trench return event")
        for event in events:
            fields = event.split("/")
            if (len(fields) != 7 or fields[4] != "true" or "Ward." in fields[-1]
                    or not fields[-1].startswith("Landing.transfer>Companion.recall")):
                raise ValueError("Review the teleport origin")


def audit():
    counts = Counter()
    versions, batches = {}, set()
    for row in read("audit"):
        key = row["batch"], row["arm"]
        if key in batches or int(row["trials"]) <= 0:
            raise ValueError("Repeated or empty batch")
        batches.add(key)
        version = row["arm"], row["version"]
        signature = row["sha256"]
        if (len(signature) != 64 or any(c not in "0123456789abcdef" for c in signature)
                or versions.setdefault(version, signature) != signature):
            raise ValueError("Mixed JARs within one arm")
        if row["far"] not in ("", "0"):
            raise ValueError("An out-of-range bite must be investigated")
        counts[row["suite"]] += int(row["trials"])
    for names, version in ((("new", "disabled"), "3.77.0"), (("old", "compat", "off"), "3.76.0"),
                           (("v75",), "3.75.0")):
        actual = {digest for (arm, v), digest in versions.items() if arm in names}
        if len(actual) > 1 or any(v != version for arm, v in versions if arm in names):
            raise ValueError("Mixed release hashes or incorrect game version for " + version)
    if counts["replay"]:
        validate_replay()
    for name in ("trench", "returning"):
        if not counts[name]:
            continue
        trials = read(name)
        if len(trials) != counts[name] or {r["startSeed"] for r in trials} != {"7808"}:
            raise ValueError("Missing fixed-start trench records")
        transfers(trials)
        for arm, cases in group(trials).items():
            print(name, "start 7808", arm, len(cases), "recalls",
                  sum(int(r["ports"]) for r in cases.values()))
    probes_present = {"body", "defense", "ward", "mobs", "range", "support", "spar", "backstep", "intent"} & set(counts)
    if probes_present:
        probes = read("probes")
        if {r["suite"] for r in probes} != probes_present or any(int(r["ports"]) for r in probes):
            raise ValueError("Missing probes or an unexpected teleport")
        for k in probes_present:
            if counts[k] != sum(r["suite"] == k for r in probes):
                raise ValueError("Incomplete " + k)
        if "backstep" in probes_present:
            for arm in ("old", "wide", "flank", "new"):
                runs = [r for r in probes if r["suite"] == "backstep" and r["arm"] == arm]
                if not runs:
                    raise ValueError("Missing backstep measurements")
                print("step3", arm, len(runs), "hits", sum(int(r["ownerHits"]) for r in runs),
                      "hurt", sum(int(r["ownerHits"]) > 0 for r in runs), "bites", sum(int(r["bites"]) for r in runs),
                      "direction", round(mean(float(r["away"]) for r in runs), 4))
    return counts


def pack_effects(counts):
    """Same-start version differences for each pack size, compared with the solo change."""
    def compare(label, arms, first, second, sizes="3"):
        starts = {k for k in arms[first] if k[0].endswith("1")}
        if not starts:
            return
        for size in sizes:
            if not any(s.endswith(size) for s, _ in arms[first]):
                continue
            delta = {"1": {}, size: {}}
            for s, run in starts:
                key = s[:-1], run
                for n in delta:
                    full = key[0] + n, run
                    change = int(arms[second][full]["ownerHits"]) - int(arms[first][full]["ownerHits"])
                    delta[n][key] = {"ownerHits": change}
            scopes = {"all": sorted(delta["1"])}
            if any(k[0] == "sprint" for k in scopes["all"]):
                for key in scopes["all"]:
                    name = "sprint" if key[0] == "sprint" else "item" if key[0] in ITEM else "other"
                    scopes.setdefault(name, []).append(key)
            for scope, keys in scopes.items():
                r = paired(delta, "1", size, keys, "ownerHits")
                yield dict(suite=label, baseline=first, candidate=second, wolves=size, scope=scope,
                           pairs=r["pairs"], patterns=r["patterns"], soloChange=r["old"], packChange=r["new"],
                           extra=r["change"], perTrial=r["perTrial"], low=r["low"], high=r["high"])
    if any(counts[x] for x in ("causes", "original", "originalBot")):
        rows = read("history")
        for suite in ("previous", "previousBot", "previousTrack"):
            data = [dict(arm=arm, scene=r["scene"], run=r["run"], ownerHits=r[arm])
                    for r in rows if r["suite"] == suite for arm in ("v375", "old-curve", "linear", "curve")]
            arms = group(data)
            for first in ("v375", "old-curve", "linear"):
                yield from compare(suite, arms, first, "curve")
    for suite in ("original", "originalBot"):
        if counts[suite]:
            arms = group(read(suite))
            for before, after in comparisons(suite):
                yield from compare(suite, arms, before, after)
    if counts["matched"]:
        extra = read("matched")
        for suite, prefix, third in MATCHES:
            if not counts[suite]:
                continue
            data = [r for r in read(suite) if r["batch"].startswith(prefix)]
            data.extend(r for r in extra if r["batch"] == third)
            if {r["scene"][-1] for r in data} == set("1234"):
                yield from compare("matched-" + suite, group(data), "old", "new", "234")


def publish(name, data, write):
    if not data:
        return
    if write:
        with (BASE / (name+".csv")).open("w", encoding="ascii", newline="") as f:
            writer = csv.DictWriter(f, list(data[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(data)
    elif (BASE / (name+".csv")).is_file():
        if [{k: str(v) for k, v in r.items()} for r in data] != read(name):
            raise ValueError("Published " + name + " and per-trial data disagree")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="Regenerate summary.csv")
    args = parser.parse_args()
    counts = audit()
    results = list(history()) if any(counts[x] for x in ("causes", "original", "originalBot")) else []
    for suite in ("causes", *CORE):
        if not counts[suite]:
            continue
        rows = read(suite)
        if counts[suite] != len(rows):
            raise ValueError("Check " + suite)
        transfers(rows)
        if suite == "sword":
            check_sword(rows)
        results.extend(summary(suite, rows))
    for cohort, variant, prefix in (("approach", "wide", "wideBot"), ("sameJar", "disabled", "offBot")):
        if counts[cohort]:
            rows = read(cohort)
            if len(rows) != counts[cohort] or any(int(r["ports"]) for r in rows):
                raise ValueError("Check " + cohort)
            results.extend(reused(rows, cohort, variant, prefix))
    if counts["matched"]:
        rows = read("matched")
        if len(rows) != counts["matched"] or any(int(r["ports"]) for r in rows):
            raise ValueError("Check matched sizes")
        results.extend(sizes())
    results.extend(exclude_warnings(counts))
    if counts["realtime"]:
        timings()
    if counts["events"]:
        rows = read("events")
        if counts["events"] != len(rows):
            raise ValueError("Incomplete decision counters")
        for key in ("rear", "beforeBite", "rearRange", "rearSquare", "rearReady", "wait", "side",
                    "waitRange", "waitSquare", "waitReady"):
            print(key, sum(int(r[key]) for r in rows))
    if not results:
        print("Counters verified. No complete paired comparison selected.")
        return
    publish("summary", results, args.write)
    publish("size_effect", list(pack_effects(counts)), args.write)
    for r in results:
        if r["metric"] != "ownerHits" or r["scope"] != "all" or r["wolves"] != "3":
            continue
        bounds = f' [{r["low"]}, {r["high"]}]' if r["low"] != "" else ""
        relative = f' {r["pct"]}%' if r["pct"] != "" else ""
        print(r["suite"], r["baseline"], r["candidate"], r["pairs"], r["old"], "->", r["new"],
              f'{relative}  per trial {r["perTrial"]}{bounds}')


if __name__ == "__main__":
    main()
