"""Both sides on guard duty, same gear, same dodge and a single exchange.

Reverse the order of two real attacks on tick one. Each side keeps its place
on the terrain. Compare pack sizes with that place, the opponent's numbers,
the build and the first swing fixed. Draw sites, not individual wolves.
"""
from collections import defaultdict
from math import dist
import json
from study import HERE, META, rows, write
from skirmish import verify, tag
from paired import bootstrap,strata
from support import PARITY

BUILDS=('base','candidate')
OBSERVED=('swing moved walk input bitten bittenHp firstBit killed won dead lost wipe survivors '
          'hitOther dogDamage rose cross anotherPlayer neither both simultaneous contact playerBites '
          'neutralized stopped duration').split()
COMPARED='killed won dead lost wipe hitOther both bitten playerBites matchedHits matchedBites'.split()

def side(r,host):
    team=r['team']
    n=team if host else r['escort']
    player=-2 if host else -1
    other=-1 if host else -2
    input_count=r['ownerInput' if host else 'enemyInput']
    walked=r['ownerWalk' if host else 'enemyWalk']
    lost=r['deaths' if host else 'escortDeaths']
    dead=r['ownerDead' if host else 'enemyDead']
    foeDead=r['enemyDead' if host else 'ownerDead']
    def mine(w):return 0<=w<team if host else w>=team
    def theirs(w):return w>=team if host else 0<=w<team
    def last(slot):
        return next((int(e['source']) for e in reversed(r['events']) if int(e['victim'])==slot),-3)
    bitten=[]
    swings=[]
    bites=[]
    teeth=[]
    hp=0
    exchange=[]
    injure=0
    for e in r['events']:
        t,w,a,d=(int(e[x]) for x in ('tick','victim','source','damage'))
        if a==player:
            assert t==1
            if w==other:swings.append(d)
            else:assert e['type']=='ENTITY_SWEEP_ATTACK'
        if mine(a) and w==other:bites.append(t);teeth.append((t,a))
        if w==player and theirs(a):bitten.append(t);hp+=d
        if mine(a) and theirs(w):exchange.append(t);injure+=d
        assert not (mine(a) and (w==player or mine(w)))
    assert len(swings)==1 and not r['barding']
    assert len(exchange)==r['guardWolfHits' if host else 'escortWolfHits']
    assert injure==r['guardWolfDmg' if host else 'escortWolfDmg']
    assert len(bites)==r['bites' if host else 'hitsPet']
    won=int(foeDead and mine(last(other)))
    killed=int(dead and theirs(last(player)))
    if host:assert won==r['cleanWin'] and killed==r['killedByPet']
    return dict(seed=r['seed'],area=r['area'],mine=n,opponent=r['escort'] if host else team,
        swing=swings[0],moved=int(input_count>0 and walked>1000),walk=walked,input=input_count,
        bitten=len(bitten),bittenHp=hp,firstBit=bitten[0]if bitten else -1,
        killed=killed,won=won,dead=dead,lost=lost,wipe=int(lost==n),survivors=n-lost,
        hitOther=len(exchange),dogDamage=injure,rose=r['rivalRose'] if not host else -1,
        cross=int(bool(exchange)),anotherPlayer=int(bool(bites and bitten)),
        neither=int(not bites and not bitten),both=r['both'],simultaneous=int(bool(bites and bitten and bites[0]==bitten[0])),
        contact=int(bool(bites)),playerBites=len(bites),neutralized=int(not dead and not bitten),
        stopped=int(not dead and not foeDead and r['tick']==640),duration=r['tick'],attacks=bites,incoming=bitten,teeth=teeth)

def coordinates(folder,group):
    start=defaultdict(dict)
    for event in rows(folder/'tracks.csv.gz'):
        if event['tick']!='1':continue
        k=tag(event)
        slot=int(event['slot'])
        assert slot not in start[k]
        start[k][slot]=tuple(int(event[s]) for s in ('x','y','z'))
    assert start.keys()==group.keys()
    for k,points in start.items():
        assert set(points)==set(range(-2,int(k[4])+int(k[5])))
    return start

