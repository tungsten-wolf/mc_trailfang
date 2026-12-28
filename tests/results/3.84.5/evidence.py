"""Audit each first opening and any adverse outcome in the same battle."""
from collections import defaultdict
from pathlib import Path

from collect import read, write
from trials import suites
from verify import first, tag, victims, seal


STATE = ("tick", "before", "actor", "used", "delay", "pushEnd", "damageEnd")


def comparable(a,b):
    return bool(a and b and all(a[f] == b[f] for f in STATE))


def openings(folder):
    events=defaultdict(list)
    for r in read(folder/"releases.csv"):
        events[r["job"]].append(r)
    battles=defaultdict(dict)
    for r in read(folder/"cases.csv"):
        battles[r["job"]][tag(r)] = r
    for group in suites():
        if "off" not in group.modes:
            continue
        left,right=group.label+"-off",group.label+"-full"
        off,on=first(events[left]),first(events[right])
        for k in sorted(off.keys()&on.keys()):
            x,y=off[k],on[k]
            if not comparable(x,y) or not int(x["complete"]) or not int(y["complete"]):
                continue
            a,b=battles[left][k],battles[right][k]
            start=int(x["tick"])
            delta=int(y["firstBite"]!="")-int(x["firstBite"]!="")
            out=dict(group=group.label,scene=k[0],run=k[1],tick=start,actor=x["actor"],
                     held=x["used"],entry=y["firstStep"],beforeChange=delta,
                     addedWolvesLost=len(victims(b)-victims(a)),savedWolves=len(victims(a)-victims(b)),
                     ownerHitsChange=int(b["ownerHits"])-int(a["ownerHits"]),
                     ownerDeathsChange=int(b["ownerDeaths"])-int(a["ownerDeaths"]))
            for mode,r,case in (("off",x,a),("on",y,b)):
                for col in ("nextRaise","firstBite","firstBite12","enemyHit12","wolfHits30","ownerHits30"):
                    out[mode+col[0].upper()+col[1:]]=r[col]
                out[mode+"WolfLosses"]=case["wolvesLost"]
                out[mode+"OwnerDied"]=case["ownerDiedAt"]
            yield out


def check(folder,build=False):
    expected=[{k:str(v) for k,v in r.items()} for r in openings(folder)]
    target=Path(folder)/"openings.csv"
    if build:
        write(target,expected)
        seal(folder)
    items=read(target)
    assert expected==items
    for row in read(folder/"matched.csv"):
        if row["rule"]!="complete":
            continue
        batch=[r for r in items if r["group"]==row["group"]
               and (row["mob"]=="ALL" or r["scene"].startswith(row["mob"]))]
        assert len(batch)==int(row["n"])
        assert sum(r["entry"]!="" for r in batch)==int(row["steps"])
        for change,label in (("-1","worse"),("1","better")):
            assert sum(r["beforeChange"]==change for r in batch)==int(row[label])
        for name,prefix in (("off","off"),("on","full")):
            for col,suffix in (("FirstBite","Before"),("FirstBite12","Bites"),("EnemyHit12","Hit")):
                assert sum(r[name+col]!="" for r in batch)==int(row[prefix+suffix])
            for col,suffix in (("WolfHits30","Wolves30"),("OwnerHits30","Owner30")):
                assert sum(int(r[name+col]) for r in batch)==int(row[prefix+suffix])
    print("Audited",len(items),"matched first releases")
