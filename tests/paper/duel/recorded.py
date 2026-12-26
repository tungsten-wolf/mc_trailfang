"""Extract at most one short local movement track per test round. Never publish the input file."""
import argparse
import csv
import hashlib
import io
import math
from pathlib import Path
import zipfile

from forecast import ARCHIVE

LENGTH = 221


def samples(stream):
    file = io.TextIOWrapper(stream, encoding="utf-8-sig", newline="")
    head = next(csv.reader([next(file)]))
    for r in csv.DictReader((s for s in file if ",sample,P," in s), fieldnames=head):
        if r["event"] != "sample" or r["actor"] != "P":
            continue
        if any(r.get(field) == "true" for field in ("water", "submerged", "lava")) or float(r["hp"]) <= 0:
            continue
        if not all(r.get(k) for k in ("yaw", "pitch")):
            continue
        yield (int(r["tick"]), *(float(r[k]) for k in ("x", "y", "z", "yaw", "pitch")),
               int(r.get("sprint") == "true"), int(r.get("ground") != "false"))


def movement(rows):
    """First contiguous dry 11 seconds with some travel, no teleports and room in the practice ring."""
    for i in range(0, len(rows) - LENGTH + 1, 5):
        start, x, y, z, yaw, _, _, ground = rows[i]
        if not ground or abs(y - round(y)) > .01 or rows[i+LENGTH-1][0] != start+LENGTH-1:
            continue
        theta = math.radians(-90 - yaw)
        u, v = math.cos(theta), math.sin(theta)
        route, px, pz, walked = [], x, z, 0
        for n in range(LENGTH):
            t, a, h, b, angle, pitch, sprint, floor = rows[i+n]
            dx, dz, step = a - x, b - z, math.hypot(a - px, b - pz)
            if t != start + n or dx*dx + dz*dz > 16**2 or step > .85 or not -.01 <= h - y <= 1.5:
                break
            walked += step
            px, pz = a, b
            route.append((dx*u - dz*v, max(h-y, 0), dx*v + dz*u, math.remainder(angle-yaw-90, 360),
                          pitch, sprint, int(floor and h-y < .02)))
        if len(route) == LENGTH and walked >= 15:
            return start, route
    return None


def export(archive, tracks, index):
    digest = Path(str(archive) + ".sha256").read_text().split()[0]
    if hashlib.sha256(archive.read_bytes()).hexdigest() != digest.lower():
        raise ValueError("Unexpected recording archive")
    count = 0
    with zipfile.ZipFile(archive) as z, tracks.open("x", encoding="ascii", newline="") as data, \
            index.open("x", encoding="ascii", newline="") as summary:
        write = csv.writer(data, lineterminator="\n").writerow
        describe = csv.writer(summary, lineterminator="\n").writerow
        describe(("run", "round", "start"))
        for name in sorted(n for n in z.namelist() if "/rounds/round-" in n and n.endswith(".csv")):
            number = int(Path(name).stem.split("-")[-1])
            if not 245 <= number <= 488:
                continue
            with z.open(name) as raw:
                trial = movement(list(samples(raw)))
            if trial:
                start, route = trial
                count += 1
                describe((count, number, start))
                for row in route:
                    write(row)
    print(count, "tracks. Keep", tracks, "private.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tracks", type=Path)
    parser.add_argument("index", type=Path)
    parser.add_argument("--archive", type=Path, default=ARCHIVE)
    args = parser.parse_args()
    export(args.archive, args.tracks, args.index)
