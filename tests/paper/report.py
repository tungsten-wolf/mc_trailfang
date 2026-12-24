"""Summarize the event counts recorded by LaneBench (Python 3.10+)."""
import csv
from pathlib import Path
import sys

SAVED = Path(__file__).resolve().parents[1] / "results" / "3.44.3"
STAIRS = {"-2": "턱 위", "-3": "한 단 아래", "-4": "평지까지 접근",
          "-5": "턱에서 돌아섬", "-6": "꿀 다리로 도주"}
OBSTACLES = {"ROOF": "낮은 천장", "HOLE": "착지면 없음", "LAVA": "착지면 용암",
             "REOPEN": "천장 제거", "WATCH": "정면 경계", "TURN_AWAY": "등 돌림", "TURN_BACK": "다시 겨눔"}


def group(row):
    depth = float(row["depth"])
    if "condition" in row:
        if row["condition"] != "CHASE":
            return OBSTACLES[row["condition"]]
        if row["shape"] == "rod":
            return "엔드 막대"
        return "독서대" if row["shape"].startswith("desk") else "점적석"
    if "falls" in row and row["turn"] in STAIRS:
        return STAIRS[row["turn"]]
    if "falls" in row:
        if row["flat"] == "true":
            return "평지 막대"
        if depth in (2.63, 2.64):
            return "막대 모서리, 검" if depth == 2.63 else "막대 모서리, 쇠뇌"
        return "외길 막대"
    if row["ticks"] == "450":
        return "퇴비통 사격" if depth > 8.12 else "일반 사격"
    if row["flat"] == "true":
        return "평지"
    if row["turn"] == "-2":
        return "접근"
    if int(row["turn"]) >= 0:
        return "도주"
    if row["ticks"] == "315":
        return "꿀 다리"
    return "입구" if depth < 3 else f"안쪽 {depth:g}"


def change_tick(row):
    """Match LaneBench's firstChase clock, including scenes with no change."""
    turn = int(row["turn"])
    if turn >= 0:
        return turn
    if -4 <= turn <= -2:
        return 100
    if turn in (-5, -6):
        return 222
    if row.get("condition") in ("REOPEN", "TURN_AWAY"):
        return 44
    return None


