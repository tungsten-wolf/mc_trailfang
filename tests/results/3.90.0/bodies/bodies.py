"""Reproduce the large body, hit, brake and real-fall experiments on disposable Paper servers."""
import argparse
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
import csv
from dataclasses import dataclass, replace
import gzip
from hashlib import sha256
import io
import json
import math
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

import cover
import repeat_delta
import select_delta

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
sys.path.insert(0, str(HERE.parent / "guards"))
from fixed import BEFORE_SHA, BRAKE_SHA, SHORE_SHA, BAY_SHA

BASE, OLD, NEW, BARE = "3.89.0", "before", "3.90.0", "paper"
BAY = "beforeCoast"
PRE, SHORE = "brakeOnly", "onBank"
TERRAIN = ("NATURAL", "TEE", "RIM", "BRIDGE", "WIDE", "RAIL", "TALL", "HIGH", "FLAT",
           "PINCH", "POOL", "DELTA", "CROSS", "CROSSWIDE", "CROSSLAVA")
MOBS = ("SLIME", "MAGMA", "IRON", "RAVAGER", "HOGLIN")
DIMS = dict(SLIME=(2.08, 2.08), MAGMA=(2.08, 2.08), IRON=(1.4, 2.7), RAVAGER=(1.95, 2.2),
            HOGLIN=(1.396, 1.4), EMPTY=(0, 0))
MODES = ("OFF", "PASS", "FIGHTOFF", "FIGHT")
RISK = ("TEE", "BRIDGE", "RIM")
HUNT = ("NATURAL", "BRIDGE", "RIM", "CROSSLAVA", "TEE")
DROPS = (1, 3, 4, 8)
SITES = dict(site=1, ridge=23, ledge=14, site4=4, site9=9, site11=11, site20=1, ridge20=23, margin=14, pinch17=17,
             contact16=16, contact16_20=16)
PROBE = ROOT / "tests/paper/field/run.py"


def check(ok, reason):
    if not ok:
        raise ValueError(str(reason))


def release(version):
    return ROOT / f"releases/TrailFang-{version}.jar"


def signatures():
    return {OLD: BEFORE_SHA, PRE: BRAKE_SHA, SHORE: SHORE_SHA, BAY: BAY_SHA, BARE: "absent",
            **{v: sha256(release(v).read_bytes()).hexdigest() for v in (NEW, BASE)}}


@dataclass(frozen=True)
class Test:
    version: str
    series: str
    cases: tuple
    lanes: int = 12
    cycles: int = 2
    control: str = ""
    seed: int | None = None
    gear: str = ""

    def args(self):
        check(self.series != "split" and not any(s.endswith("OFF") for s in self.cases),
              "Collision controls are archived observations only")
        rate = 20 if self.series.endswith("20") else 75 if self.lanes == 12 else 80
        args = [",".join(self.cases), "--repeat", str(self.lanes), "--cycles", str(self.cycles),
                "--rate", str(rate), "--nether", "--trace"]
        if self.series in SITES:
            args.extend(["--body-site", str(SITES[self.series])])
        if self.series in cover.TRACES or self.seed is not None:
            args.append("--body-cover")
        if self.seed is not None:
            args.extend(["--body-seed", str(self.seed)])
        if self.series in cover.CUBE_GROUPS:
            args.extend(["--body-seed", str(cover.CUBE_SEED)])
        if self.control:
            args.extend(["--body-control", self.control])
        if self.gear:
            args.extend(["--body-gear", self.gear])
        if self.series == "depth300":
            args.append("--body-endurance")
        return args


def scenes(floor, modes):
    return (f"BODY_{floor}_EMPTY_CLEAR", *(f"BODY_{floor}_{m}_{v}" for m in MOBS for v in modes))


