"""Water scenes with real health (WaterChecks), several servers at a time. Prints one line per kind and pack size."""
from argparse import ArgumentParser, Namespace
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import csv
import statistics

import run

KINDS = ("hold,holdWeed,raid,raidWeed,escort,escortWeed,chase,chaseWeed,lip,lipWeed,shore,shoreWeed,river,riverWeed,boat,dive,diveWeed,"
         "flee,fleeWeed,drowned,drownedWeed,trident,guardian,deep,post,ice,climb,climbWeed,land,landWeed")
HEADER = "scene kind wolves seed end ticks lost foeLoss ownerLoss wolfLoss bites blows wetBlows ownerBlows firstBite drowned air ports climb slips".split()


def table(rows):
    groups = {}
    for r in rows:
        groups.setdefault((r["kind"], int(r["wolves"])), []).append(r)
    print("kind wolves rounds | foe dead, owner dead, pack lost | " + " ".join(HEADER[5:]))
    for (kind, n), g in sorted(groups.items()):
        ends = [sum(r["end"] == e for r in g) for e in ("wolves", "owner", "lost")]
        print(f"{kind:13}{n} {len(g):3} |", *(f"{e:3}" for e in ends), "|", *(f"{statistics.mean(float(r[k]) for r in g):6.1f}" for k in HEADER[5:]))


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("jar", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--kinds", default=KINDS)
    parser.add_argument("--wolves", default="1,3")
    parser.add_argument("--begin", type=int, default=0)
    parser.add_argument("--size", type=int, default=8)
    parser.add_argument("--jobs", type=int, default=3)
    parser.add_argument("--trace", action="store_true")
    args = parser.parse_args()
    args.out.mkdir(parents=True)
    scenes = [f"{k}{n}s{s}" for k in args.kinds.split(",") for n in args.wolves.split(",") for s in range(args.begin, args.begin + args.size)]

    def one(i):
        part = scenes[i::args.jobs]
        out = args.out / str(i)
        try:
            run.run(Namespace(paper=args.paper, jar=args.jar, out=out, scenes=",".join(part), repeat=1, plan=None, water=True,
                              realtime=False, trace=args.trace, guard=False, rush=False, tracking=False, recovery=False,
                              pressure=False, corners=False, piles=False))
        except RuntimeError as problem:
            print(problem)
        text = (out / "server.log").read_text(encoding="utf8", errors="replace")
        return [dict(zip(HEADER, line.split("DUELCHECK result ")[1].split(","))) for line in text.splitlines() if "DUELCHECK result " in line]

    with ThreadPoolExecutor(args.jobs) as pool:
        rows = [r for part in pool.map(one, range(args.jobs)) for r in part]
    if len(rows) != len(scenes):
        print(f"Only {len(rows)} of {len(scenes)} rounds finished")
    with (args.out / "all.csv").open("w", encoding="utf8", newline="") as f:
        writer = csv.DictWriter(f, HEADER)
        writer.writeheader()
        writer.writerows(rows)
    table(rows)


if __name__ == "__main__":
    main()
