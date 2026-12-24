"""Project the first two ticks after a bite onto the horizontal hit direction.

Measures displacement in the recording. It cannot separate player input, terrain
contact and server impulses. Read only, safe to use on an unfinished recording.
"""
import argparse
import math
from pathlib import Path
import re
from collections import Counter

from pressure import complete


def measure(rows):
    players, wolves, bites, damage = {}, {}, [], Counter()
    for row in rows:
        if None in row.values() or not row.get("tick"):
            continue
        t, who = int(row["tick"]), row["actor"]
        if row["event"] == "sample":
            if who == "P":
                players[t] = row
            else:
                wolves[t, who] = row
        elif row["event"] == "damage" and who == "P" and float(row["damage"] or 0) > 0:
            damage[t] += 1
            if row["cause"].startswith("ENTITY_ATTACK-"):
                bites.append((t, row["cause"].removeprefix("ENTITY_ATTACK-")))
    for t, who in bites:
        w = wolves.get((t, who))
        if not w or any(j not in players for j in (t, t+1, t+2)):
            continue
        p = players[t]
        dx, dz = (float(p[a])-float(w[a]) for a in "xz")
        length = math.hypot(dx, dz)
        if length < .01 or not math.isfinite(length):
            continue
        axis = dx/length, dz/length

        def component(j):
            return sum((float(players[j][a])-float(players[j-1][a]))*f for a, f in zip("xz", axis))

        first, second = component(t+1), component(t+2)
        if not all(math.isfinite(v) for v in (first, second)):
            continue
        flags = []
        if damage[t] > 1 or damage[t+1] or damage[t+2]:
            flags.append("추가피해")
        if w.get("water") == "true" or any(players[j].get("water") == "true" for j in (t, t+1, t+2)):
            flags.append("물")
        if any(math.dist([float(players[j][a]) for a in "xyz"],
                         [float(players[j-1][a]) for a in "xyz"]) > 2 for j in (t+1, t+2)):
            flags.append("위치급변")
        yield dict(tick=t, wolf=who, loadout=w.get("loadout") or "-", version=p.get("version") or "-",
                   before=component(t) if t-1 in players else None, first=first, second=second,
                   reversal=first >= .10 and second <= -.15, flags=flags)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--folder", type=Path, default=Path(__file__).resolve().parent / "runtime/plugins/GuardLab")
    parser.add_argument("--round", type=int)
    parser.add_argument("--from-tick", type=int, default=0)
    args = parser.parse_args()
    files = sorted(f for f in args.folder.glob("round-*.csv") if re.fullmatch(r"round-\d{13}\.csv", f.name))
    n = len(files) if args.round is None else args.round
    if not 1 <= n <= len(files):
        parser.error("round number out of range")
    hits = [h for h in measure(complete(files[n-1])) if h["tick"] >= args.from_tick]
    print(f"{n}회차  측정 {len(hits)}건  반전 후보 {sum(h['reversal'] for h in hits)}건")
    print("틱    늑대     직전     첫 틱    둘째 틱    양수는 물린 자리에서 늑대 반대쪽으로 이동")
    for h in hits:
        prior = "     -" if h["before"] is None else f'{h["before"]:+6.3f}'
        print(f'{h["tick"]:5} {h["wolf"]:7} {prior}   {h["first"]:+6.3f}   {h["second"]:+6.3f}',
              "*" if h["reversal"] else " ", h["loadout"], *h["flags"])


if __name__ == "__main__":
    main()
