"""Reproduce the 3.82.0 isolation, entry and regression trials with initialized Paper 26.4."""
from dataclasses import dataclass
from pathlib import Path
import argparse
import hashlib
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
VERSIONS = {"80": "3.80.0", "81": "3.81.0", "old": "3.81.0", "82": "3.82.0", "off": "3.82.0"}
COMPONENTS = ("early", "space", "skip", "native", "queue", "prepack", "repeatAI")
VERSIONS.update(dict.fromkeys(COMPONENTS, "3.82.0"))


@dataclass(frozen=True)
class Batch:
    versions: str
    lanes: int
    cycles: int
    offset: int
    rate: int
    scenes: str
    extra: str

    def option(self, name, default):
        args = self.extra.split()
        return args[args.index(name) + 1] if name in args else default

    def args(self, variant):
        toggles = {"off": ["--old-entry"], "old": ["--old-routes"]}
        return [self.scenes, "--repeat", str(self.lanes), "--cycles", str(self.cycles),
                "--offset", str(self.offset), "--rate", str(self.rate),
                *self.extra.split(), *toggles.get(variant, [])]


BATCHES = {
    "fixed": Batch("80 81 old 82 off early space skip", 12, 8, 200, 80,
        "FORKCHASE,HUNTPIER", "--frames --mount foot --observe 350"),
    "ride": Batch("81 82", 12, 4, 900, 80,
        "FORKCHASE,HUNTPIER", "--frames --mount jockey"),
    "open": Batch("81 82 off early space skip native repeatAI", 24, 6, 2000, 90,
        "HUSKCHASE,HUSKRUSH,HUSKCLOSE,HUSKBACK,HUSKWALK,HUSKWALL,HUSKPATROL,HUSKSPRINT,"
        "HUSKCROSS", "--frames --mount foot"),
    "multi": Batch("81 82", 16, 5, 3000, 80,
        "HUSKSTEP,HUSKBRIDGE,HUSKCOAT,HUSKPAIR,HUSKTRIO,HUSKGROUP,HUSKLOW,ZOMBIECHASE,"
        "AXECHASE", "--frames --mount foot --observe 241"),
    "turn": Batch("81 82 off native", 16, 4, 4000, 80,
        "HUSKTURN,HUSKMOAT,HUSKBAR,HUSKREST", "--frames --mount foot"),
    "normal": Batch("81 82", 12, 2, 5000, 20,
        "HUSKCHASE,HUSKSPRINT,HUSKWALK,HUSKRUSH,HUSKTURN", "--frames --mount foot"),
    "tiny": Batch("81 82", 12, 3, 6100, 80,
        "HUSKCHASE,HUSKRUSH,HUSKGROUP,HUSKTURN", "--frames --mount foot --path-limit 1 --local-scans 1"),
    "fast": Batch("81 82", 12, 3, 6200, 80,
        "HUSKCHASE,HUSKRUSH,HUSKCLOSE", "--frames --mount foot --attack-ticks 10"),
    "slow": Batch("81 82", 12, 3, 6300, 80,
        "HUSKCHASE,HUSKRUSH,HUSKCLOSE", "--frames --mount foot --attack-ticks 30 --observe 271"),
    "repeat": Batch("80 81 82 old", 20, 6, 7150, 90,
        "FORKCHASE,HUNTPIER", "--frames --mount foot --observe 300"),
    "guard": Batch("81 82", 12, 1, 90, 85,
        "PAIRBITE,LONEBITE,WIDEBITE,BADPAIR,SEATBITE,FARBITE,LIVEBITE,FINISHBITE,ANGLEBITE,"
        "DOWNBITE,PACKBITE,CAVE,LIT,VISION,NIGHT,SNEAKCAVE,HIDDENCAVE,NEUTRAL,HUNTDARK,"
        "HUNTLIT,HUNTVISION,DARKWALK,LITWALK,VISIONWALK,UNREACHABLE,ONELAMP,CURING,"
        "TREAT,UNTREATED,PATIENT,CUREHIT,RECOVER", ""),
    "timed": Batch("81 82", 8, 2, 7500, 20,
        "HUSKCHASE,HUSKSPRINT,HUSKTURN,HUSKGROUP", "--timing --entry --mount foot"),
    "naturalA": Batch("81", 32, 10, 2222, 105,
        "FORKCHASE,HUNTPIER", "--frames"),
    "naturalB": Batch("81", 32, 10, 4222, 105,
        "FORKCHASE,HUNTPIER", "--frames"),
    "naturalC": Batch("81", 32, 10, 6222, 105,
        "FORKCHASE,HUNTPIER", "--frames"),
    "view": Batch("81 82", 8, 1, 1708, 70,
        "HUSKCHASE,HUSKRUSH,HUSKWALK,HUSKSPRINT,HUSKTRIO,HUSKGROUP,HUSKPAIR,HUSKBRIDGE,"
        "HUSKTURN,HUSKWALL,HUSKLOW,HUSKMOAT,HUSKBAR,HUSKCLOSE,AXECHASE", "--frames --decisions --mount foot"),
    "rview": Batch("81 82", 8, 1, 207, 70,
        "FORKCHASE,HUNTPIER", "--frames --decisions --mount foot --observe 240"),
    "stress": Batch("81 82 off queue", 16, 6, 10546, 85,
        "HUSKCHASE,HUSKRUSH,HUSKGROUP,HUSKTURN", "--frames --mount foot --local-scans 1 --path-limit 1"),
    "safe": Batch("81 82", 12, 4, 12063, 80,
        "HUSKMOAT,HUSKBAR,HUSKBRIDGE,HUSKSTEP,HUSKWALL,HUSKLOW", "--frames --decisions --mount foot --path-limit 1 --local-scans 1"),
    "solo": Batch("81 82", 5, 8, 15094, 80,
        "HUSKCHASE,HUSKRUSH,HUSKCLOSE,HUSKBACK,HUSKWALK,HUSKWALL,HUSKPATROL,HUSKSPRINT,"
        "HUSKCROSS", "--frames --mount foot"),
    "rider": Batch("81 82", 20, 6, 16748, 85,
        "FORKCHASE,HUNTPIER", "--frames --mount jockey"),
    "paired": Batch("81 82 off early space skip native prepack repeatAI", 24, 6, 2000, 90,
        "HUSKCHASE,HUSKRUSH,HUSKCLOSE,HUSKBACK,HUSKWALK,HUSKWALL,HUSKPATROL,HUSKSPRINT,"
        "HUSKCROSS", "--frames --mount paired"),
    "holdout": Batch("81 82 prepack repeatAI", 12, 3, 32440, 20,
        "HUSKCHASE,HUSKRUSH,HUSKCLOSE,HUSKBACK,HUSKWALK,HUSKWALL,HUSKPATROL,HUSKSPRINT,"
        "HUSKCROSS", "--frames --decisions --mount paired"),
    "join": Batch("80 81 old 82 prepack repeatAI", 12, 8, 200, 80,
        "FORKCHASE,HUNTPIER", "--frames --mount paired --observe 350"),
    "squad": Batch("81 82 prepack repeatAI", 16, 5, 3000, 80,
        "HUSKSTEP,HUSKBRIDGE,HUSKCOAT,HUSKPAIR,HUSKTRIO,HUSKGROUP,HUSKLOW,ZOMBIECHASE,"
        "AXECHASE", "--frames --mount paired --observe 241"),
    "patrol": Batch("81 82 native", 16, 4, 4000, 80,
        "HUSKTURN,HUSKMOAT,HUSKBAR,HUSKREST", "--frames --mount paired"),
    "cross": Batch("81 82 prepack repeatAI", 16, 8, 51234, 90,
        "HUSKGROUP,HUSKSWAP,HUSKFLANK", "--frames --decisions --mount paired --observe 321"),
    "budget": Batch("81 82 queue prepack repeatAI", 16, 6, 10546, 85,
        "HUSKCHASE,HUSKRUSH,HUSKGROUP,HUSKTURN", "--frames --mount paired --local-scans 1 --path-limit 1"),
}

