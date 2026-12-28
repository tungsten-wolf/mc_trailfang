"""Make a standalone Korean viewer of selected, complete, tick-by-tick Paper trials."""
import argparse
import base64
from collections import Counter, defaultdict
import gzip
import json
from pathlib import Path
import re
from verify import HERE, digest, read
from spear_checks import bearing
import variants


def args_key(r):
    name, tag = r["job"].rsplit("-", 1)
    return (name, r["scene"], int(r["run"])), tag


def select(folder, name, picked, zipped=True):
    filename = folder / (name + (".csv.gz" if zipped else ".csv"))
    if not filename.exists():
        return
    for row in read(filename):
        k, tag = args_key(row)
        if k in picked:
            yield k, tag, row


def compact(x):
    return json.dumps(x, ensure_ascii=False, separators=(",", ":"), allow_nan=False)


def encode(x):
    return base64.b64encode(gzip.compress(compact(x).encode(), compresslevel=6, mtime=0)).decode("ascii")


def point(r, prefix=""):
    # The reference point is the owner's starting position, X=13.5, Z=0.
    return [round(float(r[prefix+"x"])-13.5, 3), float(r[prefix+"z"])]


def layer():
    return {"actors": {}, "events": [], "actions": [], "totals": []}


def load(folder):
    for line in (folder/"SHA256SUMS").read_text(encoding="ascii").splitlines():
        sha, file = line.split()
        assert re.fullmatch(r"[a-z_]+\.csv(\.gz)?", file) and sha == digest(folder / file), file
    records, checks, ticks, counts = defaultdict(dict), {}, {}, Counter()
    for r in read(folder/"trajectories.csv"):
        k, tag = args_key(r)
        assert tag not in records[k]
        records[k][tag] = layer()
        checks[k, tag] = int(r["rows"])
        t = int(r["ticks"])
        assert ticks.setdefault(k, t) == t
    for r in read(folder/"changes.csv"):
        k, tag = args_key(r)
        if tag == "84" and (int(r["hits"]) > int(r["hits83"]) or r["newLost"]):
            assert k in records
    for k, tag, r in select(folder, "windows", records):
        tick = int(r["tick"])
        actor = records[k][tag]["actors"].setdefault(r["actor"], [r["type"], tick, []])
        assert actor[0] == r["type"] and tick == actor[1] + len(actor[2])
        sample = [*point(r), float(r["hp"]), r["target"], int(r["readyIn"])]
        if k[0] in ("drops", "plunge", "edge"):
            sample.extend([float(r["y"]), round(20*float(r["vy"]), 2)])
        actor[2].append(sample)
        counts[k, tag] += 1
    assert counts == checks
    for k, tag, r in select(folder, "trials", records):
        records[k][tag]["totals"] = [int(r["ownerHits"]), int(r["wolfHits"])+int(r["allyHits"]),
            int(r["shots"]), int(r["self"]), int(r["lost"]), float(r["ownerDamage"]), float(r["packDamage"])]
    shots, targets, notes = {}, {}, {}
    for k, tag, r in select(folder, "aspects", records):
        key = (k, tag, int(r["serverTick"]), r["from"], r["to"])
        if r["from"].startswith("W") and r["target"].startswith("W") and k[0]=="flanks":
            targets[key] = r["target"]
            names = {"side":"측면", "rear":"후방", "front":"정면", "unknown":"방향 불명"}
            aim = names[bearing(r,"aimX","aimZ")]
            head = names[bearing(r,"headX","headZ")]
            notes[key] = "표적의 반격" if r["target"] == r["from"] else (
                aim if head == aim else f"표적 기준 {aim} · 시선 기준 {head}")
        elif r["from"].startswith("M") and float(r["vy"]) < -.7 and r["ground"]=="0":
            notes[key] = f'낙하 중 · 초당 {-20*float(r["vy"]):.1f}블록'
    for k, tag, r in select(folder, "contacts", records):
        shots[k, tag, int(r["serverTick"]), r["attacker"], r["victim"]] = [
            round(float(r["relative"]), 2), float(r["raw"]), int(r["inside"]),
            round(float(r["forward"]), 2), round(float(r["receiving"]), 2),
            round(float(r["front"])-float(r["min"]), 3)]
    for k, tag, r in select(folder, "strikes", records):
        targets[k, tag, int(r["serverTick"]), r["attacker"], r["victim"]] = r["target"]
    for k, tag, r in select(folder, "hits", records):
        t, a, b = int(r["serverTick"]), r["from"], r["to"]
        key = (k, tag, t, a, b)
        origin = point(r) if a != "-" else point(r, "t")
        if a == "-":
            a = "!" + r["cause"]
        event = [t, a, b, float(r["damage"]), float(r["hp"]), *origin, *point(r, "t"),
                 targets.pop(key, None), shots.pop(key, None), notes.pop(key, None)]
        records[k][tag]["events"].append(event)
    assert not shots and not targets and not notes
    for k, tag, r in select(folder, "actions", records):
        action = [int(r["at"]), r["actor"], r["defenseMove"]]
        if r.get("chargeAim"):
            action.extend([r["chargeAim"], r["chargeFocus"], r["chargeType"]])
        records[k][tag]["actions"].append(action)
    for k, tag, r in select(folder, "ports", records):
        records[k][tag]["events"].append([int(r["serverTick"]), "@", r["actor"], 0, 0,
                                          *point(r), *point(r), None, None])
    bundle = []
    for k, versions in records.items():
        name, scene, run = k
        assert "83" in versions and "84" in versions
        outcomes, victims = {}, {}
        for tag, v in versions.items():
            hits = sorted(v["events"], key=lambda e:e[0])
            totals = outcomes[tag] = v["totals"]
            victims[tag] = sorted({b for t, a, b, d, hp, *_ in hits if b.startswith("W") and d >= hp > 0})
            assert totals[0] == sum(h[2]=="P" for h in hits)
            assert totals[1] == sum(h[2].startswith("W") and h[1]!="@" for h in hits)
            assert totals[4] == len(victims[tag])
            assert len(v["actors"]["P"][2]) == ticks[k]
            v["events"] = hits
            v["actions"].sort()
            # Store dictionary of actors and successive states. No names, player IDs, logs or chunks.
        x, y = outcomes["83"], outcomes["84"]
        tags = []
        def add(flag, text):
            if flag:
                tags.append(text)
        add(set(victims["84"])-set(victims["83"]), "늑대 신규 사망")
        add(y[3] > x[3], "주인 신규 사망")
        add(y[0] > x[0], "주인 피격 증가")
        add(y[5] > x[5]+.001, "주인 피해 증가")
        add(set(victims["83"])-set(victims["84"]), "늑대 생존")
        add(y[3] < x[3], "주인 생존")
        add(y[0] < x[0], "주인 피격 감소")
        add(y[1] < x[1], "늑대 피격 감소")
        add(y[1] > x[1], "늑대 피격 증가")
        add(scene.startswith(("PIG","RIDER","FOOT")) and not scene.endswith("BLADE"), "창")
        add(name in ("charge","closing","away") and run in (68800,68814), "주인 이동 비교")
        add(name.startswith("sync_"), "동기화")
        add("aa" in outcomes and x != outcomes["aa"], "구버전 변동")
        add(name=="flanks", "세 마리 협공")
        add(name=="passing", "돌진선 위의 늑대")
        for aim, text in (("OWNER", "주인을 향한 돌진 회피"), ("PACK", "동료를 향한 돌진 회피")):
            add(any(len(a)>3 and a[3]==aim for a in versions["84"]["actions"]), text)
        add(any(len(a)>4 and a[4]=="OTHER" for a in versions["84"]["actions"]), "다른 적과 싸우던 중 회피")
        add(name in ("drops", "plunge", "edge"), "낙하 경계")
        add(any(h[10] and h[2] == "P" and (h[9] or "").startswith("W")
                for v in versions.values() for h in v["events"]), "창에 휘말림")
        moves = sorted({a[2] for a in versions["84"]["actions"]})
        tags.extend(moves)
        special = (name, scene, run) in {
            ("spears","RIDERRUN",15322), ("spears2","PIGSPEAR",25577), ("tip","PIGTIP",59711),
            ("closing","PIGRUN",68858), ("natural","AXECHASE",3045), ("passing","PIGBUSY",93687),
            ("spears","RIDERPACK",15383), ("spear20","PIGHUNT",37816), ("replay","AXECHASE",3314),
            ("flanks","PIGREAR",92000), ("flanks","PIGLURE",92012),
            ("drops","PIGDIVE",92474), ("plunge","PIGWOUND",92654), ("edge","PIGEDGELOW",92958),
            ("passing","RIDERSCREEN",93662), ("passing","PIGBUSY",93666),
            ("repeat905","AXECHASE",99303), ("spawnmix","AXECHASE",90539),
            ("sync_low","HUSKSTEP",12082), ("sync_sprint","HUSKSPRINT",2016),
            ("closing","PIGRUN",68800), ("charge","PIGRUN",68800), ("away","PIGRUN",68800)}
        if special:
            tags.append("주요 장면")
        bundle.append(dict(name=name, scene=scene, run=run, ticks=ticks[k], tags=tags,
                           totals=outcomes, detail=encode(versions)))
    def order(item):
        tags = item["tags"]
        demo = item["name"] == "passing" and "주인을 향한 돌진 회피" in tags and item["scene"] == "RIDERSCREEN"
        return (not demo, "주요 장면" not in tags,
                "늑대 신규 사망" not in tags, "주인 신규 사망" not in tags,
                "주인 피격 증가" not in tags, item["name"], item["scene"], item["run"])
    return sorted(bundle, key=order)


