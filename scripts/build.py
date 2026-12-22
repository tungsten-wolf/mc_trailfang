#!/usr/bin/env python3
"""
Pure-Java zero-ASM offline build script for TrailFang. The version comes from paper-plugin.yml.

Compiles all Java sources under src/main/java against Paper API jars in deps/,
packages src/main/resources into a clean plugin JAR, and copies the artifact to
build/TrailFang-<version>.jar and releases/TrailFang-<version>.jar.
"""

from __future__ import annotations

import hashlib
import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC_DIR = ROOT / "src" / "main" / "java"
RES_DIR = ROOT / "src" / "main" / "resources"
DEPS_DIR = ROOT / "deps"
BUILD_DIR = ROOT / "build"
CLASSES_DIR = BUILD_DIR / "offline-classes"  # Gradle owns build/classes.
RELEASES_DIR = ROOT / "releases"
VERSION = re.search(r"^version:\s*'([^']+)'", (RES_DIR / "paper-plugin.yml").read_text(encoding="utf-8"), re.M)[1]
JAR_NAME = f"TrailFang-{VERSION}.jar"


def run_javac(sources: list[Path], classpath: str) -> None:
    if CLASSES_DIR.exists():
        shutil.rmtree(CLASSES_DIR)
    CLASSES_DIR.mkdir(parents=True, exist_ok=True)

    argfile = BUILD_DIR / "javac.args"
    lines = [
        "-encoding", "UTF-8",
        "--release", "25",
        "-Xlint:deprecation",
        "-d", str(CLASSES_DIR),
        "-cp", classpath,
    ]
    lines.extend(str(p) for p in sources)
    argfile.write_text("\n".join(lines) + "\n", encoding="utf-8")

    proc = subprocess.run(
        ["javac", "-J-Duser.language=en", "-J-Dfile.encoding=UTF-8", f"@{argfile}"],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    if proc.stdout:
        print(proc.stdout.rstrip())
    if proc.stderr:
        print(proc.stderr.rstrip(), file=sys.stderr)
    if proc.returncode != 0:
        raise SystemExit(f"javac failed with exit code {proc.returncode}")


def package_jar(target: Path) -> str:
    target.parent.mkdir(parents=True, exist_ok=True)
    seen: set[str] = set()
    with zipfile.ZipFile(target, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        zf.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nCreated-By: TrailFang Pure-Java Builder\n")
        seen.add("META-INF/MANIFEST.MF")

        for base in (CLASSES_DIR, RES_DIR):
            if not base.exists():
                continue
            for path in sorted(base.rglob("*")):
                if path.is_dir():
                    continue
                rel = path.relative_to(base).as_posix()
                if rel in seen:
                    raise SystemExit(f"Duplicate JAR entry detected: {rel}")
                seen.add(rel)
                zf.write(path, rel)

    sha = hashlib.sha256(target.read_bytes()).hexdigest()
    return sha


def main() -> int:
    deps = sorted(DEPS_DIR.glob("*.jar"))
    if not deps:
        raise SystemExit(f"No dependency JARs found in {DEPS_DIR}")
    sources = sorted(SRC_DIR.rglob("*.java"))
    if not sources:
        raise SystemExit(f"No Java sources found in {SRC_DIR}")

    classpath = os.pathsep.join(str(p) for p in deps)
    print(f"Compiling {len(sources)} pure-Java source files (zero ASM patchers)...")
    run_javac(sources, classpath)

    build_jar = BUILD_DIR / JAR_NAME
    sha = package_jar(build_jar)

    RELEASES_DIR.mkdir(parents=True, exist_ok=True)
    release_jar = RELEASES_DIR / JAR_NAME
    shutil.copy2(build_jar, release_jar)

    with zipfile.ZipFile(release_jar, "r") as zf:
        class_count = sum(1 for n in zf.namelist() if n.endswith(".class"))
        res_count = sum(1 for n in zf.namelist() if not n.endswith(".class") and not n.endswith("/"))

    print(f"Built {release_jar} ({release_jar.stat().st_size:,} bytes, {class_count} classes, {res_count} resources)")
    print(f"SHA-256: {sha}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