def plan():
    for version in (NEW, BAY, SHORE, PRE, OLD, BASE):
        for floor in TERRAIN:
            yield f"{version}-{floor}", Test(version, "main", scenes(floor, MODES))
    for floor in (*RISK, "NATURAL", "CROSS", "CROSSWIDE", "CROSSLAVA"):
        modes = ("OFF", "PASS", "FIGHT") if floor == "NATURAL" else ("OFF", "PASS")
        yield f"paper-{floor}", Test(BARE, "main", scenes(floor, modes), control="paper")
    for floor in RISK:
        yield f"brake-{floor}", Test(NEW, "brake", scenes(floor, MODES[2:]), control="brake")
    for floor in HUNT:
        yield f"hunt-{floor}", Test(NEW, "hunt", scenes(floor, ("HUNTOFF", "HUNT")))
    cases = ("BODY_NATURAL_RAVAGER_PASS", "BODY_NATURAL_RAVAGER_OFF",
             "BODY_NATURAL_EMPTY_CLEAR", "BODY_NATURAL_RAVAGER_FIGHT")
    for version in (BASE, OLD, PRE, SHORE, NEW):
        yield f"{version}-site", Test(version, "site", cases, 8, 4)
        yield f"{version}-ridge", Test(version, "ridge", cases, 8, 4)
        yield f"{version}-ledge", Test(version, "ledge", cases, 8, 4)
        if version not in (PRE, SHORE):
            yield f"{version}-drop", Test(version, "drop", tuple(f"BODY_DROP{d}_EMPTY_CLEAR" for d in DROPS), 8, 1)
        for series in ("site4", "site9", "site11"):
            yield f"{version}-{series}", Test(version, series, scenes("NATURAL", MODES[:2]), 8, 4)
    for version in (BASE, PRE, SHORE, NEW):
        yield f"{version}-cover", Test(version, "cover", cover.CASES)
        yield f"{version}-pursued", Test(version, "pursued", cover.PURSUED)
        close = tuple(k.replace("NATURAL", "LEDGE") for k in cases[:3])
        yield f"{version}-margin", Test(version, "margin", close, 8, 8)
    for version in (BASE, SHORE, NEW):
        for floor in ("BASINTEE", "BASINRIM"):
            long_fights = tuple(f"BODY_{floor}_{m}_{v}" for m in MOBS for v in ("FIGHT", "FIGHTOFF", "HUNT", "HUNTOFF"))
            yield f"{version}-{floor}", Test(version, "basin", long_fights)
    for version in (BASE, NEW):
        for floor in ("TEE", "RIM"):
            pairs = tuple(f"BODY_{floor}_{m}_{v}" for m in ("MAGMA", "SLIME")
                          for v in ("FIGHT", "FIGHTOFF", "HUNT", "HUNTOFF"))
            yield f"{version}-cubes-{floor}", Test(version, "cubes", pairs, 12, 8)
            yield f"{version}-split-{floor}", Test(version, "split", pairs, 12, 8)
    for version in (BASE, BAY, NEW):
        glide = tuple(f"BODY_{f}_EMPTY_CLEAR" for f in ("COAST", "COOLED", "INWARD"))
        yield f"{version}-coast", Test(version, "coast", glide, 12, 3)
        pinch = ("BODY_PINCH_EMPTY_CLEAR", *(f"BODY_PINCH_MAGMA_{m}" for m in ("OFF", "PASS", "FIGHTOFF", "FIGHT")))
        yield f"{version}-pinch17", Test(version, "pinch17", pinch, 12, 7)
    for seed in repeat_delta.SEEDS:
        for mode in ("FIGHT", "FIGHTOFF"):
            jobs = tuple(f"BODY_NATURAL_{m}_{mode}" for m in repeat_delta.ORDER)
            for version in (NEW, BASE, BAY):
                yield f"{version}-{mode}-{seed}", Test(version, "revisit", jobs, 12, 10, seed=seed)
            yield f"resist-{mode}-{seed}", Test(NEW, "resist", jobs, 12, 10, control="resist", seed=seed)
    for version in (BASE, NEW, BARE):
        modes = ("PASS",) if version == BARE else ("PASS", "FIGHT")
        lineup = tuple(f"BODY_{f}_RAVAGER_{m}" for f in ("TEE", "RIM") for m in modes)
        yield f"{version}-tee20", Test(version, "tee20", lineup, control="paper" if version == BARE else "")
        if version != BARE:
            for series in ("site20", "ridge20"):
                yield f"{version}-{series}", Test(version, series, cases[:1], 8, 4)


TESTS = dict(plan())


def live_plan():
    # The stored archive includes past controls. Never send those modes
    # to the server, including a mixed job that bundles them with live ones.
    for name, spec in TESTS.items():
        if spec.series in ("split", "resist"):
            continue
        cases = tuple(case for case in spec.cases if not case.endswith("OFF"))
        if cases:
            yield name, replace(spec, cases=cases)


LIVE = dict(live_plan())
for floor in TERRAIN:
    LIVE[f"paper-{floor}"] = Test(BARE, "main", scenes(floor, ("PASS", "FIGHT")), control="paper")
PHYSICAL = {f"{v}-{floor}": LIVE[f"{v}-{floor}"] for floor in TERRAIN for v in (BASE, NEW, BARE)}


