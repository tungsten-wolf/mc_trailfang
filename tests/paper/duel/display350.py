"""Build the standalone 3.50.0 report from verified, aggregate-only results."""
import argparse
import contextlib
import io
import json
from pathlib import Path
from statistics import median

import speed
import verify350 as audit

HERE = Path(__file__).resolve().parent
DATA = audit.DATA
OUTPUT = DATA / "report.html"

TERRAIN = ("exit earlyEscape join reengage assist turn wait direct sweep chain alone exposed "
           "overlap crowd idle trapped early later falls")
FLAT = "bites direct sweeps chain firstBite uncovered covered exposed crowd rear locked"


def sections(pairs, keys, terrain=False):
    data = {}
    modes = {m for m,n in pairs}
    sizes = {n for m,n in pairs}
    for level in (audit.FIELDS if terrain else ("flat",)):
        for mode in sorted(modes | {"both"}):
            if len(modes)==1 and mode!="both":
                continue
            for count in sorted(sizes | {0}):
                block = [(a,b) for (m,n),ps in pairs.items()
                         if (not count or n==count) and (mode=="both" or m==mode)
                         for a,b in ps if not terrain or a["field"]==level]
                result = audit.summarize(block,keys)
                if len(block)<2:
                    raise ValueError("Insufficient sample")
                if not terrain and count and mode!="both":
                    result["passes3498"] = audit.paired.passed(mode,block)
                data[f"{level}/{mode}/{count}"] = result
    return data


def distance_tracks():
    """Horizontal distance along four still-water lanes, measured from rest."""
    tracks = speed.read_tracks(DATA/"tracks/3.50.0","swim")
    curves = {}
    for label in ("wildOpen","steady","finOpen","player"):
        group = [rows for (scene,_,_),rows in tracks.items() if scene==label]
        speed.need(len(group)==4, "Incomplete starting track")
        steps = [round(median(r[t]["x"]-r[0]["x"] for r in group),4) for t in range(121)]
        speed.need(steps[0]==0 and steps[-1]<=24 and steps==sorted(steps),"Unexpected turn on track")
        curves[label] = steps
    return curves


def stair_trials():
    """Separate bites while fired on from rounds with a bite after the turn."""
    archives = [audit.read_csv(DATA/"checks"/f"archer-{v}.csv") for v in ("3.49.8","3.50.0")]
    report = {}
    for size, suffix in ((1,""),(4,"4")):
        for first, name in ((0,None),(14,"archer"),(22,"archermid"),(30,"archerslow")):
            count = 90 if name is None else 30
            result = {"count":count,"resume":[],"arrows":[],"bites":[],"falls":[],"bottom":[]}
            for rows in archives:
                sample = [r for r in rows if r["scene"].endswith("4")==bool(suffix)
                          and (name is None or r["scene"]==name+suffix)]
                speed.need(len(sample)==count, "Incomplete archer trial")
                result["resume"].append(sum(r["firstAfterTurn"]>=0 for r in sample))
                for k in ("arrows","bites","falls","bottom"):
                    result[k].append(sum(r[k] for r in sample))
            report[f"{size}/{first}"] = result
    return report


def render():
    study = json.loads((DATA/"study.json").read_text(encoding="utf8"))
    seen = set()
    with contextlib.redirect_stdout(io.StringIO()):
        audit.binaries(study,audit.refit(study,seen))
        motion = {}
        for version in ("3.49.8","3.50.0"):
            root = DATA/"tracks"/version
            values = speed.ground(root,version=="3.50.0")
            values.update(speed.water(root,version=="3.50.0"))
            motion[version] = {k:round(median(samples),5) for k,samples in values.items()}
    terrain,_ = audit.paired_runs(study,seen,"terrain")
    raw,ref = audit.paired_runs(study,seen,"flat")
    rival,_ = audit.paired_runs(study,seen,"hunter")
    content = {"speed":motion, "distances":distance_tracks(), "stairs":stair_trials(), "terrain":sections(terrain,TERRAIN,True),
               "charge":sections(raw,FLAT), "formation":sections(ref,FLAT),
               "opponent":sections(rival,FLAT),
               "training":sum(batch["size"] for rows in study["training"].values() for batch in rows)}
    template = (HERE/"display350.template.html").read_text(encoding="utf8")
    marker = "/*DATA*/"
    speed.need(template.count(marker)==1,"Invalid report template")
    encoded = json.dumps(content, allow_nan=False, separators=(",",":")).replace("<", "\\u003c")
    return template.replace(marker,encoded)


if __name__=="__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    text = render()
    if args.check:
        speed.need(OUTPUT.read_text(encoding="utf8")==text,"Report needs updating")
    else:
        OUTPUT.write_text(text,encoding="utf8",newline="\n")
    print("Verified" if args.check else "Created",OUTPUT.name)
