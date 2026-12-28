"""Measure visible movement using all 324 paired 20 TPS replays. No estimator of vanilla speed."""
import argparse
import csv
import gzip
import io
import json
import math
from collections import Counter, defaultdict
from pathlib import Path
from statistics import median

from viewer import PACK, VERSIONS, read, require

HERE = Path(__file__).resolve().parent
OUTPUT = HERE/"motion.csv"
COS120 = -.5


def observe(v):
    count = Counter(n=1)
    samples = defaultdict(list)
    actors = v["a"]
    require(set(actors)=={"P","W","M1"}, "single wolf and husk expected")
    bites = [h[0] for h in v["h"] if h[1]=="W" and h[2]=="M1"]
    harm = {h[0] for h in v["h"] if h[2]=="W"}
    require(bites, "unobserved first bite")
    # Exclude the tick containing the first damage involving the wolf. Movement after a bite also
    # includes collisions, knockback, deceleration and returning to the owner.
    first = min(bites[0], min(harm,default=bites[0]))
    previous, heading = None, None
    for t,wolf in enumerate(actors["W"],1):
        count["leaps"] += int(wolf[8]==1)
        if previous:
            dx,dz = wolf[0]-previous[0],wolf[1]-previous[1]
            d = math.hypot(dx,dz)
            samples["step"].append(d)
            count["over1"] += int(d>1)
            if t<first:
                samples["before"].append(d)
            # Ignore recoil and tiny movements where direction is ill-defined.
            active = (wolf[4]=="M1" and previous[4]=="M1" and previous[7] and wolf[7]
                      and d>=.08 and not any(t-12<=h<=t for h in harm))
            direction = (dx/d,dz/d) if active else None
            if direction and heading:
                count["turns"] += 1
                count["abrupt"] += int(sum(a*b for a,b in zip(direction,heading))<COS120)
            heading = direction
        previous = wolf
        if t<=len(actors["M1"]):
            mob = actors["M1"][t-1]
            gap = math.dist(wolf[:3],mob[:3])
            if wolf[5] > 0:
                count["cooling"] += 1
                count["near"] += int(sum((wolf[k]-mob[k])**2 for k in range(3)) <= 1.9**2)
            if t == bites[0]+6 and mob[3] > 0:
                samples["gap6"].append(gap)
    return count, samples


def aggregate(groups):
    counts = Counter()
    values = defaultdict(list)
    for c,v in groups:
        counts.update(c)
        for key,data in v.items():
            values[key].extend(data)
    samples = sorted(values["before"])
    def num(x):
        return round(x,4)
    return dict(n=counts["n"],leaps=counts["leaps"],preSteps=len(samples),
                preStep95=num(samples[math.ceil(len(samples)*.95)-1]),preMax=num(max(samples)),
                allMax=num(max(values["step"])),over1=counts["over1"],
                cleanTurns=counts["turns"],abrupt=counts["abrupt"],
                gap6N=len(values["gap6"]),gap6=num(median(values["gap6"])) if values["gap6"] else "",
                cooling=counts["cooling"],near=counts["near"])


def audit():
    checks={(r["job"],r["scene"]):r for r in read(HERE/"summary.csv")}
    data=json.loads(gzip.decompress(PACK.read_bytes()))
    rows=[]
    for j, version in enumerate(VERSIONS,1):
        job="holdout"+version
        groups=defaultdict(list)
        for label, runs in data.items():
            if not label.startswith("holdout-"):
                continue
            for run in runs:
                result=observe(run[j])
                groups["ALL"].append(result)
                groups[label.split("-")[1]].append(result)
        require(len(groups["ALL"])==324 and len(groups)==10, job)
        for scene, series in groups.items():
            entry=dict(job=job,scene=scene,**aggregate(series))
            ref=checks[job,scene]
            require(entry["n"]==int(ref["n"]) and entry["leaps"]==float(ref["leaps"])
                    and entry["near"]==float(ref["closeCooling"]), (entry,ref))
            if scene=="ALL":
                print(entry)
            rows.append(entry)
    out=io.StringIO()
    writer=csv.DictWriter(out,fieldnames=list(rows[0]),lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)
    return out.getvalue()


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--write",action="store_true")
    data=audit()
    if p.parse_args().write:
        OUTPUT.write_text(data,encoding="utf8",newline="\n")
    else:
        require(OUTPUT.read_text(encoding="utf8")==data,"stale movement table")