def calibration(folder):
    path = folder / "calibration.csv"
    if not path.exists():
        return []
    values = {}
    for r in read(path):
        key = r["scene"], float(r["receiving"]), float(r["centre"])
        n = (float(r["forward"]), float(r["hpLost"]))
        assert values.setdefault(key, n) == n
    assert len(values) == 130
    return [[*key, *result] for key, result in sorted(values.items())]


def totals(folder):
    labels = {
        "matched":"근접전 · 출발 조건 통제", "matched-20":"근접전 · 20 TPS", "variable":"근접전 · 일반 반복",
        "old-layout":"이전 사망 배치", "new-layout":"변명자 재현", "corridor":"외길", "corner":"구석",
        "weapon":"창 교전 · 기본 묶음", "rider":"그중 좀비 기마병", "piglin":"그중 피글린",
          "rider-run":"주인이 기마병 쪽으로 달림", "piglin-run":"주인이 피글린 쪽으로 달림",
        "spear-foot":"보행 좀비 · 철제 창",
        "spear-20":"창 교전 · 20 TPS", "spear-variable":"창 교전 · 일반 반복",
        "spear-pack":"세 마리 협공", "spear-passing":"돌진선 통과 · 혼합", "spear-fall":"낙하",
        "spear-edge":"수평 이동과 낙하", "spear-nether":"네더", "owner-stop":"14틱 접근",
        "owner-closing":"36틱 접근", "owner-away":"24틱 후퇴"}
    table = folder / "cohorts.csv"
    if not table.is_file():
        return []
    rows = {(r["group"], r["tag"]):r for r in read(table)}
    result = []
    for name, title in labels.items():
        if (name,"84") not in rows:
            continue
        old, new = rows[name,"83"], rows[name,"84"]
        assert int(old["n"]) == int(new["n"])
        pair = [[int(old[c]),int(new[c])] for c in ("ownerHits","wolfHits","ownerDeaths","wolfDeaths")]
        result.append([title, int(old["n"]), *pair,
                       *[int(new[c]) for c in ("ownerMore","newOwnerDeaths","newWolfDeaths")]])
    return result


