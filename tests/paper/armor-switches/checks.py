"""Run SwitchProbe on an isolated Paper runtime, including a real world restart."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from lanes import PROPERTIES


def prepare(world, paper, jar, classes):
    plugins = world / "plugins"
    (plugins / "TrailFang").mkdir(parents=True)
    for folder in ("libraries", "versions", "cache"):
        shutil.copytree(paper / folder, world / folder)
    server = paper / ("server.jar" if (paper / "server.jar").exists() else "paper.jar")
    shutil.copyfile(server, world / "paper.jar")
    shutil.copyfile(paper / "eula.txt", world / "eula.txt")
    shutil.copyfile(jar, plugins / "TrailFang.jar")
    settings = PROPERTIES.replace("max-players=1", "max-players=50")
    (world / "server.properties").write_text(
        settings + "online-mode=false\nenforce-secure-profile=false\n", encoding="ascii")
    (world / "config").mkdir()
    (world / "config/paper-global.yml").write_text("update-checker:\n  enabled: false\n", encoding="ascii")
    with zipfile.ZipFile(plugins / "SwitchProbe.jar", "w") as probe:
        probe.write(HERE / "paper-plugin.yml", "paper-plugin.yml")
        for file in classes.rglob("*.class"):
            probe.write(file, file.relative_to(classes))


def check(paper, jar, out):
    out.mkdir(parents=True, exist_ok=False)
    sha = hashlib.sha256(jar.read_bytes()).hexdigest()
    with zipfile.ZipFile(jar) as source:
        default = source.read("config.yml").decode("utf-8")
    with tempfile.TemporaryDirectory(dir=out, ignore_cleanup_errors=True) as tmp:
        home = Path(tmp)
        classes = home / "classes"
        classes.mkdir()
        deps = [*paper.glob("versions/26.4/*.jar"), *paper.glob("libraries/**/*.jar")]
        cp = os.pathsep.join(f.as_posix() for f in deps)
        (home / "compile.args").write_text(f'-cp "{cp}"', encoding="utf-8")
        subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-nowarn", "--release", "25", "-proc:none",
                        "-encoding", "UTF-8", "-d", classes, "@compile.args", *sorted((HERE / "probe").glob("*.java"))],
                       cwd=home, check=True)
        # Stage 3 includes material affinity, scute recipes and equipment checks added in 3.89.
        for stage, expected in enumerate((1, 7, 73), 1):
            world = home / ("restart" if stage < 3 else "live")
            if stage != 2:
                prepare(world, paper, jar, classes)
            enabled = "false" if stage == 2 else "true"
            config, count = re.subn(r"(?m)^  custom-enchantments-enabled: .*",
                                    "  custom-enchantments-enabled: " + enabled, default)
            if count != 1 or hashlib.sha256((world / "plugins/TrailFang.jar").read_bytes()).hexdigest() != sha:
                raise ValueError("Unexpected config or JAR")
            (world / "plugins/TrailFang/config.yml").write_text(config, encoding="utf-8", newline="\n")
            log = out / f"stage{stage}.log"
            with log.open("wb") as stream:
                subprocess.run(["java", "-XX:ActiveProcessorCount=3", "-Xms384m", "-Xmx2G", "-jar", "paper.jar", "--nogui"],
                               cwd=world, stdout=stream, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                               timeout=500, env=dict(os.environ, STAGE=str(stage)), check=True)
            text = log.read_text(encoding="utf-8", errors="replace")
            if (f"PROBE done: {expected} ok, 0 failed" not in text or text.count("PROBE ok") != expected
                    or "PROBE FAIL" in text or "ERROR]" in text):
                raise ValueError(f"Stage {stage} failed, see {log}")
            print(f"Stage {stage}: {expected} checks passed", flush=True)
    (out / "jar.sha256").write_text(sha + "\n", encoding="ascii")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path, help="Initialized Paper 26.4 with accepted EULA")
    parser.add_argument("jar", type=Path)
    parser.add_argument("out", type=Path, help="New output directory")
    args = parser.parse_args()
    check(args.paper.resolve(), args.jar.resolve(), args.out.resolve())
