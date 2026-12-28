"""Recompute paired totals from the small, anonymized archive. Optionally assemble it."""
from collections import defaultdict
from pathlib import Path
import argparse
import csv
import hashlib
import io
import json
import re
from collect import HERE, METRICS, capture, read, write
from trials import OPENING_MODES, VERSIONS, digest, jobs, release, suites


def groupby(rows, key):
    batches=defaultdict(list)
    for row in rows:
        batches[key(row)].append(row)
    return batches


def tag(r):
    return r["scene"],int(r["run"])


def sides(rows):
    return [(prefix,[r for r in rows if r["scene"].startswith(prefix)]) for prefix in ("","PIG","RIDER")]


def as_number(value):
    return int(value) if str(value).isdigit() else float(value)


def summary(records,windows):
    for job,rows in records.items():
        for prefix,entries in sides(rows):
            s={key:round(sum(as_number(r[key]) for r in entries),3) for key in METRICS}
            data=[r for r in windows[job] if r["scene"].startswith(prefix)]
            yield dict(job=job,mob=prefix or "ALL",n=len(entries),**s,
                       shakeRate=round(10000*s["shake"]/s["windows"],3),
                       headRate=round(10000*s["head"]/s["wolfTicks"],3),
                       bodyRate=round(10000*s["body"]/s["wolfTicks"],3),
                       releases=len(data),stepsTaken=sum(int(r["moves"]) for r in data),
                       engaged=sum(bool(int(r["moves"])) for r in data),
                       beforeRaise=sum(r["firstBite"]!="" for r in data),
                       bites12=sum(r["firstBite12"]!="" for r in data),
                       punished12=sum(r["enemyHit12"]!="" for r in data))


def victims(r):
    return {v.split("@")[0] for v in r["wolvesLost"].split("|") if v}


def pairs(records):
    for group in suites():
        for ref in group.modes:
            if ref=="full":
                continue
            old=records[group.label+"-"+ref]
            new=records[group.label+"-full"]
            for m,batch in sides(new):
                source={tag(r):r for r in old}
                aligned=[(source[tag(r)],r) for r in batch]
                assert all(x["layout"]==y["layout"] for x,y in aligned)
                assert all(x["actors"]==y["actors"] for x,y in aligned)
                def changed(field,positive=True):
                    return sum((int(y[field])-int(x[field]))*(1 if positive else -1)>0 for x,y in aligned)
                fresh=[(x,y) for x,y in aligned if victims(y)-victims(x)]
                yield dict(group=group.label,ref=ref,mob=m or "ALL",n=len(aligned),
                           ownerMore=changed("ownerHits"),ownerLess=changed("ownerHits",False),
                           wolfMore=changed("wolfHits"),wolfLess=changed("wolfHits",False),
                           newOwnerDeaths=changed("ownerDeaths"),savedOwners=changed("ownerDeaths",False),
                           newWolfTrials=len(fresh),newWolves=sum(len(victims(y)-victims(x)) for x,y in fresh),
                           savedWolves=sum(len(victims(x)-victims(y)) for x,y in aligned),
                           lostClears=changed("cleared",False),newClears=changed("cleared"))


def first(entries):
    result={}
    for r in sorted(entries,key=lambda x:int(x["tick"])):
        result.setdefault(tag(r),r)
    return result


