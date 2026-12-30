"""Optional repeats of the hardest target switch and open ranged attacks on Paper."""
from collections import defaultdict
from hashlib import sha256
from math import isfinite
from pathlib import Path
import argparse
import csv
import gzip

from compare import HERE, OLD, NEW, ROOT, read, data

VERSIONS = OLD, NEW
SCENES = ("ARCHER", "CROSSFIRE", "RAIDER")
LAYOUTS = {"tag87": 87, "tag28": 28}


def check(cond, why):
    if not cond:
        raise ValueError(why)


def fingerprint(version):
    return sha256((ROOT / f"releases/TrailFang-{version}.jar").read_bytes()).hexdigest()


def key(row):
    return row["scene"], int(row["run"])


def events(folder, kind):
    result = defaultdict(list)
    with gzip.open(folder / (kind + ".csv.gz"), "rt", encoding="utf8") as stream:
        for row in csv.DictReader(stream):
            result[key(row)].append(row)
    return result


def wave_ids():
    return ",".join(str(504 + i * 997) for i in range(30))

def prepare(kind, folder, version):
    rows = read(folder / "trials.csv")
    digest = fingerprint(version)
    check((folder / "jar.sha256").read_text().strip() == digest, folder)
    for r in rows:
        r.update(version=version, sha256=digest)
    if kind in LAYOUTS:
        return rows
    starts, actors, hits = [events(folder, name) for name in ("starts", "actors", "hits")]
    check(starts.keys() == actors.keys() == set(map(key, rows)), folder)
    for r in rows:
        scene, run = k = key(r)
        x = 12.5 + run % 4 + 4 * (run // 4 % 3 - 1)
        enemies = [q for q in starts[k] if q["actor"] != "W"]
        check(len(enemies) == (2 if scene == "CROSSFIRE" else 1), k)
        mob = "PILLAGER" if scene == "RAIDER" else "SKELETON"
        side = 1 if run % 2 == 0 else -1
        z = {-6, 6} if scene == "CROSSFIRE" else {1.5 * side}
        check({float(q["z"]) for q in enemies} == z, k)
        check(all(q["type"] == mob and float(q["x"]) == x for q in enemies), k)
        check(len(actors[k]) == len(starts[k]) == len(enemies)+1, k)
        stamp = sha256()
        for batch in (starts[k], actors[k]):
            for q in sorted(batch, key=lambda a: a["actor"]):
                stamp.update((",".join(q.values()) + "\n").encode("ascii"))
        player = [e for e in hits[k] if e["to"] == "P"]
        wolf = [e for e in hits[k] if e["to"] == "W"]
        check(len(player) == int(r["ownerHits"]) and len(wolf) == int(r["wolfHits"]), k)
        check(abs(sum(float(e["damage"]) for e in wolf) - float(r["wolfDamage"])) < .01, k)
        r.update(starts=stamp.hexdigest(), dx=x-.5, side=side, rangeBand=("near", "middle", "far")[run//4%3],
                 hurtBefore=sum(int(r["firstBite"]) < 0 or int(e["tick"]) <= int(r["firstBite"]) for e in wolf),
                 ownerDamage=round(sum(float(e["damage"]) for e in player), 3))
    return rows


def verify(rows, kind):
    expected = ({("TAGCHASE", i) for i in range(128)} if kind in LAYOUTS else
                {(s, i) for s in SCENES for i in range(9000, 9240)})
    check(len(rows) == len(expected) * 2, kind)
    sets = []
    for version in VERSIONS:
        games = {key(r): r for r in rows if r["version"] == version}
        sets.append(games)
        check(games.keys() == expected, (version, kind))
        digest = fingerprint(version)
        for k, r in games.items():
            check(r["sha256"] == digest, k)
            check(all(isfinite(float(r[f])) and float(r[f]) >= 0 for f in
                      ("ownerDamage", "wolfDamage", "lost", "bites")), k)
            if kind in LAYOUTS:
                layout = LAYOUTS[kind]
                switch = 26 + 4 * (layout//2 % 16)
                start = 5.2 + .055 * (layout//2 % 3)
                check(int(r["tagLayout"]) == layout and int(r["switchAt"]) == switch and
                      int(r["forcedTarget"]) == switch - 12 and abs(float(r["initialGap"])-start)<.001, k)
            else:
                check(8 <= float(r["dx"]) <= 19 and 0 <= int(r["hurtBefore"]) <= int(r["wolfHits"]), k)
    if kind not in LAYOUTS:
        for k in expected:
            check(sets[0][k]["starts"] == sets[1][k]["starts"], ("start mismatch", k))
    print(kind, len(rows), "Paper runs verified")

def run(paper, scratch, version):
    from subprocess import run as execute
    import sys
    jar = ROOT / f"releases/TrailFang-{version}.jar"
    for case, flags in (
        *((key, f"TAGCHASE --fixed-tag {layout} --trace --repeat 16 --cycles 8 --rate 80")
          for key, layout in LAYOUTS.items()),
        ("arrows", f"ARCHER,CROSSFIRE,RAIDER --range-bands --mount paired --posture --actor-seed 7597 "
                   f"--ambient-time 0 --wave-ids {wave_ids()} --repeat 24 --cycles 10 --offset 9000 --rate 80")
    ):
        dest = scratch / version / case
        execute([sys.executable, "-B", ROOT / "tests/paper/field/run.py", paper, jar, dest, *flags.split()],
                check=True)


def build(path, sources=None):
    path.mkdir(parents=True, exist_ok=True)
    for kind in (*LAYOUTS, "arrows"):
        dest = path / (kind + ".csv")
        if sources:
            rows = []
            for source, version in zip(sources, VERSIONS, strict=True):
                rows.extend(prepare(kind, source(kind), version))
            verify(rows, kind)
            dest.write_bytes(data(rows))
        verify(read(dest), kind)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    choice = parser.add_mutually_exclusive_group()
    choice.add_argument("--run", type=Path, metavar="PAPER")
    choice.add_argument("--collect", type=Path, metavar="SCRATCH")
    parser.add_argument("--version", choices=VERSIONS)
    parser.add_argument("--scratch", type=Path)
    parser.add_argument("--out", type=Path, default=HERE)
    args = parser.parse_args()
    if args.run:
        if not args.version or not args.scratch:
            parser.error("--run needs --version and --scratch")
        run(args.run, args.scratch, args.version)
    else:
        sources = [(args.collect / v).joinpath for v in VERSIONS] if args.collect else None
        build(args.out, sources)
