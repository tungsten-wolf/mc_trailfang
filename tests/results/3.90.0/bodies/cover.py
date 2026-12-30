"""Tie the first hit on the owner to actual bites and pre-tick evasions in the basalt lanes."""
from collections import Counter, defaultdict
import gzip
import json

CUBE_SEED = 78540
CUBE_GROUPS = ("cubes", "split")
TRACES = ("cover", "pursued", "basin", *CUBE_GROUPS)

FLOORS = ("DELTA", "PINCH", "POOL", "CROSSLAVA")
ACTORS = ("SLIME", "RAVAGER", "HOGLIN", "MAGMA", "IRON")
CASES = tuple(f"BODY_{f}_{m}_FIGHT" for f in FLOORS for m in ACTORS)
PURSUED = tuple(f"BODY_{f}_{m}_HUNT" for f in FLOORS for m in ACTORS)


def check(test, key):
    if not test:
        raise ValueError(key)


def collect(folder, job):
    routes = defaultdict(lambda: {"state": [], "hit": []})
    with (folder / "server.log").open(encoding="utf8", errors="replace") as src:
        for line in src:
            if "BODY_START " in line:
                scene, run, *ids = line.split("BODY_START ", 1)[1].split()
                record = routes[f"{job}/{scene}/{run}"]
                check("start" not in record, (job, scene, run))
                record["start"] = list(map(int, ids))
            if "BODY_OWNER_PUSH " in line:
                scene, run, t, *force = line.split("BODY_OWNER_PUSH ", 1)[1].split()
                routes[f"{job}/{scene}/{run}"].setdefault("push", []).append([int(t), *map(float, force)])
            if "BODY_COVER " in line:
                scene, run, t, mob, wolf, decision, *_ = line.split("BODY_COVER ", 1)[1].split()
                routes[f"{job}/{scene}/{run}"]["state"].append([int(t), mob, wolf, decision])
            if "BODY_OWNER " in line:
                scene, run, t, cause, source, value, bites, hp = line.split("BODY_OWNER ", 1)[1].split()
                routes[f"{job}/{scene}/{run}"]["hit"].append(
                    [int(t), cause, source, float(value), int(bites), float(hp)])
    return routes


def verify(folder, rows, name, examples=None):
    series = json.loads(gzip.decompress((folder / "cover.json.gz").read_bytes()))
    by_id = {name(r): r for r in rows if r["series"] in TRACES}
    check(set(series) == set(by_id), "Incomplete owner protection sample")
    details, placements = [], {}
    for key, trace in series.items():
        r, states, hits = by_id[key], trace["state"], trace["hit"]
        if r["series"] in CUBE_GROUPS:
            placement = (r["floor"], r["mob"], r["mode"].removesuffix("OFF"), r["run"])
            geometry = tuple(r[f] for f in ("width", "height", "startX", "startZ", "mobX", "mobZ", "pace"))
            check(placements.setdefault(placement, geometry) == geometry, (key, "cube placement"))
        check([p[0] for p in states] == list(range(1, int(r["ticks"])+1)), key)
        check(all(p[1] in ("N", "O", "W", "-") and p[2] in ("M", "X", "-") for p in states), key)
        check(sum(p[2] == "M" for p in states) == int(r["attacks"]), key)
        check(len(hits) == int(r["ownerHits"]), key)
        first_bite = int(r["firstBite"])
        duration = 300 if r["series"] == "basin" else 110
        for t, cause, source, amount, bites, hp in hits:
            check(1 <= t <= duration and 0 <= bites <= int(r["bites"]) and amount >= 0 and hp >= 0, (key, t))
            check(0 < first_bite <= t if bites else first_bite == -1 or first_bite >= t, (key, t))
        impact = hits[0][0] if hits else -1
        before = [p for p in states if impact < 0 or p[0] < impact]
        foe = [h for h in hits if h[2] == "FOE" and h[3] > 0]
        lost, first = int(r["lost"]), int(r["firstHit"])
        feet = ""
        if lost and examples is not None and key in examples:
            path = examples[key]["p"]
            check(len(path) == len(states) and all(p[8] in (0, 1) for p in path), key)
            feet = sum(p[8] > 0 for p in path[-12:])
        # States are sampled before the tick's attacks. Count only full ticks
        # between the first direct blow and the next recorded evasion state.
        gap = next((p[0] - first - 1 for p in states if first > 0 and p[0] > first and p[3] == "escape"), "")
        heat = [h[0] for h in hits if h[1] in ("FIRE", "LAVA", "FIRE_TICK") and h[3] > 0]
        pushed = [p[0] for p in trace.get("push", []) if abs(p[1])+abs(p[3]) > .001]
        details.append(dict(series=r["series"], version=r["version"], mode=r["mode"], floor=r["floor"], mob=r["mob"], run=int(r["run"]),
                            ids="/".join(map(str, trace.get("start", []))),
                            ownerHeat=int(bool(heat)), directThenHeat=int(bool(heat and foe) and foe[0][0] < heat[0]),
                            pushedThenHeat=int(bool(heat and pushed) and 0 < pushed[0] < heat[0]),
                            ticks=len(states), escape=sum(p[3] == "escape" for p in states),
                            escapeBefore=sum(p[3] == "escape" for p in before),
                            targeting=sum(p[2] == "M" for p in states), chasingOwner=sum(p[1] == "O" for p in states),
                            bites=int(r["bites"]), firstBite=first_bite,
                            firstOwnerHit=impact, hurt=int(bool(hits)), hitEvents=len(hits),
                            beforeBite=int(bool(hits) and hits[0][4] == 0),
                            directHurt=int(bool(foe)), directHits=len(foe),
                            directFirst=int(bool(foe) and foe[0][4] == 0), ownerDamage=sum(h[3] for h in hits),
                            thermal=int(float(r["thermal"]) > 0), falls=int(float(r["fallDamage"]) > 0),
                            firstHit=first, delayAfterHit=gap, groundedLast12=feet,
                            lostHunted=int(lost and states[-1][1] == "W"),
                            lostEscaping=int(lost and states[-1][3] == "escape"),
                            lost=lost, port=int(int(r["ports"]) > 0),
                            heatAt=int(r["heatAt"]), fallAt=int(r["fallAt"]),
                            firstCause=hits[0][1] if hits else "-",
                            hurtAfterDeath=int(lost and int(r["ticks"]) < impact)))
    return details


