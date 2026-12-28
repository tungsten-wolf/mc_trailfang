"""Build the standalone synchronized replay. Only numeric actor tracks and fixed domain labels."""
import argparse
import base64
import csv
import gzip
import hashlib
import json
import math
from pathlib import Path

HERE = Path(__file__).resolve().parent
PACK = HERE / "replays.json.gz"
TEMPLATE = HERE / "viewer.template.html"
OUTPUT = HERE / "index.html"
VERSIONS = ("81", "82")
# First eight constrained scripts, first twelve pack scripts plus regressions, all independent 20 TPS scripts.
CAPTURES = {"view":(1708, 8), "rview":(207, 8), "safe":(12063, 8), "holdout":(32440, 36), "cross":(51234,12)}
REVIEWS = ("paired", "open")
FEATURES = ("combatState", "routeState", "entryMove", "entryAge", "biteAction", "biteAge",
            "targetGap", "targetSight", "targetHp", "targetImmune", "targetAim", "closingSpeed", "ownerGap")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def read(path):
    op = gzip.open if path.suffix == ".gz" else open
    with op(path,"rt",encoding="utf8",newline="") as f:
        yield from csv.DictReader(f)


def clean(value):
    if value == "":
        return None
    if value in ("true", "false"):
        return value == "true"
    try:
        v = float(value)
        return int(v) if v.is_integer() else v
    except ValueError:
        return value


def records():
    return {(r["job"],r["scene"],int(r["run"])):r for r in read(HERE/"per-run.csv.gz")}


def regressions(rows):
    result = {key:{} for key in (*REVIEWS,"cross")}
    for (job,scene,run), new in sorted(rows.items()):
        group = job[:-2]
        if group not in result or not job.endswith("82"):
            continue
        old = rows[group+"81",scene,run]
        if (any(int(new[k]) > int(old[k]) for k in ("w","p")) or
                group=="cross" and (int(old["clear"]) > int(new["clear"]) or float(new["longestWait"])>=20)):
            result[group].setdefault(scene,[]).append(run)
    return result


def series(folder, group, ver, checksums, review, *, all_runs=False):
    job = group + ver
    data = {}
    offset, n = CAPTURES.get(group, (0,0))
    tables = ("frames","hits") if group in REVIEWS else ("frames","decisions","hits")
    for table in tables:
        path = folder / job / (table + ".csv.gz")
        if checksums:
            expected = checksums[job][table+"SHA"]
            require(hashlib.sha256(path.read_bytes()).hexdigest() == expected, (job, table))
        for r in read(path):
            run = int(r["run"])
            if group in REVIEWS:
                if run not in review[group].get(r["scene"], ()):
                    continue
            elif not all_runs and not offset <= run < offset + n:
                if group!="cross" or run not in review[group].get(r["scene"], ()):
                    continue
            k = r["scene"],run
            entry = data.setdefault(k, {"a":{}, "d":{}, "h":[]})
            t = int(r["tick"])
            if table == "hits":
                # Actual hit positions are sampled separately from the pre-motion track.
                h = [clean(r[key]) for key in "serverTick from to damage hp x z y tx tz ty cause tick".split()]
                entry["h"].append(h)
                continue
            a = r["actor"]
            if table == "frames":
                frame = [clean(r[key]) for key in "x z y hp target readyIn immune ground leapAge".split()]
                track = entry["a"].setdefault(a, [])
            else:
                if not r["combatState"]:
                    require(ver=="81", (job, k, t, a, "missing decision"))
                    continue
                require(ver=="82", "legacy decision")
                frame = [clean(r[key]) for key in FEATURES]
                track = entry["d"].setdefault(a, [])
            require(t == len(track)+1, (job,k,t,a,len(track)))
            track.append(frame)
    return data


def build(folder):
    summary = HERE/"servers.csv"
    checksums = {r["job"]:r for r in read(summary)} if summary.is_file() else {}
    scenes = {}
    review = regressions(records())
    for group in (*CAPTURES, *REVIEWS):
        a, b = (series(folder,group,v,checksums,review) for v in VERSIONS)
        require(a.keys() == b.keys(), group)
        for key in sorted(a):
            scene, run = key
            scenes.setdefault(group+"-"+scene, []).append([run,a[key],b[key]])
    blob = json.dumps(scenes, separators=(",",":"), allow_nan=False)
    return gzip.compress(blob.encode("utf8"), mtime=0)


