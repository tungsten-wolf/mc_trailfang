"""Rebuild one earlier patrol or collision control in isolation, down to the JAR hash."""
import argparse
from hashlib import sha256
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
FIXED_SHA = "38e9e06279722e6b37dc26fca774a95197355a01a17afa5753f5e7db3119d0af"
BEFORE_SHA = "bae40730276657f44bbb27dce3b7959a14823a535db835fec20781374f272fc2"
BRAKE_SHA = "5f729865400a7d62ad560948e5d29470584eef776a4e466a7e147c2657346750"
SHORE_SHA = "287cd014704aa1a9e3ddd203853f8d0e23dd19c8968e265f9ad8a30cc3f9eac4"
BAY_SHA = "a03c5844087d9a89adffc302291d4e2377886b5f05fca2a4b62d280181ae1fa0"
PIT_SHA = "a42063d7bbb37d4109fb0debd56adc8b27e093bc3420258acad12647e9609c88"
POST_SHA = "8bfb94b347dbfe9b35cd70ec372a53a76f2288ad1765e6a72e8a4ebfdb0e565a"
ARMOR_SHA = "9d8989c21485f8d72b98c9180bca259108ad0fd307b719af6afede4650d7b478"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    kind = parser.add_mutually_exclusive_group()
    kind.add_argument("--before-brake", action="store_true", help="dynamic patrol before collision fixes")
    kind.add_argument("--before-bank", action="store_true", help="collision fixes before lower lava bank changes")
    kind.add_argument("--before-withdrawal", action="store_true", help="stable lava banks without early withdrawal")
    kind.add_argument("--before-coast", action="store_true", help="before the last-paw brake on level lava banks")
    kind.add_argument("--before-refuge", action="store_true", help="before preserving rescue time over a lava pit")
    kind.add_argument("--before-post", action="store_true", help="before remembering the solid post during a fall")
    kind.add_argument("--before-armor", action="store_true", help="before discounting extra hits of armor near a drop")
    args = parser.parse_args()
    if args.output.exists():
        parser.error("Choose an unused path for the control JAR")
    sys.path.insert(0, str(ROOT / "scripts"))
    import build
    with TemporaryDirectory(prefix="patrol-control-") as temp:
        work = Path(temp)
        shutil.copytree(ROOT / "src/main", work / "src/main")
        # The builder packages resource bytes verbatim. Keep the repository's
        # LF line endings even outside the original .gitattributes hierarchy.
        keep_coast = args.before_refuge or args.before_post or args.before_armor
        keep_withdrawal = args.before_coast or keep_coast
        keep_brake = args.before_bank or args.before_withdrawal or keep_withdrawal
        patches = [HERE.parent / "bodies/armor.diff"]
        if not args.before_armor:
            patches.append(HERE.parent / "bodies/post.diff")
        if not (args.before_post or args.before_armor):
            patches.append(HERE.parent / "bodies/rescue.diff")
        if not keep_coast:
            patches.append(HERE.parent / "bodies/coast.diff")
        if not keep_withdrawal:
            patches.append(HERE.parent / "bodies/withdraw.diff")
        if not (args.before_withdrawal or keep_withdrawal):
            patches.append(HERE.parent / "bodies/bank.diff")
        if not keep_brake:
            patches.append(HERE.parent / "bodies/before.diff")
        if not (args.before_brake or keep_brake):
            patches.append(HERE / "fixed500.diff")
        for patch in patches:
            subprocess.run(["git", "-c", "core.autocrlf=false", "-c", "core.eol=lf",
                            "apply", "--unidiff-zero", "--no-index", str(patch)],
                           check=True, cwd=work)
        build.SRC_DIR = work / "src/main/java"
        if not keep_withdrawal:
            (build.SRC_DIR / "dev/trailfang/EdgeEscape.java").unlink()
        if not keep_brake:
            (build.SRC_DIR / "dev/trailfang/EdgeStop.java").unlink()
        build.RES_DIR = work / "src/main/resources"
        build.BUILD_DIR = work / "build"
        build.CLASSES_DIR = work / "build/classes"
        build.RELEASES_DIR = work / "jars"
        build.main()
        made = build.RELEASES_DIR / build.JAR_NAME
        reference = (ARMOR_SHA if args.before_armor else POST_SHA if args.before_post
                     else PIT_SHA if args.before_refuge else BAY_SHA if args.before_coast
                     else SHORE_SHA if args.before_withdrawal else BRAKE_SHA if args.before_bank
                     else BEFORE_SHA if args.before_brake else FIXED_SHA)
        if sha256(made.read_bytes()).hexdigest() != reference:
            raise ValueError("Control differs from the recorded test JAR")
        args.output.parent.mkdir(parents=True, exist_ok=True)
        with args.output.open("xb") as out:
            out.write(made.read_bytes())


if __name__ == "__main__":
    main()
