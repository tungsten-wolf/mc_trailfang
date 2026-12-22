"""Run a short, reproducible bridge drill in an empty Paper 26.4 world with GuardLab 1.9.8."""
from pathlib import Path
import argparse
import os
import shutil
import subprocess
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
PROPERTIES = """server-ip=127.0.0.1
server-port=0
max-players=1
level-name=practice
level-type=minecraft:flat
generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}]}
level-seed=78540
generate-structures=false
spawn-protection=0
view-distance=4
simulation-distance=4
white-list=true
enforce-whitelist=true
enable-rcon=false
enable-query=false
pause-when-empty-seconds=-1
"""
META = """name: LaneBench
main: lab.LaneBench
api-version: '26.4'
version: '1'
depend: [GuardLab, TrailFang]
"""


def run(paper, jar, out, repeat, rate):
    if not 1 <= repeat <= 20 or not 20 <= rate <= 100:
        raise ValueError("Repeat must be 1..20 and rate must be 20..100")
    if out.exists():
        raise FileExistsError(out)
    out.mkdir(parents=True)
    with tempfile.TemporaryDirectory(prefix="isolated-lane-", dir=out) as temp:
        bench = Path(temp).resolve()
        if bench.parent != out.resolve() or not bench.name.startswith("isolated-lane-"):
            raise ValueError("Unexpected test path")
        for folder in ["libraries", "versions", "cache"]:
            shutil.copytree(paper / folder, bench / folder)
        for name in ["server.jar", "eula.txt"]:
            shutil.copyfile(paper / name, bench / name)
        plugins = bench / "plugins"
        plugins.mkdir()
        shutil.copyfile(paper / "plugins/GuardLab.jar", plugins / "GuardLab.jar")
        shutil.copyfile(jar, plugins / "TrailFang.jar")
        classpath = [*bench.glob("versions/26.4/*.jar"), *bench.glob("libraries/**/*.jar")]
        (bench / "compile.args").write_text(
            '-cp "' + os.pathsep.join(p.as_posix() for p in classpath) + '"', encoding="utf8")
        subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "-proc:none",
                        "@compile.args", "-d", "classes", HERE / "LaneBench.java"], cwd=bench, check=True)
        with zipfile.ZipFile(plugins / "LaneBench.jar", "w") as z:
            z.writestr("plugin.yml", META)
            for f in (bench / "classes").rglob("*.class"):
                z.write(f, f.relative_to(bench / "classes"))
        (bench / "server.properties").write_text(PROPERTIES, encoding="utf8")
        (bench / "isolated-lane.test").write_text(f"{rate}\n{repeat}\n", encoding="utf8")
        with (out / "paper.log").open("wb") as stream:
            proc = subprocess.run(["java", "-XX:ActiveProcessorCount=4", "-Xms384m", "-Xmx1800m",
                                   "-jar", "server.jar", "nogui"], cwd=bench,
                                  stdout=stream, stderr=subprocess.STDOUT, timeout=125+repeat*230)
        log = (out / "paper.log").read_text(encoding="utf8", errors="replace")
        if proc.returncode or "LANE_BENCH_COMPLETE" not in log or "ERROR]" in log:
            raise RuntimeError(f"Check {out / 'paper.log'}")
        csv = bench / "results.csv"
        if len(csv.read_text().splitlines()) != 12 * repeat + 1:
            raise AssertionError("Incomplete bench")
        shutil.copyfile(csv, out / "results.csv")
        print(csv.read_text())


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("paper", type=Path, help="Local Paper folder with GuardLab and accepted EULA")
    parser.add_argument("jar", type=Path, help="TrailFang JAR under test")
    parser.add_argument("out", type=Path, help="New folder for this comparison")
    parser.add_argument("--repeat", type=int, default=1)
    parser.add_argument("--rate", type=int, default=40)
    opts = parser.parse_args()
    run(opts.paper.resolve(), opts.jar.resolve(), opts.out.resolve(), opts.repeat, opts.rate)
