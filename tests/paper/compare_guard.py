"""Verify the paired 3.48.0 and 3.48.1 Paper samples, then report both risk and pursuit."""
import csv
from collections import Counter, defaultdict
from pathlib import Path
import re
from statistics import mean, median

ROOT = Path(__file__).resolve().parents[1] / "results" / "3.48.1"
BEFORE, AFTER = "3.48.0", "3.48.1"
RUNS = {
    "long-bridge-off": 10, "long-bridge-on": 10, "entry-off": 10, "entry-on": 10,
    "stairs-off": 20, "stairs-on": 20, "level-off": 6, "lecterns-off": 20,
    "turns-off": 40, "obstacles-off": 86, "cross-off": 12, "rim-off": 18,
    "standard-off": 36, "bolts-off": 12,
}
IDENTITY = ("scene", "depth", "turn", "diamond", "flat", "shape", "offset", "condition")
STAIRS = {"-2": "lip", "-3": "one-down", "-4": "level", "-5": "turn", "-6": "run"}


def load(version, name):
    path = ROOT / version / (name + ".csv")
    with path.open(encoding="utf-8", newline="") as source:
        rows = list(csv.DictReader(source))
    if len(rows) != RUNS[name]:
        raise ValueError(f"{path}: wrong scene count")
    for i, row in enumerate(rows):
        ticks = int(row["ticks"])
        if int(row["scene"]) != i or ticks <= 0 or None in row:
            raise ValueError(f"{path}: malformed scene {i}")
        for hits, first in [("wolfHitsReceived", "firstHit"), ("playerHitsReceived", "firstBite")]:
            n, t = int(row[hits]), int(row[first])
            if n < 0 or not (-1 <= t < ticks) or ((n == 0) != (t == -1)):
                raise ValueError(f"{path}: inconsistent {first} in {i}")
        for key in ("exposedTicks", "targetTicks", "enteredTicks", "packTicks"):
            if key in row and not 0 <= int(row[key]) <= ticks:
                raise ValueError(f"{path}: inconsistent {key} in {i}")
        if int(row["targetTicks"]) < ticks // 2 and not int(row.get("falls", 0)):
            raise ValueError(f"{path}: inactive guards in {i}")
        if int(row["firstAfterMove"]) >= 0 and int(row["playerHitsReceived"]) == 0:
            raise ValueError(f"{path}: missing bite in {i}")
        if name.startswith("long-bridge"):
            first, count = int(row["firstPackTarget"]), int(row["packTicks"])
            if not (-1 <= first < ticks) or (first == -1) != (count == 0) or first + count > ticks:
                raise ValueError(f"{path}: inconsistent pack targeting in {i}")
        if "falls" in row and int(row["falls"]) < 0:
            raise ValueError(f"{path}: negative fall count in {i}")
        if "packTicks" in row and int(row["packTicks"]) > int(row["targetTicks"]):
            raise ValueError(f"{path}: inconsistent pack count in {i}")
    return rows


def bucket(name, row):
    if name.startswith(("stairs", "level")):
        return STAIRS[row["turn"]]
    if "condition" in row:
        return row["condition"]
    if row["flat"] == "true":
        return "flat"
    return "watch" if row["turn"] == "-1" else "advance" if row["turn"] == "-2" else "turn"


def score(rows):
    def total(field):
        return sum(int(row[field]) for row in rows) if field in rows[0] else "-"
    first = [int(r["firstAfterMove"]) for r in rows if int(r["firstAfterMove"]) >= 0]
    pack = [int(r["firstPackTarget"]) for r in rows if int(r.get("firstPackTarget", -1)) >= 0]
    return (total("wolfHitsReceived"), total("playerHitsReceived"), total("exposedTicks"),
            sum(int(r["playerHitsReceived"]) > 0 for r in rows), total("falls"), len(first),
            round(mean(first), 1) if first else "-", round(mean(pack), 1) if pack else "-")


