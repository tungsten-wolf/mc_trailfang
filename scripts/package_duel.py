#!/usr/bin/env python3
"""Build the portable, empty duel kit. Never walk a server directory."""
import argparse
import hashlib
from pathlib import Path
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
KIT = ROOT / "tools/duel"
sys.path.insert(0, str(KIT))
import duel

# Keep this an allowlist even for a checkout that has never been used to play.
PUBLIC = """
.gitignore README.md start.cmd stop.cmd update.cmd rollback.cmd watch.cmd analyze.cmd
duel.py viewer.py replay.py replay.template.html watch.py
pressure.py contact.py combos.py knockback.py jumps.py
ground_study.py ground_report.py ground_poses.py mesh_probe.py mesh_shapes.py
compile_lab.py check_kit.py check_report.py check_combos.py
guardlab/GuardLab.java guardlab/GuardLabDiamond.java guardlab/GuardLabGround.java
guardlab/GuardLabHouse.java guardlab/GuardLabKit.java guardlab/GuardLabNature.java guardlab/GuardLabPuppet.java
guardlab/GuardLabRaid.java
guardlab/GuardLabRaider.java guardlab/GuardLabResidents.java guardlab/GuardLabRestore.java
guardlab/GuardLabRoute.java guardlab/GuardLabScene.java guardlab/GuardLabSite.java guardlab/GuardLabStage.java
guardlab/GuardLabTerrain.java guardlab/GuardLabTrial.java guardlab/GuardLabWild.java
guardlab/plugin.yml guardlab/wild-ground.dat.gz guardlab/nature.dat.gz
""".split()


def inputs():
    files = {name: KIT / name for name in PUBLIC}
    for name, sha in duel.JARS.items():
        path = ROOT / "releases" / name if name == duel.TF else KIT / "plugins" / name
        duel.check(path, sha)
        files["plugins/" + name] = path
    for name, path in files.items():
        if not path.is_file() or path.is_symlink() or path.resolve() != path:
            raise ValueError(f"Missing or linked release input: {name}")
    return files


def package(out):
    prefix = Path(duel.TF).stem + "-duel/"
    files = inputs()
    with zipfile.ZipFile(out, "x") as dst:
        for name, path in sorted(files.items()):
            info = zipfile.ZipInfo(prefix + name, (2026, 1, 1, 0, 0, 0))
            info.create_system = 0
            dst.writestr(info, path.read_bytes(), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    with zipfile.ZipFile(out) as src:
        if (src.testzip() is not None or len(src.namelist()) != len(files)
                or any(src.read(prefix + name) != path.read_bytes() for name, path in files.items())):
            raise ValueError("Incomplete duel kit")
    sha = hashlib.sha256(out.read_bytes()).hexdigest()
    print(f"{sha}  {out.name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    package(parser.parse_args().output)
