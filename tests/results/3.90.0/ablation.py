"""Compare CombatScenarioTest --dump directories with both release digests."""
import argparse
from collections import Counter
import csv
from hashlib import sha256
from pathlib import Path

HERE = Path(__file__).resolve().parent


def reference(path):
    return {int(i):key for i,key in (line.split() for line in path.read_text(encoding="utf8").splitlines())}


def inspect(directory, index):
    trace = (directory / f"{index}.txt").read_bytes()
    tally = Counter()
    for line in trace.decode().splitlines():
        _,actor,action,*args = line.split()
        if action=="hits":
            for k in ("owner","wolf"):
                if args[0].startswith(k):
                    tally[k]+=1
            if actor.startswith("wolf") and args[0].startswith("creeper"):
                tally["creeper"]+=1
        if action=="setVelocity" and actor.startswith("wolf"):
            tally["impulses"]+=1
    return sha256(trace).hexdigest()[:16],tally


def samples(args):
    before,after = reference(args.old),reference(args.new)
    if set(before)!=set(range(120)) or before.keys()!=after.keys():
        raise ValueError("Expected all 120 scenarios")
    for i in sorted(before):
        off,left,right,full = [inspect(p,i) for p in (args.off,args.leaps,args.creepers,args.full)]
        if before[i]!=off[0] or after[i]!=full[0]:
            raise ValueError(f"Wrong trace for scenario {i}")
        changes = [name for name,part in (("leap",left),("creeper",right)) if part[0]!=before[i]]
        row = dict(seed=i,previous=before[i],off=off[0],leapOnly=left[0],creeperOnly=right[0],current=full[0],
                   changed=int(before[i]!=after[i]),isolated="+".join(changes))
        for key in ("owner","wolf","creeper","impulses"):
            row[key+"Before"]=off[1][key]
            row[key+"After"]=full[1][key]
        yield row


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("old",type=Path,help="Prior combat-golden.txt")
    for k in ("off","leaps","creepers","full"):
        p.add_argument(k,type=Path,help="Directory of simulation dumps")
    p.add_argument("--new",type=Path,default=HERE.parents[2]/"src/test/resources/combat-golden.txt")
    p.add_argument("--out",type=Path,default=HERE/"ablation.csv")
    args=p.parse_args()
    rows=list(samples(args))
    with args.out.open("w",encoding="utf8",newline="") as f:
        writer=csv.DictWriter(f,fieldnames=rows[0],lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    print(Counter(r["isolated"] for r in rows))
    for key in ("owner","wolf","creeper","impulses"):
        pairs=[(r[key+"Before"],r[key+"After"]) for r in rows]
        print(key,sum(a for a,b in pairs),sum(b for a,b in pairs),"up",sum(a<b for a,b in pairs),"down",sum(a>b for a,b in pairs))


if __name__=="__main__":
    main()
