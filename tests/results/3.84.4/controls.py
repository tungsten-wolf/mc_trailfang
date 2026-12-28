"""Non-opening controls with the shipping binary. Run independently of the main archive."""
from pathlib import Path
import argparse
import collections
import math
import re
import subprocess
import sys
from trials import VERSIONS, ROOT, FIELD, release, digest
from collect import read, write
from motion import rows

_saved = sys.path[:]
try:
    sys.path.insert(0,str(FIELD))
    from retreat import trial, REGRESSION, CASES, script
finally:
    sys.path[:]=_saved

NEUTRAL = ("TESTMAIN","TESTOFF","TESTDROP","TESTAWAY","TESTCROSS","TESTSLOW","TESTBLADE","TESTSTILL")
NEUTRAL_ARGS=trial(",".join(NEUTRAL),12,2,98000,64,12,8919,121,181,flags="--ambient-time 0")
GUARD=("body","defense","group6","group18")
CHECKS={k:REGRESSION[k] for k in GUARD}
CHECKS.update(neutral=NEUTRAL_ARGS,spearoff=CASES["spearoff"],sync_paired=CASES["sync_paired"],sync_mixed=CASES["sync_mixed"])


def inspect(folder,name):
    log=(folder/"server.log").read_text("utf8",errors="replace")
    duel=name in GUARD
    assert all(bad not in log for bad in ("ERROR]","PROBE FAIL","DUELCHECK FAIL"))
    assert ("DUELCHECK done" if duel else "PROBE done") in log
    assert "Enabling TrailFang v"+VERSIONS["full"] in log and "Stopping server" in log
    paper=re.search(r"running Paper version (\S+)",log)[1]
    jar=digest(release("full"))
    assert (folder/"jar.sha256").read_text().strip()==jar
    results=read(folder/("results.csv" if duel else "trials.csv"))
    assert results and len({(r["scene"],r["run"]) for r in results})==len(results)
    def total(col):
        return sum(int(r[col]) for r in results) if col in results[0] else ""
    ret=dict(name=name,sha256=jar,paper=paper,args=" ".join(CHECKS[name]),n=len(results),
             ownerHits=total("ownerHits"),wolfHits=total("wolfHits"),allyHits=total("allyHits"),
             deaths=total("lost"),ports=total("ports"),unsafe=total("unsafe"),bites=total("bites"),
             far="",reactions="",falseReactions="",aligned="")
    if name=="body":
        line=re.search(r"DUELCHECK body bites (\d+) far (\d+) longer than vanilla (\d+)",log)
        assert line and int(line[1])>0 and int(line[2])==0
        ret.update(far=0)
        assert all(int(r["interval"])<=0 or int(r["interval"])>=18 for r in results)
    if not duel:
        assert total("unsafe")==0
        assert len(results)==len(CHECKS[name][0].split(","))*int(CHECKS[name][2])*int(CHECKS[name][4])
        key=lambda r:(r[0],r[1])
        actions=set()
        for r in rows(folder,"decisions"):
            assert r[24]!="OPENING"
            if r[24]=="RUN_WITH":
                assert name=="neutral" and r[20]=="NONE" and r[22]=="FOOT" and float(r[23])>=.7
                actions.add(key(r))
        ret.update(reactions=len(actions))
        if name=="neutral":
            assert not list(rows(folder,"hits"))
            frames=collections.defaultdict(dict)
            for r in rows(folder,"frames"):
                frames[key(r)][r[3],int(r[2])]=r
            assert len(frames)==192
            expected={k for k in frames if k[0] in ("TESTMAIN","TESTOFF")}
            assert len(expected)==48 and actions==expected
            count=0
            for k,track in frames.items():
                assert len(track)==36 and all(track["M1",t][14]=="-" for t in range(1,13))
                if k not in expected:
                    continue
                mob=track["M1",4]
                x,z=float(mob[8]),float(mob[10])
                speed=math.hypot(x,z)
                assert abs(speed-.43)<.0001
                a,b=track["W",4],track["W",12]
                dx,dz=float(b[5])-float(a[5]),float(b[7])-float(a[7])
                if (dx*x+dz*z)/(speed*max(.001,math.hypot(dx,dz)))>=.7:
                    count+=1
            ret.update(falseReactions=len(actions-expected),aligned=count)
    return ret


def run(paper,scratch,only):
    scratch.mkdir(parents=True,exist_ok=True)
    jar=release("full")
    for name,flags in CHECKS.items():
        if only and name not in only:continue
        folder=scratch/name
        if not folder.exists():
            print("Running",name,flush=True)
            with (scratch/(name+".log")).open("wb") as out:
                subprocess.run([sys.executable,"-B",script(name),paper,jar,folder,*flags],stdout=out,stderr=subprocess.STDOUT,check=True)
            if name in GUARD:
                (folder/"jar.sha256").write_text(digest(jar)+"\n","ascii")
            (folder/"launch.txt").write_text(" ".join(flags)+"\n","ascii")
        assert (folder/"launch.txt").read_text().strip()==" ".join(flags)
        print("Checked",inspect(folder,name),flush=True)


if __name__=="__main__":
    if not __debug__:
        raise RuntimeError("Keep assertions enabled")
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("paper",type=Path)
    p.add_argument("scratch",type=Path)
    p.add_argument("--only",nargs="+",choices=CHECKS)
    p.add_argument("--output",type=Path)
    a=p.parse_args()
    run(a.paper.resolve(),a.scratch.resolve(),a.only)
    if a.output:
        write(a.output,(inspect(a.scratch/name,name) for name in CHECKS))
