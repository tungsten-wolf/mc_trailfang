"""Bridge sides, with an equally wide but unprotected floor as a control."""
import argparse
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
import gzip
import json
from pathlib import Path
from statistics import median
import subprocess
import sys

import bodies as b
from bodies import check, repeat_delta as paired

HERE = b.HERE / "rails"
SEEDS = (91381, 6043)
VERSIONS = (b.BASE, b.NEW)
MODES = ("FIGHT", "HUNT", "PASS")
# Expected standing height of the rim, and lateral clearance at deck level
# in the middle of the span. A wall has posts at its two ends.
RAILS = {
    "OPEN": (0, 3), "DECK": (0, 5), "SLAB": (.5, 3), "CURB": (1, 3),
    "BARS": (1, 3.875), "FENCE": (1.5, 3.75), "WALL": (1.5, 3.625),
    "DOUBLE": (2, 3), "TRIPLE": (3, 3),
}
COUNT = 24
CASES = tuple("BODY_" + ("CROSSWIDE" if m == "PASS" else "WIDE") + "_" + mob + "_" + m
              for mob in paired.ORDER for m in MODES)
PLAN = {f"{s}-{k}-{v}": (k, b.Test(v, "rails", CASES, seed=s))
        for s in SEEDS for k in RAILS for v in VERSIONS}


def run(args):
    def execute(job):
        rail, spec = PLAN[job]
        folder = args.scratch / job
        with (args.scratch / f"{job}.log").open("xb") as out:
            subprocess.run([sys.executable, "-B", b.PROBE, args.run, b.release(spec.version), folder,
                            *spec.args(), "--body-rail", rail], stdout=out, stderr=subprocess.STDOUT, check=True)
        rows = b.read_test(folder, spec, job, b.signatures())
        stamps, _ = details(folder, job)
        check(len(stamps) == len(rows) and all(t["rail"] == rail for t in stamps.values()), job)
        print(job, len(rows), "trials", stamps[b.sample_name(rows[0])], flush=True)

    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        tasks = [pool.submit(execute, job) for job in args.only or PLAN]
    for task in tasks:
        task.result()


def details(folder, job):
    stamps, crossings = {}, defaultdict(list)
    with (folder / "server.log").open(encoding="utf8", errors="replace") as stream:
        for line in stream:
            if "BODY_RAIL " in line:
                scene, run, rail, height, width = line.split("BODY_RAIL ", 1)[1].split()
                key = f"{job}/{scene}/{run}"
                check(key not in stamps, key)
                stamps[key] = dict(rail=rail, railHeight=height, widthAtFoot=width)
            if "BODY_PATH " in line and "_PASS " in line:
                scene, run, t, x, y, z, _, _, _, _, ground, *_ = line.split("BODY_PATH ", 1)[1].split()
                crossings[f"{job}/{scene}/{run}"].append([int(t), float(x), float(y), float(z), int(ground)])
    return stamps, crossings


def collect(scratch, out):
    trials, events, starts, owners, floor_paths = [], [], [], {}, {}
    sums = b.signatures()
    for job, (rail, spec) in PLAN.items():
        folder = scratch / job
        check((folder / "body-rail.txt").read_text("ascii").strip() == rail, job)
        rows = b.read_test(folder, spec, job, sums)
        evidence, crossing = details(folder, job)
        hits = b.cover.collect(folder, job)
        for row in rows:
            key = b.sample_name(row)
            row.update(evidence.pop(key))
            owners[key] = hits.pop(key)["hit"]
        check(not evidence and not hits, job)
        starts.extend(paired.collect(folder, job, size=len(rows)))
        floor_paths.update(crossing)
        _, damage = b.detail(folder, rows)
        events.extend(damage)
        trials.extend(rows)
        print(job, "checked", flush=True)
    out.mkdir(exist_ok=True, parents=True)
    columns = b.FIELDS + b.ANNOTATED + ["rail", "railHeight", "widthAtFoot"]
    b.packed(out / "trials.csv.gz", b.data(columns, trials))
    for file, table in [("events", events), ("starts", starts)]:
        b.packed(out / (file + ".csv.gz"), b.data(table[0].keys(), table))
    for file, obj in [("owners", owners), ("pass", floor_paths)]:
        b.packed(out / (file + ".json.gz"), json.dumps(obj, separators=(",", ":"), allow_nan=False).encode("ascii"))

