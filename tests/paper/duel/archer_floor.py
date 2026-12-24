"""Preserve the original height threshold and count actual lower-floor landings."""
import argparse
import csv
from pathlib import Path

SCENES = "archer,archer4,archerslow,archerslow4,archermid,archermid4"
COLUMNS = "scene falls arrows bites firstAfterTurn ports".split()


def export(source, dest):
    with (source/"results.csv").open(encoding="ascii",newline="") as f:
        results = list(csv.DictReader(f))
    output = []
    floor, samples = set(), set()
    with (source/"server.log").open(encoding="utf8",errors="replace") as f:
        for line in f:
            if "DUELCHECK trace " in line:
                scene,t,i,x,y,z,flag,*_ = line.split("DUELCHECK trace ",1)[1].split()
                if scene!=results[len(output)]["scene"] or scene not in SCENES.split(","):
                    raise ValueError("Unexpected scene")
                if int(t)%2 or (int(t),int(i)) in samples:
                    raise ValueError("Duplicate or irregular sample")
                samples.add((int(t),int(i)))
                # The bottom step is at 96. The base of the course is at 95.
                if float(y)<=95.001 and flag.endswith("G"):
                    floor.add(int(i))
            if "DUELCHECK result " in line:
                row=results[len(output)]
                wolves=4 if row["scene"].endswith("4") else 1
                if samples!={(t,i) for t in range(0,311,2) for i in range(wolves)}:
                    raise ValueError("Incomplete positions")
                if not 0<=len(floor)<=int(row["falls"])<=wolves:
                    raise ValueError("Inconsistent landing count")
                data={k:(row[k] if k=="scene" else int(row[k])) for k in COLUMNS}
                output.append(dict(data,bottom=len(floor)))
                samples.clear()
                floor.clear()
    if samples or len(output)!=len(results) or not output:
        raise ValueError("Missing episode")
    with dest.open("x",encoding="ascii",newline="") as f:
        writer=csv.DictWriter(f,fieldnames=COLUMNS+["bottom"],lineterminator="\n")
        writer.writeheader()
        writer.writerows(output)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder",type=Path)
    parser.add_argument("csv",type=Path)
    args=parser.parse_args()
    export(args.folder,args.csv)
