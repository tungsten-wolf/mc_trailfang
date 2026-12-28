"""Check actual owner inputs, damage, matching and non-target motion in the owner-dodge trials."""
import argparse
from collections import Counter
from contextlib import ExitStack
import math
import re
from pathlib import Path

import collect
import crossings
import owner_trials
import spear_checks
import stride
import travel
import verify as v

HERE = Path(__file__).resolve().parent
RAW = (*stride.RAW, "footwork")
TRAVEL = ("normal-full", "normal-repeat", "normal-selfonly", "normal-immediate", "walk-full", "walk-repeat")
METRICS = ("ownerHits ownerDamage ownerDeaths wolfHits wolfDamage wolfDeaths kills cleared bites "
           "ports falls burns lava ownerAny ownerSpear ownerSpearDamage ownerSpearAny otherOwnerHits "
           "ownerMoving ownerStationary ownerApproaching ownerSeparating wolfSpear otherWolfHits ownerWhileWolfTarget "
           "intoSpear highSpeed raised cues warned turnAttempts stepped steps positive projected walking running "
           "heldBack hitBefore hitAfter noHit movingHit unseen waiting blocked early later matched matchedBend matchedEdge matchedSelf "
           "trialsMatched trialsNonTarget matchedBusy").split()
COMPARE = "ownerHits ownerDamage ownerDeaths wolfHits wolfDamage wolfDeaths ownerSpear cleared".split()


def expected_jar(scratch, mode):
    if mode in owner_trials.PREVIEW:
        return collect.ROOT / f"releases/TrailFang-{owner_trials.PREVIEW[mode]}.jar"
    if mode in stride.OLD:
        return stride.BASELINE
    if mode in ("full", "repeat"):
        return stride.RELEASE
    return scratch / "builds" / mode / "releases" / stride.RELEASE.name


def jobs(pair):
    return (job for job in owner_trials.jobs() if not pair or job[0] in crossings.PRIMARY)


def elapsed(folder, args):
    """Use equal points in the first and last wave, excluding server startup.

    Only elapsed seconds go in the archive. No local times or private logs.
    The clock on the server log is rounded to whole seconds.
    """
    stamp = re.compile(r"\[(\d\d):(\d\d):(\d\d)[^]]*\]: \[FieldProbe\] PROBE ([A-Z]+),(\d+),")
    frames = []
    with (folder / "server.log").open(encoding="utf8", errors="replace") as log:
        for line in log:
            m = stamp.search(line)
            if m:
                h, minute, s = map(int, m.group(1, 2, 3))
                frames.append(3600*h + 60*minute + s)
    if not frames:  # A custom console formatter might omit timestamps.
        return ""
    assert len(frames) == v.count(args), folder
    lanes = int(args[args.index("--repeat") + 1])
    return (frames[-lanes] - frames[0]) % 86400


def timing(job, args, server, actors):
    ticks = sorted({int(a["worldTick"]) for wave in actors.values() for a in wave})
    lanes = int(args[args.index("--repeat") + 1])
    target = int(args[args.index("--rate") + 1])
    expected = int(args[args.index("--observe") + 1]) + 57
    assert len(ticks) * lanes == v.count(args)
    assert all(b - a == expected for a, b in zip(ticks, ticks[1:]))
    span = ticks[-1] - ticks[0]
    seconds = int(server["seconds"]) if server["seconds"] else 0
    return dict(job=job, target=target, waves=len(ticks), lanes=lanes, ticks=span,
                seconds=seconds or "", tps=round(span/seconds, 2) if seconds else "")


def pack(scratch, dest, pair=False):
    dest.mkdir(parents=True)
    manifest = []
    with ExitStack() as stack:
        archive = collect.Archive(dest, stack)
        for job, _, mode, args in jobs(pair):
            folder = scratch / job
            version = "3.83.0" if mode in stride.OLD else owner_trials.PREVIEW.get(mode, "3.84.3")
            paper, java, *_ = collect.validate(folder, version, False)
            sha = (folder / "jar.sha256").read_text(encoding="ascii").strip()
            assert sha == v.digest(expected_jar(scratch, mode))
            manifest.append(dict(job=job, sha256=sha, paper=paper, java=java, args=" ".join(args),
                                 frameSha=v.digest(folder / "frames.csv.gz"), seconds=elapsed(folder, args)))
            for name in RAW:
                archive.raw(folder, name)
            collect.jumps(folder, archive)
            archive.actions(folder, job in TRAVEL)
    v.save_or_check(dest/"servers.csv", manifest, True)
    crossings.pack(scratch, dest)
    check(dest, True, pair)


