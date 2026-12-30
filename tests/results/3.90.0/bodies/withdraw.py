"""Pair three owner reactions on the same narrow bridge above a wide pool."""
import argparse
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
import gzip
import json
from pathlib import Path
import subprocess
import sys

import bodies as b
from bodies import check, repeat_delta as paired, cover

HERE = Path(__file__).resolve().parent / "withdraw"
MODES = ("FIGHT", "HUNT")
WHEN = (1, 0, 111)
PLATFORMS = {"long": 9, "wide": 21, "both": 63}
SEED = 46416
PLAN = {f"{floor}-{at}": (at, b.Test(b.NEW, "basin",
        tuple(f"BODY_{floor}_{m}_{mode}" for m in paired.ORDER for mode in MODES), seed=SEED))
        for at in WHEN for floor in ("BASINTEE", "BASINRIM")}


def run(args):
    def execute(job):
        at, spec = PLAN[job]
        folder = args.scratch / job
        change = ["--body-deck", args.deck] if args.deck else []
        with (args.scratch / f"{job}.log").open("xb") as output:
            subprocess.run([sys.executable, "-B", b.PROBE, args.run, b.release(b.NEW), folder,
                            *spec.args(), "--body-withdraw", str(at), *change],
                           stdout=output, stderr=subprocess.STDOUT, check=True)
        sample = b.read_test(folder, spec, job, b.signatures())
        steps = walks(folder, job, at, args.deck)
        print(job, len(sample), "checked", sum(n == 20 for n in steps.values()), "walks completed", flush=True)

    with ThreadPoolExecutor(args.jobs) as pool:
        pending = [pool.submit(execute, job) for job in args.only or PLAN]
    for task in pending:
        task.result()


def walks(folder, job, at, deck=None):
    check(int((folder / "body-withdraw.txt").read_text("ascii")) == at, job)
    marker = folder / "body-deck.txt"
    check((marker.read_text("ascii").strip() if marker.exists() else None) == deck, job)
    result, layouts = {}, set()
    with (folder / "server.log").open(encoding="utf8", errors="replace") as src:
        for line in src:
            if "BODY_DECK " in line:
                kind, run, layout, cells = line.split("BODY_DECK ", 1)[1].split()
                key = f"{job}/{kind}/{run}"
                check(layout == deck and int(cells) == PLATFORMS[deck] and key not in layouts, key)
                layouts.add(key)
            if "BODY_WALK " in line:
                kind, run, start, steps = line.split("BODY_WALK ", 1)[1].split()
                key = f"{job}/{kind}/{run}"
                check(key not in result and int(start) == at, key)
                result[key] = int(steps)
    check(len(result) == 240 and layouts == (set(result) if deck else set()), job)
    return result


def collect(scratch, out, deck=None):
    rows, hits, traces, starts = [], [], {}, []
    sums = b.signatures()
    for job, (at, spec) in PLAN.items():
        folder = scratch / job
        sample = b.read_test(folder, spec, job, sums)
        steps = walks(folder, job, at, deck)
        for r in sample:
            r.update(start=at, steps=steps[b.sample_name(r)], deck=deck or "plain", tiles=PLATFORMS.get(deck, 3))
        _, damage = b.detail(folder, sample)
        hits.extend(damage)
        rows.extend(sample)
        traces.update(cover.collect(folder, job))
        starts.extend(paired.collect(folder, job, len(sample)))
    b.packed(out / "trials.csv.gz", b.data(b.FIELDS + b.ANNOTATED + ["start", "steps", "deck", "tiles"], rows))
    b.packed(out / "events.csv.gz", b.data(hits[0].keys(), hits))
    b.packed(out / "starts.csv.gz", b.data(starts[0].keys(), starts))
    b.packed(out / "cover.json.gz", json.dumps(traces, separators=(",", ":"), allow_nan=False).encode("ascii"))


