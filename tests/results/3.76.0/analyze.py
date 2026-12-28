"""Audit the released data and compare matched trials using only the Python standard library."""
import argparse
import csv
import math
from pathlib import Path
from statistics import mean, quantiles, stdev

HERE = Path(__file__).resolve().parent
ARMS = ("old-current", "v375", "compat", "old-curve", "current", "linear", "curve")
CONTRASTS = (("v375", "curve"), ("current", "curve"), ("linear", "curve"),
             ("v375", "compat"), ("compat", "old-curve"), ("old-current", "old-curve"), ("old-curve", "curve"),
             ("compat", "linear"), ("old-current", "compat"), ("current", "linear"), ("old-current", "current"))
CLASSIC = "cross bend arc reverse meal flee sprint".split()
TURN = "tight sweep figure kite snack shield".split()
BOT = "orbit switchback recover".split()
FIELDS = ("ownerHits", "wolfHits", "bites", "closeTicks", "survivors", "unhurt", "noBite", "away")
TESTS = {"charge": "advance", "strafe": "screen", "feint": "screen", "back": "screen",
         "leave": "leave", "push": "neutral", "eat": "screen", "raise": "screen",
         "draw": "screen", "order": "advance"}


def need(ok, what):
    if not ok:
        raise ValueError(what)


def read(name):
    with (HERE / (name + ".csv")).open(encoding="utf-8-sig", newline="") as stream:
        return list(csv.DictReader(stream))


def index(name):
    rows = {}
    for r in read(name):
        k = r["scene"], int(r["run"])
        need(k not in rows and int(r["ports"]) == 0, (name, k))
        v = {key: float(x) for key, x in r.items() if key != "scene"}
        need(all(map(math.isfinite, v.values())), (name, k))
        if "ownerHits" in v:
            v["unhurt"] = int(v["ownerHits"] == 0)
            v["noBite"] = int(v["bites"] == 0)
        rows[k] = v
    need(rows, name)
    return rows


def series(prefix, paths, runs):
    arms = {name: index(prefix + name) for name in ARMS}
    expected = {(path + number, run) for path in paths for number in "13" for run in runs}
    for name, rows in arms.items():
        need(expected == rows.keys(), ("Incomplete series", name, len(rows)))
        for k, v in rows.items():
            need((v["firstBite"] < 0) == (v["bites"] == 0), (k, "bite"))
            need((v["firstOwnerHit"] < 0) == (v["ownerHits"] == 0), (k, "owner"))
            need(0 <= v["survivors"] <= int(k[0][-1]), (k, "count"))
            if prefix:
                need(v["walked"] >= 1 and v["style"] in (1, 2, 3)
                     and v["style"] == arms["v375"][k]["style"], (k, "bot"))
    return arms


def paired(label, group, arms, keys, pairs, fields):
    # Each pattern is one block, including all selected paths and both pack sizes.
    blocks = {}
    for k in sorted(keys):
        blocks.setdefault(k[1], []).append(k)
    need(len({tuple(k[0] for k in b) for b in blocks.values()}) == 1, group)
    for before, after in pairs:
        a, b = arms[before], arms[after]
        for field in fields:
            x, y = (math.fsum(arm[k][field] for k in keys) for arm in (a, b))
            diff = {k: b[k][field] - a[k][field] for k in keys}
            d = [mean(diff[k] for k in rows) for rows in blocks.values()]
            m = mean(d)
            half = 1.96 * stdev(d) / math.sqrt(len(d))
            yield dict(suite=label, group=group, before=before, after=after, metric=field,
                       pairs=len(keys), patterns=len(d), sumBefore=x, sumAfter=y,
                       changePct=(y / x - 1) * 100 if x else "", perTrial=m,
                       low=m - half, high=m + half, lower=sum(v < 0 for v in diff.values()),
                       tied=sum(v == 0 for v in diff.values()), higher=sum(v > 0 for v in diff.values()))


def battles():
    scripted = series("", CLASSIC + TURN, range(1301, 1421))
    bots = series("bot-", BOT, range(1501, 1801))
    tracks = series("track-", ["recorded"], range(1, 140))
    selection = read("selection")
    need(len(selection) == 139 and len({r["round"] for r in selection}) == 139 and
         all(245 <= int(r["round"]) <= 488 and int(r["run"]) == i
             for i, r in enumerate(selection, 1)), "tracks")
    for label, data, paths in (("escort", scripted, CLASSIC + TURN), ("bot", bots, BOT), ("track", tracks, [])):
        base = list(data["v375"])
        groups = {"all": base}
        if label == "escort":
            groups.update(classic=[k for k in base if k[0][:-1] in CLASSIC],
                          curves=[k for k in base if k[0][:-1] in TURN])
        elif label == "bot":
            for offset in (1500, 1600, 1700):
                groups[str(offset+1)+"-"+str(offset+100)] = [k for k in base if offset < k[1] <= offset+100]
        for n in "13":
            groups["wolves-" + n] = [k for k in base if k[0].endswith(n)]
        for path in paths:
            groups[path] = [k for k in base if k[0][:-1] == path]
        for group, keys in groups.items():
            yield from paired(label, group, data, keys, CONTRASTS, FIELDS)
    rounds = bouts()
    yield from paired("bout", "all", rounds, list(rounds["curve"]),
                      (("v375", "curve"), ("current", "curve"), ("linear", "curve")),
                      ("owner", "wolf", "bot", "limit", "ownerHits", "wolfHits", "bites"))


