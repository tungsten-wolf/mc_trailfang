"""Repeat a contact at one crop using normal pushing and a no-mob reference."""
import argparse
from collections import defaultdict
import gzip
from hashlib import sha256
import json
from pathlib import Path
import subprocess
import sys

import bodies as b
from bodies import check
from fixed import PIT_SHA

HERE = b.HERE / "contact"
FIELD = b.HERE / "holdout/28657-deltas.csv.gz"
CASES = b.scenes("NATURAL", ("PASS",))
MAGMA = tuple(k for k in CASES if "_MAGMA_" in k or "_EMPTY_" in k)
PLAN = {v: b.Test(v, "contact16", CASES, 8, 4, control="paper" if v == b.BARE else "")
        for v in (b.NEW, b.BASE, b.BARE)}
PLAN.update({v + "-normal": b.Test(v, "contact16_20", MAGMA) for v in (b.BASE, b.NEW)})


def run(args):
    for job in args.only or PLAN:
        spec = PLAN[job]
        jar = b.release(b.NEW if spec.version == b.BARE else spec.version)
        folder = args.scratch / job
        with (args.scratch / f"{job}.log").open("xb") as out:
            subprocess.run([sys.executable, "-B", b.PROBE, args.run, jar, folder, *spec.args(), "--body-crops", FIELD],
                           stdout=out, stderr=subprocess.STDOUT, check=True)
        batch = b.read_test(folder, spec, job, b.signatures())
        print(job, len(batch), "checked", sum(b.repeat_delta.injuries(r) for r in batch), "injured", flush=True)


def collect(scratch, out):
    rows, events, traces, clocks = [], [], {}, []
    for job, test in PLAN.items():
        folder = scratch / job
        stamp = (folder / "body-crops.sha256").read_text("ascii").strip()
        check(stamp == sha256(FIELD.read_bytes()).hexdigest(), job)
        batch = b.read_test(folder, test, job, b.signatures())
        for r in batch:
            r["terrain"] = stamp
        points, hits = b.detail(folder, batch)
        events.extend(hits)
        rows.extend(batch)
        traces.update(points)
        clocks.extend(b.clock_samples(folder, job))
    b.packed(out / "trials.csv.gz", b.data(b.FIELDS + b.ANNOTATED + ["terrain"], rows))
    b.packed(out / "events.csv.gz", b.data(("key", "tick", "cause", "amount"), events))
    b.packed(out / "paths.json.gz", json.dumps(traces, separators=(",", ":"), allow_nan=False).encode("ascii"))
    (out / "clock.csv").write_bytes(b.data(clocks[0].keys(), clocks))


def discovery(stamp):
    # Kept apart from the independently repeated trials. This was the reason
    # for selecting the site, so including it in the repeat rate would bias it.
    off, on = json.loads(gzip.decompress((b.HERE / "discovery.json.gz").read_bytes()))
    for record, mode in [(off, "OFF"), (on, "PASS")]:
        row, path = record["info"], record["p"]
        check(row["version"] == "beforeRefuge" and row["sha256"] == PIT_SHA
              and row["terrain"] == stamp, mode)
        check(row["scene"] == "BODY_NATURAL_MAGMA_" + mode and row["mode"] == mode
              and row["run"] == "16" and row["series"] == "contact16-source", mode)
        check([p[0] for p in path] == list(range(1, 111)) and path[0][1:4] == [6.5, 0, -.08]
              and path[0][9:12] == [10.5, 0, .31] and path[0][7] == 40, mode)
        check(float(row["minY"]) == min(p[2] for p in path) and row["direct"] == "0", mode)
    check(not off["h"] and off["p"][-1][7] == 40 and on["h"] == [[24, "FALL", 1.0]]
          and on["info"]["touch"] == "14" and on["p"][24][7] == 39, "original contact")
    return dict(name="마그마 큐브와 겹치고 10틱 뒤 · 발견 당시", left=on, right=off,
                note="시드 28657의 16번입니다. 구조 시계를 수정하기 전의 기록입니다. 14틱에 두 몸이 겹친 뒤 24틱에 낙하 피해가 났습니다. 늑대가 접촉 전부터 움직여 밀림만으로 생겼다고 단정할 수 없습니다. 재시험 통계에서 두 사례는 뺐습니다.")