def input_stats(key, events, profile, strikes, plans):
    scene, _ = key
    logged = {int(r["tick"]):r for r in events}
    assert len(logged) == len(events) and 1 in logged
    stats = Counter()
    first = 0
    previous_ready = 0
    active = {}
    for t, r in sorted(logged.items()):
        assert r["profile"] == profile
        cue, index, lag, span, rest = (int(r[c]) for c in ("cue", "index", "delay", "span", "rest"))
        action = r["action"]
        assert action in {"STILL", "RUN", "WALK", "DODGE", "PUSH", "EDGE"}
        if cue == t:
            assert index == len(active) + 1 and cue >= previous_ready
            assert r["raised"] == "1" and .01 <= float(r["gap"]) <= 5.8 and float(r["approach"]) >= .04
            base = lag - 4 * (profile == "late") - 2 * scene.endswith("BUSY")
            assert 4 <= base <= 12 and 7 <= span <= 11 and 10 <= rest <= 17
            hand, back = int(r["hand"]), float(r["back"])
            assert abs(hand) == 1 and .1 <= back <= .55
            # The i-th opportunity uses the same plan even if it occurs on a
            # different tick or with a different heading in the other run.
            plan = base, span, rest, hand, back
            assert plans.setdefault((key, index), plan) == plan
            previous_ready = cue + lag + span + rest
            active[index] = cue, lag, span, r["headingX"], r["headingZ"]
            stats["cues"] += 1
        if index:
            assert active[index] == (cue, lag, span, r["headingX"], r["headingZ"])
        assert index == len(active)
        ax, az = float(r["ax"]), float(r["az"])
        force = math.hypot(ax, az)
        if action in ("RUN", "WALK"):
            walk = profile == "walk"
            assert walk == (action == "WALK") and (walk or scene.endswith("RUN"))
            assert 2 <= t <= (30 if scene.endswith("RUN") else 15)
            assert abs(force - (.095 if walk else .121)) < 1e-8
            assert profile == "hold" or not index or index == 1 and t < cue + lag
            stats["walking" if walk else "running"] += 1
        elif action == "DODGE":
            assert profile != "hold" and index and cue + lag <= t < cue + lag + span
            assert abs(force - .095) < 1e-8 and (t-1) in logged
            x, z = float(r["headingX"]), float(r["headingZ"])
            assert abs(x*.095-ax) + abs(z*.095-az) < 1e-8
            dx, dz = (float(r[a]) - float(logged[t-1][a]) for a in ("x", "z"))
            projection = dx*x + dz*z
            stats["steps"] += 1
            stats["positive"] += projection > .01
            stats["projected"] += projection
            if not first:
                first = t
        else:
            assert force == 0
            stats["heldBack"] += action == "PUSH"
    stats["turnAttempts"] = len({r["index"] for r in events if r["action"] == "DODGE"})
    stats["warned"] = bool(stats["cues"])
    stats["stepped"] = bool(first)
    owner_hits = [int(r["serverTick"]) for r in strikes if r["victim"] == "P"]
    stats["hitBefore"] = bool(owner_hits and (not first or min(owner_hits) < first))
    stats["hitAfter"] = bool(first and any(t >= first for t in owner_hits))
    stats["noHit"] = bool(first and not owner_hits)
    stats["movingHit"] = sum(logged.get(t, {}).get("action") == "DODGE" for t in owner_hits)
    # Classify each spear impact by the first response in this encounter.
    # A later series of contacts is not a fresh first reaction.
    noticed = active[1][0] if active else 0
    planned = noticed + active[1][1] if active else 0
    for t in owner_hits:
        if not noticed or t < noticed:
            stats["unseen"] += 1
        elif t < planned:
            stats["waiting"] += 1
        elif not first or t < first:
            stats["blocked"] += 1
        elif t < first + 4:
            stats["early"] += 1
        else:
            stats["later"] += 1
    assert sum(stats[c] for c in ("unseen","waiting","blocked","early","later")) == len(owner_hits)
    assert stats["turnAttempts"] <= stats["cues"]
    assert stats["hitAfter"] + stats["noHit"] <= stats["stepped"] <= stats["warned"]
    return stats, first, noticed


