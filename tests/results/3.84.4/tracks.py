"""Store selected paired trajectories as deterministic, portable samples for the local replay."""
from collections import defaultdict, deque, Counter
from pathlib import Path
import argparse
import base64
import gzip
import json
import math
import re
from trials import HERE, VERSIONS, suites, digest
from verify import verify, first, groupby, read, tag, victims, seal
from motion import rows, motion


def samples(group, cases, openings):
    label=group.label
    index={m:{tag(r):r for r in cases[label+"-"+m]} for m in group.modes}
    release={m:first(openings[label+"-"+m]) for m in group.modes}
    current=index["full"]
    baseline=index["base"]
    inc=defaultdict(list)
    def changed(k,field):
        return int(current[k][field])-int(baseline[k][field])
    def pick(k,note):
        if note not in inc[k]:
            inc[k].append(note)
    for kind in ("PIG","RIDER"):
        keys=sorted(k for k in current if k[0].startswith(kind))
        # Keep visible counterexamples. Select by measured outcome, never by artistic appearance.
        for field,name in (("ownerHits","주인 피격"),("wolfHits","늑대 피격"),("shake","발 떨림")):
            for ascending,ending in ((1," 감소"),(-1," 증가")):
                k=min(keys,key=lambda i:ascending*changed(i,field))
                if changed(k,field)*ascending<0:
                    pick(k,name+ending)
        for k in keys:
            for other,desc in (("base",VERSIONS["base"]),("off","진입 끔"),("old",VERSIONS["old"])):
                if other not in index:
                    continue
                old=index[other][k]
                if victims(current[k])-victims(old):
                    pick(k,desc+" 대비 새 늑대 사망")
                if int(current[k]["ownerDeaths"])>int(old["ownerDeaths"]):
                    pick(k,desc+" 대비 새 주인 사망")
                if int(current[k]["ownerHits"])>int(old["ownerHits"]):
                    pick(k,desc+" 대비 주인 피격 증가")
        for condition,note in ((lambda k: changed(k,"ownerDeaths")<0,"주인 생존"),
                               (lambda k: changed(k,"wolfDeaths")<0,"늑대 생존"),
                               (lambda k: k[0].endswith("MATE") and current[k]["bites"]!="0","동료 호위"),
                               (lambda k: k[0].endswith("BUSY"),"허스크 혼합")):
            choice=next((k for k in keys if condition(k)),None)
            if choice:
                pick(choice,note)
        if "off" in index:
            new,off=release["full"],release["off"]
            opportunities=[k for k in keys if k in new and int(new[k]["moves"])]
            def sort(k):
                return (k not in off or off[k]["before"]!=new[k]["before"],
                        k not in off or off[k]["tick"]!=new[k]["tick"],k)
            for rule,note in (
                (lambda k:k in off and off[k]["firstBite"]=="" and new[k]["firstBite"]!="","틈에 첫 물기"),
                (lambda k:k in off and off[k]["firstBite"]!="" and new[k]["firstBite"]=="","틈을 놓침"),
                (lambda k:new[k]["firstBite"]!="","재조준 전 물기"),
                (lambda k:new[k]["firstBite"]=="","진입 후 미적중"),
                (lambda k:new[k]["nextRaise"]!="" and int(new[k]["nextRaise"])<8,"빠른 재조준")):
                best=sorted((k for k in opportunities if rule(k)),key=sort)
                for k in best[:2 if "첫 물기" in note else 1]:
                    pick(k,note)
        elif label in ("normal","walk"):
            for k in [("PIGSPEAR",128521),("RIDERBUSY",128540),("PIGBUSY",128519)]:
                if k in keys:
                    pick(k,"과거 위험 배치")
        if not any(k in inc for k in keys):
            pick(keys[0],"대표 배치")
    return inc


def key(row):
    return row[0],int(row[1])