def verify(payload):
    scenes = json.loads(gzip.decompress(payload))
    runs = records()
    review = regressions(runs)
    require(len(scenes)==35+sum(len(review[k]) for k in REVIEWS),list(scenes))
    extra = 0
    count = 0
    for label, pairs in scenes.items():
        group, scene = label.split("-")
        offset, n = CAPTURES.get(group,(0,0))
        expected = review[group][scene] if group in REVIEWS else list(range(offset,offset+n))
        if group=="cross":
            expected = sorted(set(expected).union(review[group].get(scene, ())))
            extra += len(expected) - n
        require([p[0] for p in pairs]==expected, label)
        for run,a,b in pairs:
            count += 1
            require(a["a"].keys() == b["a"].keys() and not a["d"], (label, run))
            for name in a["a"]:
                aligned = a["a"][name][0][:3] == b["a"][name][0][:3]
                require(aligned or group == "open", (label, run, name,"start"))
            for ver, entry in zip(VERSIONS, (a,b)):
                frames = entry["a"]
                stop = len(frames["P"])
                require(stop == {"rview":240, "cross":321}.get(group,201), (label,run,stop))
                for name, track in frames.items():
                    if not name.startswith("W") or ver == "81" or group in REVIEWS:
                        continue
                    decisions = entry["d"][name]
                    require(len(track) == len(decisions), (label,run,name))
                    for i, (point, info) in enumerate(zip(track, decisions)):
                        target = frames.get(point[4])
                        if info[6] is not None and target and i<len(target):
                            require(abs(info[6]-math.dist(point[:3],target[i][:3])) < .0008,
                                    (label,run,name,i,"distance"))
                if runs:
                    r = runs[group+ver,scene,run]
                    bites = [h[0] for h in entry["h"] if h[1].startswith("W") and h[2].startswith("M")]
                    require(len(bites) == int(r["bites"]) and (not bites or bites[0]==int(r["bite"])), r)
                    for k in ("w","p"):
                        count_hits = sum(h[1].startswith("M") and h[2].startswith(k.upper()) for h in entry["h"])
                        require(count_hits == int(r[k]), (label,run,k))
    require(count==544 + extra + sum(len(ids) for key in REVIEWS for ids in review[key].values()), count)
    return count


def render(payload):
    path = HERE/"summary.csv"
    keep = ("job","scene","n","engaged","bite","w","p","clear","clearTick","wZero","ownerLoss","w170","n40","w40","crossWait","wait20","leaps","wSame","wEarly","closeCooling","p2","maxWait","b170","pBefore","assigned","order")
    rows = [{k:clean(r[k]) for k in keep} for r in read(path)] if path.exists() else []
    audit = HERE/"overlap-all.csv"
    summary = next(({k:clean(v) for k,v in r.items()} for r in read(audit) if r["scenario"]=="ALL"), None) if audit.is_file() else None
    template = TEMPLATE.read_text(encoding="utf8").replace("@@AUDIT@@", json.dumps(summary,separators=(",",":")))
    return template.replace("@@PACK@@",base64.b64encode(payload).decode("ascii")).replace(
            "@@SUMMARY@@",json.dumps(rows,separators=(",",":"),ensure_ascii=True))


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--collect",type=Path,metavar="JOBS")
    p.add_argument("--check",action="store_true")
    a=p.parse_args()
    if a.collect and a.check:
        p.error("choose one mode")
    payload=build(a.collect) if a.collect else PACK.read_bytes()
    count=verify(payload)
    if a.collect:
        PACK.write_bytes(payload)
    page=render(payload)
    if a.check:
        require(OUTPUT.read_text(encoding="utf8")==page,"stale viewer")
    else:
        OUTPUT.write_text(page,encoding="utf8",newline="\n")
    print(f"{count} pairs, {len(payload):,} compressed bytes, viewer OK")


if __name__=="__main__":
    main()
