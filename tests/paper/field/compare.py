"""Repeat the 3.78.0 vs 3.79.0 field and regression runs. Uses a new local Paper instance per batch."""
import argparse
import csv
from pathlib import Path
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
MANIFEST = ROOT / "tests/results/3.79.0/batches.csv"
VERSIONS = ("3.78.0", "3.79.0")
ADVENTURE = (
    "BUMPS,HILL,ROUGH",
    "CLIFF,BRIDGE",
    "NARROW,CRAGS,PILLAR,SHAFT",
    "SKELETON,ZOMBIES",
    "FLAT,FLATJUMP,RIDGE",
    "CREEPER,CREEPERS,FUSE",
    "LEDGE",
    "MINE,QUARRY,IDLE",
)
DUEL = {
    "body": "--body --repeat 4",
    "mobs": "--mobs --repeat 12",
    "ward": "--ward --repeat 6",
    "defense": "--defense --repeat 6",
    "strand": "--strand --repeat 3",
    "bucket-follow": "--pressure --bucket-follow --scenes pour,splash,bluff --repeat 24",
    "bucket": "--pressure --scenes pour,splash,bluff,sluice,timed,drybridge,shelf --repeat 24",
    "release": "--escort --windows --pack-exposure --fresh-pack --server-sword --pack-sizes 3 --scenes shield3,release3,feint3,bait3 --repeat 24",
    "human": "--escort --human --pack-motion --pack-sizes 13 --repeat 8",
    # Separate follow-up after the first comparison, with three launches for the zombie suite.
    "again-mobs1": "--mobs --repeat 30",
    "again-mobs2": "--mobs --repeat 30",
    "again-mobs3": "--mobs --repeat 30",
    "again-ward": "--ward --repeat 30",
    "again-release": "--escort --windows --pack-exposure --fresh-pack --server-sword --pack-sizes 3 --scenes shield3,release3,feint3,bait3 --repeat 100",
    "again-human": "--escort --human --pack-motion --pack-sizes 13 --repeat 48",
}


def commands(paper, out, version):
    jar = ROOT / "releases" / f"TrailFang-{version}.jar"
    root = out / version
    with MANIFEST.open(encoding="ascii", newline="") as stream:
        for row in csv.DictReader(stream):
            key = row["set"]
            if int(row["disabled"]) and version != VERSIONS[-1]:
                continue
            args = [HERE / "run.py", paper, jar, root / key, row["scenes"],
                    "--repeat", row["repeat"], "--offset", row["offset"], "--rate", row["rate"],
                    "--cycles", row["cycles"]]
            if int(row["disabled"]):
                args.append("--disabled")
            yield key, args
    for number, scenes in enumerate(ADVENTURE):
        key = f"adventure{number}"
        yield key, [HERE / "run.py", paper, jar, root / key, scenes, "--adventure"]
    for key, opts in DUEL.items():
        yield key, [HERE.parent / "duel/run.py", paper, jar, root / key, *opts.split()]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path, help="Initialized 26.4 runtime, never modified")
    parser.add_argument("out", type=Path, help="New subdirectories will be created under this directory")
    parser.add_argument("--version", choices=VERSIONS)
    parser.add_argument("--only", help="Comma-separated batch names, e.g. Heat,Park,Change,Broken")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()
    todo = [(v, key, cmd) for v in ([args.version] if args.version else VERSIONS)
            for key, cmd in commands(args.paper.resolve(), args.out.resolve(), v)]
    if args.only:
        keys = {key.strip() for key in args.only.split(",")}
        unknown = keys - {key for _, key, _ in todo}
        if unknown:
            parser.error("Unknown batch for this version " + str(sorted(unknown)))
        todo = [(v, k, cmd) for v, k, cmd in todo if k in keys]
    if not args.dry_run:
        if any(cmd[3].exists() for _, _, cmd in todo):
            parser.error("Each selected batch needs a new output directory")
        if any(k == "human" for _, k, _ in todo):
            subprocess.run([sys.executable, "-B", "tools/sparring/build.py"], cwd=ROOT, check=True)
    for version, key, cmd in todo:
        print(version, key, flush=True)
        if not args.dry_run:
            subprocess.run([sys.executable, "-B", *cmd], cwd=ROOT, check=True)


if __name__ == "__main__":
    main()
