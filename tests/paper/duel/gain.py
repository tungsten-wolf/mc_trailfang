"""Improve a guard table only where one different step was clearly better, from steps.csv.

fit.py takes the best estimate of every action, which favours lucky ones when a guard already has a good
ordinary answer. Here each action is followed by the current table, compared with that table's own action in
the same state, and accepted only if the gain exceeds a number of standard errors.
"""
import argparse
import csv
import gzip
import math
from collections import defaultdict
from pathlib import Path

from fit import GAMMA, REWARD, SHAPES

STATES, ACTIONS = SHAPES["wolf"]


def load(paths):
    rows = []
    for path in paths:
        with (gzip.open if path.suffix == ".gz" else open)(path, "rt", encoding="ascii", newline="") as f:
            for r in csv.DictReader(f):
                state, action, gain, delta, new = (int(r[k]) for k in ("state", "action", "reward100k", "elapsed", "nextState"))
                if not (0 <= state < STATES and 0 <= action < ACTIONS and -1 <= new < STATES and delta > 0):
                    raise ValueError(f"Bad transition in {path}")
                rows.append((state, action, gain / REWARD, GAMMA ** delta, new))
    if not rows:
        raise ValueError("No decisions")
    return rows


def improve(rows, table, errors, minimum):
    """One round: the value of following the table, then each single deviation from it."""
    policy = [int(x) for x in table]
    count, gains, links = [0] * STATES, [0.] * STATES, [defaultdict(float) for _ in range(STATES)]
    for state, action, gain, weight, new in rows:
        if action == policy[state]:
            count[state] += 1
            gains[state] += gain
            if new >= 0:
                links[state][new] += weight
    value = [0.] * STATES
    for _ in range(600):
        after = [(gains[s] + sum(w * value[n] for n, w in links[s].items())) / count[s] if count[s] else 0.
                 for s in range(STATES)]
        change = max(abs(a - b) for a, b in zip(value, after))
        value = after
        if change < 1e-9:
            break
    else:
        raise ArithmeticError("Values did not converge")
    samples = defaultdict(list)
    for state, action, gain, weight, new in rows:
        samples[state, action].append(gain + (weight * value[new] if new >= 0 else 0.))

    def stats(state, action):
        x = samples[state, action]
        mean = sum(x) / len(x)
        return mean, sum((v - mean) ** 2 for v in x) / len(x) ** 2

    result = policy[:]
    for state in range(STATES):
        if len(samples[state, policy[state]]) < minimum:
            continue
        mean, error = stats(state, policy[state])
        best = 0.
        for action in range(ACTIONS):
            if action == policy[state] or len(samples[state, action]) < minimum:
                continue
            other, spread = stats(state, action)
            surplus = other - mean - errors * math.sqrt(error + spread)
            if surplus > best:
                best, result[state] = surplus, action
    return "".join(map(str, result))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("steps", type=Path, nargs="+")
    parser.add_argument("--table", default="0" * STATES, help="Table followed after each step; ordinary combat by default")
    parser.add_argument("--rounds", type=int, default=1)
    parser.add_argument("--errors", type=float, default=1)
    parser.add_argument("--minimum", type=int, default=40)
    args = parser.parse_args()
    rows, table = load(args.steps), args.table
    for _ in range(args.rounds):
        table = improve(rows, table, args.errors, args.minimum)
    print(f"{len(rows)} decisions")
    print(table)


if __name__ == "__main__":
    main()
