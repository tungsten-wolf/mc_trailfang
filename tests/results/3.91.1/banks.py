"""Compare the walk up from the first dry shelf to a supported higher bank.

Use the exact 3.91.0 surveyed routes. Check every owner tick, every sampled
surface block and the entire lifetime of every slot before pairing results.
"""
from __future__ import annotations

import argparse
from collections import Counter, defaultdict
import json
import math
from pathlib import Path
import statistics
import sys

HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[2]
sys.path.insert(0,str(HERE.parent/'3.91.0'))
import crowding
import elevation
import motion
import natural
from verify import sha

PREVIOUS='3.91.0'
VERSION='3.91.1'
REFERENCE=natural.DATA
DATA=HERE/'natural'
SEEDS=natural.SEEDS


def frozen(root,seed,version,src=None,rate=70,capture_motion=False):
    layout=natural.routes(root,seed)
    meta,raw=natural.payload(root,seed,version,src,rate)
    records,starts,surface=natural.check(layout,raw,True)
    if capture_motion:
        assert src is not None
        motion.record(root/version/str(seed),src,records,version)
    motion.attach(root,seed,version,records)
    return meta,records,starts,surface


def capture(root,src,seed,reference=REFERENCE):
    root.mkdir(parents=True,exist_ok=True)
    dst=root/f'{seed}.csv'
    original=reference/dst.name
    if not dst.exists():dst.write_bytes(original.read_bytes())
    assert sha(dst)==sha(original)
    frozen(root,seed,VERSION,src,capture_motion=True)


def observations(root,seed,reference=REFERENCE):
    assert natural.routes(root,seed)==natural.routes(reference,seed)
    versions=[frozen(path,seed,v) for path,v in ((reference,PREVIOUS),(root,VERSION))]
    a,b=versions
    for field in ('layout','waves','settle','rate','seed'):
        assert a[0][field]==b[0][field],(seed,field)
    assert a[1].keys()==b[1].keys() and a[3]==b[3],(seed,'terrain changed')
    shifts=[math.dist(a[2][k],b[2][k])/1000 for k in a[2]]
    return versions,shifts


def features(records):
    teams=crowding.position(records)
    groups=defaultdict(dict)
    for key,r in records.items():
        elev=elevation.station(r)
        item=groups[key[:2]][key[-1]]=dict(r,**elev)
        item.update(one=int(bool(r['safe'] and elev['near1'])),
                    two=int(bool(r['safe'] and elev['near2'])),
                    high=int(bool(r['settled'] and abs(elev['lastY'])<=2000)),
                    grounded=r['settled'],paused=int(bool(motion.longest(r))))
    return groups,teams


def paired(root=DATA,seeds=SEEDS,reference=REFERENCE,trace=False):
    # Release each map and the individual tracks once its results
    # have been checked. Keep whole packs together for comparisons.
    sets={}
    cells=0
    delta=[]
    for seed in seeds:
        runs,shifts=observations(root,seed,reference)
        cells+=len(runs[0][3])
        delta.extend(shifts)
        logs=[features(result[1]) for result in runs]
        for name,n in logs[0][0]:
            teams=[]
            for groups,counts in logs:
                rows=groups[name,n]
                if not trace:
                    for r in rows.values():
                        del r['motion'],r['line']
                teams.append((rows,counts[name,n]))
            sets[seed,name,n]=teams
        del runs,logs
    stats=dict(surface=cells,frames=len(delta)*natural.SPAN*2,
               n=len(delta),firstDelta=sum(v>0 for v in delta),maxDelta=max(delta))
    assert sum(k[-1] for k in sets)==stats['n']
    return sets,stats


def summarize(sets):
    fields=('safe one two high grounded out endWet backed again hurtByFall drop injured dead warped hopping loop paused').split()
    totals=[Counter(),Counter()]
    samples=defaultdict(list)
    transitions=defaultdict(Counter)
    size=sum(k[-1]for k in sets)
    for (_,_,n),packs in sets.items():
        members=[m for m,c in packs]
        assert set(members[0])==set(members[1])==set(range(n))
        for i,(rows,close) in enumerate(packs):
            for f in ('held20','held80','end','closeEnd','tight','tail','dry'):
                totals[i]['crowd_'+f]+=close[f]
            for r in rows.values():
                for f in fields+['wet']:totals[i][f]+=r[f]
        for slot in range(n):
            a,b=[t[slot]for t in members]
            for f in fields:
                key='up' if b[f]>a[f] else 'down' if b[f]<a[f] else 'same'
                transitions[f][key]+=1
            for f,g in [('safe','goal'),('one','near1'),('two','near2'),('out','exit')]:
                if a[f]and b[f]:samples[g].append([a[g],b[g]])
    stats={f:[v[f] for v in totals] for f in totals[0]}
    for f in fields:
        q=transitions[f]
        assert q.total()==size
        if f!='again':assert q['up']-q['down']==stats[f][1]-stats[f][0]
    shared={f:[len(pairs),*[round(statistics.mean(g),3) for g in zip(*pairs)]]
            for f,pairs in samples.items()}
    return dict(n=size,packs=len(sets),values=stats,paired=dict(transitions),times=shared)


def report(sets,details):
    summary={}
    for kind in ('bank','ridge'):
        for n in (0,*natural.SIZES):
            sub={k:v for k,v in sets.items() if k[1].endswith(kind) and (not n or k[2]==n)}
            if not sub:continue
            stats=summary[kind+str(n)]=summarize(sub)
            print(kind,n,stats['n'],*[f'{k}={a}>{b}' for k,(a,b) in stats['values'].items() if a or b])
            if not n:
                print(kind,'paired clocks',stats['times'])
                print(kind,'changes',*(f"{k}={c['up']}+ {c['down']}-" for k,c in stats['paired'].items() if c['up']+c['down']))
    if details:
        for key,teams in sorted(sets.items()):
            stats=summarize({key:teams})
            meaningful='two safe hurtByFall warped hopping backed'.split()
            if any(stats['paired'][f]['same']!=key[-1] for f in meaningful):
                print(*key,*[f'{f}={stats["values"][f]}'for f in meaningful])
    return summary


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions on')
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--seed',nargs='+',type=int,choices=SEEDS,default=SEEDS)
    parser.add_argument('--capture',type=Path,help='Path to a completed field directory, for one seed')
    parser.add_argument('--data',type=Path,default=DATA)
    parser.add_argument('--reference',type=Path,default=REFERENCE)
    parser.add_argument('--summary',type=Path)
    parser.add_argument('--detail',action='store_true')
    o=parser.parse_args()
    if len(set(o.seed))!=len(o.seed):parser.error('One instance per seed')
    if o.capture:
        if len(o.seed)!=1:parser.error('Choose one --seed for capture')
        capture(o.data,o.capture,o.seed[0],o.reference)
    records,stats=paired(o.data,o.seed,o.reference)
    print('Matched positions',stats)
    summary=report(records,o.detail)
    if o.summary:
        o.summary.write_text(json.dumps(dict(stats=stats,groups=summary),sort_keys=True,indent=2)+'\n',encoding='ascii')
