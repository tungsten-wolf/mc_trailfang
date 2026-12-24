"""Export the approach samples of the stationary, delayed rush check. No live logs."""
import argparse
import csv
import math
from pathlib import Path
from statistics import mean

ROOT = Path(__file__).resolve().parents[2] / "results"
HEADER = ["run", "sample", "dx", "dz"]


def traces(log):
    trials, current = [], []
    for line in log.splitlines():
        if "DUELCHECK trace rushnormal " in line:
            fields = line.split("DUELCHECK trace rushnormal ", 1)[1].split()
            tick = int(fields[0])
            if tick <= 45:
                current.append((tick, float(fields[2]), float(fields[4])))
        elif "DUELCHECK result rushnormal," in line:
            if not current:
                raise ValueError("Run the rush check with --trace")
            for index, (_, dx, dz) in enumerate(current):
                if math.hypot(dx, dz) <= 1.65:
                    current = current[:index + 1]
                    break
            trials.append(current)
            current = []
    if current or not trials:
        raise ValueError("Missing or incomplete rushnormal traces")
    return trials


def save(path, trials):
    with path.open("x", encoding="ascii", newline="") as f:
        writer = csv.writer(f, lineterminator="\n")
        writer.writerow(HEADER)
        for run, samples in enumerate(trials, 1):
            for tick, x, z in samples:
                writer.writerow([run, tick, f"{x:.2f}", f"{z:.2f}"])


def load(path):
    trials = []
    with path.open(encoding="ascii", newline="") as f:
        reader = csv.reader(f)
        if next(reader) != HEADER:
            raise ValueError(f"Wrong columns in {path}")
        for run, tick, x, z in reader:
            if int(run) == len(trials) + 1:
                trials.append([])
            if not trials or int(run) != len(trials):
                raise ValueError(f"Non-sequential trials in {path}")
            trials[-1].append((int(tick), float(x), float(z)))
    return trials


def spans(trials):
    widths = []
    for samples in trials:
        if not samples or samples[0] != (0, -6.25, 0.0):
            raise ValueError("Incorrect starting point")
        for index, (tick, dx, dz) in enumerate(samples):
            if tick != index * 2 or tick > 45 or not math.isfinite(math.hypot(dx, dz)):
                raise ValueError("Invalid sample")
            if index + 1 < len(samples) and math.hypot(dx, dz) <= 1.65:
                raise ValueError("Samples after first contact")
        tick, x, z = samples[-1]
        if tick < 44 and math.hypot(x, z) > 1.65:
            raise ValueError("Truncated approach")
        positions = [z for _, _, z in samples]
        widths.append(max(positions) - min(positions))
    if not widths:
        raise ValueError("No samples")
    return widths


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--trace", type=Path, help="Isolated run.py --rush --trace server.log")
    parser.add_argument("--out", type=Path, help="New width.csv for the trace")
    parser.add_argument("--release", default="3.49.7", choices=["3.49.6", "3.49.7"])
    args = parser.parse_args()
    if args.trace:
        runs = traces(args.trace.read_text(encoding="utf8"))
        spans(runs)
        if args.out:
            save(args.out, runs)
        groups = [("local", runs)]
    else:
        if args.out:
            parser.error("--out requires --trace")
        pair = ("3.49.5", "3.49.6") if args.release == "3.49.6" else ("3.49.6", "3.49.7")
        groups = [(v, load(ROOT / args.release / v / "width.csv")) for v in pair]
        if any(len(group) != 12 for _, group in groups):
            raise ValueError("Expected 12 trials per version")
    for label, group in groups:
        values = spans(group)
        print(f"{label} n={len(values)} mean={mean(values):.2f} range={min(values):.2f}..{max(values):.2f}")
