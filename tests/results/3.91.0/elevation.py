"""Distance alone cannot distinguish the foot of a bank from its crest."""
from __future__ import annotations

import argparse
from collections import Counter
import math
from pathlib import Path
import statistics
import natural
import revisit
from verify import HERE, BEFORE, AFTER


def station(row):
    track=row['line'][row['arrivalTick']-1:]
    def valid(p):
        return p[8] and not p[7] and math.dist(p[1:4],p[4:7])<6000
    close=[p for p in track if valid(p) or p[0]==row['goal']]
    diffs=[abs(p[2]-p[5]) for p in close]
    first=[next((p[0] for p,d in zip(close,diffs) if d<=bound),0)
           for bound in (1000,2000)]
    return dict(near1=first[0],near2=first[1],bestY=min(diffs,default=None),
                lastY=track[-1][5]-track[-1][2])


def totals(table):
    result=Counter(n=len(table))
    for row in table.values():
        part=station(row)
        result['out']+=row['out']
        result['endWet']+=row['endWet']
        result['reentry']+=row['backed']
        result['injured']+=row['injured']
        result['warped']+=row['warped']
        result['loop']+=row['loop']
        if row['safe']:
            result['safe']+=1
            result['one']+=bool(part['near1'])
            result['two']+=bool(part['near2'])
            result['lowEnd']+=part['lastY']>2000
            result['low3']+=part['bestY']>=3000
    result['meanWet']=round(statistics.mean(r['wet'] for r in table.values()),2)
    return result


def summarize(tables,tag,detail=False):
    a,b=tables
    assert a.keys()==b.keys()
    values=[totals(t) for t in (a,b)]
    for field in ('one','two'):
        assert all(q[field]<=q['safe'] for q in values)
    print(tag,len(a),*(f'{k}={values[0][k]}>{values[1][k]}' for k in
        'safe one two low3 lowEnd out reentry endWet warped injured loop meanWet'.split()))
    if not detail:return
    by=Counter()
    for key in a:
        pair=[]
        for log in tables:
            row=log[key]
            level=station(row)
            pair.append(int(bool(row['safe'] and level['near2'])))
        by[tuple(key[:-2])]+=pair[1]-pair[0]
    print('  two, slots by area',*[f'{s}={n:+d}'for s,n in sorted(by.items())if n])


def main(root,detail):
    base=natural.both(root/'natural',keep=True)
    for kind in ('bank','ridge'):
        tables=[{k:r[i]for k,r in base.items()if k[1].endswith(kind)}for i in (0,1)]
        summarize(tables,kind,detail)
        for n in natural.SIZES:
            summarize([{k:r for k,r in a.items()if k[2]==n}for a in tables],kind+' '+str(n))
    del base,tables
    for label,plan in revisit.PLANS.items():
        logs=[revisit.inspect(root/'revisit'/label,plan,v) for v in (BEFORE,AFTER)]
        assert logs[0][1]==logs[1][1]
        summarize([t for t,_ in logs],label,detail)


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--data',type=Path,default=HERE)
    parser.add_argument('--details',action='store_true')
    args=parser.parse_args()
    main(args.data,args.details)
