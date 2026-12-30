"""Measure a guard reaching its assigned post and sitting back down after a swim."""
from __future__ import annotations

import argparse
from collections import Counter
import math
from pathlib import Path
from statistics import mean
from verify import HERE, BEFORE, AFTER, capture, info, key, read, unique, audit_tracks

NAMES = 'lip high lateral crowded rim shelves under low mouth alcove quay jetty posts eddy against skew'.split()
DEFAULT = HERE / 'guards'
FIELDS = ('reachedOnFoot returnedOnFoot settledAtHome arrived vacated warped landed dead hurts '
          'reentered hopping occupied far seatedAway').split()


def summarize(rows):
    rows = list(rows)
    return dict(n=len(rows), wet=round(mean(r['wetTicks'] for r in rows), 2),
                **{f:sum(r[f] for r in rows) for f in FIELDS})


def observed(data, version, sample=None):
    marker = info(data, version, 'post')
    metadata = unique(read(data, version, 'post'), key)
    identities = {(s,r,i) for r in range(marker['first'],marker['first']+marker['runs'])
                  for s in NAMES for i in range((1,3,6,12)[r%4])}
    assert metadata.keys() == identities
    results, finish = {}, {}

    def check(k, row, trace):
        test, rep, i = k
        obs = {f:int(v) for f,v in row.items() if f!='test'}
        n = obs['n']
        assert n == (1,3,6,12)[rep%4] and obs['wetStart']>0
        height = 71000 if test in ('lip','high','lateral','crowded') else 70000
        home = [obs['home'+a] for a in 'XYZ']
        assert home == [4500+1000*(i//3),height,500+(0,1000,-1000)[i%3]]
        definite,possible = [],[]
        seated = ports = fall = 0
        for t,point in enumerate(trace,1):
            owner = [int(point['p'+a]) for a in 'xyz']
            feet = [int(point[a]) for a in 'xyz']
            assert owner == [14500,height,500], (k,t,owner)
            gap = math.dist(feet,home)
            if t==1:
                start=feet
                assert point['sitting']=='0' and feet[0]<=510
            assert point['sitting'] in ('0','1')
            seated = int(point['sitting'])
            assert int(point['port'])>=ports and int(point['fall'])>=fall
            if t>1 and ports==int(point['port']):assert math.dist(last,feet)<3000,(k,t,feet,last)
            last=feet
            ports,fall=int(point['port']),int(point['fall'])
            if seated and point['land']=='1' and point['wet']=='0':
                # Neighbours can push a seated wolf away. Independently
                # bound the Java threshold with milliblock rounding.
                if gap < 849:definite.append(t)
                if gap <= 851:possible.append(t)
        assert len(definite)<=obs['ordered']<=len(possible)
        assert bool(obs['returned']) == bool(obs['ordered'])
        if obs['returned']:assert obs['returned'] in possible and (not definite or obs['returned']<=definite[0])
        assert obs['seated']==seated and abs(obs['homeGap']-gap)<2
        assert seated in (0,1) and obs['dead']==0
        home_ok=int(seated and obs['homeGap']<=850 and trace[-1]['wet']=='0' and trace[-1]['land']=='1')
        arrived=int(bool(obs['returned']))
        obs.update(start=start, arrived=arrived, seated=seated, vacated=int(arrived and not home_ok),
                   reachedOnFoot=int(arrived and not ports and not fall and not obs['over']),
                   returnedOnFoot=int(home_ok and arrived and not ports and not fall and not obs['over']),
                   settledAtHome=home_ok,warped=int(ports>0),landed=int(bool(obs['exit']) and not ports),
                   hurts=int(fall>0), reentered=int(obs['again']>0), hopping=int(obs['still']>=3))
        results[k]=obs
        finish[k]=feet
        if sample:sample(k,obs,trace)

    frames = audit_tracks(data,version,'post',metadata,check)
    assert frames==260*len(identities) and results.keys()==identities
    # A push can leave a wolf sitting outside its goal radius while another
    # occupies its former spot. This reports proximity, not the cause of motion.
    for (s,r,i),obs in results.items():
        home = [obs['home'+a] for a in 'XYZ']
        nearby = any(j!=i and math.dist(finish[s,r,j],home)<=750 for j in range(obs['n']))
        obs.update(occupied=int(obs['vacated'] and nearby),
                   far=int(obs['vacated'] and obs['homeGap']>1500),
                   seatedAway=int(obs['vacated'] and obs['seated']))
    return marker,results


def compare(data=DEFAULT):
    (a,x),(b,y) = [observed(data,v) for v in (BEFORE, AFTER)]
    assert all(a[f]==b[f] for f in ('first','rate','runs'))
    assert x.keys()==y.keys()
    return x,y


def stats(data=DEFAULT, pair=None):
    a,b=compare(data) if pair is None else pair
    result={}
    for k in ('all',1,3,6,12,*NAMES):
        group = [i for i,r in a.items() if k=='all' or r['n']==k or i[0]==k]
        if not group:continue
        res = [summarize(s[i] for i in group) for s in (a,b)]
        diff = Counter(b[i]['returnedOnFoot']-a[i]['returnedOnFoot'] for i in group)
        ok = [i for i in group if a[i]['returnedOnFoot'] and b[i]['returnedOnFoot']]
        result[str(k)] = dict(rows=res, gain=diff[1], lost=diff[-1], shared=len(ok),
            times=[round(mean(s[i]['returned'] for i in ok),2) for s in (a,b)] if ok else [],
            shift=round(max(math.dist(a[i]['start'],b[i]['start']) for i in group)/1000,4))
    return result


if __name__ == '__main__':
    if not __debug__: raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--capture',type=Path)
    p.add_argument('--data',type=Path,default=DEFAULT)
    p.add_argument('--version',choices=(BEFORE, AFTER))
    p.add_argument('--count',default=4,type=int)
    p.add_argument('--rate',default=88,type=int)
    args=p.parse_args()
    if args.capture:
        if not args.version:p.error('use --version with --capture')
        capture(args.capture,args.data,args.version,['post'],args.rate,args.count,0)
        marker,observations=observed(args.data,args.version)
        print(args.version,summarize(observations.values()))
    else:
        for group,r in stats(args.data).items():
            a,b=r['rows']
            print(group,a['n'],' '.join(f'{k}={a[k]}>{b[k]}'for k in ('wet',*FIELDS)),
                  'gains',r['gain'],'loss',r['lost'],'n',r['shared'],'return',r['times'],'shift',r['shift'])
