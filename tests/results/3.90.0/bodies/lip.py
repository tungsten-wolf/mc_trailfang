"""Separate the last step, body overlap and the subsequent fall on delta crop 14."""
import argparse
import gzip
import json
from pathlib import Path
import subprocess
import sys

import bodies as b
from bodies import check, repeat_delta as paired

HERE = b.HERE / "lip"
SEEDS = (40459, 108377)
FRAME_SEED = 47147
VERSIONS = b.BASE, b.NEW
MODES = "PASS", "OFF"
PLAN = {f"{seed}-{v}-{mode}": b.Test(v, "margin", ("BODY_LEDGE_RAVAGER_" + mode,), 12, 10, seed=seed)
        for seed in SEEDS for v in VERSIONS for mode in MODES}
for mode in MODES:
    PLAN[f"{FRAME_SEED}-{b.NEW}-{mode}"] = b.Test(
        b.NEW, "ledge", ("BODY_LEDGE_RAVAGER_" + mode,), 12, 10, seed=FRAME_SEED)

LIVE = {job: spec for job, spec in PLAN.items() if job.endswith("-PASS")}


def run(paper, scratch):
    scratch.mkdir(exist_ok=True, parents=True)
    for job, spec in LIVE.items():
        options = ["--body-slip"] if spec.seed == FRAME_SEED else []
        with (scratch / (job + ".log")).open("xb") as output:
            subprocess.run([sys.executable, "-B", b.PROBE, paper, b.release(spec.version),
                            scratch / job, *spec.args(), *options], stdout=output, stderr=subprocess.STDOUT, check=True)
        print(job, "complete", flush=True)


def collect(scratch, out):
    rows, starts, tape, events = [], [], {}, []
    hashes = b.signatures()
    for job, spec in PLAN.items():
        folder = scratch / job
        flag = folder / "body-slip.txt"
        check((flag.exists() and flag.read_text("ascii").strip() == "yes") == (spec.seed == FRAME_SEED), job)
        group = b.read_test(folder, spec, job, hashes)
        starts.extend(paired.collect(folder, job, size=len(group)))
        paths, hits = b.detail(folder, group)
        check(len(group) == len(paths), job)
        rows += group
        events += hits
        tape.update(paths)
    out.mkdir(exist_ok=True, parents=True)
    b.packed(out / "trials.csv.gz", b.data(b.FIELDS + b.ANNOTATED, rows))
    b.packed(out / "starts.csv.gz", b.data(starts[0].keys(), starts))
    b.packed(out / "events.csv.gz", b.data(["key", "tick", "cause", "amount"], events))
    b.packed(out / "paths.json.gz", json.dumps(tape, separators=(",", ":"), allow_nan=False).encode("ascii"))


