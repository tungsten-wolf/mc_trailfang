"""Stress guards falling through their seat, with and without floor repair."""
import argparse
from collections import defaultdict
import gzip
from hashlib import sha256
import json
from pathlib import Path
import re
import subprocess
import sys

import bodies as b
from bodies import check
from fixed import POST_SHA
from pits import checks, GUARDS

PRE = "beforePost"
PLAN = ((PRE, True, 2), (b.NEW, True, 2), (b.NEW, False, 1))


def batches(scratch):
    for version, repair, n in PLAN:
        jar = b.release(version) if version == b.NEW else scratch / "post.jar"
        for attempt in range(n):
            yield version, repair, attempt, jar, scratch / (version if repair else "absent") / str(attempt)


def run(paper, scratch):
    for version, repair, _, jar, target in batches(scratch):
        if version == PRE and not jar.exists():
            subprocess.run([sys.executable, "-B", b.HERE.parent / "guards/fixed.py", jar, "--before-post"], check=True)
        options = ("-Drescue.pairs=12",) + (() if repair else ("-Drescue.noRepair=true",))
        try:
            checks.run(paper, jar, target, cases={"RescueProbe": 24}, jvm=options)
        except RuntimeError:
            if version != PRE:
                raise
        parse(target)


def parse(target):
    text = (target / "RescueProbe.log").read_text("utf8", errors="replace")
    reports = re.findall(r"PROBE (ok|FAIL) (GUARD(?:_AWAY)?): out after (-?\d+) ticks, ([\d.]+) blocks away, "
                         r"died (-?\d+), home again (-?\d+)", text)
    check("PROBE done" in text and "ERROR]" not in text and len(reports) == 24, target)
    paths, alternative = defaultdict(list), {}
    for entry in re.findall(r" PIT_BACK (.*)", text):
        index, tick, x, y, z, sitting, _, home, *_ = entry.split()
        paths[int(index)].append([int(tick), float(x), float(y), float(z), sitting == "true", home])
    for index, tick, distance in re.findall(r" PIT_REPLACEMENT (\d+) (\d+) ([\d.]+)", text):
        check(int(index) not in alternative, index)
        alternative[int(index)] = int(tick), float(distance)
    rows = []
    for i, (status, guard, out, far, died, home) in enumerate(reports):
        tick, distance = alternative.pop(i, (-1, None))
        check(tick == -1 or tick == int(home), (i, home, tick))
        rows.append(dict(index=i, guard=guard, status=status, out=int(out), far=float(far), died=int(died),
                         seated=int(home), replacement=distance, path=paths.pop(i)))
    check(not paths and not alternative, target)
    return rows


def collect(scratch, folder):
    rows = []
    for v, repair, attempt, jar, target in batches(scratch):
        digest = sha256(jar.read_bytes()).hexdigest()
        marker = target / "jar.sha256"
        if marker.exists() or v != PRE:
            check(marker.read_text("ascii").strip() == digest, target)
        rows.extend(dict(version=v, repair=repair, attempt=attempt, sha256=digest, **row) for row in parse(target))
    b.packed(folder / "repair.json.gz", json.dumps(rows, allow_nan=False, separators=(",", ":")).encode("ascii"))


def verify(folder):
    records = json.loads(gzip.decompress((folder / "repair.json.gz").read_bytes()))
    sums = b.signatures() | {PRE: POST_SHA}
    keys = {(v, repair, i, j) for v, repair, n in PLAN for i in range(n) for j in range(24)}
    summary = []
    for r in records:
        key = v, fixed, _, index = r["version"], r["repair"], r["attempt"], r["index"]
        keys.remove(key)
        check(r["sha256"] == sums[v] and r["guard"] == GUARDS[index % 2], key)
        path, home, distance = r["path"], r["seated"], r["replacement"]
        success = 150 < home <= 640
        check(success == (r["status"] == "ok") and (success or (v == PRE and home == -1)), key)
        check(r["died"] == -1 and 0 < r["out"] <= 150 and 0 <= r["far"] < 16, key)
        check([t[0] for t in path] == list(range(10, (home if success else 640) + 1, 10)), key)
        check(all(len(t) == 6 for t in path) and path[0][2] < -.1, key)
        remembered = path[1][5]
        if v == b.NEW:
            check(remembered == "4.00/0.00/3.00", (key, remembered))
        check((fixed and distance is None) or (not fixed and 0 < distance <= 6), key)
        summary.append(dict(**{k: v for k, v in r.items() if k != "path"}, seatAt20=remembered,
                            lastX=path[-1][1], lastZ=path[-1][3]))
    check(not keys, "incomplete seating checks")
    (folder / "repair.csv").write_bytes(b.data(summary[0].keys(), summary))
    print(len(summary), "post checks verified")
    return summary


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", type=Path, metavar="PAPER")
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--collect", action="store_true")
    parser.add_argument("--out", type=Path, default=b.HERE)
    args = parser.parse_args()
    if (args.run or args.collect) and not args.scratch:
        parser.error("use a fresh scratch directory for the server logs")
    if args.run:
        run(args.run.resolve(), args.scratch.resolve())
    if args.collect or args.run:
        args.out.mkdir(exist_ok=True, parents=True)
        collect(args.scratch.resolve(), args.out)
    verify(args.out)
