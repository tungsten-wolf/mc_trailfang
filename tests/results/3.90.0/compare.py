"""Build and verify aggregate CSVs from two sets of field/terrain.py measurements. Standard library only."""
import argparse
from collections import defaultdict
import csv
import gzip
from hashlib import sha256
import io
from math import ceil, hypot
from pathlib import Path
import re
import statistics as stat
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(ROOT / "tests/paper/field"))
from terrain import SUITES, CONTROLS

OLD, NEW = "3.89.0", "3.90.0"
VARS = ("nojump", "nowalk", "legacy", "budget")
ALL = SUITES | CONTROLS
OWNER_WATCH = ("spread","surprises","nether","falls","drystep","drycrest","heat")
RAISED = ("raised234", "raised257")
AIR_FIRE = ("crosswind", "twice", *RAISED)
POLICY = ("choices", "lunge", "sweep", "fuses", "stalk", "sticky", "shields")


def read(path):
    with path.open(encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f))


def data(rows):
    keys = list(dict.fromkeys(k for r in rows for k in r))
    s = io.StringIO(newline="")
    writer = csv.DictWriter(s, keys, lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)
    return s.getvalue().encode("utf-8")


def load(path):
    with gzip.open(path, mode="rt", encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f))


def causes(folder, trials):
    # Contact that starts and ends between two position samples still fires a damage
    # event. The initial source alone can't distinguish ignition from actual lava.
    direct = defaultdict(list)
    blocks = {}
    stroll = trials and "startWalk" in trials[0]
    step = re.compile(r"\bPACK_PATH LAVAHEAD (\d+) (\d+) 0 (-?[\d.]+) (-?[\d.]+) ")
    positions = {}
    pattern = re.compile(r"\bHEAT_HIT (\w+) (\d+) (\d+) (FIRE|LAVA) (-?[\d.]+) (-?[\d.]+) (-?[\d.]+)")
    source = re.compile(r"\bHEAT_BLOCK (\w+) (\d+) (\d+) (\w+) (-?\d+) (-?\d+) (-?\d+)")
    with (folder / "server.log").open(encoding="utf-8", errors="replace") as stream:
        for line in stream:
            if "HEAT_HIT " in line and (m := pattern.search(line)):
                direct[m[1],m[2]].append(m.groups()[2:])
            if "HEAT_BLOCK " in line and (m := source.search(line)):
                blocks.setdefault((m[1],m[2],m[3]),m.groups()[3:])
            if stroll and "PACK_PATH " in line and (m := step.search(line)):
                positions[m[1],int(m[2])] = (float(m[3]),float(m[4]))
    for row in trials:
        if stroll:
            # The native path can be replaced by other goals. Measure the actual motion.
            run, start = row["run"], int(row["startWalk"])
            x0,z0 = positions[run,start+8]
            x1,z1 = positions[run,start+9]
            row["stride"] = f"{hypot(x1-x0,z1-z0):.3f}"
            x,z = positions[run,int(row["firstSpread"])]
            row["flowX"],row["flowZ"] = str(x),str(z)
        events = direct.pop((row["scene"],row["run"]),[])
        row["directFire"] = str(sum(e[1]=="FIRE" for e in events))
        row["directLava"] = str(sum(e[1]=="LAVA" for e in events))
        if events:
            row["heatTick"], row["heatType"], row["heatX"], row["heatY"], row["heatZ"] = events[0]
            block = blocks.get((row["scene"],row["run"],row["heatTick"]))
            if block:
                row["contactType"],row["contactX"],row["contactY"],row["contactZ"] = block
    if direct:
        raise ValueError(f"Unknown actors in {folder.name} heat events")


def waiting_owners(folder, trials, group):
    """Match a stationary test player's lava death to its lane, independently of wolf damage.

    FieldProbe names each owner Field{phase * 1000 + lane + 1}. Its post is
    sampled before entities move. The server message falls between two samples.
    """
    lanes = ALL[group][0]
    trace = re.compile(r"\bTRACE (\w+) (\d+) x")
    loss = re.compile(r"System chat: Field(\d+) (?:tried to swim in lava|burned to death|went up in flames)")
    last = None
    with (folder/"server.log").open(encoding="utf-8",errors="replace") as f:
        for line in f:
            if "TRACE " in line and (m := trace.search(line)):
                last = m[1],int(m[2])
            if "System chat: Field" in line and (m := loss.search(line)):
                phase, slot = divmod(int(m[1]),1000)
                if not 1<=slot<=lanes or phase*lanes+slot>len(trials):
                    raise ValueError(f"Invalid player number in {group}")
                r = trials[phase*lanes+slot-1]
                if not last or last[0]!=r["scene"] or "ownerDeathTick" in r or not n(r,"ownerHits"):
                    raise ValueError(f"Unmatched owner death in {group}")
                r["ownerDeathTick"] = str(last[1])


def readouts(path, version, timing=False, controls=False):
    jar = ROOT / f"releases/TrailFang-{version}.jar"
    checksum = sha256(jar.read_bytes()).hexdigest()
    for group in ALL if controls else SUITES:
        if group in VARS and version == OLD or timing and group != "timing":
            continue
        folder = path / group
        if (folder / "jar.sha256").read_text(encoding="ascii").strip() != checksum:
            raise ValueError(f"{group} was not measured with {jar.name}")
        trials = read(folder / ("timing.csv" if timing else "trials.csv"))
        if trials and not timing and "--trace" in ALL[group][2].split():
            causes(folder, trials)
        if group in OWNER_WATCH and not timing:
            waiting_owners(folder,trials,group)
        for row in trials:
            yield {"version": version, "suite": group, **row}


