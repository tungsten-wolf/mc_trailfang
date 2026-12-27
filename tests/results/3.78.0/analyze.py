"""Read the packaged measurements or import a clean compare_turns.py run. Python 3.11+."""
from collections import Counter, defaultdict
import argparse
import csv
import gzip
import io
import math
from pathlib import Path
import statistics
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent.parent
DUEL = ROOT / "tests/paper/duel"
if (DUEL / "compare_turns.py").is_file():
    sys.path.insert(0, str(DUEL))
    import compare_turns as suite
else:
    suite = None  # The standalone measurements archive includes all inputs for reanalysis.

TAPES = "guard intent state proximity cover steering waiting ownerHurt packHurt bitesDone".split()
BREAKS = set("BR")
SHIELDS = set("shield release block bait".split())
BOT = {"1": "push", "2": "clear", "3": "dart"}
COMPARISONS = [("old", "new"), ("v75", "new"), ("v75", "old"),
               ("noshield", "new"), ("norush", "new"), ("old", "off"),
               ("old", "norush"), ("old", "noshield"),
               ("off", "cut"), ("cut", "new"), ("off", "new")]
LIMITS = "farthest maxAngle maxPowerChange maxYChange".split()


def require(ok, *what):
    if not ok:
        raise ValueError(" ".join(map(str, what)))


def read(path):
    opener = gzip.open if path.suffix == ".gz" else open
    with opener(path, "rt", encoding="ascii", newline="") as stream:
        return list(csv.DictReader(stream))


def encoded(rows, compress=False):
    names = dict.fromkeys(key for row in rows for key in row)
    out = io.StringIO(newline="")
    writer = csv.DictWriter(out, names, lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)
    value = out.getvalue().encode("ascii")
    return gzip.compress(value, compresslevel=6, mtime=0) if compress else value


def trajectories(dest, rows, batch):
    """Extract positions only from synthetic replay trials. Units are 1/1000 block."""
    series = []
    game = -1
    with (dest/"server.log").open(encoding="utf8", errors="replace") as log:
        for line in log:
            if "DUELCHECK frame " not in line:
                continue
            a = line.partition("DUELCHECK frame ")[2].strip().split(",")
            if a[1] == "0":
                game += 1
            require(0 <= game < len(rows) and len(a) == 24, batch, game, "frame width")
            row = rows[game]
            sample = dict(batch=batch, scene=a[0], run=row["run"], tick=a[1],
                          guard=a[2], state=a[4], hits=a[9], hurt=a[10], bites=a[11])
            for actor, index in zip(("owner", "foe", "wolf1", "wolf2", "wolf3"), (5, 7, 12, 16, 20)):
                sample[actor+"X"] = int(a[index])
                sample[actor+"Z"] = int(a[index+1])
            series.append(sample)
    return series


def check_frames(records, samples):
    cursor = iter(samples)
    openings = {}
    for row in records:
        if row["suite"] not in {"replay", "watch"}:
            continue
        key = [row[k] for k in ("batch", "scene", "run")]
        hits = hurt = bites = 0
        for j in range(int(row["ticks"])):
            sample = next(cursor, {})
            require([sample.get(k) for k in ("batch", "scene", "run")] == key and int(sample["tick"]) == j,
                    key, j, "missing or reordered sample")
            hits += int(row["ownerHurt"][j])
            hurt += int(row["packHurt"][j])
            bites += int(row["bitesDone"][j])
            require((hits, hurt, bites) == tuple(int(sample[k]) for k in ("hits", "hurt", "bites"))
                    and sample["guard"] == row["guard"][j] and sample["state"] == row["state"][j],
                    key, j, "replay does not match scored trial")
            coords = tuple(int(sample[actor+axis]) for actor in ("owner", "foe", "wolf1", "wolf2", "wolf3")
                           for axis in "XZ")
            if not j:
                start = (row["scene"], row["run"])
                require(openings.setdefault(start, coords) == coords, key, "different starting position")
    require(next(cursor, None) is None, "extra frames")


