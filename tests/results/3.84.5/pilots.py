"""Recalculate the exploration tables. Never combine them with the final study."""
import csv
import gzip
import sys
from collections import defaultdict
from pathlib import Path

sys.path.insert(0,str(Path(__file__).resolve().parent.parent/"3.84.4"))
from collect import read, write
from verify import tag, seal
from trials import digest

SITES = ("flat","up","down")
CONDITIONS = {
    "single": (SITES, ("prior","sweep","stride","stridegaze"), 216),
    "escort": (SITES, ("stridegaze","reserve","ticket","steady","inside","trail"),96),
    "cross": (("up","down"), ("prior","sweep","stride","ticket","steady"),60),
    "plain": (("up","down"), ("stridegaze","ticket","steady"),120),
    "aim": (SITES, ("full","arc","guide"),384),
    "rearm": (SITES, ("plain","peel","slice"),384),
}
COUNT = ("ownerHits","wolfHits","ownerDeaths","wolfDeaths")
OPTIONAL = ("bites","kills","shake","windows","head","body","wolfTicks")
STATE = ("tick","before","actor","used","delay","pushEnd","damageEnd")


def summarize(sets,manifest):
    for experiment,(sites,names,n) in CONDITIONS.items():
        for grade in sites:
            ref = "stride" if experiment=="cross" else names[0]
            base=sets[experiment,grade,ref]
            sources=[manifest[experiment,grade,variant] for variant in names]
            for col in ("args","actors","starts","sourceBattles"):
                assert len({s[col] for s in sources}) == 1, (experiment,grade,col)
            for variant in names:
                index=sets[experiment,grade,variant]
                assert index.keys()==base.keys() and len(index)==n
                stats=dict(experiment=experiment,grade=grade,variant=variant,ref=ref,n=n)
                for col in COUNT+OPTIONAL:
                    stats[col]=sum(int(r[col]) for r in index.values()) if all(r[col]!="" for r in index.values()) else ""
                for col in COUNT:
                    for op,label in [(1,"More"),(-1,"Less")]:
                        stats[col+label]=sum((int(r[col])-int(base[k][col]))*op>0 for k,r in index.items())
                same=[k for k,r in index.items() if r["complete"]=="1" and base[k]["complete"]=="1"
                      and all(r[f]==base[k][f] for f in STATE)]
                stats["matched"]=len(same)
                for prefix,table in (("ref",base),("new",index)):
                    for f in ("firstBite","firstBite12","enemyHit12"):
                        stats[prefix+"_"+f]=sum(table[k][f]!="" for k in same)
                    for f in ("wolfHits30","ownerHits30","wolfDeaths","ownerDeaths","cleared"):
                        stats[prefix+"_"+f]=sum(int(table[k][f]) for k in same)
                stats["gained"]=sum(index[k]["firstBite"]!="" and base[k]["firstBite"]=="" for k in same)
                stats["missed"]=sum(index[k]["firstBite"]=="" and base[k]["firstBite"]!="" for k in same)
                yield stats


def audit(folder,create=False):
    if not create:
        files=("battles.csv.gz","comparisons.csv","sources.csv")
        assert (folder/"SHA256SUMS").read_text("ascii").splitlines()==[
            digest(folder/name)+"  "+name for name in files
        ]
    def key(r):return r["experiment"],r["grade"],r["variant"]
    files=read(folder/"sources.csv")
    meta={key(r):r for r in files}
    cases=defaultdict(dict)
    with gzip.open(folder/"battles.csv.gz","rt",encoding="ascii") as handle:
        for r in csv.DictReader(handle):
            rows=cases[key(r)]
            assert tag(r) not in rows
            rows[tag(r)]=r
    expect={(experiment,g,v) for experiment,(grades,variants,_) in CONDITIONS.items()
            for g in grades for v in variants}
    assert set(cases)==expect==set(meta) and len(files)==len(expect)
    table=folder/"comparisons.csv"
    expected=list(summarize(cases,meta))
    if create:
        write(table,expected)
        seal(folder)
    assert read(table)==[{k:str(v) for k,v in row.items()} for row in expected]
    print("Pilot records",sum(map(len,cases.values())),"in",len(files),"source sessions")


if __name__=="__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    audit(Path(__file__).resolve().parent/"pilots")