def read(folder):
    def csv(name):
        return b.rows_of(gzip.decompress((folder / f"{name}.csv.gz").read_bytes()).decode("ascii"))

    rows, starts = csv("trials"), csv("starts")
    phases = {s["key"]: s for s in starts}
    events = b.event_totals(rows, csv("events"))
    clips = json.loads(gzip.decompress((folder / "paths.json.gz").read_bytes()))
    check(len(rows) == len(starts) == len(phases) == len(clips), "trace count")
    initial, games = {}, {}
    hashes = b.signatures()
    for job, spec in PLAN.items():
        selected = [r for r in rows if r["job"] == job]
        b.check_trial_set(selected, job, spec, hashes)
        for row in selected:
            run = int(row["run"])
            key = b.sample_name(row)
            meta = phases.pop(key)
            first = 919 + 647 * (run // 12)
            lane = run % 12
            actor = [int(meta[k]) for k in ("owner", "wolf", "foe")]
            check(actor == [first + 2*lane, first + 2*lane + 1, first + 307 + lane], key)
            check(meta["sensors"] == "-" and meta["resistControl"] == "0" and int(meta["seed"]) == spec.seed, key)
            start = [row[k] for k in ("startX", "startZ", "mobX", "mobZ", "pace")]
            check(initial.setdefault((spec.series, run), start) == start, key)
            tape = clips.pop(key)
            path = tape["p"]
            check([p[0] for p in path] == list(range(1, int(row["ticks"])+1)), key)
            if spec.seed == FRAME_SEED:
                velocity = [-.001, -.078, .015] if run % 2 == 0 else [.004, -.078, .002]
                target = [8.41, -.464, .31] if run % 2 == 0 else [8.60, -.234, .31]
                check(path[0][1:7] == [7.305, 0, .018] + velocity and path[0][9:] == target, (key, path[0]))
            check(tape["h"] == events[key] and len(tape["b"]) == int(row["brakes"]), key)
            check(len(path) == len(tape["f"]) and min(p[2] for p in path) == float(row["minY"]), key)
            pair = spec.version, spec.seed, run
            games.setdefault(pair, {})[row["mode"]] = (row, tape)
    check(not phases and not clips, "extra ledge records")
    return games

def same_positions(a, b):
    # Compare the recorded coordinates of both actors, rounded to 0.001.
    # The velocity already reflects any impulse within the contact tick.
    start = 0
    for i, j in zip(a, b):
        if i[1:4] != j[1:4] or i[9:] != j[9:]:
            break
        start += 1
    return start


def detail(pair, version, seed, run):
    hit, at = pair["PASS"]
    free, other = pair["OFF"]
    p, q = at["p"], other["p"]
    overlap, reference = int(hit["touch"]), int(free["touch"])
    prefix = same_positions(p, q)
    def landing(path):
        down = next((t for t, _, y, *_ in path if y < -.01), -1)
        land = next((a for a in path if a[0] >= down > 0 and a[8]), None)
        return (down, land[0], land[2], land[3]) if land else (down, -1, None, None)

    first, tick, landed, z = landing(p)
    other_first, other_tick, other_landed, other_z = landing(q)
    matched = overlap == reference and 0 < overlap <= prefix
    start = "inside" if run % 2 == 0 else "outside"
    if seed == FRAME_SEED:
        start = "frame11" if run % 2 == 0 else "frame49"
    return dict(version=version, seed=seed, run=run, start=start,
                contact=overlap, otherContact=reference, prefix=prefix, matched=int(matched),
                down=first, landedAt=tick, firstLanding=landed, landingZ=z,
                otherDown=other_first, otherLandedAt=other_tick, otherLanding=other_landed, otherZ=other_z,
                minY=float(hit["minY"]), otherMinY=float(free["minY"]),
                danger=int(hit["firstDanger"]), otherDanger=int(free["firstDanger"]),
                lower=int(hit["cliff"]), otherLower=int(free["cliff"]),
                fall=int(hit["fallAt"]), otherFall=int(free["fallAt"]),
                damage=float(hit["fallDamage"]), otherDamage=float(free["fallDamage"]),
                affected=int(paired.injuries(hit)), otherAffected=int(paired.injuries(free)),
                lava=int(hit["lavaTicks"]), otherLava=int(free["lavaTicks"]),
                dead=int(hit["lost"]), otherDead=int(free["lost"]))


def score(group):
    return dict(n=len(group), matched=sum(x["matched"] for x in group),
                oneDeeper=sum(x["firstLanding"] == -4 and x["otherLanding"] == -3 for x in group),
                lower=sum(x["lower"] > 0 for x in group), otherLower=sum(x["otherLower"] > 0 for x in group),
                cliff=sum(x["minY"] < -3 for x in group), otherCliff=sum(x["otherMinY"] < -3 for x in group),
                hurt=sum(x["affected"] for x in group), otherHurt=sum(x["otherAffected"] for x in group),
                onOnly=sum(x["affected"] and not x["otherAffected"] for x in group),
                offOnly=sum(not x["affected"] and x["otherAffected"] for x in group),
                matchedOnly=sum(x["matched"] and x["affected"] and not x["otherAffected"] for x in group),
                damage=sum(x["damage"] for x in group), otherDamage=sum(x["otherDamage"] for x in group),
                lava=sum(x["lava"] > 0 for x in group), otherLava=sum(x["otherLava"] > 0 for x in group),
                dead=sum(x["dead"] for x in group), otherDead=sum(x["otherDead"] for x in group))

def replay(record):
    row, tape = record
    columns = ("version floor mode series mob run width height ticks lost ports firstPort thermal ownerHits fatal "
               "fallDamage direct touch overlaps directDamage knockBefore firstDanger").split()
    info = {k: row[k] for k in columns}
    info["pairedLip"] = True
    return dict(info=info, **tape)


def verify(folder, movies=None):
    games = read(folder)
    details = [detail(trial, *key) for key, trial in games.items()]
    summary = []
    for v in VERSIONS:
        for seed in (*SEEDS, "ALL"):
            for start in ("inside", "outside"):
                subset = [r for r in details if r["version"] == v and r["start"] == start
                          and (seed == "ALL" or seed == r["seed"])]
                check(len(subset) == (120 if seed == "ALL" else 60), (v, seed, start))
                summary.append(dict(version=v, seed=str(seed), start=start, **score(subset)))
        if movies is not None:
            choices = [r for r in details if r["matched"] and r["version"] == v and r["seed"] in SEEDS]
            if not choices:
                continue
            pick = max(choices, key=lambda r: (r["damage"]-r["otherDamage"], r["otherMinY"]-r["minY"], -r["run"]))
            pair = games[v, pick["seed"], pick["run"]]
            message = (f'개체 시드 {pick["seed"]} · {pick["run"]}번. 왼쪽은 몸으로 밀 수 있고 오른쪽은 서로 통과합니다. '
                       f'첫 겹침은 {pick["contact"]}틱이고, {pick["prefix"]}틱까지 두 개체의 기록 좌표가 각각 일치했습니다.')
            movies.append(dict(name=f"14번 절벽 · 접촉까지 같은 경로 · {v}",
                               left=replay(pair["PASS"]), right=replay(pair["OFF"]), note=message))
    for start in ("frame11", "frame49"):
        subset = [r for r in details if r["start"] == start]
        check(len(subset) == 60, start)
        summary.append(dict(version=b.NEW, seed=str(FRAME_SEED), start=start, **score(subset)))
        if movies is not None:
            best = max(subset, key=lambda r: (r["matched"], r["damage"]-r["otherDamage"], -r["run"]))
            pair = games[b.NEW, FRAME_SEED, best["run"]]
            message = ("왼쪽은 파괴수와 몸 충돌, 오른쪽은 서로 통과합니다. 두 쪽 모두 이미 발이 끝을 벗어났던 순간의 "
                       "좌표와 늑대 속도로 출발합니다. 준비용 발판은 1틱 측정 전에 치웠습니다. AI는 새로 시작합니다.")
            movies.append(dict(name=f'14번 절벽 · {start[5:]}번의 마지막 발판', left=replay(pair["PASS"]),
                               right=replay(pair["OFF"]), note=message))
    for name, rows in [("summary", summary), ("pairs", details)]:
        (folder / f"{name}.csv").write_bytes(b.data(rows[0].keys(), rows))
    print(len(games), "pairs of no-attack ledge trials checked")
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--run", type=Path, metavar="PAPER")
    action.add_argument("--collect", action="store_true")
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--out", type=Path, default=HERE)
    args = parser.parse_args()
    if (args.run or args.collect) and not args.scratch:
        parser.error("--scratch is required")
    if args.run:
        run(args.run, args.scratch)
    elif args.collect and not (args.scratch / f"{FRAME_SEED}-{b.NEW}-OFF" / "trials.csv").is_file():
        b.live_results(args.scratch, args.out / "physical", LIVE)
    else:
        if args.collect:
            collect(args.scratch, args.out)
        verify(args.out)


if __name__ == "__main__":
    main()
