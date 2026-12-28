"""Check a read-only tick diagnostic capture. Use --run PAPER NEW_FOLDER in the source tree to repeat."""
import argparse
import csv
import gzip
import hashlib
import io
import math
import os
from pathlib import Path
import statistics
import subprocess
import sys

from analyze import HERE, OLD, NEW, JARS, check, rows, table

# Alternate the order in the second block. Sessions always run serially.
ORDER = (OLD, NEW, NEW, OLD)
LENGTH = dict(STEP=146, UP=146, DRIFTING=124, GLIDE=110, NOSPOT=110, ARCHER=175, TRIO=180)
REPEAT = 8
CYCLES = 3
RATE = 20


def session(i):
    return f"{i+1}-{ORDER[i]}"


def offset(i):
    return 1000 + 100 * (i//2)


def launch(paper, folder):
    root = HERE.parents[2]
    runner = root / "tests/paper/field/run.py"
    check(runner.is_file(), "Repeat this experiment in the source tree")
    folder.mkdir(parents=True, exist_ok=False)
    for i, version in enumerate(ORDER):
        target = folder / session(i)
        jar = root / f"releases/TrailFang-{version}.jar"
        check(hashlib.sha256(jar.read_bytes()).hexdigest() == JARS[version], "Wrong build")
        print("Timing", session(i), flush=True)
        with (folder / (session(i)+".log")).open("wb") as log:
            subprocess.run([sys.executable, "-B", runner, paper, jar, target, ",".join(LENGTH),
                            "--timing", "--repeat", str(REPEAT), "--offset", str(offset(i)),
                            "--rate", str(RATE), "--cycles", str(CYCLES)], stdout=log,
                           stderr=subprocess.STDOUT, check=True, env=dict(os.environ, PYTHONUTF8="1"))


def collect(folder):
    samples = []
    stamps = []
    for i, version in enumerate(ORDER):
        root = folder / session(i)
        digest = (root / "jar.sha256").read_text(encoding="ascii").strip()
        check(digest == JARS[version], "Input build")
        content = (root / "server.log").read_text(encoding="utf8", errors="replace")
        check("26.4-64-main@fa1a15d" in content and "Enabling TrailFang v"+version in content
              and "PROBE done" in content and "ERROR]" not in content, "Timing run incomplete")
        rounds = rows(root, "trials.csv")
        check(len(rounds) == len(LENGTH)*CYCLES*REPEAT, "Incomplete timing scenario")
        times = rows(root, "timing.csv")
        stamps.append(dict(session=i+1,version=version,sha256=digest,paper="26.4-64-main@fa1a15d",
                           rate=RATE,lanes=REPEAT,cycles=CYCLES,offset=offset(i),ticks=len(times)))
        samples.extend(dict(session=i+1,version=version,**r) for r in times)
    table(folder/"timing-sessions.csv", stamps, True)
    buf = io.StringIO()
    writer = csv.DictWriter(buf, fieldnames=samples[0], lineterminator="\n")
    writer.writeheader()
    writer.writerows(samples)
    (folder/"timing.csv.gz").write_bytes(gzip.compress(buf.getvalue().encode("ascii"), mtime=0))


def check_report(folder, write=False):
    raw = rows(folder, "timing.csv.gz")
    stamps = rows(folder, "timing-sessions.csv")
    check(len(stamps) == len(ORDER), "Session count")
    expected = [(str(c), name, str(t)) for c in range(CYCLES)
                for name, n in LENGTH.items() for t in range(1, n)]
    check(len(raw) == len(expected)*len(ORDER), "Timing tick count")
    for i, version in enumerate(ORDER):
        meta = stamps[i]
        check(meta == dict(session=str(i+1),version=version,sha256=JARS[version],
                           paper="26.4-64-main@fa1a15d",rate=str(RATE),lanes=str(REPEAT),
                           cycles=str(CYCLES),offset=str(offset(i)),ticks=str(len(expected))), "Session metadata")
        values = [r for r in raw if r["session"] == str(i+1) and r["version"] == version]
        check([(r["cycle"],r["scene"],r["tick"]) for r in values] == expected, "Missing or repeated tick")
        check(all(int(r[k]) > 0 for r in values for k in ("aiNanos","serverNanos")), "Empty diagnostic")

    report = []
    for name in [*LENGTH,"ALL"]:
        for version in (OLD,NEW):
            # The first complete pass through all scenarios warms up the JVM.
            active = [r for r in raw if r["cycle"] != "0" and r["version"] == version
                      and (r["scene"] == name or name == "ALL")]
            result = dict(scene=name,version=version,n=len(active))
            for part in ("ai","server"):
                times = sorted(int(r[part+"Nanos"])/1e6 for r in active)
                result[part+"MedianMs"] = f"{statistics.median(times):.3f}"
                result[part+"P95Ms"] = f"{times[math.ceil(.95*len(times))-1]:.3f}"
                result[part+"MaxMs"] = f"{max(times):.3f}"
                result[part+"Over50Ms"] = sum(t > 50 for t in times)
            report.append(result)
    table(folder/"timing-summary.csv", report, write)
    print("OK", len(raw), "raw samples including warmup")
    for r in report[-2:]:
        print(r)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    mode = cli.add_mutually_exclusive_group()
    mode.add_argument("--run", nargs=2, metavar=("PAPER","NEW_FOLDER"), type=Path)
    mode.add_argument("--collect", type=Path, help="Re-read a completed timing folder")
    args = cli.parse_args()
    dest = HERE
    if args.run or args.collect:
        if args.run:
            launch(*args.run)
        dest = args.run[1] if args.run else args.collect
        collect(dest)
    check_report(dest, dest != HERE)