def verify(folder, deck=None, reference=None):
    def read(name):
        return b.rows_of(gzip.decompress((folder / f"{name}.csv.gz").read_bytes()).decode("utf8"))

    rows, starts = read("trials"), read("starts")
    check(len(rows) == len(starts) == 1440, "missing walks")
    b.event_totals(rows, read("events"))
    details = cover.verify(folder, rows, b.sample_name)
    info = {s["key"]: s for s in starts}
    traces = json.loads(gzip.decompress((folder / "cover.json.gz").read_bytes()))
    jobs, positions, cases = defaultdict(list), {}, {}
    for r in rows:
        job, mode, mob, run = r["job"], r["mode"], r["mob"], int(r["run"])
        at, spec = PLAN[job]
        jobs[job].append(r)
        name = b.sample_name(r)
        check(r["deck"] == (deck or "plain") and int(r["tiles"]) == PLATFORMS.get(deck, 3), name)
        s = info.pop(name)
        check(int(s["seed"]) == SEED and int(r["start"]) == at and int(s["resistControl"]) == 0, name)
        phase = paired.check_start(s, r, name, MODES)
        key = r["floor"], mode, mob, run
        geo = tuple(r[k] for k in ("width", "height", "startX", "startZ", "mobX", "mobZ", "pace"))
        check(positions.setdefault(key, (phase, geo)) == (phase, geo), name)
        if reference is not None:
            check(reference.setdefault(key, (phase, geo)) == (phase, geo), name)
        trace = traces[name]
        check(trace["start"] == [int(s[k]) for k in ("owner", "wolf", "foe", "seed")], name)
        steps = int(r["steps"])
        check(0 <= steps <= (20 if at else 0), name)
        for event in trace["hit"] + trace.get("push", []):
            check(not steps or event[0] >= at + steps - 1, name)
        cases[(at, *key)] = (steps, name)
    check(not info and len(positions) == 480, "missing paired bridge starts")
    for job, (_, spec) in PLAN.items():
        b.check_trial_set(jobs[job], job, spec, b.signatures())

    # cover.verify preserves the order of cover.json.gz. Check against the
    # corresponding trial before combining motion and impacts.
    times, index = defaultdict(list), {}
    for key, g in zip(traces, details, strict=True):
        at = int(key.split("/", 1)[0].split("-")[-1])
        identity = at, g["floor"], g["mode"], g["mob"], g["run"]
        steps, name = cases[identity]
        check(key == name, key)
        g.update(start=at, steps=steps)
        times[at].append(g)
        index[identity] = g
    summary = []
    for at in WHEN:
        for row in cover.basin_results(times[at]):
            games = [g for g in times[at] if g["mode"] == row["mode"] and row["floor"] in ("ALL", g["floor"])
                     and row["mob"] in ("ALL", g["mob"])]
            static = [index[0, g["floor"], g["mode"], g["mob"], g["run"]] for g in games]
            check(len(games) == row["n"], row)
            row.update(start=at, deck=deck or "plain", complete=sum(g["steps"] == 20 for g in games),
                       changedBefore=sum((0 < g["firstOwnerHit"] <= 110) != (0 < c["firstOwnerHit"] <= 110)
                                         for g, c in zip(games, static)),
                       heatAny=sum(g["ownerHeat"] for g in games),
                       directThenHeat=sum(g["directThenHeat"] for g in games),
                       pushedThenHeat=sum(g["pushedThenHeat"] for g in games),
                       addedDeaths=sum(g["lost"] and not c["lost"] for g, c in zip(games, static)),
                       avoidedDeaths=sum(not g["lost"] and c["lost"] for g, c in zip(games, static)))
            summary.append(row)
    (folder / "summary.csv").write_bytes(b.data(summary[0].keys(), summary))
    print("Verified", len(rows), "fight and retreat tests")
    return summary


def combined(folder):
    reference = {}
    rows = verify(folder, reference=reference)
    for deck in PLATFORMS:
        if (folder / deck / "trials.csv.gz").exists():
            rows.extend(verify(folder / deck, deck, reference))
    (folder / "comparison.csv").write_bytes(b.data(rows[0].keys(), rows))
    return rows


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--scratch", type=Path)
    p.add_argument("--run", type=Path)
    p.add_argument("--only", choices=PLAN, nargs="+")
    p.add_argument("--deck", choices=PLATFORMS, help="change only the bridge behind the owner")
    p.add_argument("--jobs", type=int, default=1)
    p.add_argument("--collect", action="store_true")
    p.add_argument("--out", type=Path, default=HERE)
    args = p.parse_args()
    if args.deck:
        args.out = args.out / args.deck
    if (args.run or args.collect) and not args.scratch:
        p.error("provide --scratch for Paper output")
    if args.run:
        args.scratch.mkdir(exist_ok=True, parents=True)
        run(args)
    elif args.collect:
        args.out.mkdir(exist_ok=True, parents=True)
        collect(args.scratch, args.out, args.deck)
        verify(args.out, args.deck)
    else:
        if args.deck:
            verify(args.out, args.deck)
        else:
            combined(args.out)