def cube_results(rows):
    """Compare the same placement and actor random streams in four combinations."""
    groups = defaultdict(dict)
    modes = ("FIGHT", "FIGHTOFF", "HUNT", "HUNTOFF")
    for g in rows:
        version, floor, mob, mode, run = (g[k] for k in ("version", "floor", "mob", "mode", "run"))
        cycle, lane = divmod(run, 12)
        wave = cycle * 8 + ("MAGMA", "SLIME").index(mob) * 4 + modes.index(mode)
        start = 919 + 647 * wave
        ids = [start + 2*lane, start + 2*lane + 1, start + 307 + lane, CUBE_SEED]
        check(g["ids"] == "/".join(map(str, ids)), (version, floor, mob, mode, run, g["ids"], ids))
        wolf = int(not mode.endswith("OFF"))
        owner = wolf if g["series"] == "cubes" else 1 - wolf
        g.update(wolfContact=wolf, ownerContact=owner)
        group = groups[version, floor, mob, mode.removesuffix("OFF"), wolf, owner]
        check(run not in group, (version, floor, mob, mode, run))
        group[run] = g
    check(len(groups) == 64, "Incomplete cube test")
    for key, games in sorted(groups.items()):
        version, floor, mob, mode, wolf, owner = key
        check(set(games) == set(range(96)), key)
        other = "3.89.0" if version == "3.90.0" else "3.90.0"
        version_pair = groups[other, floor, mob, mode, wolf, owner]
        push_pair = groups[version, floor, mob, mode, 1 - wolf, owner]
        player_pair = groups[version, floor, mob, mode, wolf, 1 - owner]
        totals = Counter()
        for run, g in games.items():
            totals.update({k: g[k] for k in ("hurt", "beforeBite", "directHurt", "ownerHeat", "directThenHeat",
                                            "pushedThenHeat", "thermal", "falls", "lost", "port")})
            totals["bothHit"] += int(g["hurt"] and version_pair[run]["hurt"])
            totals["newHere"] += int(g["hurt"] and not version_pair[run]["hurt"])
            totals["onlyThisCollision"] += int(g["hurt"] and not push_pair[run]["hurt"])
            totals["onlyThisOwner"] += int(g["hurt"] and not player_pair[run]["hurt"])
        yield dict(version=version, floor=floor, mob=mob, mode=mode, wolfContact=wolf, ownerContact=owner,
                   n=len(games), **totals)


def basin_results(rows):
    """The same deep-pool encounters at 5.5 s and 15 s. Count first events once per game."""
    groups = defaultdict(list)
    for g in rows:
        for floor in ("ALL", g["floor"]):
            for mob in ("ALL", g["mob"]):
                groups[g["version"], floor, mob, g["mode"]].append(g)
    for (version, floor, mob, mode), games in groups.items():
        count = len(games)
        def first(field, until):
            return sum(0 < g[field] <= until for g in games)

        def unharmed(field):
            # Full window for no hit. The event tick itself is not a safe tick.
            return round(sum(g[field]-1 if g[field] > 0 else 300 for g in games) / count, 1)

        yield dict(version=version, floor=floor, mob=mob, mode=mode, n=count,
                   heat110=first("heatAt", 110), heat300=first("heatAt", 300),
                   falls=first("fallAt", 300), dead110=sum(g["lost"] and g["ticks"] <= 110 for g in games),
                   dead300=sum(g["lost"] for g in games), survival=round(sum(g["ticks"] for g in games) / count, 1),
                   hurt110=first("firstOwnerHit", 110), hurt300=first("firstOwnerHit", 300),
                   ownerLate=sum(g["hurtAfterDeath"] for g in games), ownerDirect=sum(g["directHurt"] for g in games),
                   ownerHeat=sum(g["firstCause"] in ("LAVA", "FIRE", "FIRE_TICK") for g in games),
                   ownerSafe=unharmed("firstOwnerHit"), ports=sum(g["port"] for g in games))


def summary(rows):
    for mode in dict.fromkeys(r["mode"] for r in rows):
        yield from by_version([r for r in rows if r["mode"] == mode], mode)


def by_version(rows, mode):
    for version in dict.fromkeys(r["version"] for r in rows):
        cohort = [r for r in rows if r["version"] == version]
        for floor, mob in [("ALL", "ALL"), *((f, "ALL") for f in FLOORS), *(("ALL", m) for m in ACTORS)]:
            games = [r for r in cohort if floor in ("ALL", r["floor"]) and mob in ("ALL", r["mob"])]
            totals = Counter()
            for g in games:
                totals.update({k: g[k] for k in ("hitEvents", "hurt", "beforeBite", "directHurt", "directFirst",
                              "directHits", "bites", "thermal", "falls", "lost", "port", "ticks", "escape", "targeting",
                              "lostHunted", "lostEscaping")})
            yield dict(version=version, mode=mode, floor=floor, mob=mob, rounds=len(games), **totals,
                       meanEscape=round(totals["escape"]/len(games), 2),
                       meanTarget=round(totals["targeting"]/len(games), 2))
