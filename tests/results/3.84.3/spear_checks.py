"""Validate observed impulses, attack geometry and the isolated same-direction tests."""
from collections import Counter
import math

COLUMNS = ("jumpImpulse nativeImpulse fallingHits fallingFatal fallingFull fallingDamage "
           "lureBites allyBites front side rear unknown headFront headSide headRear "
           "armedFront armedSide armedRear shaftFront shaftSide shaftRear shaftUnknown bothSide "
           "matched matchedSelf matchedOwner matchedPack matchedOther matchedNone matchedRider "
           "matchedBusy matchedIdle matchedBend matchedEdge trialsMatched trialsNonTarget trialsBusy trialsByOwner trialsByPack "
           "backingBites backingSide backingRear backingHits backingDamage").split()
ASPECTS = {"PIGLURE", "PIGWING", "PIGREAR", "PIGDROP", "PIGDIVE", "PIGPLUNGE", "PIGWOUND",
           "PIGEDGE", "PIGEDGELOW"}


def bearing(r, x, z):
    if not r[x] or not r[z]:
        return "unknown"
    a, b, dx, dz = (float(r[k]) for k in (x, z, "dx", "dz"))
    lengths = math.hypot(a, b), math.hypot(dx, dz)
    if min(lengths) < .05:
        return "unknown"
    dot = (dx*a + dz*b) / math.prod(lengths)
    if abs(dot) <= math.sqrt(.5):
        return "side"
    return "rear" if dot < 0 else "front"


def position(job, label, data):
    scene, _ = label
    jumps = data["jumps"][label]
    stats = Counter(jumpImpulse=len(jumps), nativeImpulse=sum(r["leapAge"] == "-1" for r in jumps))
    for r in data.get("actions", {}).get(label, []):
        if r["defenseMove"] != "RUN_WITH":
            continue
        aim = r["chargeAim"]
        assert aim in {"SELF","OWNER","PACK","OTHER","NONE"}
        assert r["chargeType"] in {"FOOT","MOUNT"} and r["chargeFocus"] in {"SOURCE","OTHER","NONE"}
        alignment = float(r["chargeAlignment"])
        # PiglinGuard.run permits a wider turn only after BOTH shallower
        # attempts fail on a long escape. Keep this separate from normal steps.
        if alignment < .7:
            assert scene.startswith("PIG") and r["chargeType"] == "FOOT", (job, label, r)
            if float(r["ownerGap"]) < 14:
                # The observation is post-tick. Require independent evidence
                # that this very wolf teleported on the decision tick.
                assert any(p["actor"] == r["actor"] and p["serverTick"] == r["at"]
                           for p in data["ports"][label]), (job, label, r)
                assert r.get("beforePortGap") and float(r["beforePortGap"]) >= 14, (job, label, r)
            edge = alignment < .4
            along = .06 / math.hypot(1, .06) if alignment < .2 else 1/math.hypot(1, 3.74 if edge else 1.52)
            assert abs(alignment - along) < .001, (job, label, r)
            stats["matchedEdge" if edge else "matchedBend"] += 1
        else:
            assert .7 <= alignment <= 1, (job, label, r)
        stats["matched"] += 1
        stats["matched"+aim.title()] += 1
        stats["matchedRider"] += r["chargeType"] == "MOUNT"
        stats["matchedBusy"] += r["chargeFocus"] == "OTHER"
        stats["matchedIdle"] += r["chargeFocus"] == "NONE"
    stats["trialsMatched"] = stats["matched"] > 0
    stats["trialsNonTarget"] = stats["matched"] > stats["matchedSelf"]
    stats["trialsBusy"] = stats["matchedBusy"] > 0
    stats["trialsByOwner"] = stats["matchedOwner"] > 0
    stats["trialsByPack"] = stats["matchedPack"] > 0
    if scene not in ASPECTS and not (scene == "PIGPACK" and data.get("aspects", {}).get(label)):
        return stats
    weapon, = data["weapons"][label]
    enemy = weapon["enemy"]
    if scene == "PIGPLUNGE":
        assert int(weapon["using"]) >= 14 and int(weapon["alive"]) >= 30
    hits = {(r["serverTick"], r["from"], r["to"]): r for r in data["hits"][label]
            if r["from"] == enemy or r["from"].startswith("W") and r["to"] == enemy}
    for r in data["aspects"][label]:
        who = r["from"]
        event = hits.pop((r["serverTick"], who, r["to"]))
        assert all(abs(float(r[k])-float(event[k])) <= .0001 for k in ("damage", "hp"))
        assert abs(math.hypot(*(float(r["head"+i]) for i in "XYZ"))-1) < .0002
        for i in "xyz":
            sign = 1 if who == enemy else -1
            delta = sign*(float(event["t"+i])-float(event[i]))
            assert abs(delta-float(r["d"+i])) < .0003
        # Count backward motion in the piglin's actual horizontal gaze frame.
        backward = float(r["vx"])*float(r["headX"]) + float(r["vz"])*float(r["headZ"]) < -.028
        if who == enemy:
            if backward and r["to"].startswith("W"):
                stats["backingHits"] += 1
                stats["backingDamage"] += float(r["damage"])
            # Distinguish a rapid plunge from a short hop or the landing after a bite.
            if r["to"].startswith("W") and not int(r["ground"]) and float(r["vy"]) < -.7:
                stats["fallingHits"] += 1
                stats["fallingDamage"] += float(r["damage"])
                stats["fallingFatal"] += float(r["damage"]) >= float(r["hp"]) > 0
                stats["fallingFull"] += float(r["damage"]) >= float(r["hp"]) >= 40
            continue
        assert who.startswith("W")
        head = bearing(r, "headX", "headZ")
        if head != "unknown":
            stats["head" + head.title()] += 1
        if r["target"] == who:
            stats["lureBites"] += 1
        elif r["target"].startswith("W"):
            stats["allyBites"] += 1
            direction = bearing(r, "aimX", "aimZ")
            stats[direction] += 1
            stats["shaft"+head.title()] += 1
            stats["bothSide"] += direction == head == "side"
            if backward:
                stats["backingBites"] += 1
                stats["backingSide"] += head == "side"
                stats["backingRear"] += head == "rear"
            if int(r["active"]) and direction != "unknown":
                stats["armed" + direction.title()] += 1
    assert not hits, (job, label, hits)
    assert stats["allyBites"] == sum(stats[k] for k in ("front", "side", "rear", "unknown"))
    assert stats["allyBites"] == sum(stats["shaft"+k] for k in ("Front", "Side", "Rear", "Unknown"))
    return stats


