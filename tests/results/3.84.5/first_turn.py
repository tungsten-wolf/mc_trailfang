"""Separate selected steering from actual movement in a targetless approach."""
from collections import defaultdict
import math
from collect import read, write
from contacts import table
from controls import NEUTRAL_ARGS
from trials import digest, release, trial
from verify import tag


SHORT = NEUTRAL_ARGS+["--posture"]
WIDE = trial("TESTMAIN,TESTOFF",24,6,334500,64,12,9764,249,416,flags="--ambient-time 0 --posture")


def angle_changes(values):
    deltas=[(b-a+180)%360-180 for a,b in zip(values,values[1:])]
    return sum(a*b<0 and min(abs(a),abs(b))>44 for a,b in zip(deltas,deltas[1:]))


def inspect(folder):
    assert not list(table(folder,"hits"))
    frames, moves = defaultdict(dict), defaultdict(list)
    for r in table(folder,"frames"):
        if r["scene"] in ("TESTMAIN","TESTOFF"):
            frames[tag(r)][r["actor"],int(r["tick"])]=r
    for r in table(folder,"decisions"):
        if r["defenseMove"]=="RUN_WITH":
            assert (r["chargeFocus"],r["chargeType"])==("NONE","FOOT")
            moves[tag(r)].append(r)
    assert moves.keys()==frames.keys()
    for (scene,run),actors in sorted(frames.items()):
        impulse=actors["M1",4]
        v=complex(float(impulse["vx"]),float(impulse["vz"]))
        assert abs(abs(v)-.43)<.001
        path=[actors["W",i] for i in range(4,13)]
        def point(r):
            return complex(float(r["x"]),float(r["z"]))
        delta=point(path[-1])-point(path[0])
        alignment=(delta*v.conjugate()).real/(abs(v)*max(.001,abs(delta)))
        actions=moves[scene,run]
        yield dict(scene=scene,run=run,first=min(int(d["tick"])-int(d["defenseAge"]) for d in actions),
                   command=min(float(d["chargeAlignment"]) for d in actions),
                   distance=round(abs(delta),5),alignment=round(alignment,5),passed=int(alignment>=.7),
                   **{name:angle_changes([float(p[name]) for p in path]) for name in ("yaw","body","head")},
                   **{f"yaw{i}":p["yaw"] for i,p in enumerate(path,4)})


def archive(here,folders):
    reports, observed=[],{}
    for label,folder in folders.items():
        args=WIDE if label.startswith("wide") else SHORT
        assert (folder/"launch.txt").read_text("ascii").strip()==" ".join(args)
        log=(folder/"server.log").read_text("utf8",errors="replace")
        assert "PROBE done" in log and "ERROR]" not in log
        entries=list(inspect(folder))
        group=label.split("-")[0]
        assert observed.setdefault(group,entries)==entries
        reports.append(dict(session=label,args=" ".join(args),jar=(folder/"jar.sha256").read_text().strip(),
                            **{f:digest(folder/(f+".csv.gz")) for f in ("frames","decisions","hits")}))
    write(here/"turn-tests.csv",reports)
    write(here/"turns.csv",(dict(test=k,**r) for k,batch in observed.items() for r in batch))
    check(here)


def check(here):
    rows=read(here/"turns.csv")
    jobs={r["session"]:r for r in read(here/"turn-tests.csv")}
    assert set(jobs)=={g+"-"+m for g in ("short","wide") for m in ("normal","gaze")}
    for group,args,offset,count in (("short",SHORT,98000,24),("wide",WIDE,334500,144)):
        job,ctrl=(jobs[group+"-"+m] for m in ("normal","gaze"))
        assert job["args"]==ctrl["args"]==" ".join(args)
        assert job["jar"]==digest(release("full"))!=ctrl["jar"]
        batch=[r for r in rows if r["test"]==group]
        assert {tag(r) for r in batch}=={(s,i) for s in ("TESTMAIN","TESTOFF") for i in range(offset,offset+count)}
        assert len(batch)==2*count
    assert len(rows)==336
    for r in rows:
        assert 4<=int(r["first"])<=12 and float(r["command"])>=.7
        assert (float(r["alignment"])>=.7)==bool(int(r["passed"]))
        assert int(r["yaw"])==angle_changes([float(r[f"yaw{i}"]) for i in range(4,13)])
    print("Targetless starts",len(rows),"responded,",sum(int(r["passed"]) for r in rows),"aligned")
