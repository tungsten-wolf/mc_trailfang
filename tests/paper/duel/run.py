"""Paper 26.4 duel regression checks. No live world, player files or private config are copied."""
from pathlib import Path
import argparse
import csv
import hashlib
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from lanes import PROPERTIES

SWIM = ("player,wildOpen,steady,finOpen,wildFlowIdle,guardFlowIdle,wildFlow,guardFlow,"
        "wildFlowHit,guardFlowHit,finFlowHit,beach,guardFlowUp,turn")
PACE = "input1.0,input1.2,input1.34,vanilla,base1,rush1,learn1,base4,rush4,learn4,owner,transfer,water1.0,waterGuard,waterOwner"
RIM = ",".join(mode + field for field in
               "edge edge4 pace pace4 near near4 shift shift4 hop hop4 hide hide4 post post4 empty empty4 flat wide mirror mirror4 axis axis4 end end4".split()
               for mode in ("base","rush","aiwk"))
FINS = "steady,fin1,fin2,finOpen"
INTENT = "charge,strafe,feint,back,leave,push,eat,raise,draw,order"
DEFENSE = "ownerWalk1,ownerWalk3,ownerSprint1,ownerSprint3,chaseSprint1,chaseSprint3,post1,post3"
WARD = "push1,push3,turn1,turn3,step1,step3,dodge1,dodge3"
ESCORT = ",".join(path + size for path in ("cross", "bend", "arc", "reverse", "meal", "flee", "sprint") for size in "13")
HUMAN = ",".join(path + size for path in ("orbit", "switchback", "recover") for size in "13")
CURVES = ",".join(path + size for path in ("tight", "sweep", "figure", "kite", "snack", "shield") for size in "13")
TRANSITIONS = "brake3,crawl3,restart3,hold3,release3,feint3,bait3"
MOBS = "zombie1,zombie3,mortal1,mortal3"
MOBS_HEADER = "scene,run,ownerHits,wolfHits,bites,away,push,ports".split(",")
WARD_HEADER = "scene,run,firstOwnerHit,firstBite,ownerHits,blocked,wolfHits,bites,gap,away,ports".split(",")
RANGE = "seen1,wall1,near1,near3,far1,far3,gone1,gone3,back1,back3,walkNear1,walkNear3,walkFar1,walkFar3"
BODY = "lure1,lure3,decoy1,decoy3,shove,plain,ledge,ledge3"
SHAKE = ",".join(mode + field for field in "open face near bank turn pool soaked drop wall sit lip opposite away clash".split()
                 for mode in ("base","rush","aiwk"))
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
STRAND = ("notch,notch4,notchVoid,web,webTop,bins,binsSide,binCorner,dug,queue,roost,roost2,roostHigh,roostLava,"
          "overVat,overVatFar,overVatNear,overVatPack,overHopper,overRod,overAnvil,overPot,overBell,overPane,overDirt,overDrip,"
          "liftVat,liftVatPack,liftAnvil,liftDirt,liftDrip,ridgeVat,ridgeDirt,"
          "penVat,penHopper,penRod,penAnvil,penPot,penBell,penDrip,penBush,penDoor,penVat2,penBush2,"
          "perchHopper,perchAnvil,perchBell,perchPot,perchRod,perchDrip,"
          "tide1,tide2,tide3,tide4,tideNear1,tideNear3,tideTurn1,tideTurn3,tideIn1,tideIn2,tideIn3,tideGo3,tideHunt1,tideHunt2,tideHunt3,tideHunt4,tideKite1,tideKite2,tideKite3,tideKite4,"
          "holes,holes3,holesIn,holesIn3,swimWall,swimFollow,shoreKite,shoreKite3,shoreHold,shoreLand,shoreDance,shoreDance3")