def paired(x,y):
    cut=min(x['duration'],y['duration'])
    return tuple(dict(s,matchedHits=sum(t<=cut for t in s['incoming']),
                      matchedBites=sum(t<=cut for t in s['attacks']))for s in (x,y))

def read():
    dest=HERE/'parity'
    dest.mkdir(exist_ok=True)
    data={}
    reference=None
    with write(dest/'starts.csv.gz')as out:
        out.writerow(['build','first',*META,'escort','samePosition','maxDelta','different','sameSwordDamage'])
        for label in BUILDS:
            sha=json.loads((HERE/'skirmish'/label/'origin.json').read_text())['jar']
            for order in PARITY:
                folder=HERE/('meet-'+order)/label
                assert json.loads((folder/'origin.json').read_text())['jar']==sha
                info=verify(folder)
                assert len(info)==124
                positions=coordinates(folder,info)
                if reference is None:reference=positions
                assert reference.keys()==positions.keys()
                for k,r in info.items():
                    assert r['ironPair']==r['rivalGuards']==r['openingOnly']==1
                    assert r['hostOpens']==int(order=='host')
                    assert r['style']=='dry' and r['pour']==r['attempt']==r['picked']==0
                    assert r['guardLoss']==r['deaths'] and r['escortLoss']==r['escortDeaths']
                    for pos in PARITY:
                        snapshot=side(r,pos=='host')
                        a=snapshot['mine'];b=snapshot['opponent']
                        uid=(label,order,pos,*k[:2],a,b)
                        assert uid not in data
                        data[uid]=snapshot
                    lengths=[dist(pt,reference[k][idx]) for idx,pt in positions[k].items()]
                    swings=[e['damage'] for e in r['events'] if e['source']in('-1','-2') and e['victim']in('-1','-2')]
                    assert len(swings)==2 and swings[0]==swings[1] and max(lengths)==0
                    out.writerow([label,order,*k,int(max(lengths)==0),round(max(lengths),3),
                                  sum(d>0 for d in lengths),int(swings[0]==swings[1])])
    assert len(data)==2*2*2*31*4
    return data

OUTCOMES=('left','right','terrainLeft','terrainRight','mutual','time','wipeLeft','wipeRight')

def finish(a,b):
    """One result for the fight. A simultaneous final exchange has no survivor."""
    assert a['won']==b['killed']<=b['dead']
    assert b['won']==a['killed']<=a['dead']
    if a['dead'] and b['dead']:return 'mutual'
    if a['dead']:return 'right' if b['won']else'terrainLeft'
    if b['dead']:return 'left' if a['won']else'terrainRight'
    if a['wipe']:return 'wipeLeft'
    if b['wipe']:return 'wipeRight'
    assert a['stopped'] and b['stopped']
    return 'time'

EARLY=('hits','teeth','rapid','relay','anyHit')
def early(events,cut):
    """Distinct wolves and rapid changes of attacker, before the earlier finish."""
    e=[(t,w)for t,w in events if t<=cut]
    result=dict(hits=len(e),teeth=len({w for t,w in e}),rapid=0,relay=0,anyHit=int(bool(e)))
    for (t,w),(u,v)in zip(e,e[1:]):
        assert u>=t
        if u-t<=11:
            result['rapid']+=1
            result['relay']+=int(w!=v)
    return result

