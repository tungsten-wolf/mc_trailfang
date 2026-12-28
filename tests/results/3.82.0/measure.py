"""Audit the released 3.82.0 data, or collect new isolated Paper runs. Python 3.10+, stdlib."""
import argparse
import csv
import gzip
import hashlib
import io
import itertools
import math
import re
from pathlib import Path
from collections import defaultdict, Counter
from statistics import mean, median
import sys

HERE = Path(__file__).resolve().parent
if not (HERE / "entry.py").is_file():
    sys.path.insert(0, str(HERE.parents[1] / "paper/field"))
from entry import BATCHES, COMPONENTS, DUELS, VERSIONS, jobs

PAPER = "26.4-64-main@fa1a15d"
HASHES = {"3.80.0": "0fddaea833629ee751c55fabba486654b4ac610389eead7ad629036869371e9c",
          "3.81.0": "4d2b1362c08f9daf64b88659792b747e51795cbf350198891c33a9e4441b77f2",
          "3.82.0": "747067fe0aac5b8a377e92a6ff4273988b828d764ce542f427eab973038b28df"}
# Built by tests/paper/field/components.py in a fresh directory for each experiment.
COMPONENT_HASHES = {
    "repeatAI": "83b935c6b59907c40c9780fab3f1bd276dc41951ae245fe5542c92e779b0727d",
    "prepack": "c8737ee423fc4af278c319f26368078203f4d1c787e5c313b29ee5be0de7b2f8",
    "early": "8de4d6843f97e21ed96f0cb14206f422794b2faca49073f389fa4b9a32e962c6",
    "space": "7ae9c190f507219a168d54de94aefb4611bf2edf3bb831f7c286f410571e3113",
    "native": "270ac6e73201336fb8c3748a0161e60dc1b5da72174c9e18673f116e32c52275",
    "skip": "c59b50e9c0f5d706fcdc581688fe53c17d4cc025738684d3f94e214074237d36",
    "queue": "03192849f117ac06bd3b1d64870e1476cbab84c907695f669856eeace5824551",
}
PLANS = {name: (group, v, opts) for name, group, v, opts in jobs()}
LANES = {name for name, (g, v, _) in PLANS.items() if g in BATCHES and g != "guard"}
ROUTE = {"FORKCHASE", "HUNTPIER"}
ARCHIVES = ("trials", "hits", "starts", "movement", "timing", "guard", "mobs", "body", "defense")


def require(ok, context):
    if not ok:
        raise ValueError(context)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def zipped(text):
    return gzip.compress(text.encode("utf-8"), compresslevel=9, mtime=0)


def read_rows(path):
    op = gzip.open if path.suffix == ".gz" else open
    with op(path, "rt", encoding="utf-8", newline="") as stream:
        yield from csv.DictReader(stream)


def csv_text(rows):
    buf = io.StringIO()
    keys = list(dict.fromkeys(k for row in rows for k in row))
    writer = csv.DictWriter(buf, fieldnames=keys, lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)
    return buf.getvalue()


def fields(job):
    batch, v, args = PLANS[job]
    spec = BATCHES[batch]
    return {(scene, run) for scene in spec.scenes.split(",")
            for run in range(spec.offset, spec.offset + spec.lanes * spec.cycles)}


def length(job, scene):
    spec = BATCHES[PLANS[job][0]]
    return int(spec.option("--observe", 170 if scene in ROUTE else 201))


def group_key(r):
    return r["job"], r["scene"], int(r["run"])


def cross_timers(actors, row, active):
    # Wolves and their own hunters must form a reciprocal pair. A distant assignment alone
    # is not evidence of a loop. Count a tick once even if several pairs meet the test.
    def aim(k):
        return actors[k][14] if k in actors else "-"

    def distance(a, b):
        return math.hypot(float(actors[a][5])-float(actors[b][5]), float(actors[a][7])-float(actors[b][7]))

    timers = {}
    crossed = False
    for wolf in actors:
        if not wolf.startswith("W"):
            continue
        far = aim(wolf)
        mate = aim(far)
        near = aim(mate)
        if (not far.startswith("M") or not mate.startswith("W") or mate <= wolf
                or not near.startswith("M") or aim(near) != wolf):
            continue
        crossed = True
        if int(actors[wolf][15]) != 0 or int(actors[mate][15]) != 0:
            continue
        a, b = distance(wolf,far), distance(mate,near)
        # Conservative indicator of both wolves forgoing a nearer hunter, not a claim of two legal bites.
        if min(a,b) < 3.5 or a < distance(wolf,near) + .5 or b < distance(mate,far) + .5:
            continue
        key = wolf, far, mate, near
        timers[key] = active.get(key,0)+1
        row["longestWait"] = max(row["longestWait"], timers[key])
    row["crossed"] += int(crossed)
    row["crossWait"] += int(bool(timers))
    return timers


