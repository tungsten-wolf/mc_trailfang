"""Start an isolated, loopback-only Paper 26.4 bastion survey or endurance trial."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from lanes import PROPERTIES


def compile_probe(work, survey):
    libs = [*work.glob("versions/26.4/*.jar"), *work.glob("libraries/**/*.jar")]
    (work / "compile.args").write_text('-cp "' + os.pathsep.join(p.as_posix() for p in libs) + '"', encoding="utf8")
    java = HERE / "probe"
    if survey:
        sources = [java / "BastionSurvey.java"]
    else:
        sources = [HERE.parent / "raid/probe/Fake.java", *(p for p in sorted(java.glob("*.java")) if "Survey" not in p.name)]
    subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "--release", "25",
                    "-proc:none", "@compile.args", "-d", "classes", *sources], cwd=work, check=True)
    entry = "BastionSurvey" if survey else "BastionProbe"
    with zipfile.ZipFile(work / "plugins/BastionLab.jar", "w") as dest:
        yml = f"name: BastionLab\nmain: probe.{entry}\nversion: '1'\napi-version: '26.4'\n"
        if not survey:
            yml += "dependencies:\n  server:\n    TrailFang:\n      load: BEFORE\n      required: true\n      join-classpath: false\n"
        dest.writestr("paper-plugin.yml", yml)
        for file in (work / "classes").rglob("*.class"):
            dest.write(file, file.relative_to(work / "classes"))


def run(args):
    out = args.out.resolve()
    out.mkdir(exist_ok=False, parents=True)
    src = args.paper.resolve()
    with tempfile.TemporaryDirectory(prefix="lab-", dir=out, ignore_cleanup_errors=True) as name:
        work = Path(name)
        for lib in ("libraries", "versions", "cache"):
            shutil.copytree(src / lib, work / lib)
        shutil.copyfile(src / ("server.jar" if (src / "server.jar").exists() else "paper.jar"), work / "server.jar")
        shutil.copyfile(src / "eula.txt", work / "eula.txt")
        (work / "plugins").mkdir()
        (work / "config").mkdir()
        (work / "config/paper-global.yml").write_text("update-checker:\n  enabled: false\n", encoding="ascii")
        props = PROPERTIES.replace("max-players=1", "max-players=128").replace("generate-structures=false","generate-structures=true")
        props = props.replace("level-seed=78540",f"level-seed={args.seed}")
        (work / "server.properties").write_text(props + "online-mode=false\nenforce-secure-profile=false\nspawn-monsters=false\n",encoding="ascii")
        options = [f"-Dlab.rate={args.rate}", f"-Dlab.copies={args.copies}"]
        compile_probe(work, args.survey)
        if not args.survey:
            for p in (args.world / "worlds").iterdir():
                if not p.is_dir() or not p.name.startswith("practice"):
                    raise ValueError(p)
                shutil.copytree(p, work / p.name)
            shutil.copyfile(args.layout, work / "layout.csv")
            shutil.copyfile(args.jar, work / "plugins/TrailFang.jar")
            for f,tag in [(args.layout, "layout"),(work / "plugins/TrailFang.jar", "jar")]:
                (out / (tag+".sha256")).write_text(hashlib.sha256(f.read_bytes()).hexdigest()+"\n",encoding="ascii")
            for key in ("pack", "cycles", "offset", "span", "cooldown", "kit", "pattern", "lanes"):
                options.append("-Dlab."+key+"="+str(getattr(args,key)))
        log = out / "server.log"
        with log.open("wb") as stream:
            subprocess.run(["java","-Xms384m","-Xmx3700m","-XX:ActiveProcessorCount=3",*options,
                            "-jar","server.jar","--nogui"],cwd=work,stdout=stream,stderr=subprocess.STDOUT,
                           stdin=subprocess.DEVNULL,check=True, timeout=3600)
        content = log.read_text(encoding="utf8",errors="replace")
        if "BASTION_OK" not in content or "ERROR]" in content or "BASTION_FAIL" in content:
            raise RuntimeError(f"See {log}")
        (out / "seed.txt").write_text(str(args.seed)+"\n",encoding="ascii")
        for file in work.glob("lab-*.*"):
            if file.is_file():
                shutil.copyfile(file, out / file.name)
        if args.survey:
            (out / "worlds").mkdir()
            for p in work.glob("practice*"):
                if p.is_dir():
                    shutil.copytree(p, out / "worlds" / p.name)
            if not (out / "worlds/practice").is_dir():
                raise RuntimeError("Missing isolated checkpoint")
        print("Verified",out.name)


if __name__=="__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("paper", type=Path)
    p.add_argument("out", type=Path)
    p.add_argument("--survey", action="store_true")
    p.add_argument("--seed", type=int, default=78540)
    p.add_argument("--copies", type=int, default=2, choices=range(1,5))
    p.add_argument("--world", type=Path)
    p.add_argument("--layout", type=Path)
    p.add_argument("--jar", type=Path)
    p.add_argument("--pack", type=int, choices=(0,1,3,6,12), default=3)
    p.add_argument("--kit", choices=("iron", "diamond", "coat"), default="iron")
    p.add_argument("--rate", type=int, default=100)
    p.add_argument("--cycles", type=int, default=1)
    p.add_argument("--offset", type=int, default=0)
    p.add_argument("--span", type=int, default=1200)
    p.add_argument("--cooldown", type=int, default=120)
    p.add_argument("--pattern", choices=("mixed","swarm"), default="mixed")
    p.add_argument("--lanes", default="all")
    args=p.parse_args()
    if args.survey and any((args.world,args.layout,args.jar)):
        p.error("Use a fresh world for a survey")
    if not args.survey and not all((args.world,args.layout,args.jar)):
        p.error("Trials need --world, --layout and --jar")
    if not (20<=args.rate<=120 and 0<args.cycles<=48 and 0<=args.offset and 60<=args.cooldown<=400 and 200<=args.span<=3600):
        p.error("Invalid tick rate, count or duration")
    run(args)
