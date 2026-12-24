"""Re-fit the frozen policies and audit the paired Paper 26.4 simulations offline."""
from collections import Counter
import csv
import hashlib
import json
from pathlib import Path
import re
import statistics as stats
import zipfile

import archer_floor
import fit
import paired
import run
import release
import speed
import support

ROOT = Path(__file__).resolve().parents[3]
DATA = ROOT / "tests/results/3.50.0"
LEARN = ("hunter","formation","partners","cover","recovery")
FIELDS = ("rim","cut","flow","pond","split","bend")
need = speed.need


def check_seeds(seen, run):
    a, n = run["begin"], run["size"]
    ids = range(a, a+n)
    need(0<=a<a+n<=1_000_000 and run.get("stride",1)==1, "Bad seed range")
    need(not seen.intersection(ids), f"Reusing a training, development or test seed at {a}")
    seen.update(ids)
    return ids


def read_csv(path):
    with path.open(encoding="ascii",newline="") as src:
        return [{k:(v if k in ("scene","field","arm") else int(v)) for k,v in r.items()}
                for r in csv.DictReader(src)]


def refit(study, seen):
    models = study["models"]
    need(set(study["training"])==set(LEARN), "Missing matrix or training run")
    need(set(models)==set(LEARN)|{"legacy"}, "Wrong set of frozen models")
    need(study["formation"]==["formation","partners","legacy"] and
         study["active"]==[0,1,3,4,5], "Wrong deployment selection")
    need(release.constant("RushFormation")==models["legacy"], "Wrong previous formation")
    choices = 0
    for name in LEARN:
        matrix = json.loads((DATA/"matrices"/(name+".json")).read_text(encoding="ascii"))
        role = "hunter" if name=="hunter" else "rally" if name=="recovery" else "squad"
        need(matrix["role"]==role and not matrix.get("opening"), "Wrong model type")
        need(fit.fit(matrix,16 if role=="rally" else 24,32)==models[name], "Fit changed in "+name)
        choices += sum(r[0] for r in matrix["rows"])
        trials = trajectories = 0
        seen_arms = Counter()
        for run in study["training"][name]:
            n = run["wolves"]
            need(run["size"]==(1152 if role=="rally" else 1440), "Incomplete training run")
            check_seeds(seen,run)
            rival = run.get("rival")
            need(rival in (None,models["hunter"]), "Unknown rival")
            need(1<=n<=4 and (n>1 or role=="rally"), "Invalid pack")
            need(bool(run.get("cover"))==(name=="cover") and
                 run.get("partners")==(models["formation"] if name=="partners" else None),
                 "Wrong cooperation variant")
            need(run.get("opponent")==("learned" if role=="hunter" else None) and
                 bool(run["train"])==(role!="hunter"), "Wrong training side")
            need((run["base"]==run["probe"])==(role=="hunter"), "Unexpected exploration build")
            trials += run["size"]
            trajectories += run["size"] * (n if name in ("recovery","formation","cover") else 1)
            seen_arms[n,bool(rival)] += 1
        expected = Counter((n,h) for n in range(1 if role=="rally" else 2,5)
                           for h in ([False] if role=="hunter" else [False,True]))
        need(expected==seen_arms and 0<matrix["episodes"]<=trajectories, "Training coverage: "+name)
        print(f'{name:12} {trials:5} trials {matrix["episodes"]:5} trajectories',
              sum(r[0] for r in matrix["rows"]), "choices")
    need(len(seen)==39456 and choices==1459324, "Training set changed")
    need(study.get("trainingInputFlags")==[dict(field="bend",n=36,seed=410964,wolfCount=4)]
         and 410964 in seen, "Missing training movement observation")
    print(len(seen), "unique training encounters")
    for r in study["dev"].values():
        check_seeds(seen, {"begin":r["begin"], "size":r["endExclusive"]-r["begin"]})
    group = [models[name] for name in study["formation"]]
    need(len(group)==3, "Missing pack size")
    chosen = "".join(tab[i*32:i*32+32] for i,tab in enumerate(group))
    chosen += "".join(tab[96+i*8:104+i*8] for i,tab in enumerate(group))
    source = release.constant("RushFormation")  # verified above against the archived 3.49.8
    need(len(source)==120, "Unexpected legacy table length")
    java = (ROOT/"src/main/java/dev/trailfang/RushFormation.java").read_text(encoding="utf8")
    current = re.search(r"private static final String TABLE\s*=([^;]+);",java)
    need(current and chosen=="".join(re.findall(r'"([0-7]+)"',current.group(1))), "Wrong live pack table")
    active = set(study["active"])
    need(active and active<=set(range(6)), "Bad recovery phases")
    table = "".join(models["recovery"][8*i:8*i+8] if i in active else "00000000" for i in range(6))
    need(table==release.constant("Rally"), "Wrong escape table")
    return {"RushFormation":chosen, "Rally":table}