def linked(files, name):
    if not (files/name).is_file():
        return False
    names = set()
    for line in (files/"SHA256SUMS").read_text(encoding="ascii").splitlines():
        sha, file = line.split()
        assert re.fullmatch(r"[a-z_]+\.csv(\.gz)?", file) and sha == digest(files / file), file
        assert file not in names
        names.add(file)
    assert name in names
    return True


def neutral_trials(folder):
    """The unalerted zombie is a motion stimulus. Keep it out of combat totals."""
    files = folder / "neutral"
    if not linked(files, "summary.csv"):
        return [], []
    experiments = defaultdict(dict)
    directions = defaultdict(dict)
    for r in read(files / "checks.csv"):
        k, tag = args_key(r)
        directions[k][tag] = float(r["along"])
        experiments[k][tag] = layer()
    assert not any(read(files / "hits.csv.gz"))
    for k, tag, r in select(files, "frames", experiments):
        t = int(r["tick"])
        a = experiments[k][tag]["actors"].setdefault(r["actor"], [r["type"], t, []])
        assert t == a[1] + len(a[2])
        a[2].append([*point(r), float(r["hp"]), r["target"], int(r["readyIn"])])
    for k, tag, r in select(files, "trials", experiments):
        assert not any(int(r[c]) for c in ("ownerHits","wolfHits","allyHits","lost","shots","self","ports"))
        experiments[k][tag]["totals"] = [0] * 7
    for k, tag, r in select(files, "actions", experiments):
        row = [int(r["at"]), r["actor"], r["defenseMove"]]
        if r["chargeAim"]:
            row.extend([r["chargeAim"], r["chargeFocus"], r["chargeType"]])
        experiments[k][tag]["actions"].append(row)
    output = []
    for k, versions in experiments.items():
        name, scene, run = k
        assert name == "zero" and set(versions) == {"83", "84"}
        assert all(v["totals"] and len(v["actors"]["W"][2]) == 12 for v in versions.values())
        tags = ["표적 없는 좀비"]
        if any(a[2] == "RUN_WITH" for a in versions["84"]["actions"]):
            tags.append("RUN_WITH")
        output.append(dict(name=name, scene=scene, run=run, ticks=12, tags=tags,
                           along=directions[k], totals={t:v["totals"] for t,v in versions.items()},
                           detail=encode(versions)))
    rows = {(r["job"], r["scene"]):r for r in read(files / "summary.csv")}
    summary = []
    for (job, scene), r in rows.items():
        if job == "zero-84":
            old = rows["zero-83", scene]
            summary.append([scene, *[int(r[c]) for c in ("n","reacted","withCharge","aligned")],
                            int(old["withCharge"]), r["meanAlong"]])
    return output, summary


