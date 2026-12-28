"""Reproduce the 3.79.0 and 3.80.0 comparison in disposable Paper worlds."""
import argparse
import csv
import hashlib
from pathlib import Path
import subprocess
import sys

import compare

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
MANIFEST = ROOT / "tests/results/3.80.0/batches.csv"
VERSIONS = ("3.79.0", "3.80.0")
DUELS = {
    "body": "--body --repeat 8",
    "mobs": "--mobs --repeat 30",
    **{f"extraMobs{i}": "--mobs --repeat 30" for i in (1, 2, 3)},
    "ward": "--ward --repeat 20",
    "defense": "--defense --repeat 16",
    "gate": "--escort --human --course gate --pack-motion --pack-sizes 13 --repeat 24",
    "extraGate1": "--escort --human --course gate --pack-motion --pack-sizes 13 --repeat 84 --offset 24",
    "extraGate2": "--escort --human --course gate --pack-motion --pack-sizes 13 --repeat 84 --offset 108",
    "human": "--escort --human --pack-motion --pack-sizes 13 --repeat 16",
    "release": "--escort --windows --pack-exposure --fresh-pack --server-sword --pack-sizes 3 "
               "--scenes shield3,release3,feint3,bait3 --repeat 48",
    "corners": "--corners --repeat 2",
}
FIELD_REGRESSION = ("Heat","Park","Wings","Aim","Pack","Sound","Broken")


def commands(paper, out, version):
    jar = ROOT / "releases" / f"TrailFang-{version}.jar"
    root = out / version
    with MANIFEST.open(encoding="ascii", newline="") as stream:
        for row in csv.DictReader(stream):
            key = row["batch"]
            args = [HERE / "run.py", paper, jar, root / key, row["scenes"],
                    "--repeat", row["repeat"], "--cycles", row["cycles"], "--rate", row["rate"]]
            if key.startswith("normal"):
                args.append("--timing")
            if key in ("bend", "longbend"):
                args.append("--trace")
            if key == "longbend":
                args.append("--extended-door")
            yield key, args
    # Retain the older suites' scene order and counts.
    for key, args in compare.commands(paper, out, version):
        if key in FIELD_REGRESSION or key.startswith("adventure"):
            yield key, args
    for key, options in DUELS.items():
        yield key, [HERE.parent / "duel/run.py", paper, jar, root / key, *options.split()]
    yield "pvpdoor", [HERE.parent / "duel/concert.py", paper, jar, root / "pvpdoor",
                      "--wolves", "3", "--kinds", "door", "--arms", "new", "--size", "24", "--jobs", "1"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path, help="Initialized Paper 26.4 with an accepted EULA")
    parser.add_argument("out", type=Path)
    parser.add_argument("--version", choices=VERSIONS)
    parser.add_argument("--only", help="Comma-separated batch names")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()
    jobs = [(v, key, cmd) for v in ([args.version] if args.version else VERSIONS)
            for key, cmd in commands(args.paper.resolve(), args.out.resolve(), v)]
    if args.only:
        selected = set(args.only.split(","))
        missing = selected - {k for v,k,cmd in jobs}
        if missing:
            parser.error(f"Unknown batches {missing}")
        jobs = [(v,k,cmd) for v,k,cmd in jobs if k in selected]
    if not args.dry_run:
        if any(cmd[3].exists() for v,k,cmd in jobs):
            parser.error("Use a fresh output directory")
        if any(k in ("gate","human","extraGate1","extraGate2") for v,k,cmd in jobs):
            subprocess.run([sys.executable, "-B", "tools/sparring/build.py"], cwd=ROOT, check=True)
    for version, key, cmd in jobs:
        print(version, key, *cmd, flush=True)
        if not args.dry_run:
            digest = hashlib.sha256(cmd[2].read_bytes()).hexdigest()
            subprocess.run([sys.executable, "-B", *cmd], cwd=ROOT, check=True)
            if hashlib.sha256(cmd[2].read_bytes()).hexdigest() != digest:
                raise RuntimeError(f"Input JAR changed during {key}")
            receipt = cmd[3] / "jar.sha256"
            if not receipt.exists():
                receipt.write_text(digest + "\n", encoding="ascii")
            if receipt.read_text().strip() != digest:
                raise RuntimeError(f"Wrong JAR in {key}")


if __name__ == "__main__":
    main()
