"""Sensitivity of field results to distance and the end of observation.

The primary six-block criterion remains in natural.py. Ignore comparisons
near the threshold to the milliblock rounding precision of the position log.
"""
from __future__ import annotations

from argparse import ArgumentParser
from collections import Counter
from math import dist
from pathlib import Path
from statistics import mean

import natural


def measure(row):
    line=row['line']
    steps=[(t,dist((x,y,z),(px,py,pz)),ground and not wet) for
           t,x,y,z,px,py,pz,wet,ground,*_ in line]
    grounded=[(d,t) for t,d,g in steps if g and t>=row['arrivalTick']]
    nearest,when=min(grounded,default=(float('inf'),0))
    if abs(nearest-6000)>2:assert (nearest<6000)==bool(row['goal'])
    warp=next((r[0] for r in line if r[9]),0)
    clear=not (row['port'] or row['dead'] or row['fall'])
    early=any(g and d<5998 and row['arrivalTick']-20<=t<row['arrivalTick'] for t,d,g in steps)
    assert not warp or row['port']
    return Counter(near5=clear and nearest<4998,near6=row['safe'],near7=clear and nearest<6998,
                   near8=clear and nearest<7998,unclear8=clear and abs(nearest-8000)<=2,
                   earlyMiss=not row['goal'] and early,latePort=bool(warp and 0<row['goal']<warp),
                   endNear=bool(row['safe'] and row['endGap']<5998 and row['dry']>=1),
                   missing=not row['goal'],beyond=bool(row['endGap']>8002),
                   dist=nearest,closest=when,warp=warp)


def analyze(table,details=False):
    for kind in ('bank','ridge'):
        group={k:(a,b) for k,(a,b,_,meta) in table.items() if meta[0]==kind}
        for n in (0,*natural.SIZES):
            selection={k:r for k,r in group.items() if not n or k[2]==n}
            stats=[Counter(),Counter()]
            gained=lost=stopped=border=failed=0
            reached=[[],[]]
            for k,(a,b) in selection.items():
                da,db=map(measure,(a,b))
                for j,r in enumerate((da,db)):
                    stats[j].update(r)
                if a['safe'] and b['safe']:
                    for j,r in enumerate((a,b)):
                        reached[j].append(r['goal']-r['arrivalTick'])
                gained+=int(not a['safe'] and b['safe'])
                lost+=int(a['safe'] and not b['safe'])
                if not b['safe']:
                    failed+=1
                    border+=db['near8']
                    stopped+=db['earlyMiss']
                    if not n and details:
                        print('  check',k,'new',a['safe'],'min',round(db['dist'],1),'when',db['closest'],
                              'end',b['endGap'],'owner',b['arrivalTick'],'goal',b['goal'],'warp',db['warp'])
            print(kind,n or 'all',len(selection),'+',gained,'-',lost,'failed',failed,
                  'in8',border,'early',stopped,'paired',len(reached[0]),
                  'arrival after owner',*[round(mean(x),1) if x else None for x in reached])
            print(' ', *[f'{k}={stats[0][k]}>{stats[1][k]}'for k in
                         'near5 near6 near7 near8 unclear8 earlyMiss latePort endNear missing beyond'.split()])


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('--data',type=Path,default=natural.DATA)
    p.add_argument('--details',action='store_true')
    args=p.parse_args()
    analyze(natural.both(args.data,keep=True),args.details)
