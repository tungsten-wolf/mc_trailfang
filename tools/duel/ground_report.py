"""Report first-contact rates. The compact fixture has no names, chat or coordinates."""
import argparse
import csv
from collections import defaultdict
import gzip
from pathlib import Path
from types import SimpleNamespace



def read(path):
    stream = gzip.open if path.suffix == ".gz" else open
    with stream(path, "rt", encoding="utf-8-sig", newline="") as src:
        for row in csv.DictReader(src):
            left, right = int(row["left"]), int(row["right"])
            yield SimpleNamespace(
                number=int(row["round"]), who=row["who"], gear=row["gear"], wait=int(row["wait"]) > 0,
                regular=row["regular"] == "1", jump=row["jump"] == "1", melee=row["weapon"] == "melee",
                distance=float(row["dist"]), face=float(row["cone"]) >= .8660254,
                sides=-1 if min(left,right) < 0 else int(left >= 4) + int(right >= 4),
                back=int(row["back"]) >= 4, hit=row["first"] == "direct", bite=row["first"] == "bite")


def summary(name, rows):
    n = len(rows)
    if not n:
        print(name, "no samples")
        return
    hit = sum(d.hit for d in rows)
    bite = sum(d.bite for d in rows)
    print(f"{name:22s} n={n:4d} rounds={len({d.number for d in rows}):3d} "
          f"hit={hit:3d} ({100*hit/n:4.1f}%) bite={bite:3d} ({100*bite/n:4.1f}%)")


def match(rows, jumping, strict):
    groups = defaultdict(lambda: [[], []])
    for d in rows:
        key = (d.number, int(d.distance*2), d.gear, d.wait)
        if strict:
            key += (d.who,)
            if jumping:
                key += (d.sides, d.sides == 2 and d.back)
        groups[key][int(d.jump if jumping else d.sides == 0)].append(d)
    pairs = [(min(len(a), len(b)), a, b) for a,b in groups.values() if a and b]
    weight = sum(w for w,_,_ in pairs)
    rounds = len({a[0].number for _,a,b in pairs})
    print("matched", "no jump / jump" if jumping else "room / closed", "strict" if strict else "by round",
          f"rounds={rounds} groups={len(pairs)} weight={weight}")
    if weight:
        for field in ("hit","bite"):
            means = [sum(w * sum(getattr(d,field) for d in group) / len(group)
                         for w,a,b in pairs for group in [(a,b)[side]]) / weight for side in (0,1)]
            print(f"  {field:4s} {100*means[0]:.2f}% / {100*means[1]:.2f}%")


def report(rows):
    print("rows", len(rows), "rounds", len({d.number for d in rows}), "regular", sum(d.regular for d in rows),
          "takeoffs", sum(d.jump for d in rows))
    melee = [d for d in rows if d.melee and d.face and 2 <= d.distance < 4]
    terrain = [d for d in melee if d.regular and d.sides >= 0]
    for k in (0,1,2):
        summary(f"2-3 sides={k}", [d for d in terrain if d.distance < 3 and d.sides == k])
    for k in (False,True):
        summary(f"2-3 jump={k}", [d for d in melee if d.distance < 3 and d.jump == k])
    for name,period in [("all", terrain), ("before 230", [d for d in terrain if d.number < 230]),
                        ("230+", [d for d in terrain if d.number >= 230])]:
        for closed in (False, True):
            summary(f"2-4 {name} " + ("closed" if closed else "room"), [d for d in period if (d.sides == 0) == closed])
    for k in range(2,6):
        for face in (True,False):
            summary(f"{k}-{k+1} front={face}", [d for d in rows if d.regular and d.melee and d.face == face
                                                and k <= d.distance < k+1])
    for jumping in (False,True):
        for strict in (False,True):
            match(melee if jumping else terrain, jumping, strict)


def compact(path, out):
    # Retain only the variables used above. No tick, exact angle, position or loadout item.
    names = "round who regular jump weapon gear dist cone wait left right back first".split()
    with path.open(encoding="utf-8-sig", newline="") as src, out.open("xb") as dest:
        with gzip.GzipFile(filename="", fileobj=dest, mode="wb", mtime=0) as stream:
            stream.write((",".join(names)+"\n").encode())
            for row in csv.DictReader(src):
                row["cone"] = "1" if float(row["cone"]) >= .8660254 else "0"
                row["dist"] = str(int(float(row["dist"])*2)/2)
                row["wait"] = str(int(int(row["wait"]) > 0))
                row["weapon"] = "melee" if row["weapon"] == "melee" else "other"
                values = [row[k] for k in names]
                if any(any(c in v for c in ",\n\r\"") for v in values):
                    raise ValueError("unexpected sample field")
                stream.write((",".join(values)+"\n").encode())


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("samples", type=Path)
    parser.add_argument("--compact", type=Path, help="write a new, reduced fixture from the study CSV")
    args = parser.parse_args()
    if args.compact:
        compact(args.samples,args.compact)
    report(list(read(args.samples)))
