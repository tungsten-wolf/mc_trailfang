"""Start an isolated, loopback-only Paper 26.4 Overworld survey or wilderness trial."""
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


def compile_probe(work, survey, warm):
    libs = [*work.glob("versions/26.4/*.jar"), *work.glob("libraries/**/*.jar")]
    (work / "compile.args").write_text('-cp "' + os.pathsep.join(p.as_posix() for p in libs) + '"', encoding="utf8")
    java = HERE / "probe"
    if survey or warm:
        sources = [java / "RidgeSurvey.java",java / "RidgeWarm.java"]
    else:
        field=HERE.parent/'field/probe'
        sources=[HERE.parent/"raid/probe/Fake.java",field/"BiteMeter.java",field/"GuardRead.java",field/"TickCost.java",*sorted(java.glob("*.java"))]
    subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "--release", "25",
                    "-proc:none", "@compile.args", "-d", "classes", *sources], cwd=work, check=True)
    entry = "RidgeSurvey" if survey else "RidgeWarm" if warm else "RidgeProbe"
    with zipfile.ZipFile(work / "plugins/RidgeLab.jar", "w") as dest:
        yml = f"name: RidgeLab\nmain: probe.{entry}\nversion: '1'\napi-version: '26.4'\n"
        if not (survey or warm):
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
        (work / "config/paper-global.yml").write_text("update-checker:\n  enabled: false\nspark:\n  enabled: false\n", encoding="ascii")
        props = PROPERTIES.replace("max-players=1", "max-players=128").replace("generate-structures=false","generate-structures=true")
        props = "\n".join(s for s in props.splitlines() if not s.startswith("generator-settings="))+"\n"
        props = props.replace("minecraft:flat","minecraft:normal")
        assert "minecraft:flat" not in props and "generate-structures=true" in props
        props = props.replace("view-distance=4","view-distance=3").replace("simulation-distance=4","simulation-distance=3")
        props = props.replace("level-seed=78540",f"level-seed={args.seed}")
        (work / "server.properties").write_text(props + "online-mode=false\nenforce-secure-profile=false\nspawn-monsters=false\n",encoding="ascii")
        options = [f"-Dridge.seed={args.seed}",f"-Dlab.rate={args.rate}", f"-Dridge.copies={args.copies}"]
        if getattr(args,'timing',False):options.append("-Dlab.timing=true")
        if getattr(args,"pack_armor",None):
            options.extend(["-Dlab.armorTrial=true","-Dlab.rivalPlate="+str(args.pack_armor in ('both','escort')).lower()])
            (out/'pack-armor.txt').write_text(args.pack_armor+'\n',encoding="ascii")
        if getattr(args,'observe_sword',False):options.append('-Dlab.observeSword=true')
        if getattr(args,'observe_cover',False) or getattr(args,'screen_trial',False):
            options.append('-Dlab.observeCover=true')
        if getattr(args,'screen_trial',False):
            options.append('-Dlab.screenTrial=true')
            (out/'screen-trial.txt').write_text('screen\n',encoding='ascii')
        if getattr(args,'spar',False):
            options.append('-Dlab.spar=true')
            (out/'spar.txt').write_text('iron\n',encoding='ascii')
            if args.parity=='visitor':
                # Don't reuse older visitor trials that called help() again.
                (out/'spar-single.txt').write_text('single\n',encoding='ascii')
        if getattr(args,'parity',None):
            options.append('-Dlab.parity='+args.parity)
            (out/'parity.txt').write_text(args.parity+'\n',encoding='ascii')
        if getattr(args,'meeting',None):
            options.append('-Dlab.meeting='+args.meeting)
            (out/'meeting.txt').write_text(args.meeting+'\n',encoding='ascii')
        if getattr(args,"change",None):
            options.append("-Dlab.change="+args.change)
            (out/'change.txt').write_text(args.change+'\n',encoding="ascii")
        if args.escort:
            options.append("-Dlab.escort="+str(args.escort))
            (out/'escort.txt').write_text(f"{args.escort}\n",encoding="ascii")
        if args.offline:
            options.extend(["-Dlab.offline=true","-Dlab.feral="+str(args.feral).lower()])
            (out/'absence.txt').write_text(f"{int(args.feral)} {int(args.limited)} {args.rate}\n",encoding="ascii")
        if args.limited:options.append("-Dlab.limited=true")
        if args.support!='none' or args.barding:
            options.extend(["-Dlab.support="+args.support,"-Dlab.barding="+str(args.barding).lower()])
            (out/'support.txt').write_text(f"{args.support} {int(args.barding)} {args.rate}\n",encoding="ascii")
        if args.inspect:
            options.extend(["-Dlab.inspect=true","-Dlab.coat="+args.coat])
            (out/'inspection.txt').write_text(f"{args.coat} {int(args.limited)} {args.rate}\n",encoding="ascii")
        compile_probe(work,args.survey,args.warm)
        if not args.survey:
            for p in (args.world / "worlds").iterdir():
                if not p.is_dir() or not p.name.startswith("practice"):
                    raise ValueError(p)
                shutil.copytree(p, work / p.name)
            shutil.copyfile(args.layout, work / "layout.csv")
        if not (args.survey or args.warm):
            shutil.copyfile(args.jar, work / "plugins/TrailFang.jar")
            for f,tag in [(args.layout, "layout"),(work / "plugins/TrailFang.jar", "jar")]:
                (out / (tag+".sha256")).write_text(hashlib.sha256(f.read_bytes()).hexdigest()+"\n",encoding="ascii")
            if args.feral or (not args.offline and args.pattern in ('wild','switch')):
                with zipfile.ZipFile(args.jar)as z:
                    config=z.read('config.yml').decode('utf8')
                target="  wild:\n    enabled: false"
                if config.count(target)!=1:raise AssertionError("Missing wild settings")
                (work/"plugins/TrailFang").mkdir()
                (work/"plugins/TrailFang/config.yml").write_text(config.replace(target,target.replace('false','true')),encoding='utf8')
            for key in ("pack", "offset", "span", "pattern", "lanes"):
                options.append("-Dlab."+key+"="+str(getattr(args,key)))
        log = out / "server.log"
        with log.open("wb") as stream:
            subprocess.run(["java","-Xms384m","-Xmx4400m","-XX:ActiveProcessorCount=3",*options,
                            "-jar","server.jar","--nogui"],cwd=work,stdout=stream,stderr=subprocess.STDOUT,
                           creationflags=getattr(subprocess, "BELOW_NORMAL_PRIORITY_CLASS", 0),
                           stdin=subprocess.DEVNULL,check=True, timeout=3600)
        content = log.read_text(encoding="utf8",errors="replace")
        if "RIDGE_OK" not in content or "ERROR]" in content or "RIDGE_FAIL" in content:
            raise RuntimeError(f"See {log}")
        (out / "seed.txt").write_text(str(args.seed)+"\n",encoding="ascii")
        if getattr(args,'timing',False):
            shutil.copyfile(work/'timing.csv',out/'lab-timing.csv')
        for file in work.glob("lab-*.*"):
            if file.is_file():
                shutil.copyfile(file, out / file.name)
        if args.survey or args.warm:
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
    p.add_argument('--observe-sword',action='store_true',help='observe outcomes of ready sword decisions, including a friendly wolf in front')
    p.add_argument('--screen-trial',action='store_true',help='record experimental assignments for an active guard pack')
    p.add_argument('--observe-cover',action='store_true',help='read 3.90.1 cover orders after real escort bites')
    p.add_argument('--spar',action='store_true',help='keep fighting on both sides with identical targeting and iron kit')
    p.add_argument('--parity',choices=('host','visitor'),help='mirrored iron kit and dodging, player who gets the first swing on tick one')
    p.add_argument('--meeting',choices=('posts','opener','both','reply','duel','engage'),
                   help='change rival duty and allow repeated, one-way or mutual opening swings')
    p.add_argument("--change",choices=("both","return","disarm","steady"),help="isolate the equipment change from movement to the guard post")
    p.add_argument("--pack-armor",choices=("guard","escort","both"),help="compare fully equipped packs and log armor wear")
    p.add_argument("--escort",type=int,choices=(0,6,12),default=0,help="attacker wolves, standing unless --meeting posts, both, duel or engage is selected")
    p.add_argument("--offline",action="store_true",help="disconnect the tamer before the player provokes a guard")
    p.add_argument("--feral",action="store_true",help="enable the wild guard setting for the offline experiment")
    p.add_argument("--support",choices=("none","watch","fight","defend"),default="none",help="iron sword held or used by the owner")
    p.add_argument("--barding",action="store_true",help="equip each guard with fresh vanilla wolf armor")
    p.add_argument("--inspect",action="store_true",help="Record every live wolf's attack situation per tick")
    p.add_argument("--coat",choices=('netherite','iron'),default='netherite')
    p.add_argument("--limited",action="store_true",help="4 tick targeting and 26 degrees per tick turn budget")
    p.add_argument("--warm",action="store_true")
    p.add_argument("--seed", type=int, default=9840117)
    p.add_argument("--copies", type=int, default=1, choices=(1,2))
    p.add_argument("--world", type=Path)
    p.add_argument("--layout", type=Path)
    p.add_argument("--jar", type=Path)
    p.add_argument("--pack", type=int, choices=(1,3,6,12), default=3)
    p.add_argument("--timing",action="store_true",help="read the completed TrailFang and server tick times")
    p.add_argument("--rate", type=int, default=100)
    p.add_argument("--offset", type=int, default=0)
    p.add_argument("--span", type=int, default=640)
    p.add_argument("--pattern", choices=("dry","pour","kite","wild","vacant","switch"), default="pour")
    p.add_argument("--lanes", default="all")
    args=p.parse_args()
    if args.spar and not args.parity:p.error('--spar requires --parity')
    if args.timing and (args.survey or args.warm):p.error("--timing requires a trial")
    if args.parity and (args.meeting not in ('duel','reply') or args.pattern!='dry' or args.rate!=20 or args.span!=640):
        p.error('--parity requires --meeting duel or reply, --pattern dry --rate 20 --span 640')
    if args.screen_trial and args.meeting not in ('duel','engage','posts'):
        p.error('--screen-trial requires a guard pack meeting')
    if args.meeting and (not args.escort or args.support!=('watch' if args.meeting in ('both','opener') else 'fight')
            or args.offline or args.survey or args.warm or args.limited or args.pack_armor or args.barding
            or args.observe_cover or args.change or args.inspect or args.pattern not in ('dry','pour')):
        p.error('--meeting requires --escort, dry/pour, --support watch for opener/both or fight for posts/reply/duel/engage')
    if args.observe_cover and (not args.escort or args.offline or args.support not in ('fight','defend')):
        p.error('--observe-cover requires a fight with two active parties')
    if args.change and (not args.escort or not args.offline or args.pattern!='switch'):
        p.error("--change requires --escort --offline --pattern switch")
    if args.pack_armor:
        if not args.escort or args.barding or (args.support not in ("fight","defend") and not args.offline):
            p.error("Use --pack-armor with --escort and either an active defender or --offline and omit --barding")
        args.barding=args.pack_armor in ("guard","both")
    if args.escort and (args.pack not in (6,12) or not (args.offline or args.meeting or args.support in ('fight','defend'))):
        p.error("Use 6 or 12 guards with --offline or --support fight")
    if args.support=="defend" and not args.escort:p.error("defend requires --escort")
    if args.feral and not args.offline:p.error("--feral requires --offline")
    if args.offline and (args.inspect or args.support!='none' or (args.barding and not args.pack_armor) or args.pattern=='vacant' or args.warm or args.survey):
        p.error("Choose a dedicated offline combat mode")
    if not args.offline and (args.support!='none' or args.barding) and (args.pattern not in ('dry','pour','kite') or args.inspect):
        p.error("Owner support and barding use separate close-range trials")
    if args.coat!='netherite' and (not args.inspect or args.pattern not in ('pour','dry','kite')):
        p.error("Armor controls need a close-range inspection")
    if args.survey and any((args.warm,args.world,args.layout,args.jar)):
        p.error("Use a fresh world for a survey")
    if not args.survey and not all((args.world,args.layout,args.jar or args.warm)):
        p.error("Trials need --world, --layout and --jar")
    if not (20<=args.rate<=120 and 0<=args.offset and 200<=args.span<=3600):
        p.error("Invalid tick rate, count or duration")
    run(args)
