"""Compare a steering request with displacement, retaining only the raw snapshots needed."""
from collections import Counter, defaultdict
import csv
import gzip
import math

CASES = {"spears", "line", "passing", "blade", "spear20"}


def episodes(actions):
    last = {}
    for scene, run, wolf, tick, kind, aim, focus in sorted(actions):
        key = scene, run, wolf
        start = last.get(key, -2) + 1 != tick
        last[key] = tick
        if start:
            yield key, tick, kind, aim, focus


def capture(path, archive, actions):
    with gzip.open(path / "weapons.csv.gz", "rt") as f:
        gear = {(r["scene"], r["run"]):r for r in csv.DictReader(f)}
    wanted = set()
    for (scene, run, wolf), t, kind, _, _ in episodes(actions):
        unit = gear[scene,run]["mount" if kind=="MOUNT" else "enemy"]
        assert unit != "-"
        wanted.add((scene, run, unit, t))
        for dt in range(6):
            wanted.add((scene, run, wolf, t+dt))
    if not wanted:
        return
    wanted = {(s.encode(), r.encode(), actor.encode(), str(t).encode()) for s,r,actor,t in wanted}
    with gzip.open(path / "frames.csv.gz", "rb") as stream:
        dest = archive.sink("travel", stream.readline().strip())
        prefix = path.name.encode("ascii") + b","
        for line in stream:
            s, run, t, actor, _ = line.split(b",", 4)
            if (s, run, actor, t) in wanted:
                dest.write(prefix + line.rstrip() + b"\n")


def check(folder, read, jobs):
    if not (folder/"travel.csv.gz").exists():
        assert not jobs
        return []
    want = set(jobs)
    runs = defaultdict(list)
    for r in read(folder / "actions.csv.gz"):
        if r["job"] in want and r["defenseMove"] == "RUN_WITH":
            runs[r["job"]].append((r["scene"], r["run"], r["actor"], int(r["at"]),
                                   r["chargeType"], r["chargeAim"], r["chargeFocus"]))
    gear = {(r["job"],r["scene"],r["run"]):r for r in read(folder/"weapons.csv.gz") if r["job"] in want}
    ports = {(r["job"],r["scene"],r["run"],r["actor"],int(r["serverTick"])) for r in read(folder/"ports.csv.gz")
             if r["job"] in want}
    points = {}
    for r in read(folder / "travel.csv.gz"):
        k = r["job"], r["scene"], r["run"], r["actor"], int(r["tick"])
        assert k[0] in want and k not in points
        points[k] = r
    result = []
    for job in jobs:
        groups = defaultdict(Counter)
        for (s, run, actor), t, kind, aim, focus in episodes(runs[job]):
            p = job, s, run
            source = gear[p]["mount" if kind=="MOUNT" else "enemy"]
            mob = points.get((*p, source, t))
            wolf = [points.get((*p, actor, t+i)) for i in range(6)]
            stats = Counter(episodes=1)
            if not mob or not all(wolf[:4]) or any(float(r["hp"]) <= 0 for r in [mob, *wolf[:4]]):
                stats["incomplete"] += 1
            elif any((*p, actor, t+i) in ports for i in range(4)):
                stats["teleport"] += 1
            else:
                vx, vz = float(mob["vx"]), float(mob["vz"])
                speed = math.hypot(vx, vz)
                def offset(i):
                    return tuple(float(wolf[i][a]) - float(wolf[0][a]) for a in ("x","z"))
                if speed < .01:
                    stats["slow"] += 1
                else:
                    stats["measured"] += 1
                    # Inertia can oppose a movement request for several ticks.
                    # Do not drop a complete three-tick window just because the
                    # fight ended (or a wolf was moved) before the fifth tick.
                    five = (all(r and float(r["hp"]) > 0 for r in wolf[4:])
                            and not any((*p, actor, t+i) in ports for i in (4,5)))
                    stats["measured5"] += five
                    entering = (vx*float(wolf[0]["vx"]) + vz*float(wolf[0]["vz"])) / speed < -.01
                    stats["headingAgainst"] += entering
                    best = -1
                    for i in range(1, 4):
                        dx, dz = (float(wolf[i][axis])-float(wolf[i-1][axis]) for axis in ("x","z"))
                        length = math.hypot(dx, dz)
                        if length > .01:
                            best = max(best, (vx*dx + vz*dz) / speed / length)
                    stats["oneAlignedStep"] += best >= .7
                    for i in ((1,3,5) if five else (1,3)):
                        dx,dz = offset(i)
                        along = (vx*dx + vz*dz) / speed
                        length = math.hypot(dx,dz)
                        stats[f"forward{i}"] += along > .01
                        stats[f"aligned{i}"] += length > .01 and along / length >= .7
                        stats[f"opposite{i}"] += along < -.01
                        stats[f"sum{i}"] += along
                        if i == 3:
                            stats["alignedAndForward"] += best >= .7 and along > .01
                            stats["reversed3"] += entering and along > .01
                            early = along
                        if i == 5:
                            stats["lateTurn"] += early <= .01 and along > .01
                            stats["headingAgainst5"] += entering
                            stats["reversed5"] += entering and along > .01
            names = ["ALL", aim, kind, s]
            if aim != "SELF":
                names.append("NON_TARGET")
            if focus=="OTHER":
                names.append("BUSY")
            for name in names:
                groups[name].update(stats)
        for name in sorted(groups):
            c = groups[name]
            assert c["episodes"] == c["measured"] + sum(c[k] for k in ("incomplete","teleport","slow"))
            assert c["lateTurn"] <= c["forward5"] <= c["measured5"] <= c["measured"]
            assert c["reversed3"] <= c["headingAgainst"] <= c["measured"]
            assert c["reversed5"] <= c["headingAgainst5"] <= c["measured5"]
            columns = ("episodes measured incomplete teleport slow forward1 aligned1 opposite1 sum1 "
                       "forward3 aligned3 opposite3 sum3 oneAlignedStep alignedAndForward "
                       "measured5 forward5 aligned5 opposite5 sum5 lateTurn "
                       "headingAgainst reversed3 headingAgainst5 reversed5")
            result.append(dict(job=job, group=name, **{k:round(c[k], 4) for k in columns.split()}))
    return result
