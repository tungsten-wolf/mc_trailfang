"""Isolate owner/monster and owner/wolf body collisions on the same open bridge."""
from collections import defaultdict
from dataclasses import replace
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
import argparse
import gzip
import json
import subprocess
import sys

import bodies as b
from bodies import check, cover, repeat_delta as paired
from fixed import ARMOR_SHA as ORIGINAL
import coats
import withdraw

HERE = b.HERE / "shoulder"
BEFORE = "beforeArmor"
FLOORS = ("BASINTEE", "BASINRIM")
# The flag names the actors still allowed to collide with the owner.
FLAGS = ("both", "wolf", "mob", "neither")
PLAN = {f"armor-{floor}-{flag}": (flag, coats.PLAN[f"armor-{floor}"])
        for floor in FLOORS for flag in FLAGS}
LIVE = {name: spec for name, (flag, spec) in PLAN.items() if flag == "both"}


def signatures():
    return {BEFORE: ORIGINAL, **b.signatures()}


def run(args, version):
    with TemporaryDirectory() as work:
        jar = b.release(b.NEW)
        if version == BEFORE:
            jar = Path(work) / "control.jar"
            subprocess.run([sys.executable, "-B", b.HERE.parent / "guards/fixed.py", jar, "--before-armor"],
                           check=True)
        check(sha256(jar.read_bytes()).hexdigest() == signatures()[version], version)
        for name in args.only or LIVE:
            flag, spec = PLAN[name]
            folder = args.scratch / name
            with (args.scratch / f"{name}.log").open("xb") as out:
                subprocess.run([sys.executable, "-B", b.PROBE, args.run, jar, folder, *spec.args(),
                                "--body-withdraw", "0", "--body-contacts", flag],
                               check=True, stdout=out, stderr=subprocess.STDOUT)
            games = b.read_test(folder, replace(spec, version=version), name, signatures())
            print(name, len(games), "checked", flush=True)


def feet(folder, name, flag):
    result = defaultdict(list)
    check((folder / "body-contacts.txt").read_text("ascii").strip() == flag, name)
    with (folder / "server.log").open(encoding="utf8", errors="replace") as log:
        for line in log:
            if "BODY_FOOT " not in line:
                continue
            scene, number, t, seen, alive, x, y, z, ground, wolf, mob = line.split("BODY_FOOT ", 1)[1].split()
            check(seen == flag, name)
            result[f"{name}/{scene}/{number}"].append(
                [int(t), int(alive), float(x), float(y), float(z), int(ground), int(wolf), int(mob)])
    return result


def example(row):
    return row["mob"] == "RAVAGER" and (row["run"] == "0" or
            row["version"] == BEFORE and row["floor"] == "BASINTEE" and row["mode"] == "FIGHT")


def collect(scratch, out, version):
    games, events, starts = [], [], []
    foot, detail, examples = {}, {}, {}
    for job, (flag, spec) in PLAN.items():
        folder = scratch / job
        rows = b.read_test(folder, replace(spec, version=version), job, signatures())
        check(not any(withdraw.walks(folder, job, 0).values()), job)
        tracking = feet(folder, job, flag)
        check(len(rows) == len(tracking), job)
        foot.update(tracking)
        chosen, hits = b.detail(folder, rows)
        for trial in rows:
            key = b.sample_name(trial)
            if example(trial):
                examples[key] = chosen[key]
        games.extend(rows)
        events.extend(hits)
        starts.extend(paired.collect(folder, job, len(rows)))
        detail.update(cover.collect(folder, job))
        print(job, len(rows), "owner paths read", flush=True)
    b.packed(out / "trials.csv.gz", b.data(b.FIELDS + b.ANNOTATED, games))
    b.packed(out / "events.csv.gz", b.data(events[0].keys(), events))
    b.packed(out / "starts.csv.gz", b.data(starts[0].keys(), starts))
    for name, obj in [("cover", detail), ("feet", foot), ("examples", examples)]:
        b.packed(out / f"{name}.json.gz", json.dumps(obj, separators=(",", ":"), allow_nan=False).encode("ascii"))