def summarize_frames(job, raw):
    # Rows of a given tick for one lane are contiguous even when several lanes run together.
    progress = {}
    timers = {}
    last = {}
    with gzip.open(raw, "rt", encoding="utf8", newline="") as f:
        head = f.readline().strip().split(",")
        require(head == "scene run tick actor type x y z vx vy vz hp immune ground target readyIn leapAge".split(), head)
        for (scene, run, tick), chunk in itertools.groupby(csv.reader(f), lambda r: tuple(r[:3])):
            actors = {a[3]: a for a in chunk}
            key = (scene, run)
            t = int(tick)
            require("P" in actors and last.get(key, 0) + 1 == t, (job, key, tick))
            last[key] = t
            if t == 1:
                progress[key] = dict(job=job, scene=scene, run=run, samples=0, leaps=0, closeCooling=0,
                                     firstOrder=-1, startGap="", gap11="", side11="",
                                     crossed=0, crossWait=0, longestWait=0)
            row = progress[key]
            row["samples"] += 1
            if scene in ("HUSKSWAP","HUSKFLANK","HUSKGROUP"):
                timers[key] = cross_timers(actors, row, timers.get(key, {}))
            mob = actors.get("M1") or actors.get("M2") or actors.get("M3")
            if mob and t in (1, 11):
                row["startGap" if t == 1 else "gap11"] = round(
                    math.hypot(float(mob[5])-float(actors["P"][5]), float(mob[7])-float(actors["P"][7])), 4)
                if t == 11:
                    row["side11"] = abs(float(mob[7]))
            for name, a in actors.items():
                if not name.startswith("W"):
                    continue
                if row["firstOrder"] < 0 and a[14].startswith("M"):
                    row["firstOrder"] = t
                row["leaps"] += int(a[16] == "1")
                # An exposure proxy only. Do not infer an actual attack from frame positions.
                if int(a[15]) > 0 and any(
                        sum((float(a[k])-float(other[k]))**2 for k in (5, 6, 7)) <= 1.9**2
                        for role, other in actors.items() if role.startswith("M")):
                    row["closeCooling"] += 1
    return list(progress.values())


def collect(source, out):
    stores = {key: [] for key in ARCHIVES}
    servers = []
    for name, (batch, variant, args) in PLANS.items():
        path = source / name
        log = (path / "server.log").read_text(encoding="utf8", errors="replace")
        version = VERSIONS[variant]
        require(PAPER in log and "Enabling TrailFang v" + version in log, name)
        require("ERROR]" not in log and ("DUELCHECK done" if batch in DUELS else "PROBE done") in log, name)
        jar = (path / "jar.sha256").read_text(encoding="ascii").strip()
        require(jar == COMPONENT_HASHES.get(variant,HASHES[version]), (name, jar))

        def append(table, filename):
            vals = [dict(job=name, **r) for r in read_rows(path / filename)]
            stores[table].extend(vals)
            return len(vals)

        if batch in DUELS:
            count = append(batch if batch in ("body", "defense") else "mobs", "results.csv")
        elif batch == "guard":
            count = append("guard", "trials.csv")
        else:
            count = append("trials", "trials.csv")
            append("hits", "hits.csv.gz")
            append("starts", "starts.csv.gz")
            if "--timing" in args:
                append("timing", "timing.csv")
            if "--frames" in args:
                stores["movement"].extend(summarize_frames(name, path / "frames.csv.gz"))
        files = ("trials.csv", "hits.csv.gz", "starts.csv.gz", "frames.csv.gz", "results.csv", "timing.csv", "decisions.csv.gz")
        body = re.search(r"body bites (\d+) far (\d+) longer than vanilla (\d+)", log)
        require(batch != "body" or body, name)
        servers.append(dict(job=name, batch=batch, variant=variant, version=version, jar=jar, paper=PAPER,
                            count=count, bodyCount=body[1] if body else "", bodyFar=body[2] if body else "",
                            longer=body[3] if body else "", args=" ".join(args),
                            **{file.split(".")[0]+"SHA": digest(path/file) for file in files if (path/file).is_file()}))
        print("Collected", name, count, flush=True)
    out.mkdir(parents=True, exist_ok=True)
    for key, rows in stores.items():
        (out / (key + ".csv.gz")).write_bytes(zipped(csv_text(rows)))
    (out / "servers.csv").write_text(csv_text(servers), encoding="utf8", newline="\n")

