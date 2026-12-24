"""Build a test-only exploration overlay and run paired synthetic encounters."""
from pathlib import Path
from argparse import Namespace
import argparse
import os
import subprocess
import json
import zipfile
import hashlib
import re

import run

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]


def instrument(jar, folder, table=None, pack=False, squad=None, counter=False):
    """Compile exploration OR a frozen candidate into a disposable JAR."""
    if table is not None and not re.fullmatch("[0-9]{64}", table):
        raise ValueError("Expected a 64-state wolf")
    folder.mkdir(parents=True, exist_ok=False)
    src = ROOT/"src/main/java/dev/trailfang"
    jar = jar.resolve()
    cp = os.pathsep.join(str(p) for p in [jar,*sorted((ROOT/"deps").glob("*.jar"))])
    files = []
    for name in ("RushTrial", "RushPolicy", "Duel", "RushFormation", "RushCounter"):
        source = (src / (name+".java")).read_text(encoding="utf8")
        if name == "RushPolicy" and table is not None:
            source, count = re.subn('String TABLE = "[0-9]{64}";',
                                    'String TABLE = "' + table + '";', source)
            source, extra = re.subn('String ENTRY = "[0-9]{32}";',
                                    'String ENTRY = "' + table[32:] + '";', source)
            if count != 1 or extra != 1:
                raise ValueError("Incompatible policy source")
        elif name == "RushFormation" and squad is not None:
            if not re.fullmatch("[0-7]{120}", squad):
                raise ValueError("Expected a 120-state squad")
            first = source.index("    private static final String TABLE")
            last = source.index(";",first) + 1
            source = source[:first] + f'    private static final String TABLE = "{squad}";' + source[last:]
        elif name == "RushFormation" and pack:
            first = source.index("    static int choose(UUID wolf, int state) {")
            last = source.index("    void reset()", first)
            source = source[:first] + """    static java.util.function.ToIntBiFunction<UUID,Integer> experiment;
    static int choose(UUID wolf, int state) {
        return experiment.applyAsInt(wolf,state);
    }

""" + source[last:]
        elif (name == "RushCounter" and counter or
              name == "RushPolicy" and not counter and not pack and squad is None):
            first = source.index("    static int choose(int state")
            last = source.index("    Location step(" if counter else "    int plan(", first)
            arguments = "int state" if counter else "int state, boolean opening"
            source = source[:first] + f"""    static java.util.function.IntUnaryOperator experiment;
    static int choose({arguments}) {{
        return experiment.applyAsInt(state);
    }}

""" + source[last:]
        p = folder/(name+".java")
        p.write_text(source,encoding="utf8")
        files.append(p)
    subprocess.run(["javac","-encoding","UTF-8","--release","25","-proc:none","-cp",cp,
                    "-d",str(folder),*files],check=True)
    out = folder/"isolated-training-only.jar"
    files = {p.relative_to(folder).as_posix():p for p in folder.rglob("*.class")}
    with zipfile.ZipFile(jar) as old, zipfile.ZipFile(out,"x") as dst:
        for info in old.infolist():
            if info.filename not in files:
                dst.writestr(info,old.read(info))
        for name,p in sorted(files.items()):
            info = zipfile.ZipInfo(name, (2026,1,1,0,0,0))
            info.create_system = 0
            dst.writestr(info,p.read_bytes())
    return out