def collect(work, jobs):
    records, logs, times, paths = [], [], [], []
    for group, batch, arm, args in jobs:
        dest = work / batch
        signature = suite.digest(suite.release(arm))
        require((dest/"ok").read_text().strip() == signature, batch, "jar changed")
        require(suite.normalized((dest/"args").read_text()) == args, batch, "arguments")
        rows, audit = suite.verify(dest, arm, args)
        logs.append(dict(suite=group, batch=batch, arm=arm, sha256=signature, cases=len(rows),
                         landed=audit[0], far=audit[1], outsideVanilla=audit[2], args=args))
        tables = []
        if "--windows" in args:
            tables.extend(["windows", "coverage", "footwork"])
        if "--pack-exposure" in args:
            tables.append("exposure")
        if "--server-sword" in args:
            tables.append("sword")
        if "--course" in args and args.split("--course ")[1].split()[0] in ("ridge", "embers", "silk"):
            tables.append("terrain")
        for table in tables:
            for row, obs in zip(rows, read(dest / (table+".csv")), strict=True):
                if table == "footwork":
                    obs["wolfWalked"] = obs.pop("walked")
                for key, value in obs.items():
                    require(key not in row or value == row[key], batch, table, key)
                    row[key] = value
        if "--trace" in args:
            require(group in {"replay", "watch"} and "--recorded" not in args, "Only export synthetic games")
            paths.extend(trajectories(dest, rows, batch))
        if "--realtime" in args:
            ticks = read(dest/"timings.csv")
            require(len(ticks) == len(rows)*180, batch, "timings")
            times.extend(dict(batch=batch, arm=arm, **item) for item in ticks)
        for index, row in enumerate(rows):
            records.append(dict(suite=group, batch=batch, arm=arm, trial=index, **row))
    return records, logs, times, paths


def count(seq):
    return sum(map(int, seq))


def drops(route, run):
    if route == "shield":
        return 67 + run % 16
    if route in {"release", "bait"}:
        return 13 + run % 17
    if route == "block":
        return 30 + run % 24
    return None