def bouts():
    arms = {}
    expected = {(scene + n, i) for scene in BOT for n in "13" for i in range(1901, 2001)}
    for name in ("v375", "current", "linear", "curve"):
        rows = {}
        for r in read("bout-" + name):
            k = r["scene"], int(r["run"])
            need(k not in rows and k in expected and int(r["ports"]) == 0, k)
            need(0 <= int(r["endTick"]) <= 220 and float(r["walked"]) >= 1, k)
            outcomes = ("owner", "wolf", "bot", "limit")
            need(r["conceded"] in outcomes and (r["conceded"] != "limit" or int(r["endTick"]) == 220), k)
            need(r["style"] in ("PUSH", "CLEAR", "DART"), k)
            if name != "v375":
                need(r["style"] == arms["v375"][k]["style"], k)
            rows[k] = {key: int(r[key]) for key in ("endTick", "ownerHits", "wolfHits", "bites", "swings")}
            rows[k].update({result: int(r["conceded"] == result) for result in outcomes})
            rows[k]["style"] = r["style"]
        need(rows.keys() == expected, name)
        arms[name] = rows
    return arms


def concessions():
    for name, rows in bouts().items():
        for number in ("all", "1", "3"):
            group = [r for (s, _), r in rows.items() if number == "all" or s[-1] == number]
            yield dict(arm=name, wolves=number, trials=len(group), meanEndTick=mean(r["endTick"] for r in group),
                       **{field: sum(r[field] for r in group)
                          for field in ("owner", "wolf", "bot", "limit", "ownerHits", "wolfHits", "bites")})


def bot_styles():
    """Descriptive totals. The number of routes per pattern varies by style."""
    for suite in ("bot", "track"):
        for name in ARMS:
            rows = index(suite + "-" + name)
            for number, style in enumerate(("PUSH", "CLEAR", "DART"), start=1):
                group = [r for r in rows.values() if r["style"] == number]
                yield dict(suite=suite, arm=name, style=style, trials=len(group),
                           ownerHits=int(sum(r["ownerHits"] for r in group)),
                           wolfHits=int(sum(r["wolfHits"] for r in group)),
                           bites=int(sum(r["bites"] for r in group)),
                           swings=int(sum(r["swings"] for r in group)),
                           walked=mean(r["walked"] for r in group),
                           unhurt=int(sum(r["unhurt"] for r in group)))


def motion_summary():
    """Each player path is counted once even when replayed with both pack sizes."""
    source = read("motion")
    rows = {(r["scene"], int(r["run"])): r for r in source}
    need(len(rows) == len(source) == 278, "motion sample count")
    for i in range(1, 140):
        a, b = (rows["recorded" + n, i] for n in "13")
        need(all(a[k] == b[k] for k in a if k.startswith("player") or k == "style"), "inconsistent path")
    for actor, scene in (("player", "recorded1"), ("bot", "recorded1"), ("bot", "recorded3")):
        group = [v for (s, _), v in rows.items() if s == scene]
        need(all(int(v[actor + "Ticks"]) == 220 for v in group), "incomplete motion")
        for measure in ("Distance", "Rotation", "Still", "Fast", "Sharp", "Side", "Back"):
            unit = "blocks/tick" if measure == "Distance" else "degrees/tick" if measure == "Rotation" else "%"
            scale = (100 if unit == "%" else 1) / 220
            samples = [float(v[actor + measure]) * scale for v in group]
            need(all(math.isfinite(v) and v >= 0 and (unit != "%" or v <= 100) for v in samples), measure)
            q1, median, q3 = quantiles(samples, n=4, method="inclusive")
            yield dict(actor=actor, wolves=scene[-1] if actor == "bot" else "", measure=measure, unit=unit,
                       paths=len(samples), intervals=220 * len(samples), average=mean(samples),
                       q1=q1, median=median, q3=q3)


def trajectories():
    rows = read("replay")
    expected = {(i, n, g) for i in range(245, 489) for n in ("1", "2") for g in ("all", "turn")}
    need(len(rows) == len(expected) and expected == {(int(r["round"]), r["interval"], r["group"]) for r in rows},
         "incomplete replay")
    for step in ("1", "2"):
        for group in ("eligible", "turn", "fallback-included"):
            use_fallback = group == "fallback-included"
            source = "turn" if group == "turn" else "all"
            subset = [r for r in rows if r["interval"] == step and r["group"] == source]
            counts = [int(r["windows" if use_fallback else "forecasts"]) for r in subset]
            size = sum(counts)
            need(max(float(r["maxBlocks"]) for r in subset) <= 1.5000001, "lead limit")
            def errors(mode):
                return [float(r[mode + "Sum"]) + (float(r["fallbackSum"]) if use_fallback else 0)
                        for r in subset]
            for baseline in ("current", "linear"):
                x, y = errors(baseline), errors("curve")
                delta = (sum(y) - sum(x)) / size
                # Cluster by entire round. Weight each position equally even when rounds differ in length.
                residual = sum((b - a - delta * n) ** 2 for a, b, n in zip(x, y, counts))
                half = 1.96 * math.sqrt(len(x) / (len(x) - 1) * residual) / size
                yield dict(interval=step, group=group, baseline=baseline, count=size, meanBefore=sum(x)/size,
                           meanCurve=sum(y)/size, changePct=(sum(y) / sum(x) - 1) * 100, delta=delta,
                           low=delta-half, high=delta+half)


