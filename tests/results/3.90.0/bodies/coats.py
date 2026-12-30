"""Pair intact wolf armor and an empty body slot. Sample real health, durability and terrain contact."""
import argparse
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
import gzip
from hashlib import sha256
import json
from pathlib import Path
from statistics import median
import subprocess
import sys

import bodies as b
from bodies import check, repeat_delta as paired
import withdraw

HERE = b.HERE / "coats"
GEAR = ("bare", "armor")
SEED = 48617


def plan(version=b.NEW):
    for gear in GEAR:
        for mode in paired.MODES:
            cases = tuple(f"BODY_NATURAL_{mob}_{mode}" for mob in paired.ORDER)
            yield f"{gear}-{mode}", b.Test(version, "paired", cases, 12, 10, seed=SEED, gear=gear)
        for floor in ("BASINTEE", "BASINRIM"):
            cases = tuple(f"BODY_{floor}_{mob}_{m}" for mob in paired.ORDER for m in withdraw.MODES)
            yield f"{gear}-{floor}", b.Test(version, "basin", cases, seed=SEED, gear=gear)


PLAN = dict(plan())
LIVE = {job: t for job, t in PLAN.items() if not job.endswith("OFF")}


def run(args):
    tests = dict(plan(args.version))

    def execute(job):
        spec = tests[job]
        folder = args.scratch / job
        options = ["--body-withdraw", "0"] if spec.series == "basin" else []
        with (args.scratch / f"{job}.log").open("xb") as out:
            subprocess.run([sys.executable, "-B", b.PROBE, args.run, b.release(args.version), folder,
                            *spec.args(), *options], stdout=out, stderr=subprocess.STDOUT, check=True)
        rows = b.read_test(folder, spec, job, b.signatures())
        samples = observe(folder, job, rows)
        print(job, len(rows), "trials,", len(samples), "equipment samples", flush=True)

    with ThreadPoolExecutor(args.jobs) as pool:
        pending = [pool.submit(execute, job) for job in args.only or LIVE]
    for task in pending:
        task.result()


def observe(folder, job, rows):
    if PLAN[job].series == "basin":
        check(not any(withdraw.walks(folder, job, 0).values()), job)
    else:
        digest = sha256((b.HERE / "deltas.csv.gz").read_bytes()).hexdigest()
        check((folder / "body-crops.sha256").read_text("ascii").strip() == digest, job)
    readings, health = [], defaultdict(list)
    with (folder / "server.log").open(encoding="utf8", errors="replace") as stream:
        for line in stream:
            if "BODY_GEAR " in line:
                scene, run, t, hp, left, capacity = line.split("BODY_GEAR ", 1)[1].split()
                readings.append(dict(key=f"{job}/{scene}/{run}", tick=t, hp=hp, left=left, capacity=capacity))
            if "BODY_PATH " in line:
                scene, run, t, *pos = line.split("BODY_PATH ", 1)[1].split()
                health[f"{job}/{scene}/{run}"].append((int(t), float(pos[6])))
    # Compare the sparse health/durability stream with the independently
    # logged path at every living tick, including the one before a death.
    sparse = {(s["key"], int(s["tick"])): float(s["hp"]) for s in readings}
    for r in rows:
        key, hp = b.sample_name(r), None
        trace = health.pop(key)
        check(len(trace) == int(r["ticks"]), key)
        for i, (tick, value) in enumerate(trace, 1):
            hp = sparse.get((key, i), hp)
            check(i == tick and hp == value, key)
    check(not health, job)
    return readings


def collect(scratch, out, version=b.NEW, *, tests=None, sums=None):
    if tests is None:
        tests = dict(plan(version))
    if sums is None:
        sums = b.signatures()
    games, starts, events, samples = [], [], [], []
    traces = {}
    for job, spec in tests.items():
        folder = scratch / job
        rows = b.read_test(folder, spec, job, sums)
        samples.extend(observe(folder, job, rows))
        traces.update(b.cover.collect(folder, job))
        starts.extend(paired.collect(folder, job, len(rows)))
        _, hits = b.detail(folder, rows)
        events.extend(hits)
        games.extend(rows)
    b.packed(out / "trials.csv.gz", b.data(b.FIELDS + b.ANNOTATED, games))
    b.packed(out / "cover.json.gz", json.dumps(traces, separators=(",", ":"), allow_nan=False).encode("ascii"))
    for name, data in [("starts", starts), ("events", events), ("readings", samples)]:
        b.packed(out / f"{name}.csv.gz", b.data(data[0].keys(), data))