def scenes(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        rows = list(csv.DictReader(stream))
    if not rows:
        raise ValueError(f"No scenes in {path}")
    for index, row in enumerate(rows):
        ticks = int(row["ticks"])
        if int(row["scene"]) != index or not 0 < int(row["targetTicks"]) <= ticks:
            raise ValueError(f"Invalid scene in {path} at index {index}")
        for count, first in (("wolfHitsReceived", "firstHit"), ("playerHitsReceived", "firstBite")):
            n, at = int(row[count]), int(row[first])
            if n < 0 or (n == 0) != (at == -1) or not -1 <= at < ticks:
                raise ValueError(f"Invalid {first} in {path} at index {index}")
        start = change_tick(row)
        first, after = int(row["firstBite"]), int(row["firstAfterMove"])
        if after != -1 and (start is None or after < 0 or first < 0 or not first <= start + after < ticks):
            raise ValueError(f"Invalid firstAfterMove in {path} at index {index}")
        if start is not None and first >= start and after != first - start:
            raise ValueError(f"Inconsistent firstAfterMove in {path} at index {index}")
        for field in ("exposedTicks", "enteredTicks"):
            if not 0 <= int(row[field]) <= ticks:
                raise ValueError(f"Invalid {field} in {path} at index {index}")
        for field in ("jumps", "cancelled", "falls"):
            if field in row and int(row[field]) < 0:
                raise ValueError(f"Negative {field} in {path} at index {index}")
    return rows


def summarize(scenes):
    groups = {}
    for row in scenes:
        groups.setdefault(group(row), []).append(row)
    for name, rows in groups.items():
        hits = sum(int(r["wolfHitsReceived"]) for r in rows)
        bites = sum(int(r["playerHitsReceived"]) for r in rows)
        landed = sum(int(r["firstBite"]) >= 0 for r in rows)
        falls = sum(int(r["falls"]) for r in rows) if "falls" in rows[0] else "—"
        first = [int(r["firstAfterMove"]) for r in rows if change_tick(r) is not None]
        yield name, len(rows), hits, bites, landed, falls, first


def shapes(path):
    tests = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        if not line.startswith("RUN "):
            continue
        fields = dict(part.split("=", 1) for part in line.split()[1:])
        key = (fields["mode"], fields["name"])
        if key in tests:
            raise ValueError(f"Duplicate shape in {path}: {key}")
        if (int(fields["goal"]) < -1 or int(fields["ports"]) < 0
                or any(fields[k] not in ("true", "false") for k in ("roof", "hole"))):
            raise ValueError(f"Invalid shape result in {path}: {key}")
        tests[key] = fields
    if len(tests) != 224:
        raise ValueError(f"Incomplete shape matrix in {path}")
    return tests


def compare(release="3.44.3"):
    previous = SAVED.parent / "3.44.2"
    batches = {"paper": 36, "rim": 18, "rails": 15, "bolts": 12, "stairs": 15,
               "obstacles": 129, "posts": 27, "turns": 30, "level": 10, "cross": 20}
    versions = ("3.44.2", "3.44.3")
    if release in ("3.49.4", "3.49.5"):
        versions = ("3.49.3", "3.49.4") if release == "3.49.4" else ("3.49.4", "3.49.5")
        batches = {"obstacles": 43, "rails": 5, "posts": 9, "stairs": 5, "turns": 10}

    def results(name):
        if release in ("3.49.4", "3.49.5"):
            return [SAVED.parent / release / version / "lanes" /
                    (name + (".txt" if name == "shapes" else ".csv")) for version in versions]
        if name == "shapes":
            return [previous / "shapes-3.44.0-and-3.44.2.txt", SAVED / "shapes-3.44.3.txt"]
        prior = previous if name in ("paper", "rim", "rails", "bolts") else SAVED
        return [prior / f"{name}-3.44.2.csv", SAVED / f"{name}-3.44.3.csv"]

    inputs = ("depth", "turn", "diamond", "flat", "shape", "offset", "condition")
    print(" → ".join(versions))
    print("구간 | 장면 | 늑대 피격 | 물기 | 한 번 이상 문 장면 | 추락 | 변화 후 첫 물기까지 걸린 틱")
    for name, count in batches.items():
        old, new = map(scenes, results(name))
        # A fall may end a scene early. Only compare the starting conditions.
        if len(old) != count or len(new) != count or any(
                a.get(k) != b.get(k) for a, b in zip(old, new) for k in inputs):
            raise ValueError(f"Different or incomplete scenes in {name}")
        print(name)
        for a, b in zip(summarize(old), summarize(new), strict=True):
            if a[:2] != b[:2]:
                raise ValueError(f"Different groups in {name}")
            changes = [str(x) if x == y else f"{x} → {y}" for x, y in zip(a, b)]
            print(" | ".join(changes))
    old, new = map(shapes, results("shapes"))
    if old.keys() != new.keys():
        raise ValueError("Different shape matrices")
    print(f"버전별 대련 {sum(batches.values())}장면과 블록 이동 {len(new)}장면")
    for version, data in zip(versions, (old, new)):
        failed = sum(int(r["goal"]) < 0 for r in data.values())
        blocked = sum(r["roof"] == "true" or r["hole"] == "true" for r in data.values())
        ports = sum(int(r["ports"]) for r in data.values())
        print(f"{version} 미도착 {failed}, 막힌 경로 승인 {blocked}, 순간이동 {ports}")


def main(paths):
    print("구간 | 장면 | 늑대 피격 | 물기 | 한 번 이상 문 장면 | 추락 | 변화 후 첫 물기까지 걸린 틱")
    for path in paths:
        print(path.name)
        for row in summarize(scenes(path)):
            print(" | ".join(map(str, row)))


if __name__ == "__main__":
    if sys.argv[1:2] == ["--compare"]:
        if len(sys.argv) > 3 or len(sys.argv) == 3 and sys.argv[2] not in ("3.44.3", "3.49.4", "3.49.5"):
            raise SystemExit("usage: report.py --compare [3.44.3|3.49.4|3.49.5]")
        compare(*sys.argv[2:])
    else:
        main([Path(p) for p in sys.argv[1:]] or sorted(SAVED.glob("*.csv")))