def adverse(records,windows):
    """Keep the exact identities and event order for every adverse owner or fatal wolf result."""
    for group in suites():
        job=group.label+"-full"
        timings=groupby(windows[job],tag)
        for ref in group.modes:
            if ref=="full":
                continue
            old={tag(r):r for r in records[group.label+"-"+ref]}
            for r in records[job]:
                k=tag(r)
                before=old[k]
                new=victims(r)-victims(before)
                dead={v.split("@")[0]:int(v.split("@")[1]) for v in r["wolvesLost"].split("|") if v}
                extra=int(r["ownerHits"])-int(before["ownerHits"])
                fatal=int(r["ownerDeaths"])>int(before["ownerDeaths"])
                if not (extra>0 or fatal or new):
                    continue
                events=timings[k]
                approach=min((int(w["tick"])+int(w["firstStep"]) for w in events if int(w["moves"])),default=None)
                yield dict(group=group.label,ref=ref,scene=k[0],run=k[1],
                           oldOwnerHits=before["ownerHits"],ownerHits=r["ownerHits"],difference=extra,
                           firstOwnerHit=r["firstOwnerHit"],newOwnerDeath=int(fatal),ownerDiedAt=r["ownerDiedAt"],
                           oldWolfHits=before["wolfHits"],wolfHits=r["wolfHits"],
                           oldLost=before["wolvesLost"],lost=r["wolvesLost"],
                           fresh="|".join(f"{a}@{dead[a]}" for a in sorted(new)),
                           newWolves=len(new),newAfterOwner=sum(bool(r["ownerDiedAt"])
                               and dead[a]>=int(r["ownerDiedAt"]) for a in new),
                           firstRelease=min((int(w["tick"]) for w in events),default=""),
                           firstOpeningStep=approach if approach is not None else "",
                           newAfterStep=sum(approach is not None and dead[a]>=approach for a in new))


def matched(windows):
    """First release in each battle, not multiple observations of the same charge."""
    for group in suites():
        if "off" not in group.modes:
            continue
        for prefix in ("","PIG","RIDER"):
            a,b=[first([r for r in windows[group.label+"-"+mode] if r["scene"].startswith(prefix)])
                 for mode in ("off","full")]
            common=sorted(a.keys()&b.keys())
            # The stricter subset uses all actors' last pre-release frame, not just the run number.
            fields=("tick","before","actor","used","delay","pushEnd","damageEnd")
            equivalent=[k for k in common if all(a[k][f]==b[k][f] for f in fields)]
            complete=[k for k in equivalent if int(a[k]["complete"]) and int(b[k]["complete"])]
            for rule,keys in (("paired",common),("same",equivalent),("complete",complete)):
                row=dict(group=group.label,mob=prefix or "ALL",rule=rule,n=len(keys),
                         steps=sum(int(b[k]["moves"])>0 for k in keys))
                for label,items in (("off",a),("full",b)):
                    for src,out in (("firstBite","Before"),("firstBite12","Bites"),("enemyHit12","Hit")):
                        row[label+out]=sum(items[k][src]!="" for k in keys)
                    for src,out in (("ownerHits30","Owner30"),("wolfHits30","Wolves30")):
                        row[label+out]=sum(int(items[k][src]) for k in keys)
                row["better"]=sum(a[k]["firstBite"]=="" and b[k]["firstBite"]!="" for k in keys)
                row["worse"]=sum(a[k]["firstBite"]!="" and b[k]["firstBite"]=="" for k in keys)
                yield row


def assert_source(folder):
    for relative in ("servers.csv","cases.csv","releases.csv","summary.csv","pairs.csv","matched.csv","adverse.csv"):
        assert (folder/relative).is_file()
    actual={p.name:digest(p) for p in folder.iterdir() if p.is_file() and p.name!="SHA256SUMS"}
    lines=(folder/"SHA256SUMS").read_text("ascii").splitlines()
    expected={line[66:]:line[:64] for line in lines}
    assert actual==expected and len(lines)==len(actual)


def seal(folder):
    files=sorted(p for p in folder.iterdir() if p.is_file() and p.name!="SHA256SUMS")
    (folder/"SHA256SUMS").write_text("".join(digest(p)+"  "+p.name+"\n" for p in files),"ascii",newline="\n")