def verify(folder, version=b.NEW, reference=None, *, tests=None, sums=None, outcomes=None):
    def read(name):
        return b.rows_of(gzip.decompress((folder / f"{name}.csv.gz").read_bytes()).decode("ascii"))

    rows, starts, readings = read("trials"), read("starts"), read("readings")
    traces = json.loads(gzip.decompress((folder / "cover.json.gz").read_bytes()))
    timing, by_pair = {}, {}
    if tests is None:
        tests = dict(plan(version))
    if sums is None:
        sums = b.signatures()
    expected = sum(len(s.cases) * s.lanes * s.cycles for s in tests.values())
    check(len(rows) == len(starts) == expected, "incomplete armor study")
    b.event_totals(rows, read("events"))
    trials, checks, summary = defaultdict(list), defaultdict(list), []
    info = {s["key"]: s for s in starts}
    cohorts, match, initial = defaultdict(list), {}, {}
    for s in readings:
        checks[s["key"]].append((int(s["tick"]), float(s["hp"]), int(s["left"]), int(s["capacity"])))
    for row in rows:
        key = b.sample_name(row)
        job = row["job"]
        spec, start = tests[job], info.pop(key)
        trials[job].append(row)
        deck = spec.series == "basin"
        check(int(start["seed"]) == spec.seed and start["resistControl"] == "0", key)
        phase = paired.check_start(start, row, key, withdraw.MODES if deck else None)
        floor, mob, mode = row["floor"], row["mob"], row["mode"]
        group = floor, mob, mode if deck else "FIGHT", row["run"]
        geo = tuple(row[k] for k in ("width", "height", "startX", "startZ", "mobX", "mobZ", "pace"))
        check(initial.setdefault(group, (phase, geo)) == (phase, geo), key)
        if reference is not None:
            check(reference.setdefault(group, (phase, geo)) == (phase, geo), key)
        history = checks.pop(key)
        capacity = history[0][3]
        check(capacity > 0 and history[0] == (1, 40, capacity if spec.gear == "armor" else 0, capacity), key)
        last = int(row["ticks"])
        lost = int(row["lost"])
        check(history[-1][0] <= last and (lost or history[-1][0] == last), key)
        for prev, curr in zip(history, history[1:]):
            check(curr[3] == capacity and curr[0] > prev[0] and 0 <= curr[2] <= prev[2]
                  and 0 < curr[1] <= 40, (key, curr))
        hp = 0 if lost else history[-1][1]
        trace = traces.pop(key)
        check(trace["start"] == [int(start[k]) for k in ("owner", "wolf", "foe", "seed")], key)
        check([p[0] for p in trace["state"]] == list(range(1, last+1)), key)
        check(len(trace["hit"]) == int(row["ownerHits"]) and
              all(1 <= hit[0] <= (300 if deck else 110) for hit in trace["hit"]), key)
        first = trace["hit"][0][0] if trace["hit"] else -1
        attacks = [h[0] for h in trace["hit"] if h[2] == "FOE" and h[3] > 0]
        burns = [h[0] for h in trace["hit"] if h[1] in ("LAVA", "FIRE", "FIRE_TICK") and h[3] > 0]
        escape = next((p[0] for p in trace["state"] if p[3] == "escape"), -1)
        timing[key] = dict(key=key, version=version, gear=spec.gear, mode=mode, floor=floor, mob=mob,
                           run=row["run"], hit=int(row["firstHit"]), leave=escape, heat=int(row["heatAt"]),
                           ownerFirst=first, broken=next((t for t, _, left, _ in history
                                                         if spec.gear == "armor" and not left), -1),
                           endHP=hp, lastDurability=history[-1][2], lastTick=last)
        by_pair[floor, mob, mode, row["run"], spec.gear] = timing[key]
        broken = spec.gear == "armor" and not history[-1][2]
        stats = dict(n=1, lower=int(int(row["cliff"]) > 0), lava=int(int(row["lavaTicks"]) > 0),
                     escape20=int(0 < escape <= 20), owner110=int(0 < first <= 110),
                     portFirst=int(0 < int(row["firstPort"]) < first), heat110=int(0 < int(row["heatAt"]) <= 110),
                     late=int(lost and last < first), lost110=int(lost and last <= 110),
                     longLava=int(int(row["lavaTicks"]) >= 20), lavaTicks=int(row["lavaTicks"]),
                     full=int(hp == 40 and int(row["lavaTicks"]) > 0),
                     hpUnder=int(hp > 0 and float(row["lastY"]) < -3),
                     wornOut=int(broken and lost), nominal=float(row["wolfDamage"]),
                     afterKnock=int(int(row["knockBefore"]) > 0 and int(row["lavaTicks"]) > 0),
                     hazard=int(paired.injuries(row)), hit=int(hp < 40), loss=40-hp, deaths=lost,
                     owner=int(int(row["ownerHits"]) > 0), worn=int(history[0][2] > history[-1][2]),
                     ownerDirect=int(bool(attacks)), ownerHeat=int(bool(burns)),
                     directThenHeat=int(bool(attacks and burns) and attacks[0] < burns[0]),
                     broken=int(broken), ports=int(int(row["ports"]) > 0))
        match[floor, mob, mode, row["run"], spec.gear] = stats
        for label in (mob, "ALL"):
            cohorts[floor, label, mode, spec.gear].append((stats, (floor, mob, mode, row["run"])))
    check(not traces and not info and not checks and len(match) == len(rows)
          and len(initial) == 1080, "unpaired gear trials")
    for job, spec in tests.items():
        b.check_trial_set(trials[job], job, spec, sums)
    if outcomes is not None:
        # Both sides wear a fresh coat in the independent retreat comparison.
        # The caller matches the two builds, instead of comparing to bare wolves.
        outcomes.update(match)
        return
    for (floor, mob, mode, gear), games in cohorts.items():
        totals = {k: sum(a[k] for a, _ in games) for k in games[0][0]}
        for field in ("loss", "nominal"):
            totals[field] = round(totals[field] / totals["n"], 2)
        for field in ("hit", "leave", "heat"):
            moments = [by_pair[pair + (gear,)][field] for _, pair in games]
            valid = [t for t in moments if t > 0]
            totals[field + "Count"] = len(valid)
            totals[field + "Median"] = median(valid) if valid else None
        other = "bare" if gear == "armor" else "armor"
        for field in ("lava", "deaths", "owner"):
            totals[field+"Only"] = sum(a[field] and not match[pair + (other,)][field] for a, pair in games)
        summary.append(dict(version=version, floor=floor, mob=mob, mode=mode, gear=gear, **totals))
    (folder / "summary.csv").write_bytes(b.data(summary[0].keys(), summary))
    (folder / "timing.csv").write_bytes(b.data(next(iter(timing.values())).keys(), timing.values()))
    print(len(rows), "matched armor trials checked")
    return summary