def measure(row, foot, tape):
    check(len(foot) == 300 and all(f[0] == i and f[1] in (0, 1) and f[5] in (0, 1)
          and f[6] in (-1, 0, 1, 2) and f[7] in (-1, 0, 1, 2) for i, f in enumerate(foot, 1)), row["job"])
    origin = -4 if int(row["run"]) % 2 == 0 else 4
    check(foot[0][1:5] == [1, 6.5, 0, origin], b.sample_name(row))
    def when(matches):
        return next((p[0] for p in foot if p[1] and matches(p)), -1)
    first = tape["hit"][0][0] if tape["hit"] else -1
    shift = when(lambda p: abs(p[2] - 6.5) > .01 or abs(p[4] - origin) > .01)
    down = when(lambda p: p[3] < -.05)
    lower = when(lambda p: p[3] < -1.01)
    against = when(lambda p: p[7] == 2)
    friend = when(lambda p: p[6] == 2)
    port = int(row["firstPort"])
    blows = [h[0] for h in tape["hit"] if h[2] == "FOE" and h[3] > 0]
    heat = [h[0] for h in tape["hit"] if h[1] in ("LAVA", "FIRE", "FIRE_TICK") and h[3] > 0]
    aimed = 0 < against <= len(tape["state"]) and tape["state"][against - 1][1] == "W"
    return dict(against=against, friend=friend, shift=shift, down=down, lower=lower, port=port,
                first=first, cause=tape["hit"][0][1] if first > 0 else "-",
                attack=blows[0] if blows else -1, heat=heat[0] if heat else -1,
                aimed=int(aimed), wolfDead=int(row["lost"]), wolfLava=int(int(row["lavaTicks"]) > 0))

def counts(games):
    def happened(k):
        return sum(g[k] > 0 for g in games)
    return dict(n=len(games), shifted=happened("shift"), lower=happened("lower"), versusMob=happened("against"),
                versusWolf=happened("friend"), hurt=happened("first"), attacks=happened("attack"),
                heat=happened("heat"), heatOnly=sum(g["heat"] > 0 and g["attack"] < 0 for g in games),
                aimsAtWolf=happened("aimed"),
                chain=sum(0 < g["port"] <= g["against"] <= g["shift"] < g["down"] <= g["heat"]
                          and g["attack"] < 0 and g["aimed"] for g in games),
                wolfLava=happened("wolfLava"), wolfDead=happened("wolfDead"), ports=happened("port"))


def verify(folder, version, reference, clips, bridge=None):
    def read(name):
        return b.rows_of(gzip.decompress((folder / f"{name}.csv.gz").read_bytes()).decode("ascii"))
    def unpack(name):
        return json.loads(gzip.decompress((folder / f"{name}.json.gz").read_bytes()))
    rows = read("trials")
    info = {s["key"]: s for s in read("starts")}
    hits = b.event_totals(rows, read("events"))
    feet, traces, examples = unpack("feet"), unpack("cover"), unpack("examples")
    check(len(rows) == len(feet) == len(info) == len(traces) == 1920, folder.name)
    cover.verify(folder, rows, b.sample_name)
    cohorts, trials, details = defaultdict(list), defaultdict(list), []
    for r in rows:
        key, job = b.sample_name(r), r["job"]
        trials[job].append(r)
        flag, _ = PLAN[job]
        start, tape, foot = info.pop(key), traces.pop(key), feet.pop(key)
        check(int(start["seed"]) == coats.SEED and start["resistControl"] == "0" and
              tape["start"] == [int(start[k]) for k in ("owner", "wolf", "foe", "seed")], key)
        phase = paired.check_start(start, r, key, withdraw.MODES)
        geo = tuple(r[k] for k in ("width", "height", "startX", "startZ", "mobX", "mobZ", "pace"))
        floor, mob, mode = r["floor"], r["mob"], r["mode"]
        game = floor, mob, mode, r["run"]
        check(reference.setdefault(game, (phase, geo)) == (phase, geo), key)
        m = measure(r, foot, tape)
        details.append(dict(version=version, flag=flag, key=key, **m))
        for place in (floor, "ALL"):
            for who in (mob, "ALL"):
                cohorts[place, who, mode, flag].append(m)
        if example(r):
            path = examples.pop(key)
            check(len(path["p"]) == len(tape["state"]) and path["h"] == hits[key], key)
            if bridge is not None and version == BEFORE and floor == "BASINTEE" and mode == "FIGHT":
                frames = []
                for i, (o, u, target) in enumerate(zip(foot, path["p"], tape["state"], strict=True), 1):
                    check(o[0] == u[0] == target[0] == i, key)
                    frames.append([*o[2:5], *u[1:4], *u[9:12], o[6], o[7], target[1], o[1]])
                bridge[flag][int(r["run"])] = dict(frames=frames, ports=int(r["ports"]), **m)
            if r["run"] != "0":
                continue
            fields = ("version floor mode series mob run width height ticks lost ports firstPort thermal ownerHits "
                      "fatal fallDamage direct touch overlaps directDamage knockBefore firstDanger").split()
            meta = {k: r[k] for k in fields}
            meta.update(ownerFirst=m["first"], ownerCause=m["cause"], collision=flag,
                        contact=m["against"], shift=m["shift"], drop=m["down"])
            clips[version, floor, mode, flag] = dict(info=meta, foot=foot, target=[x[1] for x in tape["state"]], **path)
    check(not examples and not info and not feet and not traces and len(reference) == 480, folder.name)
    for job, (_, spec) in PLAN.items():
        b.check_trial_set(trials[job], job, replace(spec, version=version), signatures())
    (folder / "timing.csv").write_bytes(b.data(details[0].keys(), details))
    return [dict(version=version, floor=place, mob=mob, mode=mode, flag=flag, **counts(games))
            for (place, mob, mode, flag), games in cohorts.items()]