def measured(job, key, mode, profile, data, plans):
    entry = v.measure(job + ("-83" if mode in stride.OLD else "-84"), key, data, 18)
    scores = entry["stats"]
    weapon = v.weapon_trial(job, key, data)
    owner = [r for r in data["strikes"][key] if r["victim"] == "P"]
    assert scores["ownerHits"] == len(owner) + weapon["otherOwnerHits"]
    scores.update(ownerAny=scores["ownerHits"] > 0, ownerSpear=len(owner), ownerSpearAny=bool(owner),
                  ownerSpearDamage=sum(float(r["damage"]) for r in owner),
                  wolfSpear=sum(r["victim"].startswith("W") for r in data["strikes"][key]))
    for c in ("ownerWhileWolfTarget", "ownerMoving", "ownerStationary", "ownerApproaching", "ownerSeparating",
              "otherOwnerHits", "otherWolfHits",
              "intoSpear", "highSpeed"):
        scores[c] = weapon[c]
    assert scores["ownerMoving"] + scores["ownerStationary"] == len(owner)
    assert scores["ownerApproaching"] + scores["ownerSeparating"] <= scores["ownerMoving"]
    scores["raised"] = weapon["raised"]
    stats, first, cue = input_stats(key, data["footwork"][key], profile, data["strikes"][key], plans)
    scores.update(stats)
    scores.update(spear_checks.position(job, key, data))
    if mode in stride.OLD or mode == "norun":
        assert not scores["matched"]
    if mode == "selfonly":
        assert not scores["trialsNonTarget"]
    first_turn = entry["moves"].get("RUN_WITH", "")
    return dict(job=job, scene=key[0], run=key[1], cue=cue or "", firstDodge=first or "",
                firstRunWith=first_turn, firstOwnerHit=entry["firstOwner"] if entry["firstOwner"] < 999 else "",
                victims="|".join(sorted(entry["victims"])),
                **{c:round(scores[c], 5) for c in METRICS})


def summarize(job, scene, rows, reference):
    keys = [k for k in rows if k[0] == scene or scene in ("PIG", "RIDER") and k[0].startswith(scene)
            or scene == "ALL" or scene == "RUN" and k[0].endswith("RUN")
            or scene == "OTHER" and not k[0].endswith("RUN")]
    summary = dict(job=job, scene=scene, n=len(keys))
    for c in METRICS:
        summary[c] = round(sum(rows[k][c] for k in keys), 4)
    for c in COMPARE:
        summary[c+"Up"] = sum(rows[k][c] > reference[k][c] for k in keys)
        summary[c+"Down"] = sum(rows[k][c] < reference[k][c] for k in keys)
    summary["newLost"] = sum(len(set(rows[k]["victims"].split("|")) - set(reference[k]["victims"].split("|"))
                                 - {""}) for k in keys)
    return summary


def repeated(records, profile):
    for k in sorted(records[profile+"-full"]):
        row = dict(scene=k[0], run=k[1])
        for c in COMPARE:
            a, b, x, y = [records[profile+"-"+m][k][c] for m in ("prior", "again", "full", "repeat")]
            row.update({c+suffix:value for suffix,value in zip(("83a","83b","84a","84b"), (a,b,x,y))})
            row[c+"Direction"] = int(min(x,y) > max(a,b)) - int(max(x,y) < min(a,b))
        yield row


def comparisons(records):
    """Match layouts before grouping, including those with no visible charge."""
    for a, b in (
        ("hold-prior", "normal-prior"), ("hold-full", "normal-full"),
        ("late-prior", "normal-prior"), ("late-full", "normal-full"),
        ("normal-norun", "normal-full"), ("normal-selfonly", "normal-full"),
        ("normal-noarc", "normal-full"), ("walk-noarc", "walk-full"),
        ("walk-norun", "walk-full"), ("walk-selfonly", "walk-full"),
        ("normal-previous", "normal-full"), ("walk-previous", "walk-full"),
        ("normal-draft", "normal-full"), ("walk-draft", "walk-full"),
        ("validation-draft", "validation-full"), ("validationWalk-draft", "validationWalk-full"),
        ("validation-previous", "validation-full"), ("validationWalk-previous", "validationWalk-full"),
        ("validation-prior", "live-prior"), ("validation-full", "live-full"),
        ("validationWalk-prior", "liveWalk-prior"), ("validationWalk-full", "liveWalk-full"),
        ("reserve-again", "reserve-repeat"), ("reserveWalk-again", "reserveWalk-repeat"),
    ):
        left, right = records[a], records[b]
        assert left.keys() == right.keys()
        for group in ("ALL", "RUN", "OTHER", "PIG", "RIDER"):
            keys = [k for k in left if group == "ALL" or k[0].startswith(group)
                    or group == "RUN" and k[0].endswith("RUN")
                    or group == "OTHER" and not k[0].endswith("RUN")]
            for metric in (*COMPARE, "ownerSpearDamage", "ownerSpearAny", "wolfSpear"):
                pairs = [(left[k][metric], right[k][metric]) for k in keys]
                assert pairs
                up = sum(x < y for x, y in pairs)
                down = sum(x > y for x, y in pairs)
                yield dict(before=a, after=b, group=group, metric=metric, n=len(pairs),
                           totalBefore=round(sum(x for x, _ in pairs), 4),
                           totalAfter=round(sum(y for _, y in pairs), 4),
                           up=up, down=down, equal=len(pairs)-up-down)


