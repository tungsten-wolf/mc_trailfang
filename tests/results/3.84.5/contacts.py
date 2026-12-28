"""Tie positive damage to the server tick, with an independent reach/cadence check."""
from collections import Counter, defaultdict
import csv
import gzip
import math
from collect import read, write
from trials import digest, jobs
from verify import seal, tag


def table(folder, name):
    with gzip.open(folder/(name+".csv.gz"), "rt", encoding="utf8", newline="") as f:
        yield from csv.DictReader(f)


def event_key(r):
    return (*tag(r), int(r["serverTick"]), r["attacker"], r["victim"])


def extract(job, raw, paired):
    contacts = {event_key(r):r for r in table(raw,"contacts") if float(r["finalDamage"])>0}
    weapons = {tag(r):r for r in table(raw,"weapons")}
    targets = Counter()
    latest, intervals, distances, trace = {}, [], [], []
    for hit in table(raw,"hits"):
        if float(hit["damage"]) <= 0:
            continue
        key = tag(hit)
        attacker, victim = hit["from"], hit["to"]
        time = int(hit["serverTick"])
        dx,dy,dz = (float(hit["t"+axis])-float(hit[axis]) for axis in "xyz")
        if attacker.startswith("W"):
            assert hit["cause"]=="ENTITY_ATTACK" and victim.startswith("M"), hit
            wolf = (*key,attacker)
            if wolf in latest:
                intervals.append(time-latest[wolf])
            latest[wolf]=time
            targets["carrier" if victim==weapons[key]["enemy"] else
                    "mount" if victim==weapons[key]["mount"] else "other"]+=1
            distances.append(math.hypot(dx,dy,dz))
        window = paired.get(key)
        if not window or (victim!="P" and not victim.startswith("W")) or attacker!=window["actor"]:
            continue
        start = int(window["tick"])
        if not start <= time < start+30:
            continue
        r = contacts.get((*key,time,attacker,victim),{})
        fields = "elapsed delay forward receiving relative factor base min projected back front lookY".split()
        if r:
            assert abs(float(r["finalDamage"])-float(hit["damage"]))<.0001
        trace.append(dict(job=job,scene=key[0],run=key[1],enemy=attacker,victim=victim,
                          serverTick=time,afterLower=time-start,hp=hit["hp"],damage=hit["damage"],
                          horizontal=round(math.hypot(dx,dz),5),height=round(dy,5),
                          **{f:round(float(r[f]),6) if f in r else "" for f in fields}))
    return dict(job=job,wolfStrikes=len(distances),carrier=targets["carrier"],mount=targets["mount"],
                other=targets["other"],maxRange=round(max(distances),6),
                beyond=sum(d>1.9002 for d in distances),pairs=len(intervals),shortest=min(intervals),
                early=sum(n<18 for n in intervals),hits=digest(raw/"hits.csv.gz"),
                contacts=digest(raw/"contacts.csv.gz")), trace


def check(folder, scratch=None):
    matches = defaultdict(dict)
    for r in read(folder/"openings.csv"):
        matches[r["group"]][tag(r)] = r
    if scratch is not None:
        rows, trace = [], []
        for job,group,mode in jobs():
            if mode in ("off","full"):
                row, hits = extract(job,scratch/job,matches[group.label])
                if mode=="full":
                    rows.append(row)
                trace.extend(hits)
        write(folder/"reach.csv",rows)
        write(folder/"contacts30.csv",trace)
        seal(folder)
    sources = {r["job"]:r for r in read(folder/"servers.csv")}
    totals = Counter()
    for r in read(folder/"cases.csv"):
        totals[r["job"]] += int(r["bites"])
    rows = read(folder/"reach.csv")
    assert {r["job"] for r in rows}=={job for job in sources if job.endswith("-full")}
    assert len(rows)==len({r["job"] for r in rows})
    for r in rows:
        assert r["hits"]==sources[r["job"]]["hits"]
        assert int(r["carrier"])==totals[r["job"]]
        assert int(r["wolfStrikes"])==sum(int(r[k]) for k in ("carrier","mount","other"))
        assert int(r["early"])==int(r["beyond"])==0
        assert float(r["maxRange"])<=1.9002 and int(r["shortest"])>=18
    observed = Counter()
    for hit in read(folder/"contacts30.csv"):
        group, mode = hit["job"].rsplit("-",1)
        assert mode in ("off","full")
        row = matches[group][tag(hit)]
        assert hit["enemy"]==row["actor"] and float(hit["damage"])>0
        assert 0 <= int(hit["serverTick"])-int(row["tick"]) == int(hit["afterLower"]) < 30
        who = "Owner" if hit["victim"]=="P" else "Wolf"
        observed[group,tag(hit),("on" if mode=="full" else "off")+who+"Hits30"]+=1
    for group,batch in matches.items():
        for key,row in batch.items():
            for name in ("onWolfHits30","offWolfHits30","onOwnerHits30","offOwnerHits30"):
                assert observed[group,key,name]==int(row[name])
    print("Reach and cadence",sum(int(r["wolfStrikes"]) for r in rows),
          "strikes,",sum(observed.values()),"contacts over 30 ticks")