def angles(folder):
    files = folder/"formation"
    if not linked(files, "support.csv"):
        return []
    rows = {r["job"]:r for r in read(files/"support.csv") if r["scene"]=="ALL"}
    hits = {r["job"]:r for r in read(files/"summary.csv") if r["scene"]=="ALL"}
    choices = {"prior":"3.83.0", "full":"3.84.3 · 측면", "slow":"느리게 · 측면", "waitside":"기다림 · 측면",
               "rear":"평소 속도 · 창 반대편", "slowrear":"느리게 · 창 반대편", "waitrear":"기다림 · 창 반대편"}
    values = []
    for k,title in choices.items():
        row = rows[k]
        assert row["n"] == hits[k]["n"]
        assert row["cleared"] == hits[k]["cleared"]
        values.append([title,row["n"],row["firstTick"],row["firstHelpTick"],row["helped"],
                       *[hits[k][c] for c in ("ownerHits","wolfHits","wolfDeaths","cleared")]])
    return values


def movement(folder, all_owners=False):
    names = {"ALL":"전체", "SELF":"늑대 자신이 표적", "NON_TARGET":"늑대 외 표적",
             "OWNER":"주인이 표적", "PACK":"동료가 표적", "BUSY":"다른 적과 교전 중"}
    result = []
    files = folder / "evasion"
    if linked(files, "movement.csv"):
        rows = {r["group"]:r for r in read(files/"movement.csv") if r["job"] == "normal-full"}
        for k, title in names.items():
            if k in rows:
                result.append(["주인 회피 · " + title, *[int(rows[k][c]) for c in (
                    "episodes", "measured", "forward3", "oneAlignedStep", "alignedAndForward", "aligned3",
                    "measured5", "forward5", "lateTurn")]])
    table = folder/"travel_summary.csv"
    if not all_owners and table.is_file():
        rows = {r["group"]:r for r in read(table) if r["job"] == "passing-84"}
        for k, title in names.items():
            if k in rows:
                result.append(["참고 · " + title, *[int(rows[k][c]) for c in (
                    "episodes", "measured", "forward3", "oneAlignedStep", "alignedAndForward", "aligned3",
                    "measured5", "forward5", "lateTurn")]])
    return result


