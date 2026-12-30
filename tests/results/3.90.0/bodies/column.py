"""Single-file crossings by one and three wolves with all body collisions enabled. Paper 26.4."""
from collections import defaultdict
from pathlib import Path
import argparse
import gzip
import json
import subprocess
import sys

import bodies as b
from bodies import check

HERE = b.HERE / "column"
SEED = 13103
FLOORS = ("CROSS", "CROSSWIDE", "CROSSLAVA")
GROUPS = ("solo", "pack")
VERSIONS = b.BASE, b.NEW
MEMBER = ("scene run group slot owner pet mobID steps contact nearMate down lava hurt port ports "
          "crossed minY heat hot fall other dead safe").split()


def groups():
    for version in VERSIONS:
        for group in GROUPS:
            cases = [f"BODY_{floor}_{mob}_PASS" for floor in FLOORS for mob in b.MOBS]
            cases += [f"BODY_{floor}_EMPTY_CLEAR" for floor in FLOORS]
            yield f"{version}-{group}-PASS", (group, b.Test(version, "column", tuple(cases), 4, 6, seed=SEED))


PLAN = dict(groups())


def run(args):
    for job in args.only or PLAN:
        group, spec = PLAN[job]
        folder = args.scratch / job
        params = spec.args()
        params.remove("--body-cover")
        with (args.scratch / f"{job}.log").open("xb") as log:
            subprocess.run([sys.executable, "-B", b.PROBE, args.run, b.release(spec.version), folder,
                            *params, "--body-pack", group], stdout=log, stderr=subprocess.STDOUT, check=True)
        print(job, len(b.rows_of((folder / "trials.csv").read_text("utf8"))), "groups")


# No video frames are fabricated. Only the first lane has companion tracks.
CLIPS = (("CROSSWIDE", "SLIME", "5"), ("CROSS", "RAVAGER", "0"), ("CROSSLAVA", "HOGLIN", "0"))


def collect_paths(folder, rows):
    selected = [r for r in rows if (r["floor"], r["mob"], r["run"]) in CLIPS]
    chosen = {(r["scene"], r["run"]): b.sample_name(r) for r in selected}
    tracked, _ = b.detail(folder, rows, also=chosen.values())
    paths = {k: tracked[k] for k in chosen.values()}
    for item in paths.values():
        item["tails"] = [[], []] if selected[0]["group"] != "solo" else []
    with (folder / "server.log").open(encoding="utf8", errors="replace") as log:
        for line in log:
            if "BODY_LINE " not in line:
                continue
            scene, run, tick, slot, *values = line.split("BODY_LINE ", 1)[1].split()
            key = chosen.get((scene, run))
            if key and slot in ("1", "2"):
                paths[key]["tails"][int(slot)-1].append([int(tick), *map(float, values)])
    return paths


def replay(row, team, path):
    key = b.sample_name(row)
    check([p[0] for p in path["p"]] == list(range(1, int(row["ticks"]) + 1)), key)
    check(abs(min(p[2] for p in path["p"]) - float(row["minY"])) < .002, key)
    check(abs(sum(p[2] for p in path["h"]) - float(row["wolfDamage"])) < .02, key)
    check(len(team) == len(path["tails"]) + 1, key)
    for m, trail in zip(team[1:], path["tails"]):
        if int(row["run"]) % 4 != 0:
            check(not trail, key)
            continue
        check([p[0] for p in trail] == list(range(1, int(m["steps"]) + 1)), key)
        check(abs(min(p[2] for p in trail) - float(m["minY"])) < .002, key)
    fields = ("version group floor mode series mob run width height ticks ports firstPort thermal ownerHits "
              "fallDamage direct touch overlaps directDamage knockBefore firstDanger").split()
    info = {k: row[k] for k in fields}
    info.update(lost=row["dead"], fatal=path["h"][-1][1] if int(row["dead"]) and path["h"] else "-")
    return dict(info=info, **path)