def combined(folder):
    reference = {}
    data = verify(folder, b.NEW, reference)
    if (folder / b.BASE / "trials.csv.gz").exists():
        data.extend(verify(folder / b.BASE, b.BASE, reference))
    (folder / "comparison.csv").write_bytes(b.data(data[0].keys(), data))
    return data


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--run", type=Path, metavar="PAPER")
    action.add_argument("--collect", action="store_true")
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--out", type=Path, default=HERE)
    parser.add_argument("--version", choices=(b.BASE, b.NEW), default=b.NEW)
    parser.add_argument("--only", nargs="+", choices=LIVE)
    parser.add_argument("--jobs", type=int, default=1, choices=range(1, 9))
    args = parser.parse_args()
    if args.version == b.BASE:
        args.out = args.out / b.BASE
    if args.run or args.collect:
        if not args.scratch:
            parser.error("use a separate server folder")
        args.scratch.mkdir(exist_ok=True, parents=True)
    if args.run:
        run(args)
    elif args.collect and not (args.scratch / "bare-FIGHTOFF" / "trials.csv").is_file():
        jobs = dict(plan(args.version))
        subset = {name: jobs[name] for name in args.only or LIVE}
        dest = args.out / "physical"
        if args.only:
            b.live_results(args.scratch, dest, subset)
        else:
            dest.mkdir(parents=True, exist_ok=True)
            collect(args.scratch, dest, args.version, tests=subset)
            verify(dest, args.version, tests=subset)
    else:
        if args.collect:
            args.out.mkdir(parents=True, exist_ok=True)
            collect(args.scratch, args.out, args.version)
        if args.version == b.BASE:
            verify(args.out, args.version)
        else:
            combined(args.out)
