"""Read-only landing and aim comparison for GuardLab. CSV samples are not velocity events."""
import argparse
import math
import re
from collections import Counter, defaultdict
from pathlib import Path
from statistics import median
from pressure import complete, position
from replay import NAMES


def xyz(row):
    return tuple(float(row[k]) for k in "xyz")


def offset(player, wolf):
    """Projected gap to the side of the body on the player's horizontal aiming axis."""
    x, _, z = (a-b for a, b in zip(xyz(wolf), xyz(player)))
    yaw = math.radians(float(player["yaw"]))
    dx, dz = math.cos(yaw), math.sin(yaw)
    if z*dx-x*dz <= 0:
        return math.inf
    half = .5*float(wolf["bodyWidth"])*(abs(dx)+abs(dz))
    return abs(x*dx+z*dz)-half


def episodes(path, start=0):
    samples = defaultdict(dict)
    events = defaultdict(list)
    end = None
    last = -1
    for r in complete(path):
        t, a = int(r["tick"]), r["actor"]
        if t < start:
            continue
        if r["event"] == "sample":
            if a == "P":
                last = t
            samples[a][t] = r
        elif r["event"] == "end":
            end = t
        elif r["event"] == "damage" and float(r["damage"]) > 0:
            cause, _, source = r["cause"].rpartition("-")
            if cause == "ENTITY_ATTACK":
                if source == "P" and a in NAMES[1:]:
                    events[a].append((t, "direct"))
                if a == "P" and source in NAMES[1:]:
                    events[source].append((t, "bite"))
    p = samples["P"]
    for name, blows in events.items():
        w = samples[name]
        run, prev = 0, -100
        for i, (tick, action) in enumerate(blows):
            if action == "bite":
                run = 0
                continue
            run = run+1 if tick-prev <= 28 else 1
            prev = tick
            later, what = blows[i+1] if i+1 < len(blows) else (tick+29, None)
            if later-tick > 28:
                what = "closed" if end is not None or last >= tick+28 else "pending"
            data = dict(t=tick, wolf=name, count=run, result=what, dt=later-tick if what in ("direct", "bite") else None)
            if tick-1 not in w or tick-1 not in p or tick not in w:
                yield data
                continue
            wp, pp = xyz(w[tick-1]), xyz(p[tick-1])
            dx, dz = wp[0]-pp[0], wp[2]-pp[2]
            norm = math.hypot(dx, dz)
            # No interpolation over a missing sample. Stop before the next combat event.
            window = []
            for t in range(tick, min(later, tick+20)):
                if t not in w or t not in p:
                    break
                window.append(t)
            ground = next((t for t in window if w[t]["ground"] == "true"), None)
            if ground is not None:
                data.update(land=ground-tick, gap=round(math.dist(xyz(w[ground]), xyz(p[ground])), 3))
                if what == "direct":
                    data["room"] = later-ground
            if norm > .01 and len(window) >= 5:
                def travel(t):
                    x, _, z = xyz(w[t])
                    return ((x-wp[0])*dx+(z-wp[2])*dz)/norm
                data["out"] = round(max(map(travel, window[:5])), 3)
            # Compare the same time in both groups, before another hit.
            if len(window) >= 11 and all(p[t]["water"] == w[t]["water"] == "false" and
                    p[t]["hand"].endswith("_SWORD") and w[t]["los"] == "true" and
                    p[t].get("mode") == "DUEL" for t in window[:11]) and w[tick]["ground"] == "false":
                t = tick+10
                if ground is not None and ground <= t and w[t]["ground"] == "true" and w[t]["bodyWidth"]:
                    data.update(aim=offset(p[t], w[t]) <= .22, state=position(p[t], w[t]),
                                wait=int(w[t]["biteWait"] or 0), rest=int(w[t]["rest"] or 0))
            yield data


def report(rows):
    counted = [r for r in rows if r["result"] != "pending"]
    print("직격", len(rows), "28틱 내 다음 결과", dict(Counter(r["result"] for r in rows)))
    again = [r for r in counted if r["result"] == "direct" and "room" in r]
    if again:
        print("재피격 전 착지 확인", len(again), "착지까지 중앙값", median(r["land"] for r in again),
              "다음 직격까지 3틱 이내", sum(r["room"] <= 3 for r in again))
    for state, label in ((None, "합계"), (0, "사거리 밖"), (1, "위험 구간"), (2, "접촉")):
        for aim in (True, False):
            group = [r for r in counted if r.get("aim") is aim and
                     (state is None or min(2, r["state"]) == state)]
            if group:
                print(label, "정면" if aim else "축 밖", len(group), dict(Counter(r["result"] for r in group)))


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--folder", type=Path, default=Path(__file__).resolve().parent / "runtime/plugins/GuardLab")
    ap.add_argument("--round", type=int, nargs="+", help="1-based round numbers (default latest)")
    ap.add_argument("--from-tick", type=int, default=0)
    ap.add_argument("--detail", action="store_true")
    args = ap.parse_args()
    files = sorted(x for x in args.folder.glob("round-*.csv") if re.fullmatch(r"round-\d{13}\.csv", x.name))
    selected = args.round or [len(files)]
    if args.from_tick < 0 or not all(1 <= n <= len(files) for n in selected):
        ap.error("invalid tick or round")
    rows = []
    for n in dict.fromkeys(selected):
        for row in episodes(files[n-1], args.from_tick):
            if args.detail:
                print(n, row)
            rows.append(row)
    report(rows)


if __name__ == "__main__":
    main()
