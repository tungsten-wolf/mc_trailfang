"""Build MeshProbe and run it in an isolated, loopback-only Paper 26.4 world."""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
DEFAULT = ["plan-chase.txt", "plan.txt", "plan-edges.txt"]
PROPERTIES = """server-ip=127.0.0.1
server-port=0
level-name=meshreview
level-type=minecraft:flat
generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}]}
level-seed=78540
generate-structures=false
max-players=3
view-distance=6
simulation-distance=5
white-list=true
enforce-whitelist=true
enable-rcon=false
enable-query=false
online-mode=true
pause-when-empty-seconds=-1
"""


def build(paper, work):
    jars = sorted(paper.glob("versions/26.4/*.jar")) + sorted(paper.glob("libraries/**/*.jar"))
    if not jars:
        raise FileNotFoundError("Missing Paper libraries. Use a folder that has already run Paper 26.4.")
    cp = os.pathsep.join(file.as_posix() for file in jars)
    (work / "compile.args").write_text(f'-cp "{cp}"\n', encoding="utf-8")
    subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "-proc:none", "--release", "25",
                    "@compile.args", "-d", "classes", *sorted((HERE / "probe").glob("*.java"))], cwd=work, check=True)
    with zipfile.ZipFile(work / "plugins/MeshProbe.jar", "w") as archive:
        archive.write(HERE / "paper-plugin.yml", "paper-plugin.yml")
        for file in (work / "classes").rglob("*.class"):
            archive.write(file, file.relative_to(work / "classes"))


def run(args):
    paper = args.paper.resolve()
    jar = args.jar.resolve()
    plans = [args.plan] if args.plan else [HERE / name for name in DEFAULT]
    plan = "" if args.pane else "\n".join(p.read_text(encoding="utf-8").strip() for p in plans) + "\n"
    trials = sum(int(line.split()[3]) for line in plan.splitlines() if line.strip() and not line.lstrip().startswith("#"))
    if not args.pane and not trials:
        raise ValueError("Empty plan")
    with zipfile.ZipFile(jar) as archive:
        config = archive.read("config.yml").decode("utf-8")
    if args.mesh == "on":
        if config.count("hitbox-mesh: false") != 1:
            raise ValueError("Expected one hitbox-mesh setting")
        config = config.replace("hitbox-mesh: false", "hitbox-mesh: true")
    elif args.mesh in {"follow", "combat"}:
        key = f"hitbox-mesh-{args.mesh}"
        config, changes = re.subn(rf"(?m)^  # {key}: (?:true|false)$", f"  {key}: true", config)
        if changes != 1:
            raise ValueError(f"No {key} example in this build")
    elif "hitbox-mesh: true" in config:
        raise ValueError("This build does not default to off")
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=False)
    (out / "plan.txt").write_text(plan, encoding="utf-8")
    with tempfile.TemporaryDirectory(dir=out, prefix="isolated-mesh-") as temp:
        work = Path(temp)
        plugins = work / "plugins"
        (plugins / "TrailFang").mkdir(parents=True)
        build(paper, work)
        server = paper / "server.jar"
        shutil.copyfile(server if server.exists() else paper / "paper.jar", work / "server.jar")
        shutil.copyfile(paper / "eula.txt", work / "eula.txt")
        for directory in ("libraries", "versions", "cache"):
            shutil.copytree(paper / directory, work / directory)
        shutil.copyfile(jar, plugins / "TrailFang.jar")
        (plugins / "TrailFang/config.yml").write_text(config, encoding="utf-8")
        (work / "server.properties").write_text(PROPERTIES, encoding="utf-8")
        shutil.copyfile(out / "plan.txt", work / "plan.txt")
        cmd = ["java", "-XX:ActiveProcessorCount=4", "-Xms384m", "-Xmx1900m", "-Duser.language=en", "-Dfile.encoding=UTF-8"]
        if args.realtime:
            cmd.append("-Drealtime=true")
        if args.pane:
            cmd.append("-Dpane=true")
        with (out / "probe.log").open("wb") as log:
            subprocess.run([*cmd, "-jar", "server.jar", "nogui"], cwd=work, stdin=subprocess.DEVNULL,
                           stdout=log, stderr=subprocess.STDOUT, timeout=max(600, trials * 35), check=True)
    text = (out / "probe.log").read_text(encoding="utf-8", errors="replace")
    records = [line.split("PROBE ", 1)[1] for line in text.splitlines() if "PROBE " in line]
    results = [line for line in records if re.match(r"^\w+\s+(?:chase|follow|walk)\s+n\d+", line)]
    panes = [line for line in records if line.startswith("PANE ")]
    if "ERROR]" in text or "done" not in records or len(results) != trials or len(panes) != int(args.pane):
        raise RuntimeError(f"Incomplete measurement. See {out / 'probe.log'}")
    selected = [line for line in records if line.startswith(("PANE ", "CHANGE ", "PLAN ")) or line in results]
    (out / "results.txt").write_text("\n".join(selected) + "\n", encoding="utf-8", newline="\n")
    print(*selected, sep="\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("jar", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--mesh", choices=("off", "on", "follow", "combat"), required=True)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--plan", type=Path, help="Default runs chase, follow and edges in order")
    mode.add_argument("--pane", action="store_true", help="Check the adjacent pane separately")
    parser.add_argument("--realtime", action="store_true", help="Run at 20 TPS instead of sprinting")
    run(parser.parse_args())
