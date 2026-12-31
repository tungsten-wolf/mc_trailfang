"""Summaries behind docs/RELEASE-3.94.0.md. Water with and without weeds in it counts together."""
import csv
import gzip
import statistics
from pathlib import Path

HERE = Path(__file__).parent
VERSIONS = ("3.91.2", "3.92.0", "3.94.0")


def rows(name):
    with gzip.open(HERE / f"{name}.csv.gz", "rt", encoding="utf8") as f:
        return list(csv.DictReader(f))


def line(label, g):
    ends = [sum(r["end"] == e for r in g) for e in ("wolves", "owner", "lost")]
    print(f"{label:22} {len(g):3} |", *(f"{e:3}" for e in ends), "|",
          *(f"{statistics.mean(float(r[k]) for r in g):6.2f}" for k in ("lost", "bites", "blows", "ownerBlows", "climb", "ports")))


water = {v: rows(f"water-{v}") for v in VERSIONS}
print("scene wolves version rounds | enemy dead, owner dead, pack dead | wolves lost, bites, blows on wolves, blows on owner, stuck ticks at the bank, teleports")
for kind, n in sorted({(r["kind"].removesuffix("Weed"), r["wolves"]) for r in water[VERSIONS[0]]}):
    for v in VERSIONS:
        line(f"{kind}{n} {v}", [r for r in water[v] if r["kind"].removesuffix("Weed") == kind and r["wolves"] == n])

print("\nwolf armor without (Mail) and with Depth Strider III (Fins), 3.94.0")
fins = rows("fins-3.94.0")
for kind in ("chase", "escort"):
    for n in ("2", "3"):
        for suit in ("Mail", "Fins"):
            line(f"{kind}{n} {suit}", [r for r in fins if r["kind"] == kind + suit and r["wolves"] == n])
for suit in ("Mail", "Fins"):
    line(suit, [r for r in fins if r["kind"].endswith(suit)])
