"""Keep full movement for a few paired controls, with the same IDs as the aggregate trials."""
import argparse
import gzip
from contextlib import ExitStack
from pathlib import Path

import collect
from spear_checks import bearing
from verify import HERE, digest, read


SAMPLES = {
    "evasion": [("RIDERBUSY", 128540), ("RIDERBUSY", 128505),
                ("RIDERRUN", 128510), ("PIGRUN", 128506), ("PIGRUN", 128537),
                ("PIGBUSY", 128504), ("RIDERBUSY", 128543)],
    "formation": [("PIGREAR", 96467), ("PIGREAR", 96400), ("PIGWING", 96402),
                  ("PIGLURE", 96400), ("PIGPACK", 96416)],
    "passing": [("PIGBUSY", 97253), ("PIGBUSY", 97224), ("RIDERSCREEN", 97226), ("RIDERMATE", 97224),
                ("PIGMATE", 97227), ("PIGSCREEN", 97230), ("RIDERBUSY", 97242)],
}
LABELS = {
    "realtime-prior":"3.83.0 · 20 TPS", "realtime-full":"3.84.3 · 20 TPS",
    "live-prior":"3.83.0 · 20 TPS", "live-full":"3.84.3 · 20 TPS",
    "liveWalk-prior":"3.83.0 · 걷기 20 TPS", "liveWalk-full":"3.84.3 · 걷기 20 TPS",
    "reserve-prior":"3.83.0 · 20 TPS", "reserve-full":"3.84.3 · 20 TPS",
    "reserveWalk-prior":"3.83.0 · 걷기 20 TPS", "reserveWalk-full":"3.84.3 · 걷기 20 TPS",
    "reserve-again":"3.83.0 · 20 TPS 재시험", "reserve-repeat":"3.84.3 · 20 TPS 재시험",
    "reserveWalk-again":"3.83.0 · 걷기 20 TPS 재시험", "reserveWalk-repeat":"3.84.3 · 걷기 20 TPS 재시험",
    "validation-prior":"3.83.0 · 80 TPS", "validation-full":"3.84.3 · 80 TPS",
    "validation-draft":"3.84.2 · 80 TPS", "validationWalk-draft":"3.84.2 · 걷기 80 TPS",
    "validationWalk-prior":"3.83.0 · 걷기 80 TPS", "validationWalk-full":"3.84.3 · 걷기 80 TPS",
    "normal-prior":"3.83.0 · 주인 회피", "normal-full":"3.84.3 · 주인 회피",
    "normal-again":"3.83.0 · 재시험", "normal-repeat":"3.84.3 · 재시험",
    "hold-full":"3.84.3 · 회피 입력 끔", "late-full":"3.84.3 · 4틱 늦게",
    "walk-full":"3.84.3 · 걷다 회피",
    "normal-previous":"3.84.1 · 주인 회피", "walk-previous":"3.84.1 · 걷다 회피",
    "normal-draft":"3.84.2 · 주인 회피", "walk-draft":"3.84.2 · 걷다 회피",
    "bank-83":"3.83.0", "bank-preview":"3.84.0", "bank-previous":"3.84.1",
    "bank-draft":"3.84.2", "bank-84":"3.84.3", "bank-again":"3.84.3 · 재시험",
    "walk-prior":"3.83.0 · 걷다 회피", "walk-again":"3.83.0 · 걷다 회피 재시험",
    "walk-repeat":"3.84.3 · 걷다 회피 재시험", "walk-norun":"걷기 · 나란히 달리기 끔",
    "walk-selfonly":"걷기 · 자신이 표적일 때만",
    "hold-prior":"3.83.0 · 회피 입력 끔", "late-prior":"3.83.0 · 4틱 늦게",
    "normal-selfonly":"자신이 표적일 때만", "normal-norun":"나란히 달리기 끔",
    "normal-immediate":"창 준비 초반부터 회피",
    "normal-noarc":"주인 쪽으로 꺾을 때 경로 재검사 끔", "walk-noarc":"걷기 · 경로 재검사 끔",
    "full": "기본 설정", "slow": "느리게 · 측면", "rear": "창 반대편",
    "slowrear": "느리게 · 창 반대편", "waitrear": "기다림 · 창 반대편",
    "waitside": "기다림 · 측면", "noturn": "후방에서 바로 물기", "nolure": "유인 끄기",
    "selfonly": "자신이 표적일 때만", "norun": "나란히 달리기 끄기", "repeat": "기본 설정 재실행",
}