def replay(folder, output):
    """The original 96 runs that isolate the cause of the owner's fall."""
    data = {flag: [None] * 24 for flag in FLAGS}
    verify(folder / BEFORE, BEFORE, {}, {}, data)
    check(all(all(batch) for batch in data.values()), "incomplete bridge comparison")
    template = (b.HERE / "impact.template.html").read_text(encoding="utf8")
    check(template.count("__MEASURE__") == 1, "missing data slot")
    packed = json.dumps(data, allow_nan=False, ensure_ascii=False, separators=(",", ":"))
    output.write_text(template.replace("__MEASURE__", packed), encoding="utf8", newline="\n")


def combined(folder):
    clips, reference, table, movies = {}, {}, [], []
    for version in (BEFORE, b.NEW):
        here = folder / BEFORE if version == BEFORE else folder
        if not (here / "trials.csv.gz").exists():
            continue
        table.extend(verify(here, version, reference, clips))
        title = "철수 조정 전" if version == BEFORE else version
        for floor, site in zip(FLOORS, ("중앙", "끝")):
            pair = [clips[version, floor, "FIGHT", flag] for flag in ("both", "wolf")]
            movies.append(dict(name=f"주인을 민 쪽은? · {site} · {title}", left=pair[0], right=pair[1],
                               note="하늘색은 주인입니다. 왼쪽은 모든 몸 충돌을 켰습니다. 오른쪽은 주인과 파괴수 사이만 껐습니다. 갑옷이 흡수한 피해도 이벤트에 잡힙니다. 남은 체력은 막대에서 확인하세요."))
    if len(table) == 288:
        movies.insert(0, dict(name="철수 시점과 주인의 발판 · 파괴수", left=clips[BEFORE, FLOORS[0], "FIGHT", "both"],
                            right=clips[b.NEW, FLOORS[0], "FIGHT", "both"],
                            note="주인은 하늘색, 늑대는 민트색, 파괴수는 금색입니다. 양쪽 모두 새 늑대 갑옷을 입히고 모든 몸 충돌을 켰습니다."))
    check(len(table) in (144, 288), "missing contact groups")
    (folder / "summary.csv").write_bytes(b.data(table[0].keys(), table))
    print(sum(r["n"] for r in table if r["floor"] == r["mob"] == "ALL"), "owner contact trials checked")
    return dict(rows=table, samples=movies)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--run", type=Path, metavar="PAPER")
    action.add_argument("--collect", action="store_true")
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--out", type=Path, default=HERE)
    parser.add_argument("--before", action="store_true")
    parser.add_argument("--replay", type=Path, help="export the original 96-trial bridge replay")
    parser.add_argument("--only", nargs="+", choices=LIVE)
    args = parser.parse_args()
    version = BEFORE if args.before else b.NEW
    if args.run or args.collect:
        if args.scratch is None:
            parser.error("use an isolated --scratch folder")
        args.scratch.mkdir(parents=True, exist_ok=True)
    if args.run:
        run(args, version)
    elif args.collect and not (args.scratch / "armor-BASINTEE-wolf" / "trials.csv").is_file():
        b.live_results(args.scratch, args.out / "physical" / version,
                       {name: replace(LIVE[name], version=version) for name in args.only or LIVE}, signatures())
    else:
        if args.collect:
            dest = args.out / BEFORE if args.before else args.out
            dest.mkdir(parents=True, exist_ok=True)
            collect(args.scratch, dest, version)
        combined(args.out)
        if args.replay:
            replay(args.out, args.replay)
