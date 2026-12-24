"""Compare pairs of isolated Paper encounters, one observation per seed."""
import argparse
import csv
import math
import statistics as st
from pathlib import Path

MODES = {("raw", "qai"): "script", ("old", "new"): "rival",
         ("rnd", "bot"): "random", ("ctl", "bot"): "control"}
SAME = ("seed", "pattern", "lag", "delay", "cooldown")


def read_pairs(paths):
    rows = {}
    for p in paths:
        with p.open(encoding="utf8", newline="") as stream:
            for row in csv.DictReader(stream):
                name = row.pop("scene")
                r = {k: int(v) for k, v in row.items()}
                wolves = r.get("wolves", 1)
                seed, key = r["seed"], name[:3]
                group = rows.setdefault(seed, {})
                if key in group or name[3:] != str(seed):
                    raise ValueError(f"Duplicate or malformed encounter {name}")
                if not (1 <= wolves <= 4 and -1 <= r["firstBite"] < 190 and
                        (r["bites"] == 0) == (r["firstBite"] == -1) and
                        0 <= r["locked"] <= r["rear"] <= r["close"] <= 188 * wolves and
                        0 <= r["chain"] <= r["direct"] <= r["swings"] and
                        all(v >= 0 for k, v in r.items() if k != "firstBite")):
                    raise ValueError(f"Inconsistent encounter {name}")
                group[key] = r
    if not rows:
        raise ValueError("No pairs")
    arms = next((keys for keys in MODES if set(keys) == set(next(iter(rows.values())))), None)
    if not arms:
        raise ValueError("Expected a validation pair")
    wolves = next(iter(next(iter(rows.values())).values())).get("wolves",1)
    pairs = []
    for seed, group in sorted(rows.items()):
        if set(group) != set(arms):
            raise ValueError(f"Incomplete or mixed pairs at seed {seed}")
        a, b = (group[k] for k in arms)
        if any(a[k] != b[k] for k in SAME) or any(r.get("wolves",1) != wolves for r in (a,b)):
            raise ValueError(f"Different conditions at seed {seed}")
        pairs.append((a, b))
    return MODES[arms], pairs


def summarize(rows):
    result = {k: sum(r[k] for r in rows)
              for k in ("direct", "bites", "chain", "close", "rear", "locked", "aim",
                        "swings", "exposed", "falls", "ports")}
    if "wolves" in rows[0]:
        result.update({k: sum(r[k] for r in rows) for k in ("sweeps", "crowd", "opposite")})
    # Retain noncontacts in the first-bite comparison.
    result.update(first=st.mean(190 if r["firstBite"] < 0 else r["firstBite"] for r in rows),
                  landed=sum(r["firstBite"] >= 0 for r in rows),
                  width=st.mean(r["span100"] / 100 for r in rows))
    return result


def compare(mode, pairs):
    a, b = (summarize(x) for x in zip(*pairs))
    size = len(pairs)
    sign = -1 if mode in ("control", "random") else 1
    def score(r):
        return r["bites"] - r["direct"] - .5 * r.get("sweeps",0)
    diffs = [sign * (score(y) - score(x)) for x, y in pairs]
    delta = st.mean(diffs)
    margin = 1.96 * st.stdev(diffs) / math.sqrt(size) if size >= 2 else math.inf
    return a, b, delta, margin


def passed(mode, pairs):
    a, b, delta, margin = compare(mode, pairs)
    if min(len(pairs), len({x["seed"] for x, _ in pairs})) < 400:
        return False
    if a["ports"] or b["ports"] or a["falls"] or b["falls"]:
        return False
    if mode in ("control", "random"):
        return delta > margin
    if pairs[0][0].get("wolves",1) > 1:
        # A sweep inflicts less damage than a direct hit. Retain both
        # counts and require a real reduction in stacking or splash hits.
        return (delta > margin and delta >= .25 and b["first"] <= a["first"] + 3
                and b["landed"] >= a["landed"] * .97 and b["bites"] >= a["bites"] * .97
                and b["direct"] <= a["direct"] * 1.05 and b["exposed"] <= a["exposed"] * 1.05
                and (b["crowd"] <= .97 * a["crowd"] or b["sweeps"] < a["sweeps"]))
    return (delta >= .25 and delta > margin and b["direct"] <= a["direct"] * 1.03
            and b["bites"] >= a["bites"] * .97 and b["first"] <= a["first"] + 3
            and b["landed"] >= a["landed"] * .97 and b["width"] >= a["width"] * .9
            and b["exposed"] <= a["exposed"] * 1.03 and b["rear"] >= a["rear"] * .95)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("files", nargs="+", type=Path)
    parser.add_argument("--require", action="store_true", help="Fail if the comparison gate is missed")
    parser.add_argument("--split", choices=["lag","delay","pattern"])
    args = parser.parse_args()
    mode, pairs = read_pairs(args.files)
    a, b, delta, margin = compare(mode, pairs)
    print(mode, len(pairs), "pairs. Paired net change and approximate 95% interval")
    print(f"{delta:+.3f} [{delta-margin:+.3f}, {delta+margin:+.3f}]")
    for k in a:
        print(f"{k:>10} {a[k]:.3f} -> {b[k]:.3f}" if isinstance(a[k],float)
              else f"{k:>10} {a[k]} -> {b[k]}")
    if args.split:
        for v in sorted({x[args.split] for x, _ in pairs}):
            sub = [(x, y) for x, y in pairs if x[args.split] == v]
            _, _, diff, err = compare(mode, sub)
            print(f"{args.split}={v} n={len(sub)} delta={diff:+.3f} +/- {err:.3f}")
    if args.require and not passed(mode, pairs):
        raise SystemExit("Release gate missed")


if __name__ == "__main__":
    main()
