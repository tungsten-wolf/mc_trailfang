"""Sample the first geometric encounter per wolf, including when it never chose RUN_WITH."""
import argparse
from collections import defaultdict
import csv
import gzip
import math
from pathlib import Path
import shutil

import verify as v

HERE = Path(__file__).resolve().parent
FILES = {"passing-83":"baseline", "passing-aa":"repeat", "passing-84":"current"}
MODES = {key:key for key in ("full", "repeat", "selfonly", "norun")}
PRIMARY = {"normal-prior":"baseline", "normal-full":"current"}
MOVING = {**PRIMARY, "normal-selfonly":"selfonly",
          "normal-immediate":"immediate"}


def series(folder):
    jobs = {r["job"] for r in v.read(folder / "servers.csv")}
    if jobs.issuperset(MOVING):
        return MOVING, 576
    if jobs == set(PRIMARY):
        return PRIMARY, 576
    if jobs.issuperset(FILES):
        return FILES, 360
    assert jobs.issuperset(MODES)
    return MODES, 288


def pack(scratch, folder):
    out = folder / "crossings"
    out.mkdir()
    mapping, _ = series(folder)
    for job, name in mapping.items():
        shutil.copyfile(scratch / job / "frames.csv.gz", out / (name + ".csv.gz"))
    check(folder, True)


def frames(file):
    # Different arenas run concurrently. Keep a compact per-trial index and
    # never infer time from the order of rows for different wolves.
    by_trial = defaultdict(dict)
    with gzip.open(file, "rt", encoding="utf8") as f:
        rows = csv.reader(f)
        assert next(rows) == "scene run tick actor type x y z vx vy vz hp immune ground target readyIn leapAge".split()
        for s, n, t, a, _, x, y, z, vx, vy, vz, hp, immune, ground, target, *_ in rows:
            if a == "P" or float(hp) <= 0:
                continue
            trial = by_trial[s, n]
            key = int(t), a
            assert key not in trial
            trial[key] = (float(x), float(y), float(z), float(vx), float(vz), ground == "1", target, int(immune))
    return by_trial


def first(data, weapon):
    # Screen on observed motion, before reading any choices made by the plugin.
    # First use is not proof that the mob still has the spear raised at this tick.
    enemy, mount, start = weapon["enemy"], weapon["mount"], int(weapon["firstUse"])
    if start < 0:
        return
    body = enemy if mount == "-" else mount
    observed = set()
    for t, a in sorted(data):
        if not a.startswith("W") or a in observed or t < start:
            continue
        if (t, enemy) not in data or (t, body) not in data:
            continue
        wolf, mob, carrier = data[t, a], data[t, enemy], data[t, body]
        if not wolf[5] or not carrier[5] or abs(wolf[1] - carrier[1]) > 1:
            continue
        vx, vz = carrier[3:5]
        speed = math.hypot(vx, vz)
        if speed < (.09 if mount == "-" else .11):
            continue
        dx, dz = wolf[0]-mob[0], wolf[2]-mob[2]
        ahead, side = (dx*vx + dz*vz)/speed, (dz*vx - dx*vz)/speed
        if not (1.15 <= ahead <= 3.05 and abs(side) <= .5):
            continue
        observed.add(a)
        yield t, a, mob[6], vx, vz, ahead, side


def inspect(job, by_trial, gear, commands, ports, hits):
    for (s, n), data in sorted(by_trial.items()):
        key = job, s, n
        weapon = gear[key]
        for t, a, target, vx, vz, ahead, side in first(data, weapon):
            wolf = data[t, a]
            speed = math.hypot(vx, vz)
            actor = (*key, a)
            valid = all((i, a) in data and i not in ports[actor] for i in range(t, t+4))
            along = length = 0
            if valid:
                dx, dz = (data[t+3, a][i] - wolf[i] for i in (0, 2))
                along, length = (dx*vx + dz*vz)/speed, math.hypot(dx, dz)
            yield dict(job=job, scene=s, run=n, wolf=a, tick=t, target=target, focus=wolf[6],
                       other=int(target != a), busy=int(wolf[6] not in ("-", weapon["enemy"])),
                       mounted=int(weapon["mount"] != "-"), immune=wolf[7], vx=vx, vz=vz,
                       wx=wolf[0], wz=wolf[2], wvx=wolf[3], wvz=wolf[4],
                       ahead=round(ahead, 5), side=round(side, 5),
                       entering=int((wolf[3]*vx + wolf[4]*vz)/speed < -.01),
                       nearby=int(any(i in commands[actor] for i in range(t-1, t+2))),
                       hurt=int(any(i in hits[actor] for i in range(t, t+4))),
                       measured=int(valid), projection=round(along, 5) if valid else "",
                       forward=int(along > .01), against=int(along < -.01),
                       aligned=int(length > .01 and along / length >= .7))