def run_servers(args):
    selected = args.only or list(PHYSICAL)
    check(len(set(selected)) == len(selected), "Duplicate job")
    jars = {NEW: release(NEW), BASE: release(BASE), BARE: release(NEW)}
    for version, flag in [(OLD, "--before-brake"), (PRE, "--before-bank"), (SHORE, "--before-withdrawal"),
                          (BAY, "--before-coast")]:
        if not any(LIVE[j].version == version for j in selected):
            continue
        control = args.scratch / f"{version}.jar"
        if not control.is_file():
            subprocess.run([sys.executable, "-B", HERE.parent / "guards/fixed.py", control, flag], check=True)
        check(sha256(control.read_bytes()).hexdigest() == signatures()[version], "Invalid control JAR")
        jars[version] = control

    def run(job):
        spec = LIVE[job]
        folder = args.scratch / job
        with folder.with_suffix(folder.suffix + ".log").open("xb") as out:
            subprocess.run([sys.executable, "-B", PROBE, args.run, jars[spec.version], folder, *spec.args()],
                           stdout=out, stderr=subprocess.STDOUT, check=True)
        rows = read_test(folder, spec, job, signatures())
        print(job, len(rows), "checked", flush=True)

    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        # A failed server must not cancel measurements already queued for other arenas.
        pending = [pool.submit(run, job) for job in selected]
    for task in pending:
        task.result()


def rows_of(data):
    return list(csv.DictReader(io.StringIO(data)))


def read_test(folder, spec, job, sums):
    digest = (folder / "jar.sha256").read_text("ascii").strip()
    check(digest == sums[spec.version], (job, digest))
    site = str(SITES.get(spec.series, ""))
    seed = str(cover.CUBE_SEED) if spec.series in cover.CUBE_GROUPS else str(spec.seed or "")
    split = "yes" if spec.series == "split" else ""
    for name, expected in [("site", site), ("control", spec.control), ("seed", seed), ("split", split), ("gear", spec.gear)]:
        path = folder / f"body-{name}.txt"
        check((path.read_text("ascii").strip() if path.exists() else "") == expected, (folder, name))
    rows = rows_of((folder / "trials.csv").read_text("utf8"))
    for r in rows:
        r.update(job=job, version=spec.version, series=spec.series, sha256=digest)
    check_trial_set(rows, job, spec, sums)
    return rows


def check_trial_set(rows, job, spec, sums):
    wanted = {(name, str(i)) for name in spec.cases for i in range(spec.lanes * spec.cycles)}
    keys = {(r["scene"], r["run"]) for r in rows}
    check(keys == wanted and len(rows) == len(keys), (job, "missing or duplicated scenes", wanted ^ keys))
    for r in rows:
        ident = (job, r["scene"], r["run"])
        check((r["version"], r["series"], r["sha256"]) ==
              (spec.version, spec.series, sums[spec.version]), ident)
        check(r["scene"] == "_".join(("BODY", r["floor"], r["mob"], r["mode"])), ident)
        check((float(r["width"]), float(r["height"])) == DIMS[r["mob"]], (ident, "wrong hitbox"))
        duration = 300 if spec.series in ("basin", "depth300") else 110
        check(1 <= int(r["ticks"]) <= duration and r["lost"] == r["dead"] and
              (int(r["ticks"]) == duration or r["lost"] == "1"), (ident, "incomplete"))
        if r["mode"] in ("OFF", "PASS", "CLEAR"):
            check(r["direct"] == "0" and float(r["directDamage"]) == 0, (ident, "melee in passive test"))
        if spec.series == "margin":
            expected = 6.875 if int(r["run"]) % 2 == 0 else 7.125
            check(abs(float(r["startX"]) - expected) < .03, (ident, "wrong distance to edge"))
        if spec.series == "drop":
            distance = int(r["floor"][4:])
            check(float(r["minY"]) == -distance and float(r["fallDamage"]) == max(0, distance - 3),
                  (ident, "wrong fall damage"))
            if int(r["ports"]):
                check(int(r["firstPort"]) > int(r["fallAt"]), (ident, "early teleport"))
        for col, time in (("thermal", "heatAt"), ("fallDamage", "fallAt"), ("direct", "firstHit")):
            check((float(r[col]) > 0) == (int(r[time]) > 0), (ident, col))


