"""Repeat the existing owner-dodge and armored slope tests with the release JARs."""
import argparse
from collections import Counter
import json
from math import isfinite
from pathlib import Path
import sys
import impacts

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1] / "3.84.4"))
import trials
import collect

trials.VERSIONS.update(base="3.89.0", full="3.90.0")
trials.OPENING_MODES.add("base")
GROUPS = ("normal", "flat-long", "up-long", "down-long")
MODES = ("base", "full")
# New locations and sensor phases. Up and down share a seed within each batch.
FRESH = tuple(trials.Series(f"{grade}-{tag}", 16, 2, offset, 80, 521, seed, 229, 411,
                            sensor, MODES, armor=True, grade=grade)
              for tag, offset, seed, sensor in (("a", 246301, 18061, 6553), ("b", 289901, 31907, 9973))
              for grade in ("up", "down"))
trials.SUPPLEMENT = FRESH
EXTRA = tuple(group.label for group in FRESH)
JOBS = {key: (group, mode) for key, group, mode in trials.jobs()
        if group.label in GROUPS + EXTRA and mode in MODES}


def archive(verified, out, jobs):
    out.mkdir(parents=True, exist_ok=True)
    servers, outcomes = [], []
    for job in jobs:
        server, rows, _ = json.loads((verified / (job + ".json")).read_text("ascii"))
        servers.append(server)
        outcomes.extend(rows)
    collect.write(out / "servers.csv", servers)
    collect.write(out / "battles.csv", outcomes)
    losses = [row for job in jobs for row in impacts.resolve(verified.parent, job, outcomes)]
    impacts.verify(outcomes, losses)
    collect.write(out / "fatal.csv", losses)


def check(ok, context):
    if not ok:
        raise ValueError(str(context))


def verify(folder, groups=GROUPS):
    jobs = {k: v for k, v in JOBS.items() if v[0].label in groups}
    servers = collect.read(folder / "servers.csv")
    rows = collect.read(folder / "battles.csv")
    impacts.verify(rows, collect.read(folder / "fatal.csv"))
    check(Counter(s["job"] for s in servers) == Counter(jobs.keys()), "Unexpected test runs")
    check(len(rows) == sum(len(group.keys()) for group, _ in jobs.values()), "Incorrect count")
    for s in servers:
        group, mode = JOBS[s["job"]]
        check(s["version"] == trials.VERSIONS[mode] and
              s["sha256"] == trials.digest(trials.release(mode)) and
              s["args"] == " ".join(group.args()) and int(s["trials"]) == len(group.keys()), s["job"])
    summary = []
    for label in groups:
        pairs = []
        for mode in MODES:
            job = label + "-" + mode
            group = JOBS[job][0]
            matches = [r for r in rows if r["job"] == job]
            games = {(r["scene"], r["run"]): r for r in matches}
            check(len(matches) == len(games) and games.keys() == group.keys(), job)
            for r in matches:
                check(all(isfinite(float(r[k])) and float(r[k]) >= 0 for k in collect.METRICS), r)
                check(int(r["unsafe"]) == 0 and int(r["ownerDeaths"]) in (0, 1) and
                      int(r["wolfDeaths"]) == len(lost(r)), r)
                rider = r["scene"].startswith("RIDER")
                check(int(r["armor"]) == ((17 if group.armor else 2) if rider else (11 if group.armor else 0)), r)
            pairs.append(games)
        before, after = pairs
        for key in before:
            check(all(before[key][f] == after[key][f] for f in ("layout", "actors", "y", "armor")), (label, key))
        for mob in ("PIG", "RIDER", "ALL"):
            keys = sorted(k for k in before if mob == "ALL" or k[0].startswith(mob))
            for mode, games in zip(MODES, pairs):
                totals = {f: round(sum(float(games[k][f]) for k in keys), 3) for f in collect.METRICS}
                other = after if mode == "base" else before
                summary.append(dict(grade=label, mob=mob, version=trials.VERSIONS[mode], total=len(keys),
                                    onlyHere=sum(len(lost(games[k]) - lost(other[k])) for k in keys),
                                    moreOwnerHits=sum(int(games[k]["ownerHits"]) > int(other[k]["ownerHits"]) for k in keys),
                                    **totals))
    collect.write(folder / "summary.csv", summary)
    print(len(rows), "paired spear encounters checked across", len(servers), "server runs")


def lost(row):
    return {s.split("@")[0] for s in row["wolvesLost"].split("|") if s}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_mutually_exclusive_group()
    actions.add_argument("--run", type=Path, metavar="PAPER")
    actions.add_argument("--collect", action="store_true")
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--only", nargs="+", choices=JOBS)
    batch = parser.add_mutually_exclusive_group()
    batch.add_argument("--slopes-only", action="store_true", help="use the independent uphill/downhill repeat in repeat/")
    batch.add_argument("--fresh", action="store_true", help="two new paired seeds on both slopes in fresh/")
    parser.add_argument("--out", type=Path, default=HERE)
    args = parser.parse_args()
    if not __debug__:
        parser.error("Run without -O to enable validation")
    if (args.run or args.collect) and not args.scratch:
        parser.error("--scratch is required for a new measurement")
    if args.only and not args.run:
        parser.error("Select individual jobs only with --run")
    groups = ("up-long", "down-long") if args.slopes_only else GROUPS
    target = args.out / "repeat" if args.slopes_only else args.out
    if args.fresh:
        groups, target = EXTRA, args.out / "fresh"
    jobs = [k for k, (group, _) in JOBS.items() if group.label in groups]
    if args.only and not set(args.only).issubset(jobs):
        parser.error("Each selected job must belong to this test batch")
    if args.run:
        trials.run(args.run, args.scratch, args.only or jobs)
        return
    if args.collect:
        collect.process(args.scratch, args.scratch / "verified", jobs)
        archive(args.scratch / "verified", target, jobs)
    verify(target, groups)


if __name__ == "__main__":
    main()
