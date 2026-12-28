"""Repeatability of the same armored encounters in a second set of empty worlds."""
from collections import defaultdict
import csv
import gzip
import io
import json
from collect import capture, read, write
from evidence import comparable
from trials import digest, jobs
from verify import first, groupby, seal, tag, victims


MODES = ("off","full")


def selected():
    for key,group,mode in jobs():
        if mode in MODES and group.label.endswith(("-fresh","-long")):
            yield key,group,mode


def unpack(file):
    with gzip.open(file, "rt", encoding="ascii", newline="") as source:
        return list(csv.DictReader(source))


def save(file, rows):
    buf=io.StringIO(newline="")
    w=csv.DictWriter(buf,fieldnames=rows[0].keys(),lineterminator="\n")
    w.writeheader()
    w.writerows(rows)
    file.write_bytes(gzip.compress(buf.getvalue().encode("ascii"),mtime=0))


def pack(scratch,folder):
    folder.mkdir(parents=True,exist_ok=True)
    manifests,records,events=[],[],[]
    for key,g,mode in selected():
        manifest,rows,windows=json.loads((scratch/"verified"/(key+".json")).read_text("ascii"))
        assert manifest==capture(key,g,mode,scratch/key)
        manifests.append(manifest)
        records.extend(rows)
        events.extend(windows)
    write(folder/"servers.csv",manifests)
    save(folder/"cases.csv.gz",records)
    save(folder/"releases.csv.gz",events)


def matched(x,y):
    return comparable(x,y) and x["complete"]==y["complete"]=="1"


def indices(rows):
    return {name:{tag(r):r for r in events} for name,events in groupby(rows,lambda r:r["job"]).items()}


def pair_stats(group,mob,cohort,round_id,keys,events,battles):
    off,on=events
    a,b=battles
    row=dict(group=group,mob=mob or "ALL",cohort=cohort,trial=round_id,n=len(keys),
             steps=sum(int(on[k]["moves"])>0 for k in keys))
    for label,windows,cases in (("off",off,a),("on",on,b)):
        for name in ("firstBite","firstBite12","enemyHit12"):
            row[label+"_"+name]=sum(windows[k][name]!="" for k in keys)
        for name in ("ownerHits30","wolfHits30"):
            row[label+"_"+name]=sum(int(windows[k][name]) for k in keys)
        for name in ("ownerHits","wolfHits","ownerDeaths","wolfDeaths","cleared"):
            row[label+"_"+name]=sum(int(cases[k][name]) for k in keys)
    for name in ("ownerHits","ownerDeaths"):
        row[name+"More"]=sum(int(a[k][name])<int(b[k][name]) for k in keys)
        row[name+"Less"]=sum(int(a[k][name])>int(b[k][name]) for k in keys)
    row["newWolves"]=sum(len(victims(b[k])-victims(a[k])) for k in keys)
    row["savedWolves"]=sum(len(victims(a[k])-victims(b[k])) for k in keys)
    return row


def derive(folder,primary):
    source={r["job"]:r for r in read(primary/"servers.csv")}
    files=read(folder/"servers.csv")
    repeated={r["job"]:r for r in files}
    assert len(repeated)==len(files)==12 and set(repeated)=={key for key,_,_ in selected()}
    for job in repeated:
        for key in ("version","sha256","paper","java","trials","args","target"):
            assert repeated[job][key]==source[job][key],(job,key)
    A=indices(read(primary/"cases.csv"))
    repeated_rows=unpack(folder/"cases.csv.gz")
    assert len(repeated_rows)==sum(int(job["trials"]) for job in files)==5760
    B=indices(repeated_rows)
    assert B.keys()==repeated.keys()
    for job,cases in B.items():
        assert cases.keys()==A[job].keys()
        for k,c in cases.items():
            assert all(c[f]==A[job][k][f] for f in ("layout","actors","armor","y"))
            assert int(c["unsafe"])==0
    def releases(rows):
        return {n:first(batch) for n,batch in groupby(rows,lambda r:r["job"]).items()}
    E,F=releases(read(primary/"releases.csv")),releases(unpack(folder/"releases.csv.gz"))
    assert F.keys()==B.keys()
    totals,individual=[],[]
    for group in sorted({job.rsplit("-",1)[0] for job in B}):
        base=A[group+"-base"]
        def pair(table):
            return tuple(table[group+"-"+m] for m in MODES)
        logs=pair(E),pair(F)
        battles=pair(A),pair(B)
        strict=[{k for k in base if matched(o.get(k),n.get(k))} for o,n in logs]
        together={k for k in strict[0]&strict[1] if matched(logs[0][0][k],logs[1][0][k])}
        for i in range(2):
            for cohort,subset in (("within",strict[i]),("shared",together)):
                for mob in ("","PIG","RIDER"):
                    keys=sorted(k for k in subset if k[0].startswith(mob))
                    totals.append(pair_stats(group,mob,cohort,i+1,keys,logs[i],battles[i]))
        for k in sorted(base):
            row=dict(group=group,scene=k[0],run=k[1],firstMatch=int(k in strict[0]),
                     secondMatch=int(k in strict[1]),shared=int(k in together),
                     baseOwnerHits=base[k]["ownerHits"],baseOwnerDeath=base[k]["ownerDiedAt"],
                     baseLoss=base[k]["wolvesLost"])
            for i,(a,b) in enumerate(battles,1):
                p="run"+str(i)
                w=logs[i-1][1].get(k)
                start=int(w["tick"])+int(w["firstStep"]) if w and w["firstStep"]!="" else ""
                new=victims(b[k])-victims(a[k])
                row.update({p+"OwnerHits":b[k]["ownerHits"],p+"OwnerDeath":b[k]["ownerDiedAt"],
                            p+"Loss":b[k]["wolvesLost"],p+"FirstStep":start,
                            p+"VsBase":"|".join(sorted(victims(b[k])-victims(base[k]))),
                            p+"OffOwnerHits":a[k]["ownerHits"],p+"OffOwnerDeath":a[k]["ownerDiedAt"],
                            p+"OffLoss":a[k]["wolvesLost"],p+"VsOff":"|".join(sorted(new))})
            individual.append(row)
    return totals,individual


def check(primary,folder,scratch=None):
    if scratch is not None:
        pack(scratch,folder)
    else:
        files=("cases.csv.gz","outcomes.csv","releases.csv.gz","servers.csv","summary.csv")
        assert (folder/"SHA256SUMS").read_text("ascii").splitlines()==[
            digest(folder/name)+"  "+name for name in files]
    summary,checks=derive(folder,primary)
    for name,expected in (("summary",summary),("outcomes",checks)):
        path=folder/(name+".csv")
        if scratch is not None:
            write(path,expected)
        assert read(path)==[{k:str(v) for k,v in row.items()} for row in expected]
    if scratch is not None:
        seal(folder)
    print("Independent repeats",len(checks),"pairs,",sum(r["shared"] for r in checks),
          "first releases matching in all four runs")
