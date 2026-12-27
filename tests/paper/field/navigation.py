"""Reproduce TrailFang 3.81 navigation trials with field/run.py and initialized Paper 26.4."""
import argparse
from dataclasses import dataclass
from pathlib import Path
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent.parent
VERSIONS = {"80": "3.80.0", "81": "3.81.0", "off": "3.81.0"}


@dataclass(frozen=True)
class Batch:
    group: str
    lanes: int
    cycles: int
    offset: int
    rate: int
    versions: str
    scenes: str
    extra: str = ""


BATCHES = {
    "r": Batch("routes", 12, 2, 200, 80, "80,81,off",
        "FLATROAD,BACKTRACK,FORKPAD,SIDELIP,ROOFLIP,DOGLEG,RISER,TURNPIER,SIDEWALK,TRENCH,SWITCHBANK,"
        "STONEPASS,WINDING,BARRICADE,UNDERPASS,BLINDEND,BURNPIT,RETURNING,NOBRIDGE,RIVERBED,RIDGES,"
        "FORKCHASE,HUNTPIER,WALKFORK,FORKRETURN,AIRRETURN,MOVEBRIDGE,PACKPIERS,PACKTREK,CURVEDBANK,"
        "LOWGATE,TIPTOE,ALPINE,QUARRY,LAVAARCH,FOUNDRY,SPIRALHILL,BURIED,LOSTLIP,CRUMBLE,CLIFFTRAIL,"
        "LANDSLIDE,CANOPY,LOWARCH,OVERGAP,LIPSTAIR,BRANCHCUT,SHIFTROOF,SPLITRAMP,NARROWLAVA,TRAPPIER,"
        "WALKAROUND"),
    "l": Batch("changes", 12, 2, 200, 80, "80,81,off",
        "NEWBRIDGE,DOWSE,UNSEAL,LATEPIER,HOTSWAP,CARPET,TWINLEVEL"),
    "n": Batch("nature", 12, 10, 200, 80, "80,81,off",
        "GROVE,GULLY"),
    "u": Batch("reserve", 16, 10, 1000, 80, "80,81",
        "GROVE,GULLY"),
    "z": Batch("gorges", 24, 10, 5000, 80, "80,81", "GULLY"),
    "h": Batch("extra", 32, 10, 9000, 80, "80,81", "GULLY"),
    "bank": Batch("banks", 32, 2, 480, 80, "80,81",
        "LIPWALL,HIGHBANK,LOWBANK,BANKTURN,SHORTBANK,FIERYBANK,CLOSEDBANK"),
    "e": Batch("roof", 32, 2, 320, 80, "80,81",
        "EAVES,DEEPROOF,RAISEDCOVER,CANOPY,OVERGAP,LOWARCH,ROOFLIP"),
    "t": Batch("terrain", 12, 1, 200, 80, "80,81",
        "STEP,STAIR,SLABLIP,SLABRISE,STAIRWAY,BEND,NARROWSTEP,LOWCEILING,HIGH,JUMP,TWO,CHIN,TOOWIDE,"
        "CLOSED,UP,DOWN,HALF,TWICE,OFFSET,ZIG,FIRE,SOURCE,FLOW,BANK,PIT,DIKE,CURTAIN,FLAME,LOW,DOUBLE,"
        "TOPSLAB,SNOWSTEP,THINSTONE,IGNITE,POUR,GUSH,SCORCH,FLASH,FAULT,TSUNAMI,SPARK,WALLSPARK,RIMSPARK,"
        "HEATSPARK,BROKEN,BREACH,LATEHOLE,SHUT"),
    "many": Batch("crowd", 40, 1, 220, 80, "80,81",
        "FORKPAD,TURNPIER,BARRICADE,NARROWLAVA,BLINDEND,TWINLEVEL,SWITCHBANK,SHIFTROOF,TRAPPIER,ALPINE,"
        "PACKTREK,FORKCHASE,HUNTPIER,PACKPIERS"),
    "q": Batch("restricted", 12, 1, 200, 80, "80,81",
        "FORKPAD,TURNPIER,BARRICADE,NARROWLAVA,BLINDEND,TWINLEVEL,SWITCHBANK,SHIFTROOF,TRAPPIER,ALPINE,"
        "PACKTREK,PACKPIERS",
        "--path-limit 1 --local-scans 1"),
    "walk": Batch("walking", 12, 1, 200, 80, "80,81",
        "FLATROAD,STONEPASS,WINDING,UNDERPASS,WALKAROUND,FORKPAD,DOGLEG,CANOPY,BACKTRACK,BARRICADE,"
        "NARROWLAVA,LOWARCH,NEWBRIDGE,LATEPIER",
        "--ground-only"),
    "dir": Batch("direction", 8, 1, 200, 80, "80,81",
        "WALKWAY,STILLWAY,CURVEWAY,TURNBACKWAY,WALLWAY,REARWAY,BOTHWAY,SNEAKWAY"),
    "rec": Batch("recall", 8, 1, 200, 80, "80,81",
        "GLIDE,CRUISE,WINGS,OPEN,SEAT,LEASH,DOOR,WALL,INTACT,SWITCH,GLASS,LONGOPEN"),
    "movie": Batch("replay", 1, 1, 200, 20, "80,81",
        "FORKPAD,BACKTRACK,DOGLEG,TWINLEVEL,BARRICADE,ROOFLIP,ALPINE,TURNPIER,CANOPY,SWITCHBANK,"
        "SHIFTROOF,NARROWLAVA,DOWSE,FORKRETURN,BLINDEND,NEWBRIDGE",
        "--trace"),
    "perf": Batch("cost", 8, 3, 400, 20, "80,81",
        "FLATROAD,FORKPAD,BARRICADE,TURNPIER,STONEPASS,BLINDEND,ALPINE,SWITCHBANK"),
}


def cases():
    for prefix, batch in BATCHES.items():
        for version in batch.versions.split(","):
            yield prefix + version, batch, version


def command(paper, out, name, batch, version):
    plugin = ROOT / "releases" / f"TrailFang-{VERSIONS[version]}.jar"
    args = [sys.executable, "-B", str(HERE / "run.py"), str(paper), str(plugin), str(out / name),
            batch.scenes, "--repeat", str(batch.lanes), "--cycles", str(batch.cycles),
            "--offset", str(batch.offset), "--rate", str(batch.rate), "--timing", *batch.extra.split()]
    if version == "off":
        args.append("--old-routes")
    return args


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path, help="Initialized local Paper runtime")
    parser.add_argument("out", type=Path, help="Parent of new isolated run folders")
    parser.add_argument("--only", nargs="+", choices=[row[0] for row in cases()], help="Run selected IDs")
    parser.add_argument("--list", action="store_true", help="Show commands without starting servers")
    options = parser.parse_args()
    for name, batch, version in cases():
        if options.only and name not in options.only:
            continue
        cmd = command(options.paper, options.out, name, batch, version)
        if options.list:
            print(name, batch.group, subprocess.list2cmdline(cmd))
        else:
            print(f"[{name}] {batch.group}", flush=True)
            subprocess.run(cmd, check=True)


if __name__ == "__main__":
    main()
