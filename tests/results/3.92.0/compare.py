"""Summaries behind docs/RELEASE-3.92.0.md. Water with and without weeds in it counts together."""
import csv
import gzip
import statistics
from pathlib import Path

HERE = Path(__file__).parent
VERSIONS = ("3.91.2", "3.92.0")
SHAPES = ("level", "a block higher", "broken", "slabs", "shelf")


def rows(name, version):
    with gzip.open(HERE / f"{name}-{version}.csv.gz", "rt", encoding="utf8") as f:
        return list(csv.DictReader(f))


def mean(g, key):
    return statistics.mean(float(r[key]) for r in g)


water = {v: rows("water", v) for v in VERSIONS}
kinds = sorted({(r["kind"].removesuffix("Weed"), int(r["wolves"])) for r in water[VERSIONS[0]]})
print("scene wolves version rounds | enemy dead, owner dead, pack dead | wolves lost, bites, blows on wolves, blows on owner, teleports")
for kind, n in kinds:
    for v in VERSIONS:
        g = [r for r in water[v] if r["kind"].removesuffix("Weed") == kind and int(r["wolves"]) == n]
        ends = [sum(r["end"] == e for r in g) for e in ("wolves", "owner", "lost")]
        print(f"{kind:9}{n} {v} {len(g):3} |", *(f"{e:3}" for e in ends), "|",
              *(f"{mean(g, k):6.2f}" for k in ("lost", "bites", "blows", "ownerBlows", "ports")))

print("\nbank shape, version, wolves' rounds | ticks until all are out, stuck ticks at the bank, teleports a round, slips")
for i, shape in enumerate(SHAPES):
    for v in VERSIONS:
        g = [r for r in water[v] if r["kind"].startswith("climb") and int(r["seed"]) % 5 == i]
        print(f"{shape:15}{v} {len(g):3} |", *(f"{mean(g, k):6.1f}" for k in ("ticks", "climb", "ports", "slips")))

print("\nfollowing the owner out, version | wolves, came out by themselves, teleports, average ticks to the bank")
for name in ("banks", "shore"):
    for v in VERSIONS:
        # The owner of the pool scene stays in the water.
        g = [r for r in rows(name, v) if r["test"] != "pool"]
        print(name, v, "|", len(g), sum(int(r["exit"]) > 0 for r in g), sum(int(r["port"]) for r in g), round(mean(g, "exit"), 1))
for test in ("lip", "high", "lateral", "crowded"):
    print(test, *(round(mean([r for r in rows("banks", v) if r["test"] == test], "exit"), 1) for v in VERSIONS))
