"""Compare two fixed releases on new Nether snapshots. Never read a result to choose a site."""
import argparse
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
import gzip
from hashlib import sha256
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory

import bodies as b
from bodies import check, repeat_delta as paired, select_delta

HERE = Path(__file__).resolve().parent / "holdout"
SEEDS = (17711, 28657, 46368, 75025)
VERSIONS = b.BASE, b.NEW


def jobs():
    for seed in SEEDS:
        for mode in ("crossing", "FIGHT"):
            for version in VERSIONS:
                if mode == "crossing":
                    spec = b.Test(version, "crossing", b.scenes("NATURAL", ("PASS",)))
                else:
                    names = tuple(f"BODY_NATURAL_{mob}_{mode}" for mob in paired.ORDER)
                    spec = b.Test(version, "paired", names, 12, 10, seed=seed)
                yield f"{seed}-{mode}-{version}", (seed, spec)


PLAN = dict(jobs())


def sites(folder, seed):
    survey = select_delta.Area(folder / f"{seed}-survey.gz")
    crops = folder / f"{seed}-deltas.csv.gz"
    check(survey.seed == seed, ("wrong Nether", seed))
    with TemporaryDirectory() as dest:
        copy = Path(dest) / "independent.gz"
        survey.write(copy)
        check(gzip.decompress(copy.read_bytes()) == gzip.decompress(crops.read_bytes()), ("changed terrain", seed))
    lines = gzip.decompress(crops.read_bytes()).decode("ascii").splitlines()
    states = lines[0].split(";")
    locations = []
    for i, line in enumerate(lines[1:]):
        key, voxels = line.rsplit(",", 1)
        fields = list(map(int, key.split(",")))
        check(fields[:2] == [i, seed] and len(fields) == 12 and len(voxels) == 10000, (seed, i))
        check(all(0 <= ord(c)-65 < len(states) for c in set(voxels)), (seed, i))
        check(fields[9] in ((4, 5) if i < 12 else (3,)), (seed, i))
        locations.append(tuple(fields[2:5]))
    check(len(set(locations)) == len(locations) == 24, seed)
    return sha256(crops.read_bytes()).hexdigest()


def survey(args):
    args.out.mkdir(parents=True, exist_ok=True)
    for seed in SEEDS:
        folder = args.scratch / f"survey-{seed}"
        if not (folder / "survey.gz").exists():
            with (args.scratch / f"survey-{seed}.log").open("xb") as f:
                subprocess.run([sys.executable, "-B", b.PROBE, args.survey, b.release(b.NEW), folder,
                                "BODY_SURVEY", "--nether", "--repeat", "1", "--rate", "30",
                                "--survey-seed", str(seed)], stdout=f, stderr=subprocess.STDOUT, check=True)
        check((folder / "jar.sha256").read_text("ascii").strip() == b.signatures()[b.NEW], seed)
        area = select_delta.Area(folder / "survey.gz")
        check(area.seed == seed, seed)
        area.write(args.out / f"{seed}-deltas.csv.gz")
        shutil.copyfile(folder / "survey.gz", args.out / f"{seed}-survey.gz")


def run(args):
    def execute(job):
        seed, spec = PLAN[job]
        with (args.scratch / f"{job}.log").open("xb") as out:
            folder = args.scratch / job
            subprocess.run([sys.executable, "-B", b.PROBE, args.run, b.release(spec.version), folder,
                            *spec.args(), "--body-crops", args.out / f"{seed}-deltas.csv.gz"],
                           stdout=out, stderr=subprocess.STDOUT, check=True)
        rows = b.read_test(folder, spec, job, b.signatures())
        print(job, len(rows), "checked", flush=True)

    todo = args.only or list(PLAN)
    check(len(todo) == len(set(todo)), "repeated job")
    with ThreadPoolExecutor(args.jobs) as pool:
        pending = [pool.submit(execute, job) for job in todo]
    for task in pending:
        task.result()


def collect(scratch, out):
    rows, starts, events = [], [], []
    sums = b.signatures()
    for job, (seed, spec) in PLAN.items():
        folder = scratch / job
        group = b.read_test(folder, spec, job, sums)
        identity = (folder / "body-crops.sha256").read_text("ascii").strip()
        for r in group:
            r.update(world=seed, site=int(r["run"]) % 24, crops=identity)
        if spec.seed is not None:
            starts.extend(paired.collect(folder, job))
        _, impacts = b.detail(folder, group)
        events.extend(impacts)
        rows.extend(group)
    b.event_totals(rows, events)
    b.packed(out / "trials.csv.gz", b.data(b.FIELDS + b.ANNOTATED + ["world", "site", "crops"], rows))
    for name, data in (("starts", starts), ("events", events)):
        b.packed(out / f"{name}.csv.gz", b.data(data[0].keys(), data))