def audit(folder):
    def read(name):
        return b.rows_of(gzip.decompress((folder / f"{name}.csv.gz").read_bytes()).decode("ascii"))

    rows, starts = read("trials"), read("starts")
    b.event_totals(rows, read("events"))
    owner = json.loads(gzip.decompress((folder / "owners.json.gz").read_bytes()))
    paths = json.loads(gzip.decompress((folder / "pass.json.gz").read_bytes()))
    metadata = {x["key"]: x for x in starts}
    check(len(rows) == len(metadata) == len(starts), folder)
    origins, groups, matches = {}, defaultdict(list), {}
    for r in rows:
        groups[r["job"]].append(r)
    check(groups.keys() == PLAN.keys(), groups.keys() ^ PLAN.keys())
    sums = b.signatures()
    for job, (rail, spec) in PLAN.items():
        b.check_trial_set(groups[job], job, spec, sums)
        for r in groups[job]:
            key = b.sample_name(r)
            check(r["rail"] == rail and (float(r["railHeight"]), float(r["widthAtFoot"])) == RAILS[rail], key)
            phase = metadata.pop(key)
            check(int(phase["seed"]) == spec.seed and phase["resistControl"] == "0", key)
            sensors = paired.check_start(phase, r, key, MODES)
            layout = (spec.seed, r["mob"], r["mode"], int(r["run"]))
            initial = tuple(r[k] for k in ("startX", "startZ", "mobX", "mobZ", "width", "height", "pace"))
            check(origins.setdefault(layout, (sensors, initial)) == (sensors, initial), key)
            hurt = owner.pop(key)
            check(len(hurt) == int(r["ownerHits"]) and all(1 <= h[0] <= 110 and h[3] > 0 for h in hurt), key)
            crossing, port = -1, int(r["firstPort"])
            check((port > 0) == (int(r["ports"]) > 0), key)
            if r["mode"] == "PASS":
                trail = paths.pop(key)
                check([p[0] for p in trail] == list(range(1, int(r["ticks"])+1)), key)
                check(min(p[2] for p in trail) == float(r["minY"]), key)
                crossing = next((t for t, x, y, z, g in trail
                                 if 14 <= x < 23 and abs(y) < .04 and abs(z) <= 6.5 and g), -1)
            stats = dict(n=1, contact=int(r["touch"]) > 0, fall=int(r["fallAt"]) > 0,
                         lower=int(r["cliff"]) > 0, hazard=paired.injuries(r), deaths=int(r["dead"]),
                         lava=int(r["lavaTicks"]) > 0, heat=float(r["thermal"]) > 0, ports=port > 0,
                         owner=bool(hurt), ownerHeat=any(h[1] in ("LAVA", "FIRE", "FIRE_TICK") for h in hurt),
                         ownerDirect=any(h[2] == "FOE" for h in hurt), direct=int(r["direct"]) > 0,
                         bites=int(r["bites"]), cross=crossing if crossing > 0 and (port < 0 or port > crossing) else 0)
            matches[(spec.version, rail, *layout)] = stats
    check(not paths and not owner and not metadata, "unmatched traces")
    return matches


def verify(folder):
    games = audit(folder)
    groups = defaultdict(list)
    for (version, rail, seed, mob, mode, run), event in games.items():
        for s in (seed, "ALL"):
            for species in (mob, "ALL"):
                groups[version, rail, s, species, mode].append((seed, mob, run, event))
    table, changes = [], []
    for (version, rail, seed, mob, mode), group in groups.items():
        stamp = dict(version=version, rail=rail, seed=str(seed), mob=mob, mode=mode)
        gameset = [q[-1] for q in group]
        crossings = [r["cross"] for r in gameset if r["cross"]]
        totals = {k: sum(r[k] for r in gameset) for k in gameset[0] if k != "cross"}
        height, width = RAILS[rail]
        table.append(dict(**stamp, height=height, width=width, **totals,
                          walked=len(crossings), median=median(crossings) if crossings else -1))
        if seed != "ALL":
            continue
        for old, rim in ((version, "OPEN"), (version, "DECK"), (b.BASE, rail)):
            if (old, rim) == (version, rail):
                continue
            pairs = [(games[old, rim, s, kind, mode, run], r) for s, kind, run, r in group]
            cell = dict(**stamp, baseline=old, baseRail=rim, n=len(pairs))
            for k in ("hazard", "lava", "deaths", "owner", "ports", "cross"):
                cell[k + "Old"] = sum(bool(a[k]) and not c[k] for a, c in pairs)
                cell[k + "New"] = sum(bool(c[k]) and not a[k] for a, c in pairs)
                cell[k + "Both"] = sum(bool(a[k] and c[k]) for a, c in pairs)
            changes.append(cell)
    (folder / "summary.csv").write_bytes(b.data(table[0].keys(), table))
    (folder / "changes.csv").write_bytes(b.data(changes[0].keys(), changes))
    print(len(games), "paired bridge and railing trials verified")
    return table


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--run", type=Path, metavar="PAPER")
    action.add_argument("--collect", action="store_true")
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--out", type=Path, default=HERE)
    parser.add_argument("--only", nargs="+", choices=PLAN)
    parser.add_argument("--jobs", type=int, default=1, choices=range(1, 9))
    args = parser.parse_args()
    if args.run or args.collect:
        if not args.scratch:
            parser.error("--scratch is required")
        args.scratch.mkdir(exist_ok=True, parents=True)
    if args.run:
        run(args)
    else:
        if args.only:
            parser.error("--only requires --run")
        if args.collect:
            collect(args.scratch, args.out)
        verify(args.out)


if __name__ == "__main__":
    main()
