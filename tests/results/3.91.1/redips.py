"""Separate a return to water from a persistent failure to get out.

Read the paired landscape audit. A second splash before eight consecutive
dry, supported frames is a new contact but not a new excursion. Proximity
of another wolf and navigation flags are observations, not causes.
"""
from __future__ import annotations
from argparse import ArgumentParser
from collections import Counter
from pathlib import Path
import math

import banks


def entries(rows,slot):
    r=rows[slot]
    line=r['line']
    if not r['again']:return []
    assert r['exit']
    at=None
    total=Counter()
    last=None
    dry=0
    events=[]
    for i in range(r['exit']-1,r['bodyChecks']):
        frame=line[i]
        if frame[8] and not frame[7]:
            last=i
        if frame[7] and not line[i-1][7]:
            if at is None:
                assert last is not None and i>=r['exit']+7
                gaps=[math.dist(line[t][1:4],s['line'][t][1:4])
                      for q,s in rows.items() if q!=slot
                      for t in range(max(0,i-6),i) if t<s['bodyChecks']]
                flags=r['motion'][last]
                mode='unknown'
                if flags:
                    follow,rest,path,plan=flags
                    mode=plan if plan!='NONE' else 'path' if path else 'follow' if follow else 'rest' if rest else 'none'
                at=i
                dry=0
                total.update(excursions=1,near=int(min(gaps,default=math.inf)<600))
                total['from_'+mode]+=1
            total['contacts']+=1
        if at is None:continue
        total['wet']+=frame[7]
        if frame[9]>line[at-1][9]:total['ported']=1
        if frame[10]>line[at-1][10]:total['hurt']=1
        supported=not frame[7] and frame[8]
        dry=dry+1 if supported else 0
        if dry==8 or i==r['bodyChecks']-1:
            elapsed=i-7-at if dry==8 else i-at+1
            total.update(ticks=elapsed,unresolved=int(dry!=8),long=int(elapsed>=40))
            events.append((at+1,total))
            at=None
            total=Counter()
    assert sum(e['contacts']for _,e in events)==r['again']
    assert sum(e['wet']for _,e in events)==sum(l[7]for l in line[r['exit']+7:r['bodyChecks']])
    return events



def preflight(rows,slot):
    """A dry grounded paw followed by water before eight steady steps."""
    r=rows[slot]
    line=r['line']
    total=Counter()
    # Crossing the wet-air boundary during a stroke is not a dry landing.
    last=None
    seen=False
    for i,f in enumerate(line[:r['exit']-1 if r['exit'] else r['bodyChecks']]):
        if not f[7]:
            if seen and f[8]:last=i
            continue
        seen=True
        if last is None:continue
        gap=min((math.dist(line[j][1:4],mate['line'][j][1:4])
                 for q,mate in rows.items() if q!=slot
                 for j in range(max(0,last-3),min(last+4,i,mate['bodyChecks']))),default=math.inf)
        total['earlyNear']+=gap<600
        total['earlySteps']+=1
        total['earlyReturn']=1
        total['earlyDrop']+=max(v[-1]for v in line[last:i+1])>3000
        last=None
    return total


def run(root,seeds,reference,detail=False):
    counters={k:Counter()for k in (banks.PREVIOUS,banks.VERSION)}
    for seed in seeds:
        pairs,_=banks.paired(root,[seed],reference,trace=True)
        for (_,name,n),sides in sorted(pairs.items()):
            if not name.endswith('_bank'):continue
            for v,(rows,_) in zip(counters,sides,strict=True):
                c=counters[v]
                c['wolves']+=n
                for i,r in rows.items():
                    c.update(preflight(rows,i))
                    c['returned']+=r['backed']
                    c['wetTotal']+=r['wet']
                    c['endedInWater']+=r['endWet']
                    for t,e in entries(rows,i):
                        c.update(e)
                        if detail:print(seed,name,n,i,v,t,dict(e))
        del pairs
    for v,c in counters.items():
        assert c['wet']<=c['wetTotal']
        assert c['returned']<=c['excursions']<=c['contacts']
        assert sum(c[k]for k in c if k.startswith('from_'))==c['excursions']
        print(v,*[k+'='+str(c[k]) for k in sorted(c)])


if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--reference',type=Path,default=banks.REFERENCE)
    p.add_argument('--data',type=Path,default=banks.DATA)
    p.add_argument('--seed',nargs='+',type=int,choices=banks.SEEDS,default=banks.SEEDS)
    p.add_argument('--detail',action='store_true')
    args=p.parse_args()
    if not __debug__ or len(set(args.seed))!=len(args.seed):p.error('Keep checks enabled and select unique seeds')
    run(args.data,args.seed,args.reference,args.detail)
