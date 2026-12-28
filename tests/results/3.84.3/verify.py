"""Rebuild the comparison from event records. No server, RNG reconstruction or external packages."""
import argparse
from collections import Counter, defaultdict
import csv
import gzip
import hashlib
import io
from itertools import groupby
import math
from pathlib import Path
import sys
from cohorts import CHAINS, chain_stats, group_rows
import spear_checks
import travel

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(ROOT / "tests/paper/field"))
from retreat import release
from retreat import CASES, MOBS, REGRESSION, SPEARS, jobs

MOVES = "SIDE PASS_OWNER AXIS RESTART RETURNING EXIT HOLD RESCUE SPEAR INSIDE PULL FLANK PRESS RUN_WITH DROP".split()
TOTALS = ("ownerHits ownerDamage ownerDeaths wolfHits wolfDamage wolfDeaths multi repeat before "
          "returnHits bites kills cleared ports burns lava falls").split()


def read(path):
    with (gzip.open if path.suffix == ".gz" else open)(path, "rt", encoding="utf8") as f:
        yield from csv.DictReader(f)


def digest(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def save_or_check(path, rows, write):
    out = io.StringIO()
    w = csv.DictWriter(out, fieldnames=rows[0].keys(), lineterminator="\n")
    w.writeheader()
    w.writerows(rows)
    if write:
        with path.open("x", encoding="utf8", newline="") as f:
            f.write(out.getvalue())
    elif path.read_text(encoding="utf8") != out.getvalue():
        raise ValueError(f"Mismatch in {path.name}")


def key(row):
    return row["scene"], int(row["run"])


class Stream:
    """Input is in manifest order. Keep only one experiment in memory."""
    def __init__(self, folder, name):
        path = folder / (name + ".csv.gz")
        self.groups = groupby(read(path) if path.exists() else (), key=lambda r: r["job"])
        self.head = next(self.groups, None)

    def take(self, job):
        rows = defaultdict(list)
        if self.head and self.head[0] == job:
            for r in self.head[1]:
                rows[key(r)].append(r)
            self.head = next(self.groups, None)
        return rows


def count(flags):
    return len(flags[0].split(",")) * int(flags[flags.index("--repeat")+1]) * int(flags[flags.index("--cycles")+1])


def margin(port):
    assert port["floor"] == "STONE" and port["feet"] == port["head"] == "AIR"
    assert port["hunter"].startswith("M") and port["aim"] == port["actor"]
    x, z, ox, oz, mx, mz = (float(port[n]) for n in ("x", "z", "ox", "oz", "mx", "mz"))
    dx, dz = mx - x, mz - z
    length = math.hypot(dx, dz)
    t = min(1, max(0, ((ox-x)*dx+(oz-z)*dz)/length**2))
    assert 4.4998 <= length <= 9.0002
    assert math.hypot(ox-mx, oz-mz) >= max(8, length+1.5) - .0002
    return math.hypot(ox-x-t*dx, oz-z-t*dz)


def measure(job, label, records, gap):
    r, = records["trials"][label]
    hits = records["hits"][label]
    deaths = set()
    opponents = {x["actor"] for x in records["starts"][label]
                 if x["actor"].startswith("M") and x["type"] != "ZOMBIE_HORSE"}
    killed = set()
    landed, last, counts = {}, {}, Counter()
    first, all_moves, rescues = {}, set(), set()
    nearest, shortest, farthest, clearance = 999, 999, 0, 999
    vals = Counter()
    for h in hits:
        a, b, t = h["from"], h["to"], int(h["serverTick"])
        damage = float(h["damage"])
        if b.startswith("W"):
            counts[b] += 1
            vals["wolfHits"] += 1
            vals["wolfDamage"] += damage
            vals["multi"] += counts[b] == 3
            vals["repeat"] += counts[b] > 1
            vals["before"] += b not in last
            if (b, a) in landed and t-landed[b, a] >= gap and 0 <= t-last[b] < gap:
                vals["returnHits"] += 1
        if b == "P":
            vals["ownerHits"] += 1
            vals["ownerDamage"] += damage
            nearest = min(nearest, t)
        if (b.startswith(("W", "M")) or b == "P") and damage >= float(h["hp"]) > 0:
            deaths.add(b)
        if a.startswith("W") and b.startswith("M"):
            if b in opponents and damage >= float(h["hp"]) > 0:
                killed.add(b)
            vals["bites"] += 1
            shortest = min(shortest, t-last.get(a, -999))
            last[a] = landed[a, b] = t
            reach = math.sqrt(sum((float(h[x])-float(h["t"+x]))**2 for x in "xyz"))
            farthest = max(farthest, reach)
    assert shortest >= gap and farthest <= 1.9002, (job, label, shortest, farthest)
    victims = frozenset(a for a in deaths if a.startswith("W"))
    # Entity.isDead() also covers removed actors. Credit only a lethal bite in the event log.
    vals.update(wolfDeaths=len(victims), ownerDeaths=int("P" in deaths), cleared=int(bool(opponents) and opponents == killed),
                kills=len(killed), ports=int(r["ports"]),
                burns=int(r["burnTicks"]), lava=int(r["lavaTicks"]), falls=int(r["fallTicks"]))
    for k, value in dict(ownerHits=r["ownerHits"], wolfHits=int(r["wolfHits"])+int(r["allyHits"]),
                         ownerDeaths=r["self"], wolfDeaths=r["lost"], bites=r["shots"],
                         ownerDamage=r["ownerDamage"], wolfDamage=r["packDamage"]).items():
        assert abs(vals[k]-float(value)) <= .01, (job, label, k, vals[k], value)
    for action in records["actions"][label]:
        name, tick, age = action["defenseMove"], int(action["at"]), int(action["defenseAge"])
        assert name in MOVES and 0 <= age <= 4 and tick == int(action["tick"]) - age
        what = (name, tick, action["actor"])
        assert what not in all_moves
        all_moves.add(what)
        first[name] = min(first.get(name, tick), tick)
        if name == "RESCUE":
            rescues.add((tick, action["actor"]))
    if job.endswith("-84"):
        ports = records["ports"][label]
        # Legacy trial counters concern the first pet only.
        assert sum(p["actor"] == "W" for p in ports) == vals["ports"], (job, label, vals["ports"], ports)
        for p in ports:
            mark = (int(p["serverTick"]), p["actor"])
            if mark in rescues:
                clearance = min(clearance, margin(p))
                rescues.remove(mark)
        assert not rescues and clearance >= 3.7498, (job, label, rescues, clearance)
    return dict(stats=vals, victims=victims, moves=first, firstOwner=nearest, shortest=shortest,
                farthest=farthest, clearance=clearance)


def values(rows):
    return sorted(tuple(v for k, v in r.items() if k not in ("job", "scene", "run")) for r in rows)


def compare(folder, manifest):
    tables = {name: Stream(folder, name) for name in ("trials", "hits", "actors", "starts", "actions", "ports")}
    weapon_streams = {n: Stream(folder, n) for n in ("weapons", "strikes", "contacts", "aspects", "jumps")}
    summary, scenes, changes, moves, spear_rows = [], [], [], [], []
    diffs = folder / "differences.csv"
    frames = {(r["job"], key(r)): r for r in read(diffs)} if diffs.exists() else {}
    for m in manifest:
        job, name, tag = m["job"], m["case"], m["tag"]
        if name not in CASES:
            continue
        argv = CASES[name]
        gap = int(argv[argv.index("--attack-ticks")+1]) if "--attack-ticks" in argv else 18
        records = {k: s.take(job) for k, s in tables.items()}
        for k, rows in records.items():
            assert sum(map(len, rows.values())) == int(m["moves" if k == "actions" else k] or 0), (job, k)
            assert rows.keys() <= records["trials"].keys()
        if name in SPEARS:
            weapons(m, weapon_streams, records, spear_rows)
        labels = sorted(records["trials"])
        assert len(labels) == count(argv)
        assert all(records["starts"][k] for k in labels)
        assert bool(records["actors"]) == ("--actor-seed" in argv)
        samples = {k: measure(job, k, records, gap) for k in labels}
        if tag == "83":
            old, ref = samples, records
        assert samples.keys() == old.keys()
        same, raw, deaths = set(), set(), {}
        for k in labels:
            if values(ref["starts"][k]) == values(records["starts"][k]):
                same.add(k)
            if values(ref["hits"][k]) == values(records["hits"][k]):
                raw.add(k)
            assert values(ref["actors"][k]) == values(records["actors"][k]), (job, k)
            a, b = old[k], samples[k]
            deaths[k] = b["victims"] - a["victims"]
            left, right = a["stats"], b["stats"]
            if tag == "83" or (a["victims"] == b["victims"] and all(
                    abs(left[x]-right[x]) < .001 for x in ("ownerHits", "ownerDeaths", "ownerDamage"))):
                continue
            frame = frames[job, k]
            first = sorted((t, label) for label, t in b["moves"].items())
            changes.append(dict(job=job, scene=k[0], run=k[1], startMatch=int(k in same),
                                hits83=left["ownerHits"], hits=right["ownerHits"],
                                damage83=round(left["ownerDamage"], 3), damage=round(right["ownerDamage"], 3),
                                death83=left["ownerDeaths"], death=right["ownerDeaths"],
                                lost83="|".join(sorted(a["victims"])), lost="|".join(sorted(b["victims"])),
                                newLost="|".join(sorted(deaths[k])), frame=frame["firstFrame"], actor=frame["actor"],
                                firstOwnerHit="" if b["firstOwner"] == 999 else b["firstOwner"],
                                firstMove=first[0][0] if first else "", move=first[0][1] if first else ""))
        if "--actor-seed" in argv:
            assert len(same) == len(labels), (job, len(same), len(labels))
        for scene, group in [("ALL", labels), *[(s, list(g)) for s, g in groupby(labels, lambda k:k[0])]]:
            totals = {x: round(sum(samples[k]["stats"][x] for k in group), 3) for x in TOTALS}
            def dif(metric, sign=1, zero=False):
                return sum(sign * (samples[k]["stats"][metric] - old[k]["stats"][metric]) > .001
                           and (not zero or not old[k]["stats"][metric]) for k in group)
            row = dict(job=job, scene=scene, n=len(group), startsEqual=len(same.intersection(group)),
                       hitsEqual=len(raw.intersection(group)), **totals, ownerMore=dif("ownerHits"),
                       ownerLess=dif("ownerHits",-1), newOwnerHits=dif("ownerHits",zero=True),
                       moreDamage=dif("ownerDamage"), newOwnerDeaths=dif("ownerDeaths"),
                       savedOwner=dif("ownerDeaths",-1), newWolfDeaths=sum(len(deaths[k]) for k in group),
                       savedWolves=sum(len(old[k]["victims"]-samples[k]["victims"]) for k in group),
                       wolfMore=dif("wolfHits"), wolfLess=dif("wolfHits",-1),
                       maxReach=round(max(samples[k]["farthest"] for k in group), 5),
                       minGap=min(samples[k]["shortest"] for k in group))
            if row["minGap"] == 999:
                row["minGap"] = ""
            (summary if scene == "ALL" else scenes).append(row)
        if tag == "84":
            for name_move in MOVES:
                active = [v for v in samples.values() if name_move in v["moves"]]
                if not active:
                    continue
                assert "--old-entry" not in argv
                if name_move == "RESCUE":
                    assert name != "norescue"
                moves.append(dict(job=job, move=name_move, trials=len(active),
                                  ownerHits=sum(t["stats"]["ownerHits"] for t in active),
                                  wolfDeaths=sum(t["stats"]["wolfDeaths"] for t in active),
                                  minClearance=round(min(t["clearance"] for t in active), 3) if name_move=="RESCUE" else ""))
    for stream in [*tables.values(), *weapon_streams.values()]:
        assert stream.head is None
    return {"summary": summary, "scenes": scenes, "changes": changes, "moves": moves, "spears": spear_rows}



def calibration(folder, manifest):
    path = folder / "calibration.csv"
    if not any(m["case"] == "calibration" for m in manifest):
        return {}
    results = []
    distances = [.3, .5, .65, .69, .71, .85, .99, 1.1, 1.5, 2, 2.5, 2.7, 3]
    for m in manifest:
        if m["case"] != "calibration":
            continue
        data = [r for r in read(path) if r["job"] == m["job"]]
        assert len(data) == int(m["trials"]) == 130
        if m["tag"] == "83":
            reference = values(data)
        assert reference == values(data)
        for scene in ("IRONCHECK", "GOLDCHECK"):
            gold = scene == "GOLDCHECK"
            for speed in (-6, -2, 0, 4, 7):
                group = [r for r in data if r["scene"] == scene and float(r["receiving"]) == speed]
                assert sorted(float(r["centre"]) for r in group) == distances
                n = 0
                for r in group:
                    centre, forward, width, near, far, pad, base, factor, loss = (
                        float(r[x]) for x in "centre forward width min max margin base factor hpLost".split())
                    assert (forward, near, far, pad) == (4, 1, 2.25, .125)
                    assert (base, round(factor, 2)) == ((5, .70) if gold else (3, .95))
                    relative = max(0, forward-speed)
                    # For these horizontal samples the unexpanded box crosses the segment at
                    # .71 .. 2.50. Movement of the segment itself was held at zero in this fixture.
                    touch = centre+width/2 >= near and centre-width/2 <= far
                    expected = base+math.floor(factor*relative) if relative and touch else 0
                    assert loss == expected, (m["job"], r)
                    n += loss > 0
                results.append(dict(job=m["job"], scene=scene, receiving=speed, relative=relative, contacts=n,
                                    lossAt1_5=next(x["hpLost"] for x in group if x["centre"] == "1.5")))
    return {"ranges": results}


def weapon_trial(job, label, tables):
    scene, _ = label
    weapon, = tables["weapons"][label]
    rider, pig, blade = scene.startswith("RIDER"), scene.startswith("PIG"), scene.endswith("BLADE")
    enemy = weapon["enemy"]
    actor = {r["actor"]:r for r in tables["starts"][label]}
    assert actor[enemy]["type"] == ("PIGLIN" if pig else "ZOMBIE")
    assert weapon["weapon"] == ("GOLDEN" if pig else "IRON") + ("_SWORD" if blade else "_SPEAR")
    if rider:
        assert actor[enemy]["mount"] == actor[weapon["mount"]]["type"] == "ZOMBIE_HORSE"
        assert int(weapon["mounted"]) == int(weapon["alive"]) > 0
    else:
        assert actor[enemy]["mount"] == weapon["mount"] == "-" and not int(weapon["mounted"])
    # Natural AI sometimes abandons a distant target. Keep those trials and count
    # actual raises independently of equipped weapons, including zero-contact runs.
    raised = int(weapon["uses"]) > 0
    assert raised == (int(weapon["using"]) > 0) == (int(weapon["firstUse"]) >= 0)
    assert not (raised and blade)
    on_mount = sum(r["from"].startswith("W") and r["to"] == weapon["mount"] for r in tables["hits"][label])
    assert int(weapon["horseBites"]) == (on_mount if rider else 0)
    stats = Counter(uses=int(weapon["uses"]), raised=int(weapon["using"]) > 0, mounted=int(weapon["mounted"]),
                    alive=int(weapon["alive"]), horseBites=int(weapon["horseBites"]))
    for h in tables["hits"][label]:
        if h["from"] != enemy and h["to"].startswith("W"):
            stats["otherWolfHits"] += 1
            stats["otherWolfDamage"] += float(h["damage"])
            stats["otherWolfDeaths"] += float(h["damage"]) >= float(h["hp"]) > 0
        if h["from"] != enemy and h["to"] == "P":
            stats["otherOwnerHits"] += 1
    strikes = tables["strikes"][label]
    # Match even collateral hits, which can arrive on the same tick as a hit on the intended target.
    hits = Counter((h["serverTick"], h["from"], h["to"], round(float(h["damage"]), 3))
                   for h in tables["hits"][label] if h["from"] == enemy)
    points = {(r["serverTick"], r["attacker"], r["victim"]): r for r in tables["contacts"][label]}
    assert len(points) == len(tables["contacts"][label])
    stats.update(chain_stats(strikes, tables["hits"][label], points))
    for r in strikes:
        tick, source, victim = mark = (r["serverTick"], r["attacker"], r["victim"])
        assert source == enemy and r["held"] == weapon["weapon"] and r["vehicle"] == weapon["mount"]
        hits[(*mark, round(float(r["damage"]), 3))] -= 1
        assert r["damageType"] == ("mob_attack" if blade else "spear")
        stats["ownerHits" if victim == "P" else "wolfHits"] += 1
        stats["ownerWhileWolfTarget"] += victim == "P" and r["target"].startswith("W")
        if blade:
            continue
        assert raised and r["held"] == r["active"]
        c = points.pop(mark)
        # Recompute the owner's displacement and its projection from the two
        # sampled positions, including the tick after the scripted input stops.
        step = tuple(float(c["ownerD"+a]) for a in "XYZ")
        direction = tuple(float(c["look"+a]) for a in "XYZ")
        assert abs(math.hypot(*direction)-1) < .0001
        for axis, delta in zip("XYZ", step):
            assert abs(float(c["cur"+axis])-float(c["prev"+axis])-delta) < .0001
        if victim == "P":
            projected = sum(v*d for v,d in zip(step,direction))*20
            assert abs(projected-float(c["receiving"])) < .0001, (job, label, mark)
            stats["ownerMoving"] += math.hypot(*step) > .001
            stats["ownerStationary"] += math.hypot(*step) <= .001
            stats["ownerApproaching"] += projected < -.1
            stats["ownerSeparating"] += projected > .1
            stats["ownerRaw"] += float(c["raw"])
        assert (int(c["elapsed"]) == int(r["elapsed"]) >= int(c["delay"]) == (14 if pig else 12))
        speed = max(0, float(c["forward"])-float(c["receiving"]))
        assert speed == float(c["relative"])
        assert (float(c["base"]), round(float(c["factor"]), 2)) == ((5, .70) if pig else (3, .95))
        predicted = float(c["base"])+math.floor(speed*float(c["factor"]))
        assert float(c["raw"]) == predicted, (job, label, mark, predicted, c)
        assert abs(float(c["finalDamage"])-float(r["damage"])) <= .0001
        assert float(c["min"]) == 1 and float(c["margin"]) == .125
        assert float(c["front"]) >= float(c["min"]) - math.sqrt(3)*float(c["margin"])
        assert float(c["back"]) <= float(c["max"]) + math.sqrt(3)*float(c["margin"])
        stats["confirmed"] += 1
        stats["originInBody"] += int(c["inside"])
        if victim.startswith("W"):
            stats["intoSpear"] += float(c["receiving"]) < -2.5
            stats["sameDirection"] += float(c["receiving"]) > 2.5
            stats["relativeSum"] += speed
            stats["highSpeed"] += speed >= 8
            stats["wolfRaw"] += predicted
    assert not points and not any(hits.values()), (job, label, hits)
    return stats


def weapons(m, streams, records, summaries):
    job, name = m["job"], m["case"]
    tables = {n:s.take(job) for n,s in streams.items()}
    labels = sorted(tables["weapons"])
    assert len(labels) == int(m["trials"]) == count(SPEARS[name])
    assert all(set(t) <= set(labels) for t in tables.values())
    for n in ("hits", "starts", "actions", "ports"):
        tables[n] = records[n]
    all_stats = {k:weapon_trial(job, k, tables) for k in labels}
    for k in labels:
        all_stats[k].update(spear_checks.position(job, k, tables))
    for scene, group in groupby(labels, lambda k:k[0]):
        group = list(group)
        totals = Counter()
        for k in group:
            totals.update(all_stats[k])
        summaries.append(dict(job=job, scene=scene, n=len(group), **{
            f: round(totals[f], 3) for f in ("raised uses mounted alive horseBites confirmed originInBody "
                                             "ownerHits ownerWhileWolfTarget ownerMoving ownerStationary ownerApproaching "
                                             "ownerSeparating ownerRaw wolfHits relativeSum highSpeed wolfRaw "
                                             "intoSpear sameDirection otherWolfHits otherWolfDamage otherWolfDeaths otherOwnerHits"
                                             ).split() + CHAINS + spear_checks.COLUMNS}))


def extra(folder, manifest):
    totals, diff = [], []
    indexed = {n: list(read(folder / f"{n}.csv")) for n in ("guard", "body", "defense", "mobs", "mob_moves")
               if (folder / f"{n}.csv").exists()}
    for m in manifest:
        job, name, tag = m["job"], m["case"], m["tag"]
        if name not in REGRESSION or name in ("calibration", "pace", "gravity"):
            continue
        table = "mobs" if name in MOBS or name.startswith("group") else name
        trials = {key(r): r for r in indexed[table] if r["job"] == job}
        info = {key(r): r for r in indexed.get("mob_moves", []) if r["job"] == job}
        if name in MOBS:
            assert info.keys() == trials.keys()
            if tag == "83":
                clocks = info
            if "--mob-seed" in REGRESSION[name]:
                for k, r in info.items():
                    assert r["firstID"] == clocks[k]["firstID"] and r["clock"] == clocks[k]["clock"]
                    assert int(r["firstID"]) == 128 + 96 * k[1]
        assert len(trials) == int(m["trials"]) == dict(body=32, guard=384, defense=64, mobs=120)[table]
        if tag == "83":
            base = trials
        assert base.keys() == trials.keys()
        if table == "guard":
            assert not any(int(r["treatmentBites"]) for r in trials.values())
        else:
            assert int(m["far"]) == 0 and sum(int(r["bites"]) for r in trials.values()) == int(m["bodyBites"])
        def score(k, field):
            return int(trials[k].get(field, 0)) - int(base[k].get(field, 0))
        for k in trials:
            if not score(k, "ownerHits") and not score(k, "lost"):
                continue
            track = info.get(k, {})
            diff.append(dict(job=job, scene=k[0], run=k[1], hits83=base[k]["ownerHits"],
                             hits=trials[k]["ownerHits"], lost83=base[k].get("lost",""),
                             lost=trials[k].get("lost",""), firstOwnerHit=track.get("firstOwnerHit",""),
                             firstMove=track.get("firstMove",""), move=track.get("move","")))
        for scene, group in [("ALL",list(trials)), *[(s,list(g)) for s,g in groupby(sorted(trials), lambda k:k[0])]]:
            hits = {field:sum(int(trials[k][field]) for k in group) if field in trials[group[0]] else ""
                    for field in ("ownerHits", "wolfHits", "lost", "bites", "ports")}
            totals.append(dict(job=job, scene=scene, n=len(group), **hits,
                               ownerMore=sum(score(k,"ownerHits")>0 for k in group),
                               ownerLess=sum(score(k,"ownerHits")<0 for k in group),
                               newOwnerHits=sum(score(k,"ownerHits")>0 and int(base[k]["ownerHits"])==0 for k in group),
                               newWolfDeaths=sum(max(0,score(k,"lost")) for k in group),
                               moves=sum(int(info[k]["firstMove"])>=0 for k in group) if info and tag=="84" else ""))
    return {"regression":totals, "regression_changes":diff}


def check(folder, write=False, subset=False):
    manifest = list(read(folder / "servers.csv"))
    expected = [(n, t, v, f) for n,t,v,f in jobs(mode="all")]
    if subset:
        used = {r["case"] for r in manifest}
        expected = [r for r in expected if r[0] in used]
    for m, (n, t, v, flags) in zip(manifest, expected, strict=True):
        assert m["job"] == f"{n}-{t}" and m["tag"] == t and m["case"] == n
        assert m["version"] == release(v) and m["args"].split() == flags
        jar = ROOT / "releases" / f"TrailFang-{release(v)}.jar"
        assert m["sha256"] == digest(jar) == jar.with_suffix(".jar.sha256").read_text().split()[0]
        assert m["paper"] == "26.4-64-main@fa1a15d" and m["java"] == "25"
    tables = compare(folder, manifest) | extra(folder, manifest) | calibration(folder, manifest)
    tables.update(spear_checks.pace(folder, manifest, read))
    tables.update(spear_checks.gravity(folder, manifest, read))
    observed = [m["job"] for m in manifest if m["case"] in travel.CASES and m["tag"] == "84"]
    tables["travel_summary"] = travel.check(folder, read, observed)
    tables.update(group_rows(tables, folder, read))
    for table, rows in tables.items():
        if rows:
            save_or_check(folder / (table+".csv"), rows, write)
    files = sorted([*folder.glob("*.csv"), *folder.glob("*.csv.gz")])
    hashes = "".join(f"{digest(file)}  {file.name}\n" for file in files)
    path = folder / "SHA256SUMS"
    if write:
        with path.open("x", encoding="ascii", newline="") as f:
            f.write(hashes)
    elif hashes != path.read_text(encoding="ascii"):
        raise ValueError("Check SHA256SUMS")
    print(len(manifest), "servers checked")
    for tag in ("83", "84", "aa"):
        sample = [r for r in tables["summary"] if r["job"].endswith("-"+tag)]
        print(tag, "field trials", sum(r["n"] for r in sample), "new wolf deaths",
              sum(r["newWolfDeaths"] for r in sample), "owner increases", sum(r["ownerMore"] for r in sample))
    return tables


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("folder", type=Path, nargs="?", default=HERE)
    p.add_argument("--write", action="store_true", help="Create summaries and checksums in a freshly collected folder")
    p.add_argument("--subset", action="store_true", help="Only verify the cases present in a partial rerun")
    args = p.parse_args()
    check(args.folder, args.write, args.subset)