def lanes():
    print("Run / case / scenes    hits bites exposed bitten-scenes falls post-move-scenes first-after-move mean-pack-start")
    for name in RUNS:
        groups = defaultdict(lambda: ([], []))
        for a, b in zip(load(BEFORE, name), load(AFTER, name), strict=True):
            if any(a.get(k) != b.get(k) for k in IDENTITY):
                raise ValueError(f"{name} setup mismatch at {a['scene']}")
            old, new = groups[bucket(name, a)]
            old.append(a)
            new.append(b)
        for key, (old, new) in groups.items():
            print(f"{name:17} {key:10} {len(old):2}  ", *score(old), " -> ", *score(new))


def mesh(version, mode):
    path = ROOT / version / f"mesh-{mode}.txt"
    rows = []
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("PLAN "):
            continue
        fields = line.split()
        if not re.fullmatch(r"n\d+", fields[2]) or fields[4] != "arrived":
            raise ValueError(f"{path}: invalid measurement")
        got, n = map(int, fields[5].split("/"))
        stats = dict(zip(fields[6::2], map(float, fields[7::2]), strict=True))
        if not (0 <= got <= n == int(fields[2][1:])) or not 0 <= stats["p50"] <= stats["p95"]:
            raise ValueError(f"{path}: inconsistent totals")
        if version == AFTER:
            if stats["followMesh"] + stats["combatMesh"] != stats["meshed"]:
                raise ValueError("Missing steering classification")
            if ((mode in ("off", "follow") and stats["combatMesh"])
                    or (mode in ("off", "combat") and stats["followMesh"])):
                raise ValueError(f"{path}: disabled steering mode was used")
        rows.append((tuple(fields[:4]), got, n, stats))
    if Counter(k[1] for k, *_ in rows) != {"chase": 30, "follow": 53, "walk": 4}:
        raise ValueError(f"{path}: incomplete plan")
    for kind in ("chase", "follow", "walk"):
        part = [(g, n, s) for k, g, n, s in rows if k[1] == kind]
        arrived = f"{sum(g for g, _, _ in part)}/{sum(n for _, n, _ in part)}" if kind != "walk" else "-"
        ports, falls = (sum(int(s[key]) for _, _, s in part) for key in ("ports", "falls"))
        print(version, mode, kind, arrived, "ports", ports, "falls", falls)
    return [key for key, *_ in rows]


def changes(version):
    folder = ROOT / version
    pane = (folder / "pane.txt").read_text(encoding="utf-8").strip()
    print(version, pane)
    if not re.fullmatch(r"PANE before false after (true|false) fresh true sameMap true", pane):
        raise ValueError("Invalid pane experiment")
    samples = defaultdict(list)
    for line in (folder / "changes.txt").read_text(encoding="utf-8").splitlines():
        if line.startswith("CHANGE "):
            data = line.split()
            if int(data[5]) < 0 or int(data[7]) != 4:
                raise ValueError("Did not trigger the terrain change")
            samples[data[1]].append((int(data[9]), data[11] == "true"))
    for case, count in {"cut": 2, "gravel": 6, "silent": 4, "cactus": 4}.items():
        if len(samples[case]) != count:
            raise ValueError(f"{version}: missing {case} trial")
        ticks, hurt = zip(*samples[case])
        print(version, case, "steering ticks min/median/max", min(ticks), median(ticks), max(ticks), "hurt", sum(hurt), "/", count)


if __name__ == "__main__":
    lanes()
    expected = None
    for build in (BEFORE, AFTER):
        for option in (("off", "on") if build == BEFORE else ("off", "on", "follow", "combat")):
            scenes = mesh(build, option)
            if expected is not None and scenes != expected:
                raise ValueError("Mesh layouts do not match")
            expected = scenes
        changes(build)
    from report import shapes
    matrix = shapes(ROOT / AFTER / "shapes.txt")
    if any(item["roof"] != "false" or item["hole"] != "false" or int(item["ports"]) for item in matrix.values()):
        raise ValueError("Unexpected unsafe motion in shape checks")
    print("Verified", sum(RUNS.values()), "paired combat scenes,", len(matrix), "shape trials and all mesh layouts.")