def modes(case):
    if case == "evasion":
        return ["normal-full", "normal-prior", "walk-prior", "late-prior", "hold-prior",
                "hold-full", "late-full", "walk-full", "normal-selfonly", "normal-norun",
                "normal-immediate", "normal-again", "normal-repeat", "walk-again",
                "walk-repeat", "walk-norun", "walk-selfonly", "normal-previous", "walk-previous",
                "normal-draft", "walk-draft", "normal-noarc", "walk-noarc"]
    return ["full", *(["slow", "rear", "slowrear", "waitside", "waitrear", "noturn", "nolure"]
                      if case == "formation" else ["selfonly", "norun"]), "repeat"]


def key(r):
    return r["scene"], int(r["run"])


def targets(source, case):
    # Keep the fixed examples even if a fresh run differs. Also retain the
    # first death in each tested strategy and a real bystander maneuver.
    selected = list(SAMPLES[case])
    seen = set()
    if case == "evasion":
        by_job = {}
        for r in read(source/"cases.csv"):
            by_job.setdefault(r["job"], {})[key(r)] = r
        for k, r in by_job["normal-full"].items():
            old = by_job["normal-prior"][k]
            hold = by_job["hold-full"][k]
            for profile in ("walk", "late", "hold"):
                a, b = (by_job[profile+"-"+mode][k] for mode in ("prior", "full"))
                if int(b["ownerDeaths"]) or int(b["wolfDeaths"]) or int(b["ownerHits"]) > int(a["ownerHits"]):
                    selected.append(k)
            for mode in modes("evasion"):
                for col in ("ownerDeaths", "wolfDeaths"):
                    if int(by_job[mode][k][col]) and (mode, col) not in seen:
                        selected.append(k)
                        seen.add((mode, col))
            # Include the failures too, even if other samples already illustrate
            # the same movement. One example per scenario for the other groups.
            if (int(r["ownerHits"]) > int(old["ownerHits"]) or float(r["ownerDamage"]) > float(old["ownerDamage"])
                    or r["victims"] != old["victims"] or int(r["ownerDeaths"]) > int(old["ownerDeaths"])):
                selected.append(k)
            for group, keep in [
                ("with", int(r["trialsNonTarget"]) and r["firstDodge"]),
                ("lost", int(r["wolfDeaths"]) or int(r["ownerDeaths"])),
                ("avoid", int(hold["ownerSpear"]) > int(r["ownerSpear"]) and r["firstDodge"]),
                ("hit", int(r["hitAfter"])),
                ("saved", int(old["ownerSpear"]) > int(r["ownerSpear"]) and r["firstDodge"])]:
                if keep and (group, k[0]) not in seen:
                    seen.add((group,k[0]))
                    selected.append(k)
        return list(dict.fromkeys(selected))
    for r in read(source / "trials.csv.gz"):
        if r["job"] not in modes(case):
            continue
        for field in ("lost", "self"):
            entry = r["job"], field
            if int(r[field]) and entry not in seen:
                seen.add(entry)
                selected.append(key(r))
    if case == "passing":
        for r in read(source / "actions.csv.gz"):
            if r["job"] == "full" and r["defenseMove"] == "RUN_WITH" and r["chargeAim"] in ("PACK", "OWNER"):
                entry = r["scene"], r["chargeAim"]
                if entry not in seen:
                    selected.append(key(r))
                    seen.add(entry)
    return list(dict.fromkeys(selected))


LIVE = ("live-prior","live-full","liveWalk-prior","liveWalk-full","validation-prior","validation-full",
        "validationWalk-prior","validationWalk-full","validation-draft","validationWalk-draft")
REALTIME = ("realtime-prior","realtime-full")
RESERVE = ("reserve-prior","reserve-full","reserveWalk-prior","reserveWalk-full",
           "reserve-again","reserve-repeat","reserveWalk-again","reserveWalk-repeat")
SETS = {"live-full": LIVE, "realtime-full": REALTIME, "reserve-full": RESERVE}


