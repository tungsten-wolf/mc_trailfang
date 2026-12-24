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
PRESSURE = ("piston,piston4,wide,idle,detour,snare,plate,hall,sand,dune,neck,edge,cancel,rim,flat,trail,"
            "shore,skirmish,shooter,scatter,fan,twin,stack,cache,drift,rose,brush,thorn,post,blockade,nearpost,pour,splash,bluff,sluice,timed,drybridge,shelf,brittle,sheet,cold,packed,icepath,cracking,iceguard")
BLUFF = "facing,watching,late,close,ignited,solo,alone"
CORNERS = ("pot,compost,perch,crate,stone,glass,reverse,slab,shriek,poppy,hot,wall,mirror,"
           "quick,offset,water,trench,cliff,roof,embers,gap,remove,shut")
TRACKING = "aim,right,left,walk,wide,circle,clockwise,pause,watch,turn,back"
RUSH = ",".join(mode + scene for scene in ("normal","slow","fast","perfect","back","side","circle","press","turn","open")
                for mode in ("base","rush"))
MOTION = ",".join(mode + scene for scene in ("mid","drift","rotate","run","angle","pursuit",
                 "spin","slide","flare","chase","mirror","mirror3","cut","cut3","short","long")
                 for mode in ("base","rush"))
RUSH_HEADER = ("scene,direct,sweep,bites,exposed,falls,ports,firstAfterTurn,chain,firstBite,close,rear,locked,aim,swings").split(",")
TRACKING_HEADER = ("scene,direct,sweep,bites,exposed,falls,ports,firstAfterTurn,chain,entries,ready,late").split(",")
RECOVERY = ("pit,pocket,reversepit,nook,slot,soul,postage,pane,lip,hinge,rail,gate,tide,shallows,push,driven,coast,shadow,scaffold,slit,spur,flow,wash,brook,stream,sting,petals,thorn,terrace,weight,"
            "sealed,low,scorch,void,unsafe,open")
CONFINED = ("bin,bin13,binMirror,binTurn,binShort,binClosed,binWide,binPlaced,binVoid,binHeat,binGlass,"
            "binHead,binSafe,currentEdge,currentLine,currentMirror,currentLip,currentWall")
CHASE = "poolWall,poolFloor,poolSide,poolHunt,poolRush,poolTrack,poolSlow,poolCorner,yardHunt,yardOpen,yardTrack,yardWall"
COVER = ("rod,rodMirror,rodGap,rodRoof,rodPost,rodBeam,rodWalk,rodBare,rodLow,rodCalm,"
         "pace,paceTurn,paceHop,paceRush,paceHold,paceStop")
RECOVERY_HEADER = ("scene,direct,sweep,bites,exposed,falls,ports,firstAfterTurn,chain,idle,cleared,arrived,"
                   "burn,wither,crush,hops,perched,boxed,cornerHits").split(",")
CORNER_HEADER = ("scene,direct,sweep,bites,exposed,falls,ports,firstAfterTurn,attempts,placed,before,pinned,"
                 "chain,hot,escaped,side,entered,water,outside").split(",")
COUNTS = ("scene,direct,sweep,bites,exposed,falls,ports,firstAfterTurn,cycles,cut,missedCut,isolated,chain,"
          "shots,arrows,still,panic,crowd,blastHits,blastLoss,escaped,near,passed,triggered,caught,wither,home,"
          "coast,shared,pours,lava,burn,burning").split(",")
PILE_HEADER = COUNTS + ["fuseAt", "beforeFuse"]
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
        sources = [probe]
        if args.rush:
            probe = HERE / "RushChecks.java"
            sources.append(probe)
        elif args.tracking:
            probe = HERE / "TrackingChecks.java"
            sources.append(probe)
        elif args.recovery:
            probe = HERE / "RecoveryChecks.java"
            sources.append(probe)
        elif args.pressure or args.corners or args.piles:
            probe = HERE / ("CornerChecks.java" if args.corners else "PressureChecks.java")
            sources.append(probe)
        subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "--release", "25",
                        "-proc:none", "@compile.args", "-d", "classes",
                        pursuit / "probe/Fake.java", *sources], cwd=bench, check=True)
        meta = (pursuit / "paper-plugin.yml").read_text(encoding="utf8").replace("probe.Lanes", "probe." + probe.stem)
        with zipfile.ZipFile(plugins / "DuelChecks.jar", "w") as z:
            z.writestr("paper-plugin.yml", meta)
            for f in (bench / "classes").rglob("*.class"):
                z.write(f, f.relative_to(bench / "classes"))
        extra = [flag for flag, used in [("-Drealtime=true", args.realtime), ("-Dtrace=true", args.trace), ("-Dguard=true", args.guard)] if used]
        log = out / "server.log"
        count = len(args.scenes.split(",")) * args.repeat
        header, prefix, done = HEADER, "DUELCHECK result ", "DUELCHECK done"
        if args.pressure:
            header = COUNTS
        elif args.rush:
            header = RUSH_HEADER
        elif args.tracking:
            header = TRACKING_HEADER
        elif args.recovery:
            header = RECOVERY_HEADER
        elif args.corners:
            header = CORNER_HEADER
        elif args.piles:
            header = PILE_HEADER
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
    extra = parser.add_mutually_exclusive_group()
    extra.add_argument("--pressure", action="store_true")
    extra.add_argument("--rush", action="store_true")
    extra.add_argument("--rush-motion", action="store_true",
                       help="Paired movement and two-tick tracking scenes")
    extra.add_argument("--tracking", action="store_true")
    extra.add_argument("--recovery", action="store_true")
    extra.add_argument("--corners", action="store_true")
    extra.add_argument("--piles", action="store_true")
    parser.add_argument("--trace", action="store_true")
    parser.add_argument("--guard", action="store_true")
    parser.add_argument("--plan", choices=["strict", "visibility", "switch"])
    parser.add_argument("--realtime", action="store_true")
    options = parser.parse_args()
    if options.rush_motion:
        options.rush = True
    if options.plan and (options.guard or options.trace or options.scenes != SCENES or options.repeat != 3):
        parser.error("--plan uses a fixed set of trials, only --realtime can be added")
    if options.pressure or options.corners or options.piles or options.recovery or options.tracking or options.rush:
        scenes = (MOTION if options.rush_motion else RUSH) if options.rush else TRACKING if options.tracking else RECOVERY if options.recovery else CORNERS if options.corners else BLUFF if options.piles else PRESSURE
        if options.plan:
            parser.error("--pressure, --corners, --piles, --rush, --tracking, --recovery and --plan are separate suites")
        if options.scenes == SCENES:
            options.scenes = scenes
        if options.recovery:
            scenes += "," + CONFINED + "," + CHASE + "," + COVER
        if not set(options.scenes.split(",")).issubset(scenes.split(",")):
            parser.error("Unknown scene for this suite")
        options.guard = True
    run(options)
