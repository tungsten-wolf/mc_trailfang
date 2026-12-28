"""Keep the timing pilots separate from the predeclared comparisons and their denominator."""
import argparse
import csv
import gzip
import io
import json
from pathlib import Path
from collect import read, write
from timing import MODES, GRADES, SCENES, args, HERE
from trials import digest, release
from verify import tag, seal

FIELDS = ("mode grade scene run layout ownerHits wolfHits ownerDeaths wolfDeaths cleared wolfDied "
          "actor tick used delay damageEnd pushEnd nextRaise seenUntil complete moves wolves firstStep "
          "firstBite firstBite12 enemyHit12 wolfHits30 ownerHits30 before").split()


def assemble(root, grades, destination):
    out=io.StringIO(newline="")
    store=csv.DictWriter(out,fieldnames=FIELDS,lineterminator="\n")
    store.writeheader()
    servers=[]
    for grade in grades:
        for mode in MODES:
            label=grade+"-"+mode
            job=root/label
            jar=(job/"jar.sha256").read_text().strip()
            path=(release("full") if mode=="full" else root/(("no-opening" if mode=="off" else mode)+"-"+jar[:16]+".jar"))
            assert digest(path)==jar
            records=json.loads((root/(label+".json")).read_text("ascii"))
            assert all(r["mode"]==mode and r["grade"]==grade for r in records)
            assert (job/"launch.txt").read_text().strip()==" ".join(args(grade))
            store.writerows(records)
            servers.append(dict(grade=grade,mode=mode,n=len(records),sha256=jar,options=" ".join(args(grade)),
                                trials=digest(job/"trials.csv"),frames=digest(job/"frames.csv.gz"),
                                hits=digest(job/"hits.csv.gz"),decisions=digest(job/"decisions.csv.gz")))
    destination.mkdir(parents=True,exist_ok=True)
    (destination/"timing.csv.gz").write_bytes(gzip.compress(out.getvalue().encode("ascii"),9,mtime=0))
    write(destination/"servers.csv",servers)


def equivalent(row):
    if row["complete"]!="1":
        return None
    return tuple(row[k] for k in ("tick","actor","before","used","damageEnd","pushEnd","delay"))


def summarize(rows,grades):
    for grade in grades:
        data={mode:{tag(r):r for r in rows if r["mode"]==mode and r["grade"]==grade}for mode in MODES}
        keys={(s,i) for s in SCENES.split(",")for i in range(262600,262696)}
        assert all(d.keys()==keys for d in data.values())
        assert all(len({d[k]["layout"] for d in data.values()})==1 for k in keys)
        subset=[k for k in keys if equivalent(data["full"][k]) is not None]
        common=[k for k in subset if len({equivalent(d[k])for d in data.values()})==1]
        for mode,group in data.items():
            matched=[k for k in subset if equivalent(data["full"][k])==equivalent(group[k])]
            out=dict(grade=grade,mode=mode,n=len(keys))
            for field in ("ownerHits","wolfHits","ownerDeaths","wolfDeaths","cleared"):
                out[field]=sum(int(r[field])for r in group.values())
            for scope,eligible in (("sameAll",common),("vsFull",matched)):
                out[scope]=len(eligible)
                for prefix,b in (("A",data["full"]),("B",group)):
                    selected=[b[k] for k in eligible]
                    start=scope+prefix
                    out[start+"Steps"]=sum(int(r["moves"])>0 for r in selected)
                    for col,desc in (("firstBite","Before"),("firstBite12","Twelve"),("enemyHit12","Punished")):
                        out[start+desc]=sum(r[col]!="" for r in selected)
                    for col in ("wolfHits30","ownerHits30","ownerHits","wolfHits","ownerDeaths","wolfDeaths","cleared"):
                        out[start+col[0].upper()+col[1:]]=sum(int(r[col])for r in selected)
                out[scope+"Added"]=sum(data["full"][k]["firstBite"]=="" and group[k]["firstBite"]!="" for k in eligible)
                out[scope+"Missed"]=sum(data["full"][k]["firstBite"]!="" and group[k]["firstBite"]=="" for k in eligible)
            yield out


def check(destination,grades,build=False):
    if not build:
        lines=(destination/"SHA256SUMS").read_text("ascii").splitlines()
        assert {s[66:]:s[:64]for s in lines}=={k:digest(destination/k)for k in
            ("timing.csv.gz","summary.csv","servers.csv")}
    servers=read(destination/"servers.csv")
    assert len(servers)==len(grades)*len(MODES)
    assert {(r["grade"],r["mode"])for r in servers}=={(g,m)for g in grades for m in MODES}
    assert len({r["sha256"]for r in servers})==len(MODES)
    for r in servers:
        assert r["n"]=="384" and r["options"]==" ".join(args(r["grade"]))
        if r["mode"]=="full":
            assert digest(release("full"))==r["sha256"]
    with gzip.open(destination/"timing.csv.gz","rt",encoding="ascii")as source:
        rows=list(csv.DictReader(source))
    assert len(rows)==len(servers)*384
    assert all(not r["moves"] or int(r["moves"])==0 for r in rows if r["mode"]=="off")
    for r in rows:
        if r["tick"]:
            assert int(r["used"])+3>=int(r["damageEnd"]) and len(r["before"])==64
            assert not r["firstStep"] or 0<=int(r["firstStep"])<min(12,int(r["nextRaise"] or 12))
    result=list(summarize(rows,grades))
    if build:
        write(destination/"summary.csv", result)
        seal(destination)
    assert read(destination/"summary.csv")==[{k:str(v)for k,v in r.items()}for r in result]
    print("Verified",len(servers),"independent timing pilots,",len(rows),"battles.")
    for r in result:
        print(r["grade"],r["mode"],"all",*(r[k]for k in "ownerHits wolfHits ownerDeaths wolfDeaths cleared".split()),
              "common",r["sameAll"],*(r["sameAllB"+k]for k in "Steps Before Twelve WolfHits30".split()),
              "vs shipping",r["vsFull"],*(r["vsFull"+c+k]for k in "Before Twelve WolfHits30 WolfDeaths".split()for c in "AB"))


if __name__=="__main__":
    if not __debug__:
        raise RuntimeError("Enable assertions")
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pack",type=Path)
    parser.add_argument("--destination",type=Path,default=HERE/"timing")
    parser.add_argument("--grades",nargs="+",default=GRADES,choices=GRADES)
    options=parser.parse_args()
    if options.pack:
        assemble(options.pack,options.grades,options.destination)
    check(options.destination,options.grades,bool(options.pack))
