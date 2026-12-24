"""Split reach exposure by whether another wolf can already reach the player."""
import argparse
import csv
from pathlib import Path
import statistics

import paired

FIELDS = ("covered", "uncovered", "coveredTicks", "uncoveredTicks", "longestOpen")
PREFIX = "DUELCHECK coverage "


def extract(directory, dest):
    with (directory / "server.log").open("r", encoding="utf8", errors="replace") as source:
        extra, inputs = {}, {}
        for line in source:
            if "DUELCHECK inputs " in line:
                scene, ticks, flags = line.strip().split("DUELCHECK inputs ",1)[1].split(",")
                if scene in inputs:
                    raise ValueError("Duplicate controller sample")
                inputs[scene] = (int(ticks), int(flags))
            if PREFIX not in line:
                continue
            scene, *parts = line.strip().split(PREFIX,1)[1].split(",")
            if scene in extra or len(parts) != len(FIELDS):
                raise ValueError("Duplicate or malformed coverage sample")
            extra[scene] = dict(zip(FIELDS,map(int,parts)))
    with (directory/"results.csv").open(encoding="ascii",newline="") as f:
        rows = list(csv.DictReader(f))
    if not rows or not extra:
        raise ValueError("The coverage log requires paired multi-wolf encounters")
    audit = bool(inputs)
    for r in rows:
        r.update(extra.pop(r["scene"]))
        if audit:
            r["speedTicks"], r["speedFlags"] = inputs.pop(r["scene"])
    if extra or inputs:
        raise ValueError("Unpaired coverage sample")
    with dest.open("x",encoding="ascii",newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def validate_row(r):
    n = r.get("wolves",1)
    if not (2 <= n <= 4 and r["covered"] + r["uncovered"] == r["exposed"]
            and r["coveredTicks"] <= r["close"] and r["coveredTicks"] + r["uncoveredTicks"] <= 188
            and r["coveredTicks"] <= r["covered"] <= (n-1)*r["coveredTicks"]
            and r["uncoveredTicks"] <= r["uncovered"] <= n*r["uncoveredTicks"]
            and r["longestOpen"] <= r["uncoveredTicks"]
            and (r["longestOpen"]==0) == (r["uncoveredTicks"]==0)):
        raise ValueError(f"Inconsistent coverage for seed {r['seed']}")


def validate(path):
    mode, ps = paired.read_pairs([path])
    for a,b in ps:
        for r in (a,b):
            validate_row(r)
    return mode, ps


def stats(ps, key):
    diffs = [b[key]-a[key] for a,b in ps]
    mean = statistics.mean(diffs)
    margin = 1.96 * statistics.stdev(diffs) / len(ps)**.5 if len(ps) > 1 else float("inf")
    return (sum(a[key] for a,b in ps), sum(b[key] for a,b in ps), mean, margin)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv", type=Path)
    parser.add_argument("--from-run", type=Path, help="Create a new CSV from an isolated run")
    args = parser.parse_args()
    if args.from_run:
        extract(args.from_run,args.csv)
    mode, ps = validate(args.csv)
    print(len(ps), "pairs", mode)
    for metric in ("exposed", *FIELDS):
        x,y,d,e = stats(ps,metric)
        print(f"{metric:>16} {x} -> {y}  per pair {d:+.3f} +/- {e:.3f}")
