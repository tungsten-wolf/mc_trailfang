"""Rebuild every result table and optionally the offline viewer and adverse-case index."""
import argparse
from pathlib import Path

import audit
import crossings
import distance
import neutral
import owner_results
import stride
import variants
import verify
import viewer

HERE = Path(__file__).resolve().parent


def check(folder, html=None, csv=None):
    verify.check(folder)
    crossings.check(folder)
    owner_results.check(folder / "evasion")
    assert variants.load(folder, "evasion")
    assert variants.load(folder, "evasion", live=True)
    neutral.check(folder / "neutral")
    distance.check(folder / "distance")
    assert variants.load(folder, "distance")
    for name, flags in (("stride", stride.CLOSE), ("stride_field", stride.FIELD),
                        ("formation", stride.FORMATION), ("passing", stride.PASSING),
                        ("descent", stride.DESCENT), ("recharge", stride.RECHARGE)):
        print(name, flush=True)
        stride.check(folder / name, flags)
        if name in variants.SAMPLES:
            assert variants.load(folder, name)
    audit.export(folder, csv)
    if html:
        viewer.build(folder, html)
    print("All comparison tables, recorded commands and hashes checked.")


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", default=HERE, type=Path)
    parser.add_argument("--html", type=Path)
    parser.add_argument("--csv", type=Path, help="Write outside the archive directory")
    args = parser.parse_args()
    if args.csv and args.csv.resolve().is_relative_to(args.data.resolve()):
        parser.error("Use a CSV output path outside the archive directory.")
    check(args.data, args.html, args.csv)
