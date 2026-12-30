"""Restore surveyed terrain under the eight-layer cut, at the same build elevation in both arms."""
from collections import defaultdict
from hashlib import sha256
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import argparse
import gzip
import json
import subprocess
import sys

import bodies as b
import repeat_delta as rd
from bodies import check
from select_delta import Area

HERE = b.HERE / "depth"
VERSIONS = (b.BASE, b.NEW)
FIGHTS = tuple(f"BODY_NATURAL_{who}_FIGHT" for who in rd.ORDER)
PLAN = {f"{profile}-{version}-{seed}-FIGHT": (profile, b.Test(version, "depth", FIGHTS, 12, 10, seed=seed))
        for profile in ("eight", "full") for version in VERSIONS for seed in rd.SEEDS}
PLAN.update({f"long-{version}-{seed}-{gear}": ("full", b.Test(
                 version, "depth300", FIGHTS, 12, 10, seed=seed, gear=gear))
             for gear in ("bare", "armor") for version in VERSIONS for seed in rd.SEEDS})


def extend():
    area = Area(b.HERE / "survey.gz")
    base = gzip.decompress((b.HERE / "deltas.csv.gz").read_bytes()).decode("ascii").splitlines()
    check(base[0].split(";") == area.palette and len(base) == 25, "base palette or site list")
    x0, y0, z0 = area.origin
    result = [base[0]]
    depths = []
    for index, line in enumerate(base[1:]):
        head, fragment = line.rsplit(",", 1)
        sid, seed, x, y, z, u, v, *_ = map(int, head.split(","))
        check((sid, seed, y0) == (index, area.seed, 18), head)
        height = y - y0 + 1
        depths.append(height)
        blocks = "".join(chr(65 + (area.tile(x-x0+u*i-v*k, h, z-z0+v*i+u*k) & 32767))
                         for h in range(height+8) for k in range(-12, 13) for i in range(-12, 13))
        check(blocks.endswith(fragment) and 8 < height <= 60, head)
        result.append(head + "," + blocks)
    return ("\n".join(result)+"\n").encode("ascii"), depths


def audit_server(folder, job, depths):
    profile = PLAN[job][0]
    check((folder / "body-depth.txt").read_text().strip() == profile, job)
    if PLAN[job][1].series == "depth300":
        check((folder / "body-endurance.txt").read_text().strip() == "300", job)
    observations = []
    with (folder / "server.log").open(encoding="utf8", errors="replace") as log:
        for line in log:
            if "BODY_DEPTH " in line:
                observations.append(tuple(map(int, line.split("BODY_DEPTH ", 1)[1].split())))
    check(observations == [(n, 192, h if profile == "full" else 8) for n, h in enumerate(depths)], (job, observations))
    digest = (folder / "body-crops.sha256").read_text("ascii").strip()
    archive = folder.parent / ("source-" + profile + ".gz")
    check(sha256(archive.read_bytes()).hexdigest() == digest, job)
    return digest


def run(args):
    scratch = args.scratch
    scratch.mkdir(parents=True, exist_ok=True)
    data, depths = extend()
    for layer in ("eight", "full"):
        path = scratch / ("source-" + layer + ".gz")
        content = data if layer == "full" else gzip.decompress((b.HERE / "deltas.csv.gz").read_bytes())
        if not path.exists():
            b.packed(path, content)
        check(gzip.decompress(path.read_bytes()) == content, path)
    hashes = b.signatures()

    def launch(job):
        profile, spec = PLAN[job]
        folder = scratch / job
        with (scratch / (job + ".log")).open("xb") as out:
            subprocess.run([sys.executable, "-B", b.PROBE, args.run, b.release(spec.version), folder,
                            *spec.args(), "--body-depth", profile, "--body-crops", scratch / ("source-" + profile + ".gz")],
                           stdout=out, stderr=subprocess.STDOUT, check=True)
        audit_server(folder, job, depths)
        rows = b.read_test(folder, spec, job, hashes)
        print(job, len(rows), "checked", sum(float(r["minY"]) <= -8 for r in rows), "at least eight down", flush=True)

    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        pending = [pool.submit(launch, job) for job in args.only or PLAN]
    for task in pending:
        task.result()


