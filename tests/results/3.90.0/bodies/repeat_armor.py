"""Repeat the armor decision on two new actor seeds, with normal contact and fresh gear."""
import argparse
from collections import defaultdict
from dataclasses import replace
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

import bodies as b
from bodies import check
import coats
from shoulder import BEFORE, signatures

HERE = b.HERE / "armor-repeat"
SEEDS = 60817, 173941
VERSIONS = BEFORE, b.NEW
JOBS = "armor-BASINTEE", "armor-BASINRIM", "armor-FIGHT"
FIELDS = ("n", "owner", "ownerDirect", "ownerHeat", "lava", "deaths", "ports", "hazard", "hit", "worn", "escape20")


def tests(seed, version):
    return {k: replace(coats.PLAN[k], seed=seed, version=version) for k in JOBS}


def run(paper, scratch):
    with TemporaryDirectory() as work:
        jar = Path(work) / "comparison.jar"
        subprocess.run([sys.executable, "-B", b.HERE.parent / "guards/fixed.py", jar, "--before-armor"], check=True)
        for seed in SEEDS:
            for version in VERSIONS:
                dest = scratch / f"{seed}-{version}"
                dest.mkdir()
                for job, spec in tests(seed, version).items():
                    options = ["--body-withdraw", "0"] if spec.series == "basin" else []
                    with (dest / f"{job}.log").open("xb") as log:
                        subprocess.run([sys.executable, "-B", b.PROBE, paper,
                                        jar if version == BEFORE else b.release(version), dest / job,
                                        *spec.args(), *options], stdout=log, stderr=subprocess.STDOUT, check=True)
                    print(seed, version, job, "complete", flush=True)


def collect(scratch, out):
    for seed in SEEDS:
        for version in VERSIONS:
            name = f"{seed}-{version}"
            folder = out / name
            folder.mkdir(parents=True, exist_ok=True)
            coats.collect(scratch / name, folder, version, tests=tests(seed, version), sums=signatures())


def verify(folder):
    table = []
    for seed in SEEDS:
        reference, grouped = {}, defaultdict(list)
        games = {version: {} for version in VERSIONS}
        for version in VERSIONS:
            coats.verify(folder / f"{seed}-{version}", version, reference, tests=tests(seed, version),
                         sums=signatures(), outcomes=games[version])
        check(games[BEFORE].keys() == games[b.NEW].keys() and len(games[b.NEW]) == 1080, seed)
        for key, result in games[b.NEW].items():
            floor, mob, _, _, gear = key
            check(gear == "armor", key)
            region = "NATURAL" if floor == "NATURAL" else "BRIDGE"
            for tag in (mob, "ALL"):
                grouped[region, tag].append((games[BEFORE][key], result))
        for (area, mob), rows in grouped.items():
            for i, version in enumerate(VERSIONS):
                totals = {k: sum(pair[i][k] for pair in rows) for k in FIELDS}
                for k in ("owner", "deaths", "lava"):
                    totals[k + "Only"] = sum(pair[i][k] and not pair[1-i][k] for pair in rows)
                table.append(dict(seed=seed, area=area, mob=mob, version=version, **totals))
    (folder / "summary.csv").write_bytes(b.data(table[0].keys(), table))
    print(sum(r["n"] for r in table if r["mob"] == "ALL"), "repeat armor trials checked")
    return table


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--run", type=Path, metavar="PAPER")
    action.add_argument("--collect", action="store_true")
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--out", type=Path, default=HERE)
    args = parser.parse_args()
    if args.run or args.collect:
        if not args.scratch:
            parser.error("use a clean --scratch directory")
        args.scratch.mkdir(exist_ok=True, parents=True)
    if args.run:
        run(args.run, args.scratch)
    else:
        if args.collect:
            collect(args.scratch, args.out)
        verify(args.out)
