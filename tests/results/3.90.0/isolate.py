"""Re-run the four CombatScenarioTest controls on temporary class paths after scripts/test.py."""
from hashlib import sha256
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
PACKAGE = Path("dev/trailfang")


def main():
    old, current = (ROOT / f"releases/TrailFang-{v}.jar" for v in ("3.89.0", "3.90.0"))
    for jar in old, current:
        if sha256(jar.read_bytes()).hexdigest() != jar.with_suffix(".jar.sha256").read_text().split()[0].lower():
            raise ValueError(f"Unexpected release artifact {jar.name}")
    tests = ROOT / "build/test-classes"
    if not (tests / PACKAGE / "CombatScenarioTest.class").exists():
        raise ValueError("Run python -B scripts/test.py first")
    deps = [current, *sorted((ROOT / "deps").glob("*.jar")), *sorted((ROOT / "tests/lib").glob("*.jar"))]
    base = os.pathsep.join(map(str, deps))
    with tempfile.TemporaryDirectory(prefix="trailfang-compare-") as scratch:
        work = Path(scratch)
        # Only the creeper-specific changes to Motion are reverted. All other
        # terrain, guard, movement and disengagement rules stay at 3.90.0.
        src = Path("src/main/java") / PACKAGE / "Motion.java"
        (work / src.parent).mkdir(parents=True)
        shutil.copyfile(ROOT / src, work / src)
        subprocess.run(["git", "-c", "core.autocrlf=false", "-c", "core.eol=lf",
                        "apply", "--unidiff-zero", "--no-index", HERE / "bomb-flight.diff"],
                       check=True, cwd=work)
        jump, fuse = work / "old-leap", work / "old-creeper"
        for group in (jump, fuse):
            (group / PACKAGE).mkdir(parents=True)
        with zipfile.ZipFile(old) as before:
            for entry in before.namelist():
                p = Path(entry)
                cls = p.stem.split("$", 1)[0]
                if p.parent != PACKAGE or cls not in ("Leap", "TargetAssignment", "CreeperRescue"):
                    continue
                dest = jump if cls == "Leap" else fuse
                (dest / p).write_bytes(before.read(entry))
        subprocess.run(["javac", "-encoding", "UTF-8", "--release", "25", "-proc:none",
                        "-cp", str(fuse)+os.pathsep+base, "-d", fuse, work / src], check=True, cwd=work)
        folders = []
        for label, overlays in (("off", (jump, fuse)), ("leap", (fuse,)), ("creeper", (jump,)), ("full", ())):
            dump = work / ("dump-" + label)
            classpath = os.pathsep.join([*map(str, overlays), str(tests), base])
            subprocess.run(["java", "-Xverify:all", "--add-opens", "java.base/java.lang=ALL-UNNAMED",
                            "-cp", classpath, "dev.trailfang.CombatScenarioTest", "--dump", dump, "--stack"],
                           cwd=ROOT, check=True)
            folders.append(dump)
        subprocess.run([sys.executable, "-B", HERE / "ablation.py", HERE / "combat-3.89.0.txt",
                        *folders, *sys.argv[1:]], cwd=ROOT, check=True)


if __name__ == "__main__":
    main()
