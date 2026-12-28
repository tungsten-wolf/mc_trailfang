"""Collect and audit the 3.81.0 field trials. Only synthetic, numeric lane data is exported."""
from collections import defaultdict
import argparse
import csv
import gzip
import hashlib
import io
import json
import math
from pathlib import Path
from statistics import median, mean
import sys

HERE = Path(__file__).resolve().parent
if not (HERE / "navigation.py").is_file():
    sys.path.insert(0, str(HERE.parent.parent / "paper/field"))
from navigation import cases, VERSIONS, BATCHES

HASHES = {"3.80.0": "0fddaea833629ee751c55fabba486654b4ac610389eead7ad629036869371e9c",
          "3.81.0": "4d2b1362c08f9daf64b88659792b747e51795cbf350198891c33a9e4441b77f2"}
BUILD = "26.4-64-main@fa1a15d"
GROUPS = {
    "walk": "FLATROAD SIDEWALK STONEPASS WINDING UNDERPASS WALKAROUND",
    "islands": "RIVERBED RIDGES",
    "fixed": ("BACKTRACK FORKPAD SIDELIP ROOFLIP DOGLEG RISER TURNPIER TRENCH LOWGATE TIPTOE ALPINE "
              "QUARRY LAVAARCH FOUNDRY SPIRALHILL BURIED CLIFFTRAIL BARRICADE CANOPY LIPSTAIR SPLITRAMP TRAPPIER "
              "CARPET TWINLEVEL"),
    "owner": "RETURNING WALKFORK FORKRETURN AIRRETURN CURVEDBANK",
    "terrain-change": ("SWITCHBANK MOVEBRIDGE LOSTLIP CRUMBLE LANDSLIDE BRANCHCUT SHIFTROOF NEWBRIDGE "
                       "DOWSE UNSEAL LATEPIER HOTSWAP"),
    "pack": "PACKPIERS PACKTREK",
    "pursuit": "FORKCHASE HUNTPIER",
    "refuse": "BLINDEND BURNPIT NOBRIDGE LOWARCH OVERGAP NARROWLAVA",
}
REFUSE = set(GROUPS["refuse"].split())
NO_TRAIL = {"HIGH", "TOOWIDE", "CLOSED", "PIT"}
MUTATIONS = set("IGNITE POUR GUSH SCORCH FLASH FAULT TSUNAMI SPARK WALLSPARK RIMSPARK HEATSPARK "
                "BROKEN BREACH LATEHOLE SHUT".split())


def require(ok, note):
    if not ok:
        raise ValueError(note)


def zipped(data):
    return gzip.compress(data.encode("utf-8"), compresslevel=9, mtime=0)


def csv_text(rows):
    fields = list(dict.fromkeys(k for row in rows for k in row))
    buf = io.StringIO()
    writer = csv.DictWriter(buf, fieldnames=fields, lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)
    return buf.getvalue()


def data(name):
    with gzip.open(HERE / name, "rt", encoding="utf-8", newline="") as inp:
        return list(csv.DictReader(inp))


def check_cases(rows, name, batch):
    want = {(s, i) for s in batch.scenes.split(",")
            for i in range(batch.offset, batch.offset + batch.cycles * batch.lanes)}
    got = {(row["scene"], int(row["run"])) for row in rows}
    require(len(rows) == len(want) and got == want, f"missing, unexpected or duplicate trial in {name}")