def comparisons(clips):
    def sample(i, version, group="pack", mode="PASS"):
        return clips[(version, group, mode) + CLIPS[i]]

    first = "슬라임이 세 칸 다리를 지나는 동안 앞 늑대가 받은 피해가 컸던 5번입니다. 이 번호에서는 선두와 몹의 위치만 기록했습니다. 동료 두 마리도 같은 줄에서 출발했습니다."
    other = "민트색은 앞 늑대, 작은 보라색과 하늘색 점은 뒤의 두 마리입니다. 회색 바닥은 진입로와 건너편을 포함합니다. 높이와 체력은 선두 기준입니다."
    return [
        dict(name="세 칸 다리에서 떨어진 앞 늑대", left=sample(0, b.BASE), right=sample(0, b.NEW), note=first),
        dict(name="세 마리와 파괴수 · 한 칸 다리", left=sample(1, b.BASE), right=sample(1, b.NEW), note=other),
        dict(name="세 마리와 호글린 · 현무암 길", left=sample(2, b.BASE), right=sample(2, b.NEW), note=other),
    ]


def collect(scratch, out):
    trials, members = [], []
    paths = {}
    sums = b.signatures()
    for job, (group, spec) in PLAN.items():
        folder = scratch / job
        signature = (folder / "jar.sha256").read_text("ascii").strip()
        check(signature == sums[spec.version], job)
        check((folder / "body-pack.txt").read_text("ascii").strip() == group, job)
        check((folder / "body-seed.txt").read_text("ascii").strip() == str(SEED), job)
        rows = b.rows_of((folder / "trials.csv").read_text("utf8"))
        for r in rows:
            r.update(job=job, version=spec.version, group=group, series=spec.series, sha256=signature, seed=SEED)
            trials.append(r)
        paths.update(collect_paths(folder, rows))
        with (folder / "server.log").open(encoding="utf8", errors="replace") as log:
            for line in log:
                if "BODY_MEMBER " in line:
                    data = line.split("BODY_MEMBER ", 1)[1].split()
                    check(len(data) == len(MEMBER), (job, data))
                    members.append(dict(zip(MEMBER, data), job=job))
    b.packed(out / "trials.csv.gz", b.data(["job", "version", "series", "sha256", "seed", "group", *b.FIELDS], trials))
    b.packed(out / "wolves.csv.gz", b.data(["job", *MEMBER], members))
    b.packed(out / "examples.json.gz", json.dumps(paths, allow_nan=False, separators=(",", ":")).encode("ascii"))


def check_wolf(m, r, slot, key):
    check(int(m["slot"]) == slot and m["group"] == r["group"], key)
    for metric in ("contact", "nearMate", "down", "lava", "hurt", "port", "crossed"):
        t = int(m[metric])
        check(t == -1 or 1 <= t <= 110, (key, metric))
    for metric in ("dead", "safe"):
        check(m[metric] in ("0", "1"), (key, metric))
    check(1 <= int(m["steps"]) <= 110 and (m["dead"] == "1" or int(m["steps"]) == 110), key)
    check(m["safe"] == "0" or (m["dead"] == "0" and int(m["crossed"]) > 0), key)
    check(int(m["ports"]) >= 0 and (int(m["ports"]) == 0) == (m["port"] == "-1"), key)
    check(float(m["other"]) == 0 and (int(m["hurt"]) > 0) == any(
        float(m[k]) > 0 for k in ("heat", "hot", "fall")), (key, "damage"))
    if r["mob"] == "EMPTY":
        check(m["contact"] == "-1" and int(m["mobID"]) == 0, key)
    if m["group"] == "solo":
        check(m["nearMate"] == "-1", key)
    if not slot:
        for main, aux in (("touch", "contact"), ("thermal", "heat"), ("magmablock", "hot"),
                          ("fallDamage", "fall"), ("dead", "dead"), ("ticks", "steps"),
                          ("minY", "minY"), ("ports", "ports"), ("firstPort", "port"), ("cliff", "down")):
            check(float(m[aux]) == float(r[main]), (key, main))
        check((int(m["lava"]) > 0) == (int(r["lavaTicks"]) > 0), key)


def outcome(r, members):
    def first(k):
        return any(int(m[k]) > 0 for m in members)

    def walked(m):
        return int(m["crossed"]) > 0 and (int(m["port"]) < 0 or int(m["port"]) > int(m["crossed"]))

    lead = members[0]
    return dict(checks=1, wolves=len(members), mobTouch=first("contact"), mateTouch=first("nearMate"),
                lower=first("down"), lava=first("lava"), hurt=first("hurt"), ported=first("port"),
                dead=sum(int(m["dead"]) for m in members), owner=int(r["ownerHits"]) > 0,
                leadDown=int(lead["down"]) > 0, leadHurt=int(lead["hurt"]) > 0, leadWalk=walked(lead),
                leadPort=int(lead["port"]) > 0, allWalk=all(map(walked, members)),
                allEnd=all(int(m["safe"]) for m in members), injured=sum(int(m["hurt"]) > 0 for m in members),
                rearHurt=any(int(m["hurt"]) > 0 for m in members[1:]))