def collect(scratch, out):
    extended, depths = extend()
    trials, starts, events, paths, inputs = [], [], [], {}, []
    life = {}
    sums = b.signatures()
    for job, (profile, spec) in PLAN.items():
        folder = scratch / job
        digest = audit_server(folder, job, depths)
        voxels = gzip.decompress((scratch / ("source-" + profile + ".gz")).read_bytes())
        check(voxels == (extended if profile == "full" else gzip.decompress((b.HERE / "deltas.csv.gz").read_bytes())), job)
        inputs.append(dict(job=job, archive=digest, blocks=sha256(voxels).hexdigest(), y=192,
                           depth=" ".join(str(d if profile == "full" else 8) for d in depths)))
        rows = b.read_test(folder, spec, job, sums)
        starts.extend(rd.collect(folder, job))
        traces, damage = b.detail(folder, rows)
        if spec.gear:
            life.update(observe(folder, job, traces))
        for row in rows:
            if float(row["minY"]) <= -8 or int(row["lavaTicks"]) or int(row["fallAt"]) > 0:
                key = b.sample_name(row)
                paths[key] = [[p[i] for i in (0, 1, 2, 3, 8)] for p in traces[key]["p"]]
        events.extend(damage)
        trials.extend(rows)
        print(job, "checked", flush=True)
    out.mkdir(parents=True, exist_ok=True)
    b.packed(out / "trials.csv.gz", b.data(b.FIELDS + b.ANNOTATED, trials))
    for file, items in [("events", events), ("starts", starts)]:
        b.packed(out / (file + ".csv.gz"), b.data(items[0].keys(), items))
    (out / "inputs.csv").write_bytes(b.data(inputs[0].keys(), inputs))
    b.packed(out / "falls.json.gz", json.dumps(paths, separators=(",", ":"), allow_nan=False).encode("ascii"))
    b.packed(out / "life.json.gz", json.dumps(life, separators=(",", ":"), allow_nan=False).encode("ascii"))


def observe(folder, job, traces):
    # Cross-check the durability log against every independently sampled HP.
    samples = {key: dict(gear=[], lava=[], owner=[], checks=0) for key in traces}
    with (folder / "server.log").open(encoding="utf8", errors="replace") as log:
        for line in log:
            if "BODY_GEAR " in line:
                scene, run, t, hp, left, size = line.split("BODY_GEAR ", 1)[1].split()
                samples[f"{job}/{scene}/{run}"]["gear"].append([int(t), float(hp), int(left), int(size)])
            elif "BODY_SOLID " in line:
                scene, run, n = line.split("BODY_SOLID ", 1)[1].split()
                row = samples[f"{job}/{scene}/{run}"]
                check(not row["checks"], scene)
                row["checks"] = int(n)
            elif "BODY_LAVA " in line:
                scene, run, t = line.split("BODY_LAVA ", 1)[1].split()
                samples[f"{job}/{scene}/{run}"]["lava"].append(int(t))
            elif "BODY_OWNER " in line:
                scene, run, t, cause, source, amount, *_ = line.split("BODY_OWNER ", 1)[1].split()
                samples[f"{job}/{scene}/{run}"]["owner"].append([int(t), cause, source, float(amount)])
    for key, result in samples.items():
        track = traces[key]["p"]
        change = {t: hp for t, hp, *_ in result["gear"]}
        hp = None
        for p in track:
            hp = change.get(p[0], hp)
            check(hp == p[7], (key, "health"))
        # BodyLane logs a dash for removed mobs. A dying mob may still
        # have coordinates, so the count of visible positions is a ceiling.
        check(0 < result["checks"] <= sum(p[9] is not None for p in track), (key, "collision"))
    return samples


def life_record(key, r, gear, state, hits, trace):
    ticks, lost = int(r["ticks"]), int(r["lost"])
    history, lava, owner = state["gear"], state["lava"], state["owner"]
    size = history[0][3]
    check(size > 0 and history[0] == [1, 40, size if gear == "armor" else 0, size], key)
    check(0 < state["checks"] <= ticks and (lost or history[-1][0] == 300), key)
    for a, c in zip(history, history[1:]):
        check(c[3] == size and a[0] < c[0] <= ticks and 0 < c[1] <= 40 and 0 <= c[2] <= a[2], key)
    check(len(owner) == int(r["ownerHits"]) and all(1 <= h[0] <= 300 and h[3] > 0 for h in owner), key)
    check(lava == sorted(set(lava)) and len(lava) == int(r["lavaTicks"])
          and all(1 <= t <= ticks for t in lava), key)
    first = lava[0] if lava else -1
    before = 0 < first <= 110
    end = history[-1]
    health = 0 if lost else end[1]
    deep = float(r["minY"]) <= -8
    last_lava = int(bool(lava) and lava[-1] == 300 and not lost)
    if lava or deep:
        check(trace and abs(trace[-1][2] - float(r["lastY"])) < .002, key)
    return dict(key=key, gear=gear, checked=state["checks"], ticks=ticks, touch=int(r["touch"]),
                firstLava=first, lastLava=lava[-1] if lava else -1, lava110=before,
                lost110=bool(lost and ticks <= 110), lateDeath=bool(lost and ticks > 110),
                afterLava=bool(lost and before and ticks > 110), endLava=last_lava,
                deepEarly=any(t <= 110 and y <= -8 for t, x, y, z, ground in trace),
                deepLateLoss=bool(deep and lost and ticks > 110),
                lavaLost=bool(lava and lost), owner110=any(a[0] <= 110 for a in owner),
                ownerLate=bool(lost and owner and owner[0][0] > ticks),
                injured=health < 40, broken=gear == "armor" and end[2] == 0,
                hp=health, durability=end[2], cause=r["fatal"], fatalHeat=r["fatal"] in ("LAVA", "FIRE", "FIRE_TICK"),
                earlyDamage=any(t <= 110 and cause in ("LAVA", "FIRE", "FIRE_TICK", "HOT_FLOOR", "FALL")
                                for t, cause, _ in hits))