def frames(log, scene):
    layout, leader, tracks, pilot = [], [], [], {}
    for line in log.splitlines():
        mark, sep, rest = line.partition("[FieldProbe] ")
        if not sep or len(rest.split(" ", 2)) < 3:
            continue
        kind, where, values = rest.split(" ", 2)
        if where != scene:
            continue
        tick, info = values.split(" ", 1)
        t = int(tick)
        if kind == "LAYOUT":
            strips = []
            for item in info.split():
                left, right, h, z, typ = item.split(",")
                require(typ in {"STONE", "STONE_SLAB", "FIRE", "LAVA"}, f"unknown material {typ}")
                strips.append([int(left), int(right), int(h), int(z), typ])
            layout.append([t, strips])
        elif kind == "LEADER":
            v = list(map(float, info.split()))
            if not leader or v != leader[-1][1:]:
                leader.append([t, *v])
        elif kind == "TRACE":
            v = info.split()
            require(len(tracks) + 1 == t, f"missed tick for {scene}")
            tracks.append([*[float(axis[1:]) for axis in v[:3]], int("ground=true" in v)])
        elif kind == "GUIDE":
            pilot[t] = info.split()[0]
    require(len(tracks) == 170 and layout[0][0] == 1 and leader[0][0] == 1, f"incomplete replay {scene}")
    return dict(map=layout, owner=leader, xyz=tracks, mode=[pilot.get(t, "") for t in range(1, 171)])


