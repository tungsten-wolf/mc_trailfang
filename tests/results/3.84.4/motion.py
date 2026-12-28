"""Derive movement and weapon markers from pre-AI frames, goal ages and hit events."""
from collections import Counter, defaultdict, deque
from pathlib import Path
import csv
import gzip
import hashlib
import math


def compressed(folder, name):
    with gzip.open(Path(folder) / f"{name}.csv.gz", "rt", encoding="utf8") as source:
        yield from csv.reader(source)


def rows(folder, name):
    data = compressed(folder, name)
    next(data)
    return data


def difference(a, b):
    return (b - a + 180) % 360 - 180


def dot(a, b):
    return a.real * b.real + a.imag * b.imag


def motion(frame, trail, counts):
    """One window per sampled wolf and tick. Keep velocity and heading separate."""
    tick = int(frame[2])
    if trail and trail[-1][0] + 1 != tick:
        trail.clear()
    pos = complex(float(frame[5]), float(frame[7]))
    step = pos - trail[-1][1] if trail else 0j
    body, head = map(float, frame[18:20])
    turn = difference(trail[-1][3], body) if trail else 0.
    look = difference(trail[-1][4], head) if trail else 0.
    trail.append((tick, pos, step, body, head, turn, look))
    if len(trail) < 3:
        return 0
    counts["wolfTicks"] += 1
    prev = trail[-2]
    flags = 0
    for idx, delta, name, limit, flag in ((5,turn,"body",44,1), (6,look,"head",20,2)):
        if delta * prev[idx] < 0 and min(abs(delta), abs(prev[idx])) > limit:
            counts[name] += 1
            flags |= flag
    if abs(prev[5]) >= 75:
        counts["turn"] += 1
    a, b = prev[2], step
    if .028 <= min(abs(a),abs(b)) and max(abs(a),abs(b)) < .55 and dot(a,b) < -.5*abs(a)*abs(b):
        counts["reverse"] += 1
        flags |= 4
    if len(trail) == 6:
        counts["windows"] += 1
    if len(trail) == 6 and abs(pos - trail[0][1]) < .22:
        steps = [p[2] for p in trail][1:]
        flips = sum(min(abs(a),abs(b)) > .015 and dot(a,b) < -.25*abs(a)*abs(b)
                    for a,b in zip(steps,steps[1:]))
        if flips >= 2 and sum(map(abs,steps)) > .18:
            counts["shake"] += 1
            flags |= 8
    return flags


def observed(folder):
    """Tick is the observation before mob AI. Subtract the plugin's reported age once."""
    decisions = defaultdict(set)
    for row in rows(folder, "decisions"):
        if row[24] == "OPENING":
            key = tuple(row[:2])
            decisions[key].add((int(row[2])-int(row[25]),row[3]))
    return decisions


def actions(folder):
    hit = defaultdict(list)
    for row in rows(folder, "hits"):
        hit[tuple(row[:2])].append((int(row[-1]),row[3],row[4],float(row[6])))
    return hit


def expired(frame):
    if len(frame) < 29 or not frame[25] or not frame[27]:
        return False
    end = max(int(frame[27]),int(frame[28] or 0))
    return int(frame[25]) > int(frame[26]) and int(frame[25]) + 3 >= end


def releases(key, frames, decisions, hits, last, before_hash):
    """Count releases once per wielder. Exclude swaps and short cancelled wind-ups."""
    scene, run = key
    times = sorted(frames)
    seen = set()
    for i, t in enumerate(times[1:], 1):
        before, now = frames[times[i-1]], frames[t]
        if times[i-1]+1 != t or not expired(before) or now[25] != "":
            continue
        nxt = next((k for k in times[i+1:] if frames[k][25] != ""), None)
        enemy = now[3]
        end = min(t+12, nxt or t+12)
        # Frame t is before entity movement. A goal sampled at age 1 on t+1 ran at t.
        moves = sorted((k, a) for k,a in decisions if t <= k < end)
        seen.update(moves)
        bitten = [k-t for k,a,b,hp in hits if a.startswith("W") and b == enemy and t <= k < end and hp>0]
        bites = [k-t for k,a,b,hp in hits if a.startswith("W") and b == enemy and t <= k < t+12 and hp>0]
        punished = [k-t for k,a,b,hp in hits if b.startswith("W") and a == enemy and t <= k < t+12 and hp>0]
        later = [k-t for k,a,b,hp in hits if b.startswith("W") and a == enemy and t <= k < t+30 and hp>0]
        exposed = [k-t for k,a,b,hp in hits if b == "P" and a == enemy and t <= k < t+30 and hp>0]
        def first(samples):
            return min(samples) if samples else ""
        complete = int(last >= t+11 or any(t <= k <= t+11 for k in hits_dead(frames, hits)))
        yield dict(scene=scene, run=run, actor=enemy, tick=t, used=int(before[25]), delay=int(before[26]),
                   damageEnd=int(before[27]), pushEnd=int(before[28] or 0), nextRaise=nxt-t if nxt else "",
                   seenUntil=max(times)-t, complete=complete, moves=len(moves), wolves=len({a for _,a in moves}),
                   firstStep=moves[0][0]-t if moves else "", firstBite=first(bitten),
                   firstBite12=first(bites), enemyHit12=first(punished), wolfHits30=len(later),
                   ownerHits30=len(exposed), before=before_hash[key,t])
    assert not decisions-seen, (key, "step outside a recorded release", sorted(decisions-seen)[:5])


def hits_dead(frames, hits):
    # Only an event that kills the wielder counts as completing a short window.
    for tick, _, victim, damage in hits:
        if tick in frames and victim == frames[tick][3] and damage >= float(frames[tick][11]):
            yield tick


def windows(folder, include_motion=True, starts=None):
    active = defaultdict(dict)
    last = defaultdict(int)
    counters = defaultdict(Counter)
    trails = defaultdict(lambda: deque(maxlen=6))
    prior = {}
    before_hash = {}
    previous = {}
    near = {}
    decisions, hits = observed(folder), actions(folder)
    for row in rows(folder, "frames"):
        key = tuple(row[:2])
        tick = int(row[2])
        if tick == 1 and starts is not None:
            starts[key][row[3]] = row
        if tick != last[key]:
            if key in near and near[key] == tick - 1:
                previous[key,tick] = prior[key].hexdigest()
            prior[key] = hashlib.sha256()
        prior[key].update((",".join(row[3:17])+"\n").encode())
        last[key] = max(last[key], tick)
        if row[4] in ("ZOMBIE", "PIGLIN"):
            assert tick not in active[key], (key,tick)
            active[key][tick] = row
            if expired(row):
                near[key] = tick
            elif (key,tick) in previous:
                before_hash[key,tick] = previous[key,tick]
        elif include_motion and row[4] == "WOLF":
            motion(row, trails[key,row[3]], counters[key])
    openings = [window for key,f in active.items()
                for window in releases(key,f,decisions[key],hits[key],last[key],before_hash)]
    assert not (decisions.keys() - active.keys())
    return openings, counters


if __name__ == "__main__":
    import sys
    for item in sys.argv[1:]:
        data, counts = windows(Path(item))
        total = sum(counts.values(), Counter())
        print(Path(item).name, dict(total))
        for mob in ("PIG","RIDER"):
            block = [w for w in data if w["scene"].startswith(mob)]
            print(mob, len(block), "moves", sum(w["moves"] for w in block),
                  "approached, bite before rearm, bite12, hit12",
                  [[len(g),*[sum(w[c] != "" for w in g) for c in ("firstBite","firstBite12","enemyHit12")]]
                   for g in (block, [w for w in block if w["moves"]])])
