"""Train and compare the footwork of wolves guarding a place. Exploration only exists in a disposable JAR."""
from argparse import ArgumentParser, Namespace
from pathlib import Path
import csv
import math
import os
import re
import statistics
import subprocess
import zipfile

import run

ROOT = Path(__file__).resolve().parents[3]
MEASURES = "meanDistance farthest insideTicks direct sweeps bites ports".split()


def instrument(jar, folder, table=None, explore=False):
    """Compile a frozen candidate table, or random exploration, into a disposable JAR."""
    source = (ROOT / "src/main/java/dev/trailfang/GuardFootwork.java").read_text(encoding="utf8")
    if table is not None:
        if not re.fullmatch("[0-9]{64}", table):
            raise ValueError("Expected a 64-state table")
        source, count = re.subn('String POST = "[0-9]{64}";', f'String POST = "{table}";', source)
        if count != 1:
            raise ValueError("Incompatible guard source")
    if explore:
        source, count = re.subn(r"(static int post\(UUID wolf, int state\) \{)[^}]*\}",
                                r"\1\n        return experiment.applyAsInt(wolf, state);\n    }", source)
        if count != 1:
            raise ValueError("Incompatible guard source")
        source = source.replace("    private GuardFootwork() {}",
                                "    static java.util.function.ToIntBiFunction<UUID, Integer> experiment;")
    folder.mkdir(parents=True, exist_ok=False)
    java = folder / "GuardFootwork.java"
    java.write_text(source, encoding="utf8")
    subprocess.run(["javac", "-encoding", "UTF-8", "--release", "25", "-proc:none", "-d", str(folder), java], check=True)
    out = folder / "isolated-training-only.jar"
    name = "dev/trailfang/GuardFootwork.class"
    with zipfile.ZipFile(jar) as old, zipfile.ZipFile(out, "x") as new:
        for info in old.infolist():
            new.writestr(info, (folder / name).read_bytes() if info.filename == name else old.read(info))
    return out


def pairs(folder, first="off"):
    seeds = {}
    with (folder / "results.csv").open(encoding="utf8", newline="") as f:
        for row in csv.DictReader(f):
            seeds.setdefault(int(row["seed"]), {})[row["scene"][:3]] = row
    return [(arms[first], next(v for k, v in arms.items() if k != first)) for _, arms in sorted(seeds.items())]


def summary(paired):
    """Mean of each measure in both arms, the paired difference and its 95 percent margin."""
    result = {"pairs": len(paired)}
    for name in MEASURES:
        before, after = ([float(p[i][name]) for p in paired] for i in (0, 1))
        gap = [b - a for a, b in zip(before, after)]
        margin = 1.96 * statistics.stdev(gap) / math.sqrt(len(gap)) if len(gap) > 1 else 0
        result[name] = [round(x, 2) for x in (statistics.mean(before), statistics.mean(after), statistics.mean(gap), margin)]
    return result


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("jar", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--begin", type=int, required=True)
    parser.add_argument("--size", type=int, required=True)
    parser.add_argument("--wolves", type=int, choices=range(1, 5), default=1)
    parser.add_argument("--train", action="store_true", help="Explore steps and record what follows")
    parser.add_argument("--base", help="Explore around this table instead of evenly")
    parser.add_argument("--table", help="Use this 64-state table in the disposable JAR")
    parser.add_argument("--stubborn", action="store_true", help="The intruder never backs off after a bite")
    args = parser.parse_args()
    if args.out.exists() or args.begin < 0 or not 1 <= args.size <= 1600:
        parser.error("Use a new output folder and a valid seed range")
    jar = args.jar
    if args.train or args.table:
        jar = instrument(jar, args.out.with_name(args.out.name + "-probe"), args.table, args.train)
    arms = ("fit",) if args.train else ("off", "new")
    scenes = ",".join(arm + str(seed) for seed in range(args.begin, args.begin + args.size)
                      for arm in (arms[::-1] if seed % 2 else arms))
    run.run(Namespace(paper=args.paper, jar=jar, out=args.out, scenes=scenes, repeat=1, plan=None, post=True, base=args.base,
                      stubborn=args.stubborn, realtime=False, trace=False, guard=False, wolves=args.wolves, solo=False))
    if args.train:
        lines = [line.split("DUELCHECK step ")[1] for line in
                 (args.out / "server.log").read_text(encoding="utf8").splitlines() if "DUELCHECK step " in line]
        (args.out / "steps.csv").write_text("seed,tick,state,action,reward100k,elapsed,nextState\n"
                                            + "\n".join(lines) + "\n", encoding="ascii", newline="\n")
    else:
        for name, value in summary(pairs(args.out)).items():
            print(name, value)


if __name__ == "__main__":
    main()
