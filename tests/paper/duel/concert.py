"""Compare a pack with and without combat.concert against the same numbered opponents, several servers at a time."""
from argparse import ArgumentParser, Namespace
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import csv
import math
import statistics

import run

MEASURES = "hits1 sweeps1 bites1 hits2 sweeps2 bites2 rear entries soloFront stuck nearest away ports first burns falls".split()


def pairs(rows):
    seeds = {}
    for row in rows:
        seeds.setdefault((row["kind"], int(row["wolves"]), int(row["seed"])), {})[row["scene"][:3]] = row
    groups = {}
    for (kind, wolves, _), arms in sorted(seeds.items()):
        if {"off", "new"} <= arms.keys():
            groups.setdefault((kind, wolves), []).append((arms["off"], arms["new"]))
    return groups


def report(rows):
    for (kind, wolves), group in pairs(rows).items():
        print(f"\n{kind}, {wolves} wolves, {len(group)} pairs")
        for name in MEASURES:
            before, after = ([float(p[i][name]) for p in group] for i in (0, 1))
            gap = [b - a for a, b in zip(before, after)]
            margin = 1.96 * statistics.stdev(gap) / math.sqrt(len(gap)) if len(gap) > 1 else 0
            print(f"  {name:10} {statistics.mean(before):7.2f} -> {statistics.mean(after):7.2f}  ({statistics.mean(gap):+.2f} +- {margin:.2f})")


def fates(ends):
    """Who was left standing in the rounds with real health."""
    groups = {}
    for scene, kind, wolves, _, winner, ticks, left, health, _ in ends:
        groups.setdefault((scene[:3], kind, wolves), []).append((winner, int(ticks), int(left), float(health)))
    for key, group in sorted(groups.items()):
        won = {name: sum(g[0] == name for g in group) for name in ("wolves", "player", "none")}
        ticks, left, health = (statistics.mean(g[i] for g in group) for i in (1, 2, 3))
        print(*key, won, f"after {ticks / 20:.0f}s, wolves left {left:.2f}, player health {health:.1f}")


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("jar", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--begin", type=int, default=0)
    parser.add_argument("--size", type=int, default=20)
    parser.add_argument("--wolves", default="4")
    parser.add_argument("--kinds", default="open,pool,trap")
    parser.add_argument("--arms", default="off,new")
    parser.add_argument("--trace", action="store_true")
    parser.add_argument("--broad-floor", action="store_true", help="extend the flat test ground and record its margins")
    parser.add_argument("--local-guards", action="store_true", help="disable long guard dispatch for a control")
    parser.add_argument("--no-skirmish", action="store_true", help="keep the ordinary siege in a guard battle")
    parser.add_argument("--mortal", choices="none leather iron diamond netherite best".split(),
                        help="wolves with 40 health against a swordsman in this armor, until one side is dead")
    parser.add_argument("--jobs", type=int, default=3)
    args = parser.parse_args()
    args.out.mkdir(parents=True)

    ends = []

    def one(job):
        kind, wolves = job
        arms = args.arms.split(",")
        scenes = ",".join(arm + kind + str(seed) for seed in range(args.begin, args.begin + args.size)
                          for arm in (arms[::-1] if seed % 2 else arms))
        out = args.out / f"{kind}-{wolves}"
        try:
            run.run(Namespace(paper=args.paper, jar=args.jar, out=out, scenes=scenes, repeat=1, plan=None, concert=True,
                              realtime=False, trace=args.trace, guard=False, wolves=wolves, solo=False, mortal=args.mortal,
                              local_guards=args.local_guards, no_skirmish=args.no_skirmish,
                              broad_floor=args.broad_floor,
                              rush=False, tracking=False, recovery=False, pressure=False, corners=False, piles=False))
        except RuntimeError as problem:
            # A server without network access logs a failed version check as an error.
            print(problem)
        text = (out / "server.log").read_text(encoding="utf8", errors="replace")
        ends.extend(line.split("DUELCHECK mortal ")[1].split(",") for line in text.splitlines() if "DUELCHECK mortal " in line)
        header = "scene seed kind wolves".split() + MEASURES
        return [dict(zip(header, line.split("DUELCHECK result ")[1].split(","))) for line in text.splitlines()
                if "DUELCHECK result " in line]

    jobs = [(k, int(n)) for k in args.kinds.split(",") for n in args.wolves.split(",")]
    with ThreadPoolExecutor(args.jobs) as pool:
        rows = [row for part in pool.map(one, jobs) for row in part]
    if not rows:
        raise SystemExit("No results")
    with (args.out / "all.csv").open("w", encoding="utf8", newline="") as f:
        writer = csv.DictWriter(f, rows[0].keys())
        writer.writeheader()
        writer.writerows(rows)
    fates(ends)
    if len(args.arms.split(",")) == 2:
        report(rows)
    else:
        for kind in sorted({(r["kind"], r["wolves"]) for r in rows}):
            group = [r for r in rows if (r["kind"], r["wolves"]) == kind]
            print(kind, len(group), {m: round(statistics.mean(float(r[m]) for r in group), 2) for m in MEASURES})


if __name__ == "__main__":
    main()