def groups(rows, key):
    result = defaultdict(list)
    for r in rows:
        result[key(r)].append(r)
    return result


def as_num(s):
    return None if s in ("", None) else float(s)


def timing(job, spec, rows):
    expect = {(i, scene, tick) for scene in spec.scenes.split(",") for i in range(spec.cycles)
              for tick in range(1, length(job, scene))}
    require(len(rows) == len(expect) and
            {(int(r["cycle"]), r["scene"], int(r["tick"])) for r in rows} == expect, job)
    require(all(min(int(t["aiNanos"]), int(t["serverNanos"])) >= 0 for t in rows), job)


def audit(out):
    raw = {name: list(read_rows(out / (name + ".csv.gz"))) for name in ARCHIVES}
    servers = list(read_rows(out / "servers.csv"))
    require([s["job"] for s in servers] == list(PLANS), "missing or reordered servers")
    index = {name: groups(rows, lambda r: r["job"]) for name, rows in raw.items()}
    used = defaultdict(set)
    for server in servers:
        job = server["job"]
        batch, variant, args = PLANS[job]
        version = VERSIONS[variant]
        require(server["variant"] == variant and server["batch"] == batch and server["version"] == version
                and server["jar"] == COMPONENT_HASHES.get(variant,HASHES[version]) and server["paper"] == PAPER
                and server["args"] == " ".join(args), (job, "server"))
        key = (batch if batch in ("body", "defense", "guard") else "mobs" if batch in DUELS else "trials")
        vals = index[key][job]
        used[key].add(job)
        require(len(vals) == int(server["count"]), job)
        if batch in DUELS:
            n = int(args[args.index("--repeat")+1])
            require(len(vals) == n*(4 if key == "mobs" else 8) and
                    len(set(map(group_key, vals))) == len(vals) and
                    set(Counter(r["scene"] for r in vals).values()) == {n}, job)
            if key == "body":
                require(int(server["bodyFar"]) == 0 and int(server["bodyCount"]) > 0, (job, "range"))
            continue
        expected = fields(job)
        require(len(vals) == len(expected) and {(r["scene"], int(r["run"])) for r in vals} == expected, job)
        if batch == "guard":
            continue
        used["hits"].add(job)
        used["starts"].add(job)
        if "--timing" in args:
            used["timing"].add(job)
            timing(job, BATCHES[batch], index["timing"][job])
        if "--frames" in args:
            used["movement"].add(job)
            motion = index["movement"][job]
            require(len(motion) == len(expected) and
                    {(r["scene"], int(r["run"])) for r in motion} == expected and
                    all(int(r["samples"]) == length(job, r["scene"]) for r in motion), (job, "frames"))
    for key, jobs in index.items():
        require(set(jobs) == used[key], (key, set(jobs) ^ used[key]))
    keys = set(map(group_key, raw["trials"]))
    require(set(map(group_key, raw["starts"])) == keys and
            set(map(group_key, raw["hits"])) <= keys, "unknown actor or event")
    return raw