FIELDS = ("scene run ports firstPort unsafe portDistance bites firstBite wolfHits ownerHits burnTicks lavaTicks "
          "fallTicks lost wolfDamage floor mob mode width height startX startZ mobX mobZ pace ticks targeted attacks "
          "ignored near touch overlaps nearTicks firstHit direct directDamage firstDanger hitBefore knockBefore cliff "
          "fallAt heatAt hotAt fallDamage thermal magmablock minY maxSide dead").split()
ANNOTATED = ("job version series sha256 brakes maxDropCounter peak lastX lastY lastZ fatal").split()
TEXT = {"job", "version", "series", "sha256", "scene", "floor", "mob", "mode", "fatal"}


def data(keys, rows):
    target = io.StringIO()
    writer = csv.DictWriter(target, keys, lineterminator="\n", extrasaction="ignore")
    writer.writeheader()
    writer.writerows(rows)
    return target.getvalue().encode("utf8")


def packed(path, content):
    with path.open("wb") as raw, gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0) as out:
        out.write(content)


def sample_name(r):
    return f'{r["job"]}/{r["scene"]}/{r["run"]}'


def observed(rows):
    # Retain a reproducible example from each cell, not just good or bad outliers.
    seen = {}
    for r in rows:
        key = r["job"], r["scene"]
        rank = tuple(float(r[k]) for k in ("thermal", "lost", "fallDamage", "overlaps")) + (-int(r["run"]),)
        if key not in seen or rank > seen[key][0]:
            seen[key] = (rank, sample_name(r))
    return {x[1] for x in seen.values()} | {sample_name(r) for r in rows if
        r["series"] in SITES or r["series"] in ("drop", "tee20", "coast") or r["run"] == "0" or
        r["floor"] == "NATURAL" and r["mob"] != "EMPTY" and r["series"] not in repeat_delta.GROUPS or
        r["series"] in repeat_delta.GROUPS and (
            r["mob"] == "HOGLIN" and int(r["run"]) % 24 in (11, 22) or
            r["mob"] == "RAVAGER" and int(r["run"]) % 24 == 4) or
        r["series"] in ("cover", "pursued") and int(r["lost"]) or
        r["series"] == "basin" and r["mob"] in ("RAVAGER", "IRON") and r["mode"] in ("FIGHT", "HUNT") or
        r["floor"] in ("TALL", "RAIL", "HIGH", "FLAT") and r["mob"] in ("HOGLIN", "IRON") and r["mode"] == "FIGHT" or
        r["floor"] in ("TEE", "RIM") and r["mob"] == "RAVAGER" and r["mode"].startswith("FIGHT") or
        r["mode"] == "PASS" and float(r["wolfDamage"]) > 0}


def detail(folder, rows, *, also=()):
    kept = observed(rows) | set(also)
    paths = {(r["scene"], r["run"]): dict(p=[], f=[], b=[], h=[]) for r in rows}
    with (folder / "server.log").open(encoding="utf8", errors="replace") as stream:
        for line in stream:
            if " BODY_" not in line:
                continue
            for event, short in (("BODY_PATH ", "p"), ("BODY_BRAKE ", "b"), ("BODY_HIT ", "h"), ("BODY_FALL ", "f")):
                if event not in line:
                    continue
                scene, run, tick, *raw = line.split(event, 1)[1].split()
                vals = [int(tick)]
                for k, v in enumerate(raw):
                    vals.append(v if short == "h" and k == 0 else None if v == "-" else float(v))
                paths[scene, run][short].append(vals)
                break
    traces, damage = {}, []
    for r in rows:
        key = sample_name(r)
        it = paths[r["scene"], r["run"]]
        p = it["p"]
        check([a[0] for a in p] == list(range(1, int(r["ticks"])+1)), (key, "timing"))
        check(abs(min(a[2] for a in p)-float(r["minY"])) < .002, (key, "height"))
        r.update(brakes=len(it["b"]), maxDropCounter=max((a[1] for a in it["f"]), default=-1),
                 peak=max(a[2] for a in p), lastX=p[-1][1], lastY=p[-1][2], lastZ=p[-1][3])
        r["fatal"] = it["h"][-1][1] if int(r["lost"]) and it["h"] else "-"
        for t, cause, amount in it["h"]:
            damage.append(dict(key=key, tick=t, cause=cause, amount=amount))
        if key in kept:
            traces[key] = it
    return traces, damage


def clock_samples(folder, job):
    with (folder / "server.log").open(encoding="utf8", errors="replace") as log:
        for line in log:
            if "BODY_CLOCK " in line:
                scene, run, rate, nanos = line.split("BODY_CLOCK ", 1)[1].split()
                yield dict(job=job, scene=scene, run=run, rate=rate, nanos=nanos, tps=round(109e9 / int(nanos), 3))