DUELS = {f"{shape}{hour}": f"--mobs --repeat 30 --mob-formation {shape} --mob-time {hour}000"
         for shape in ("group", "ring", "stagger") for hour in (6, 18)}
DUELS.update(body="--body --repeat 4", defense="--defense --repeat 8")


def jobs():
    for batch, spec in BATCHES.items():
        for v in spec.versions.split():
            yield batch + v, batch, v, spec.args(v)
    for batch, args in DUELS.items():
        for v in ("81", "82"):
            yield batch + v, batch, v, args.split()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("paper", type=Path, help="Initialized test runtime with an accepted EULA")
    p.add_argument("output", type=Path, help="Fresh destination outside the Paper runtime")
    p.add_argument("names", nargs="*", help="Batch or individual job names, e.g. open or fixedold")
    p.add_argument("--list", action="store_true", help="Print matching jobs without starting Paper")
    a = p.parse_args()
    known = set(BATCHES) | set(DUELS) | {name for name, *_ in jobs()}
    if unknown := sorted(set(a.names) - known):
        p.error("Unknown names: " + ", ".join(unknown))
    for name, batch, v, args in jobs():
        if a.names and name not in a.names and batch not in a.names:
            continue
        jar = ROOT / f"releases/TrailFang-{VERSIONS[v]}.jar"
        runner = HERE.parent / "duel/run.py" if batch in DUELS else HERE / "run.py"
        out = a.output / name
        print(name, jar.name, *args, flush=True)
        if a.list:
            continue
        if out.exists():
            p.error(f"Use a fresh job directory: {out}")
        if v in COMPONENTS:
            from components import build
            with tempfile.TemporaryDirectory(prefix="tf-entry-") as root:
                test_jar = build(root, v)
                subprocess.run([sys.executable, "-B", runner, a.paper, test_jar, out, *args], check=True)
        else:
            subprocess.run([sys.executable, "-B", runner, a.paper, jar, out, *args], check=True)
        if batch in DUELS:
            (out / "jar.sha256").write_text(hashlib.sha256(jar.read_bytes()).hexdigest() + "\n", encoding="ascii")


if __name__ == "__main__":
    main()
