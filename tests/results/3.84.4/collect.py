"""Collect anonymized outcomes, motion, weapon releases and time checks. No player logs."""
from collections import Counter, defaultdict
from pathlib import Path
import argparse
import csv
import hashlib
import json
import math
import re
import sys
from trials import HERE, OPENING_MODES, SCENES, VERSIONS, digest, jobs, release
import motion

MOTION = "wolfTicks windows shake reverse body head turn".split()
COUNTS = "ownerHits wolfHits ownerDeaths wolfDeaths ownerDamage wolfDamage cleared carrierKilled bites ownerSpear wolfSpear".split()
EXTRA = "warned dodged steps edge ports unsafe fallTicks afterOwner noFoes unconfirmed".split()
METRICS = COUNTS + EXTRA + MOTION


def write(file, records):
    records = list(records)
    assert records, file
    with file.open("w", encoding="utf8", newline="") as out:
        stream = csv.DictWriter(out, fieldnames=records[0],lineterminator="\n")
        stream.writeheader()
        stream.writerows(records)


def read(file):
    with file.open(encoding="utf8",newline="") as f:
        return list(csv.DictReader(f))


def identity(text):
    return hashlib.sha256(text.encode()).hexdigest()


def capture(job, group, mode, folder, partial=False):
    """Validate protocol and timing against the actual console, then retain only numeric metadata."""
    version = VERSIONS[mode]
    log = (folder/"server.log").read_text("utf8",errors="replace")
    assert "PROBE done" in log and "Stopping server" in log and "ERROR]" not in log and "PROBE FAIL" not in log
    assert "[TrailFang] Enabling TrailFang v"+version in log
    paper = re.search(r"This server is running Paper version (\S+)",log)[1]
    java = re.search(r"Running Java \d+ \(OpenJDK \d+-Bit Server VM ([0-9.+-]+)",log)[1]
    jar = (folder/"jar.sha256").read_text().strip()
    assert re.fullmatch(r"[a-f0-9]{64}",jar)
    if not partial:
        assert (folder/"launch.txt").read_text("ascii").strip()==" ".join(group.args())
        if mode!="off":
            assert digest(release(mode))==jar
        else:
            assert digest(folder.parent/("no-opening-"+jar[:16]+".jar"))==jar!=digest(release("full"))
    stamps = []
    for match in re.finditer(r"\[(\d\d):(\d\d):(\d\d)[^]]*\]: \[FieldProbe\] PROBE ([A-Z]+),(\d+),",log):
        h,m,s=map(int,match.group(1,2,3))
        stamps.append(h*3600+m*60+s)
    assert len(stamps)==len(group.keys())
    seconds=(stamps[-group.lanes]-stamps[0])%86400
    times=sorted({int(row[5]) for row in motion.rows(folder,"actors")})
    assert len(times)==group.repeats*len(SCENES)
    assert all(v-u==group.length+57 for u,v in zip(times,times[1:]))
    assert seconds>0
    return dict(job=job,version=version,sha256=jar,paper=paper,java=java,
                trials=len(stamps),args=" ".join(group.args()),target=group.rate,
                ticks=times[-1]-times[0],seconds=seconds,tps=round((times[-1]-times[0])/seconds,2),
                frames=digest(folder/"frames.csv.gz"),hits=digest(folder/"hits.csv.gz"),
                decisions=digest(folder/"decisions.csv.gz"),footwork=digest(folder/"footwork.csv.gz"),
                trialsFile=digest(folder/"trials.csv"),weapons=digest(folder/"weapons.csv.gz"),
                actors=digest(folder/"actors.csv.gz"),starts=digest(folder/"starts.csv.gz"),
                strikes=digest(folder/"strikes.csv.gz"))


