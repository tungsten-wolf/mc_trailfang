"""Compare two --escort CSVs, matching the route, pack size and starting pattern."""
import argparse
import csv
from collections import defaultdict
from math import sqrt
from pathlib import Path
from statistics import mean, stdev


def read(path):
    rows = {}
    with path.open(encoding="utf-8-sig", newline="") as stream:
        for row in csv.DictReader(stream):
            key = row["scene"], int(row["run"])
            if key in rows:
                raise ValueError(f"Repeated trial {key} in {path}")
            rows[key] = {k: float(v) for k, v in row.items() if k != "scene"}
    if not rows:
        raise ValueError(f"Empty result file {path}")
    return rows


def join(paths):
    rows = {}
    for path in paths:
        part = read(path)
        if rows.keys() & part.keys():
            raise ValueError(f"Overlapping pattern numbers for the same scene in {path}")
        rows.update(part)
    return rows


def compare(before, after):
    if before.keys() != after.keys():
        raise ValueError("The two arms must have the same scenes and pattern numbers")
    groups = defaultdict(list)
    for key in before:
        scene, _ = key
        for name in (scene, scene[:-1], "wolves-" + scene[-1], "all"):
            groups[name].append(key)
    print("scene          n   owner hits   close ticks   wolf hits       bites   survivors   push cosine")
    for name in sorted(groups, key=lambda k: (k == "all", k)):
        keys = groups[name]
        print(f"{name:12} {len(keys):3}", end="")
        for field in ("ownerHits", "closeTicks", "wolfHits", "bites", "survivors", "away"):
            a, b = (mean(d[k][field] for k in keys) for d in (before, after))
            print(f" {a:5.2f}/{b:5.2f}", end="")
        print()
    # A pattern controls side, resistance and retaliation for every route and both pack sizes.
    # Treat the whole block as one observation, not fourteen independent opponents.
    by_run = defaultdict(list)
    for key in before:
        by_run[key[1]].append(key)
    if len({frozenset(k[0] for k in keys) for keys in by_run.values()}) != 1:
        raise ValueError("Unequal sets of scenes across pattern numbers")
    for field in ("ownerHits", "closeTicks", "wolfHits", "bites", "away"):
        deltas = [mean(after[k][field] - before[k][field] for k in keys) for keys in by_run.values()]
        if len(deltas) > 1:
            margin = 1.96 * stdev(deltas) / sqrt(len(deltas))
            print(f"{field} difference {mean(deltas):+.3f} +/- {margin:.3f} (approx. 95%, {len(deltas)} patterns)")
    diffs = [after[k]["ownerHits"] - before[k]["ownerHits"] for k in before]
    print("trials with fewer / equal / more owner hits", sum(v < 0 for v in diffs),
          diffs.count(0), sum(v > 0 for v in diffs))
    for label, arm in (("before", before), ("after", after)):
        times = [r["firstBite"] for r in arm.values() if r["firstBite"] >= 0]
        print(label, "owner hits", int(sum(r["ownerHits"] for r in arm.values())),
              "unhurt", sum(r["ownerHits"] == 0 for r in arm.values()),
              "ports", int(sum(r["ports"] for r in arm.values())), "no bite", len(arm) - len(times),
              "first bite when present", round(mean(times), 2) if times else "-")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    parser.add_argument("--more", nargs=2, action="append", type=Path, default=[], metavar=("BEFORE", "AFTER"),
                        help="Add a second pair of CSVs from different --offset values")
    args = parser.parse_args()
    compare(join([args.before] + [a for a, _ in args.more]), join([args.after] + [b for _, b in args.more]))
