"""Verify the physical PvP samples and list matched outcomes. Uses the Python standard library."""
from collections import Counter, defaultdict
from pathlib import Path
import argparse
import csv
import json
import math
import runpy
from freeze import HERE, read, digest, RUNNER

TEXT = set('batch scene terrain style policy gear course plan bootsMode duty result'.split())


def number(s):
    return None if s=='' else float(s) if '.' in s else int(s)


def key(row):
    return row['batch'],row['scene'],int(row['run'])


def near(a,b,at):
    if not math.isclose(a,b,abs_tol=.08):
        raise ValueError((at,a,b))


def audit(folder,runner=RUNNER,jar=None):
    source=json.loads((folder/'origin.json').read_text(encoding='ascii'))
    if jar:assert digest(jar)==source['jar']
    sizes=source['sizes']
    assert source['count']>0 and sizes and set(sizes)<={1,3,6,12}
    plans=dict(runpy.run_path(str(runner))['plans'](sizes))
    expected=set()
    for g,meta in source['batches'].items():
        assert meta['scenes']==plans[g] and len(meta['csv'])==64
        expected.update((g,s,t) for s in plans[g] for t in range(source['offset'],source['offset']+source['count']))
    joined={}
    for mode in ('flood','ember'):
        path=folder/(mode+'.csv.gz')
        if not path.exists():continue
        for item in read(path):
            k=key(item)
            assert k in expected and k not in joined,k
            row={name:(s if name in TEXT else number(s)) for name,s in item.items()}
            water=mode=='flood'
            assert row['scene'].startswith('FLOOD_' if water else 'EMBER_')
            n=row['team']
            if water:
                assert int(k[1].split('_')[4])==n and row['duty']!='FOLLOW'
                assert row['stalledWet']<=row['stalled']<=row['outreach']<=row['inFight']
                assert row['stalledWet']<=row['wetSlow']<=row['wet']<=row['inFight']
                assert row['splashHits']<=row['hits']+row['sweep']
                assert row['neutralHit']==0 and 0<=row['escaped']<=n and row['distinct']<=n
                assert 0<=row['ownerFullHit']<=row['hurtOwner']
                assert row['result']==('OWNER' if row['ownerKill'] else 'FOE' if row['foeKill'] else 'PACK' if row['deaths']==n else 'LIMIT')
                assert row['ownerKill']==(row['endOwnerHp']==0) and row['foeKill']==(row['endFoeHp']==0)
                # Health is rounded to three decimals. The server's death flag
                # is authoritative even for a surviving fraction of 1/1000 HP.
                assert row['endPackHp']>=0 and (row['deaths']<n or row['endPackHp']==0)
                assert 0<row['t']<=(540 if row['duty']=='GUARD' else 960)
                if row['policy'] in ('DRY','FEINT'):
                    assert row['pours']==0 and row['pickups']==0
                assert row['fled']<0 or row['duty'] in ('WILD','NEAR')
                row['wolfHitsTotal']=row['hits']+row['sweep']
                row['ownerAfter']=row['hurtOwner']
            else:
                assert row['duty']==('GUARD' if k[1].split('_')[3].endswith('G') else 'FOLLOW')
                assert n==int(k[1].split('_')[3].rstrip('G'))
                assert row['four']<=row['multiple']<=row['hurtPets']<=n and row['visits']<=n
                assert row['arrivedPets']<=n
                row.update(deaths=row['lostPets'],ownerKill=row['ownerDead'],foeKill=row['foeDead'],
                           bitesAll=row['teamBites'],ownerAfter=row['afterFirst'],biteLoss=row['bitten'])
            assert n in (1,3,6,12) and 0<=row['deaths']<=n
            assert row['ownerKill']==(row['endOwner']>=0),k
            assert row['foeKill']==(row['endFoe']>=0),k
            assert row['cleanWin']==(row['foeKill'] and not row['ownerKill'])
            row['wipe']=int(row['deaths']==n)
            row['touchedOwner']=int(row['ownerAfter']>0)
            row['wetTest']=int(water and row['policy'] not in ('DRY','FEINT'))
            row['water']=water
            joined[k]=row
    assert set(joined)==expected
    counts=defaultdict(Counter)
    distinct=defaultdict(set)
    for hit in read(folder/'events.csv.gz'):
        k=key(hit)
        r=joined[k]
        c=counts[k]
        t=int(hit['tick'])
        if hit['type']!='HIT':
            assert r['water'] and hit['type'] in ('POUR','FILL')
            c['pours' if hit['type']=='POUR' else 'pickups']+=1
            continue
        d=float(hit['damage'])
        v,a=int(hit['victim']),int(hit['attacker'])
        assert d>0 and max(v,a)<r['team'] and min(v,a)>=-3
        if v in (-1,-2):
            side='owner' if v==-2 else 'foe'
            c[side]=max(c[side],t)
        if v==-2 and t>1 and (r['water'] or a==-1):
            c['ownerAfter']+=1
            c['lossOwner']+=d
        if v==-1 and a>=0:
            c['bitesAll']+=1
            c['biteLoss']+=d
            distinct[k].add(a)
            if r['endOwner']>=0 and t>r['endOwner']:c['afterDeath']+=1
        if r['water']:
            if v>=0:
                c['loss']+=d
                if a==-1:
                    if hit['wet']=='1':
                        c['lossWet']+=d
                        c['splashHits']+=1
                    swept=hit['kind']=='ENTITY_SWEEP_ATTACK'
                    c['sweep' if swept else 'hits']+=1
                    c['sweepLoss' if swept else 'swordLoss']+=d
        elif hit['kind']=='hot_floor':
            if v>=0:
                c['paid']+=1
                c['loss']+=d
            elif v==-1:c['playerHeat']+=1
    for k,r in joined.items():
        c=counts[k]
        if r['endOwner']>=0:assert r['endOwner']==c['owner'],k
        if r['endFoe']>=0:assert r['endFoe']==c['foe'],k
        if r['water']:
            assert r['distinct']==len(distinct[k])
            extra='lossOwner lossWet hits sweep splashHits sweepLoss swordLoss pours pickups'
        else:extra='paid playerHeat'
        for col in ('loss bitesAll biteLoss afterDeath ownerAfter '+extra).split():
            near(c[col],r[col],(k,col))
    seen=set()
    prev=None
    for q in read(folder/'samples.csv.gz'):
        k=key(q)
        r=joined[k]
        slot,t=int(q['slot']),int(q['tick'])
        assert -2<=slot<r['team'] and k[2]==source['offset']
        assert t==1 or t==2 or t%4==0
        if k!=prev:
            assert k not in seen
            seen.add(k)
            prev=k
            last=0
        assert last<=t
        last=t
    assert seen=={k for k in joined if k[2]==source['offset']}
    print(folder.name,len(joined),'trials',len(seen),'replays',source['jar'][:12])
    return joined