def metrics(row):
    """All retreat and after-drop rates have the entire matched set as denominator."""
    s = row["scene"]
    run = int(row["run"])
    owner, dogs, bites = (row[n] for n in TAPES[-3:])
    guard, state, proximity = (row[n] for n in ("guard", "state", "proximity"))
    n = int(row["ticks"])
    key = (row["batch"], s, run)
    require(n in (181, 221) and all(len(row[q]) == n for q in TAPES), key, "incomplete trial")
    for tape, alphabet in (("guard", "BUN"), ("state", "SOWBRTP"), ("proximity", "CNMF"),
                           ("intent", "NASL"), ("cover", "01234567")):
        require(not set(row[tape]) - set(alphabet), key, tape, set(row[tape]))
    size = int(s[-1])
    for tape in ("steering", "waiting"):
        require(all(ch in "01234"[:size+1] for ch in row[tape]), key, "impossible pack count")
    require(all(x == "C" or y == "0" for x, y in zip(proximity, row["cover"])), key, "cover outside close range")
    for seq, attr in ((owner, "ownerHits"), (dogs, "wolfHits"), (bites, "bites")):
        require(count(seq) == int(row[attr]), key, attr)
    require(proximity.count("C") == int(row["closeTicks"]), key, "range")
    if row.get("landed"):
        require(int(row["landed"]) == count(bites), key, "strike count")
        require(not int(row["intervals"]) or int(row["shortest"]) >= 18, key, "bite interval")
        require(float(row["farthest"]) <= 1.900001 and float(row["maxAngle"]) <= 40.00001
                and max(float(row["maxPowerChange"]), float(row["maxYChange"])) < 1e-6, key, "bite bounds")
        require(0 <= int(row["replies"]) <= int(row["windows"]), key, "replies")
    data = dict(n=1, zero=count(owner) == 0)
    for k in ("ownerHits wolfHits bites survivors closeTicks beforeContact repeats ward angle advance screen "
              "samples stopped turns reversals pairs overlaps both exposed noCover blade beyond cooling "
              "windows replies delay ports shieldBlocks shieldUp tries ownerSweeps wolfSweeps "
              "falls burns webTicks belowTicks").split():
        if row.get(k):
            data[k] = int(row[k])
    for k in ("damage", "wolfWalked"):
        if row.get(k):
            data[k] = float(row[k])
    if s[:-1] != "bait":
        require("P" not in state, key, "unexpected waiting state")
    if s[:-1] in SHIELDS:
        # t0 is the first non-blocking sample following a real period of blocking.
        planned = drops(s[:-1], run)
        i = guard.rfind("B") + 1
        require(0 < i <= planned and i+60 <= n and guard.count("B") == i - guard.index("B"),
                key, "blocking interval", i, planned)
        if s[:-1] == "bait":
            waiting = i + 2 + run % 5
            require(state.startswith("P"*waiting) and "P" not in state[waiting:] and not count(owner[:waiting]),
                    key, "patient entry")
        if s[:-1] != "block":
            require(i == planned and count(owner[i:]) == int(row["after"]), key, "programmed release")
        # Simultaneous events are not evidence that a bite came first.
        first = next((j for j, val in enumerate(bites) if val != "0"), n)
        # Keep unhit trials in the denominator and give every start the
        # same 60 ticks, even when the observed release was earlier.
        safe = next((j for j, x in enumerate(owner[i:i+60]) if x != "0"), 60)
        moves = zip(row["intent"][i:i+20], row["steering"][i:i+20])
        data.update(safeTicks60=safe, safeAll60=safe == 60,
                    advanceGap20=sum(plan == "A" and steer == "0" for plan, steer in moves),
                    drop5NoPriorBite=count(owner[i:min(i+5, first+1)]),
                    drop20NoPriorBite=count(owner[i:min(i+20, first+1)]),
                    shieldTrials=1, earlier=i < planned, beforeDrop=count(owner[:i]), post=count(owner[i:]),
                    dropZero=count(owner[i:i+20]) == 0, postZero=count(owner[i:]) == 0,
                    mid=count(owner[i+20:i+60]), late=count(owner[i+60:]),
                    postTicks=n-i, earlyWolf=count(dogs[i:i+20]), postWolf=count(dogs[i:]),
                    earlyBites=count(bites[i:i+20]), postBites=count(bites[i:]),
                    earlyClose=proximity[i:i+20].count("C"), earlyWard=count(row["steering"][i:i+20]),
                    wardAtDrop=row["steering"][i] != "0",
                    wardAll20="0" not in row["steering"][i:i+20],
                    wardAny20=20-row["steering"][i:i+20].count("0"),
                    earlyGaps=sum(proximity[j] == "C" and int(row["cover"][j]) < 4 for j in range(i, i+20)),
                    lateClose=proximity[i+60:].count("C"), lateZero=count(owner[i+60:]) == 0,
                    earlyAdvance=row["intent"][i:i+20].count("A"))
        # Classify on the hit sample, without claiming that proximity alone
        # would have allowed a bite to precede the attacker's swing.
        if row["suite"] == "counts":
            data.update(hitOutside=0, hitCooling=0, hitReady=0, hitFarOwner=0)
            for j in range(i, i+20):
                frame = int(row["cover"][j])
                if proximity[j] != "C":
                    label = "hitFarOwner"
                elif not frame & 2:
                    label = "hitOutside"
                else:
                    label = "hitReady" if frame & 1 else "hitCooling"
                data[label] += int(owner[j])
        for width in (5, 10, 20, 40, 60):
            data["drop"+str(width)] = count(owner[i:i+width])
        require(data["drop20"]+data["mid"]+data["late"] == data["post"], key)
        if "hitCooling" in data:
            require(sum(data[k] for k in ("hitOutside", "hitCooling", "hitReady", "hitFarOwner")) == data["drop20"],
                    key, "bite readiness at hit")
    elif row["suite"] != "tracks":
        require("B" not in guard, key, "unexpected shield")
    if s[:-1] == "feint" or row.get("style") == "3":
        # The bot can decide to step back on the very hit which triggered it.
        # Include that tick in the opening; returns start on the next active step.
        retreat = next((j for j, ch in enumerate(state) if ch in BREAKS), n)
        entries, out = [], False
        for j, ch in enumerate(state):
            if ch in BREAKS:
                out = True
            elif out and ch in "OW":
                entries.append(j)
                out = False
        if s[:-1] == "feint":
            require(entries == [24+run%9+13+run%10, 88+run%11+13+run%8], key, "scheduled returns")
        back = entries[0] if entries else n
        # A decision to come back may be made far outside melee range.
        # Record the first close approach after it as a separate physical marker.
        contact = proximity.find("C", back)
        if contact < 0:
            contact = n
        # Union of all 20-tick intervals: a hit is counted only once.
        ticks = {j for i in entries for j in range(i, min(n, i+20))}
        data.update(returnTrials=1, retreated=retreat < n, returned=bool(entries), entries=len(entries),
                    opening=count(owner[:retreat+1]), afterBreak=count(owner[retreat+1:]),
                    afterReturn=count(owner[back:]), return20=sum(int(owner[j]) for j in ticks),
                    returnedNear=contact < n, nearAfterReturn=proximity[back:].count("C"),
                    nearReturn20=count(owner[contact:contact+20]), nearObserved20=min(20, n-contact),
                    returnTicks=len(ticks), returnWolf=sum(int(dogs[j]) for j in ticks),
                    returnBites=sum(int(bites[j]) for j in ticks),
                    returnClose=sum(proximity[j] == "C" for j in ticks),
                    returnWard=sum(row["steering"][j] != "0" for j in ticks), first60=count(owner[:60]),
                    lateFight=count(owner[60:]))
        if s[:-1] == "feint":
            data.update(returnOne=count(owner[entries[0]:entries[0]+20]),
                        returnTwo=count(owner[entries[1]:entries[1]+20]))
    return data


