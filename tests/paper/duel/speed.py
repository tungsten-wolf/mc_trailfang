"""Export/verify only the numerical movement probes, never a Paper log."""
import argparse
from collections import defaultdict
import csv
import gzip
from itertools import pairwise
from math import hypot, isfinite
from pathlib import Path
from statistics import median

import run

ROOT = Path(__file__).resolve().parents[3]
TRACKS = ROOT / "tests/results/3.50.0/tracks"
PACE = "scene run tick wolf x y z factor attribute input path ground gap bites ports target".split()
SWIM = "scene run tick x y z dx dy dz water ground stroke attribute resistance hp".split()


def need(ok, message):
    if not ok:
        raise ValueError(message)


def export(folder, to, name):
    """Only DuelChecks with a fixed scene, number and boolean schema."""
    lines = (folder / "server.log").read_text(encoding="utf8").splitlines()
    matched = [l.split("DUELCHECK " + name + " ", 1)[1] for l in lines if "DUELCHECK " + name + " " in l]
    if name == "pace":
        target = {}
        for l in lines:
            if "DUELCHECK transfer " in l:
                trial, t, engaged, sitting = l.split("DUELCHECK transfer ")[1].split(",")
                target[trial,t] = engaged
        def append(s):
            scene, trial, t, *_ = s.split(",")
            return s + "," + (target[trial,t] if scene=="transfer" else "false")
        matched = [append(s) for s in matched]
    header = PACE if name == "pace" else SWIM
    data = "\n".join([",".join(header), *matched]) + "\n"
    # Validate before storing. This is not a log backup.
    parse(data, name)
    to.parent.mkdir(parents=True, exist_ok=True)
    to.write_bytes(gzip.compress(data.encode("ascii"), mtime=0))


def parse(data, name):
    pace = name == "pace"
    groups = defaultdict(list)
    read = csv.DictReader(data.splitlines())
    need(read.fieldnames == (PACE if pace else SWIM), "Wrong track schema")
    scenes = (run.PACE if pace else run.SWIM).split(",")
    for row in read:
        scene = row.pop("scene")
        need(scene in scenes, "Unexpected scene")
        for k,v in row.items():
            if k in ("water","ground","path","target"):
                need(v in ("true","false"), "Invalid flag")
                row[k] = v == "true"
            else:
                row[k] = float(v)
                need(isfinite(row[k]), "Non-finite track value")
        group = (scene, int(row.pop("run")), int(row.pop("wolf",0)))
        need(row["tick"]==len(groups[group]), "Duplicate or missing tick")
        groups[group].append(row)
    runs = defaultdict(set)
    for (s,i,w), rows in groups.items():
        need(len(rows)==(122 if pace else 121), "Truncated track")
        need(w in range(4 if pace and s in ("base4","rush4","learn4") else 1), "Unexpected wolf")
        runs[s].add(i)
    need(set(runs)==set(scenes) and len({len(ids) for ids in runs.values()})==1, "Unbalanced scenes")
    need(len(groups)==len(runs[scenes[0]])*(len(scenes)+(9 if pace else 0)), "Missing wolf")
    return groups


def read_tracks(folder, name):
    return parse(gzip.decompress((folder/(name+".csv.gz")).read_bytes()).decode("ascii"),name)


def rate(row, start, end, axis):
    return (row[end][axis]-row[start][axis])*20/(end-start)


def ground(folder, candidate):
    tracks = read_tracks(folder,"pace")
    speeds = defaultdict(list)
    for (scene, trial, wolf), r in tracks.items():
        wet = scene.startswith("water")
        need(not any(z["ports"] for z in r), "Teleport on track")
        native = scene.startswith("input") or scene in ("vanilla","water1.0")
        owner = scene in ("owner","waterOwner")
        transfer = scene=="transfer"
        start, end = (56,103) if wet else (16,110)
        if transfer:
            need(not any(x["target"] for x in r[:36]) and all(z["target"] for z in r[42:95]),
                 "Missing transition to combat")
            need(any(x["factor"]>1 for x in r[16:35]), "No initial catch-up")
            start = 42
        if owner:
            need(any(x["factor"]>1 for x in r[start:end]), "Owner lost catch-up")
        for a,b in pairwise(r):
            if candidate and not (owner or native) and b["tick"] >= (start if transfer else 3):
                need(b["factor"]<=1.000001 and b["input"]<=.300001 and b["attribute"]<=.300001,
                     f"Unexpected input in {scene} {trial}/{wolf} on {b['tick']}")
            if not start<=b["tick"]<=end or b["gap"]<(1.85 if wet else 2.5):
                continue
            if not wet and not (a["ground"] and b["ground"]):
                continue
            speeds[scene].append(20*hypot(b["x"]-a["x"],b["z"]-a["z"]))
    print(folder.name, "median horizontal blocks per 20 ticks")
    for scene in run.PACE.split(","):
        need(speeds[scene], "No movement samples in "+scene)
        print(f"  {scene:12} {median(speeds[scene]):6.3f} ({len(speeds[scene])} ticks)")
    if candidate:
        base = median(speeds["vanilla"])
        need(3.94<base<3.99, "Unexpected native wolf speed")
        for scene in ("input1.0","base1","rush1","learn1","base4","rush4","learn4","transfer"):
            need(abs(median(speeds[scene])-base)<.08, "Deviation from native on "+scene)
        need(abs(median(speeds["waterGuard"])-2)<.05, "Guard swim speed")
    return speeds