def records(raw):
    actors = groups(raw["starts"], group_key)
    hits = groups(raw["hits"], group_key)
    motion = {group_key(r): r for r in raw["movement"]}
    for trial in raw["trials"]:
        key = group_key(trial)
        job, scene, run = key
        batch, variant, args = PLANS[job]
        spec = BATCHES[batch]
        cooldown = int(spec.option("--attack-ticks", 18))
        stop = length(job, scene)
        names = {a["actor"]: a for a in actors[key]}
        wolves = {n for n in names if n.startswith("W")}
        mobs = {n for n in names if n.startswith("M")}
        pack = {"HUSKTRIO":3,"HUSKGROUP":3,"HUSKSWAP":2,"HUSKFLANK":2}.get(scene,1)
        foes = {"HUSKPAIR":2,"HUSKGROUP":3,"HUSKSWAP":2,"HUSKFLANK":3}.get(scene,1)
        require(len(names)==len(actors[key]) and len(wolves)==pack and len(mobs)==foes, (key,"roster"))
        species = {"AXECHASE": "VINDICATOR", "ZOMBIECHASE": "ZOMBIE"}.get(scene, "HUSK")
        require(all(names[w]["type"] == "WOLF" for w in wolves)
                and all(names[m]["type"] == species for m in mobs), (key, "species"))
        if scene in ROUTE:
            require(float(names["M1"]["speed"]) == 0, (key, "speed"))
        riders = sum(names[m]["mount"] == "CHICKEN" for m in mobs)
        mode = spec.option("--mount", "original")
        require(all(names[m]["mount"] in ("-", "CHICKEN") for m in mobs)
                and (mode == "original" or (mode == "jockey") == bool(riders)), (key, "mount"))
        bites, hurt, owner, other, killed, intervals, distances = [], [], [], [], [], [], []
        prev = {}
        last = 0
        for h in hits[key]:
            t = int(h["serverTick"])
            require(last <= t <= stop and 1 <= t and t - int(h["tick"]) in (0, 1)
                    and float(h["damage"]) >= 0, (key, h))
            last = t
            attacker, victim = h["from"], h["to"]
            if attacker in wolves and victim in mobs:
                require(h["cause"] == "ENTITY_ATTACK" and float(h["damage"]) > 0, (key, h))
                if attacker in prev:
                    intervals.append(t - prev[attacker])
                prev[attacker] = t
                distances.append(math.dist([float(h[d]) for d in "xyz"], [float(h["t"+d]) for d in "xyz"]))
                bites.append(t)
                if float(h["damage"]) >= float(h["hp"]) - 1e-4:
                    killed.append((victim, t))
            elif attacker in mobs and victim in wolves:
                hurt.append(t)
            elif attacker in mobs and victim == "P":
                owner.append(t)
            else:
                other.append(h)
        require(not intervals or min(intervals) >= cooldown, (key, "interval", intervals))
        # Event coordinates are independently rounded to the nearest 1e-4 per axis.
        require(not distances or max(distances) <= 1.9 + math.sqrt(3)*1e-4, (key, "reach", distances))
        require(len(set(n for n, t in killed)) == len(killed), (key, "double kill"))
        mob_bites = len(bites)
        require(mob_bites == int(trial["bites" if scene in ROUTE else "shots"]), (key, "bites"))
        received = [h for h in hits[key] if h["to"] in wolves]
        require(len(received) == int(trial["wolfHits"])+int(trial["allyHits"]) and
                sum(h["to"] == "P" for h in hits[key]) == int(trial["ownerHits"]), (key, "hits"))
        if scene not in ROUTE:
            require(abs(sum(float(h["damage"]) for h in received) - float(trial["packDamage"]))
                    <= .001 + len(received)*.0001, (key, "damage"))

        first = bites[0] if bites else None
        match40 = first is not None and first+39 < stop
        move = motion.get(key, {})
        # A matched window starts with the tick of the first bite, irrespective of actor order within a tick.
        before = [t for t in owner if first is None or t < first]
        ownhits = len(owner)
        post = [t - max(i for i in bites if i <= t) for t in hurt if first is not None and t >= first]
        yield dict(job=job, scene=scene, run=run, cycle=(run-spec.offset)//spec.lanes,
                   riders=riders, bite=first, bites=mob_bites, w=len(hurt), p=ownhits,
                   wDamage=sum(float(h["damage"]) for h in received if h["from"] in mobs),
                   pDamage=sum(float(h["damage"]) for h in hits[key] if h["to"]=="P" and h["from"] in mobs),
                   kills=len(killed), clear=int(len(killed) == len(mobs)),
                   clearTick=killed[-1][1] if len(killed) == len(mobs) else None,
                   lost=int(trial["lost"]), ownerLoss=int(trial["self"]), ports=int(trial["ports"]),
                   other=len(other), wolfOther=len(received)-len(hurt), pBefore=len(before),
                   lateReturn=int(bool(killed) and len(killed) == len(mobs) and
                                  int(trial["firstPort"]) > killed[-1][1]),
                   pNonzero=sum(h["to"]=="P" and h["from"] in mobs and float(h["damage"])>0 for h in hits[key]),
                   wNonzero=sum(h["to"] in wolves and h["from"] in mobs and float(h["damage"])>0 for h in hits[key]),
                   pSame=sum(t == first for t in owner), p2=sum(t <= 2 for t in owner),
                   wBefore=len(hurt)-len(post), wSame=post.count(0), wEarly=sum(1<=dt<=12 for dt in post),
                   wFirst=sum(first is not None and 0 <= t-first < 18 for t in hurt),
                   w40=sum(first <= t < first+40 for t in hurt) if match40 else None,
                   # RouteLane originally closed in the scheduler before entity movement at tick 170.
                   w170=sum(int(h["tick"]) < 170 for h in received if h["from"] in mobs),
                   b170=sum(int(h["tick"]) < 170 for h in hits[key] if h["from"] in wolves and h["to"] in mobs),
                   maxReach=max(distances, default=None), minGap=min(intervals, default=None),
                   order=as_num(move.get("firstOrder")), leaps=as_num(move.get("leaps")),
                   closeCooling=as_num(move.get("closeCooling")),
                   crossed=as_num(move.get("crossed")), crossWait=as_num(move.get("crossWait")),
                   longestWait=as_num(move.get("longestWait")),
                   progress11=round(float(move["startGap"])-float(move["gap11"]), 4) if move.get("gap11") else None,
                   side11=as_num(move.get("side11")), burns=int(trial["burnTicks"]), lava=int(trial["lavaTicks"]))