STRAND_HEADER = ("scene,direct,sweep,bites,exposed,falls,ports,firstAfterTurn,chain,idle,left,fallDamage,"
                 "wetHits,wetTicks,engaged").split(",")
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
        if not getattr(args, "standalone", False):
            shutil.copyfile(args.jar, plugins / "TrailFang.jar")
            fingerprint = hashlib.sha256((plugins / "TrailFang.jar").read_bytes()).hexdigest()
            (out / "tested.sha256").write_text(fingerprint + "\n", encoding="ascii")
        kit = getattr(args, "kit", None)
        if kit:
            shutil.copyfile(kit, plugins / "GuardLab.jar")
            # KitChecks places the dummy at Y=80 and tests ring-outs at Y=72 on the original flat arena.
            (plugins / "GuardLab").mkdir()
            (plugins / "GuardLab/arena.flat").touch()
            (plugins / "GuardLab/arena.new").touch()
        properties = PROPERTIES if kit else PROPERTIES.replace("max-players=1", "max-players=4")
        (bench / "server.properties").write_text(properties + "online-mode=false\nenforce-secure-profile=false\n", encoding="utf8")
        # The check for a newer Paper logs errors without a network, which would count as a failed run.
        (bench / "config").mkdir()
        (bench / "config/paper-global.yml").write_text("update-checker:\n  enabled: false\n", encoding="ascii")
        libs = [*bench.glob("versions/26.4/*.jar"), *bench.glob("libraries/**/*.jar")]
        (bench / "compile.args").write_text('-cp "' + os.pathsep.join(p.as_posix() for p in libs) + '"', encoding="utf8")
        pursuit = HERE.parent / "pursuit"
        probe = pursuit / "probe/Lanes.java" if args.plan else HERE / "DuelChecks.java"
        sources = [probe]
        if getattr(args, "escort", False) or getattr(args, "ward", False):
            sources.append(HERE / "EscortAudit.java")
        if getattr(args, "swim", False):
            probe = HERE / "SwimmingChecks.java"
            sources.append(probe)
        elif getattr(args, "water", False):
            probe = HERE / "WaterChecks.java"
            sources.append(probe)
        elif getattr(args, "intent", False):
            probe = HERE / "IntentChecks.java"
            sources.append(probe)
        elif getattr(args, "defense", False):
            probe = HERE / "DefenseChecks.java"
            sources.append(probe)
        elif getattr(args, "pack_check", False):
            probe = HERE / "PackChecks.java"
            sources.append(probe)
        elif getattr(args, "human", False) or getattr(args, "spar_check", False):
            probe = HERE / ("SparChecks.java" if args.spar_check else "HumanChecks.java")
            sources.append(probe)
            shutil.copyfile(HERE.parents[2] / "build/TrailSpar-1.0.0.jar", plugins / "TrailSpar.jar")
        elif getattr(args, "ward", False) or getattr(args, "escort", False):
            probe = HERE / "WardChecks.java"
            sources.append(probe)
        elif getattr(args, "mobs", False):
            probe = HERE / "MobChecks.java"
            sources.append(probe)
        elif getattr(args, "body", False):
            probe = HERE / "BodyChecks.java"
            sources.append(probe)
        elif getattr(args, "range", False):
            probe = HERE / "RangeChecks.java"
            sources.append(probe)
        elif getattr(args, "post", False):
            probe = HERE / "PostChecks.java"
            sources.append(probe)
        elif getattr(args, "concert", False):
            probe = HERE / "ConcertChecks.java"
            sources.append(probe)
            if getattr(args, "local_guards", False) or getattr(args, "no_skirmish", False):
                cfg = plugins / "TrailFang" / "config.yml"
                cfg.parent.mkdir(exist_ok=True)
                cfg.write_text("settings-version: 53\ncombat:\n"
                               + ("  guard-pursuit-distance: 0\n" if args.local_guards else "")
                               + ("  guard-skirmish: false\n" if args.no_skirmish else ""), encoding="ascii")
                # Save only the minimal generated test settings, before server migration.
                shutil.copyfile(cfg, out / "guard-settings.yml")
        elif getattr(args, "pace", False):
            probe = HERE / "PaceChecks.java"
            sources.append(probe)
            # Recreate the old defaults, never the operator's server settings.
            if args.legacy:
                cfg = plugins / "TrailFang" / "config.yml"
                cfg.parent.mkdir()
                cfg.write_text("settings-version: 40\nmovement:\n  follow-speed: 1.22\n"
                               "  chase-speed: 1.34\n  flee-speed: 1.36\n  swim-speed: 1.2\n"
                               "  emergency-speed-bonus: 0.08\n", encoding="ascii")
        elif kit:
            probe = HERE / "KitChecks.java"
            sources.append(probe)
        elif getattr(args, "rally", False):
            probe = HERE / "RallyChecks.java"
            sources.extend((probe, HERE / "Rival.java"))
        elif getattr(args, "policy", False):
            probe = HERE / "PolicyChecks.java"
            sources.extend((probe, HERE / "Rival.java"))
        elif getattr(args, "shake", False) or getattr(args, "rim", False):
            probe = HERE / ("ShakeChecks.java" if args.shake else "RimChecks.java")
            sources.append(probe)
        elif args.rush:
            probe = HERE / "RushChecks.java"
            sources.append(probe)
        elif args.tracking:
            probe = HERE / "TrackingChecks.java"
            sources.append(probe)
        elif getattr(args, "strand", False):
            probe = HERE / "StrandChecks.java"
            sources.append(probe)
        elif args.recovery:
            probe = HERE / "RecoveryChecks.java"
            sources.append(probe)
        elif args.pressure or args.corners or args.piles:
            probe = HERE / ("CornerChecks.java" if args.corners else "PressureChecks.java")
            sources.append(probe)
        if getattr(args, "bonus", None) is not None:
            cfg = plugins / "TrailFang" / "config.yml"
            cfg.parent.mkdir(exist_ok=True)
            with cfg.open("a", encoding="ascii") as f:
                f.write(("" if f.tell() else "settings-version: 46\nmovement:\n") + f"  combat-speed-bonus: {args.bonus}\n")
        if getattr(args, "mesh", False):
            cfg = plugins / "TrailFang" / "config.yml"
            cfg.parent.mkdir(exist_ok=True)
            with cfg.open("a", encoding="ascii") as f:
                f.write(("" if f.tell() else "settings-version: 46\n") + "compatibility:\n  hitbox-mesh: true\n")
        subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "--release", "25",
                        "-proc:none", "@compile.args", "-d", "classes",
                        pursuit / "probe/Fake.java", *sources], cwd=bench, check=True)
        meta = (pursuit / "paper-plugin.yml").read_text(encoding="utf8").replace("probe.Lanes", "probe." + probe.stem)
        with zipfile.ZipFile(plugins / "DuelChecks.jar", "w") as z:
            z.writestr("paper-plugin.yml", meta)
            for f in (bench / "classes").rglob("*.class"):
                z.write(f, f.relative_to(bench / "classes"))
        extra = [flag for flag, used in [("-Drealtime=true", args.realtime), ("-Dtrace=true", args.trace), ("-Dguard=true", args.guard)] if used]
        if getattr(args, "mob_time", None) is not None:
            extra.append(f"-Dmob.time={args.mob_time}")
        if getattr(args, "mob_formation", None):
            extra.append(f"-Dmob.formation={args.mob_formation}")
        if getattr(args, "mob_seed", None) is not None:
            extra.append(f"-Dmob.seed={args.mob_seed}")
        if getattr(args, "mob_moves", False):
            extra.append("-Dmob.moves=true")
        if getattr(args, "escort", False):
            extra += ["-Descort=true", "-Doffset=" + str(args.offset)]
            if getattr(args, "server_sword", False):
                extra.append("-DserverSword=true")
            if getattr(args, "until_turn", False):
                extra.append("-DuntilTurn=true")
            if getattr(args, "swap_resistance", False):
                extra.append("-DswapResistance=true")
            if getattr(args, "pack_exposure", False):
                extra.append("-DpackExposure=true")
            if getattr(args, "pack_events", False):
                extra.append("-DpackDecisions=true")
            if getattr(args, "windows", False):
                extra.append("-DescortWindows=true")
            if getattr(args, "opponent", None):
                extra.append("-Dopponent=" + args.opponent.upper())
            if getattr(args, "fresh_pack", False):
                extra.append("-DfreshPack=true")
            if getattr(args, "pack_audit", False):
                extra.append("-DescortAudit=true")
                if getattr(args, "pack_motion", False):
                    extra.append("-DpackMotion=true")
            if getattr(args, "bout", False):
                extra.append("-Dbout=true")
            if getattr(args, "ridge_return", False):
                extra.append("-DridgeReturn=true")
            if getattr(args, "ridge_start", None) is not None:
                extra.append("-DridgeStart=" + str(args.ridge_start))
            if getattr(args, "recorded", None):
                shutil.copyfile(args.recorded, bench / "movement.csv")
                extra.append("-Drecorded=true")
                if getattr(args, "track_profile", None):
                    extra.append("-DtrackProfile=" + args.track_profile)
                if getattr(args, "motion", False):
                    extra.append("-DmeasureMotion=true")
            if (args.no_prediction or args.trajectory or args.legacy_intent or getattr(args, "no_pack_ward", False)
                    or getattr(args, "no_release", False) or getattr(args, "no_ward_rush", False)):
                cfg = plugins / "TrailFang" / "config.yml"
                cfg.parent.mkdir(exist_ok=True)
                with cfg.open("a", encoding="ascii") as f:
                    f.write(("" if f.tell() else "settings-version: 51\n") + "combat:\n")
                    if args.no_prediction:
                        f.write("  ward-prediction: false\n")
                    if args.trajectory:
                        f.write(f"  ward-trajectory: {args.trajectory}\n")
                    if getattr(args, "no_pack_ward", False):
                        f.write("  ward-cooperation: false\n")
                    if getattr(args, "no_release", False) or getattr(args, "no_pack_ward", False):
                        f.write("  ward-shield-release: false\n")
                    if getattr(args, "no_ward_rush", False) or getattr(args, "no_pack_ward", False):
                        f.write("  ward-rush: false\n")
                    if args.legacy_intent:
                        f.write("  ward-intent: false\n")
        if getattr(args, "stubborn", False):
            extra.append("-Dstubborn=true")
        if getattr(args, "base", None):
            extra.append("-Dbase=" + args.base)
        if getattr(args, "wolves", 1) > 1:
            extra.append("-Dwolves=" + str(args.wolves))
            if args.solo:
                extra.append("-Dsolo=true")
        if getattr(args, "mortal", None):
            extra.append("-Dmortal=" + args.mortal)
        if getattr(args, "broad_floor", False):
            extra.append("-DbroadFloor=true")
        if getattr(args, "swim_follow", False):
            extra.append("-DswimFollow=true")
        if getattr(args, "bare", False):
            extra.append("-Dbare=true")
        if getattr(args, "cover", False):
            extra.append("-Dcover=true")
        if getattr(args, "counter", False):
            extra.append("-Dcounter=true")
        if getattr(args, "combo", False):
            extra.append("-Dcombo=true")
        if getattr(args, "rival", None):
            extra.append("-Drival=" + args.rival)
        if getattr(args, "partners", None):
            extra.append("-Dpartners=" + args.partners)
        if getattr(args, "control", None):
            extra.append("-Dcontrol=" + args.control)
        log = out / "server.log"
        count = len(args.scenes.split(",")) * args.repeat
        header, prefix, done = HEADER, "DUELCHECK result ", "DUELCHECK done"
        if getattr(args, "swim", False):
            header = "scene run ports".split()
        elif getattr(args, "intent", False):
            header = "scene run first advance screen leave neutral active ports".split()
        elif getattr(args, "defense", False):
            header = "scene run ownerHitAt firstBite hitsBeforeBite ownerHits wolfHits bites seated ports".split()
        elif getattr(args, "spar_check", False) or getattr(args, "pack_check", False):
            header = "scene checks ports".split()
        elif getattr(args, "bout", False):
            header = "scene run conceded endTick ownerHits wolfHits bites swings walked style ports".split()
        elif getattr(args, "human", False):
            header = ("scene run firstOwnerHit firstBite ownerHits wolfHits bites gap away ports "
                      "survivors closeTicks swings walked style").split()
        elif getattr(args, "ward", False):
            header = WARD_HEADER
        elif getattr(args, "escort", False):
            header = WARD_HEADER + ["survivors", "closeTicks"]
        elif getattr(args, "mobs", False):
            header = MOBS_HEADER
        elif getattr(args, "body", False):
            header = "scene run bites interval farthest awayTicks home pushes push bend ports empty".split()
        elif getattr(args, "range", False):
            header = "scene run bites firstBite lateBites held farthest awayTicks empty home ports".split()
        elif getattr(args, "post", False):
            header = "scene seed wolves pace meanDistance farthest insideTicks direct sweeps bites ports".split()
        elif getattr(args, "water", False):
            header = ("scene kind wolves seed end ticks lost foeLoss ownerLoss wolfLoss bites blows wetBlows "
                      "ownerBlows firstBite drowned air ports").split()
        elif getattr(args, "concert", False):
            header = ("scene seed kind wolves hits1 sweeps1 bites1 hits2 sweeps2 bites2 rear entries soloFront "
                      "stuck nearest away ports first burns falls").split()
        elif getattr(args, "pace", False):
            header = "scene run bites ports".split()
        elif kit:
            header = "index wolves rush learned".split()
            count = 8
        elif getattr(args, "rally", False):
            header = ("scene seed field wolves release direct sweep focus chain exposed alone crowd idle trapped "
                      "exit join firstBite early later turn falls ports overspeed "
                      "reengage assist earlyEscape soloExposure overlap").split()
        elif getattr(args, "policy", False):
            header = ("scene seed pattern lag delay cooldown direct bites chain firstBite close rear "
                      "locked aim swings exposed span100 falls ports").split()
            if getattr(args, "wolves", 1) > 1:
                header += ["wolves", "sweeps", "crowd", "opposite"]
        elif getattr(args, "shake", False):
            header = "scene start shaking fighting moving delay pause travel100 bites first exposed falls ports".split()
        elif getattr(args, "rim", False):
            header = "scene wolves falls ports bites after crossed jumps high edge down back".split()
        elif args.pressure:
            header = COUNTS
        elif args.rush:
            header = RUSH_HEADER
        elif args.tracking:
            header = TRACKING_HEADER
        elif getattr(args, "strand", False):
            header = STRAND_HEADER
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
        if getattr(args, "preload_arena", False):
            extra.append("-DpreloadArena=true")
        with log.open("wb") as stream:
            subprocess.run(["java", "-Xms384m", "-Xmx1800m", "-XX:ActiveProcessorCount=3", "-DduelChecks=true",
                            "-Dscenes=" + args.scenes, "-Drepeat=" + str(args.repeat), *extra,
                            "-jar", "server.jar", "--nogui"], cwd=bench, stdout=stream, stderr=subprocess.STDOUT,
                           stdin=subprocess.DEVNULL, timeout=240+count*40, check=True)
        text = log.read_text(encoding="utf8", errors="replace")
        rows = [line.split(prefix, 1)[1].split(",") for line in text.splitlines() if prefix in line]
        if getattr(args, "preload_arena", False) and "DUELCHECK prepared 16" not in text:
            raise RuntimeError(f"Arena did not finish loading, see {log}")
        if (done not in text or "DUELCHECK failed" in text or "ERROR]" in text
                or len(rows) != count or any(len(r) != len(header) for r in rows)):
            raise RuntimeError(f"Failed measurements, see {log}")
        if getattr(args, "standalone", False) and "DUELCHECK version standalone" not in text:
            raise RuntimeError("Expected a standalone TrailSpar test")
        if getattr(args, "escort", False) and getattr(args, "no_pack_ward", False) and "DUELCHECK cooperation false" not in text:
            raise RuntimeError(f"Expected 3.76 Ward cooperation, see {log}")
        if getattr(args, "no_release", False) or getattr(args, "no_ward_rush", False):
            release = not (args.no_release or args.no_pack_ward)
            rush = not (args.no_ward_rush or args.no_pack_ward)
            if f"DUELCHECK release {release} rush {rush}".lower() not in text.lower():
                raise RuntimeError(f"Check the two escort settings in {log}")
        if getattr(args, "escort", False) and args.no_prediction and "DUELCHECK ward true prediction false" not in text:
            raise RuntimeError(f"Expected Ward on and owner prediction off, see {log}")
        if getattr(args, "escort", False) and (args.trajectory or args.legacy_intent):
            wanted = (args.trajectory or "curve").upper() + " intent " + str(not args.legacy_intent).lower()
            if "DUELCHECK trajectory " + wanted not in text:
                raise RuntimeError(f"Expected {wanted}, see {log}")
        if kit:
            census = [line.split("DUELCHECK census ",1)[1] for line in text.splitlines()
                      if "DUELCHECK census " in line]
            if census != ["34,4,0","52,3,1","72,2,2","94,1,3"]:
                raise RuntimeError(f"Incorrect pack census {census}")
            (out/"census.csv").write_text("tick,wolves,ringouts\n"+"\n".join(census)+"\n",
                                           encoding="ascii",newline="\n")
            folder = plugins / "GuardLab"
            logs = list(folder.glob("round-*.csv"))
            if len(logs) != count:
                raise RuntimeError("Invalid trial count")
            modes, shaking, wet = set(), 0, 0
            for f in logs:
                with f.open(encoding="utf8", newline="") as handle:
                    rows_in_log = list(csv.DictReader(handle))
                    if any(None in r or None in r.values() for r in rows_in_log):
                        raise RuntimeError("Mismatched GuardLab column count in " + f.name)
                    samples = [r for r in rows_in_log if r["event"] == "sample" and r["actor"] != "P"]
                    if samples and "combatState" in samples[0] and samples[0]["version"] in {
                        "3.82.0", "3.83.0", "3.84.0", "3.84.3"
                    }:
                        if not any(r["combatState"] and r["routeState"] for r in samples):
                            raise RuntimeError("No wolf state or route in " + f.name)
                for r in samples:
                    modes.add(r["loadout"])
                    shaking += int(r["shaking"] == "true")
                    wet += int(r["coatWet"] == "true")
            if modes != {"", "rush_normal", "rush_learn_normal", "rush_learn_diamond_sprint"} or not wet or not shaking:
                raise RuntimeError(f"Incorrect telemetry {modes} {wet=} {shaking=}")
            print(f"Observed {wet} wet and {shaking} shaking samples")
        if args.plan == "switch" and int(rows[0][header.index("toggle")]) < 0:
            raise RuntimeError(f"No prediction triggered before reload, see {log}")
        if args.plan == "visibility" and any(int(r[header.index("blindTicks")]) == 0 for r in rows):
            raise RuntimeError(f"No period without a witness, see {log}")
        if getattr(args, "pack_audit", False):
            tag = "DUELCHECK escortaudit "
            samples = [line.split(tag, 1)[1].split(",") for line in text.splitlines() if tag in line]
            keys = ("scene run ticks screen advance ward together sameGoal angle grace near open out late graceFree "
                    "timeToBite centered closePack ownerHits before during after beforeContact repeats "
                    "beforeBites duringBites afterBites").split()
            if len(samples) != count or any(len(r) != len(keys) for r in samples):
                raise RuntimeError(f"Incomplete pack observations in {log}")
            for values, result in zip(samples, rows):
                a, b = dict(zip(keys, values)), dict(zip(header, result))
                if (any(a[k] != b[k] for k in ("scene", "run", "ownerHits")) or a["near"] != b["closeTicks"]
                        or sum(int(a[w + "Bites"]) for w in ("before", "during", "after")) != int(b["bites"])):
                    raise RuntimeError(f"Inconsistent pack observations: {a} {b}")
            with (out / "coverage.csv").open("w", newline="", encoding="ascii") as f:
                writer = csv.writer(f, lineterminator="\n")
                writer.writerow(keys)
                writer.writerows(samples)
        if getattr(args, "pack_exposure", False):
            tag = "DUELCHECK escortreach "
            ranges = [line.split(tag, 1)[1].split(",") for line in text.splitlines() if tag in line]
            if len(ranges) != count or any(len(r) != 18 for r in ranges):
                raise RuntimeError(f"Incomplete reach measurements in {log}")
            with (out / "exposure.csv").open("w", newline="", encoding="ascii") as f:
                writer = csv.writer(f, lineterminator="\n")
                writer.writerow(("scene run blade beyond cooling noCover firstSample windows replies delay "
                                 "landed intervals shortest farthest pushes maxAngle maxPowerChange maxYChange").split())
                writer.writerows(ranges)
        if getattr(args, "course", None) in ("ridge", "embers", "silk"):
            tag = "DUELCHECK terrain "
            terrain = [line.split(tag, 1)[1].split(",") for line in text.splitlines() if tag in line]
            if len(terrain) != count or any(len(r) != 6 for r in terrain):
                raise RuntimeError(f"Incomplete terrain counters in {log}")
            with (out / "terrain.csv").open("w", newline="", encoding="ascii") as f:
                writer = csv.writer(f, lineterminator="\n")
                writer.writerow(["scene", "run", "falls", "burns", "webTicks", "belowTicks"])
                writer.writerows(terrain)
        if args.realtime and getattr(args, "pack_motion", False) and not args.human:
            tag = "DUELCHECK timings "
            samples = [line.split(tag, 1)[1].split(",") for line in text.splitlines() if tag in line]
            if len(samples) != count or any(len(r) != 182 or r[:2] != v[:2] for r, v in zip(samples, rows)):
                raise RuntimeError(f"Incomplete tick timings in {log}")
            with (out / "timings.csv").open("w", newline="", encoding="ascii") as f:
                writer = csv.writer(f, lineterminator="\n")
                writer.writerow(["scene", "run", "tick", "micros"])
                for r in samples:
                    writer.writerows([*r[:2], i, v] for i, v in enumerate(r[2:]))
        if getattr(args, "server_sword", False):
            tag = "DUELCHECK sword "
            strikes = [line.split(tag, 1)[1].split(",") for line in text.splitlines() if tag in line]
            fields = "scene run tries unreachable charged shieldUp shieldBlocks ownerHits damage ownerSweeps wolfSweeps".split()
            for values, result in zip(strikes, rows, strict=True):
                a, b = dict(zip(fields, values, strict=True)), dict(zip(header, result, strict=True))
                if (any(a[k] != b[k] for k in ("scene", "run", "ownerHits"))
                        or not 0 <= int(a["shieldBlocks"]) <= int(a["shieldUp"]) <= int(a["tries"])
                        or not 0 <= int(a["charged"]) <= int(a["tries"])
                        or not 0 <= int(a["ownerSweeps"]) <= int(a["ownerHits"])
                        or not 0 <= int(a["wolfSweeps"]) <= int(b["wolfHits"])
                        or int(a["shieldBlocks"]) + int(a["ownerHits"]) - int(a["ownerSweeps"]) > int(a["tries"])
                        or (float(a["damage"]) > 0) != (int(a["ownerHits"]) > 0)):
                    raise RuntimeError(f"Check player attack resolution in {log}: {values}")
            with (out / "sword.csv").open("w", newline="", encoding="ascii") as f:
                writer = csv.writer(f, lineterminator="\n")
                writer.writerow(fields)
                writer.writerows(strikes)
        if getattr(args, "windows", False):
            tag = "DUELCHECK windows "
            phases = [line.split(tag, 1)[1].split(",") for line in text.splitlines() if tag in line]
            keys = "scene run guard intent state proximity cover steering waiting ownerHurt packHurt bitesDone".split()
            size = 221 if args.human else 181
            for values, result in zip(phases, rows, strict=True):
                a, b = dict(zip(keys, values, strict=True)), dict(zip(header, result, strict=True))
                if (values[:2] != result[:2] or any(len(s) != size for s in values[2:])
                        or any(sum(map(int, a[k])) != int(b[m]) for k, m in (
                            ("ownerHurt", "ownerHits"), ("packHurt", "wolfHits"), ("bitesDone", "bites")))
                        or a["proximity"].count("C") != int(b["closeTicks"])):
                    raise RuntimeError(f"Inconsistent timeline in {log}: {values[:2]}")
            with (out / "windows.csv").open("w", newline="", encoding="ascii") as f:
                writer = csv.writer(f, lineterminator="\n")
                writer.writerow(keys)
                writer.writerows(phases)
        if getattr(args, "pack_events", False):
            tag = "DUELCHECK wardevents "
            samples = [line.split(tag, 1)[1].split(",") for line in text.splitlines() if tag in line]
            keys = ("scene run rear beforeBite rearRange rearSquare rearReady wait side waitRange waitSquare waitReady").split()
            if len(samples) != count or any(len(r) != len(keys) or r[:2] != v[:2] for r, v in zip(samples, rows)):
                raise RuntimeError(f"Incomplete 3.76 decision counts in {log}")
            with (out / "events.csv").open("w", newline="", encoding="ascii") as f:
                writer = csv.writer(f, lineterminator="\n")
                writer.writerow(keys)
                writer.writerows(samples)
        if getattr(args, "pack_motion", False):
            tag = "DUELCHECK escortstep "
            samples = [line.split(tag, 1)[1].split(",") for line in text.splitlines() if tag in line]
            keys = ("scene run samples walked stopped turns reversals pairs overlaps angles both exposed longest").split()
            if len(samples) != count or any(len(r) != len(keys) or r[:2] != v[:2] for r, v in zip(samples, rows)):
                raise RuntimeError(f"Incomplete step observations in {log}")
            with (out / "footwork.csv").open("w", newline="", encoding="ascii") as f:
                writer = csv.writer(f, lineterminator="\n")
                writer.writerow(keys)
                writer.writerows(samples)
        if getattr(args, "motion", False):
            tag = "DUELCHECK motions "
            samples = [line.split(tag, 1)[1].split(",") for line in text.splitlines() if tag in line]
            fields = "Ticks Distance Rotation Still Fast Sharp Side Back".split()
            keys = ["scene", "run", "style"] + [who + field for who in ("player", "bot") for field in fields]
            if len(samples) != count or any(len(r) != len(keys) for r in samples):
                raise RuntimeError(f"Incomplete motion samples in {log}")
            with (out / "motion.csv").open("w", newline="", encoding="ascii") as f:
                writer = csv.writer(f, lineterminator="\n")
                writer.writerow(keys)
                writer.writerows(samples)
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
    parser.add_argument("--repeat", type=int, default=3, help="Per scene, up to 30 (100 for --escort/--ward, 400 for --windows, or the available recorded tracks)")
    parser.add_argument("--scenes", default=SCENES)
    extra = parser.add_mutually_exclusive_group()
    extra.add_argument("--pressure", action="store_true")
    extra.add_argument("--rush", action="store_true")
    extra.add_argument("--swim", action="store_true", help="Still water, cross-current, knockback and beach")
    extra.add_argument("--pace", action="store_true", help="Grass track with a native wild wolf control")
    extra.add_argument("--fins", action="store_true", help="Still water at every Depth Strider level")
    extra.add_argument("--pack-check", action="store_true", help="Check which companions can cover the owner")
    extra.add_argument("--spar-check", action="store_true", help="TrailSpar commands, damage limits and cleanup")
    extra.add_argument("--intent", action="store_true", help="Observe owner intent in controlled situations")
    extra.add_argument("--defense", action="store_true", help="Reach an attacker before the owner is hurt, return to a post")
    extra.add_argument("--mobs", action="store_true", help="Keep real zombies off the owner, and which way a bite pushes them")
    extra.add_argument("--ward", action="store_true", help="Keep an attacker that is pushed by bites off the owner")
    extra.add_argument("--escort", action="store_true", help="Moving owner, one to four escorts, sprinting attacker")
    parser.add_argument("--offset", type=int, default=0, help="First pattern offset for --escort")
    parser.add_argument("--standalone", action="store_true", help="Run --spar-check with only TrailSpar and the probe")
    parser.add_argument("--human", action="store_true", help="Use the TrailSpar practice plugin with --escort")
    parser.add_argument("--bout", action="store_true", help="No forced health refills in --escort --human")
    parser.add_argument("--recorded", type=Path, help="Owner movement file from recorded.py for --escort --human")
    parser.add_argument("--motion", action="store_true", help="Compare bot movement to --recorded samples in motion.csv")
    parser.add_argument("--track-profile", choices=[s+"-"+r for s in ("push", "clear", "dart") for r in ("quick", "slow")],
                        help="Use a reproducible TrailSpar style and reaction group on --recorded routes")
    parser.add_argument("--curves", action="store_true", help="Six turning owner paths for --escort")
    parser.add_argument("--trajectory", choices=["curve", "linear", "current"], help="Owner aim in --escort")
    parser.add_argument("--pack-sizes", default="13", help="Wolf counts for --escort, e.g. 3 or 1234")
    parser.add_argument("--ridge-return", action="store_true", help="Observe normal following for 260 ticks after a ridge bout")
    parser.add_argument("--ridge-start", type=int, help="Repeat one ridge starting pattern for a return audit")
    parser.add_argument("--course", choices=["gate", "grove", "ridge", "embers", "silk"], help="An obstacle course for --escort --human")
    parser.add_argument("--fresh-pack", action="store_true", help="Wait for the scripted foe's last pack to expire")
    parser.add_argument("--pack-events", action="store_true", help="Only for observe.jar built with pack_controls.py")
    parser.add_argument("--windows", action="store_true", help="Shield and enemy phase observations for fixed-duration escort trials")
    parser.add_argument("--opponent", choices=("push", "clear", "dart"), help="Select just the opponent style in --human")
    parser.add_argument("--swap-resistance", action="store_true", help="Switch 0 and 40 percent resistance at the same sword starts")
    parser.add_argument("--server-sword", action="store_true", help="Scripted escort with normal sword and hurt timer")
    parser.add_argument("--pack-motion", action="store_true", help="Also measure real wolf steps, turns and overlaps")
    parser.add_argument("--pack-exposure", action="store_true", help="Measure weapon reach and follow-up bites")
    parser.add_argument("--pack-audit", action="store_true", help="Save additional wolf coverage statistics")
    parser.add_argument("--no-release", action="store_true", help="Disable the response to lowering a shield")
    parser.add_argument("--no-ward-rush", action="store_true", help="Disable interception of a charge")
    parser.add_argument("--until-turn", action="store_true", help="Switch off only the new reactions at the shield drop or first retreat")
    parser.add_argument("--no-pack-ward", action="store_true", help="Use 3.76 pack behavior in --escort")
    parser.add_argument("--legacy-intent", action="store_true", help="Use pre-3.76 owner intent in --escort")
    parser.add_argument("--no-prediction", action="store_true", help="Use classic Ward positioning with --escort")
    extra.add_argument("--body", action="store_true", help="Reach, interval and push of a bite, and how far a guard can be lured")
    extra.add_argument("--range", action="store_true", help="How far from the post or the owner an opponent is still pursued")
    parser.add_argument("--mesh", action="store_true", help="Turn on compatibility.hitbox-mesh for this run")
    parser.add_argument("--bonus", type=float, help="movement.combat-speed-bonus for this run")
    parser.add_argument("--swim-follow", action="store_true", help="Only waterOwner with path steering samples (requires --pace)")
    parser.add_argument("--bare", action="store_true", help="Measure unarmored guards with --pace")
    parser.add_argument("--legacy", action="store_true", help="Use pre-3.50 default speeds with --pace")
    extra.add_argument("--rim", action="store_true")
    extra.add_argument("--shake", action="store_true")
    extra.add_argument("--kit", type=Path, help="Check GuardLab commands with a disposable mock player")
    extra.add_argument("--rush-motion", action="store_true",
                       help="Paired movement and two-tick tracking scenes")
    extra.add_argument("--tracking", action="store_true")
    extra.add_argument("--recovery", action="store_true")
    extra.add_argument("--strand", action="store_true", help="Wall tops, notches, webs and a swordsman at the waterside")
    extra.add_argument("--corners", action="store_true")
    extra.add_argument("--piles", action="store_true")
    parser.add_argument("--trace", action="store_true")
    parser.add_argument("--mob-time", type=int, choices=(6000, 18000), help="Hold daytime or night fixed during --mobs")
    parser.add_argument("--mob-seed", type=int, help="Align actor IDs and random streams for an isolated --mobs run")
    parser.add_argument("--mob-moves", action="store_true", help="Log the first melee defense decision in each --mobs arena")
    parser.add_argument("--mob-formation", choices=("group", "ring", "stagger"),
                        help="Four clustered, encircling or unevenly spaced zombies in --mobs")
    parser.add_argument("--guard", action="store_true")
    parser.add_argument("--bucket-follow", action="store_true",
                        help="Start the bucket pressure test with four standing wolves and a nearby owner")
    parser.add_argument("--plan", choices=["strict", "visibility", "switch"])
    parser.add_argument("--preload-arena", action="store_true", help="Asynchronously prepare the initial 16 chunks before joining the trial players")
    parser.add_argument("--realtime", action="store_true")
    options = parser.parse_args()
    if (options.mob_time is not None or options.mob_formation or options.mob_seed is not None or options.mob_moves) and not options.mobs:
        parser.error("--mob-time, --mob-formation, --mob-seed and --mob-moves need --mobs")
    maximum = 400 if options.windows else 100 if options.escort or options.ward else 30
    if options.repeat < 1 or (not options.recorded and options.repeat > maximum):
        parser.error(f"--repeat must be 1 to {maximum} for generated scenes or positive for recorded tracks")
    if options.standalone and not options.spar_check:
        parser.error("--standalone requires --spar-check")
    if options.course and (not options.human or options.recorded):
        parser.error("--course requires --escort --human and a generated route")
    if options.ridge_return and options.course != "ridge":
        parser.error("--ridge-return requires --course ridge")
    if options.ridge_start is not None and (options.course != "ridge" or not 1 <= options.ridge_start < 2**31):
        parser.error("--ridge-start requires --course ridge and a positive start number")
    if options.bout and options.course in ("ridge", "embers", "silk"):
        parser.error("Hazard measurements need fixed duration")
    if options.opponent and (not options.human or options.track_profile):
        parser.error("--opponent needs --human without --track-profile")
    if options.windows:
        options.pack_motion = True
    if options.until_turn and (not options.windows or not options.server_sword or not options.fresh_pack
                               or options.no_release or options.no_ward_rush or options.no_pack_ward
                               or options.no_prediction or options.legacy_intent
                               or not set(options.scenes.split(",")).issubset({"shield3", "release3", "bait3", "feint3"})):
        parser.error("--until-turn requires default escort settings, --windows --server-sword --fresh-pack and planned turn scenes")
    if options.swap_resistance and not options.server_sword:
        parser.error("--swap-resistance needs --server-sword")
    if options.server_sword and (not options.escort or options.human):
        parser.error("--server-sword requires a scripted --escort")
    if options.fresh_pack and (not options.escort or options.human):
        parser.error("--fresh-pack is for scripted --escort only")
    if options.pack_events:
        if not options.fresh_pack:
            parser.error("--pack-events needs a fresh fight, use --fresh-pack")
        options.pack_audit = True
    if options.pack_motion or options.pack_exposure:
        options.pack_audit = True
    if (options.pack_audit or options.pack_sizes != "13") and not options.escort:
        parser.error("--pack-audit and --pack-sizes require --escort")
    if options.pack_audit and options.bout:
        parser.error("--pack-audit requires a fixed duration")
    if not options.pack_sizes or not set(options.pack_sizes) <= set("1234") or len(set(options.pack_sizes)) != len(options.pack_sizes):
        parser.error("Use each of 1, 2, 3, 4 at most once in --pack-sizes")
    if options.bout and not options.human:
        parser.error("--bout requires --escort --human")
    if options.recorded and not options.human:
        parser.error("--recorded requires --escort --human")
    if options.track_profile and (not options.recorded or options.bout):
        parser.error("--track-profile requires fixed-duration --escort --human --recorded")
    if options.motion and (not options.recorded or options.bout):
        parser.error("--motion requires fixed-duration --escort --human --recorded")
    if (options.no_prediction or options.offset or options.curves or options.human or options.trajectory or options.legacy_intent
            or options.no_release or options.no_ward_rush or options.no_pack_ward) and not options.escort:
        parser.error("Escort settings require --escort")
    if options.no_prediction and options.trajectory:
        parser.error("Choose either --no-prediction or a trajectory")
    if options.bucket_follow and (not options.pressure or options.guard
            or not set(options.scenes.split(",")).issubset({"pour", "splash", "bluff"})):
        parser.error("--bucket-follow requires --pressure --scenes pour,splash,bluff or a subset, without --guard")
    if options.kit and (options.plan or options.guard or options.scenes != SCENES):
        parser.error("--kit uses a fixed set of player commands")
    if options.rush_motion:
        options.rush = True
    if options.plan and (options.guard or options.trace or options.scenes != SCENES or options.repeat != 3):
        parser.error("--plan uses a fixed set of trials, only --realtime can be added")
    if options.swim_follow and not options.pace:
        parser.error("--swim-follow requires --pace")
    if options.bare and not options.pace:
        parser.error("--bare is for --pace only")
    if options.legacy and not options.pace:
        parser.error("--legacy is for --pace only")
    if options.fins:
        if options.plan or options.scenes != SCENES:
            parser.error("--fins uses its own scenes")
        options.swim, options.scenes = True, FINS
    elif options.swim:
        if options.plan or options.scenes != SCENES:
            parser.error("--swim uses its own scenes")
        options.scenes = SWIM
    elif options.pace:
        if options.plan or options.scenes != SCENES:
            parser.error("--pace uses its own scenes")
        options.scenes = "waterOwner" if options.swim_follow else PACE
        options.guard = True
    elif options.pack_check:
        if options.plan or options.scenes != SCENES:
            parser.error("--pack-check uses a single disposable session")
        options.scenes, options.repeat = "support", 1
    elif options.spar_check:
        if options.plan or options.scenes != SCENES:
            parser.error("--spar-check uses a single disposable session")
        options.scenes, options.repeat = "lifecycle", 1
    elif options.intent:
        if options.plan or options.scenes != SCENES:
            parser.error("--intent uses its own scenes")
        options.scenes = INTENT
    elif options.defense:
        if options.plan or options.scenes != SCENES:
            parser.error("--defense uses its own scenes")
        options.scenes = DEFENSE
    elif options.ward:
        if options.plan:
            parser.error("--ward uses its own scenes")
        if options.scenes == SCENES:
            options.scenes = WARD
        if any(s not in WARD.split(",") for s in options.scenes.split(",")):
            parser.error("Unknown --ward scene")
    elif options.escort:
        if options.human and options.curves:
            parser.error("--human and --curves are separate escort suites")
        routes = HUMAN if options.human else CURVES if options.curves else ESCORT
        if options.course:
            routes = options.course + "3"
        if options.recorded:
            routes = "recorded1,recorded3"
            with options.recorded.open(encoding="ascii") as stream:
                lines = sum(1 for _ in stream)
            if lines % 221 or options.offset < 0 or (options.offset + options.repeat) * 221 > lines:
                parser.error("Check the number of 221-sample tracks and the requested --offset/--repeat")
        def sizes(names):
            return [path + size for path in dict.fromkeys(s[:-1] for s in names.split(",")) for size in options.pack_sizes]
        # Keep the old default scene order. A diagnostic can request a subset across both path lists.
        allowed = routes if options.human or options.curves else ESCORT + "," + CURVES + "," + TRANSITIONS
        if options.human and not options.recorded and not options.course:
            allowed += ",block3"
        routes = ",".join(sizes(routes))
        if options.plan or (options.scenes != SCENES and not set(options.scenes.split(",")).issubset(sizes(allowed))):
            parser.error("Unknown escort scene")
        if options.scenes == SCENES:
            options.scenes = routes
        if options.windows and not options.recorded and len(options.scenes.split(",")) * options.repeat > 1300:
            parser.error("Limit generated --windows batches to at most 1,300 cases")
    elif options.mobs:
        if options.plan or options.scenes != SCENES:
            parser.error("--mobs uses its own scenes")
        options.scenes = MOBS
    elif options.body:
        if options.plan or options.scenes != SCENES:
            parser.error("--body uses its own scenes")
        options.scenes = BODY
    elif options.range:
        if options.plan or options.scenes != SCENES:
            parser.error("--range uses its own scenes")
        options.scenes = RANGE
    elif options.shake or options.rim or options.strand:
        scenes = SHAKE if options.shake else STRAND if options.strand else RIM
        if options.plan:
            parser.error("Only one suite can be selected")
        if options.scenes == SCENES:
            options.scenes = scenes
        if not set(options.scenes.split(",")).issubset(scenes.split(",")):
            parser.error("Unknown scene for this suite")
        options.guard = True
    elif options.pressure or options.corners or options.piles or options.recovery or options.tracking or options.rush:
        scenes = (MOTION if options.rush_motion else RUSH) if options.rush else TRACKING if options.tracking else RECOVERY if options.recovery else CORNERS if options.corners else BLUFF if options.piles else PRESSURE
        if options.plan:
            parser.error("--pressure, --corners, --piles, --rush, --tracking, --recovery and --plan are separate suites")
        if options.scenes == SCENES:
            options.scenes = scenes
        if options.recovery:
            scenes += "," + CONFINED + "," + CHASE + "," + COVER
        if not set(options.scenes.split(",")).issubset(scenes.split(",")):
            parser.error("Unknown scene for this suite")
        options.guard = not options.bucket_follow
    if options.preload_arena and options.plan:
        parser.error("--preload-arena requires DuelChecks")
    run(options)