def water(folder, candidate):
    tracks = read_tracks(folder, "swim")
    rates = defaultdict(list)
    for (scene, trial, _), r in tracks.items():
        if scene=="player":
            rates[scene].append(rate(r,50,92,"x"))
            continue
        need(all(z["attribute"]<=.300001 and z["resistance"]==0 for z in r),
             "Unexpected movement or knockback resistance")
        if scene.endswith("Hit"):
            need(abs(r[34]["dz"]-.4)<.0001 and abs(r[34]["dy"]-.3975)<.0001, "Initial impulse")
            rates[scene].append(r[34]["dz"])
            # Distance following the impulse also depends on the water
            # friction and whether the wolf leaves the water briefly.
            dist = r[54]["z"] - r[34]["z"]
            need(dist>1, "Missing displacement after impact")
            rates[scene+"Distance"].append(dist)
        elif scene in ("steady","finOpen","wildOpen"):
            rates[scene].append(rate(r,48,98,"x"))
            if scene=="steady" and candidate:
                need(0<rate(r,0,3,"x")<1.5 and rate(r,10,20,"x")>1.8, "Acceleration lost")
        elif scene.endswith("Idle"):
            rates[scene].append(abs(r[-1]["x"]-r[0]["x"]))
        elif scene=="guardFlowUp":
            rates[scene].append(-rate(r,14,37,"x"))
        elif scene in ("guardFlow","wildFlow"):
            rates[scene].append(rate(r,44,76,"z"))
            rates[scene+"Drift"].append(abs(r[-1]["x"]-r[0]["x"]))
        elif scene=="beach":
            rates[scene].append(rate(r,84,110,"x"))
            rates["downstream"].append(rate(r,14,37,"x"))
            if candidate:
                need(all(not z["water"] and z["stroke"]==0 for z in r[80:]), "Stroke after leaving water")
        elif scene=="turn":
            rates[scene].append(-rate(r,78,104,"z"))
            need(0<rate(r,48,50,"x") and 0<-rate(r,48,50,"z")<-rate(r,80,100,"z"),
                 "Lost inertia on turn")
    print("  Water (Drift/Idle/Distance in blocks, Hit in blocks/tick, other values per 20 ticks)")
    for label, values in rates.items():
        print(f"  {label:16} {median(values):8.4f}")
    for label, aim in (("player",3.92),("wildOpen",.60),("finOpen",2.936)):
        need(all(abs(x-aim)<.02 for x in rates[label]), "Control changed in "+label)
    if candidate:
        for label in ("guardFlow","guardFlowUp","downstream","steady","turn"):
            need(all(abs(x-2)<.055 for x in rates[label]), "Swimming speed in "+label)
        for label in ("guardFlowIdle","guardFlowDrift"):
            need(max(rates[label])<.10, "Sideways drift in "+label)
        need(min(rates["wildFlowIdle"])>4, "No actual current")
        need(all(abs(x-3.965)<.04 for x in rates["beach"]), "Not back to walking speed")
    return rates


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--folder",type=Path,default=TRACKS)
    parser.add_argument("--export",nargs=4,type=Path,metavar=("OLD_PACE","OLD_SWIM","PACE","SWIM"))
    args=parser.parse_args()
    for i, version in enumerate(("3.49.8","3.50.0")):
        folder = args.folder/version
        if args.export:
            for j, name in enumerate(("pace","swim")):
                source = args.export[2*i+j]
                log = (source/"server.log").read_text(encoding="utf8")
                need("DUELCHECK version "+version+"\n" in log,"Wrong version in "+name)
                export(source,folder/(name+".csv.gz"),name)
        ground(folder, i==1)
        water(folder, i==1)


if __name__=="__main__":
    main()
