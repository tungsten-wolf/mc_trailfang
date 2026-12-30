"""Compare the wet and hot-floor fixtures at a common observation cutoff.

Use actual damage and alive-AI observation counts. This matters because a
successful early round may end hundreds of ticks before its counterpart.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
from itertools import combinations
from audit import HERE,RUNNER,audit,key,read
from freeze import writer
from pathlib import Path

SHARED='ownerKill touchedOwner ownerAfter deaths lostBy wipe cleanWin bitesAll byBite byOwner ports afterDeath'.split()
FLOOD=('t inFight wet wetSlow outreach stalledWet cutOff invulnerable readyContact unused spare '
       'hits sweep peakSweep splashHits stuckHit swordLoss sweepLoss loss biteLoss pours pickups '
       'fellBack regained escaped afterSwap hidden stillHidden neutralHit rearmed').split()
EMBER='foeCross crossings reached paid loss playerHeat hurtPets multiple visits four foeDead ownerDead'.split()

def endings(row,events):
    """A terminal wound has no later damage to the same animal.

    Damage is rounded. A living animal may have taken 40 cumulative damage,
    so do not assign deaths solely by threshold. A player hit occurs before
    the census. System damage can fall on either side. Only accept a unique
    multiset of ticks agreeing with the server's count.
    """
    n,d=row['team'],row['deaths']
    records=defaultdict(list)
    for hit in events:
        if hit[1]>=0:records[hit[1]].append(hit)
    viable={j:v[-1]for j,v in records.items()if sum(h[3]for h in v)+len(v)*.001>=40}
    valid=set()
    for slots in combinations(viable,d):
        if row['water']:
            end=row['t']-int(row['result']!='LIMIT')
            minimum=(n-d)*end+sum(viable[j][0]-1 for j in slots)
            later=sum(viable[j][2]!=-1 for j in slots)
            if not minimum<=row['inFight']<=minimum+later:continue
        valid.add(tuple(sorted(viable[j][0]for j in slots)))
    assert len(valid)==1,(key(row),viable,d,valid)
    return next(iter(valid))

def data(folder,runner):
    trials=audit(folder,runner)
    collected=defaultdict(list)
    for e in read(folder/'events.csv.gz'):
        if e['type']!='HIT':continue
        collected[key(e)].append((*(int(e[k])for k in ('tick','victim','attacker')),float(e['damage'])))
    for k,r in trials.items():
        r['hitsLog']=collected[k]
        r['last']=endings(r,r['hitsLog'])
        if r['water']:
            r['fellBack']=int(r['fled']>=0)
            r['regained']=int(r['reengage']>=0)
            assert 0<=r['unused']<=r['readyContact']
            assert not r['regained'] or r['fellBack']
            r['until']=r['t']
        else:
            r['until']=260 if r['plan']=='ONCE'else 920
            r['reached']=int(r['arrivedPets']>0)
        # Report the event horizon: the last hit may precede the census
        # which notices a kill. All cooldown and mortality events are real.
        for t in (r['endOwner'],r['endFoe']):
            if t>=0:r['until']=min(r['until'],t)
        if r['wipe']:r['until']=min(r['until'],max(r['last']))
    print(folder,len(trials),sum(r['deaths']for r in trials.values()),'deaths verified')
    return trials

def combine(left,right,cut):
    g=defaultdict(list)
    assert left.keys()==right.keys()
    for k in sorted(left):
        x,y=left[k],right[k]
        t=min(x['until'],y['until'])
        for a in (x,y):
            a['lostBy']=sum(w<=t for w in a['last'])
            a['byBite']=sum(z<=t and w==-1 and b>=0 for z,w,b,d in a['hitsLog'])
            a['byOwner']=sum(1<z<=t and w==-2 and (a['water'] or b==-1) for z,w,b,d in a['hitsLog'])
            assert a['lostBy']<=a['deaths'] and a['byBite']<=a['bitesAll'] and a['byOwner']<=a['ownerAfter']
        cut.writerow([*k,t,*(r[f]for r in (x,y)for f in ('until',*SHARED))])
        family=k[0][0]
        n=x['team']
        if x['water']:
            label='wet' if x['wetTest'] else x['policy'].lower()
            specific=x['style']
        else:label=x['bootsMode'];specific=x['plan']
        assert (x['duty'],x['water'],n)==(y['duty'],y['water'],y['team'])
        for size in (n,0):
            for level,arm in (('all','all'),('tactic',specific),('input',label),('batch',k[0])):
                g[family,x['duty'],size,level,arm].append((x,y))
    return g

def report(folder,a,b):
    with writer(folder/'cut.csv.gz',['batch','scene','run','cut',*[s+'_'+f for s in ('base','candidate') for f in ('until',*SHARED)]])as w:
        groups=combine(a,b,w)
    with writer(folder/'summaries.csv.gz','series duty team level condition n metric base candidate up down'.split())as out:
        for k,pairs in sorted(groups.items()):
            water=pairs[0][0]['water']
            for f in [*SHARED,*(FLOOD if water else EMBER)]:
                l,r=[round(sum(z[i][f]for z in pairs),3)for i in (0,1)]
                up=sum(x[f]<y[f]for x,y in pairs)
                down=sum(x[f]>y[f]for x,y in pairs)
                out.writerow([*k,len(pairs),f,l,r,up,down])
                if k[2]==0 and k[3]=='all'and f in ('ownerKill','deaths','lostBy','cleanWin','wipe','paid','stalledWet'):
                    print(*k[:2],len(pairs),f,l,r,up,down)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--runner',type=Path,default=RUNNER)
    p.add_argument('--label',choices=['base','candidate'])
    p.add_argument('--sample',choices=['main','fresh'])
    a=p.parse_args()
    for sample in ([a.sample]if a.sample else ['main','fresh']):
        root=HERE if sample=='main'else HERE/'fresh'
        names=[a.label] if a.label else ['base','candidate']
        matrices=[data(root/l,a.runner)for l in names]
        assert len(matrices[0])==(3456 if sample=='main'else 840)
        if len(names)==2:report(root,*matrices)