def check_clocks(rows, plan=TESTS):
    wanted = {(job, name, cycle * spec.lanes) for job, spec in plan.items() if spec.series.endswith("20")
              for name in spec.cases for cycle in range(spec.cycles)}
    got = {(r["job"], r["scene"], int(r["run"])) for r in rows}
    check(got == wanted and len(got) == len(rows), ("20 TPS wave coverage", got ^ wanted))
    for r in rows:
        check(float(r["rate"]) == 20 and int(r["nanos"]) > 0 and
              float(r["tps"]) == round(109e9 / int(r["nanos"]), 3), r)


def collect(scratch, out):
    out.mkdir(exist_ok=True, parents=True)
    sums = signatures()
    saved, events, traces, routes = [], [], {}, {}
    starts = []
    clock = []
    for key, spec in TESTS.items():
        rows = read_test(scratch / key, spec, key, sums)
        examples, hits = detail(scratch / key, rows)
        if spec.series.endswith("20"):
            clock.extend(clock_samples(scratch / key, key))
        if spec.series in cover.TRACES:
            routes.update(cover.collect(scratch / key, key))
        if spec.series in repeat_delta.GROUPS:
            starts.extend(repeat_delta.collect(scratch / key, key))
        saved.extend(rows)
        events.extend(hits)
        traces.update(examples)
    check_clocks(clock)
    (out / "clock.csv").write_bytes(data(clock[0].keys(), clock))
    packed(out / "starts.csv.gz", data(starts[0].keys(), starts))
    packed(out / "trials.csv.gz", data(ANNOTATED + FIELDS, saved))
    packed(out / "events.csv.gz", data(["key", "tick", "cause", "amount"], events))
    packed(out / "examples.json.gz", json.dumps(traces, separators=(",", ":"), allow_nan=False).encode("ascii"))
    packed(out / "cover.json.gz", json.dumps(routes, separators=(",", ":"), allow_nan=False).encode("ascii"))


def event_totals(rows, hits):
    events = defaultdict(list)
    keys = {sample_name(r): int(r["ticks"]) for r in rows}
    for r in hits:
        check(r["key"] in keys and float(r["amount"]) > 0 and 1 <= int(r["tick"]) <= keys[r["key"]], r)
        events[r["key"]].append([int(r["tick"]), r["cause"], float(r["amount"])])
    for r in rows:
        name = sample_name(r)
        records = events[name]
        if int(r["lost"]):
            check(records and records[-1][0] == int(r["ticks"]) and records[-1][1] == r["fatal"]
                  and float(r["wolfDamage"]) >= 39.999, (name, "unexplained loss"))
        else:
            check(r["fatal"] == "-", name)
        for causes, key in [({"FIRE", "FIRE_TICK", "LAVA"}, "thermal"), ({"FALL"}, "fallDamage"),
                            ({"HOT_FLOOR"}, "magmablock"), (set(), "wolfDamage")]:
            total = sum(a for t, c, a in records if c in causes or not causes)
            check(abs(total-float(r[key])) < .001*(1+len(records)), (name, key, total, r[key]))
    return events


def counts(rows):
    def num(key):
        return sum(float(r[key]) > 0 for r in rows)
    return dict(n=len(rows), near=num("near"), overlap=num("touch"), attacked=num("direct"),
                hits=sum(int(r["direct"]) for r in rows), contactTicks=sum(int(r["overlaps"]) for r in rows),
                priorAttack=num("hitBefore"), priorKnock=num("knockBefore"),
                lower=num("cliff"), below3=num("fallTicks"), lava=num("lavaTicks"), thermal=num("thermal"),
                hotFloor=num("magmablock"), falls=num("fallAt"), fallDamage=round(sum(float(r["fallDamage"]) for r in rows), 3),
                fallsNoLower=sum(float(r["fallDamage"]) > 0 and float(r["minY"]) >= -.001 for r in rows),
                hazardsAfterKnock=sum(float(r["knockBefore"]) > 0 and any(float(r[f]) > 0 for f in
                                      ("fallDamage", "thermal", "magmablock")) for r in rows),
                hazard=sum(any(float(r[f]) > 0 for f in ("fallDamage", "thermal", "magmablock")) for r in rows),
                deaths=num("lost"), fatalHeat=sum(r["fatal"] in {"FIRE", "LAVA", "FIRE_TICK", "HOT_FLOOR"} for r in rows),
                fatalFall=sum(r["fatal"] == "FALL" for r in rows), fatalAttack=sum(r["fatal"] == "ENTITY_ATTACK" for r in rows),
                ports=num("ports"), stops=num("brakes"), ownerHurt=num("ownerHits"), wolfTargeted=num("targeted"))