def total(rows,columns):
    return [sum(r[k]for r in rows)for k in columns.split()]


def compare(a,b):
    if a.keys()!=b.keys():raise ValueError('Cannot compare different runs')
    for k in a:
        assert (a[k]['team'],a[k]['duty'])==(b[k]['team'],b[k]['duty'])
    return [(a[k],b[k])for k in sorted(a)]


def report(pairs,verbose=False):
    groups=defaultdict(list)
    for x,y in pairs:
        group=x['batch']
        if verbose:name=group+' '+x['scene']
        elif x['water']:name=(x['duty'] if group[0]=='w' else group[0])+' '+('wet' if x['wetTest'] else 'dry')
        else:name='magma '+x['duty']
        groups[name,x['team']].append((x,y))
    columns='deaths wipe ownerKill touchedOwner cleanWin bitesAll'
    print('batch,team,trials',columns)
    for (name,n),rows in sorted(groups.items()):
        before,after=zip(*rows)
        print(name,n,len(rows),*['%d->%d'%p for p in zip(total(before,columns),total(after,columns))])


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directories',nargs='*',type=Path)
    parser.add_argument('--runner',type=Path,default=RUNNER)
    parser.add_argument('--verbose',action='store_true')
    args=parser.parse_args()
    data=[audit(folder,args.runner) for folder in args.directories or [HERE/'base',HERE/'candidate']]
    if len(data)==2:report(compare(*data),args.verbose)