def stat(seq, func=median, decimals=3):
    a = [x for x in seq if x is not None]
    return round(func(a), decimals) if a else ""


def percentile(a, q):
    return sorted(a)[max(0, math.ceil(len(a)*q)-1)]


def subset(rows):
    yield "ALL", rows
    yield from groups(rows, lambda r: r["scene"]).items()


def aggregate(rows):
    def tot(key):
        return stat((r[key] for r in rows), sum, 4)

    def med(key):
        return stat((r[key] for r in rows))

    return dict(n=len(rows), riders=tot("riders"),
                assigned=sum((r["order"] or -1) >= 0 for r in rows) if rows[0]["order"] is not None else "",
                order=stat([r["order"] for r in rows if (r["order"] or -1) >= 0]),
                engaged=sum(r["bite"] is not None for r in rows), bite=med("bite"),
                bite90=stat((r["bite"] for r in rows), lambda a: percentile(a, .9)), bites=tot("bites"),
                w=tot("w"), p=tot("p"), wNonzero=tot("wNonzero"), pNonzero=tot("pNonzero"), wDamage=tot("wDamage"), pDamage=tot("pDamage"),
                wZero=sum(not r["w"] for r in rows), pZero=sum(not r["p"] for r in rows),
                wBefore=tot("wBefore"), wSame=tot("wSame"), wEarly=tot("wEarly"),
                wFirst=tot("wFirst"), pBefore=tot("pBefore"), pSame=tot("pSame"), p2=tot("p2"),
                kills=tot("kills"), clear=tot("clear"), clearTick=med("clearTick"),
                losses=tot("lost"), ownerLoss=tot("ownerLoss") if rows[0]["scene"] not in ROUTE else "",
                ports=tot("ports"), afterClear=tot("lateReturn"), leaps=tot("leaps"), closeCooling=tot("closeCooling"),
                crossed=tot("crossed"), crossWait=tot("crossWait"),
                wait20=sum((r["longestWait"] or 0)>=20 for r in rows),
                maxWait=stat((r["longestWait"] for r in rows), max),
                w170=tot("w170"), b170=tot("b170"),
                n40=sum(r["w40"] is not None for r in rows), w40=tot("w40"),
                progress11=med("progress11"), side11=med("side11"),
                burns=tot("burns"), lava=tot("lava"), other=tot("other"), wolfOther=tot("wolfOther"),
                maxReach=stat((r["maxReach"] for r in rows), max, 6),
                minGap=stat((r["minGap"] for r in rows), min))