def scoreboard(rows):
    groups = defaultdict(list)
    for r in rows:
        for who in ([r["mob"], "ALL"] if r["mob"] != "EMPTY" else ["EMPTY"]):
            groups[r["series"], r["version"], r["floor"], who, r["mode"]].append(r)
    for (series, version, floor, mob, mode), items in groups.items():
        yield dict(series=series, version=version, floor=floor, mob=mob, mode=mode, **counts(items))


def live_results(scratch, folder, plan, hashes=None):
    """Summarize one-sided repeats separately from the historic paired controls."""
    if hashes is None:
        hashes = signatures()
    rows, hits, info = [], [], []
    for job, test in plan.items():
        check(not any(k.endswith("OFF") for k in test.cases) and test.series != "split", job)
        batch = read_test(scratch / job, test, job, hashes)
        _, damage = detail(scratch / job, batch)
        for cell in scoreboard(batch):
            info.append(dict(job=job, gear=test.gear, **cell))
        rows.extend(batch)
        hits.extend(damage)
    event_totals(rows, hits)
    folder.mkdir(parents=True, exist_ok=True)
    packed(folder / "trials.csv.gz", data(FIELDS + ANNOTATED, rows))
    packed(folder / "events.csv.gz", data(["key", "tick", "cause", "amount"], hits))
    (folder / "summary.csv").write_bytes(data(info[0].keys(), info))
    print(len(rows), "normal-contact trials in", folder)


def version_changes(rows):
    """Equal launches, different AI runs. A new event need not be caused by the update."""
    baseline, current = {}, {}
    for r in rows:
        if r["series"] != "main" or r["version"] not in (BASE, NEW):
            continue
        key = r["floor"], r["mob"], r["mode"], int(r["run"])
        (baseline if r["version"] == BASE else current)[key] = r
    check(baseline.keys() == current.keys(), "unpaired launches")
    groups = defaultdict(Counter)
    for key, a in baseline.items():
        z = current[key]
        check(all(a[k] == z[k] for k in ("width", "height", "startX", "startZ", "mobX", "mobZ", "pace")), key)
        floor, mob, mode, _ = key
        for tag in ((mob, "ALL") if mob != "EMPTY" else (mob,)):
            totals = groups[floor, tag, mode]
            totals["n"] += 1
            for name, columns in (("hazard", ("fallDamage", "thermal", "magmablock")),
                                  ("lower", ("cliff",)), ("lava", ("lavaTicks",)),
                                  ("deaths", ("lost",)), ("owner", ("ownerHits",)), ("ports", ("ports",))):
                old = any(float(a[k]) > 0 for k in columns)
                new = any(float(z[k]) > 0 for k in columns)
                totals[name + "Old"] += old and not new
                totals[name + "New"] += new and not old
                totals[name + "Both"] += old and new
    return [dict(floor=f, mob=m, mode=t, **c) for (f, m, t), c in groups.items()]


def pairings(rows):
    # Same site and release parameters, with independently simulated mob AI.
    tables = defaultdict(dict)
    for r in rows:
        if r["mode"] != "CLEAR" and r["series"] not in repeat_delta.GROUPS and r["series"] not in cover.CUBE_GROUPS:
            tables[r["job"], r["mob"], int(r["run"])][r["mode"]] = r
    stats = defaultdict(Counter)
    def hazards(r):
        return {key: int(float(r[key]) > 0) for key in ("thermal", "fallDamage", "lavaTicks", "lost", "ports")}
    for (job, mob, run), modes in tables.items():
        for on, off in [("PASS", "OFF"), ("FIGHT", "FIGHTOFF"), ("HUNT", "HUNTOFF")]:
            if off not in modes:
                continue
            a, b = modes[on], modes[off]
            check(all(a[f] == b[f] for f in ("width", "height", "startX", "startZ", "mobX", "mobZ", "pace")),
                  (job, mob, run, on, off))
            left, right = hazards(a), hazards(b)
            for who in (mob, "ALL"):
                k = job, who, on
                stats[k]["pairs"] += 1
                for name, yes in left.items():
                    stats[k][name+"OnOnly"] += int(yes and not right[name])
                    stats[k][name+"Both"] += int(yes and right[name])
                    stats[k][name+"OffOnly"] += int(right[name] and not yes)
    for (job, mob, mode), c in stats.items():
        yield dict(job=job, mob=mob, mode=mode, **c)


