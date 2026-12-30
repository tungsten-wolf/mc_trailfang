"""Rescue clock regression. Three starts per build. The first also records every airborne tick."""
import argparse
import gzip
import json
from hashlib import sha256
from pathlib import Path
import re
import subprocess
import sys

import bodies as b
from bodies import check
from fixed import PIT_SHA

WATCH = b.ROOT / "tests/paper/watch"
sys.path.insert(0, str(WATCH))
import checks

PRE = "beforeRefuge"
VERSIONS = b.BASE, PRE, b.NEW
GUARDS = "GUARD", "GUARD_AWAY"


def jars(scratch):
    return {b.BASE: b.release(b.BASE), PRE: scratch / "pit.jar", b.NEW: b.release(b.NEW)}


def run(paper, scratch):
    control = jars(scratch)[PRE]
    if not control.exists():
        subprocess.run([sys.executable, "-B", b.HERE.parent / "guards/fixed.py", control, "--before-refuge"], check=True)
    for version, jar in jars(scratch).items():
        for i in range(3):
            folder = scratch / version / str(i)
            trace = ("-Drescue.trace=true",) if i == 0 else ()
            try:
                checks.run(paper, jar, folder, cases={"RescueProbe": 20}, jvm=trace)
            except RuntimeError:
                # The archived intermediate build fails these two cases.
                # Validate its complete 20-case report before accepting it.
                if version != PRE:
                    raise
            parse(folder, version, i)


def parse(folder, version, attempt):
    log = (folder / "RescueProbe.log").read_text("utf8", errors="replace")
    checks_seen = re.findall(r"PROBE (ok|FAIL) (\w+): (.*)", log)
    check("PROBE done" in log and "ERROR]" not in log and len(checks_seen) == 20
          and len({k for _, k, _ in checks_seen}) == 20, folder)
    out = []
    for status, kind, result in checks_seen:
        check(status == "ok" or (version == PRE and kind in GUARDS), (folder, kind))
        if kind not in GUARDS:
            continue
        match = re.fullmatch(r"out after (-?\d+) ticks, ([\d.]+) blocks away, died (-?\d+), home again (-?\d+)", result)
        check(match, result)
        left, far, died, returned = match.groups()
        trace = []
        if not attempt:
            for entry in re.findall(r" PIT " + kind + r" (.*)", log):
                t, x, y, z, hp, fire, lava, sit, ground, cause, since, last, retry, scan = entry.split()
                trace.append([int(t), float(x), float(y), float(z), float(hp), int(fire),
                              lava == "true", sit == "true", ground == "true", cause,
                              int(since), int(last), int(retry), int(scan)])
        out.append(dict(version=version, attempt=attempt, guard=kind, status=status, out=int(left),
                        far=float(far), died=int(died), home=int(returned), path=trace))
    check(len(out) == 2, folder)
    return out


def collect(scratch, out):
    records = []
    for version, jar in jars(scratch).items():
        digest = sha256(jar.read_bytes()).hexdigest()
        for attempt in range(3):
            folder = scratch / version / str(attempt)
            marker = folder / "jar.sha256"
            if marker.exists() or version != PRE:
                check(marker.read_text("ascii").strip() == digest, folder)
            for r in parse(folder, version, attempt):
                records.append(dict(**r, sha256=digest))
    b.packed(out / "rescue.json.gz", json.dumps(records, separators=(",", ":"), allow_nan=False).encode("ascii"))


def verify(folder):
    records = json.loads(gzip.decompress((folder / "rescue.json.gz").read_bytes()))
    sums = b.signatures() | {PRE: PIT_SHA}
    keys = {(v, n, k) for v in VERSIONS for n in range(3) for k in GUARDS}
    summary = []
    for row in records:
        key = row["version"], row["attempt"], row["guard"]
        keys.remove(key)
        check(row["sha256"] == sums[key[0]], key)
        lost = row["died"] > 0
        if row["status"] == "ok":
            check(not lost and 0 < row["out"] < row["home"] <= 640 and row["home"] > 150, key)
        else:
            check(key[0] == PRE and row["status"] == "FAIL", key)
        traces = row["path"]
        check(bool(traces) == (key[1] == 0), key)
        resets, remaining = "", ""
        if traces:
            check([p[0] for p in traces] == list(range(1, min(171, row["died"] if lost else 171))), key)
            check(all(len(p) == 14 and 0 < p[4] <= 40 for p in traces) and any(p[6] for p in traces), key)
            out = next((p[0] for p in traces if p[0] > 5 and -.1 <= p[2] < 5), -1)
            check(out == row["out"], key)
            if out > 0:
                remaining = traces[out-1][4]
            resets = sum(p[9] == "NONE" and old[9] != "NONE" and p[2] < -.1 and not p[8]
                         for old, p in zip(traces, traces[1:]))
        summary.append(dict(**{k: v for k, v in row.items() if k != "path"}, resets=resets, hpOut=remaining))
    check(not keys, "missing pit samples")
    (folder / "rescue.csv").write_bytes(b.data(summary[0].keys(), summary))
    print(len(summary), "guard pit checks verified")
    return records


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