def binaries(study, tables):
    jar = ROOT/"releases/TrailFang-3.50.0.jar"
    lab = ROOT/"tools/duel/plugins/GuardLab-1.11.0.jar"
    for f in (jar,lab):
        need(hashlib.sha256(f.read_bytes()).hexdigest()==study[f.name], "Binary mismatch: "+f.name)
    with zipfile.ZipFile(jar) as z:
        for name in ("RushFormation","Rally","RushPolicy","RushCounter"):
            data = z.read(f"dev/trailfang/{name}.class")
            key = tables[name] if name in tables else release.constant(name)
            need(key.encode("ascii") in data and b"experiment" not in data, "Wrong compiled "+name)
        need(not any(n.startswith("probe/") for n in z.namelist()), "Training probe in release")


def check_eval(record,study,learned,n):
    need(record["wolves"]==n and record.get("rival")==
         (study["models"]["hunter"] if learned else None), "Test actor mismatch")
    need(record["base"]==study["TrailFang-3.50.0.jar"] and not record["train"]
         and record.get("stride",1)==1 and not any(record.get(k) for k in (
             "raw","trace","solo","opponent","wolf","partners","cover","combo","counter")),
         "Wrong evaluation mode")


def terrain(rows, run):
    ab = []
    need(len(rows)==2*run["size"] and run["size"]%144==0, "Expected paired arenas")
    for j in range(0,len(rows),2):
        a,b = rows[j:j+2]
        need((a["arm"],b["arm"])==("off","learn"), "Unexpected recovery comparison")
        need(a["release"]==b["release"] and 90<=a["release"]<=120, "Mismatched turn")
        seed = run["begin"]+j//2
        for r in (a,b):
            n = r["wolves"]
            need(r["scene"]=="new"+str(seed) and r["seed"]==seed and n==run["wolves"]
                 and r["field"]==FIELDS[seed//24%6], "Mismatched layout")
            ticks = 462 if r["field"]=="flow" else 286
            need(all(0<=r[k] for k in ("crowd","overlap","direct","sweep","early","later",
                     "exposed","alone","soloExposure","idle","trapped","overspeed")) and
                 r["overspeed"]<=n*(ticks-2) and r["idle"]<=ticks and r["trapped"]<=ticks,
                 "Invalid tick count")
            need(r["ports"]==0 and 0<=r["falls"]<=n and 0<=r["chain"]<=r["direct"]
                 and r["soloExposure"]<=r["alone"]<=r["exposed"] and r["overlap"]<=r["crowd"]
                 and 0<=r["focus"]<=r["direct"]+r["sweep"], "Invalid combat events")
            for k in ("exit","join","turn","firstBite","reengage","assist"):
                need(-1<=r[k]<ticks, "Out-of-range timestamp")
            need((r["later"]>0)==(r["turn"]>=0) and r["turn"]<ticks-r["release"],
                 "Invalid response after turn")
            need(r["earlyEscape"]==int(0<=r["exit"]<r["release"]), "Wrong early exit")
            need((r["early"]+r["later"]>0)==(r["firstBite"]>=0 or r["assist"]>=0),
                 "Unaccounted bite")
            if n==1:
                need(r["join"]==r["assist"]==r["reengage"]==-1, "Solo was given assistance")
            if r["join"]>=0 and r["field"] in FIELDS[:4]:
                need(0<=r["exit"]<r["join"], "Joined before leaving")
            if r["reengage"]>=0:
                need(r["join"]>=0 and 0<=r["firstBite"]<=r["join"]+r["reengage"]<ticks, "Bad return bite")
        ab.append((a,b))
    return ab



def flat(rows, pairs, run, mode):
    """The third arm uses only the 3.49.8 formation in the new physics."""
    need(len(rows)==len(pairs)==run["size"], "Incomplete formation comparison")
    out = []
    arm = "new" if mode=="rival" else "qai"
    for i,(r,(baseline,learned)) in enumerate(zip(rows,pairs)):
        seed = run["begin"]+i
        need(r.pop("scene")==arm+str(seed) and r.keys()==learned.keys()
             and all(r[k]==learned[k] for k in (*paired.SAME,"wolves")), "Different starting conditions")
        need(0<=r["bites"] and (r["bites"]>0)==(0<=r["firstBite"]<190)
             and 0<=r["locked"]<=r["rear"]<=r["close"]<=188*r["wolves"]
             and 0<=r["chain"]<=r["direct"]<=r["swings"], "Bad reference events")
        support.validate_row(r)
        need(r["speedTicks"]==r["wolves"]*188 and not r["speedFlags"], "Reference movement changed")
        need(all(x["falls"]==x["ports"]==0 for x in (baseline,r,learned)), "Unsafe arena result")
        out.append((r,learned))
    return out


def paired_runs(study, seen, area):
    pairs, prior = {}, {}
    start = 1 if area=="terrain" else 2
    modes = ("random",) if area=="hunter" else ("script","rival")
    begin,size = {"terrain":(800064,576), "flat":(820008,504), "hunter":(840168,504)}[area]
    need(set(study[area])=={f"{m}-{n}" for m in modes for n in range(start,5)},
         "Missing or repeated batch in "+area)
    for mode in modes:
        for n in range(start,5):
            stem = f"{mode}-{n}"
            group = study[area][stem]
            run = group["release"]
            check_eval(run,study,mode!="script",n)
            need((run["begin"],run["size"])==(begin+size*len(pairs),size), "Wrong holdout in "+stem)
            ids = check_seeds(seen,run)
            need(run["base"]==run["probe"] and not run.get("squad")
                 and not run.get("candidate") and not run.get("table")
                 and not run.get("opponent") and not run.get("solo")
                 and run.get("control")==("random" if mode=="random" else None),
                 "Expected unmodified release results")
            path = DATA/area/(stem+".csv")
            if area=="terrain":
                other = group["off"]
                check_eval(other,study,mode!="script",n)
                need(other["probe"]!=run["base"] and other["table"]=="0"*48,
                     "Unexpected recovery control")
                pairs[mode,n] = terrain(read_csv(path),run)
            else:
                observed, ps = support.validate(path)
                need(mode==observed and [a["seed"] for a,b in ps]==list(ids)
                     and all(a["wolves"]==n for a,b in ps), "Mismatched pack test")
                need(all(not (r["falls"] or r["ports"]) for pair in ps for r in pair), "Fall or teleport")
                need(all(r["speedTicks"]==n*188 and not r["speedFlags"] for pair in ps for r in pair),
                     "Unexpected movement in "+stem)
                pairs[mode,n] = ps
                if area=="hunter":
                    continue
                other = group["previous"]
                check_eval(other,study,mode!="script",n)
                need(other["candidate"] and not other.get("control") and other["probe"]!=run["base"]
                     and other["squad"]==study["models"]["legacy"],
                     "Unexpected formation control")
                prior[mode,n] = flat(read_csv(DATA/area/(stem+"-previous.csv")),ps,run,mode)
            need(other["size"]==run["size"] and other["begin"]==run["begin"],"Unpaired batches")
    return pairs,prior


def summarize(pairs,keys):
    """Each encounter, not each animal, provides one paired difference."""
    def value(row,k):
        if k in {"exit","turn","join","assist","reengage","firstBite"}:
            return int(row[k]>=0)
        if k=="wait":
            return row["turn"] if row["turn"]>=0 else (462 if row["field"]=="flow" else 286)-row["release"]
        return row[k]
    result = {"count":len(pairs)}
    for k in keys.split():
        selected = [(value(a,k),value(b,k)) for a,b in pairs
                    if k not in {"join","assist","reengage"} or a["wolves"]>1]
        if len(selected)<2:
            continue
        diff = [b-a for a,b in selected]
        result[k] = dict(n=len(diff), totals=[sum(col) for col in zip(*selected)],
                         delta=round(stats.mean(diff),5),
                         margin=round(1.96*stats.stdev(diff)/len(diff)**.5,5))
    return result


def evaluate(study,seen):
    hillside,_ = paired_runs(study,seen,"terrain")
    ground,prior = paired_runs(study,seen,"flat")
    enemy,_ = paired_runs(study,seen,"hunter")
    all_terrain = [pair for batch in hillside.values() for pair in batch]
    overspeed = [{"arm":r["arm"],"seed":r["seed"],"ticks":r["overspeed"]}
                 for pair in all_terrain for r in pair if r["overspeed"]]
    need(overspeed==study["speedFlags"]==[], "Unexpected movement flag")
    recorded = {}
    metrics = ("exit earlyEscape join reengage turn assist firstBite wait falls direct sweep chain "
               "alone soloExposure exposed overlap crowd idle trapped early later ports overspeed")
    for field in FIELDS:
        ps = [(a,b) for a,b in all_terrain if a["field"]==field]
        info = summarize(ps,metrics)
        recorded[field] = info
        print(f"{field:7} {len(ps)} pairs", *(k+"="+"->".join(map(str,info[k]["totals"]))
                                               for k in ("exit","join","turn","falls","direct","alone")))
    for label,group in (("rush",ground),("previous",prior),("hunter",enemy)):
        recorded[label] = {}
        for (mode,n),ps in group.items():
            key = f"{mode}-{n}"
            info = summarize(ps,"direct sweeps bites chain exposed uncovered covered crowd firstBite rear locked")
            _,_,delta,margin = paired.compare(mode,ps)
            info["trade"] = dict(delta=round(delta,5),margin=round(margin,5))
            if label in ("rush","hunter"):
                info["passes3498"] = paired.passed(mode,ps)
            recorded[label][key] = info
            print(f"{label:9} {key:8} {len(ps)} pairs {delta:+.3f} +/-{margin:.3f}",
                  "bites",*info["bites"]["totals"],"direct",*info["direct"]["totals"])
    return recorded



def regressions():
    def check(name,scenes,copies):
        rows = read_csv(DATA/"checks"/(name+".csv"))
        need(Counter(r["scene"] for r in rows)=={k:copies for k in scenes.split(",")},
             "Wrong coverage in "+name)
        need(all(r.get("ports",0)==0 for r in rows),"Unexpected teleport in "+name)
        return rows

    home = {"post","blockade","nearpost"}
    returns = check("guard-return","post,blockade,nearpost,icepath,detour",16)
    for r in returns:
        need(not (r["falls"] or r["direct"] or r["sweep"]), "Exposed return to post or bridge")
        if r["scene"] in home:
            need(r["home"]==1, "Missed assigned post")
        else:
            need(r["firstAfterTurn"]>=0, "Blocked approach after reopening")
    bank = check("swim-return","water,trench",16) + check("shore-return","coast,driven,push",16)
    need(all(not r["falls"] and r["firstAfterTurn"]>=0 for r in bank), "Failed bank pursuit")
    print("Return to assigned post, reopened crossing, banks",
          sum(r["scene"] in home for r in returns),sum(r["scene"] not in home for r in returns),len(bank))
    rim = check("rim",run.RIM,8)
    rim += check("rim-realtime",
                 "baseedge4,rushedge4,aiwkedge4,aiwkpace4,aiwknear4,aiwkaxis4,aiwkwide,aiwkempty",1)
    need(not any(r["falls"] or r["down"] or r["after"]<0 for r in rim),"Lane safety or restart")
    print("Lane pursuit after opening",len(rim),"/",len(rim))
    wet = check("shake",run.SHAKE,10)
    wet += check("shake-realtime","basebank,rushbank,aiwkbank,aiwkturn,baseclash,aiwkclash,basesit",2)
    for r in wet:
        scene = r["scene"][4:]
        need(r["shaking"]>0 and 0<=r["moving"]<=r["fighting"]<=r["shaking"] and
             not r["falls"] and (r["fighting"]==0)==(scene=="sit"),"Shake or sit failed")
        if scene=="sit":
            need(not r["bites"] and not r["moving"] and r["travel100"]<25,
                 "Sitting wolf moved during shake")
        if scene=="bank":
            need(r["moving"]>0 and not r["exposed"],"Waiting on a watched bank")
        if scene=="turn":
            need(r["first"]>=0,"Missed an opening at the bank")
    print("Shake observations",len(wet))
    for name,cases,repeat in (("pressure",run.PRESSURE,2),("recovery",run.RECOVERY,2),
                              ("corners",run.CORNERS,2),("piles",run.BLUFF,3),
                              ("rush",run.RUSH,3),("rush-motion",run.MOTION,3),
                              ("standard",run.SCENES,2)):
        rows = check(name,cases,repeat)
        need(not any(r["falls"] for r in rows if not r["scene"].startswith("archer")),
             "Fall in "+name)
        print(f"{name:12} {len(rows)} tests, below height threshold",sum(r["falls"] for r in rows))
    for version in ("3.49.8","3.50.0"):
        rows = check("archer-"+version,archer_floor.SCENES,30)
        for group in (False,True):
            z = [r for r in rows if r["scene"].endswith("4")==group]
            need(all(0<=r["bottom"]<=r["falls"]<=(4 if group else 1)
                     and 0<=r["arrows"]<=6 for r in z),"Inconsistent stair data")
            print(version,"archer",4 if group else 1,len(z),
                  "below / landed on base / arrows / bites / resumed",
                  *(sum(r[k] for r in z) for k in ("falls","bottom","arrows","bites")),
                  sum(r["firstAfterTurn"]>=0 for r in z))
    counts = read_csv(DATA/"checks/census.csv")
    need([(r["tick"],r["wolves"],r["ringouts"]) for r in counts]==[(34,4,0),(52,3,1),(72,2,2),(94,1,3)],
         "Stale pack census")
    with (DATA/"checks/kit.csv").open(encoding="ascii",newline="") as f:
        rows = list(csv.DictReader(f))
    need([int(r["index"]) for r in rows]==list(range(8)) and
         [int(r["wolves"]) for r in rows]==[1,1,1,2,3,4,4,1] and
         [r["learned"] for r in rows]==["false"]*2+["true"]*4+["false"]*2 and
         [r["rush"] for r in rows]==["false"]+["true"]*6+["false"], "Command isolation")


def movement():
    baseline = {}
    for version in ("3.49.8","3.50.0"):
        new = version=="3.50.0"
        for path,repeats in (("",4),("bare",4)):
            folder = DATA/"tracks"/path/version
            need(len(speed.read_tracks(folder,"pace"))==24*repeats,"Missing track")
            values = speed.ground(folder,new)
            if not path:
                need(len(speed.read_tracks(folder,"swim"))==14*repeats,"Missing swim lane")
                baseline[version] = {**values, **speed.water(folder,new)}
            else:
                for label in ("base1","rush1","learn1","waterGuard"):
                    need(abs(stats.median(values[label])-stats.median(baseline[version][label]))<.13,
                         "Plain armor affected "+label)
    for label,repeats in (("fresh",2),("realtime",1)):
        folder = DATA/"tracks"/label
        need(len(speed.read_tracks(folder,"pace"))==24*repeats,"Missing track")
        observed = speed.ground(folder,True)
        if label=="realtime":
            need(len(speed.read_tracks(folder,"swim"))==14,"Missing real-time flow lane")
            observed.update(speed.water(folder,True))
        for k in ("base1","rush1","learn1","waterGuard","waterOwner","transfer","owner"):
            need(abs(stats.median(observed[k])-stats.median(baseline["3.50.0"][k]))<.06,
                 "Track deviation in "+label+" "+k)


def main():
    study = json.loads((DATA/"study.json").read_text(encoding="utf8"))
    seen = set()
    tables = refit(study,seen)
    binaries(study,tables)
    movement()
    regressions()
    recorded = evaluate(study,seen)
    need(recorded==json.loads((DATA/"summary.json").read_text(encoding="ascii")),
         "Recorded totals or uncertainty changed")
    print("Verified 3.50.0")


if __name__=="__main__":
    main()