def validate(rows, controls=False):
    # A missing actor cannot be counted as a failed attempt or silently removed.
    groups = defaultdict(set)
    crops, seeds = {}, {}
    for r in rows:
        key = r["version"], r["suite"]
        entry = r["scene"], int(r["run"])
        if entry in groups[key] or None in r:
            raise ValueError(f"Duplicate or malformed row {entry}")
        if r["suite"] in ("wild", "nature", "wildheat", "natureheat", "litter", "sideflow", "wateredge", "dryedge",
                          "verifyland", "verifyheat", "lipfire", "airbank", "windbank", "woodbank", "gully228", "lastbank", *AIR_FIRE):
            hot = r["suite"] not in ("wild", "nature", "verifyland")
            source_run = {"litter":253,"sideflow":236,"wateredge":795,"dryedge":766,"lipfire":253,
                          "airbank":760,"windbank":2438,"woodbank":723,"gully228":228,"crosswind":2438,"twice":2438,
                          "lastbank":2447,"raised234":234,"raised257":257}.get(r["suite"],entry[1])
            crop = ("GULLY" if entry[0].endswith("GULLY") else "GROVE") if hot else entry[0]
            coords = tuple(int(r[k]) for k in ("startX","startZ","dx","dz","height","relief","water","lip"))
            if crops.setdefault((crop,source_run),coords)!=coords:
                raise ValueError(f"Changed dry/ignited terrain at {key} {entry}")
            if hot:
                seed = tuple(int(r[k]) for k in ("seedX","seedY","seedZ"))
                forced = r["suite"] in ("lipfire", *AIR_FIRE)
                seed_key = ("FIREGULLY" if forced and r["suite"] not in RAISED else entry[0], source_run)
                placed = n(r,"placed")
                if r["suite"] in AIR_FIRE:
                    age = 3 + (entry[1]-source_run)%6
                    if (n(r,"fireAge")!=age or not 0<=placed<=180 or (placed and
                            not 0<n(r,"firstAir")==placed-age+1) or not placed and
                            any(n(r,k) for k in ("firstAir","alreadyLit","forcedOverlap"))):
                        raise ValueError(f"Invalid mid-flight ignition at {key} {entry}")
                if r["suite"]=="twice":
                    bank = int(r["bankFire"])
                    if (not 0<=bank<=180 or placed and not 0<bank<=n(r,"firstAir")+1
                            or int(r["bankOverlap"]) not in (0,1) or int(r["bankLit"]) not in (0,1)
                            or not bank and (n(r,"bankOverlap") or n(r,"bankLit"))):
                        raise ValueError(f"Invalid second fire on the bank at {key} {entry}")
                shots = 1 + (r["suite"]=="lipfire" or placed>0) + (r["suite"]=="twice" and n(r,"bankFire")>0)
                if n(r,"shots")!=shots or seeds.setdefault(seed_key,seed)!=seed or n(r,"reunited")!=n(r,"arrived"):
                    raise ValueError(f"Missing or different heat source or arrival at {key} {entry}")
                if forced and (int(r["alreadyLit"]) not in (0,1) or int(r["forcedOverlap"]) not in (0,1)
                        or not 0<=int(r["maxContact"])<=n(r,"hotBox")<=180):
                    raise ValueError(f"Invalid ignition on occupied bank at {key} {entry}")
        if r["suite"]=="approach" and (n(r,"shots")!=1 or not 0<n(r,"editAt")<170 or
                not 4.05+.15*(entry[1]%8)-.001<=n(r,"editX")<5.70 or not r.get("editZ")):
            raise ValueError(f"Missing or late change under the planned path {key} {entry}")
        if r["suite"]=="choices":
            waiting = entry[0] in ("STOPGAP","RESTGAP")
            if (n(r,"askedRoute") != (entry[0] in ("ASKAROUND","FARAROUND")) or n(r,"directGap") not in (0,1)
                    or (n(r,"restTicks")>0)!=waiting or (n(r,"restSince")>0)!=waiting
                    or not 0<=n(r,"restJumps")<=n(r,"jumps")):
                raise ValueError(f"Invalid choice or rest interval {key} {entry}")
        if r["suite"]=="idle" and (n(r,"queueFlag")!=(entry[0]=="IDLEQUEUE") or
                not 0<=n(r,"blockedJump")<=n(r,"vanillaJumps") or
                not 0<=n(r,"nearJumps")<=n(r,"jumps") or n(r,"requested")!=6+entry[1]%7 or
                (entry[0]!="FOLLOWRISE" and n(r,"nearRest")<=0)):
            raise ValueError(f"Missing walk interval or inconsistent jump control {key} {entry}")
        if r["suite"]=="defense" and (not 0<=n(r,"struck")<=n(r,"wolfHits") or
                min(n(r,"ownerHits"),n(r,"lost"),n(r,"wolfDamage"))<0):
            raise ValueError(f"Invalid defense observation {key} {entry}")
        if r["suite"] in ("lunge","sweep"):
            if (n(r,"observations")!=75 or not 0<=n(r,"selfPursuit")<=n(r,"pursuitTicks")<=75
                    or n(r,"freshAir")+n(r,"hitAir")!=n(r,"jumps")
                    or r["suite"]=="sweep" and n(r,"matchedTarget")!=75):
                raise ValueError(f"Incomplete combat or target observations {key} {entry}")
        if r["suite"]=="sticky":
            start=12 if entry[0]=="TAGCHASE" else 19
            stop=26+4*((entry[1]//2)%16)
            if n(r,"switchAt")!=stop or not 0<=n(r,"forcedTarget")<=min(n(r,"chasingWolf"),stop-start):
                raise ValueError(f"Invalid target schedule {key} {entry}")
        if r["suite"]=="shields":
            flags = tuple(n(r,k) for k in ("equipped","activeItem","covering"))
            expected = (not entry[0].endswith("FREE"), not entry[0].endswith(("FREE","HELD")),
                        entry[0].endswith(("BLOCK","LOWER","TURN")))
            if flags != expected or (n(r,"bites") and n(r,"firstBite")<26):
                raise ValueError(f"Shield controls or release tick changed at {key} {entry}")
        if r["suite"] in ("fuses","stalk","sticky","shields") and (not 0<=n(r,"leadingHome")<=n(r,"chasingWolf")
                or not 0<=n(r,"aimedBites")+n(r,"litCounter")<=n(r,"bites")
                or (n(r,"firstBite")>=0)!=(n(r,"bites")>0) or n(r,"fuseBites")>n(r,"bites")
                or n(r,"initialGap")<=0 or n(r,"minGap")<0 or min(n(r,"ownerDamage"),n(r,"wolfDamage"))<0
                or (n(r,"exploded")>=0)!=(n(r,"blastGap")>=0)):
            raise ValueError(f"Inconsistent blast or bite observation {key} {entry}")
        if r["suite"]=="pawtest" and (n(r,"shots")!=1 or not 1<=n(r,"hotBox")<=n(r,"lastTouch")<=120
                or n(r,"arrived")>0 and n(r,"firstPort")>0 and n(r,"arrived")>=n(r,"firstPort")):
            raise ValueError(f"Invalid underfoot ignition at {key} {entry}")
        if r["suite"] in ("air", "lateair", "air20", "corner", "midcorner", "takeoff"):
            age = 2 + entry[1] % 8 if entry[0] in ("WIDEFLARE","WIDEPOUR") else 1
            if r["suite"] in ("corner","midcorner"):
                age = 1 + entry[1]//2%2 if r["suite"]=="corner" else 3 + entry[1]//2%4
                if int(r["changedZ"]) != (3 if entry[1]%2==0 else -3) or int(r["hover"])<0:
                    raise ValueError(f"Invalid corner test {key} {entry}")
            if n(r,"shots") != 1 or n(r,"airTicks") != age or n(r,"release") < 1:
                raise ValueError(f"Missing or mistimed mid-air change {key} {entry}")
        if r["suite"]=="descent":
            landed = int(r["landAt"])
            height, side, damage = (float(r[k]) for k in ("landingHeight","landingSide","fallDamage"))
            raised = entry[0]=="EDGESIDE" and height==-2 and 1.1<side*(1 if entry[1]%2==0 else -1)<4.9
            base = -2 if entry[0]=="EDGESHORT" else -3
            if (not 0<=damage<=n(r,"wolfDamage") or landed!=-1 and not 1<=landed<=170
                    or landed>0 and height!=base and not raised
                    or landed<0 and (height or side)
                    or n(r,"arrived")>0 and not 0<landed<=n(r,"arrived")):
                raise ValueError(f"Invalid landing or fall damage {key} {entry}")
        if r["suite"]=="rims":
            changed=entry[0] in ("RIMBREAK","RIMIGNITE","RIMPOUR")
            # An animal which never starts the leap never triggers a change.
            # This is the expected control on builds with shorter reach.
            if (n(r,"shots") not in (0,1) or n(r,"shots")!=n(r,"airTicks") or
                    bool(n(r,"shots"))!=(n(r,"release")>0) or n(r,"shots") and not changed or
                    n(r,"arrived")>0 and (not 0<n(r,"landAt")<=n(r,"arrived") or changed and not n(r,"shots")) or
                    n(r,"landAt")>0 and n(r,"landingHeight")!=1):
                raise ValueError(f"Invalid rising leap {key} {entry}")
        if r["suite"] in ("sparks","ditch"):
            if r["suite"]=="ditch" and (not r.get("channelGap") or not 0<=n(r,"channelGap")<10
                    or entry[0]=="LAVASTONE" and n(r,"sparks")>0):
                raise ValueError(f"Invalid lava channel or ignition on bare stone {key} {entry}")
            if (n(r,"shots")!=(2 if entry[0]=="LAVABRUSH" else 1) or
                    not 0<=n(r,"sparkBody")<=n(r,"sparkNear")<=n(r,"sparkWay")<=n(r,"sparks")):
                raise ValueError(f"Invalid lava ignition {key} {entry}")
        if n(r,"heatTick") and (n(r,"wolfDamage")<=0 or r.get("thermalDamage") and n(r,"thermalDamage")<=0):
            raise ValueError(f"Contact without a damage record {key} {entry}")
        if r["suite"] in ("heat","stroll") and bool(n(r,"wolfDamage"))!=bool(n(r,"heatTick")):
            raise ValueError(f"Damage and initial thermal contact do not match {key} {entry}")
        if r["suite"] in ("drystep","drycrest") and n(r,"waitingX")!=21.5:
            raise ValueError(f"Owner in the wrong position {key} {entry}")
        if n(r,"ownerDeathTick") and (r["suite"] not in OWNER_WATCH or n(r,"ownerHits")<=0):
            raise ValueError(f"Inconsistent owner damage {key} {entry}")
        if r["suite"].startswith(("pack","walk")) and (n(r,"mates")!=2 or
                not 0<=n(r,"packHome")<=n(r,"packPassed")<=2 or
                not 0<=n(r,"allyHeat")<=n(r,"allyDamage") or not 0<=n(r,"packPorts")<=2):
            raise ValueError(f"Invalid pack result {key} {entry}")
        if r["suite"].startswith("walk") and (n(r,"accepted")!=1 or
                n(r,"startWalk")!=n(r,"release")+n(r,"run")%10 or not r.get("stride") or
                n(r,"firstSpread")<=n(r,"startWalk")+9 or not r.get("flowX") or not r.get("flowZ")):
            raise ValueError(f"Invalid pre-pour walk {key} {entry}")
        groups[key].add(entry)
    for version in (OLD, NEW):
        for group, (repeat, cycles, options, scenes) in (ALL if controls else SUITES).items():
            if version == OLD and group in VARS:
                continue
            flags = options.split()
            first = int(flags[flags.index("--offset")+1]) if "--offset" in flags else 0
            expected = {(scene, i) for scene in scenes.split() for i in range(first, first+repeat*cycles)}
            actual = groups.pop((version, group))
            if expected != actual:
                raise ValueError(f"{version} {group} mismatched runs: {sorted(expected ^ actual)[:5]}")
    if groups:
        raise ValueError(f"Unexpected groups {list(groups)}")


def n(r, field):
    return float(r.get(field, 0) or 0)


def count(rows, key):
    return sum(n(r, key) > 0 for r in rows)


def quantile(values, p):
    return sorted(values)[ceil(len(values)*p)-1] if values else ""


def summary(rows):
    ticks = [int(r["arrived"]) for r in rows if n(r, "arrived") > 0]
    home = [int(r["reunited"]) for r in rows if n(r, "reunited") > 0]
    returns = [int(r["returned"])-int(r["turned"])+1 for r in rows if n(r, "returned") > 0]
    strides = [float(r["stride"]) for r in rows if r.get("stride")]
    gaps = [float(r["channelGap"]) for r in rows if r.get("channelGap")]
    return {
        "trials": len(rows), "passed": len(ticks),
        "medianTicks": stat.median(ticks) if ticks else "", "p95Ticks": quantile(ticks, .95),
        "reunited": len(home), "medianHome": stat.median(home) if home else "",
        "ported": count(rows, "ports"), "jumped": count(rows, "jumps"),
        "burned": count(rows, "burnTicks"), "inLava": count(rows, "lavaTicks"),
        "hurt": count(rows, "wolfDamage"), "damage": round(sum(n(r, "wolfDamage") for r in rows), 3),
        "terrainHits": count(rows, "hazardHits"),
        "thermal": sum(n(r,"thermalDamage")>0 or n(r,"heatTick")>0 for r in rows),
        "directFireTrials": count(rows,"directFire"), "directLavaTrials": count(rows,"directLava"),
        "contact": count(rows, "hotBox"), "lost": count(rows, "lost"),
        "alreadyLit":count(rows,"alreadyLit"), "forcedOverlap":count(rows,"forcedOverlap"),
        "longContact":sum(n(r,"maxContact")>=10 for r in rows),
        "peakContact":max((int(n(r,"maxContact")) for r in rows),default=0),
        "reentered":count(rows,"backIn"),
        "falls": count(rows, "fallTicks"), "unsafe": count(rows, "unsafe"),
        "fallHurt":count(rows,"fallDamage"), "landed":count(rows,"landAt"),
        "usedShelf":sum(r["scene"]=="EDGESIDE" and n(r,"landAt")>0 and n(r,"landingHeight")==-2 for r in rows),
        "hung": sum(n(r,"hover")>=3 for r in rows), "maxHover": max((int(n(r,"hover")) for r in rows), default=0),
        "packAll": sum(n(r,"arrived")>0 and n(r,"packPassed")==2 for r in rows),
        "ownerHurt": sum(n(r,"ownerHits")>0 or n(r,"ownerDamage")>0 for r in rows), "bit": count(rows,"bites"),
        "ownerHeatDeaths": count(rows,"ownerDeathTick") if rows and all(r.get("suite") in OWNER_WATCH for r in rows) else "",
        "hitOnPlacement": count(rows,"struck"), "returned": count(rows,"returned"),
        "medianReturn": stat.median(returns) if returns else "", "p95Return": quantile(returns,.95),
        "groundEdits": count(rows,"edits"), "above": count(rows,"over"),
        "mateDamage": count(rows,"allyDamage"), "mateFalls": count(rows,"allyFalls"),
        "matePorted": count(rows,"packPorts"),
        "mateHeat": count(rows,"allyHeat"),
        "medianStride": stat.median(strides) if strides else "",
        "medianRimGap": round(stat.median(gaps),2) if gaps else "",
        "teamHeat": sum(n(r,"mates")==2 and n(r,"allyHeat")+n(r,"thermalDamage")>0 for r in rows),
        "teamPorted": sum(n(r,"mates")==2 and n(r,"ports")+n(r,"packPorts")>0 for r in rows),
        "teamHome": sum(n(r,"reunited")>0 and n(r,"packHome")==2 for r in rows),
        "teamClean": sum(n(r,"reunited")>0 and n(r,"packHome")==2 and
                         not any(n(r,k) for k in ("wolfDamage","allyDamage","lost","ports","packPorts","fallTicks","allyFalls"))
                         for r in rows),
        "fireSpread": count(rows,"spread"), "lavaFlow": count(rows,"flow"),
        "sparked":count(rows,"sparks"), "sparkWay":count(rows,"sparkWay"),
        "sparkNear":count(rows,"sparkNear"), "sparkBody":count(rows,"sparkBody"),
        "sparkAndFlow":sum(n(r,"sparks")>0 and n(r,"flow")>0 for r in rows),
        "triggered":sum(n(r,"placed" if r.get("suite") in AIR_FIRE else "shots")>0 for r in rows),
        "withEvent": sum(n(r,"flow")+n(r,"spread")>0 for r in rows),
        "events": sum(int(n(r,"flow")+n(r,"spread")) for r in rows),
        "onWay": count(rows,"propagating"), "beforeReunion": count(rows,"advancing"),
        "nearby": count(rows,"within3"), "inBody": count(rows,"occupied"),
    }


def tables(rows):
    groups = defaultdict(list)
    for r in rows:
        groups[r["suite"],r["scene"],r["version"]].append(r)
    for (s,k,v), part in sorted(groups.items()):
        yield {"suite": s,"scene": k,"version": v, **summary(part)}


def paired(rows):
    """Retain losses as well as gains. Runs share an initial condition, not an identical RNG stream."""
    tests = defaultdict(lambda:defaultdict(dict))
    for r in rows:
        if r["suite"] not in VARS:
            tests[r["suite"],r["scene"]][r["run"]][r["version"]] = r
    for (suite,scene), runs in sorted(tests.items()):
        key = ("returned" if scene=="HOTTURN" else "firstBite" if suite in POLICY[1:]
               else "restSince" if scene in ("RESTGAP","STOPGAP") else "arrived")
        def elapsed(r):
            if n(r,key)<=0:
                return 0
            return int(n(r,key)-n(r,"turned")+1 if key=="returned" else n(r,key))
        pairs = [(d[OLD],d[NEW]) for d in runs.values()]
        reached = [(elapsed(a),elapsed(b)) for a,b in pairs]
        dt = [b-a for a,b in reached if a and b]
        out = {
            "suite":suite, "scene":scene, "criterion":"approach" if suite=="stroll" else key,
            "pairs":len(pairs), "both":len(dt), "oldOnly":sum(a>0 and not b for a,b in reached),
            "newOnly":sum(b>0 and not a for a,b in reached), "neither":sum(not a and not b for a,b in reached),
            "faster":sum(d<0 for d in dt), "slower":sum(d>0 for d in dt),
            "medianDeltaTicks":stat.median(dt) if dt else "",
        }
        for label, fields in (("Heat",("thermalDamage","heatTick","allyHeat")), ("Hurt",("wolfDamage","allyDamage")),
                              ("Lost",("lost",)), ("Fall",("fallTicks","allyFalls")), ("Port",("ports","packPorts")),
                              ("OwnerHurt",("ownerHits","ownerDamage")), ("Home",("reunited",)), ("FallHurt",("fallDamage",)),
                              ("OwnerDeath",("ownerDied","ownerDeathTick")), ("Lunge",("lunges",)), ("Jump",("jumps",))):
            events = [(any(n(a,k)>0 for k in fields), any(n(b,k)>0 for k in fields)) for a,b in pairs]
            out["oldOnly"+label] = sum(a and not b for a,b in events)
            out["newOnly"+label] = sum(b and not a for a,b in events)
        yield out


def exposures(rows):
    """Each subset has its own denominator. Behaviour affects which events occur near a wolf."""
    for version in (OLD, NEW):
        by = defaultdict(list)
        for r in rows:
            if r["version"]!=version:
                continue
            key = r["suite"]
            if key in ("spread","nether","surprises","falls"):
                by["dynamic"].append(r)
                area = "nether" if key in ("nether","falls") else "overworld"
                source = "lava" if r["scene"].startswith("LAVA") else "fire"
                by[area+"-"+source].append(r)
            elif key in ("repeatfire","seam","sparks","litter","sideflow","dryedge","wateredge","airbank",
                         "windbank","woodbank","gully228","ditch"):
                by[key].append(r)
            elif key in ("slowfire","slownether"):
                by["normalHeat"].append(r)
            elif key=="lastbank":
                by[key+"-"+r["scene"]].append(r)
            elif key in ("wildheat","natureheat","verifyheat"):
                by[("verify-" if key=="verifyheat" else "wild-")+r["scene"]].append(r)
        for group, base in sorted(by.items()):
            choices = {
                "all": base,
                "event": [r for r in base if n(r,"spread")+n(r,"flow")>0],
                "propagating": [r for r in base if n(r,"propagating")>0],
                "advancing": [r for r in base if n(r,"advancing")>0],
                "within3": [r for r in base if n(r,"within3")>0],
                "occupied": [r for r in base if n(r,"occupied")>0],
            }
            if group=="sparks":
                for key in ("sparks","sparkWay","sparkNear","sparkBody"):
                    choices[key]=[r for r in base if n(r,key)>0]
            for subset, part in choices.items():
                s = summary(part)
                yield {
                    "version":version, "group": group, "subset":subset,
                    **{k:s[k] for k in ("trials","fireSpread","lavaFlow","sparked","contact",
                         "directFireTrials","directLavaTrials","thermal","burned","inLava","hurt","falls","lost",
                         "ported","reunited","medianHome")},
                    "noHeat":len(part)-s["thermal"],
                    "noHeatPct":round(100*(len(part)-s["thermal"])/len(part),3) if part else "",
                    "cleanHome":sum(n(r,"reunited")>0 and not any(n(r,k) for k in
                                    ("wolfDamage","fallTicks","ports","lost")) for r in part)
                }


def policies(rows):
    """A positive trial is counted once even if the wolf hit the same enemy repeatedly."""
    by = defaultdict(list)
    for r in rows:
        if r["suite"] in POLICY:
            by[r["suite"],r["scene"],r["version"]].append(r)
            if r["suite"] in ("stalk","sticky"):
                by[r["suite"],"ALL",r["version"]].append(r)
    for (suite,scene,version), part in sorted(by.items()):
        first = [n(r,"firstBite") for r in part if n(r,"firstBite")>0]
        later = [n(r,"afterRange")-n(r,"biteRange") for r in part if n(r,"afterRange")>0 and n(r,"biteRange")>0]
        stats = summary(part)
        yield {
            "suite":suite, "scene":scene, "version":version,
            **{k:stats[k] for k in ("trials","passed","medianTicks","jumped","ported","falls",
                                     "bit","ownerHurt","hurt","damage","lost")},
            **{k:count(part,k) for k in ("askedRoute","directGap","restJumps","lunges","freshAir","hitAir",
                                        "pursuitTicks","selfPursuit","targetedBites","allyBites","exploded",
                                        "fuseBites","refused","aimedBites","litCounter","chasingWolf","leadingHome","ownerDied")},
            **{k:count(part,k) if suite=="shields" else "" for k in ("equipped","activeItem","covering")},
            "restTicks":int(sum(n(r,"restTicks") for r in part)),
            "medianBite":stat.median(first) if first else "",
            "beforeFuse":sum(0<n(r,"firstBite")<n(r,"firstFuse") for r in part),
            "checked":len(later), "farther":sum(d>0 for d in later),
            "medianGain":round(stat.median(later),3) if later else "",
            "ownerDamage":round(sum(n(r,"ownerDamage") for r in part),3),
            "ownerMajor":sum(n(r,"ownerDamage")>=8 for r in part),
            "fullLock":sum(n(r,"forcedTarget")==n(r,"switchAt")-(12 if r["scene"]=="TAGCHASE" else 19)
                           for r in part) if suite=="sticky" else "",
            "worstLoss":max(n(r,"ownerDamage") for r in part)
        }


def other_checks(rows):
    """Keep optional strolls and combat controls out of the terrain completion rate."""
    by=defaultdict(list)
    for r in rows:
        if r["suite"] in ("idle","defense"):
            by[r["suite"],r["scene"],r["version"]].append(r)
    for (suite,scene,version),part in sorted(by.items()):
        q=summary(part)
        yield {
            "suite":suite,"scene":scene,"version":version,
            **{k:q[k] for k in ("trials","passed","medianTicks","jumped","ported","lost","bit","hurt",
                                 "damage","ownerHurt","falls")},
            **{k:count(part,k) for k in ("accepted","queueFlag","vanillaJumps","blockedJump","nearJumps","struck")},
            **{k:int(sum(n(r,k) for r in part)) for k in ("nearRest","ownerHits","wolfHits","jumps")},
            "ownerDied":count(part,"self") if scene in ("BOWGUARD","TRIO") else ""
        }


def waiting(rows):
    for version in (OLD,NEW):
        for group,scene in (("nether","LAVASTEP"),("drystep","LAVASTEP"),("falls","LAVACREST"),("drycrest","LAVACREST")):
            part = [r for r in rows if (r["version"],r["suite"],r["scene"])==(version,group,scene)]
            if not part:
                continue
            s=summary(part)
            after=sum(n(r,"ownerDeathTick")>0 and n(r,"reunited")>0 and
                      n(r,"reunited")+n(r,"release")-1>n(r,"ownerDeathTick") for r in part)
            yield {"version":version,"suite":group,"scene":scene,"ownerX":n(part[0],"waitingX") or 17.5,
                   **{k:s[k] for k in ("trials","withEvent","ownerHurt","ownerHeatDeaths","reunited","thermal","ported","lost")},
                   "reunitedAfterDeath":after}


def roads(rows):
    for version in (OLD, NEW):
        groups = defaultdict(list)
        for r in rows:
            if r["suite"] in ("road","hills","wave","road20") and r["version"]==version:
                groups[r["suite"],r["scene"]].append(r)
        for (suite,scene), part in sorted(groups.items()):
            ok = [r for r in part if n(r,"arrived")>0]
            speeds = [20*(32-n(r,"originX"))/n(r,"arrived") for r in ok]
            stalls = [100*n(r,"slow")/(n(r,"arrived")-4) for r in ok]
            yield {"version": version, "suite":suite, "scene":scene, "runs":len(part), "passed":len(ok),
                   "medianTicks":summary(ok)["medianTicks"], "p95Ticks":summary(ok)["p95Ticks"],
                   "medianBlocksPerSecond":round(stat.median(speeds),3) if ok else "",
                   "medianSlowPercent":round(stat.median(stalls),2) if ok else "",
                   "slowTicks":sum(int(r["slow"]) for r in ok),
                   "delayed":sum(int(r["longest"])>=10 for r in part),
                   "longestSlow":max(int(r["longest"]) for r in part),
                   "ported": count(part,"ports"), "hurt":count(part,"wolfDamage")}


def pursuit(rows):
    tests = defaultdict(dict)
    for r in rows:
        if r["suite"] == "chase":
            tests[r["scene"], r["run"]][r["version"]] = r
    # Keep the late and missed approaches in the full windows. Only align pairs for which
    # the first bite and all subsequent ticks in the requested window are actually present.
    for scene in ("SLOPECHASE", "HOTCHASE", "TOTAL"):
        pairs = [pair for (name, _), pair in tests.items() if name == scene or scene == "TOTAL"]
        for field, span in (("hits140",0),("hits60",60),("hits90",90),("wolfHits",0)):
            complete = [p for p in pairs if not span or all(1<=n(r,"firstBite")<=241-span for r in p.values())]
            for version in (OLD, NEW):
                part = [p[version] for p in complete]
                bites = [int(r["firstBite"]) for r in part if n(r,"firstBite")>0]
                yield {
                    "scene": scene, "measure": field, "version": version,
                    "paired": len(part), "excluded": len(pairs)-len(part),
                    "bitesSeen": len(bites), "medianFirstBite": stat.median(bites) if bites else "",
                    "hurt": count(part, field), "hits": sum(int(r[field]) for r in part),
                    "hurtBeforeBite": sum(0<n(r,"firstHurt")<n(r,"firstBite") for r in part),
                    "ownerHurt": sum(0<n(r,"firstOwnerHurt")<=(
                        n(r,"firstBite")+span-1 if span else 140 if field=="hits140" else 240
                    ) for r in part),
                }


def landings(rows):
    # Only compare the hot pads here. A changed wall or a vanished floor has
    # no thermal exposure. Their full results are still in summary.csv.
    for version in (OLD, NEW):
        for age in range(1,10):
            for cause, scenes in (("FIRE", ("WIDEFIRE", "WIDEFLARE")), ("LAVA", ("WIDELAVA", "WIDEPOUR"))):
                part = [r for r in rows if r["version"]==version and r["suite"] in ("air","lateair") and r["scene"] in scenes
                        and n(r,"airTicks")==age]
                s=summary(part)
                yield {"version":version, "airTicks":age, "source":cause, "runs":len(part),
                       "passed":s["passed"], "clean":sum(n(r,"arrived")>0 and n(r,"wolfDamage")==0
                          and not n(r,"fallTicks") and not n(r,"ports") for r in part),
                       "thermal":s["thermal"], "falls":s["falls"], "ported":s["ported"],
                       "portAfterPass":sum(0 < n(r,"arrived") < n(r,"firstPort") for r in part),
                       "damage":s["damage"], "lost":s["lost"]}


def crossing_fire(rows, suite="crosswind"):
    for v in (OLD,NEW):
        active = [r for r in rows if r["suite"]==suite and r["version"]==v]
        for age in range(3,9):
            a = [r for r in active if n(r,"fireAge")==age]
            edited = [r for r in a if n(r,"placed")>0]
            s = summary(edited)
            extra = {}
            if suite=="twice":
                bank = [r for r in a if n(r,"bankFire")>0]
                clear = [r for r in bank if not n(r,"bankOverlap")]
                extra = {
                    "bankFire":len(bank), "bankLit":count(bank,"bankLit"), "bankOverlap":count(bank,"bankOverlap"),
                    "bankOnly":len(bank)-len(edited), "bankThermal":count(bank,"thermalDamage"),
                    "firstAtBank":sum((n(r,"contactX"),n(r,"contactY"),n(r,"contactZ"))==(6,0,3)
                                      and n(r,"heatTick")>=n(r,"bankFire") for r in bank),
                    "notOverlapping":len(clear), "clearHits":count(clear,"thermalDamage"),
                    "sameLeap":sum(n(r,"firstAir")+1==n(r,"bankFire") for r in edited)}
            yield {"version":v, "airTick":age, "trials":len(a), "placed":len(edited),
                "notPlaced":len(a)-len(edited), "unexposedHits":count([r for r in a if not n(r,"placed")],"thermalDamage"),
                **{k:s[k] for k in ("alreadyLit","forcedOverlap","thermal","falls","ported","reunited","lost")},
                "firstAtEdit":sum((n(r,"contactX"),n(r,"contactY"),n(r,"contactZ"))==(7,0,3)
                                  and n(r,"heatTick")>=n(r,"placed") for r in edited), **extra}


def adventure(sources):
    fields = {"blocks/s":"blocksPerSecond", "stalled %":"stalledPercent", "gap at 8 s":"gap8",
              "teleports":"teleports", "wolves lost":"lost"}
    for folder, version in sources:
        checksum = sha256((ROOT / f"releases/TrailFang-{version}.jar").read_bytes()).hexdigest()
        for run in range(1,4):
            for name in ("ROUGH","BUMPS","FLAT"):
                path = folder / f"run-{name}-{run}"
                if (path/"jar.sha256").read_text(encoding="ascii").strip()!=checksum:
                    raise ValueError(f"Wrong adventure JAR {version}, {name}, {run}")
                for line in (path/"adventure.txt").read_text(encoding="utf-8").splitlines():
                    scene, *metrics = line.split(" | ")
                    # A teleport can happen before or after the gap at 8 s is measured.
                    record = {"teleports":"0.00"}
                    for metric in metrics:
                        label, value = metric.rsplit(" ",1)
                        if not re.fullmatch(r"\d+(?:\.\d+)?",value) or label not in fields:
                            raise ValueError("Unexpected adventure metric")
                        record[fields[label]]=value
                    yield {"version":version, "run":run, "scene":scene, **{k:record[k] for k in fields.values()}}


def buckets(sources):
    for folder, version in sources:
        checksum = sha256((ROOT / f"releases/TrailFang-{version}.jar").read_bytes()).hexdigest()
        if (folder/"tested.sha256").read_text(encoding="ascii").strip()!=checksum:
            raise ValueError(f"Wrong bucket trial JAR {version}")
        runs = defaultdict(int)
        for r in read(folder/"results.csv"):
            scene = r["scene"]
            runs[scene] += 1
            yield {"version":version, "scene":scene, "run":runs[scene],
                   **{key:int(r[key]) for key in ("pours","lava","burn","burning","bites","ports","falls")}}


def durations(samples):
    groups = defaultdict(list)
    for r in samples:
        if int(r["cycle"]) > 0:
            for name in ("TOTAL", r["scene"]):
                groups[r["version"], name].append(r)
    for (version, scene), rows in sorted(groups.items()):
        result = {"version":version, "scene":scene, "ticks":len(rows)}
        for col in ("ai", "server"):
            values = [int(r[col+"Nanos"]) / 1e6 for r in rows]
            for p in (50,95,99):
                result[col+"MsP"+str(p)] = round(quantile(values,p/100),4)
            result[col+"Over50ms"] = sum(v>50 for v in values)
        yield result


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--collect", type=Path, nargs=2, metavar=("OLD", "NEW"))
    p.add_argument("--out", type=Path, default=HERE)
    p.add_argument("--controls", action="store_true", help="Include configuration, 20 TPS and timing groups")
    p.add_argument("--adventure", action="store_true", help="Also collect three long pursuit runs from each folder")
    p.add_argument("--buckets", type=Path, nargs=2, metavar=("OLD_DUEL","NEW_DUEL"),
                   help="Collect the separate pressure tests with repeated bucket placements")
    args = p.parse_args()
    if args.buckets and not args.collect:
        p.error("--buckets requires --collect")
    args.out.mkdir(parents=True,exist_ok=True)
    trials, times = args.out / "trials.csv.gz", args.out / "timing.csv.gz"
    timing = []
    if args.collect:
        sources = tuple(zip(args.collect, (OLD, NEW)))
        rows = [r for folder, v in sources for r in readouts(folder,v,False,args.controls)]
        validate(rows,args.controls)
        if args.controls:
            timing = [r for folder, v in sources for r in readouts(folder,v,True,True)]
        trials.write_bytes(gzip.compress(data(rows),mtime=0))
        if timing:
            times.write_bytes(gzip.compress(data(timing),mtime=0))
    else:
        rows = load(trials)
        has_controls = any(r["suite"] in CONTROLS for r in rows)
        validate(rows,has_controls)
        if has_controls:
            timing = load(times)
    outputs = {"summary.csv":data(list(tables(rows))), "paired.csv":data(list(paired(rows))),
               "exposure.csv":data(list(exposures(rows))), "waiting.csv":data(list(waiting(rows)))}
    if any(r["suite"] == "chase" for r in rows):
        outputs["chase.csv"] = data(list(pursuit(rows)))
        outputs["road.csv"] = data(list(roads(rows)))
        outputs["landing.csv"] = data(list(landings(rows)))
        outputs["crosswind.csv"] = data(list(crossing_fire(rows)))
        outputs["twice.csv"] = data(list(crossing_fire(rows,"twice")))
        outputs["raised.csv"] = data([dict(suite=k, **q) for k in RAISED for q in crossing_fire(rows,k)])
        outputs["policy.csv"] = data(list(policies(rows)))
        outputs["checks.csv"] = data(list(other_checks(rows)))
    path = args.out / "adventure.csv"
    if args.adventure or not args.collect and path.is_file():
        a = list(adventure(sources)) if args.collect else read(path)
        expected = {(v,scene,i) for v in (OLD,NEW) for scene in ("ROUGH","BUMPS","HILL","FLAT") for i in range(1,4)}
        if len(a)!=len(expected) or {(r["version"],r["scene"],int(r["run"])) for r in a}!=expected:
            raise ValueError("Incomplete adventure runs")
        outputs["adventure.csv"] = data(a)
    path = args.out / "bucket.csv"
    if args.buckets or not args.collect and path.is_file():
        b = list(buckets(zip(args.buckets,(OLD,NEW)))) if args.collect else read(path)
        expected = {(v,scene,i) for v in (OLD,NEW) for scene in ("pour","splash","bluff") for i in range(1,13)}
        if len(b)!=len(expected) or {(r["version"],r["scene"],int(r["run"])) for r in b}!=expected:
            raise ValueError("Incomplete bucket runs")
        if any(n(r,"pours") or n(r,"lava") or n(r,"burn") for r in b if r["scene"]=="bluff"):
            raise ValueError("Heat in a dry bucket control")
        outputs["bucket.csv"] = data(b)
    if timing:
        repeat, cycles, _, scenes = CONTROLS["timing"]
        # FieldProbe reads the last completed tick before play(). The 140th
        # sample closes the lane immediately, so only intervals 1..139 are timed.
        # TickCost checks the diagnostics sequence counter within every scene.
        expected = {(s, v, c, i) for v in (OLD,NEW) for s in scenes.split()
                    for c in range(cycles) for i in range(1,140)}
        actual = {(r["scene"],r["version"],int(r["cycle"]),int(r["tick"])) for r in timing}
        if len(actual)!=len(timing) or actual!=expected or any(
                int(r["aiNanos"])<0 or int(r["serverNanos"])<=0 for r in timing):
            raise ValueError("Incomplete timing sample")
        outputs["cost.csv"] = data(list(durations(timing)))
    for filename, content in outputs.items():
        path = args.out / filename
        if args.collect:
            path.write_bytes(content)
        elif path.read_bytes().replace(b"\r\n",b"\n") != content:
            raise ValueError(f"{filename} is out of date")
    for version in (OLD,NEW):
        main_rows = [r for r in rows if r["version"]==version and r["suite"] in SUITES]
        print(version, len(main_rows), "main trials per build")
        for key in ("rough","ground","mixed","spread","nether","surprises","falls","nature","wild"):
            sub = [r for r in main_rows if r["suite"]==key]
            print(f"  {key:11}", count(sub,"arrived"), "/", len(sub),
                  "thermal",summary(sub)["thermal"], "lost",count(sub,"lost"))
    print(len(rows), "trials and",len(timing),"timing samples verified")


if __name__ == "__main__":
    main()
