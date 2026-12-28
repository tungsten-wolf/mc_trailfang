"""Reduce GuardLab 1.15.0 probes to anonymized event counts and impact geometry."""
import argparse
import csv
import math
from pathlib import Path
from collections import Counter

HERE = Path(__file__).resolve().parent
SETS = ("owner82", "raid82", "raid81")
FIELDS = "combatState routeState entryMove entryAge biteAction biteAge targetGap targetSight targetHp targetImmune targetAim closingSpeed ownerGap quarryPos".split()


def read(path):
    with path.open(encoding="utf8",newline="") as f:
        return list(csv.DictReader(f))


def save(path, values):
    with path.open("w",encoding="utf8",newline="") as f:
        w = csv.DictWriter(f,fieldnames=list(values[0]),lineterminator="\n")
        w.writeheader()
        w.writerows(values)


def collect(key, folder):
    totals, events = [], []
    for ordinal,path in enumerate(sorted(folder.glob("round-*.csv")),1):
        rows = read(path)
        assert rows and list(rows[0])[-14:] == FIELDS
        assert all(len(r)==96 and None not in r and None not in r.values() for r in rows)
        types = Counter(r["event"] for r in rows)
        assert types["end"] == 1 and rows[-1]["event"] == "end"
        samples = {(r["tick"],r["actor"]):r for r in rows if r["event"]=="sample"}
        assert len(samples)==types["sample"]
        assert any(r["instrument"]=="1.15.0" and r["version"]=="3."+key[-2:]+".0" for r in samples.values())
        dat = [r for r in samples.values() if r["actor"]!="P" and r["combatState"]]
        n=0
        for r in rows:
            if r["event"] not in ("mobBite","damage") or not r["targetGap"]:
                continue
            actor = r["actor"] if r["event"]=="mobBite" else r["cause"].rsplit("-",1)[-1]
            a = [r[k] for k in "xyz"]
            b = r["quarryPos"].split("|")
            now = samples.get((r["tick"],actor),{})
            same = r["quarry"]==now.get("quarry")
            events.append(dict(probe=key,round=ordinal,tick=r["tick"],actor=actor,target=r["quarry"],
                               x=a[0],y=a[1],z=a[2],tx=b[0],ty=b[1],tz=b[2],gap=r["targetGap"],
                               reach=r["biteReach"],sight=r["targetSight"],damage=r["damage"],
                               endGap=now.get("targetGap","") if same else ""))
            n+=1
        totals.append(dict(probe=key,round=ordinal,width=len(rows[0]),sample=types["sample"],wolfState=len(dat),
                           moves=sum(bool(r["entryMove"]) for r in dat),biteActions=sum(bool(r["biteAction"]) for r in dat),
                           raider=types["raider"],damage=types["damage"],jump=types["jump"],mobBite=types["mobBite"],
                           impacts=n,end=types["end"]))
    return totals, events


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--collect",type=Path,nargs=3,metavar=("OWNER82","RAID82","RAID81"))
    a=p.parse_args()
    rounds, positions = HERE/"observations.csv", HERE/"impacts.csv"
    if a.collect:
        new, hits=[],[]
        for key,path in zip(SETS,a.collect):
            r,e=collect(key,path)
            new.extend(r)
            hits.extend(e)
        save(rounds,new)
        save(positions,hits)
    logs, events=read(rounds),read(positions)
    counts=Counter((e["probe"],e["round"]) for e in events)
    assert set(counts) <= {(r["probe"],r["round"]) for r in logs}
    assert {r["probe"] for r in logs}==set(SETS)
    for r in logs:
        assert int(r["width"])==96 and r["end"]=="1" and int(r["sample"])>0
        assert counts[r["probe"],r["round"]] == int(r["impacts"])
        assert r["probe"]!="raid81" or not int(r["wolfState"])
    for e in events:
        d=math.dist([float(e[k]) for k in "xyz"], [float(e["t"+k]) for k in "xyz"])
        assert math.isclose(d,float(e["gap"])) and d<=float(e["reach"])+1e-6
        assert e["sight"]=="true" and float(e["damage"])>0
    for key in SETS:
        roster=[r for r in logs if r["probe"]==key]
        hits=[e for e in events if e["probe"]==key]
        assert hits and (key=="raid81" or any(int(r["wolfState"])>0 for r in roster))
        n=sum(bool(e["endGap"]) and float(e["endGap"])>float(e["reach"]) for e in hits)
        available=sum(bool(e["endGap"]) for e in hits)
        print(key,len(roster),"rounds,",len(hits),"impacts,",n,"of",available,"known gaps beyond reach at tick end")


if __name__=="__main__":
    main()
