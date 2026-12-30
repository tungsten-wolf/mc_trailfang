"""Symmetric iron swords with real PvP damage, turns and hits on the first body.
Pair each fight once, keeping the host on the same side. A 12v6 outcome
is not counted again as 6v12. The iron control stops swinging at tick 1.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
import json
from study import HERE, META, rows,write
from support import SPAR,IRON
from skirmish import tag,inputs,verify
from parity import coordinates
from paired import strata

BUILDS=('base','candidate')
PLAYERS=(-2,-1)
TOOLS='tries ready holds episodes retry retryHit swing hit human dogs heldMax missed ends turn26'.split()
COMMON=('ownerDead enemyDead left right mutual terrain time outPack wipe deaths escortDeaths '
        'both bites hitsPet crossed mobile ownersEngaged guardsEngaged enemyEngaged '
        'ownerByPet foeByPet ownerBySword foeBySword').split()

def decision_stream(r,log):
    # A row is present for both actors from t=2 until a terminal observation.
    # A player killed during the inter-tick mob phase has no final decision.
    k=r['team']
    actors={}
    table={i:Counter() for i in PLAYERS}
    assert r['hostOpens']in (0,1)
    top=k+r['escort']
    def friend(v,w):return 0<=w<k if v==-2 else k<=w<top
    direct={}
    for e in r['events']:
        t,v,w=[int(e[x])for x in ('tick','source','victim')]
        if t<=1 or v not in PLAYERS or e['type']!='ENTITY_ATTACK':continue
        assert (t,v)not in direct
        assert not friend(v,w)
        direct[t,v]=w
    assert len(log)%2==0 and r['tick']-2<=len(log)//2<=r['tick']-1
    for index,entry in enumerate(log):
        t,v,lead,target,turn,charge,front=[int(entry[x])for x in ('tick','actor','lead','target','turn','charge','front')]
        name=entry['decision']
        assert v in PLAYERS and 2<=t<=r['tick'] and index//2+2==t
        assert lead==1-index%2
        assert (v==-2)==((bool(r['hostOpens'])==(t%2==0))==bool(lead))
        assert -3<=target<top and target!=v and not friend(v,target) and -3<=front<top
        assert 0<=turn<=26000 and 0<=charge<=1000
        before=actors.get((t-1,v))
        assert (t,v)not in actors and (t==2 or before is not None)
        if (t-2)%4!=0:assert target==before[1],(t,v,target,before)
        a=table[v]
        a['tries']+=1
        a['turn26']+=turn==26000
        assert name in ('WAIT','FAR','MISS','HOLD','ATTACK','END')
        hit=direct.pop((t,v),None)
        if hit is not None:assert name=='ATTACK' and hit==front
        held=0
        if name=='WAIT':assert charge<=960
        elif name=='END':
            assert not lead and t==r['tick']
            a['ends']+=1
        else:
            assert charge>=960
            a['ready']+=1
            if name=='HOLD':
                assert front>=0 and friend(v,front) and target!=-3
                a['holds']+=1
                held=(before[2]if before else 0)+1
                a['episodes']+=held==1
                a['heldMax']=max(held,a['heldMax'])
            elif name=='ATTACK':
                assert front>=-2 and front!=v and not friend(v,front) and target!=-3
                a['swing']+=1
                a['hit']+=hit is not None
                a['human']+=front<0
                a['dogs']+=front>=0
                if before and before[2]>0:
                    a['retry']+=1
                    a['retryHit']+=hit is not None
            else:a['missed']+=1
        actors[t,v]=(name,target,held)
    assert not direct
    for a in table.values():
        assert a['ready']==a['missed']+a['holds']+a['swing']
        assert a['retryHit']<=a['retry']<=a['episodes']<=a['holds']
    assert table[-2]['human']+1==r['helperStrikes']
    assert table[-2]['dogs']==r['petStrikes']
    assert table[-2]['holds']==r['blockedByPack']+r['petBlocks']
    assert table[-1]['holds']==r['blocked']
    return table

def totals(r,table):
    n,m=r['team'],r['escort']
    assert r['ironPair'] and not r['pour'] and not r['barding']
    assert r['guardLoss']==r['deaths'] and r['escortLoss']==r['escortDeaths']
    x={k:r[k] for k in 'ownerDead enemyDead deaths escortDeaths both hitsPet bites'.split()}
    last={}
    start=[]
    for e in r['events']:
        t,v,w,d=[int(e[f])for f in ('tick','source','victim','damage')]
        if t==1 and v in PLAYERS and w in PLAYERS:start.append((v,d))
        if w in PLAYERS:last[w]=v
    assert len(start)==2 and start[0][1]==start[1][1] and start[0][1]>0
    assert start[0][0]==(-2 if r['hostOpens']else -1)
    assert start[0][0]!=start[1][0]
    a,b=r['ownerDead'],r['enemyDead']
    x.update(ownerByPet=int(a and last[-2]>=n),foeByPet=int(b and 0<=last[-1]<n),
             ownerBySword=int(a and last[-2]==-1),foeBySword=int(b and last[-1]==-2),
             mutual=int(a and b),wipe=int(n==x['deaths']),outPack=int(m==x['escortDeaths']),
             crossed=int(bool(r['guardWolfHits']or r['escortWolfHits'])),
             mobile=int(min(r['ownerInput'],r['enemyInput'])>0 and min(r['ownerWalk'],r['enemyWalk'])>1000))
    x['left']=int(not a and (x['foeByPet'] or x['foeBySword']))
    x['right']=int(not b and (x['ownerByPet'] or x['ownerBySword']))
    x['terrain']=int(a!=b and not (x['left'] or x['right']))
    x['time']=int(not (a or b or x['wipe'] or x['outPack']))
    if x['time']:assert r['tick']==640
    if table:
        for v,side in [(-2,'host'),(-1,'other')]:
            for s in TOOLS:x[side+'_'+s]=table[v][s]
    x['guardsEngaged']=int(bool(table and table[-2]['swing']))
    x['enemyEngaged']=int(bool(table and table[-1]['swing']))
    x['ownersEngaged']=x['guardsEngaged']*x['enemyEngaged']
    return x

def load(mode,build):
    folder=HERE/('meet-'+mode)/build
    jar=json.loads((folder/'origin.json').read_text())['jar']
    assert jar==json.loads((HERE/'skirmish'/build/'origin.json').read_text())['jar']
    matches=verify(folder)
    assert len(matches)==124
    logs=defaultdict(list)
    if mode in SPAR:
        for e in inputs(folder,'spar'):logs[tag(e)].append(e)
        assert logs.keys()==matches.keys()
    data={}
    for k,r in matches.items():
        assert r['openingOnly']==(mode not in SPAR)
        assert r['rivalGuards']==('walk'not in mode)
        assert r['hostOpens']==mode.endswith('host')
        audit=decision_stream(r,logs[k]) if mode in SPAR else None
        data[k]=totals(r,audit)
    return data,coordinates(folder,matches)

def summarize(pilot):
    modes=['spar-'+pilot] if pilot else list(SPAR)
    assert all(m in SPAR for m in modes)
    anchor=None
    all_records={}
    tools=[s+'_'+k for s in ['host','other']for k in TOOLS]
    fields=COMMON+tools
    for mode in modes:
        for v in BUILDS:
            for name in (mode,mode.removeprefix('spar-')):
                records,starts=load(name,v)
                if anchor is None:anchor=starts
                assert starts==anchor
                all_records[v,name]=records
    result=HERE/'sparring'
    result.mkdir(exist_ok=True)
    groups=defaultdict(list)
    suffix='-'+pilot if pilot else ''
    with write(result/('matches'+suffix+'.csv.gz'))as out:
        out.writerow(['build','mode',*META,'escort',*fields])
        for (v,name),records in sorted(all_records.items()):
            for k,x in sorted(records.items()):
                out.writerow([v,name,*k,*(x.get(s,0)for s in fields)])
                if name not in modes:continue
                duty='walk' if 'walk'in name else 'posts'
                first=name.rsplit('-',1)[1]
                def group(source,label,a,b):
                    for scope in ['all',k[4]+'v'+k[5],'first-'+first]:
                        groups[source,label,scope].append((k[:2],a,b))
                if v=='candidate':
                    group('update',duty,all_records['base',name][k],x)
                group('fight',v+'-'+duty,all_records[v,name.removeprefix('spar-')][k],x)
                if not pilot and duty=='posts':
                    group('post',v,all_records[v,'spar-walk-'+first][k],x)
    with write(result/('totals'+suffix+'.csv.gz'))as out:
        out.writerow('effect condition scope pairs sites metric a b up down delta lo hi'.split())
        for key,items in sorted(groups.items()):
            for row in strata(items,COMMON if key[0]=='fight'else fields):
                out.writerow([*key,*row])
                if key[2]=='all' and row[2]in ('ownerDead','left','deaths','escortDeaths','ownersEngaged'):
                    print(*key,*row)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('--pilot',choices=IRON)
    summarize(parser.parse_args().pilot)