def matched(results, mapping):
    # Same instant, target, wolf position and heading, and carrier velocity
    # and projection at the precision of the archived observations.
    fields = "scene run wolf tick target focus immune vx vz wx wz wvx wvz ahead side".split()
    groups = {job:{} for job in mapping}
    for r in results:
        if r["other"] and r["measured"]:
            groups[r["job"]][tuple(r[k] for k in fields)] = r
    base = "passing-84" if mapping == FILES else "normal-full" if "normal-full" in mapping else "full"
    for alt in groups:
        if alt == base:
            continue
        shared = sorted(groups[base].keys() & groups[alt].keys())
        for job in (alt, base):
            here = [groups[job][k] for k in shared]
            there = [groups[alt if job == base else base][k] for k in shared]
            more = sum(a["forward"] > b["forward"] for a, b in zip(here, there, strict=True))
            yield dict(reference=alt, job=job, n=len(here), gained=more,
                       **{c:sum(r[c] for r in here) for c in ("forward", "aligned", "against", "hurt")})


def check(folder, write=False):
    out = folder / "crossings"
    mapping, n = series(folder)
    gear = {tuple(r[c] for c in ("job", "scene", "run")):r for r in v.read(folder / "weapons.csv.gz")
            if r["job"] in mapping}
    assert len(gear) == n * len(mapping)
    manifest = {r["job"]:r for r in v.read(folder/"servers.csv")}
    commands, ports, hits = defaultdict(set), defaultdict(set), defaultdict(set)
    for file, bucket, actor, clock in [("actions", commands, "actor", "at"),
                                        ("ports", ports, "actor", "serverTick"), ("hits", hits, "to", "serverTick")]:
        for r in v.read(folder/(file+".csv.gz")):
            if r["job"] in mapping and (file != "actions" or r["defenseMove"] == "RUN_WITH"):
                bucket[r["job"], r["scene"], r["run"], r[actor]].add(int(r[clock]))
    results, summary = [], []
    for job, name in mapping.items():
        file = out / (name+".csv.gz")
        assert manifest[job]["frameSha"] == v.digest(file)
        data = frames(file)
        assert len(data) == n and all((job, *k) in gear for k in data)
        rows = list(inspect(job, data, gear, commands, ports, hits))
        del data
        assert len({(r["scene"], r["run"], r["wolf"]) for r in rows}) == len(rows)
        results.extend(rows)
        for label, events in [("ALL", rows), ("SELF", [r for r in rows if not r["other"]]),
                              ("NON_TARGET", [r for r in rows if r["other"]]),
                              ("NON_TARGET_CLEAR", [r for r in rows if r["other"] and not r["hurt"]]),
                              ("BUSY", [r for r in rows if r["busy"]])]:
            fields = "nearby measured forward aligned against hurt entering mounted".split()
            fields_total = {c:sum(r[c] for r in events) for c in fields}
            summary.append(dict(job=job, group=label, n=len(events), **fields_total))
        assert summary[-5]["n"] == summary[-4]["n"] + summary[-3]["n"]
        assert all(r["aligned"] <= r["measured"] and r["forward"]+r["against"] <= r["measured"] for r in rows)
    for name, table in [("cases", results), ("summary", summary), ("matched", list(matched(results, mapping)))]:
        v.save_or_check(out / (name+".csv"), table, write)
    sums = "".join(f"{v.digest(f)}  {f.name}\n" for f in sorted(out.glob("*.csv*")))
    if write:
        with (out/"SHA256SUMS").open("x", encoding="ascii", newline="") as f:
            f.write(sums)
    assert (out/"SHA256SUMS").read_text(encoding="ascii") == sums
    print((out/"summary.csv").read_text(encoding="utf8"))
    print((out/"matched.csv").read_text(encoding="utf8"))


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, default=HERE)
    parser.add_argument("--pack", type=Path, metavar="SCRATCH")
    opts = parser.parse_args()
    if opts.pack:
        pack(opts.pack, opts.data)
    else:
        check(opts.data)