def crosscheck(folder):
    sums = b.signatures()
    stamps = {seed: sites(folder, seed) for seed in SEEDS}

    def read(name):
        return b.rows_of(gzip.decompress((folder / f"{name}.csv.gz").read_bytes()).decode("utf8"))

    rows, starts = read("trials"), read("starts")
    b.event_totals(rows, read("events"))
    bundle, beginnings = defaultdict(list), {}
    opened = {s["key"]: s for s in starts}
    check(len(opened) == len(starts) == 4800, "incorrect count of starts")
    for r in rows:
        job = r["job"]
        seed, spec = PLAN[job]
        bundle[job].append(r)
        run = int(r["run"])
        key = b.sample_name(r)
        check((int(r["world"]), int(r["site"]), r["crops"]) == (seed, run % 24, stamps[seed]), key)
        phase = "-"
        if spec.seed is not None:
            start = opened.pop(key)
            check(start["resistControl"] == "0" and int(start["seed"]) == seed, key)
            phase = paired.check_start(start, r, key)
        pos = tuple(r[k] for k in ("startX", "startZ", "mobX", "mobZ", "width", "height", "pace"))
        match = seed, r["series"], r["mob"], run
        check(beginnings.setdefault(match, (pos, phase)) == (pos, phase), (key, "mismatched start"))
    check(not opened and len(rows) == 5952, "missing row")
    for job, (_, spec) in PLAN.items():
        b.check_trial_set(bundle[job], job, spec, sums)
    return rows


def summary(rows):
    totals = defaultdict(list)
    paired_rows = {}
    for row in rows:
        v, world, mob, mode = (row[k] for k in ("version", "world", "mob", "mode"))
        paired_rows[v, world, mob, mode, row["run"]] = row
        for region in (world, "ALL"):
            for species in ((mob, "ALL") if mob != "EMPTY" else (mob,)):
                totals[region, species, mode, v].append(row)
    for (region, species, mode, v), batch in totals.items():
        alt = b.BASE if v == b.NEW else b.NEW

        def other(row, version, setup):
            return paired_rows[version, row["world"], row["mob"], setup, row["run"]]

        harmed = [r for r in batch if paired.injuries(r)]
        amounts = [sum(float(r[k]) for k in ("thermal", "magmablock", "fallDamage")) for r in harmed]
        yield dict(world=region, mob=species, mode=mode, version=v, **b.counts(batch),
                   totalHP=round(sum(amounts), 3), sixPlus=sum(x >= 6 for x in amounts),
                   affectedSites=len({(r["world"], r["site"]) for r in harmed}),
                   noOverlap=sum(int(r["touch"]) < 0 for r in harmed),
                   ownerThisVersion=sum(int(r["ownerHits"]) > 0 and not int(other(r, alt, mode)["ownerHits"])
                                        for r in batch),
                   deadThisVersion=sum(int(r["lost"]) and not int(other(r, alt, mode)["lost"]) for r in batch),
                   thisVersionOnly=sum(not paired.injuries(other(r, alt, mode)) for r in harmed))


def verify(folder):
    rows = crosscheck(folder)
    table = list(summary(rows))
    (folder / "summary.csv").write_bytes(b.data(table[0].keys(), table))
    print(len(rows), "cases on", len(SEEDS) * 24, "new basalt locations checked")
    return table


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--out", type=Path, default=HERE)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--run", type=Path, metavar="PAPER")
    action.add_argument("--survey", type=Path, metavar="PAPER")
    action.add_argument("--collect", action="store_true")
    parser.add_argument("--only", nargs="+", choices=PLAN)
    parser.add_argument("--jobs", type=int, default=1)
    args = parser.parse_args()
    if args.run or args.survey or args.collect:
        if not args.scratch:
            parser.error("A separate server scratch directory is required")
        args.scratch.mkdir(parents=True, exist_ok=True)
    if args.survey:
        survey(args)
    elif args.run:
        run(args)
    else:
        if args.collect:
            collect(args.scratch, args.out)
        verify(args.out)


if __name__ == "__main__":
    main()