def summaries(grouped):
    for job, all_rows in grouped.items():
        for label, rows in subset(all_rows):
            yield dict(job=job, scene=label, **aggregate(rows))
    natural = [r for k in grouped if k.startswith("natural") for r in grouped[k]]
    if natural:
        for count, rows in sorted(groups(natural, lambda r: r["riders"]).items()):
            yield dict(job="natural81", scene="JOCKEY" if count else "FOOT", **aggregate(rows))


def paired(grouped):
    # Identical lane IDs/starting scripts, not identical Minecraft random draws.
    for batch, spec in BATCHES.items():
        if batch == "guard":
            continue
        for v, u in (("80","81"), ("80","old"), ("81","old"), ("81","82"), ("81","off"), ("off","82"),
                     ("off","early"), ("off","space"), ("early","82"), ("space","82"), ("skip","82"),
                     ("native","82"), ("queue","82"), ("prepack","82"),
                     ("prepack","repeatAI"), ("81","repeatAI"), ("repeatAI","82")):
            old, new = batch+v, batch+u
            if old not in grouped or new not in grouped:
                continue
            other = {(r["scene"],r["run"]): r for r in grouped[new]}
            for scene, rows in subset(grouped[old]):
                pairs = [(r, other[r["scene"],r["run"]]) for r in rows]
                for key in ("bite","w","p","clear","w40","w170","b170","crossWait"):
                    diffs = [(a["cycle"], b[key]-a[key]) for a, b in pairs
                             if a[key] is not None and b[key] is not None]
                    if not diffs:
                        continue
                    scores = [d for c, d in diffs]
                    batches = [sum(d for c, d in g) for g in groups(diffs, lambda x: x[0]).values()]
                    yield dict(a=old, b=new, scene=scene, metric=key, pairs=len(scores),
                               lower=sum(d<0 for d in scores), equal=scores.count(0), higher=sum(d>0 for d in scores),
                               total=sum(scores), mean=round(mean(scores), 4), median=median(scores),
                               cycles=len(batches), down=sum(d<0 for d in batches), tie=batches.count(0),
                               up=sum(d>0 for d in batches), minCycle=min(batches), maxCycle=max(batches))


def regressions(raw):
    for task in ("guard","body","defense","mobs"):
        for job, data in groups(raw[task], lambda r:r["job"]).items():
            for scene, rows in subset(data):
                def numbers(k):
                    return [float(r[k]) for r in rows if r.get(k)]

                info = dict(job=job, scene=scene, n=len(rows))
                for k in ("ownerHits", "wolfHits", "hitsBeforeBite", "bites", "ports", "falls",
                          "treatmentBites", "lost", "wolfDamage"):
                    info[k] = stat(numbers(k), sum)
                for k in ("firstTarget", "firstBite", "interval"):
                    valid = [x for x in numbers(k) if x >= 0]
                    info[k] = stat(valid)
                    info[k+"N"] = len(valid) if numbers(k) else ""
                for k in ("away", "push", "pushDot", "attackDot"):
                    info[k] = stat(numbers(k), mean, 4)
                yield info


def durations(raw):
    for job, rows in groups(raw["timing"], lambda r:r["job"]).items():
        for scene, data in subset(rows):
            for column in ("aiNanos", "serverNanos"):
                values = [int(r[column])/1e6 for r in data]
                yield dict(job=job, scene=scene, component=column.removesuffix("Nanos"), n=len(values),
                           medianMs=round(median(values), 5), p95Ms=round(percentile(values,.95),5),
                           p99Ms=round(percentile(values,.99),5), meanMs=round(mean(values),5),
                           maxMs=round(max(values),5), over50=sum(v>50 for v in values))