def position(row):
    # Replay uses a top-down view. Strip unused columns to bound archive size.
    s, r, t, a, kind, x, _, z, _, _, _, hp, _, _, target, ready, _ = row.rstrip().split(b",")
    return b",".join((s, r, t, a, kind, x, z, hp, target, ready))


def capture(scratch, source, case, live=False):
    if live:
        assert case == "evasion"
        output = source / "live"
    else:
        selected = {(s.encode(), str(r).encode()) for s, r in targets(source, case)}
        output = source / "replays"
    output.mkdir()
    servers = {r["job"]:r for r in read(source / "servers.csv")}
    with ExitStack() as stack:
        archive = collect.Archive(output, stack)
        for mode in (LIVE + REALTIME + RESERVE if live else modes(case)):
            job = scratch / mode
            assert (job / "jar.sha256").read_text().strip() == servers[mode]["sha256"]
            if "frameSha" in servers[mode]:
                assert digest(job/"frames.csv.gz") == servers[mode]["frameSha"]
            with gzip.open(job / "frames.csv.gz", "rb") as f:
                header = f.readline().strip()
                if live:
                    header = position(header)
                    assert header == b"scene,run,tick,actor,type,x,z,hp,target,readyIn"
                dest = archive.sink("positions", header)
                prefix = mode.encode() + b","
                for row in f:
                    if live:
                        dest.write(prefix + position(row) + b"\n")
                    else:
                        s, r, _ = row.split(b",", 2)
                        if (s, r) in selected:
                            dest.write(prefix + row.rstrip() + b"\n")
    pos = output / "positions.csv.gz"
    (output / "SHA256SUMS").write_bytes(f"{digest(pos)}  {pos.name}\n".encode())
    if case == "evasion" and not live:
        capture(scratch, source, case, True)