def verify(folder=HERE, movies=None):
    def read(name):
        return b.rows_of(gzip.decompress((folder / f"{name}.csv.gz").read_bytes()).decode("ascii"))
    entries, animals = defaultdict(list), defaultdict(list)
    paths = json.loads(gzip.decompress((folder / "examples.json.gz").read_bytes()))
    clips = {}
    for r in read("trials"):
        entries[r["job"]].append(r)
    for m in read("wolves"):
        animals[m["job"], m["scene"], m["run"]].append(m)
    check(entries.keys() == PLAN.keys(), "missing or unexpected crossing batch")
    totals, first, pairs = defaultdict(list), {}, defaultdict(dict)
    sums = b.signatures()
    for job, (group, spec) in PLAN.items():
        rows = entries[job]
        # The ordinary lane's lost field includes every wolf, while dead and
        # ticks refer to the lead wolf only. Validate total losses below too.
        b.check_trial_set([dict(r, lost=r["dead"]) for r in rows], job, spec, sums)
        for r in rows:
            version, floor, mob, run, mode = (r[k] for k in ("version", "floor", "mob", "run", "mode"))
            key = job, r["scene"], run
            check(r["group"] == group and int(r["seed"]) == SEED, key)
            team = animals.pop(key)
            check(len(team) == (1 if group == "solo" else 3), key)
            check(len({m["pet"] for m in team}) == len(team), key)
            check(len({(m["owner"], m["mobID"]) for m in team}) == 1, key)
            for slot, member in enumerate(team):
                check_wolf(member, r, slot, key)
                label = floor, mob, run, slot
                start = (r["startX"], r["startZ"], r["mobX"], r["mobZ"], r["pace"],
                         member["owner"], member["pet"], member["mobID"])
                check(first.setdefault(label, start) == start, (key, "changed start", start, first[label]))
            event = outcome(r, team)
            if (floor, mob, run) in CLIPS:
                clips[version, group, mode, floor, mob, run] = replay(r, team, paths.pop(b.sample_name(r)))
            check(int(r["lost"]) == event["dead"], key)
            pairs[version, floor, mob, run, mode][group] = event
            for where in (floor, "ALL"):
                for target in (mob, "ALL") if mob != "EMPTY" else (mob,):
                    totals[version, group, where, mode, target].append(event)
    check(not animals and not paths and len(clips) == len(CLIPS) * len(PLAN), "unmatched wolves or paths")
    if movies is not None:
        movies.extend(comparisons(clips))
    table = []
    for key, games in totals.items():
        summary = dict(zip(("version", "group", "floor", "mode", "mob"), key))
        summary.update({k: sum(g[k] for g in games) for k in games[0]})
        table.append(summary)
    diffs = []
    for labels, match in pairs.items():
        check(set(match) == set(GROUPS), labels)
        for metric in ("leadDown", "leadHurt", "leadWalk", "leadPort", "hurt", "ported", "allWalk"):
            a, z = bool(match["solo"][metric]), bool(match["pack"][metric])
            if a != z:
                diffs.append(dict(zip(("version", "floor", "mob", "run", "mode"), labels),
                                  reference="solo", metric=metric, referenceOnly=int(a), packOnly=int(z)))
    (folder / "summary.csv").write_bytes(b.data(table[0].keys(), table))
    keys = ("version", "floor", "mob", "run", "mode", "reference", "metric", "referenceOnly", "packOnly")
    (folder / "changes.csv").write_bytes(b.data(keys, diffs))
    print(len(pairs) * len(GROUPS), "crossings checked, including each wolf and the paired controls")
    return table


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--run", type=Path, metavar="PAPER")
    action.add_argument("--collect", action="store_true")
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--out", type=Path, default=HERE)
    parser.add_argument("--only", nargs="+", choices=PLAN)
    args = parser.parse_args()
    if args.run or args.collect:
        if not args.scratch:
            parser.error("choose a clean --scratch location for Paper")
        args.scratch.mkdir(parents=True, exist_ok=True)
    if args.run:
        run(args)
    else:
        if args.collect:
            args.out.mkdir(exist_ok=True, parents=True)
            collect(args.scratch, args.out)
        verify(args.out)
