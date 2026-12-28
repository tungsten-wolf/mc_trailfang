"""Export adverse outcomes separately for the field, the duel lab and the repeat experiments."""
import argparse
from collections import Counter, defaultdict
import csv
from pathlib import Path

import verify as v

HERE = Path(__file__).resolve().parent
REPEATS = ("passing", "formation", "stride_field", "recharge", "descent")
METRICS = ("ownerHits", "ownerDeaths", "wolfDeaths", "ownerDamage")
NAMES = ("주인 피격", "주인 사망", "늑대 사망", "주인 피해량")
KEYS = ("83a", "83b", "84a", "84b")
HEAD = ("분류", "실험", "장면", "배치", "3.83.0 첫 실행보다 증가", "두 번 모두 증가", "새로 죽은 늑대",
        "첫 주인 피격 틱", "첫 대응 틱", "첫 대응 동작", "수정판 반복에서 증가")
VERSIONS = ("3.83.0", "3.83.0 반복", "3.84.3", "3.84.3 반복")


def row(group, test, scene, run, data, victims="", detail=None, check_both=False):
    increases, repeated, second_run = [], [], []
    numbers = []
    for name, values in zip(NAMES, data, strict=True):
        first, second, current, repeat = values
        if first != "" and current != "":
            if float(current) > float(first) or name == "늑대 사망" and victims:
                increases.append(name)
            if repeat != "" and float(repeat) > float(second if second != "" else first):
                second_run.append(name)
            if check_both and min(float(current),float(repeat)) > max(float(first),float(second)):
                repeated.append(name)
        numbers.extend(values)
    if not increases and not second_run:
        return None
    detail = detail or {}
    return [group, test, scene, run, " · ".join(increases), (" · ".join(repeated) or "없음") if check_both else "",
            victims, detail.get("firstOwnerHit",""), detail.get("firstMove",""), detail.get("move",""),
            " · ".join(second_run), *numbers]


def paired(folder, duel=False):
    name = "regression_changes" if duel else "changes"
    group = "보조 대련" if duel else "필드"
    records = defaultdict(dict)
    for r in v.read(folder/(name+".csv")):
        test, tag = r["job"].rsplit("-",1)
        records[test,r["scene"],r["run"]][tag] = r
    controls = {r["case"] for r in v.read(folder/"servers.csv") if r["tag"]=="aa"}
    for (test, scene, run), versions in records.items():
        if "84" not in versions:
            continue
        r = versions["84"]
        again = versions.get("aa")
        measures = []
        for col in ("hits", "death", "lost", "damage"):
            a, b = r.get(col+"83",""), r.get(col,"")
            other = again.get(col,"") if again else a
            if col == "lost" and not duel:
                a,b,other = (len(s.split("|")) if s else 0 for s in (a,b,other))
            measures.append([a, other if test in controls else "", b, ""])
        result = row(group, test, scene, run, measures, r.get("newLost",""), r)
        if result:
            yield result


def repeats(folder):
    for test in REPEATS:
        for r in v.read(folder/test/"repeats.csv"):
            values = [[r[metric+k] for k in KEYS] for metric in METRICS]
            result = row("독립 반복", test, r["scene"], r["run"], values, check_both=True)
            if result:
                yield result


def distance(folder):
    versions = defaultdict(dict)
    for r in v.read(folder/"distance/cases.csv"):
        test, tag = r["job"].rsplit("-",1)
        versions[test,r["scene"],r["run"]][tag] = r
    for (test, scene, run), by_version in versions.items():
        values = [[by_version.get(k,{}).get(metric,"") for k in ("83","unused","84","again")]
                  for metric in METRICS]
        result = row("체력 7", test, scene, run, values)
        if result:
            yield result


def moving(folder):
    by_key = defaultdict(dict)
    for item in v.read(folder / "evasion/cases.csv"):
        profile, mode = item["job"].split("-")
        by_key[profile, item["scene"], item["run"]][mode] = item
    for (profile, scene, run), versions in by_key.items():
        values = [[versions.get(k,{}).get(metric,"") for k in ("prior","again","full","repeat")]
                  for metric in METRICS]
        new = versions["full"]
        victims = set(new["victims"].split("|")) - set(versions["prior"]["victims"].split("|")) - {""}
        detail = dict(firstOwnerHit=new["firstOwnerHit"], firstMove=new["firstRunWith"],
                      move="RUN_WITH" if new["firstRunWith"] else "")
        category = "주인 회피" if profile != "hold" else "회피 입력 끔"
        result = row(category, profile, scene, run, values, "|".join(sorted(victims)), detail,
                     profile in ("normal", "walk"))
        if result:
            yield result


def export(folder, file):
    rows = [*moving(folder), *paired(folder), *paired(folder,True), *repeats(folder), *distance(folder)]
    rows.sort(key=lambda r: (r[0], "늑대 사망" not in r[4], "주인 사망" not in r[4], r[1],r[2],int(r[3])))
    # All numeric fields are independent measurements. The label for two repeats
    # is set only where BOTH versions actually ran twice with the same actors.
    summary = [r for r in v.read(folder/"summary.csv") if r["job"].endswith("-84")]
    field = [r for r in rows if r[0]=="필드"]
    for label,key in (("주인 피격","ownerMore"),("주인 사망","newOwnerDeaths")):
        assert sum(label in r[4] for r in field) == sum(int(r[key]) for r in summary)
    assert sum(len(r[6].split("|")) for r in field if r[6]) == sum(int(r["newWolfDeaths"]) for r in summary)
    if file:
        with file.open("w",newline="",encoding="utf-8-sig") as out:
            writer = csv.writer(out)
            writer.writerow([*HEAD, *[f"{m} {t}" for m in NAMES for t in VERSIONS]])
            writer.writerows(rows)
    for group in ("주인 회피","회피 입력 끔","필드","보조 대련","독립 반복","체력 7"):
        subset = [r for r in rows if r[0]==group]
        print(group,len(subset),Counter(n for r in subset for n in NAMES if n in r[4]))
    return rows


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, nargs="?")
    parser.add_argument("--data", default=HERE, type=Path)
    args = parser.parse_args()
    export(args.data, args.output)
