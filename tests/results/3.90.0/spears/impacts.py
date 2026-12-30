"""Identify the final damaging actor and the wolf's state from the original field logs."""
import csv
from collections import Counter
import gzip


def deaths(games):
    for r in games:
        for loss in r["wolvesLost"].split("|"):
            if loss:
                actor, tick = loss.split("@")
                yield r["job"], r["scene"], r["run"], actor, int(tick)


def dataset(folder, key, cases):
    # Decode only the affected scenes from the high-volume frame files.
    with gzip.open(folder / (key + ".csv.gz"), "rt", encoding="utf-8", newline="") as f:
        yield from csv.DictReader(row for i, row in enumerate(f) if i == 0 or row.startswith(cases))


def resolve(root, job, games):
    deaths_here = {(s, r, a): t for k, s, r, a, t in deaths(games) if k == job}
    if not deaths_here:
        return
    cases = tuple(f"{s},{r}," for s, r, _ in deaths_here)
    folder = root / job
    def read(name):
        return dataset(folder, name, cases)
    def key(r, who="actor"):
        return r["scene"], r["run"], r[who]

    actors = {key(r): r["type"] for r in read("starts")}
    strikes = {(*key(r, "victim"), r["attacker"], r["serverTick"]): r for r in read("strikes")}
    contacts = {(*key(r, "victim"), r["attacker"], r["serverTick"]): r for r in read("contacts")}
    last, current, state = {}, {}, {}
    hits, airborne, escape, hops, spears = (Counter() for _ in range(5))
    for r in read("hits"):
        k = key(r, "to")
        if k in deaths_here and float(r["damage"]) > 0:
            last[k] = r
            hits[k] += 1
            spears[k] += strikes.get((*k, r["from"], r["serverTick"]), {}).get("damageType") == "spear"
    for r in read("frames"):
        k = key(r)
        if k in deaths_here and 0 <= deaths_here[k] - int(r["tick"]) < 10:
            current[k] = r
            airborne[k] += r["ground"] == "0"
            hops[k] += float(r["vy"]) > .25
    for r in read("decisions"):
        k = key(r)
        if k in deaths_here and 0 <= deaths_here[k] - int(r["tick"]) < 10:
            state[k] = r
            escape[k] += r["combatState"] == "ESCAPE"

    for k, t in sorted(deaths_here.items()):
        scene, run, actor = k
        h, w, d = last[k], current[k], state[k]
        impact = (*k, h["from"], h["serverTick"])
        strike, c = strikes.get(impact, {}), contacts.get(impact, {})
        if int(h["tick"]) != t or int(w["tick"]) != t or int(d["tick"]) != t:
            raise ValueError((job, k, t, h["tick"], w["tick"], d["tick"]))
        if c and strike["damageType"] != "spear":
            raise ValueError((job, impact))
        yield dict(job=job, scene=scene, run=run, wolf=actor, tick=t, cause=h["cause"],
                   attacker=actors.get((scene, run, h["from"]), h["from"]),
                   finalType=strike.get("damageType", h["cause"]), damage=h["damage"], hp=h["hp"],
                   hits=hits[k], spearHits=spears[k], move=d["combatState"], route=d["routeState"],
                   defense=d["defenseMove"], age=d["defenseAge"], airborne10=airborne[k],
                   upward10=hops[k], escape10=escape[k], target=strike.get("target", ""),
                   forward=c.get("forward", ""), receiving=c.get("receiving", ""), relative=c.get("relative", ""))


def verify(games, rows):
    observed = Counter((r["job"], r["scene"], r["run"], r["wolf"], int(r["tick"])) for r in rows)
    if observed != Counter(deaths(games)):
        raise ValueError("Missing or duplicate fatal impacts")
    for r in rows:
        if not (0 < float(r["hp"]) <= float(r["damage"]) + .001 and
                0 <= int(r["spearHits"]) <= int(r["hits"]) and
                0 <= int(r["airborne10"]) <= 10 and 0 <= int(r["upward10"]) <= 10 and
                0 <= int(r["escape10"]) <= 10):
            raise ValueError(r)
        if r["relative"] and abs(float(r["forward"]) - float(r["receiving"]) - float(r["relative"])) > 1e-5:
            raise ValueError(r)