def verify(folder,build=False):
    if not build:
        assert_source(folder)
    manifest=read(folder/"servers.csv")
    jobspec={key:(group,mode) for key,group,mode in jobs()}
    assert {m["job"] for m in manifest}==jobspec.keys() and len(manifest)==len(jobspec)
    records=groupby(read(folder/"cases.csv"),lambda r:r["job"])
    windows=groupby(read(folder/"releases.csv"),lambda r:r["job"])
    assert records.keys()==jobspec.keys() and windows.keys()<=records.keys()
    assert len({m["paper"] for m in manifest})==len({m["java"] for m in manifest})==1
    assert len({m["sha256"] for m in manifest if m["job"].endswith("-off")})==1
    for item in manifest:
        key=item["job"]
        g,mode=jobspec[key]
        assert item["version"]==VERSIONS[mode] and item["args"]==" ".join(g.args())
        assert int(item["target"])==g.rate and int(item["ticks"])==(len(g.keys())//g.lanes-1)*(g.length+57)
        assert float(item["tps"])==round(int(item["ticks"])/int(item["seconds"]),2)
        if mode!="off":
            assert item["sha256"]==digest(release(mode))
        else:
            assert item["sha256"]!=digest(release("full"))
        rows=records[key]
        assert len(rows)==len(g.keys())==int(item["trials"])
        assert {(r["scene"],r["run"]) for r in rows}==g.keys()
        for r in rows:
            assert all(as_number(r[field])>=0 for field in METRICS)
            assert int(r["ownerSpear"])<=int(r["ownerHits"])
            assert int(r["wolfSpear"])<=int(r["wolfHits"])
            assert int(r["cleared"])<=int(r["carrierKilled"])<=1
            assert int(r["carrierKilled"])==(float(r["carrierEndHp"])<=0)
            assert int(r["noFoes"])==int(r["cleared"])+int(r["unconfirmed"])<=1
            assert int(r["wolfDeaths"])==len(victims(r))>=int(r["afterOwner"])
            assert int(r["ownerDeaths"])==bool(r["ownerDiedAt"])
            assert int(r["dodged"])<=int(r["warned"])<=1
            assert int(r["unsafe"])==0
            assert int(r["shake"])<=int(r["windows"])<=int(r["wolfTicks"])
            assert int(r["armor"])==((17 if g.armor else 2) if r["scene"].startswith("RIDER") else (11 if g.armor else 0))
        for r in windows[key]:
            assert (r["scene"],r["run"]) in g.keys()
            assert 1<int(r["tick"])<=g.length
            assert int(r["used"])+3>=max(int(r["damageEnd"]),int(r["pushEnd"]))
            assert int(r["used"])>int(r["delay"])
            assert int(r["complete"]) in (0,1)
            assert re.fullmatch(r"[0-9a-f]{64}",r["before"])
            stop=min(12,int(r["nextRaise"] or 12))
            if int(r["moves"]):
                assert mode in OPENING_MODES and 0<=int(r["firstStep"])<stop
            else:
                assert not r["firstStep"]
            if r["firstBite"]:
                assert 0<=int(r["firstBite"])<stop and r["firstBite"]==r["firstBite12"]
            for name in ("firstBite12","enemyHit12"):
                assert not r[name] or 0<=int(r[name])<12
    for name,derived in (("summary",summary(records,windows)),("pairs",pairs(records)),
                         ("matched",matched(windows)),("adverse",adverse(records,windows))):
        p=folder/(name+".csv")
        if build:
            write(p,derived)
        else:
            assert read(p)==[{k:str(v) for k,v in row.items()} for row in derived],name
    print("Checked",len(records),"sessions,",sum(map(len,records.values())),"battles,",
          sum(map(len,windows.values())),"recorded releases and all matched tables.")


def pack(scratch,out):
    out.mkdir(parents=True,exist_ok=True)
    servers,records,events=[],[],[]
    for key,g,mode in jobs():
        meta,cases,windows=json.loads((scratch/"verified"/(key+".json")).read_text("ascii"))
        assert meta==capture(key,g,mode,scratch/key)
        servers.append(meta)
        records.extend(cases)
        events.extend(windows)
    for name,rows in (("servers",servers),("cases",records),("releases",events)):
        write(out/(name+".csv"),rows)
    verify(out,True)
    seal(out)


if __name__=="__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--data",type=Path,default=HERE/"data")
    p.add_argument("--pack",type=Path)
    args=p.parse_args()
    if args.pack:
        pack(args.pack,args.data)
    verify(args.data)
