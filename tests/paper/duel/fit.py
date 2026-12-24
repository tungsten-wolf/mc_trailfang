"""Fit a finite, semi-Markov action table from isolated Paper decisions.

Each transition contains the discounted reward up to the next decision,
including the terminal tail. Sum discount weights by successor state so
retraining never requires a saved player, scenario trace or Java server.
"""
import argparse
import csv
import json
from pathlib import Path

GAMMA = .951
SHAPES = {"wolf": (64, 10), "rival": (32, 14), "squad": (120, 8), "hunter": (32, 28),
          "counter": (24, 8), "rally": (48, 6)}
REWARD = 100_000
WEIGHT = 1_000_000


def aggregate(paths, role, opening=False):
    if opening and role != "wolf":
        raise ValueError("The opening phase is only defined for one wolf")
    n, m = SHAPES[role]
    rows = [[0] * (n + 2) for _ in range(n * m)]
    episodes = set()
    for path in paths:
        if opening:
            first = {}
            with path.with_name("results.csv").open(encoding="ascii", newline="") as results:
                for result in csv.DictReader(results):
                    key = int(result["seed"])
                    if key in first or int(result.get("wolves", 1)) != 1:
                        raise ValueError("Expected one solo training result per seed")
                    first[key] = int(result["firstBite"])
        with path.open(encoding="ascii", newline="") as f:
            reader = csv.DictReader(f)
            end = -1
            seed = None
            for r in reader:
                run, tick, state, action, gain, delta, new = map(int, (
                    r[k] for k in ("seed", "tick", "state", "action", "reward100k", "elapsed", "nextState")
                ))
                if not (0 <= state < n and 0 <= action < m and -1 <= new < n and delta > 0):
                    raise ValueError(f"Bad transition in {path} line {reader.line_num}")
                if run != seed:
                    if end != -1 or run in episodes:
                        raise ValueError(f"Duplicate or incomplete episode {run}")
                    seed = run
                    episodes.add(run)
                elif tick != end or state != successor:
                    raise ValueError(f"Missing transition in {path} at {run}:{tick}")
                end = tick + delta if new >= 0 else -1
                successor = new
                if opening:
                    # Stop bootstrapping at the first rewarded decision.
                    # Keep that complete action's original Paper reward.
                    bite = first[run]
                    if 0 <= bite < tick:
                        continue
                    if tick <= bite < tick + delta:
                        new = -1
                        delta = bite - tick + 1
                        gain += round(REWARD * 12 * GAMMA ** (delta-1))
                    gain -= round(REWARD * .088 * (1-GAMMA**delta) / (1-GAMMA))
                row = rows[state * m + action]
                row[0] += 1
                row[1] += gain
                if new >= 0:
                    row[2 + new] += round(GAMMA ** delta * WEIGHT)
            if end != -1:
                raise ValueError(f"Missing terminal transition in {path}")
    if not episodes:
        raise ValueError("No decisions")
    result = {"role": role, "gamma": GAMMA, "episodes": len(episodes), "rows": rows}
    if opening:
        result["opening"] = True
    return result


def fit(data, minimum=24, prior=32):
    n, m = SHAPES[data["role"]]
    rows = data["rows"]
    if (len(rows) != n*m or data["gamma"] != GAMMA or minimum < 1 or prior < 0 or
            any(len(r) != n+2 or r[0] < 0 or min(r[2:]) < 0 or
                sum(r[2:]) > round(GAMMA*WEIGHT)*r[0] for r in rows)):
        raise ValueError("Invalid transition matrix or hyperparameters")
    options = [tuple(i for i in range(s*m, (s+1)*m) if rows[i][0] >= minimum)
               for s in range(n)]
    v = [0.] * n
    for _ in range(600):
        returns = [row[1]/REWARD + sum(w*x for w, x in zip(row[2:], v))/WEIGHT for row in rows]
        values, policy = [], []
        # A finite pseudocount shrinks estimates from rare actions towards
        # the mean of this state. Ties and unobserved states keep action 0.
        for s, arms in enumerate(options):
            if not arms:
                values.append(0.)
                policy.append(0)
                continue
            mean = sum(returns[i] for i in arms) / sum(rows[i][0] for i in arms)
            value, neg = max(((returns[i] + prior * mean) / (rows[i][0] + prior), -i)
                             for i in arms)
            policy.append((-neg) % m)
            values.append(value)
        if max(abs(a-b) for a, b in zip(v, values)) < 1e-9:
            return "".join("0123456789abcdefghijklmnopqrstuvwxyz"[x] for x in policy)
        v = values
    raise ArithmeticError("Fitted Q did not converge")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("steps", type=Path, nargs="*")
    parser.add_argument("--role", choices=SHAPES, default="wolf")
    parser.add_argument("--opening", action="store_true",
                        help="Fit first contact from solo steps.csv and adjacent results.csv")
    parser.add_argument("--matrix", type=Path, required=True,
                        help="Create from steps.csv inputs, or read an existing matrix without inputs")
    parser.add_argument("--minimum", type=int, default=24)
    parser.add_argument("--prior", type=int, default=32)
    args = parser.parse_args()
    if args.steps:
        data = aggregate(args.steps, args.role, args.opening)
        with args.matrix.open("x", encoding="ascii", newline="\n") as f:
            f.write(json.dumps(data, separators=(",", ":")) + "\n")
    else:
        data = json.loads(args.matrix.read_text(encoding="ascii"))
    table = fit(data, args.minimum, args.prior)
    print(f"{data['role']} {data['episodes']} episodes, {sum(r[0] for r in data['rows'])} decisions")
    print(table)


if __name__ == "__main__":
    main()