def per_run(job, group, mode, folder, partial=False):
    server=capture(job,group,mode,folder,partial)
    outcomes=read(folder/"trials.csv")
    assert len(outcomes)==len(group.keys()) and {(r["scene"],r["run"]) for r in outcomes}==group.keys()
    starts=defaultdict(dict)
    openings,jitter=motion.windows(folder,starts=starts)
    assert set(starts)==set(jitter)==group.keys()
    if mode not in OPENING_MODES:
        assert not any(r["moves"] for r in openings)
    for window in openings:
        window["job"]=job
    carrier={tuple(row[:2]):row for row in motion.rows(folder,"weapons")}
    assert set(carrier)==group.keys()
    def grouped(name):
        result=defaultdict(list)
        for row in motion.rows(folder,name):
            result[tuple(row[:2])].append(row)
        return result
    hits, strikes, steps, positions, actors=map(grouped,("hits","strikes","footwork","starts","actors"))
    data=[]
    for trial in outcomes:
        key=trial["scene"],trial["run"]
        scene,run=key
        rider=scene.startswith("RIDER")
        weapon=carrier[key]
        attacker=weapon[2]
        first=starts[key][attacker]
        assert first[4]==("ZOMBIE" if rider else "PIGLIN")
        assert weapon[4]==("IRON_SPEAR" if rider else "GOLDEN_SPEAR")
        assert float(first[24])==((17 if group.armor else 2) if rider else (11 if group.armor else 0))
        if rider:
            assert weapon[3] in starts[key] and starts[key][weapon[3]][4]=="ZOMBIE_HORSE"
        assert all(float(starts[key][a][24])==0 for a in starts[key] if a.startswith("W"))
        origin = starts[key]["P"]
        assert abs(float(origin[6]))<.001
        y=float(starts[key][weapon[3] if rider else attacker][6])
        if group.grade=="flat":
            assert y==0
        else:
            assert -.01 <= (1 if group.grade=="up" else -1)*y <= 2.01
        assert len(positions[key])==len(actors[key])==len(starts[key])-1
        layout=identity(json.dumps(sorted(r[2:] for r in positions[key]),separators=(",",":")))
        seeds=identity(json.dumps(sorted(r[2:] for r in actors[key]),separators=(",",":")))
        wolves=sorted(name for name in starts[key] if name.startswith("W"))
        assert len(wolves)==(3 if scene.endswith(("PACK","MATE")) else 1)
        assert steps[key] and all(row[3]==group.owner for row in steps[key])
        signals=[row for row in steps[key] if row[2]==row[4]]
        dodges=[int(row[2]) for row in steps[key] if row[11]=="DODGE"]
        events=hits[key]
        player=[r for r in events if r[4]=="P"]
        pack=[r for r in events if r[4] in wolves]
        deaths=[r for r in pack if float(r[6])>=float(r[7])-.00009]
        # A discarded mob also returns true from isDead(). Only count a confirmed
        # lethal hit on every actual foe. The horse is a mount, not a foe.
        fallen={r[4] for r in events if float(r[6])>0 and float(r[6])>=float(r[7])-.00009}
        enemies={a for a in starts[key] if starts[key][a][4] in ("ZOMBIE","PIGLIN","HUSK")}
        assert attacker in enemies and len(enemies)==1+int(scene.endswith("BUSY"))
        killed=attacker in fallen
        assert killed==(float(weapon[13])<=0), (job,key,weapon)
        no_foes=int(trial["blocked"])==0
        cleared=enemies<=fallen
        assert not cleared or no_foes
        lost=int(trial["lost"])
        assert len(deaths)==lost, (job,key,deaths,lost)
        assert len(player)==int(trial["ownerHits"]) and len(pack)==int(trial["wolfHits"])+int(trial["allyHits"])
        assert abs(sum(float(r[6]) for r in player)-float(trial["ownerDamage"]))<.01
        assert abs(sum(float(r[6]) for r in pack)-float(trial["packDamage"]))<.01
        death_tick=int(trial["hazard"])
        assert int(trial["self"])==int(death_tick>0)
        assert int(trial["unsafe"])==0
        spear=[r for r in strikes[key] if r[5]=="spear" and r[3]==attacker]
        row=dict(job=job,scene=scene,run=run,layout=layout,actors=seeds,y=y,armor=int(float(first[24])),
                 ownerHits=len(player),wolfHits=len(pack),ownerDeaths=int(trial["self"]),wolfDeaths=lost,
                 ownerDamage=trial["ownerDamage"],wolfDamage=trial["packDamage"],cleared=int(cleared),
                 carrierKilled=int(killed),noFoes=int(no_foes),unconfirmed=int(no_foes and not cleared),
                 carrierEndHp=weapon[13],bites=sum(r[3] in wolves and r[4]==attacker for r in events),
                 ownerSpear=sum(r[4]=="P" for r in spear),wolfSpear=sum(r[4] in wolves for r in spear),
                 warned=int(bool(signals)),dodged=int(bool(dodges)),steps=len(dodges),
                 edge=sum(row[11]=="EDGE" for row in steps[key]),ports=int(trial["ports"]),
                 unsafe=int(trial["unsafe"]),fallTicks=int(trial["fallTicks"]),
                 afterOwner=sum(death_tick>0 and int(r[-1])>=death_tick for r in deaths),
                 firstOwnerHit=min([int(r[-1]) for r in player],default=""),firstStep=min(dodges,default=""),
                 ownerDiedAt=death_tick or "",wolvesLost="|".join(r[4]+"@"+r[-1] for r in deaths),
                 firstBite=min((int(r[-1]) for r in events if r[3] in wolves and r[4]==attacker),default=""))
        row.update({field:jitter[key][field] for field in MOTION})
        data.append(row)
    return server,data,openings


def process(scratch,out,selected):
    out.mkdir(parents=True,exist_ok=True)
    for key,group,mode in jobs():
        if selected and key not in selected:
            continue
        folder=scratch/key
        path=out/(key+".json")
        record=json.loads(path.read_text("ascii")) if path.is_file() else None
        if record and "trialsFile" in record[0]:
            assert record[0]==capture(key,group,mode,folder)
        else:
            print("Reading",key,flush=True)
            record=per_run(key,group,mode,folder)
            path.write_text(json.dumps(record,ensure_ascii=True,separators=(",",":")),"ascii")
        print("Checked",key,len(record[1]),"cases and",len(record[2]),"releases",flush=True)


if __name__=="__main__":
    if not __debug__:
        raise RuntimeError("Keep validation enabled")
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("scratch",type=Path)
    p.add_argument("--only",nargs="+",choices=[j[0] for j in jobs()])
    args=p.parse_args()
    process(args.scratch,args.scratch/"verified",args.only)