def extract(folder, keep):
    result={k:dict(actors={},hits=[],moves={},dodge=[],cues=[],shake=[]) for k in keep}
    queues=defaultdict(lambda:deque(maxlen=6))
    for r in rows(folder,"frames"):
        k=key(r)
        if k not in keep:
            continue
        sample=result[k]
        actor=r[3]
        assert re.fullmatch(r"P|[WM]\d*",actor)
        track=sample["actors"].setdefault(actor,[r[4],[]])[1]
        t=int(r[2])
        flags=motion(r,queues[k,actor],Counter()) if r[4]=="WOLF" else 0
        if flags&8:
            sample["shake"].append(t)
        if not track:
            assert t==1
        assert t==len(track)+1
        track.append([round(100*float(r[5])),round(100*float(r[6])),round(100*float(r[7])),
                      round(float(r[18]))%360,round(float(r[19]))%360,round(100*float(r[11])),
                      r[14],int(r[25] or -1),int(r[26] or 0),int(r[27] or 0),int(r[15]),flags])
    for r in rows(folder,"hits"):
        k=key(r)
        if k not in keep:
            continue
        assert all(re.fullmatch(r"[A-Z_0-9-]+",v) for v in r[3:6])
        result[k]["hits"].append([int(r[-1]),r[3],r[4],round(float(r[6]),3),r[5]])
    for r in rows(folder,"decisions"):
        k=key(r)
        if k not in keep:
            continue
        entries=result[k]["moves"].setdefault(r[3],[])
        t=int(r[2])
        d=r[24] if r[24] and int(r[25])<=1 else ""
        action=[d,r[4],r[6] if r[6] and int(r[7])<=1 else ""]
        if not entries or entries[-1][1:]!=action:
            entries.append([t,*action])
    for r in rows(folder,"footwork"):
        k=key(r)
        if k not in keep:
            continue
        if r[11]=="DODGE":
            result[k]["dodge"].append(int(r[2]))
        if r[4]==r[2]:
            result[k]["cues"].append(int(r[2]))
    return result


def compressed(data):
    source=json.dumps(data,ensure_ascii=True,separators=(",",":"),allow_nan=False).encode("ascii")
    return base64.b64encode(gzip.compress(source,6,mtime=0)).decode("ascii")


def build(scratch,out,extend=None):
    verify(out)
    sources={r["job"]:r for r in read(out/"servers.csv")}
    cases=groupby(read(out/"cases.csv"),lambda r:r["job"])
    releases=groupby(read(out/"releases.csv"),lambda r:r["job"])
    data=[]
    for group in suites():
        label=group.label
        selection=samples(group,cases,releases)
        if extend:
            extend(group,selection,releases)
        clips={}
        for mode in group.modes:
            job=label+"-"+mode
            path=scratch/job
            for n in ("frames","hits","decisions","footwork"):
                assert digest(path/(n+".csv.gz"))==sources[job][n]
            clips[mode]=extract(path,selection)
        for (scene,run),notes in selection.items():
            layers={m:d[scene,run] for m,d in clips.items()}
            for m,layer in layers.items():
                record=next(r for r in cases[label+"-"+m] if tag(r)==(scene,run))
                assert int(record["shake"])==len(layer["shake"])
                assert int(record["steps"])==len(layer["dodge"])
                assert int(record["ownerHits"])==sum(r[2]=="P" for r in layer["hits"])
            theta=run*2.399963229728653
            x,z=math.cos(theta),math.sin(theta)
            data.append(dict(group=label,scene=scene,run=run,notes=notes,length=group.length,
                             axis="x" if abs(x)>=abs(z) else "z",direction=1 if (x if abs(x)>=abs(z) else z)>0 else -1,
                             grade={"flat":0,"up":1,"down":-1}[group.grade],armor=group.armor,tracks=compressed(layers)))
        print(label,len(selection),"recorded clips",flush=True)
    (out/"clips.json").write_text(json.dumps(data,ensure_ascii=False,separators=(",",":"))+"\n",
                                  encoding="utf8",newline="\n")
    seal(out)
    verify(out)


if __name__=="__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("scratch",type=Path)
    p.add_argument("--data",type=Path,default=HERE/"data")
    args=p.parse_args()
    build(args.scratch,args.data)