def slices(row):
    """Subgroups overlap. Never add 'all' to any subgroup."""
    scenario = row["scene"]
    group = row["suite"]
    yield "all"
    if group in ("size", "dogs", "movement", "general", "mix", "terrain", "dart", "exact", "switch", "restore", "tracks", "watch", "replay",
                  "confirm", "confirmBot", "counts", "split"):
        yield scenario if group != "tracks" else row["batch"].partition("-")[2]
    if group == "confirmBot" and scenario != "block3":
        yield "unshielded"
    if group in ("size", "dogs", "counts"):
        yield "wolves" + scenario[-1]
    if group in ("mix", "block", "terrain", "passage"):
        yield BOT[row["style"]]
    if group in ("shield", "feint", "release", "mirror", "bait"):
        run = int(row["run"])
        yield "resist40" if (run % 4 < 2) != (group == "mirror") else "resist0"
        if group in {"release", "bait"}:
            yield ["stay", "cross", "back", "forward"][(run//17) % 4]
        if group != "feint":
            yield "retaliate" if run % 3 == 0 else "ownerOnly"


def paired(values):
    """Mean paired change per 100 games with a normal 95% interval clustered by start.
    The same start number can appear on multiple paths or at several pack sizes."""
    total = sum(d for _, d in values)
    m = total / len(values)
    clusters = defaultdict(float)
    for run, diff in values:
        clusters[run] += diff - m
    n = len(clusters)
    se = math.sqrt(n / (n - 1) * sum(v*v for v in clusters.values())) / len(values) if n > 1 else 0
    return (n, *(f"{v * 100:.3f}" for v in (m, m-1.96*se, m+1.96*se)))


def analyze(records):
    comparisons = defaultdict(lambda: defaultdict(dict))
    physical = defaultdict(list)
    for row in records:
        if not row.get("ownerHurt"):
            continue
        suite_id, arm, batch = row["suite"], row["arm"], row["batch"]
        key = (batch.partition("-")[2], row["scene"], int(row["run"]))
        data = metrics(row)
        data["style"] = int(row.get("style") or 0)
        for label in slices(row):
            members = comparisons[suite_id, label][arm]
            require(key not in members, "duplicate", suite_id, label, key)
            members[key] = data
        if row.get("landed"):
            physical[suite_id, arm].append(row)
    totals, effects = [], []
    for (group, label), by_arm in sorted(comparisons.items()):
        for arm, games in sorted(by_arm.items()):
            stat = Counter()
            for data in games.values():
                stat.update(data)
            del stat["style"]
            for name in ("damage", "wolfWalked"):
                if name in stat:
                    stat[name] = round(stat[name], 5)
            for name, top, bottom in (("overlapPct", "overlaps", "pairs"), ("reversePct", "reversals", "turns"),
                                      ("replyPct", "replies", "windows"), ("replyTicks", "delay", "replies")):
                if stat[bottom]:
                    stat[name] = round(stat[top] / stat[bottom] * (100 if name.endswith("Pct") else 1), 4)
            totals.append(dict(suite=group, selection=label, arm=arm, **stat))
        for before, after in COMPARISONS:
            if before not in by_arm or after not in by_arm:
                continue
            a, b = by_arm[before], by_arm[after]
            keys = sorted(a.keys() & b.keys())
            require(len(keys) == min(len(a), len(b)) and all(a[k]["style"] == b[k]["style"] for k in keys),
                    group, label, before, after, "unpaired path or bot")
            metrics_to_report = ["ownerHits", "wolfHits", "bites", "zero", "beforeContact", "repeats"]
            if label == "all":
                metrics_to_report += ["blade", "noCover", "beyond", "exposed", "survivors"]
            if "post" in a[keys[0]] and all("post" in a[k] for k in keys):
                metrics_to_report += ["post", "drop5", "drop10", "drop20", "drop40", "drop60", "mid", "late",
                                      "drop5NoPriorBite", "drop20NoPriorBite",
                                      "postWolf", "earlyWolf", "beforeDrop", "postZero", "dropZero", "lateZero",
                                      "wardAtDrop", "wardAll20", "wardAny20", "earlyClose", "lateClose", "earlyGaps",
                                      "safeTicks60", "safeAll60", "earlyAdvance", "advanceGap20",
                                      "hitOutside", "hitCooling", "hitReady", "hitFarOwner"]
            if "opening" in a[keys[0]] and all("opening" in a[k] for k in keys):
                metrics_to_report += ["opening", "afterBreak", "returned", "afterReturn", "return20",
                                      "returnWolf", "returnOne", "returnTwo", "returnWard", "returnClose",
                                      "returnBites", "first60", "lateFight", "returnedNear", "nearAfterReturn",
                                      "nearReturn20", "nearObserved20"]
            for metric in metrics_to_report:
                if metric not in a[keys[0]]:
                    continue
                diffs = [(k[-1], b[k][metric]-a[k][metric]) for k in keys]
                x, y = (sum(v[k][metric] for k in keys) for v in (a, b))
                groups, delta, lo, hi = paired(diffs)
                effects.append(dict(suite=group, selection=label, baseline=before, candidate=after, metric=metric,
                                    pairs=len(keys), starts=groups, baseTotal=x, testTotal=y,
                                    changePct=f"{100*(y/x-1):.3f}" if x else "",
                                    per100=delta, low95=lo, high95=hi, fewer=sum(v < 0 for _, v in diffs),
                                    same=sum(v == 0 for _, v in diffs), more=sum(v > 0 for _, v in diffs)))
    bodies = []
    for (group, arm), games in sorted(physical.items()):
        sums = {k: sum(int(r[k]) for r in games) for k in "landed intervals pushes ports samples turns reversals pairs overlaps".split()}
        limits = {k: max(float(r[k]) for r in games) for k in LIMITS}
        short = min((int(r["shortest"]) for r in games if int(r["intervals"])), default="")
        bodies.append(dict(suite=group, arm=arm, n=len(games), **sums, shortest=short, **limits))
    return totals, effects, bodies


def phases(records):
    """Ten-tick bins. Keep simultaneous returns separate only on the timed two-pass path."""
    bins = defaultdict(Counter)
    for r in records:
        scene, group = r["scene"], r["suite"]
        if group not in ("shield", "release", "block", "exact", "feint", "dart", "mirror", "bait"):
            continue
        state, shield = r["state"], r["guard"]
        if group == "exact" and scene != "shield3":
            continue
        if "B" in shield:
            starts = [("down", shield.rfind("B")+1)]
        else:
            head = []
            out = False
            for j, ch in enumerate(state):
                if ch in BREAKS:
                    out = True
                elif out and ch in "OW":
                    out = False
                    head.append(j)
            starts = [("return"+str(j+1), t) for j, t in enumerate(head[:2 if group == "feint" else 1])]
        for label, t in starts:
            for offset in range(-20, len(state)-t if label == "down" else 50, 10):
                a, b = max(0, t+offset), min(len(state), t+offset+10)
                if b <= a:
                    continue
                sl = slice(a, b)
                values = dict(matches=1, observations=b-a, close=r["proximity"][sl].count("C"),
                              ownerHits=count(r["ownerHurt"][sl]), wolfHits=count(r["packHurt"][sl]),
                              bites=count(r["bitesDone"][sl]), ward=count(r["steering"][sl]),
                              anyWard=b-a-r["steering"][sl].count("0"),
                              centered=sum(int(x) >= 4 for x in r["cover"][sl]),
                              waiting=count(r["waiting"][sl]), advance=r["intent"][sl].count("A"))
                bins[group, "all", r["arm"], label, offset].update(values)
                if group in {"shield", "release", "feint", "exact", "mirror", "bait"}:
                    part = "resist40" if (int(r["run"]) % 4 < 2) != (group == "mirror") else "resist0"
                    bins[group, part, r["arm"], label, offset].update(values)
    return [dict(suite=g, selection=part, arm=arm, event=e, start=step, endExclusive=step+10, **v)
            for (g, part, arm, e, step), v in sorted(bins.items())]


def resistance_comparison(records):
    """Compare the same 300 positions at both resistance values and across JARs."""
    arms = defaultdict(dict)
    for r in records:
        batch = r["batch"].partition("-")[2]
        if batch not in {"mirror", "shield0"} or r["arm"] not in {"v75", "old", "new"}:
            continue
        start = int(r["run"])
        high = (start % 4 < 2) != (batch == "mirror")
        require((start, high) not in arms[r["arm"]], batch, "duplicate")
        arms[r["arm"]][start, high] = metrics(r)
    results = []
    for old, new in COMPARISONS:
        if not (old in arms and new in arms):
            continue
        common = set(arms[old]) & set(arms[new])
        starts = sorted(t for t, high in common if high and (t, False) in common)
        if not starts:
            continue
        require(starts == list(range(15001, 15301)), "incomplete crossover")
        for metric in ("drop5", "drop10", "drop20", "mid", "late", "post", "postZero",
                       "ownerHits", "wolfHits", "postWolf", "bites", "earlyClose", "lateClose", "earlyGaps",
                       "safeTicks60", "safeAll60"):
            row = dict(baseline=old, candidate=new, metric=metric, starts=len(starts))
            differences = []
            for high, suffix in ((False, "0"), (True, "40")):
                a, b = [[arms[arm][i, high][metric] for i in starts] for arm in (old, new)]
                d = [v-u for u, v in zip(a, b)]
                differences.append(d)
                row["base"+suffix], row["test"+suffix] = sum(a), sum(b)
                _, row["per100_"+suffix], row["low95_"+suffix], row["high95_"+suffix] = paired(list(zip(starts, d)))
            contrast = [hi-lo for lo, hi in zip(*differences)]
            _, row["interaction"], row["low95"], row["high95"] = paired(list(zip(starts, contrast)))
            results.append(row)
    return results


def raw_summary(records, times):
    checks, groups = [], defaultdict(list)
    for r in records:
        if not r.get("ownerHurt"):
            groups[r["suite"], r["arm"], r["scene"]].append(r)
    for (group, arm, scene), rows in sorted(groups.items()):
        line = dict(suite=group, arm=arm, scene=scene, n=len(rows))
        for field in ("ownerHits wolfHits bites hitsBeforeBite seated ports checks held empty home awayTicks "
                      "advance screen leave neutral active blocked swings").split():
            if rows[0].get(field):
                if field in ("seated", "home"):
                    observed = [int(r[field]) for r in rows if int(r[field]) >= 0]
                    line[field+"Count"] = len(observed)
                    if observed:
                        line[field+"Mean"] = round(statistics.mean(observed), 2)
                else:
                    line[field] = sum(int(r[field]) for r in rows)
        for field in ("first", "firstBite", "endTick", "farthest"):
            if rows[0].get(field):
                observed = [float(r[field]) for r in rows if float(r[field]) >= 0]
                line[field+"Count"] = len(observed)
                if observed:
                    line[field+"Mean"] = round(statistics.mean(observed), 3)
        if rows[0].get("conceded"):
            require(all(r["conceded"] in {"owner", "wolf", "bot", "limit"} and r["style"] == "DART" for r in rows),
                    group, arm, scene, "unrecognized match result or style")
            for outcome in ("owner", "wolf", "bot", "limit"):
                line["stop"+outcome.capitalize()] = sum(r["conceded"] == outcome for r in rows)
        checks.append(line)
    for arm in sorted({r["arm"] for r in times}):
        values = sorted(int(r["micros"]) for r in times if r["arm"] == arm)
        n = len(values)
        checks.append(dict(suite="clock", arm=arm, scene="all", n=n, medianUs=statistics.median(values),
                           p95Us=values[math.ceil(.95*n)-1], p99Us=values[math.ceil(.99*n)-1],
                           maxUs=max(values), over50ms=sum(t > 50000 for t in values)))
    return checks


def strides(paths):
    """Step lengths for actual wolves in the replay. Include shoves and idle steps."""
    groups = defaultdict(list)
    for sample in paths:
        positions = [(int(sample[f"wolf{i}X"]), int(sample[f"wolf{i}Z"])) for i in range(1, 4)]
        if int(sample["tick"]):
            for (x, z), (a, b) in zip(positions, previous, strict=True):
                groups[sample["batch"]].append(math.hypot(x-a, z-b)/1000)
        previous = positions  # check_frames has verified every tick, including each start.
    stats = []
    for name, values in sorted(groups.items()):
        data = sorted(values)
        n = len(data)
        stats.append(dict(batch=name, steps=n, mean=round(statistics.mean(data), 5),
                          median=round(statistics.median(data), 5),
                          p95=round(data[math.ceil(.95*n)-1], 5), p99=round(data[math.ceil(.99*n)-1], 5),
                          maximum=round(data[-1], 5), overOne=sum(x > 1 for x in data)))
    return stats


def check_starts(logs, records):
    """Validate the full scene × start grid even for an arm without a comparison."""
    actual = defaultdict(set)
    for row in records:
        if not row.get("ownerHurt") and row["suite"] != "bout":
            continue
        batch = row["batch"]
        key = (row["scene"], int(row["run"]))
        require(key not in actual[batch], batch, "duplicate start", key)
        actual[batch].add(key)
    for entry in logs:
        args = entry["args"].split()
        if "--escort" not in args:
            continue
        batch = entry["batch"]

        def arg(name):
            return args[args.index(name)+1]

        if "--scenes" in args:
            names = set(arg("--scenes").split(","))
        else:
            if "--recorded" in args:
                routes = ["recorded"]
            elif "--course" in args:
                routes = [arg("--course")]
            else:
                routes = ["orbit", "recover", "switchback"]
            names = {route+size for route in routes for size in arg("--pack-sizes")}
        start, length = int(arg("--offset"))+1, int(arg("--repeat"))
        expected = {(name, run) for name in names for run in range(start, start+length)}
        require(expected == actual[batch], batch, "unexpected scene or starting number")


def check_timings(records, times):
    # There are 181 combat samples at t=0..180. At t=180 the final result
    # is logged before the tick ends, leaving 180 completed tick durations.
    expected = [(r["batch"], r["arm"], r["scene"], r["run"], j)
                for r in records if r["suite"] == "clock" for j in range(180)]
    observed = [(r["batch"], r["arm"], r["scene"], r["run"], int(r["tick"])) for r in times]
    require(observed == expected and all(int(v["micros"]) >= 0 for v in times), "timing samples")


def ground_checks(rows):
    expected = {(arm, kind, seed) for arm in ("old", "new") for seed in range(6)
                for kind in "human dash rescue fort rim magma gap".split()}
    totals = defaultdict(Counter)
    for r in rows:
        a, k, seed = r["arm"], r["kind"], int(r["seed"])
        key = (a, k, seed)
        require(key in expected and r["scene"] == "new"+k+str(seed) and r["wolves"] == "3", key, "combat trial")
        require(int(r["ports"]) == 0, key, "unexpected transfer")
        expected.remove(key)
        stats = totals[k, a]
        stats.update(n=1, hits=int(r["hits1"])+int(r["hits2"]), sweeps=int(r["sweeps1"])+int(r["sweeps2"]),
                     bites=int(r["bites1"])+int(r["bites2"]), burns=int(r["burns"]), falls=int(r["falls"]))
    require(not expected, "incomplete combat checks")
    return [dict(kind=k, arm=a, **totals[k, a]) for k, a in sorted(totals)]


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--collect", type=Path, help="Import the output of compare_turns.py")
    p.add_argument("--out", type=Path, default=HERE)
    p.add_argument("--only", help="Import selected batches or suites into a separate directory")
    p.add_argument("--without-tracks", action="store_true", help="Skip the optional 139 local movement inputs")
    p.add_argument("--write", action="store_true", help="Write summary files, default verifies saved tables")
    args = p.parse_args()
    out = args.out.resolve()
    jobs = list(suite.jobs()) if suite else []
    if args.collect:
        require(suite is not None, "Import requires the source tree")
        if args.only or args.without_tracks:
            require(out != HERE, "Use a separate --out for a partial import")
            names = set(args.only.split(",")) if args.only else set()
            require(not names - {k for j in jobs for k in j[:2]}, "Unknown suite/batch name")
            jobs = [j for j in jobs if (not names or not names.isdisjoint(j[:2]))
                    and not (args.without_tracks and j[0] == "tracks")]
        require(out != HERE or args.write, "Specify --write to replace the published data")
        out.mkdir(exist_ok=True, parents=True)
        records, logs, times, paths = collect(args.collect, jobs)
    else:
        records, logs = read(out/"trials.csv.gz"), read(out/"batches.csv")
        times = read(out/"timings.csv.gz") if any(r["suite"] == "clock" for r in logs) else []
        paths = read(out/"paths.csv.gz") if any(r["suite"] in {"replay", "watch"} for r in logs) else []
        if not suite:
            jobs = [tuple(r[k] for k in ("suite", "batch", "arm", "args")) for r in logs]
        if out == HERE:
            require({j[1] for j in jobs} == {r["batch"] for r in logs}, "incomplete plan")
    jobs_by_id = {j[1]: j for j in jobs}
    cases = Counter(r["batch"] for r in records)
    require(set(cases) == {r["batch"] for r in logs} and len(cases) == len(logs), "batch set")
    for r in logs:
        name = r["batch"]
        require(cases[name] == int(r["cases"]) and not int(r["far"] or 0), name, "count or reach")
        require(tuple(r[k] for k in ("suite", "batch", "arm", "args")) == jobs_by_id[name], name, "plan drift")
        require(0 <= int(r["outsideVanilla"] or 0) <= int(r["landed"] or 0), name, "body counts")
        if suite and (jar := suite.release(r["arm"])).is_file():
            require(suite.digest(jar) == r["sha256"], name, "archive mismatch")
    for row in records:
        spec = jobs_by_id[row["batch"]]
        require((row["suite"], row["arm"]) == (spec[0], spec[2]), "unmatched arm", row["batch"])
        require(("--windows" in spec[3]) == bool(row.get("ownerHurt")), "tapes missing", row["batch"])
        if "--opponent dart" in spec[3] or "--track-profile dart-" in spec[3]:
            require(row["style"] == ("DART" if row["suite"] == "bout" else "3"),
                    row["batch"], "not the requested DART opponent")
        if "--pack-exposure" in spec[3]:
            require(row.get("landed") and row.get("samples"), row["batch"], "movement audit missing")
        require(not int(row.get("ports") or 0) or "Landing.transfer>Companion.recall" in row.get("trace", ""),
                "unclassified transport", row["batch"])
    check_timings(records, times)
    check_starts(logs, records)
    check_frames(records, paths)
    print(f"{len(cases)} batches, {len(records)} trials, {len(paths)} frames")
    totals, effects, bodies = analyze(records)
    results = [("summary", totals), ("effects", effects), ("physical", bodies),
               ("phases", phases(records)), ("resistance", resistance_comparison(records)),
               ("checks", raw_summary(records, times)), ("strides", strides(paths))]
    if (out/"ground.csv").is_file():
        results.append(("ground-summary", ground_checks(read(out/"ground.csv"))))
    elif not args.collect and out == HERE:
        require(False, "missing ground.csv")
    if args.collect:
        (out/"batches.csv").write_bytes(encoded(logs))
        (out/"trials.csv.gz").write_bytes(encoded(records, compress=True))
        if paths:
            (out/"paths.csv.gz").write_bytes(encoded(paths, compress=True))
        if times:
            (out/"timings.csv.gz").write_bytes(encoded(times, compress=True))
    for name, data in results:
        if not data:
            continue
        path = out/(name + ".csv")
        if args.write or args.collect:
            path.write_bytes(encoded(data))
        else:
            require(encoded(data).decode("ascii") == path.read_text(encoding="ascii"), "stale summary", name)
        print(path.name, len(data))


if __name__ == "__main__":
    main()