def collect(folder):
    trials, timing, manifest, movies = [], [], [], {}
    for name, batch, version in cases():
        src = folder / name
        sha = (src / "jar.sha256").read_text(encoding="ascii").strip()
        require(sha == HASHES[VERSIONS[version]], f"wrong JAR {name}")
        log = (src / "server.log").read_text(encoding="utf-8", errors="replace")
        require("Enabling TrailFang v" + VERSIONS[version] in log and "Loading Paper " + BUILD in log
                and "PROBE done" in log and "ERROR]" not in log and "PROBE FAIL" not in log, f"error in {name}")
        with (src / "trials.csv").open(encoding="utf-8", newline="") as f:
            rows = list(csv.DictReader(f))
        check_cases(rows, name, batch)
        trials.extend(dict(batch=name, variant=version, **row) for row in rows)
        manifest.append(dict(batch=name, group=batch.group, version=VERSIONS[version], sha256=sha,
                             paper=BUILD, lanes=batch.lanes, cycles=batch.cycles, offset=batch.offset,
                             rate=batch.rate, total=len(rows), options="--old-routes" if version == "off" else batch.extra))
        if batch.group == "cost":
            with (src / "timing.csv").open(encoding="utf-8", newline="") as f:
                timing.extend(dict(batch=name, **r) for r in csv.DictReader(f))
        if batch.group == "replay":
            for row in rows:
                scene = row["scene"]
                view = frames(log, scene)
                item = movies.setdefault(scene, dict(map=view["map"], owner=view["owner"]))
                require(item["map"] == view["map"] and item["owner"] == view["owner"], "unpaired scene " + scene)
                item[version] = dict(pos=view["xyz"], mode=view["mode"] if version == "81" else [],
                                     **{k: int(row[k]) for k in ("firstPort", "arrived", "jumps", "burnTicks", "fallTicks")})
    if any((folder / ("spot"+ver)).exists() for ver in ("80", "81")):
        spots = []
        for ver in ("80", "81"):
            src = folder / ("spot"+ver)
            sha = (src / "jar.sha256").read_text(encoding="ascii").strip()
            log = (src / "server.log").read_text(encoding="utf-8", errors="replace")
            require(sha == HASHES[VERSIONS[ver]] and "Loading Paper "+BUILD in log
                    and "PROBE done" in log and "ERROR]" not in log and "PROBE FAIL" not in log, "spot "+ver)
            with (src / "trials.csv").open(encoding="utf-8", newline="") as f:
                for i, row in enumerate(csv.DictReader(f)):
                    spots.append(dict(version=VERSIONS[ver], cycle=i//16, lane=i%16, **row))
        (HERE / "spot-5136.csv").write_text(csv_text(spots), encoding="utf-8", newline="\n")
    (HERE / "servers.csv").write_text(csv_text(manifest), encoding="utf-8", newline="\n")
    for name, rows in [("trials", trials), ("timing", timing)]:
        (HERE / (name + ".csv.gz")).write_bytes(zipped(csv_text(rows)))
    (HERE / "replay.json.gz").write_bytes(zipped(json.dumps(movies, separators=(",", ":"))))


def num(row, key):
    return int(row.get(key) or 0)


def port(row):
    return num(row, "ports") + num(row, "packPorts") > 0


def heat(row):
    return any(num(row, k) > 0 for k in ("burnTicks", "lavaTicks", "packBurns"))


def fell(row):
    return num(row, "fallTicks") + num(row, "packFalls") > 0


def arrival(row):
    return num(row, "packArrival" if row["scene"] in GROUPS["pack"].split() else "arrived")


def direct(row):
    return arrival(row) > 0 and not (port(row) or heat(row) or fell(row) or num(row, "lost") or num(row, "unsafe"))


def med(seq):
    return median(seq) if seq else ""


def score(group, version, rows, comparable=True):
    good = [r for r in rows if direct(r)] if comparable else []
    return dict(group=group, variant=version, n=len(rows), safeDirect=len(good) if comparable else "",
                reachedBeforePort=sum(arrival(r) > 0 for r in rows) if comparable else "",
                medianSuccessTick=med([arrival(r) for r in good]), teleports=sum(map(port, rows)),
                heat=sum(map(heat, rows)), falls=sum(map(fell, rows)), lost=sum(num(r, "lost") for r in rows),
                jumped=sum(num(r, "jumps") > 0 for r in rows), bites=sum(num(r, "bites") > 0 for r in rows),
                bitBeforePort=sum(num(r, "firstBite") > 0 and (not port(r) or
                                  num(r, "firstBite") < num(r, "firstPort")) for r in rows),
                target=sum(num(r, "firstTarget") > 0 for r in rows),
                ownerHits=sum(num(r, "ownerHits") for r in rows),
                wolfHits=sum(num(r, "wolfHits") for r in rows),
                wolfDamage=round(sum(float(r.get("wolfDamage") or 0) for r in rows), 3)
                           if all(r.get("wolfDamage") for r in rows) else "",
                biteCount=sum(num(r, "bites") for r in rows),
                medianBite=med([num(r, "firstBite") for r in rows if num(r, "firstBite") > 0]))


def sorted_pct(seq, q):
    return sorted(seq)[math.ceil(len(seq) * q) - 1]


def cost(group, rows):
    metrics = dict(group=group, ticks=len(rows))
    for key in ["ai", "server"]:
        values = [num(r, key+"Nanos") / 1_000_000 for r in rows]
        metrics.update({key+stat: round(val, 4) for stat, val in [
            ("Mean", mean(values)), ("P50", median(values)), ("P95", sorted_pct(values, .95)),
            ("P99", sorted_pct(values, .99)), ("Peak", max(values))]})
        metrics[key+"Over50"] = sum(v > 50 for v in values)
    return metrics

def pair_results(group, variant, baseline, candidate):
    """Pair by scene and run, then compare ticks only where both arrived safely."""
    def indexed(rows):
        result = {(r["scene"], int(r["run"])): r for r in rows}
        require(len(result) == len(rows), "duplicate pairing " + group)
        return result
    old, new = indexed(baseline), indexed(candidate)
    require(old.keys() == new.keys(), "unmatched " + group)
    a = {k for k, r in old.items() if direct(r)}
    b = {k for k, r in new.items() if direct(r)}
    common = sorted(a & b)
    first, second = ([arrival(table[k]) for k in common] for table in (old, new))
    delta = [y - x for x, y in zip(first, second)]
    def avg(v):
        return round(mean(v), 3) if v else ""
    return dict(group=group, variant=variant, n=len(old), both=len(common), gained=len(b-a),
                regressed=len(a-b), neither=len(old)-len(a|b), meanOld=avg(first), meanNew=avg(second),
                medianOld=med(first), medianNew=med(second), medianDelta=med(delta),
                faster=sum(x < 0 for x in delta), equal=delta.count(0), slower=sum(x > 0 for x in delta))


def comparisons(by_batch):
    result = []
    for ver in ("81", "off"):
        def add(label, prefixes, names):
            def select(v):
                return [r for p in prefixes for r in by_batch[p+v] if r["scene"] in names]
            result.append(pair_results(label, ver, select("80"), select(ver)))
        names = [s for g, subset in GROUPS.items() if g != "refuse" for s in subset.split()]
        add("passable", "rl", names)
        for scene in names:
            add(scene, "rl", [scene])
        for scene in ("GROVE", "GULLY"):
            prefixes = "n" if ver == "off" else ("nu" if scene == "GROVE" else "nuzh")
            add(scene, prefixes, [scene])
            if ver == "81":
                for p in prefixes:
                    add(BATCHES[p].group+"/"+scene, p, [scene])
    return result


def crop_fields(r):
    return tuple(r[k] for k in ["scene", "run", "startX", "startZ", "dx", "dz", "height",
                                "relief", "water", "lip"])


def summarize():
    for version, expected in HASHES.items():
        jar = HERE.parent.parent.parent / "releases" / f"TrailFang-{version}.jar"
        if jar.is_file():
            require(hashlib.sha256(jar.read_bytes()).hexdigest() == expected, f"release mismatch {version}")
    by_batch = defaultdict(list)
    results = data("trials.csv.gz")
    for r in results:
        by_batch[r["batch"]].append(r)
    with (HERE / "servers.csv").open(encoding="utf-8") as f:
        entries = list(csv.DictReader(f))
        manifest = {r["batch"]: r for r in entries}
    require(len(entries) == len(manifest), "duplicate server")
    require(set(by_batch) == set(manifest) == {n for n, _, _ in cases()}, "server manifest")
    summary, scenes, perf = [], [], []
    names = [k for g in GROUPS.values() for k in g.split()]
    require(sorted(names) == sorted((BATCHES["r"].scenes+","+BATCHES["l"].scenes).split(",")),
            "unlabelled or duplicate course")
    for n, b, ver in cases():
        rows = by_batch[n]
        check_cases(rows, n, b)
        require(manifest[n]["sha256"] == HASHES[VERSIONS[ver]] and manifest[n]["paper"] == BUILD
                and manifest[n]["version"] == VERSIONS[ver] and manifest[n]["group"] == b.group
                and manifest[n]["options"] == ("--old-routes" if ver == "off" else b.extra)
                and all(num(manifest[n], field) == getattr(b, field) for field in ("lanes", "cycles", "offset", "rate"))
                and num(manifest[n], "total") == len(rows) and all(r["variant"] == ver for r in rows),
                "wrong version or count in " + n)
        for scene in b.scenes.split(","):
            subset = [r for r in rows if r["scene"] == scene]
            comparable = b.group not in {"direction", "recall"}
            scenes.append(dict(batch=n, scene=scene, **score(b.group, ver, subset, comparable)))
        def add(label, subset):
            summary.append(score(label, ver, subset))

        if b.group in {"nature", "reserve", "gorges", "extra"}:
            for scene in b.scenes.split(","):
                add(b.group+"/"+scene, [r for r in rows if r["scene"] == scene])
        elif b.group == "terrain":
            for label, subset in [
                ("disrupted", [r for r in rows if r["scene"] in MUTATIONS]),
                ("blocked", [r for r in rows if r["scene"] in NO_TRAIL]),
                ("passable", [r for r in rows if r["scene"] not in MUTATIONS | NO_TRAIL])]:
                if label == "disrupted":
                    require(all(num(r, "shots") == 1 for r in subset), "missing airborne trigger")
                add(b.group+"/"+label, subset)
        elif b.group in {"crowd", "restricted", "roof", "cost", "replay", "banks"}:
            avoid = REFUSE | {"DEEPROOF", "FIERYBANK", "CLOSEDBANK"}
            add(b.group+"/passable", [r for r in rows if r["scene"] not in avoid])
            add(b.group+"/refuse", [r for r in rows if r["scene"] in avoid])
            packs = [r for r in rows if r["scene"] in GROUPS["pack"].split()]
            if packs:
                add(b.group+"/pack", packs)

    for ver in ["80", "off", "81"]:
        rows = by_batch["r"+ver] + by_batch["l"+ver]
        summary.append(score("passable", ver, [r for r in rows if r["scene"] not in REFUSE]))
        for name, kinds in GROUPS.items():
            summary.append(score(name, ver, [r for r in rows if r["scene"] in kinds.split()]))
        require(all(num(r, "shots") == 1 for r in rows if r["scene"] in GROUPS["terrain-change"].split()),
                "missing terrain change " + ver)
        for landscape, groups in [("GROVE", "nu"), ("GULLY", "nuzh")]:
            if ver != "off":
                summary.append(score("combined/"+landscape, ver,
                    [r for p in groups for r in by_batch[p+ver] if r["scene"] == landscape]))
        # Check the crop coordinates, orientation, elevation and cleft side before matching results.
        for prefix in ["n", "u", "z", "h"]:
            key = prefix+ver
            if key not in by_batch:
                continue
            require(sorted(map(crop_fields, by_batch[key])) == sorted(map(crop_fields, by_batch[prefix+"80"])),
                    f"unpaired terrain in {key}")

    # A selected difficult crop was repeated after the main experiment. Keep the
    # diagnostic data separate: these rows must never change the headline counts.
    if (HERE / "spot-5136.csv").is_file():
        with (HERE / "spot-5136.csv").open(encoding="utf-8") as f:
            repeated = list(csv.DictReader(f))
        require(len(repeated) == 64 and {(r["version"], num(r, "cycle"), num(r, "lane")) for r in repeated}
                == {(v, c, i) for v in HASHES for c in range(2) for i in range(16)}, "spot repetition IDs")
        source = next(r for r in by_batch["z81"] if r["run"] == "5136")
        require(all(crop_fields(r) == crop_fields(source) for r in repeated), "wrong repeated crop")

    timers = data("timing.csv.gz")
    require(all(r["batch"] in ("perf80", "perf81") and num(r, "aiNanos") >= 0
                and num(r, "serverNanos") > 0 for r in timers), "invalid timing record")
    for n in ["perf80", "perf81"]:
        batch = BATCHES["perf"]
        rows = [r for r in timers if r["batch"] == n]
        # TickCost reads the previous completed tick. Tick 170 also tears down the lane.
        expected = {(cycle, scene, t) for cycle in range(batch.cycles) for t in range(1, 170)
                    for scene in batch.scenes.split(",")}
        require(len(rows) == len(expected) and
                {(num(r, "cycle"), r["scene"], num(r, "tick")) for r in rows} == expected, n+" timing")
        warm = [r for r in rows if num(r, "cycle") > 0]
        perf.append(cost(n+"/all", rows))
        perf.append(cost(n+"/first", [r for r in rows if num(r, "cycle") == 0]))
        perf.append(cost(n+"/warm", warm))
        for scene in batch.scenes.split(","):
            perf.append(cost(n+"/"+scene, [r for r in warm if r["scene"] == scene]))

    movie = json.loads(gzip.decompress((HERE / "replay.json.gz").read_bytes()))
    require(set(movie) == set(BATCHES["movie"].scenes.split(",")), "replay list")
    for ver in ("80", "81"):
        for row in by_batch["movie"+ver]:
            item = movie[row["scene"]][ver]
            require(len(item["pos"]) == 170 and all(item[k] == num(row, k) for k in
                    ("arrived", "firstPort", "jumps", "burnTicks", "fallTicks")), "replay/row mismatch")
    return {"scenes.csv": scenes, "summary.csv": summary, "cost.csv": perf, "paired.csv": comparisons(by_batch)}


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--collect", type=Path, help="Raw output parent made by navigation.py")
    ap.add_argument("--verify", action="store_true", help="Recompute and compare all derived tables")
    args = ap.parse_args()
    if args.collect:
        collect(args.collect)
    for name, rows in summarize().items():
        encoded = csv_text(rows)
        file = HERE / name
        if args.verify:
            require(file.read_text(encoding="utf-8") == encoded, "stale " + name)
        else:
            file.write_text(encoded, encoding="utf-8", newline="\n")
        print(name, len(rows), "rows")
    print(len(data("trials.csv.gz")), "trials audited")


if __name__ == "__main__":
    main()