def rates(records):
    """Distinguish regressions at 20 TPS from those seen only at 80 TPS."""
    for profile, fast, live in (("normal","validation","live"), ("walk","validationWalk","liveWalk")):
        jobs = [f"{group}-{version}" for group in (fast, live) for version in ("prior", "full")]
        keys = records[jobs[0]].keys()
        assert all(records[job].keys() == keys for job in jobs)
        for scene, run in sorted(keys):
            row = dict(profile=profile, scene=scene, run=run)
            for c in COMPARE:
                a, b, x, y = [records[job][scene, run][c] for job in jobs]
                row.update({c+suffix:value for suffix, value in
                            zip(("83t80", "84t80", "83t20", "84t20"), (a, b, x, y))})
                row[c+"Up"] = "both" if b > a and y > x else "80" if b > a else "20" if y > x else ""
            yield row


def check(folder, write=False, pair=False):
    servers = list(v.read(folder / "servers.csv"))
    streams = {n:v.Stream(folder,n) for n in (*RAW, "jumps", "actions")}
    by_job, setups, plans, cases, summaries = {}, {}, {}, [], []
    clocks = []
    archived = {} if pair else {r["job"]:r for r in v.read(folder.parent/"passing/servers.csv")}
    for (job, label, mode, args), m in zip(jobs(pair), servers, strict=True):
        assert job == m["job"] and m["args"].split() == args
        assert m["paper"] == "26.4-64-main@fa1a15d" and m["java"] == "25"
        if mode in ("immediate","noarc"):
            assert m["sha256"] not in {r["sha256"] for r in archived.values()}
            if mode == "noarc" and label == "walk":
                assert m["sha256"] == next(row["sha256"] for row in servers if row["job"] == "normal-noarc")
        else:
            if not pair and mode not in owner_trials.PREVIEW:
                assert m["sha256"] == archived[mode]["sha256"]
            if mode not in ("selfonly", "norun"):
                assert m["sha256"] == v.digest(expected_jar(None, mode))
        data = {n:s.take(job) for n,s in streams.items()}
        clocks.append(timing(job, args, m, data["actors"]))
        keys = sorted(data["trials"])
        assert len(keys) == v.count(args)
        assert all(set(table) <= set(keys) for table in data.values())
        profile = owner_trials.EXPERIMENTS[label][0]
        by_job[job] = rows = {}
        for k in keys:
            for table in ("actors","starts"):
                observed = v.values(data[table][k])
                assert observed and setups.setdefault((k,table),observed) == observed, (job,k,table)
            if k[0].startswith("PIG"):
                assert any("=" in r["sensors"] for r in data["actors"][k])
            rows[k] = measured(job, k, mode, profile, data, plans)
        cases.extend(rows.values())
        reference = by_job[label+("-again" if mode == "repeat" else "-prior")]
        assert rows.keys() == reference.keys()
        for scene in ["ALL","PIG","RIDER","RUN","OTHER", *args[0].split(",")]:
            summary = summarize(job, scene, rows, reference)
            summaries.append(summary)
            if scene == "ALL":
                print(job, *(summary[c] for c in ("n","warned","stepped","steps","positive","ownerHits","ownerSpear",
                                                "ownerDeaths","wolfHits","wolfDeaths","newLost")), flush=True)
                assert bool(summary["stepped"]) == (profile != "hold")
                assert bool(summary["walking"]) == (profile == "walk")
    assert all(s.head is None for s in streams.values())
    movement = travel.check(folder, v.read, [job for job in TRAVEL if job in by_job])
    tables = [("cases", cases), ("summary", summaries), ("movement", movement), ("timing", clocks)]
    if not pair:
        tables.append(("repeats", list(repeated(by_job, "normal"))))
        tables.append(("walk_repeats", list(repeated(by_job, "walk"))))
        tables.append(("reserve_repeats", list(repeated(by_job, "reserve"))))
        tables.append(("reserve_walk_repeats", list(repeated(by_job, "reserveWalk"))))
        tables.append(("comparisons", list(comparisons(by_job))))
        tables.append(("rates", list(rates(by_job))))
    for name, table in tables:
        v.save_or_check(folder/(name+".csv"), table, write)
    checks = "".join(f"{v.digest(p)}  {p.name}\n" for p in sorted(folder.glob("*.csv*")))
    if write:
        (folder / "SHA256SUMS").write_bytes(checks.encode("ascii"))
    assert (folder/"SHA256SUMS").read_text(encoding="ascii") == checks
    if not write:
        crossings.check(folder)
    return by_job


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pack", type=Path, metavar="SCRATCH")
    parser.add_argument("--data", type=Path, default=HERE/"evasion")
    parser.add_argument("--pair", action="store_true", help="Require only normal-prior and normal-full")
    args = parser.parse_args()
    if args.pack:
        pack(args.pack, args.data, args.pair)
    else:
        check(args.data, pair=args.pair)
