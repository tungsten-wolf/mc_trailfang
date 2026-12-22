"""Summarize the event counts recorded by LaneBench (Python 3.10+)."""
import csv
from pathlib import Path
import sys

SAVED = Path(__file__).resolve().parents[1] / "results" / "3.44.2"


def group(row):
    depth = float(row["depth"])
    if "falls" in row:
        return "평지 막대" if row["flat"] == "true" else "외길 막대"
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


def summarize(path):
    groups = {}
    with path.open(encoding="utf-8-sig", newline="") as stream:
        for index, row in enumerate(csv.DictReader(stream)):
            if int(row["scene"]) != index or int(row["targetTicks"]) <= 0:
                raise ValueError(f"Invalid scene in {path} at index {index}")
            groups.setdefault(group(row), []).append(row)
    for name, rows in groups.items():
        hits = sum(int(r["wolfHitsReceived"]) for r in rows)
        bites = sum(int(r["playerHitsReceived"]) for r in rows)
        falls = sum(int(r.get("falls", 0)) for r in rows)
        first = [int(r["firstAfterMove"]) for r in rows if r["turn"] != "-1"]
        yield name, len(rows), hits, bites, falls, first


def main(paths):
    print("구간 | 장면 | 늑대 피격 | 물기 | 추락 | 이동 후 첫 물기까지 걸린 틱")
    for path in paths:
        print(path.name)
        for row in summarize(path):
            print(" | ".join(map(str, row)))


if __name__ == "__main__":
    main([Path(p) for p in sys.argv[1:]] or sorted(SAVED.glob("*.csv")))