def decisions():
    for arm in ("v375", "curve"):
        data = index("intent-" + arm)
        need(set(data) == {(s, i) for s in TESTS for i in range(1, 11)}, "intent scenarios")
        for scene, expected in TESTS.items():
            group = [r for (name, _), r in data.items() if name == scene]
            for row in group:
                need(sum(row[s] for s in ("advance", "screen", "leave", "neutral")) == 6, scene)
                if scene in ("eat", "raise", "draw"):
                    need(row["active"] == 6, "missing item use")
            first = [r["first"] for r in group if r["first"] >= 0]
            yield dict(arm=arm, scene=scene, expected=expected, matches=sum(r[expected] == 6 for r in group),
                       ticks=int(sum(r[expected] for r in group)), firstNonNeutral=mean(first) if first else "",
                       advance=int(sum(r["advance"] for r in group)), screen=int(sum(r["screen"] for r in group)),
                       leave=int(sum(r["leave"] for r in group)), neutral=int(sum(r["neutral"] for r in group)))


def checks():
    for name, count in (("ward", 96), ("body", 48), ("defense", 96), ("rt", 12)):
        a, b = (index(name + "-" + v) for v in ("v375", "curve"))
        need(a.keys() == b.keys() and len(a) == count, name)
        for field in ("ownerHits", "wolfHits", "bites", "blocked", "closeTicks", "empty", "ports"):
            if field in next(iter(a.values())):
                print(name, field, int(sum(r[field] for r in a.values())), int(sum(r[field] for r in b.values())))
    audit = read("audit")
    need(len(audit) == len({(r["suite"], r["arm"], r["offset"]) for r in audit}) == 70, "server runs")
    need(sum(int(r["trials"]) for r in audit) == (3120 + 1800 + 278) * 7 + (100 + 96 + 96 + 48 + 12) * 2 + 4 * 600, "trial count")
    need({r["arm"] for r in audit} == set(ARMS) and len({r["sha256"] for r in audit}) == 2, "arms")
    for old in (True, False):
        digests = {r["sha256"] for r in audit if (r["arm"] == "v375") == old}
        need(len(digests) == 1 and len(next(iter(digests))) == 64, "inconsistent JAR")
    for row in audit:
        need(int(row["far"]) == 0 and int(row["ports"]) == 0, row["suite"])
    print("Body audit", sum(int(r["bites"]) for r in audit), "bites,", len(audit), "runs, far = ports = 0")


def save(path, rows):
    with path.open("w", encoding="utf-8", newline="") as out:
        w = csv.DictWriter(out, fieldnames=list(rows[0]), lineterminator="\n")
        w.writeheader()
        for r in rows:
            w.writerow({k: round(v, 8) if isinstance(v, float) else v for k, v in r.items()})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--export", type=Path, help="Save the calculated tables here")
    args = parser.parse_args()
    if args.export:
        args.export.mkdir(parents=True, exist_ok=True)
    tables = [("position", trajectories), ("decisions", decisions), ("paired", battles),
              ("styles", bot_styles), ("concessions", concessions)]
    if (HERE / "motion.csv").is_file():
        tables.append(("motion-summary", motion_summary))
    for name, compute in tables:
        rows = list(compute())
        if args.export:
            save(args.export / (name + ".csv"), rows)
        if name == "position":
            for r in rows:
                print("{interval} {group:17} {baseline:7} {count:6} {meanBefore:.5f} to {meanCurve:.5f} "
                      "{changePct:+.2f}%  delta {delta:+.5f} [{low:+.5f}, {high:+.5f}]".format(**r))
        elif name == "decisions":
            for arm in ("v375", "curve"):
                group = [r for r in rows if r["arm"] == arm]
                print(arm, "intent matches", sum(r["matches"] for r in group), "/ 100,",
                      sum(r["ticks"] for r in group), "/ 600 ticks")
        elif name == "paired":
            for r in rows:
                if r["group"] == "all" and r["metric"] == "ownerHits":
                    print("{suite:6} {group:7} {before:11} vs {after:10} {pairs:4} {sumBefore:5.0f} to "
                          "{sumAfter:5.0f} {changePct:+6.2f}%  delta {perTrial:+.4f} "
                          "[{low:+.4f}, {high:+.4f}]".format(**r))
    checks()