LIFE = "checked lava110 lost110 lateDeath afterLava endLava deepEarly deepLateLoss lavaLost owner110 ownerLate injured broken fatalHeat earlyDamage".split()


def first_fall(r, events, path):
    # A position is logged *before* the tick's damage event. A fatal hit
    # can end the run without the next position. Never infer that landing.
    t = int(r["fallAt"])
    last = max((p[0] for p in path[:t] if p[4]), default=-1)
    melee = max((tick for tick, kind, _ in events if tick <= t and kind == "ENTITY_ATTACK"), default=-1)
    port = int(r["firstPort"])
    valid = (last > 0 and t < len(path) and path[t][4] and
             (port < 0 or port > t or int(r["ports"]) == 1 and port < last))
    return dict(key=b.sample_name(r), tick=t, melee=melee, ground=last,
                landing=path[t][2] if valid else "", launch=path[last-1][2] if valid else "",
                difference=round(path[t][2] - path[last-1][2], 3) if valid else "")


def audit(folder):
    extended, depths = extend()
    blocks = dict(eight=sha256(gzip.decompress((b.HERE / "deltas.csv.gz").read_bytes())).hexdigest(),
                  full=sha256(extended).hexdigest())
    inputs = b.rows_of((folder / "inputs.csv").read_text("ascii"))
    sources = {x["job"]: x for x in inputs}
    check(len(sources) == len(inputs) == len(PLAN), "inputs")
    archives = {}

    def read(name):
        return b.rows_of(gzip.decompress((folder / f"{name}.csv.gz").read_bytes()).decode("ascii"))

    rows, starts = read("trials"), read("starts")
    hits = b.event_totals(rows, read("events"))
    paths = json.loads(gzip.decompress((folder / "falls.json.gz").read_bytes()))
    life = json.loads(gzip.decompress((folder / "life.json.gz").read_bytes()))
    survival = []
    metadata = {x["key"]: x for x in starts}
    check(len(rows) == len(metadata) == len(starts) == 9600, folder)
    origins, groups, games, falls = {}, defaultdict(list), {}, []
    for r in rows:
        groups[r["job"]].append(r)
    check(groups.keys() == PLAN.keys(), groups.keys() ^ PLAN.keys())
    sums = b.signatures()
    for job, (profile, spec) in PLAN.items():
        f = sources.pop(job)
        expected = depths if profile == "full" else [8]*24
        check(f["blocks"] == blocks[profile] and int(f["y"]) == 192 and
              list(map(int, f["depth"].split())) == expected, (job, "wrong depth"))
        check(archives.setdefault(profile, f["archive"]) == f["archive"] and len(f["archive"]) == 64, job)
        b.check_trial_set(groups[job], job, spec, sums)
        for r in groups[job]:
            key = b.sample_name(r)
            phase = metadata.pop(key)
            check(int(phase["seed"]) == spec.seed and phase["resistControl"] == "0", key)
            sensors = rd.check_start(phase, r, key)
            layout = (spec.seed, r["mob"], int(r["run"]))
            initial = tuple(r[k] for k in ("startX", "startZ", "mobX", "mobZ", "width", "height", "pace"))
            check(origins.setdefault(layout, (sensors, initial)) == (sensors, initial), key)
            floor = expected[int(r["run"]) % 24]
            y = float(r["minY"])
            fall = int(r["fallAt"]) > 0
            # A rescue can jump through the bottom of a finite crop to the
            # real Nether roof (128). That later height is not a natural fall.
            outside = y < -floor - .001
            result, path = {}, []
            if y <= -8 or int(r["lavaTicks"]) or fall:
                path = paths.pop(key)
                check([p[0] for p in path] == list(range(1, int(r["ticks"])+1)), key)
                check(abs(min(p[2] for p in path)-y) < .002, key)
                if outside:
                    t = next(i for i, p in enumerate(path) if p[2] < -floor-.001)
                    check(t > 0 and int(r["ports"]) > 0 and path[t][2] == -64 and path[t][4] and
                          path[t-1][2] - path[t][2] > 32, (key, t))
                    y = min(p[2] for p in path[:t])
                if fall:
                    result = first_fall(r, hits[key], path)
                    falls.append(result)
            delta = result.get("difference", "")
            data = {field: 0 for field in LIFE}
            if spec.gear:
                event = life_record(key, r, spec.gear, life.pop(key), hits[key], path)
                event.update(outside=outside, minBeforeExit=y)
                event["deepEarly"] = any(p[0] <= 110 and p[2] <= -8 for p in (path[:t] if outside else path))
                event["deepLateLoss"] = bool(y <= -8 and event["lateDeath"])
                survival.append(event)
                data = {field: event[field] for field in LIFE}
            games[spec.version, spec.gear or profile, r["mode"], *layout] = dict(
                n=1, outside=outside, floor=y <= -floor, eight=y <= -8, deeper=y < -8.001,
                hazard=rd.injuries(r), fall=fall, heat=float(r["thermal"]) > 0, lava=int(r["lavaTicks"]) > 0,
                lost=int(r["lost"]), owners=int(r["ownerHits"]) > 0, ports=int(r["ports"]) > 0,
                hit=int(r["direct"]) > 0, prior=fall and result["melee"] > 0,
                measured=delta != "", lower=delta != "" and delta < -.001, level=delta == 0,
                afterHit=fall and result["melee"] > 0 and result["melee"]+1 == result["ground"],
                fallHp=float(r["fallDamage"]), y=y, **data)
    check(not paths and not metadata and not life and len(games) == len(rows) and len(set(archives.values())) == 2, "unmatched data")
    (folder / "landings.csv").write_bytes(b.data(falls[0].keys(), falls))
    check(len(survival) == 4800, "incomplete long battles")
    (folder / "survival.csv").write_bytes(b.data(survival[0].keys(), survival))
    return games, depths


