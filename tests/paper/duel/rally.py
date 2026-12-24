"""Explore a small pack recovery policy only in disposable Paper instances."""
import argparse
import csv
import hashlib
import json
import os
import re
import subprocess
import zipfile
from pathlib import Path

import run

ROOT = Path(__file__).resolve().parents[3]


def patch(jar, folder, table):
    if table is not None and not re.fullmatch("[0-5]{48}", table):
        raise ValueError("Invalid recovery table")
    text = (ROOT/"src/main/java/dev/trailfang/Rally.java").read_text(encoding="utf8")
    first = text.index("    static int choose(UUID wolf, int state)")
    end = text.index("    }", first)+5
    method = """    static java.util.function.ToIntBiFunction<UUID,Integer> experiment;
    static int choose(UUID wolf, int state) {
        return experiment.applyAsInt(wolf,state);
    }""" if table is None else (
        '    static int choose(UUID wolf, int state) {\n        return "' + table + '".charAt(state)-\'0\';\n    }')
    folder.mkdir(parents=True, exist_ok=False)
    source = folder/"Rally.java"
    source.write_text(text[:first]+method+text[end:], encoding="utf8")
    cp = os.pathsep.join(str(p) for p in [jar, *sorted((ROOT/"deps").glob("*.jar"))])
    subprocess.run(["javac","-encoding","UTF-8","--release","25","-proc:none","-cp",cp,
                    "-d",folder,source],check=True)
    target = folder/"isolated-training-only.jar"
    classes = {p.relative_to(folder).as_posix():p for p in folder.rglob("*.class")}
    with zipfile.ZipFile(jar) as base, zipfile.ZipFile(target, "x") as out:
        for item in base.infolist():
            if item.filename not in classes:
                out.writestr(item,base.read(item))
        for name,p in sorted(classes.items()):
            info = zipfile.ZipInfo(name, (2026,1,1,0,0,0))
            info.create_system = 0
            out.writestr(info,p.read_bytes())
    return target


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper",type=Path)
    parser.add_argument("jar",type=Path)
    parser.add_argument("out",type=Path)
    parser.add_argument("--begin",type=int,required=True)
    parser.add_argument("--size",type=int,required=True)
    parser.add_argument("--wolves",type=int,choices=range(1,5),default=2)
    parser.add_argument("--rival")
    parser.add_argument("--trace",action="store_true")
    parser.add_argument("--realtime",action="store_true")
    parser.add_argument("--stride",type=int,default=1,help="Use 24 for a short pass over all six arenas")
    group=parser.add_mutually_exclusive_group()
    group.add_argument("--train",action="store_true")
    group.add_argument("--table")
    group.add_argument("--raw",action="store_true",help="Compare with /guard rush in its own server")
    args=parser.parse_args()
    if args.out.exists() or args.stride<1 or args.begin<0 or not 1<=args.size<=1440 or args.begin+(args.size-1)*args.stride>=1000000:
        parser.error("Use a new directory and 1..1440 seeds in 0..999999")
    if args.rival and not re.fullmatch("[0-9a-r]{32}",args.rival):
        parser.error("A hunter has 32 states")
    options={k:v for k,v in vars(args).items() if k not in ("paper","jar","out")}
    options["base"]=hashlib.sha256(args.jar.read_bytes()).hexdigest()
    if args.train or args.table is not None:
        args.jar=patch(args.jar, args.out.with_name(args.out.name+"-probe"), args.table)
    options["probe"]=hashlib.sha256(args.jar.read_bytes()).hexdigest()
    arm="fit" if args.train else "raw" if args.raw else "new"
    args.scenes=",".join(arm+str(args.begin+i*args.stride) for i in range(args.size))
    args.guard=args.rally=True
    args.plan=args.solo=args.rush=args.pressure=args.tracking=args.corners=args.piles=args.recovery=False
    args.repeat=1
    run.run(args)
    with (args.out/"results.csv").open(encoding="ascii") as data:
        for i,row in enumerate(csv.DictReader(data)):
            if int(row["wolves"]) != args.wolves or int(row["seed"]) != args.begin + i*args.stride:
                raise ValueError("Mismatched pack size or scenario")
    if args.train:
        log=(args.out/"server.log").read_text(encoding="utf8")
        steps=[s.split("DUELCHECK step ")[1] for s in log.splitlines() if "DUELCHECK step " in s]
        if not steps:
            raise ValueError("No recovery decision")
        header="seed,tick,state,action,reward100k,elapsed,nextState\n"
        (args.out/"steps.csv").write_text(header+"\n".join(steps)+"\n", encoding="ascii", newline="\n")
    (args.out/"batch.json").write_text(json.dumps(options,sort_keys=True,indent=2)+"\n",encoding="ascii")


if __name__=="__main__":
    main()