def verdicts(dest,data):
    # Different pack sizes place the 12 on the left. For ties it is the host.
    booked=set()
    strata_by_size=defaultdict(list)
    output=('startLeft','moved','both',*OUTCOMES,'deadLeft','deadRight','lostLeft','lostRight',
            *(k+s for s in ('Left','Right')for k in EARLY))
    with write(dest/'verdicts.csv.gz')as out:
        out.writerow(['build','first','seed','area','n','m','leftSide','tick','cut','outcome',*output])
        for v,order,pos,seed,area,n,m in sorted(data):
            if v!='base' or n<m or (n==m and pos!='host'):continue
            opp='host' if pos=='visitor'else'visitor'
            pair=[]
            for build in BUILDS:
                x=data[build,order,pos,seed,area,n,m]
                y=data[build,order,opp,seed,area,m,n]
                assert x['duration']==y['duration'] and x['both']==y['both']
                assert x['attacks']==y['incoming'] and y['attacks']==x['incoming']
                key=(build,order,seed,area,*((n,m)if pos=='host'else(m,n)))
                assert key not in booked
                booked.add(key)
                pair.append((x,y))
            cut=min(80,*[x['duration']for x,y in pair])
            measures=[]
            for build,(x,y)in zip(BUILDS,pair):
                outcome=finish(x,y)
                sample={k:int(outcome==k)for k in OUTCOMES}
                assert sum(sample.values())==1
                sample.update(startLeft=int(order==pos),moved=int(x['moved']and y['moved']),both=x['both'])
                for s,state in [('Left',x),('Right',y)]:
                    sample['lost'+s]=state['lost']
                    sample['dead'+s]=state['dead']
                    for k,val in early(state['teeth'],cut).items():sample[k+s]=val
                out.writerow([build,order,seed,area,n,m,pos,x['duration'],cut,outcome,*(sample[k]for k in output)])
                measures.append(sample)
            for part in ['all','first'if pos==order else'second']:
                strata_by_size[n,m,part].append(((seed,area),*measures))
    assert len(booked)*2==len(data)
    with write(dest/'balance.csv.gz')as out:
        out.writerow('n m leftOpens pairs sites metric base candidate up down delta lo hi'.split())
        for key,g in sorted(strata_by_size.items()):
            for result in strata(g,output[1:]):
                out.writerow([*key,*result])
                if key==(12,6,'all') and result[2]in ('left','right','hitsLeft','relayLeft','relayRight'):
                    print('mixed',*result)

def aggregate(data):
    dest=HERE/'parity'
    stages=defaultdict(list)
    probes=defaultdict(list)
    with write(dest/'both-sides.csv.gz')as out:
        out.writerow(['build','first','side','seed','area','n','m',*OBSERVED])
        for key,r in sorted(data.items()):
            v,order,pos,seed,area,n,m=key
            out.writerow([*key,*(r[x]for x in OBSERVED)])
            for p in ('all',pos):
                stages[v,p,n,m].append(r)
                if n==6:
                    larger=data[v,order,pos,seed,area,12,m]
                    probes['add',v,p,'6-12',m].append(paired(r,larger))
                if v=='base':
                    changed=data['candidate',order,pos,seed,area,n,m]
                    probes['update','both',p,n,m].append(paired(r,changed))
                if order!=pos:
                    switched=data[v,pos,pos,seed,area,n,m]
                    probes['open',v,p,n,m].append(paired(r,switched))
    with write(dest/'summary.csv.gz')as out:
        fields='won killed dead lost wipe playerBites bitten cross both moved stopped'.split()
        out.writerow(['build','side','n','m','cases',*fields])
        for key,g in sorted(stages.items()):
            record=[*key,len(g),*(sum(r[q] for r in g)for q in fields)]
            out.writerow(record)
            if key[1]=='all':print(*record)
    with write(dest/'pairs.csv.gz')as out:
        out.writerow(['variable','build','side','n','m','pairs','metric','a','b','up','down','delta','lo','hi'])
        for key,group in probes.items():
            for col,mean,lo,hi in bootstrap(group,COMPARED):
                x=sum(a[col]for a,b in group);y=sum(b[col]for a,b in group)
                up=sum(a[col]<b[col]for a,b in group)
                down=sum(a[col]>b[col]for a,b in group)
                out.writerow([*key,len(group),col,x,y,up,down,mean,lo,hi])
                if key[2]=='all' and key[0]=='add' and col in ('won','killed'):
                    print(*key,len(group),col,x,y,lo,hi)
    verdicts(dest,data)
    print('496 unique fights with both perspectives')

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Run with assertions enabled')
    aggregate(read())