def pace(folder, manifest, read):
    changes = [-1, 0, .25, .5, .6, .7, .75, .8, .85, .875, .89, .9, .91, .92,
               .95, 1, 1.1, 1.25, 1.42, 1.45, 1.5, 2, 3, 4]
    rows = []
    for m in manifest:
        if m["case"] != "pace":
            continue
        data = [r for r in read(folder / "pace.csv") if r["job"] == m["job"]]
        assert len(data) == int(m["trials"]) == 144
        key = {(r["scene"], r["run"]): {k:v for k, v in r.items() if k != "job"} for r in data}
        if m["tag"] == "83":
            reference = key
        assert reference == key and len(key) == 144
        for scene in ("IRONPACE", "GOLDPACE"):
            for velocity in (4, 6, 8):
                group = [r for r in data if r["scene"] == scene and float(r["forward"]) == velocity]
                losses = {}
                for r in group:
                    assert tuple(float(r[k]) for k in ("centre", "min", "max", "margin")) == (1.5, 1, 2.25, .125)
                    change = velocity - float(r["receiving"])
                    base, factor = float(r["base"]), float(r["factor"])
                    assert (base, round(factor, 2)) == ((3, .95) if scene == "IRONPACE" else (5, .7))
                    measured = float(r["hpLost"])
                    losses[round(change, 4)] = measured
                    expected = base+math.floor(max(0, change)*factor) if round(change, 4) >= .92 else 0
                    assert measured == expected, (m["job"], r)
                assert sorted(losses) == changes
                rows.append(dict(job=m["job"], scene=scene, forward=velocity, n=len(group),
                                 lastZero=max(d for d in losses if not losses[d]),
                                 firstDamage=min(d for d in losses if losses[d]),
                                 lossAt092=losses[.92], lossAt4=losses[4]))
    return {"parallel": rows} if rows else {}


def gravity(folder, manifest, read):
    """Projection test with the same downward pitch observed during the live dives."""
    rows = []
    for m in manifest:
        if m["case"] != "gravity":
            continue
        data = [r for r in read(folder / "gravity.csv") if r["job"] == m["job"]]
        assert len(data) == int(m["trials"]) == 60
        key = {r["run"]: {k:v for k,v in r.items() if k != "job"} for r in data}
        if m["tag"] == "83":
            reference = key
        assert reference == key and len(key) == 60
        pitch = math.radians(40)
        for up, z in ((0, 0), (0, 5.9), (0, -5.9), (8, -8), (8, -9)):
            group = [r for r in data if (float(r["up"]), float(r["z"])) == (up,z)]
            losses = {}
            for r in group:
                fall, forward, receiving, base, factor, hp, lost = (float(r[k]) for k in
                    ("fall", "forward", "receiving", "base", "factor", "hp", "hpLost"))
                assert r["scene"] == "GOLDFALL" and (base, round(factor,2), hp, float(r["centre"])) == (5,.7,40,1.5)
                # The game uses a sine table. Compute damage from the recorded projections.
                assert abs(forward - fall*math.sin(pitch)) < .005
                assert abs(receiving - (z*math.cos(pitch)-up*math.sin(pitch))) < .002
                relative = max(0, forward-receiving)
                expected = min(hp, base+math.floor(relative*factor)) if relative >= .92 else 0
                assert lost == expected, (m["job"], r)
                losses[fall] = lost
            assert sorted(losses) == [0, 10, 16, 24, 32, 40, 48, 52, 56, 60, 64, 66]
            rows.append(dict(job=m["job"], up=up, z=z, n=len(group), lossAt64=losses[64],
                             lethal=sum(v >= 40 for v in losses.values()),
                             firstLethalSample=min((k for k,v in losses.items() if v >= 40), default="")))
    return {"vertical": rows} if rows else {}
