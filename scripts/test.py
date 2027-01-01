#!/usr/bin/env python3
"""
Standalone offline verification runner for TrailFang.

Rebuilds the plugin JAR, compiles src/test/java against it and local deps/,
then runs every class in TESTS with bytecode verification (-Xverify:all).
"""

from __future__ import annotations

import os
import shutil
import subprocess
from pathlib import Path

import build

ROOT = Path(__file__).resolve().parent.parent
JAR = build.RELEASES_DIR / build.JAR_NAME
TEST_SRC = ROOT / "src" / "test" / "java"
TEST_RES = ROOT / "src" / "test" / "resources"
TEST_CLASSES = ROOT / "build" / "test-classes"
DEPS = ROOT / "deps"
TEST_LIB = ROOT / "tests" / "lib"
# build.gradle runs the same list.
TESTS = ["RefactoredSuiteTest", "CombatScenarioTest", "WolfBehaviorTest", "YieldTest", "RuntimeGuardTest", "PackRouteTest", "HitboxMeshTest", "ForesightTest", "ConcertTest", "SiegeTest", "ClingTest", "VergeTest", "GuardLogTest", "WardTest", "DefenseTest", "AdventureTest", "SquadTest", "DoorwayTest", "TemperamentTest", "WildTest", "AtlasTest", "RationsTest", "BurrowTest"]


def main() -> int:
    build.main()

    cp_items = [JAR, *sorted(DEPS.glob("*.jar"))]
    if TEST_LIB.is_dir():
        cp_items.extend(sorted(TEST_LIB.glob("*.jar")))
    classpath = os.pathsep.join(str(p) for p in cp_items)

    sources = sorted(TEST_SRC.rglob("*.java"))
    if not sources:
        raise SystemExit(f"No test sources found in {TEST_SRC}")

    if TEST_CLASSES.exists():
        shutil.rmtree(TEST_CLASSES)
    TEST_CLASSES.mkdir(parents=True, exist_ok=True)

    print(f"Compiling {len(sources)} test file(s)...")
    subprocess.run(
        [
            "javac",
            "-J-Duser.language=en",
            "-J-Dfile.encoding=UTF-8",
            "-encoding", "UTF-8",
            "--release", "25",
            "-cp", classpath,
            "-d", str(TEST_CLASSES),
            *(str(s) for s in sources),
        ],
        check=True,
        cwd=ROOT,
    )

    shutil.copytree(TEST_RES, TEST_CLASSES, dirs_exist_ok=True)

    run_cp = os.pathsep.join([str(TEST_CLASSES), classpath])
    for test in TESTS:
        print(f"Running {test} (-Xverify:all)...", flush=True)
        subprocess.run(
            [
                "java", "-Xverify:all", "--add-opens", "java.base/java.lang=ALL-UNNAMED",
                "-cp", run_cp, f"dev.trailfang.{test}",
            ],
            check=True,
            cwd=ROOT,
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
