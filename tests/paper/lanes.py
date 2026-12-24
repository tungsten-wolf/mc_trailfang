"""Run a short, reproducible bridge drill in an empty Paper 26.4 world with the local GuardLab plugin."""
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


def run(paper, jar, out, repeat, rate, rim=False, bolts=False, rails=False, shapes=False, obstacles=False, stairs=False, posts=False,
        turns=False, level=False, cross=False, entry=False, mesh="default", long_bridge=False, lecterns=False):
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
        probe = "ShapeMotion" if shapes else "LaneBench"
        if not shapes:
            shutil.copyfile(paper / "plugins/GuardLab.jar", plugins / "GuardLab.jar")
        shutil.copyfile(jar, plugins / "TrailFang.jar")
        if mesh != "default":
            with zipfile.ZipFile(jar) as plugin:
                config = plugin.read("config.yml").decode("utf8")
            key = "  hitbox-mesh: false"
            if config.count(key) != 1:
                raise ValueError("Expected a TrailFang JAR with the experimental mesh option")
            config = config.replace(key, "  hitbox-mesh: " + ("true" if mesh == "on" else "false"))
            (plugins / "TrailFang").mkdir()
            (plugins / "TrailFang/config.yml").write_text(config, encoding="utf8")
        classpath = [*bench.glob("versions/26.4/*.jar"), *bench.glob("libraries/**/*.jar")]
        (bench / "compile.args").write_text(
            '-cp "' + os.pathsep.join(p.as_posix() for p in classpath) + '"', encoding="utf8")
        sources = [HERE / (probe + ".java")]
        if not shapes:
            sources.append(HERE / "Obstacle.java")
        subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "-proc:none",
                        "@compile.args", "-d", "classes", *sources], cwd=bench, check=True)
        with zipfile.ZipFile(plugins / (probe + ".jar"), "w") as z:
            z.writestr("plugin.yml", META.replace("LaneBench", probe).replace("GuardLab, ", "") if shapes else META)
            for f in (bench / "classes").rglob("*.class"):
                z.write(f, f.relative_to(bench / "classes"))
        properties = PROPERTIES
        if shapes:
            properties = properties.replace("level-name=practice", "level-name=stroke_check")
            (bench / "motion.only").touch()
            (bench / "spigot.yml").write_text(
                "world-settings:\n  default:\n    entity-activation-range:\n      animals: 0\n", encoding="utf8")
        (bench / "server.properties").write_text(properties, encoding="utf8")
        modes = [rim, bolts, rails, obstacles, stairs, posts, turns, level, cross, entry, long_bridge, lecterns]
        mode = next((i for i, selected in enumerate(modes, 1) if selected), 0)
        if not shapes:
            (bench / "isolated-lane.test").write_text(f"{rate}\n{repeat}\n{mode}\n", encoding="utf8")
        with (out / "paper.log").open("wb") as stream:
            proc = subprocess.run(["java", "-XX:ActiveProcessorCount=4", "-Xms384m", "-Xmx1800m",
                                   "-jar", "server.jar", "nogui"], cwd=bench,
                                  stdout=stream, stderr=subprocess.STDOUT, timeout=125+repeat*(340 if obstacles else 230))
        log = (out / "paper.log").read_text(encoding="utf8", errors="replace")
        marker = "[ShapeMotion] RESULT complete" if shapes else "LANE_BENCH_COMPLETE"
        if proc.returncode or marker not in log or "ERROR]" in log:
            raise RuntimeError(f"Check {out / 'paper.log'}")
        if shapes:
            runs = [s.split("[ShapeMotion] ",1)[1] for s in log.splitlines() if "[ShapeMotion] RUN mode=" in s]
            if len(runs) != 224:
                raise AssertionError("Incomplete shape test")
            (out / "shapes.txt").write_text("\n".join(runs)+"\n", encoding="utf8")
            print("ShapeMotion completed 224 runs")
            return
        csv = bench / "results.csv"
        scenes = {0: 12, 1: 6, 2: 4, 3: 5, 4: 43, 5: 5, 6: 9, 7: 10, 8: 1, 9: 2, 10: 1, 11: 2, 12: 4}
        if len(csv.read_text().splitlines()) != scenes[mode] * repeat + 1:
            raise AssertionError("Incomplete bench")
        shutil.copyfile(csv, out / "results.csv")
        print(csv.read_text())


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("paper", type=Path, help="Local Paper folder with GuardLab and accepted EULA")
    parser.add_argument("jar", type=Path, help="TrailFang JAR under test")
    parser.add_argument("out", type=Path, help="New folder for this comparison")
    parser.add_argument("--repeat", type=int, default=1)
    parser.add_argument("--rate", type=int, default=20)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--rim", action="store_true", help="Four wolves at the glass stairs and honey bridge")
    modes.add_argument("--bolts", action="store_true", help="Crossbow and real arrow flight on the same bridge")
    modes.add_argument("--rails", action="store_true", help="Jump safety near a rod on a narrow glass ledge")
    modes.add_argument("--shapes", action="store_true", help="224 collision tests without GuardLab, once at 20 TPS")
    modes.add_argument("--obstacles", action="store_true", help="Active guard chasing across low obstacles, including unsafe landings")
    modes.add_argument("--stairs", action="store_true", help="Walk out onto the lip, descend, turn or leave")
    modes.add_argument("--posts", action="store_true", help="Vertical rod with a missing rear foothold")
    modes.add_argument("--turns", action="store_true", help="Brief and sustained turns at five obstacles facing north")
    modes.add_argument("--level", action="store_true", help="Repeat only the approach to level ground from --stairs")
    modes.add_argument("--cross", action="store_true", help="Repeat the two rod corner cases from --rails")
    modes.add_argument("--entry", action="store_true", help="Repeat only the approach to the glass lip from --rim")
    parser.add_argument("--mesh", choices=["on", "off", "default"], default="default",
                        help="Override the mesh switch in the isolated server only")
    modes.add_argument("--long-bridge", action="store_true", help="Hold the long bridge or turn away after 120 ticks")
    modes.add_argument("--lecterns", action="store_true", help="Pursuit across all four lectern orientations on a glass strip")
    opts = parser.parse_args()
    run(opts.paper.resolve(), opts.jar.resolve(), opts.out.resolve(), opts.repeat, opts.rate,
        opts.rim, opts.bolts, opts.rails, opts.shapes, opts.obstacles, opts.stairs, opts.posts, opts.turns, opts.level, opts.cross, opts.entry, opts.mesh, opts.long_bridge, opts.lecterns)