def verify(folder):
    games, depths = audit(folder)
    groups = defaultdict(list)
    for (version, profile, mode, seed, mob, run), event in games.items():
        for s in (seed, "ALL"):
            for species in (mob, "ALL"):
                groups[version, profile, mode, s, species, -1].append((seed, mob, run, event))
        groups[version, profile, mode, "ALL", mob, run % 24].append((seed, mob, run, event))
    table = []
    for (version, profile, mode, seed, mob, site), group in groups.items():
        stamp = dict(version=version, profile=profile, mode=mode, seed=str(seed), mob=mob, site=site,
                     ticks=300 if profile in ("bare", "armor") else 110,
                     depth=8 if profile == "eight" else depths[site] if site >= 0 else 0)
        totals = {k: sum(r[k] for *_, r in group) for k in group[0][-1] if k != "y"}
        totals["fallHp"] = round(totals["fallHp"], 3)
        row = dict(**stamp, **totals, lowest=min(r["y"] for *_, r in group))
        comparison = "eight" if stamp["ticks"] == 110 else "bare"
        for label, v, layer in (("reference", version, comparison), ("release", b.BASE, profile)):
            pairs = [(games[v, layer, mode, s, kind, run], r) for s, kind, run, r in group]
            for k in ("hazard", "lost", "owners", "lava"):
                row[label + k.title() + "Only"] = sum(bool(r[k] and not old[k]) for old, r in pairs)
                row[label + k.title() + "Gone"] = sum(bool(old[k] and not r[k]) for old, r in pairs)
        table.append(row)
    (folder / "summary.csv").write_bytes(b.data(table[0].keys(), table))
    print(len(games), "checked at both depths, deepest survey", max(depths), "blocks")
    return [r for r in table if r["site"] == -1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--run", type=Path, metavar="PAPER")
    action.add_argument("--collect", action="store_true")
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--out", type=Path, default=HERE)
    parser.add_argument("--only", nargs="+", choices=PLAN)
    parser.add_argument("--jobs", type=int, default=1, choices=range(1, 9))
    args = parser.parse_args()
    if (args.run or args.collect) and not args.scratch:
        parser.error("--scratch is required when running or collecting")
    if args.run:
        run(args)
    else:
        if args.only:
            parser.error("--only requires --run")
        if args.collect:
            collect(args.scratch, args.out)
        verify(args.out)


if __name__ == "__main__":
    main()