def verify(folder):
    stamp = sha256(FIELD.read_bytes()).hexdigest()
    rows = b.rows_of(gzip.decompress((folder / "trials.csv.gz").read_bytes()).decode("ascii"))
    hits = b.rows_of(gzip.decompress((folder / "events.csv.gz").read_bytes()).decode("ascii"))
    paths = json.loads(gzip.decompress((folder / "paths.json.gz").read_bytes()))
    clocks = b.rows_of((folder / "clock.csv").read_text("ascii"))
    b.check_clocks(clocks, PLAN)
    records = b.event_totals(rows, hits)
    check(len(rows) == len(paths) == 672, "missing repeated approach")
    matches, groups, totals, slots = {}, defaultdict(list), [], {}
    for r in rows:
        name = b.sample_name(r)
        groups[r["job"]].append(r)
        slots[r["job"], r["mob"], r["mode"], r["run"]] = r
        item = paths[name]
        path = item["p"]
        check(len(path) == int(r["ticks"]) == len(item["f"]), name)
        check(item["h"] == records[name] and len(item["b"]) == int(r["brakes"]), name)
        check(max(x[1] for x in item["f"]) == float(r["maxDropCounter"]), name)
        check(all(p[0] == f[0] == i and f[2] == p[2] for i, (p, f) in enumerate(zip(path, item["f"]), 1)), name)
        geo = tuple(r[k] for k in ("startX", "startZ", "mobX", "mobZ", "width", "height", "pace"))
        check(r["terrain"] == stamp and matches.setdefault(r["mob"], geo) == geo, name)
        check(path[0][1:4] == [6.5, 0, -.08] and float(r["pace"]) == .25, name)
        if r["mob"] != "EMPTY":
            check(path[0][9:12] == [10.5, 0, .31], name)
    for job, spec in PLAN.items():
        b.check_trial_set(groups[job], job, spec, b.signatures())
        for g in b.scoreboard(groups[job]):
            if g["mob"] == "ALL":
                continue
            cohort = [r for r in groups[job] if (r["mob"], r["mode"]) == (g["mob"], g["mode"])]
            injured = [r for r in cohort if b.repeat_delta.injuries(r)]
            g["sinceContact"] = sum(0 < int(r["touch"]) <= int(r["firstDanger"]) for r in injured)
            g["lower4"] = sum(float(r["minY"]) <= -4 for r in cohort)
            totals.append(g)
    (folder / "summary.csv").write_bytes(b.data(totals[0].keys(), totals))
    samples = [discovery(stamp)]
    for job, desc in [(b.NEW, "3.90.0"), (b.BASE, "3.89.0"), (b.NEW + "-normal", "3.90.0 · 20 TPS")]:
        a = max((r for r in groups[job] if r["mob"] == "MAGMA" and r["mode"] == "PASS"),
                key=lambda r: (float(r["fallDamage"]), -float(r["minY"]), -int(r["run"])))
        other = slots[job, "EMPTY", "CLEAR", a["run"]]

        def frame(r):
            return dict(info=r, **paths[b.sample_name(r)])

        samples.append(dict(name="마그마 큐브와 16번 비탈 · " + desc, left=frame(a), right=frame(other),
                            note="시드 28657의 16번 지점입니다. 왼쪽은 공격을 막고 몸으로 밀 수 있는 마그마 큐브가 있습니다. 오른쪽은 같은 출발 번호에 몹이 없는 대조군입니다. 왼쪽에서 낙하 피해가 가장 큰 판을 골랐습니다."))
    print(len(rows), "passive contact repeats checked")
    return dict(stats=totals, samples=samples, pace=[float(r["tps"]) for r in clocks])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--run", type=Path, metavar="PAPER")
    action.add_argument("--collect", action="store_true")
    parser.add_argument("--only", nargs="+", choices=PLAN)
    parser.add_argument("--jobs", type=int, choices=(1,), default=1)
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--out", type=Path, default=HERE)
    args = parser.parse_args()
    if args.run or args.collect:
        if not args.scratch:
            parser.error("use a separate directory for the trial logs")
        args.scratch.mkdir(parents=True, exist_ok=True)
    if args.run:
        run(args)
    else:
        if args.collect:
            args.out.mkdir(exist_ok=True, parents=True)
            collect(args.scratch, args.out)
        verify(args.out)