def drift_details(rows, examples):
    """Stay on the one-block strip with the full width of the paws, before any port or damage."""
    for r in rows:
        if r["series"] != "coast":
            continue
        item = examples[sample_name(r)]
        deadline = min([111, *[int(r[k]) for k in ("firstPort", "heatAt") if int(r[k]) > 0]])
        feet = [t for t, x, y, _, _, _, _, _, grounded, *_ in item["p"]
                if t < deadline and grounded and y == 0 and abs(x - 6.5) <= .2]
        yield dict(version=r["version"], floor=r["floor"], run=r["run"], speed=r["pace"],
                   firstFull=feet[0] if feet else -1, within20=int(bool(feet) and feet[0] <= 20),
                   below=int(float(r["minY"]) < -.1), heat=int(float(r["thermal"]) > 0),
                   port=int(int(r["ports"]) > 0), brake=int(bool(item["b"])), stops=len(item["b"]),
                   lost=int(r["lost"]))


def verify(folder, html=None):
    sums = signatures()
    clock = rows_of((folder / "clock.csv").read_text("ascii"))
    check_clocks(clock)
    rows = rows_of(gzip.decompress((folder / "trials.csv.gz").read_bytes()).decode("utf8"))
    hits = rows_of(gzip.decompress((folder / "events.csv.gz").read_bytes()).decode("utf8"))
    examples = json.loads(gzip.decompress((folder / "examples.json.gz").read_bytes()))
    groups = defaultdict(list)
    for row in rows:
        groups[row["job"]].append(row)
        check(all(math.isfinite(float(v)) for k, v in row.items() if k not in TEXT), row)
    check(set(groups) == set(TESTS), "Incorrect list of server runs")
    for key, spec in TESTS.items():
        check_trial_set(groups[key], key, spec, sums)
    events = event_totals(rows, hits)
    check(observed(rows) == set(examples), "Incomplete selection of contact paths")
    by_name = {sample_name(r): r for r in rows}
    for name, it in examples.items():
        r, p = by_name[name], it["p"]
        check(len(p) == int(r["ticks"]) and [a[0] for a in p] == list(range(1, len(p)+1)), name)
        check(float(r["startX"]) == p[0][1] and float(r["startZ"]) == p[0][3], name)
        if r["series"] == "coast":
            run = int(r["run"])
            direction = 1 if run % 2 == 0 else -1
            speed = (.074, .038, .051, .088, .108, .15)[run//2 % 6]
            sign = 1 if r["floor"] == "INWARD" else -1
            check(p[0][1:7] == [round(6.5-.666*direction, 3), 0, -1.275,
                                 sign*direction*speed, -.078, .087] and p[0][8] == 1, name)
        check(float(r["minY"]) == min(a[2] for a in p) and float(r["peak"]) == max(a[2] for a in p), name)
        check(events[name] == it["h"] and len(it["b"]) == int(r["brakes"]), name)
        if r["series"] in SITES or r["series"] == "drop":
            check(len(it["f"]) == len(p) and max(a[1] for a in it["f"]) == float(r["maxDropCounter"]), name)
            check(all(pos[0] == a[0] and pos[2] == a[2] and pos[5] == a[3] for pos, a in zip(p, it["f"])), name)
    with TemporaryDirectory() as td:
        path = Path(td) / "deltas.csv.gz"
        select_delta.Area(HERE / "survey.gz").write(path)
        check(gzip.decompress(path.read_bytes()) == gzip.decompress((HERE / "deltas.csv.gz").read_bytes()),
              "Terrain sample mismatch")
    board, pairs = list(scoreboard(rows)), list(pairings(rows))
    verified = cover.verify(folder, rows, sample_name, examples)
    details = [r for r in verified if r["series"] in ("cover", "pursued")]
    long_trials = [r for r in verified if r["series"] == "basin"]
    cubes = [r for r in verified if r["series"] in cover.CUBE_GROUPS]
    cube_totals = list(cover.cube_results(cubes))
    protection = list(cover.summary(details))
    basin = list(cover.basin_results(long_trials))
    drifts = list(drift_details(rows, examples))
    starts = rows_of(gzip.decompress((folder / "starts.csv.gz").read_bytes()).decode("ascii"))
    repeated = repeat_delta.compare(rows, starts, sample_name)
    for filename, table in [("summary.csv", board), ("paired.csv", pairs),
                            ("coast.csv", drifts), ("revisited.csv", repeated),
                            ("cube-trials.csv", cubes), ("cubes.csv", cube_totals),
                            ("basin-trials.csv", long_trials), ("basin.csv", basin),
                            ("cover-trials.csv", details), ("cover.csv", protection)]:
        (folder / filename).write_bytes(data(table[0].keys(), table))
    changes = version_changes(rows)
    (folder / "changes.csv").write_bytes(data(changes[0].keys(), changes))
    extra = {"changes": changes}
    if (folder / "holdout/trials.csv.gz").exists():
        import holdout
        extra["other"] = holdout.verify(folder / "holdout")
    if (folder / "withdraw/trials.csv.gz").exists():
        import withdraw
        extra["walk"] = withdraw.combined(folder / "withdraw")
    if (folder / "coats/trials.csv.gz").exists():
        import coats
        extra["gear"] = coats.combined(folder / "coats")
    if (folder / "shoulder/trials.csv.gz").exists() or (folder / "shoulder/beforeArmor/trials.csv.gz").exists():
        import shoulder
        extra["shoulder"] = shoulder.combined(folder / "shoulder")
    if (folder / "contact/trials.csv.gz").exists():
        import contact
        extra["site"] = contact.verify(folder / "contact")
    if (folder / "column/trials.csv.gz").exists():
        import column
        extra["columnMovies"] = []
        extra["column"] = column.verify(folder / "column", extra["columnMovies"])
    if (folder / "lip/trials.csv.gz").exists():
        import lip
        extra["lipMovies"] = []
        extra["lip"] = lip.verify(folder / "lip", extra["lipMovies"])
    if (folder / "rails/trials.csv.gz").exists():
        import rails
        extra["rails"] = rails.verify(folder / "rails")
    if (folder / "depth/trials.csv.gz").exists():
        import depth
        extra["depth"] = depth.verify(folder / "depth")
    if (folder / "armor-repeat/summary.csv").exists():
        import repeat_armor
        extra["armorRepeat"] = repeat_armor.verify(folder / "armor-repeat")
    if (folder / "rescue.json.gz").exists():
        import pits
        extra["pits"] = pits.verify(folder)
    if (folder / "repair.json.gz").exists():
        import repair
        extra["seats"] = repair.verify(folder)
    if html:
        import show
        ledge = [r for r in rows if r["series"] == "margin"]
        edge = [dict(start=start, **r) for start, group in [
            ("both", ledge), ("inside", [v for v in ledge if float(v["startX"]) < 7]),
            ("outside", [v for v in ledge if float(v["startX"]) > 7])]
            for r in scoreboard(group) if r["mob"] != "ALL"]
        first_hits = {tuple(str(r[k]) for k in ("version", "floor", "mode", "mob", "run")):
                      (r["firstOwnerHit"], r["firstCause"]) for r in long_trials}
        show.render(html, board, rows, examples, clock, protection, edge, basin, first_hits, cube_totals, drifts, repeated, extra)
    print(len(rows), "trials,", len(groups), "servers,", len(hits), "damage events,", len(examples), "example paths checked")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_mutually_exclusive_group()
    actions.add_argument("--run", type=Path, metavar="PAPER")
    actions.add_argument("--collect", action="store_true")
    actions.add_argument("--collect-history", action="store_true",
                         help="Read the original server logs including historical controls. Never starts a server")
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--only", nargs="+", choices=LIVE)
    parser.add_argument("--jobs", type=int, default=1, choices=range(1, 9))
    parser.add_argument("--out", type=Path, default=HERE)
    parser.add_argument("--html", type=Path)
    args = parser.parse_args()
    if args.only and not (args.run or args.collect):
        parser.error("--only requires --run or --collect")
    if (args.collect or args.collect_history or args.run) and not args.scratch:
        parser.error("--scratch is required when running or collecting experiments")
    if args.run:
        args.scratch.mkdir(exist_ok=True, parents=True)
        run_servers(args)
        return
    if args.collect:
        if args.only:
            if args.html:
                parser.error("--html requires a complete set of physical trials")
            live_results(args.scratch, args.out / "sample", {job: LIVE[job] for job in args.only})
        else:
            import physical
            physical.collect(args.scratch, args.out / "physical")
            physical.verify(args.out / "physical", args.html)
        return
    if args.collect_history:
        collect(args.scratch, args.out)
    verify(args.out, args.html)


if __name__ == "__main__":
    main()