def evasion(folder):
    files = folder / "evasion"
    if not linked(files, "summary.csv"):
        return []
    rows = {(r["job"], r["scene"]):r for r in read(files/"summary.csv")}
    result = []
    fields = ("n","warned","stepped","ownerHits","ownerSpear","ownerSpearDamage","ownerDeaths",
              "wolfHits","wolfDeaths","cleared")
    modes = (("normal","보통"), ("walk","걷다 회피"), ("realtime","20 TPS"),
             ("late","4틱 늦게"), ("hold","회피 끔"),
             ("validation","새 배치 80 TPS · 보통"), ("validationWalk","새 배치 80 TPS · 걷다 회피"),
             ("live","같은 배치 20 TPS · 보통"), ("liveWalk","같은 배치 20 TPS · 걷다 회피"),
             ("reserve","최종 검증 20 TPS · 보통"), ("reserveWalk","최종 검증 20 TPS · 걷다 회피"))
    for profile,title in modes:
        for scene, label in ([("ALL","전체"), ("PIG","피글린"), ("RIDER","기마병"),
                              ("RUN","마주 달리다 회피"), ("OTHER","나머지")]
                             if profile == "normal" else [("ALL","전체"), ("RUN","마주 걷다 회피"),
                                                           ("OTHER","가로질러 걷다 회피")]
                             if profile == "walk" else [("ALL","전체")]):
            versions = [("prior","3.83.0"), ("full","3.84.3")]
            if profile.startswith("validation") or (scene == "ALL" and profile in ("normal", "walk")):
                versions[1:1] = [("previous","3.84.1"), ("draft","3.84.2")]
            for mode, name in versions:
                if r := rows.get((profile+"-"+mode,scene)):
                    result.append([title+" · "+label, name, *[float(r[c]) for c in fields]])
    for profile, title in [("normal","보통"), ("walk","걷다 회피")]:
        for mode, name in [("again","3.83.0 재시험"), ("repeat","3.84.3 재시험"),
                           ("selfonly","자신이 표적일 때만"), ("norun","나란히 달리기 끔"),
                           ("immediate","창 준비 초반부터 회피"), ("noarc","주인 쪽 회전 재검사 끔")]:
            if r := rows.get((profile+"-"+mode, "ALL")):
                result.append([title+" · 전체", name, *[float(r[c]) for c in fields]])
    for profile, title in (("reserve","보통"), ("reserveWalk","걷다 회피")):
        for mode, version in (("again","3.83.0"), ("repeat","3.84.3")):
            r = rows[profile+"-"+mode, "ALL"]
            result.append(["최종 검증 재시험 · "+title, version, *[float(r[c]) for c in fields]])
    return result


def crossings(folder, all_owners=False):
    names = {"passing-83":"3.83.0", "passing-aa":"3.83.0 재시험", "passing-84":"3.84.3",
             "normal-prior":"3.83.0", "normal-full":"3.84.3", "normal-selfonly":"자신이 표적일 때만",
             "normal-immediate":"창 준비 초반부터 회피",
             "full":"3.84.3", "repeat":"3.84.3 재시험", "selfonly":"자신이 표적일 때만", "norun":"회피 끔"}
    counts, matched = [], []
    for label, root in (("주인 회피 576판", folder / "evasion"), ("참고 360판", folder),
                        ("참고 288판", folder / "passing")):
        if all_owners and root != folder / "evasion":
            continue
        files = root / "crossings"
        if not linked(files, "summary.csv"):
            continue
        for r in read(files / "summary.csv"):
            if r["group"] != "NON_TARGET":
                continue
            line = [label, names[r["job"]], *[int(r[c]) for c in
                    ("n", "nearby", "measured", "forward", "aligned", "against", "hurt")]]
            if r["job"] in ("passing-83", "passing-aa", "normal-prior"):
                line[3] = "–"
            counts.append(line)
        pairs = {}
        for r in read(files / "matched.csv"):
            ref = r["reference"]
            if ref == r["job"]:
                pairs[ref] = r
            else:
                old = pairs[ref]
                assert r["n"] == old["n"]
                matched.append([label, names[ref], int(r["n"]), int(old["forward"]), int(r["forward"]),
                                int(r["gained"]), int(old["gained"])])
    return counts, matched


def distance(folder):
    files = folder / "distance"
    if not linked(files, "summary.csv"):
        return []
    scenes = {"far":"거리 시험 A", "rim":"거리 시험 B", "holdout":"추가 배치",
              "ring20":"20 TPS", "unseen":"새 배치", "home":"위협 제거", "farther":"최종 추가 검증"}
    names = {"83":"3.83.0", "preview":"3.84.0", "previous":"3.84.1", "draft":"3.84.2",
             "84":"3.84.3", "again":"3.84.3 재시험"}
    result = []
    for row in read(files / "summary.csv"):
        scene, tag = row["job"].split("-")
        values = [scenes[scene], names[tag], *[int(row[k]) for k in
                  ("n","ownerHits","ownerDeaths","wolfHits","wolfDeaths","wolfDeathsUp","ports")]]
        values += ([row["walkedBack"], row["medianTicks"], row["outside"]]
                   if scene == "home" else ["", "", ""])
        result.append(values)
    return result