def batch(paper, jar, folder, begin, size, training, realtime, rival=None, opponent=None, control=None, combo=False, wolves=1, solo=False, trace=False, counter=False, partners=None, cover=False, candidate=False):
    token="[0-9a-r]{32}" if wolves > 1 else "[0-9a-d]{32}"
    if opponent and (training or rival):
        raise ValueError("Only one side can explore per training run")
    if control and (training or opponent or not rival or
                    control != "random" and not re.fullmatch(token, control)):
        raise ValueError("A rival check needs a control and a frozen rival")
    if rival is not None and not re.fullmatch(token, rival):
        raise ValueError("Expected a frozen 32-state rival")
    training = bool(training or opponent)
    if not 1<=size<=1600 or size>900 and not training or begin<0:
        raise ValueError("Bad batch or seed range")
    if control:
        arms=(("rnd" if control=="random" else "ctl"),"bot")
    elif opponent:
        arms=("cpu",) if opponent=="learned" else ("npc",)
    elif rival:
        arms=("mix",) if training else ("old","new")
    else:
        arms=("fit",) if training else ("raw","qai")
    if candidate:
        if training or control or solo:
            raise ValueError("Candidate-only measurement requires a frozen learned arm")
        arms=arms[-1:]
    scenes=",".join(arm+str(b) for b in range(begin,begin+size)
                    for arm in (arms[::-1] if b%2 else arms))
    args=Namespace(paper=paper,jar=jar,out=folder,plan=None,rush=False,trace=trace,guard=True,
                   repeat=1,pressure=False,recovery=False,corners=False,piles=False,tracking=False,
                   realtime=realtime,policy=True,scenes=scenes,rival=rival,control=control,combo=combo,
                   wolves=wolves,solo=solo,counter=counter,partners=partners,cover=cover)
    sha=hashlib.sha256(jar.read_bytes()).hexdigest()
    run.run(args)
    (folder/"sha.txt").write_text(sha,encoding="ascii")
    if training:
        log=(folder/"server.log").read_text(encoding="utf8")
        lines=[line.split("DUELCHECK step ")[1] for line in log.splitlines() if "DUELCHECK step " in line]
        if not lines:
            raise ValueError("No choices recorded")
        data="seed,tick,state,action,reward100k,elapsed,nextState\n"+"\n".join(lines)+"\n"
        (folder/"steps.csv").write_text(data,encoding="ascii",newline="\n")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper",type=Path)
    parser.add_argument("jar",type=Path)
    parser.add_argument("out",type=Path)
    parser.add_argument("--begin",type=int,required=True)
    parser.add_argument("--size",type=int,required=True)
    parser.add_argument("--train",action="store_true",help="Explore wolf moves")
    parser.add_argument("--wolves",type=int,choices=range(1,5),default=1,help="Explore formation with 2 to 4 wolves")
    parser.add_argument("--squad",help="Test this frozen 120-state pack table")
    parser.add_argument("--partners",help="During pack training, rotate one explorer among teammates using this 120-state table")
    parser.add_argument("--cover",action="store_true",help="Give pack explorers shared credit for cover and an early bite")
    parser.add_argument("--candidate",action="store_true",help="Only measure the frozen learned arm for development")
    parser.add_argument("--solo",action="store_true",help="Compare pack to independent trained wolves")
    parser.add_argument("--wolf",help="Test a frozen wolf table using only the disposable JAR")
    parser.add_argument("--opponent",choices=("rush","learned"),help="Explore rival against a fixed wolf")
    parser.add_argument("--rival",help="Use this frozen rival table instead of the script")
    parser.add_argument("--control",help="Compare --rival to random or another 32-state rival with the same wolf")
    parser.add_argument("--counter",action="store_true",help="Explore solo responses to a chain of actual blows")
    parser.add_argument("--combo",action="store_true",help="Shorter pursuit steps and 11 to 13 tick sword cadence")
    parser.add_argument("--trace",action="store_true",help="Log per-tick positions and footwork in the disposable server")
    parser.add_argument("--realtime",action="store_true")
    args=parser.parse_args()
    if args.partners is not None and (not args.train or args.wolves==1 or not re.fullmatch("[0-7]{120}", args.partners)):
        parser.error("--partners requires a 120-state table, --train and --wolves 2..4")
    if args.cover and (not args.train or args.wolves<2):
        parser.error("--cover needs --train with 2..4 wolves")
    if args.counter and (not args.train or args.wolves!=1):
        parser.error("--counter needs a solo --train run")
    if args.solo and (args.wolves==1 or args.train or args.opponent or args.control):
        parser.error("--solo is a paired pack comparison only")
    if args.squad is not None and (args.wolves==1 or args.train):
        parser.error("A squad table requires a fixed pack of 2-4 wolves")
    if args.train and (args.wolf or args.opponent or args.control):
        parser.error("Only one side can explore. Do not combine --train with --wolf, --opponent or --control")
    if args.out.exists() or args.begin < 0 or args.begin + args.size > 1_000_000:
        parser.error("Use a new output folder and seeds in 0..999999")
    jar=args.jar
    if args.train or args.wolf is not None or args.squad is not None:
        jar=instrument(jar,args.out.with_name(args.out.name+"-probe"),args.wolf,
                       args.train and args.wolves>1,args.squad,args.counter)
    batch(args.paper,jar,args.out,args.begin,args.size,args.train,args.realtime,args.rival,args.opponent,args.control,
          args.combo,args.wolves,args.solo,args.trace,args.counter,args.partners,args.cover,args.candidate)
    record = {k:v for k,v in vars(args).items() if k not in {"paper","out","jar"}}
    record["base"] = hashlib.sha256(args.jar.read_bytes()).hexdigest()
    record["probe"] = hashlib.sha256(jar.read_bytes()).hexdigest()
    (args.out/"batch.json").write_text(json.dumps(record, sort_keys=True, indent=2)+"\n",encoding="ascii")


if __name__=="__main__":
    main()
