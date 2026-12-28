"""Export one artificial EntryProbe run and audit the lengths and distances of its events."""
import argparse
import csv
import gzip
import json
import math
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
KIT = HERE.parents[2] / "tools/duel"
CSV = HERE / "guardlab-demo.csv.gz"
DEMO = HERE / "guardlab.html"


def audit(path):
    rows = list(csv.DictReader(path.open(encoding="utf8",newline="")))
    assert all(None not in r.values() and None not in r and len(r)==96 for r in rows)
    assert all(r["actor"] in {"RED","BLUE","P"} for r in rows)
    assert all(r["event"] in {"end","mobBite","sample","damage","jump"} for r in rows)
    assert rows[-1]["event"]=="end"
    hits = [r for r in rows if r["event"]=="mobBite"]
    assert hits
    late = 0
    for hit in hits:
        gap = float(hit["targetGap"])
        pa = [float(hit[d]) for d in "xyz"]
        pb = [float(d) for d in hit["quarryPos"].split("|")]
        reach = float(hit["biteReach"])
        assert math.isclose(gap,math.dist(pa,pb)) and gap<=reach and hit["targetSight"]=="true"
        assert hit["cause"]=="HUSK" and float(hit["damage"]) > 0
        current = next((r for r in rows if r["event"]=="sample" and r["tick"]==hit["tick"]
                        and r["actor"]==hit["actor"]),None)
        if current and current["targetGap"] and float(current["targetGap"])>reach:
            late += 1
    print(f"{len(hits)} wolf hits, {late} beyond reach by the end of the tick")
    return hits


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--check",action="store_true")
    p.add_argument("--kit",type=Path,default=KIT,help="Path to GuardLab replay.py and template")
    a=p.parse_args()
    sys.path.insert(0,str(a.kit.resolve()))
    import replay
    with tempfile.TemporaryDirectory(prefix="entry-record-") as temp:
        source = Path(temp)/"round-0000000000001.csv"
        source.write_bytes(gzip.decompress(CSV.read_bytes()))
        hits = audit(source)
        view = replay.Round(source).read().payload()
        assert view["version"] == "3.82.0" and view["lab"] == "GuardLab 1.15.0"
        assert len(view["M"]) == len(view["J"]) == len(hits) and view["J"][0][1]==1
        # Start on a bite where motion in the rest of the tick takes the target beyond reach.
        tick,wolf = view["J"][3][:2]
        assert tick == 92 and wolf == 2 and view["T"][wolf][tick][57] > view["J"][3][4]
        view["trial"]={"name":"허스크 상대 · 늑대 2마리", "tick":tick, "wolf":wolf}
        payload = json.dumps(view,separators=(",",":"),allow_nan=False).replace("<",r"\u003c")
        page = replay.TEMPLATE.read_text(encoding="utf8").replace("__DATA__",payload)
    if a.check:
        assert page == DEMO.read_text(encoding="utf8")
    else:
        DEMO.write_text(page,encoding="utf8",newline="\n")


if __name__=="__main__":
    main()