def alignment(raw, grouped):
    roster = groups(raw["starts"], group_key)

    def fingerprint(key, fields):
        return sorted(tuple(r[k] for k in ("actor", "type", "mount", *fields)) for r in roster[key])

    for batch, spec in BATCHES.items():
        versions = [v for v in spec.versions.split() if batch+v in grouped]
        if "81" not in versions:
            continue
        a = batch+"81"
        population = {(r["scene"],r["run"]):r for r in grouped[a]}
        for v in versions:
            if v=="81":
                continue
            b = batch+v
            for name, series in subset(grouped[b]):
                same = []
                mismatched = Counter()
                for row in series:
                    start = row["scene"],row["run"]
                    k, h = (a,*start),(b,*start)
                    ok = True
                    for test, fields in [("position", ("x","y","z")),
                                         ("speedHp", ("speed","hp")), ("resist", ("knockResist",))]:
                        if fingerprint(k, fields) != fingerprint(h, fields):
                            mismatched[test] += 1
                            if test == "position":
                                ok = False
                            if spec.option("--mount", "original") == "paired":
                                raise ValueError((batch, test, k, h, roster[k], roster[h]))
                    if ok:
                        same.append((population[start],row))
                yield dict(a=a,b=b,scene=name,n=len(series),sameStart=len(same),
                           differentStart=mismatched["position"],differentSpeedOrHp=mismatched["speedHp"],
                           differentResistance=mismatched["resist"],
                           wA=sum(x["w"] for x,y in same),wB=sum(y["w"] for x,y in same),
                           pA=sum(x["p"] for x,y in same),pB=sum(y["p"] for x,y in same),
                           worseW=sum(y["w"]>x["w"] for x,y in same),worseP=sum(y["p"]>x["p"] for x,y in same))


def derived(out):
    raw = audit(out)
    details = list(records(raw))
    grouped = groups(details, lambda r: r["job"])
    totals = list(summaries(grouped))
    for label in ("HUSKMOAT","HUSKBAR","HUSKREST","HUSKLOW"):
        for r in totals:
            if r["scene"] == label:
                require(r["bites"] == 0, (r["job"], label, "unexpected bite"))
    for r in raw["guard"]:
        require(not int(r["treatmentBites"]), (r["job"], r["scene"], r["run"], "curing"))
    for r in raw["body"]:
        require(int(r["interval"]) < 0 or int(r["interval"]) >= 18, r)

    for code in COMPONENTS:
        require(code in COMPONENT_HASHES, code)
    files = {"per-run.csv.gz": csv_text(details), "summary.csv": csv_text(totals),
             "paired.csv": csv_text(list(paired(grouped))),
             "alignment.csv": csv_text(list(alignment(raw,grouped))), "checks.csv": csv_text(list(regressions(raw))),
             "cost.csv": csv_text(list(durations(raw)))}
    print(f'{len(PLANS)} servers, {len(raw["trials"])} entry trials, {len(raw["hits"])} damage events, '
          f'{sum(len(raw[k]) for k in ("guard","mobs","defense","body"))} regression trials.')
    for r in totals:
        if r["scene"] == "ALL" and r["job"] in {"paired81","paired82","pairedoff","holdout81","holdout82"}:
            print(r["job"], {k:r[k] for k in ("n","bite","w","p","clear","maxReach","minGap")})
    return files


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--collect", type=Path, metavar="JOBS", help="Original job folders produced by entry.py")
    p.add_argument("--out", type=Path, default=HERE, help="Destination, or folder with collected data")
    mode = p.add_mutually_exclusive_group()
    mode.add_argument("--write", action="store_true", help="Write the derived tables")
    mode.add_argument("--check", action="store_true", help="Verify the derived tables (default)")
    a = p.parse_args()
    if a.collect:
        if not a.write:
            p.error("--collect also requires --write")
        collect(a.collect, a.out)
    for name, value in derived(a.out).items():
        path = a.out / name
        if a.write:
            path.write_bytes(zipped(value) if name.endswith(".gz") else value.encode("utf-8"))
        else:
            op = gzip.open if name.endswith(".gz") else open
            with op(path, "rt", encoding="utf-8") as f:
                require(f.read() == value, name + " is stale")
    print("All checks passed.")


if __name__ == "__main__":
    main()