def load(folder, case, all_owners=False, live=False):
    import viewer
    source = folder / case
    sub = source / "replays"
    if case == "distance":
        import distance
        sub = source
        if not viewer.linked(source, "positions.csv.gz"):
            return []
        selected = distance.selected(read(source/"cases.csv"))
        times, batches = {}, {}
        by_job = {job:int(args[args.index("--observe")+1]) for job, _, _, _, args in distance.jobs()}
        for row in read(source/"cases.csv"):
            k = key(row)
            if k not in selected:
                continue
            job = row["job"]
            assert times.setdefault(k, by_job[job]) == by_job[job]
            mode = "bank-" + job.rsplit("-",1)[1]
            batch = batches.setdefault(k, [])
            assert mode not in batch
            batch.append(mode)
        assert set(batches) == selected and all({"bank-83","bank-84"} <= set(b) for b in batches.values())
    elif live:
        assert case == "evasion" and not all_owners
        sub = source / "live"
        assert viewer.linked(sub, "positions.csv.gz")
        batches = {key(r):SETS[r["job"]] for r in read(source/"cases.csv") if r["job"] in SETS}
        assert len(batches) == 720 and sum(b is LIVE for b in batches.values()) == 288
        assert sum(b is RESERVE for b in batches.values()) == 288
    elif all_owners:
        assert case == "evasion"
        frames = {"normal-full":"current", "normal-prior":"baseline"}
        sub = source / "crossings"
        assert viewer.linked(sub, "current.csv.gz")
        modes_to_show = list(frames)
        wanted = [key(r) for r in read(source/"cases.csv") if r["job"]=="normal-full"]
        assert len(set(wanted)) == len(wanted) == 576
    elif not viewer.linked(sub, "positions.csv.gz"):
        return []
    else:
        wanted = targets(source, case)
        modes_to_show = modes(case)
    assert viewer.linked(source, "summary.csv")
    if case == "evasion":
        repeats = source / "repeats.csv"
        repeated = {key(r) for r in read(repeats) if int(r["ownerHitsDirection"]) > 0} if repeats.exists() else set()
        if live:
            repeated = {key(r) for r in read(source/"reserve_repeats.csv") if int(r["ownerHitsDirection"]) > 0}
        labels = SETS if live else ("normal-full",)
        current = {key(r):r for r in read(source/"cases.csv") if r["job"] in labels}
    if not live and case != "distance":
        batches = dict.fromkeys(wanted, modes_to_show)
    records = {k:{mode:viewer.layer() for mode in batch} for k,batch in batches.items()}
    def items(name, path=source):
        if all_owners and name == "positions":
            for mode, file in frames.items():
                for r in read(sub / (file+".csv.gz")):
                    k = key(r)
                    yield (k,mode), records[k][mode], r
            return
        for r in read(path / (name + ".csv.gz")):
            k, mode = key(r), r["job"]
            if case == "distance":
                mode = "bank-" + mode.rsplit("-",1)[1]
            if k in records and mode in records[k]:
                yield (k,mode), records[k][mode], r
    for _, v, r in items("positions", sub):
        t = int(r["tick"])
        a = v["actors"].setdefault(r["actor"], [r["type"], t, []])
        assert t == a[1] + len(a[2]) and a[0] == r["type"]
        a[2].append([*viewer.point(r), float(r["hp"]), r["target"], int(r["readyIn"])])
    for _, v, r in items("trials"):
        assert not v["totals"]
        v["totals"] = [int(r["ownerHits"]), int(r["wolfHits"])+int(r["allyHits"]),
                       int(r["shots"]), int(r["self"]), int(r["lost"]),
                       float(r["ownerDamage"]), float(r["packDamage"])]
    for _, v, r in items("actions"):
        action = [int(r["at"]), r["actor"], r["defenseMove"]]
        if r.get("chargeAim"):
            action.extend([r["chargeAim"], r["chargeFocus"], r["chargeType"]])
        v["actions"].append(action)
    if case == "evasion":
        for _, v, r in items("footwork"):
            t = int(r["tick"])
            # Timings from the input log, coordinates from the server frames.
            observed = viewer.point(r)
            x, z = v["actors"]["P"][2][t-1][:2]
            assert abs(x-observed[0]) <= .0011 and abs(z-observed[1]) <= .0001
            if int(r["cue"]) == t or r["action"] != "STILL" or t <= int(r["cue"])+int(r["delay"]):
                v.setdefault("input", []).append([t, r["action"], int(r["cue"]), int(r["delay"]),
                                                  round(float(r["headingX"]),4), round(float(r["headingZ"]),4)])
    attacks, aims, notes = {}, {}, {}
    for k, _, r in items("contacts"):
        attacks[k, r["serverTick"], r["attacker"], r["victim"]] = [
            round(float(r["relative"]), 2), float(r["raw"]), int(r["inside"]),
            round(float(r["forward"]), 2), round(float(r["receiving"]), 2),
            round(float(r["front"])-float(r["min"]), 3)]
    for k, _, r in items("strikes"):
        aims[k, r["serverTick"], r["attacker"], r["victim"]] = r["target"]
    if case == "formation":
        for k, _, r in items("aspects"):
            if not r["from"].startswith("W") or not r["target"].startswith("W"):
                continue
            entry = k, r["serverTick"], r["from"], r["to"]
            aims[entry] = r["target"]
            names = {"front":"정면", "side":"측면", "rear":"후방", "unknown":"방향 불명"}
            notes[entry] = "표적의 반격" if r["target"] == r["from"] else "지원 · " + names[bearing(r,"aimX","aimZ")]
    for k, v, r in items("hits"):
        a, b = r["from"], r["to"]
        e = k, r["serverTick"], a, b
        start = viewer.point(r, "t" if a == "-" else "")
        v["events"].append([int(r["serverTick"]), a if a != "-" else "!" + r["cause"], b,
                            float(r["damage"]), float(r["hp"]), *start, *viewer.point(r, "t"),
                            aims.pop(e,None), attacks.pop(e,None), notes.pop(e,None)])
    assert not attacks and not aims and not notes
    for _, v, r in items("ports"):
        v["events"].append([int(r["serverTick"]), "@", r["actor"], 0, 0,
                            *viewer.point(r), *viewer.point(r), None, None])
    results = []
    label = "동료 진입 비교" if case == "formation" else "회피 조건 비교"
    for (s,r), versions in records.items():
        ticks = times[s,r] if case == "distance" else 281 if "realtime-full" in versions else 321
        for mode, v in versions.items():
            assert v["totals"] and len(v["actors"]["P"][2]) == ticks
            hits = [h for h in v["events"] if h[1] != "@"]
            assert sum(h[2]=="P" for h in hits) == v["totals"][0]
            assert sum(h[2].startswith("W") for h in hits) == v["totals"][1]
            assert sum(h[2].startswith("W") and h[3]>=h[4]>0 for h in hits) == v["totals"][4]
            v["events"].sort(key=lambda h:h[0])
            v["actions"].sort()
        tags = [label]
        if case == "distance":
            tags = ["체력 7과 퇴로"]
            before, after = (versions[tag]["totals"] for tag in ("bank-83","bank-84"))
            if after[4] > before[4]:
                tags.append("늑대 신규 사망")
            if before[4] > after[4]:
                tags.append("늑대 생존")
            if versions["bank-draft"]["totals"][4] > after[4]:
                tags.append("중간 시험본 사망")
                versions = {"bank-draft":versions["bank-draft"], **versions}
            if (s,r) in distance.EXAMPLES:
                tags.append("주요 장면")
        if case == "evasion":
            tags = ["피하는 주인"]
            base = next(k.split("-")[0] for k in SETS if k in versions) if live else "normal"
            old, new = (versions[base+"-"+mode]["totals"] for mode in ("prior","full"))
            if live:
                tags.append({"reserve":"최종 검증 20 TPS", "live":"같은 배치 20·80 TPS",
                             "realtime":"별도 20 TPS"}[base])
                for profile, title in ((base+"Walk","걷다 회피"), ("validation","80 TPS"),
                                       ("validationWalk","걷기 80 TPS")):
                    if profile+"-prior" not in versions:
                        continue
                    a, b = (versions[profile+"-"+mode]["totals"] for mode in ("prior", "full"))
                    if b[0] > a[0]:
                        tags.append(title+" · 피격 증가")
                    if b[3] > a[3]:
                        tags.append(title+" · 새 주인 사망")
                    if b[4] > a[4]:
                        tags.append(title+" · 새 늑대 사망")
            for idx,title in [(0,"주인 피격 증가"),(3,"주인 신규 사망"),(4,"늑대 신규 사망"),(5,"주인 피해 증가")]:
                if new[idx] > old[idx]:
                    tags.append(title)
            if old[0] > new[0]:
                tags.append("주인 피격 감소")
            if (s,r) in repeated:
                tags.append("두 번 모두 피격 증가")
            stats = current[s,r]
            if int(stats["hitBefore"]):
                tags.append("옆걸음 전 창 피격")
            if int(stats["hitAfter"]):
                tags.append("옆걸음 시작 후 창 피격")
            if int(stats["noHit"]):
                tags.append("옆걸음 사용 · 창 무피격")
            if new[3]:
                tags.append("주인 사망")
            if old[3] and not new[3]:
                tags.append("주인 생존")
            for profile, title in (("walk","걷다 회피"), ("late","늦게 회피"), ("hold","회피 끔")):
                if profile+"-prior" in versions:
                    a, b = (versions[profile+"-"+mode]["totals"] for mode in ("prior", "full"))
                    if b[0] > a[0]:
                        tags.append(title + " · 피격 증가")
                    if b[3] > a[3]:
                        tags.append(title + " · 새 주인 사망")
            if any(a[2]=="RUN_WITH" and a[3]!="SELF" for a in versions[base+"-full"]["actions"]):
                tags.append("돌진선 위의 늑대")
        results.append(dict(name=case, scene=s, run=r, ticks=ticks, tags=tags,
                            choices={mode:LABELS[mode] for mode in versions},
                            totals={mode:v["totals"] for mode,v in versions.items()},
                            detail=viewer.encode(versions)))
    if case == "evasion":
        def order(r):
            x = r["tags"]
            return (r["ticks"] != 321, "돌진선 위의 늑대" not in x, "주인 피격 감소" not in x,
                    not r["scene"].endswith("BUSY"), r["run"])
        results.sort(key=order)
    return results


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("case", choices=SAMPLES)
    p.add_argument("--pack", type=Path, metavar="SCRATCH")
    p.add_argument("--data", type=Path, default=HERE)
    args = p.parse_args()
    if args.pack:
        capture(args.pack, args.data / args.case, args.case)
    trials = load(args.data, args.case)
    assert trials
    print(args.case, len(trials), "setups", len(modes(args.case)), "conditions checked")