def controls(folder):
    files = folder/"passing"
    if not linked(files, "summary.csv"):
        return []
    rows = {r["job"]:r for r in read(files/"summary.csv") if r["scene"]=="ALL"}
    choices = {"prior":"3.83.0", "norun":"나란히 달리지 않음", "selfonly":"자신이 표적일 때만",
               "full":"모든 표적 · 3.84.3", "repeat":"모든 표적 · 재시험"}
    return [[title, *[int(rows[k][c]) for c in ("n","trialsNonTarget","ownerHits","wolfHits",
                        "ownerDeaths","wolfDeaths","cleared")]] for k, title in choices.items()]


def build(folder, output, all_owners=False, live=False):
    if live or all_owners:
        trials, neutral = variants.load(folder, "evasion", all_owners, live), []
        all_owners = True
    else:
        trials = load(folder)
        extra, neutral = neutral_trials(folder)
        trials.extend(extra)
    for group in (() if all_owners else (*variants.SAMPLES, "distance")):
        examples = variants.load(folder, group)
        if group == "evasion":
            trials[:0] = examples
        else:
            trials.extend(examples)
    assert trials
    base = (HERE/"viewer.template.html").read_text(encoding="utf8")
    if all_owners:
        base = base.replace("늑대 호위 전투 비교", "20 TPS 창 전투 720개 배치" if live else "주인이 피하는 창 전투 576판")
        base = base.replace("실험 전체 중 주인 피격 횟수나 피해량이 늘어난 판, 생존자가 달라진 판, 대표적인 판단 장면을 담았습니다. 이 목록의 비율로 전체 승률을 계산하면 안 됩니다.",
                            "20·80 TPS에서 함께 측정한 288개, 20 TPS 전용 144개, 최종 검증용 288개 배치입니다. 장면 분류의 기본값은 20 TPS입니다."
                            if live else "모의 주인이 직접 피하는 실험의 첫 576쌍 전체를 담았습니다. 양쪽에 같은 배치와 반응 규칙을 썼습니다.")
        base = base.replace("위 목록에서 비교할 두 조건을 고르세요.", "20 TPS가 기본입니다. 576개 배치에서 걷다가 피하는 주인도 확인할 수 있습니다."
                            if live else "왼쪽은 3.83.0입니다.")
        base = base.replace("주인이 피하는 576판과 기존 통과·혼합 전투 360판을 따로 봅니다.",
                            "주인이 피하는 576판에서 연속된 발걸음을 측정했습니다.")
    for name, make in (("TOTALS", totals), ("ANGLES", angles), ("CONTROLS", controls), ("DISTANCE", distance)):
        base = base.replace("__" + name + "__", compact([] if all_owners else make(folder)))
    base = base.replace("__TRAVEL__", compact([] if live else movement(folder, all_owners)))
    base = base.replace("__EVASION__", compact(evasion(folder)))
    counts, matched = ([], []) if live else crossings(folder, all_owners)
    base = base.replace("__CROSSINGS__", compact(counts)).replace("__MATCHED__", compact(matched))
    base = base.replace("__NEUTRAL__", compact(neutral))
    assert base.count("__ARCHIVE__") == base.count("__CALIBRATION__") == 1
    base = base.replace("__CALIBRATION__", compact([] if all_owners else calibration(folder)))
    for table, columns in [("pace", "forward receiving hpLost"), ("gravity", "fall up z hpLost")]:
        path = folder / (table+".csv")
        data = [[r["scene"], *[float(r[c]) for c in columns.split()]] for r in read(path)
                if r["job"].endswith("-84")] if not all_owners and path.exists() else []
        base = base.replace("__"+table.upper()+"__", compact(data))
    code = base.replace("__ARCHIVE__", compact(trials).replace("<", r"\u003c"))
    output.write_bytes(code.encode("utf8"))
    print(f"{len(trials)} complete pairs in {len(code.encode()):,} bytes")
    print(Counter(tag for r in trials for tag in r["tags"]))


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("output", type=Path)
    p.add_argument("--data", type=Path, default=HERE)
    mode = p.add_mutually_exclusive_group()
    mode.add_argument("--owners", action="store_true", help="Include all 576 primary matched owner-dodge pairs")
    mode.add_argument("--live", action="store_true", help="Replay the 720 layouts run at 20 TPS and their controls")
    opts = p.parse_args()
    build(opts.data, opts.output, opts.owners, opts.live)
