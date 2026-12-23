"""Paper 26.4 duel regression checks. No live world, player files or private config are copied."""
from pathlib import Path
import argparse
import csv
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from lanes import PROPERTIES

SCENES = "bank,bank4,bankwall,bankturn,cut,cut4,abort,corner,blind,cart,carttrigger,crystal,crystallow,archer,archer4"
HEADER = "scene,direct,sweep,bites,exposed,lip,crowded,falls,ports,firstAfterTurn,missedCut,blind,idleZone,primedZone,better,stale,worse,ignored,arrows,fireZone,fastZone".split(",")
AUDIT = ("ground,mode,wolves,run,damage,sweeps,bites,exposed,gap,cooldown,freeze,heldHits,heldBites,heldDanger,"
         "blindTicks,blindBack,blindAmbush,backTicks,briefTicks,toggle,residue,ports,falls").split(",")


def run(args):
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=False)
    with tempfile.TemporaryDirectory(prefix="duel-", dir=out, ignore_cleanup_errors=True) as temp:
        bench = Path(temp)
        for folder in ("cache", "libraries", "versions"):
            shutil.copytree(args.paper / folder, bench / folder)
        for name in ("server.jar", "eula.txt"):
            shutil.copyfile(args.paper / name, bench / name)
        plugins = bench / "plugins"
        plugins.mkdir()
        shutil.copyfile(args.jar, plugins / "TrailFang.jar")
        properties = PROPERTIES.replace("max-players=1", "max-players=4")
        (bench / "server.properties").write_text(properties + "online-mode=false\nenforce-secure-profile=false\n", encoding="utf8")
        libs = [*bench.glob("versions/26.4/*.jar"), *bench.glob("libraries/**/*.jar")]
        (bench / "compile.args").write_text('-cp "' + os.pathsep.join(p.as_posix() for p in libs) + '"', encoding="utf8")
        pursuit = HERE.parent / "pursuit"
        probe = pursuit / "probe/Lanes.java" if args.plan else HERE / "DuelChecks.java"
        subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "--release", "25",
                        "-proc:none", "@compile.args", "-d", "classes",
                        pursuit / "probe/Fake.java", probe], cwd=bench, check=True)
        meta = (pursuit / "paper-plugin.yml").read_text(encoding="utf8").replace("probe.Lanes", "probe." + probe.stem)
        with zipfile.ZipFile(plugins / "DuelChecks.jar", "w") as z:
            z.writestr("paper-plugin.yml", meta)
            for f in (bench / "classes").rglob("*.class"):
                z.write(f, f.relative_to(bench / "classes"))
        extra = [flag for flag, used in [("-Drealtime=true", args.realtime), ("-Dtrace=true", args.trace), ("-Dguard=true", args.guard)] if used]
        log = out / "server.log"
        count = len(args.scenes.split(",")) * args.repeat
        header, prefix, done = HEADER, "DUELCHECK result ", "DUELCHECK done"
        if args.plan:
            header, prefix, done = AUDIT, "PROBE AUDIT ", "PROBE done"
            plan = (HERE / (args.plan + ".txt")).read_text(encoding="utf8")
            (bench / "plan.txt").write_text(plan, encoding="utf8")
            count = sum(int(line.split()[3]) for line in plan.splitlines() if line.strip())
            if args.plan == "visibility":
                extra.append("-Dnodmg=true")
        with log.open("wb") as stream:
            subprocess.run(["java", "-Xms384m", "-Xmx1800m", "-XX:ActiveProcessorCount=3", "-DduelChecks=true",
                            "-Dscenes=" + args.scenes, "-Drepeat=" + str(args.repeat), *extra,
                            "-jar", "server.jar", "--nogui"], cwd=bench, stdout=stream, stderr=subprocess.STDOUT,
                           stdin=subprocess.DEVNULL, timeout=240+count*40, check=True)
        text = log.read_text(encoding="utf8", errors="replace")
        rows = [line.split(prefix, 1)[1].split(",") for line in text.splitlines() if prefix in line]
        if (done not in text or "DUELCHECK failed" in text or "ERROR]" in text
                or len(rows) != count or any(len(r) != len(header) for r in rows)):
            raise RuntimeError(f"Failed measurements, see {log}")
        if args.plan == "switch" and int(rows[0][header.index("toggle")]) < 0:
            raise RuntimeError(f"No prediction triggered before reload, see {log}")
        if args.plan == "visibility" and any(int(r[header.index("blindTicks")]) == 0 for r in rows):
            raise RuntimeError(f"No period without a witness, see {log}")
        with (out / "results.csv").open("w", newline="", encoding="utf8") as f:
            writer = csv.writer(f)
            writer.writerow(header)
            writer.writerows(rows)
        print(*[line for line in text.splitlines() if "DUELCHECK version " in line or "PROBE ready " in line])
        print((out / "results.csv").read_text(encoding="utf8"))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("paper", type=Path)
    parser.add_argument("jar", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--repeat", type=int, default=3, choices=range(1, 31))
    parser.add_argument("--scenes", default=SCENES)
    parser.add_argument("--trace", action="store_true")
    parser.add_argument("--guard", action="store_true")
    parser.add_argument("--plan", choices=["strict", "visibility", "switch"])
    parser.add_argument("--realtime", action="store_true")
    options = parser.parse_args()
    if options.plan and (options.guard or options.trace or options.scenes != SCENES or options.repeat != 3):
        parser.error("--plan uses a fixed set of trials, only --realtime can be added")
    run(options)
