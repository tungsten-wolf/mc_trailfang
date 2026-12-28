"""Check synchronized combat samples and optionally every detailed decision trace."""
import argparse
import csv
import gzip
import io
import json
import math
from collections import Counter
from pathlib import Path

from viewer import CAPTURES, FEATURES, PACK, read, require, series

HERE = Path(__file__).resolve().parent
NEAR = {"START", "PENDING", "WALK", "BRAKE", "SPACE", "ANGLE", "EVADE"}
SAFETY = {"RETREAT","ESCAPE","TRANSFER","DODGE","REFLEX","RETURN","SITTING","PAUSED","DIVE","HELD","KITE","RESTRICTED","INTERCEPT"}
COLUMNS = ("runs samples tracked safety entry pending withSafety currentWithSafety previousWithSafety "
           "previousToKite priorStateSafety attemptsNow counterWithRoute outOfReach blocked "
           "cooldownMissing duringEscape biteWithSafety").split()
CONFLICTS = ("currentWithSafety","priorStateSafety","outOfReach","blocked","cooldownMissing",
             "duringEscape","biteWithSafety")


def decisions(scene, run, entry):
    counts = Counter()
    counts["runs"] = 1
    actors = entry["a"]
    require(set(entry["d"]) == {key for key in actors if key.startswith("W")}, (scene,run,"wolves"))
    for wolf, samples in entry["d"].items():
        track = actors[wolf]
        previous = None
        for tick, (point, obs) in enumerate(zip(track, samples, strict=True), 1):
            debug = (scene, run, wolf, tick)
            frame = dict(zip(FEATURES, obs, strict=True))
            counts["samples"] += 1
            state = frame["combatState"]
            key = point[4]
            if state in SAFETY:
                counts["safety"] += 1
            target = actors.get(key, ())
            if tick <= len(target) and frame["targetGap"] is not None:
                enemy = target[tick-1]
                counts["tracked"] += 1
                require(abs(frame["targetGap"] - math.dist(point[:3],enemy[:3])) < .0008, (*debug, "target gap"))
                require(math.isclose(enemy[3], frame["targetHp"], abs_tol=.0007), (*debug, "target hp"))
                require(enemy[6] == frame["targetImmune"], (*debug, "target immune"))
                expected = {"P":"OWNER", wolf:"SELF","-":"NONE"}.get(enemy[4], "PACK" if enemy[4].startswith("W") else "OTHER")
                require(expected == frame["targetAim"], (*debug, "aim", frame["targetAim"], expected))
            if frame["ownerGap"] is not None:
                require(abs(frame["ownerGap"] - math.dist(point[:3],actors["P"][tick-1][:3])) < .0008,
                        (*debug, "owner distance"))
            for action, age in [("entryMove","entryAge"), ("biteAction","biteAge")]:
                require((frame[action] is None)==(frame[age] is None) and
                        frame[age] in (None,0,1,2), (*debug, "stale action"))
            # Preserve all apparent overlaps. Check the matching snapshot as well as the current one.
            # The guard script runs before the next goal step. The previous sample is not an action log.
            if frame["entryMove"] in NEAR and frame["entryAge"] in (0,1):
                counts["entry"] += 1
                counts["pending"] += int(frame["entryMove"]=="PENDING")
                counts["withSafety"] += int(state in SAFETY)
                if frame["entryAge"] == 0:
                    counts["currentWithSafety"] += int(state in SAFETY)
                else:
                    counts["previousWithSafety"] += int(state in SAFETY)
                    counts["previousToKite"] += int(state=="KITE" and previous in ("URGENT","ENGAGE"))
                    counts["priorStateSafety"] += int(previous in SAFETY)
            if frame["biteAction"] in ("ATTEMPT","TAKE") and frame["biteAge"] == 0:
                counts["attemptsNow"] += 1
                counts["counterWithRoute"] += int(state=="COUNTER" and frame["routeState"] in ("ROUTE","SEARCH","SHARED"))
                counts["outOfReach"] += int(frame["targetGap"] is None or frame["targetGap"] > 1.9005)
                counts["blocked"] += int(frame["targetSight"] is not True)
                counts["cooldownMissing"] += int(point[5] != 18)
                counts["duringEscape"] += int(state in ("RETREAT","ESCAPE"))
                counts["biteWithSafety"] += int(state in SAFETY)
            previous = state
    return counts


def replay_rows():
    records = json.loads(gzip.decompress(PACK.read_bytes()))
    for label, pairs in records.items():
        if not pairs[0][2]["d"]:
            continue
        for run, before, after in pairs:
            require(not before["d"], "invented legacy decisions")
            yield label, run, after


def trace_rows(folder):
    rows = {r["job"]:r for r in read(HERE/"servers.csv")}
    require({k[:-2] for k,r in rows.items() if k.endswith("82") and r["decisionsSHA"]} == set(CAPTURES), "trace jobs")
    for group in CAPTURES:
        data = series(folder, group, "82", rows, None, all_runs=True)
        require(len(data)==int(rows[group+"82"]["count"]), (group, "trace count"))
        for (scene, run), entry in data.items():
            yield group+"-"+scene, run, entry
        del data


def validate(total):
    require(total["entry"] and total["attemptsNow"] and total["pending"] and total["safety"], "missing states")
    require(total["withSafety"] == total["currentWithSafety"] + total["previousWithSafety"], "overlap total")
    require(total["previousToKite"] == total["previousWithSafety"], "review new transitions")
    for key in CONFLICTS:
        require(total[key]==0, (key,total[key]))


def audit(folder=None):
    per_scene = {}
    for label, run, entry in (replay_rows() if folder is None else trace_rows(folder)):
        per_scene.setdefault(label, Counter()).update(decisions(label,run,entry))
    total = Counter()
    out = io.StringIO()
    writer = csv.writer(out,lineterminator="\n")
    writer.writerow(["scenario",*COLUMNS])
    for label, stats in sorted(per_scene.items()):
        writer.writerow([label,*(stats[k] for k in COLUMNS)])
        total.update(stats)
    print(dict(total))
    writer.writerow(["ALL",*(total[k] for k in COLUMNS)])
    validate(total)
    return out.getvalue()


def check_full(path, view):
    rows = list(read(path))
    subset = list(csv.DictReader(io.StringIO(view)))
    require(len(rows)==len(subset) and rows[-1]["scenario"]=="ALL", path)
    for a,b in zip(rows,subset,strict=True):
        require(a["scenario"]==b["scenario"] and all(int(a[k])>=int(b[k]) for k in COLUMNS), a)
    total = Counter({key:sum(int(r[key]) for r in rows[:-1]) for key in COLUMNS})
    require(all(total[k]==int(rows[-1][k]) for k in COLUMNS) and total["runs"]==1132, path)
    validate(total)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--write", action="store_true")
    p.add_argument("--traces",type=Path,help="Also recheck full recordings against original CSV files.")
    args = p.parse_args()
    path = HERE/"overlap.csv"
    full = HERE/"overlap-all.csv"
    view = audit()
    outputs = {path:view}
    if args.traces:
        outputs[full] = audit(args.traces)
    for target, data in outputs.items():
        if args.write:
            target.write_text(data,encoding="utf8",newline="\n")
        else:
            require(target.read_text(encoding="utf8")==data, ("stale overlap table",target))
    if not args.write or args.traces:
        check_full(full,view)


if __name__ == "__main__":
    main()
