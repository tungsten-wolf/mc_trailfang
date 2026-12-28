"""Reproduce the Paper scenarios in the 3.83.0 integration report."""
import argparse
import hashlib
from pathlib import Path
import subprocess
import sys

from entry import BATCHES, DUELS, HERE, ROOT

FIELD = ("holdout", "paired", "cross", "squad", "join", "patrol", "safe", "guard")
DUEL = ("body", "defense", "group6", "group18")
HOLDOUT = (32440, 71234, 85234)
AXE = (3000, 42000, 57300)


def jobs():
    for name in FIELD:
        yield name, "83", BATCHES[name].args("82")
    for name in DUEL:
        yield name, "83", DUELS[name].split()
    for prefix, offsets, batch in (("repeat", HOLDOUT, "holdout"), ("axe", AXE, "squad")):
        for index, offset in enumerate(offsets):
            for version in (("83", "82") if index % 2 else ("82", "83")):
                if prefix == "repeat" and offset == HOLDOUT[0] and version == "83":
                    continue  # Already run as holdout.
                flags = BATCHES[batch].args("82")
                flags[flags.index("--offset") + 1] = str(offset)
                if prefix == "axe":
                    flags[0] = "AXECHASE"
                yield f"{prefix}{offset}v{version}", version, flags


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path, help="Initialized Paper 26.4 test runtime")
    parser.add_argument("output", type=Path, help="New destination outside the test runtime")
    parser.add_argument("names", nargs="*", help="Select individual jobs")
    parser.add_argument("--list", action="store_true", help="Print jobs without starting Paper")
    options = parser.parse_args()
    if unknown := set(options.names) - {name for name, *_ in jobs()}:
        parser.error(f"Unknown jobs: {sorted(unknown)}")
    for name, version, flags in jobs():
        if options.names and name not in options.names:
            continue
        jar = ROOT / f"releases/TrailFang-3.{version}.0.jar"
        print(name, jar.name, *flags, flush=True)
        if options.list:
            continue
        dest = options.output / name
        if dest.exists():
            parser.error(f"Use a fresh destination: {dest}")
        digest = hashlib.sha256(jar.read_bytes()).hexdigest()
        if digest != Path(str(jar) + ".sha256").read_text(encoding="ascii").split()[0]:
            raise ValueError(f"Unexpected plugin hash for {name}")
        runner = HERE.parent / "duel/run.py" if name in DUEL else HERE / "run.py"
        subprocess.run([sys.executable, "-B", runner, options.paper, jar, dest, *flags], check=True)
        if name in DUEL:
            (dest / "jar.sha256").write_text(digest + "\n", encoding="ascii")
        if (dest / "jar.sha256").read_text(encoding="ascii").strip() != digest:
            raise ValueError(f"JAR changed during {name}")


if __name__ == "__main__":
    main()
