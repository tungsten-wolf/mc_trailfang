"""Count paired changes on the same floor, opponent, pack size and initial target.

A first lava observation is counted once per actor. A hit, an overlap and a
knockback can coincide. Contact is not sufficient evidence of a cause.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
from pathlib import Path
import json

from verify import HERE,FIELD,KEY,OTHER,read,sheet
from splashes import examine,group

COLUMNS=('hit ownerHits ownerByMob ownerDead ownerLava kill mobLava mobHits byMob '
         'wolves deaths wipe lostOne wolfLava wetPack contactDeath direct air distant none '
         'noHitOverlap noHitMob noHitOwner ports moving walkMm checks ownerAttack ownerContact ownerBurn ownerOther '
         'firstContact anyContact onlyContact damageMilli').split()

def pack(folder,runner):
    examine(folder,runner)
    data={}
    potential=set()
    for r in read(folder,'matches'):
        k=group(r)
        assert k not in data
        v=Counter({s:int(q)for s,q in r.items()if s not in KEY})
        v.update(hit=int(v['ownerHits']>0),wolves=v['n'],lostOne=int(v['deaths']>0),
                 wipe=int(v['deaths']==v['n']),wetPack=int(v['wolfLava']>0),
                 moving=int(v['walkMm']>0))
        data[k]=v
    # A player can take several 1-HP block contacts in one encounter.
    # Distinguish actual incoming attacks from repeated environmental damage.
    first={}
    for r in read(folder,'events'):
        cause=r['type']
        if int(r['who'])!=-2 or cause in OTHER or float(r['d1'])<=0:continue
        k=group(r)
        v=data[k]
        field={'CONTACT':'ownerContact','LAVA':'ownerBurn',
               'ENTITY_ATTACK':'ownerAttack'}.get(cause,'ownerOther')
        v[field]+=1
        v['damageMilli']+=round(1000*float(r['d1']))
        t=int(r['tick'])
        if k not in first or t<first[k][0]:first[k]=(t,field)
    for k,v in data.items():
        assert v['ownerHits']==v['ownerContact']+v['ownerBurn']+v['ownerAttack']+v['ownerOther']
        v['firstContact']=int(k in first and first[k][1]=='ownerContact')
        v['anyContact']=int(v['ownerContact']>0)
        v['onlyContact']=int(0<v['ownerContact']==v['ownerHits'])
    for r in read(folder/'splashes','summary'):
        k=group(r)
        idx=int(r['slot'])
        assert k in data and (k,idx)not in potential
        potential.add((k,idx))
        if idx==-2:continue
        v=data[k]
        m=r['mix']
        assert m in ('direct','air','distant','none') and 0<=idx<v['n']
        v[m]+=1
        v['contactDeath']+=int(r['death'])>0
        if m=='none':
            assert not int(r['hit'])
            v['noHitOverlap']+=bool(int(r['teammate']))
            v['noHitMob']+=bool(int(r['touch']))
            v['noHitOwner']+=bool(int(r['ownerOverlap']))
    for k,v in data.items():
        assert v['direct']+v['air']+v['distant']+v['none']==v['wolfLava']
        assert v['contactDeath']<=min(v['wolfLava'],v['deaths'])
    return data

def groups(key,n):
    batch,scene,run=key
    _,floor,mob,target=scene.split('_')
    yield 'all'
    yield 'set/'+batch
    yield 'size/'+str(n)
    yield 'initial/'+target
    yield 'mob/'+mob
    yield 'ground/'+floor
    yield 'case/'+scene
    yield 'mob-size/'+mob+'/'+str(n)
    yield 'scene/'+batch+'/'+scene

def compare(a,b,base):
    assert a.keys()==b.keys()and len(a)==1320
    sections=defaultdict(list)
    with sheet(base/'contrasts.csv.gz',KEY+['n','build',*COLUMNS])as out:
        for k in sorted(a):
            pair=a[k],b[k]
            n=pair[0]['n']
            assert n==pair[1]['n']
            for side,d in zip(('base','candidate'),pair):
                out.writerow([*k,n,side,*(d[f]for f in COLUMNS)])
            for g in groups(k,n):sections[g].append(pair)
    with sheet(base/'changes.csv.gz','subset pairs metric base candidate up down equal'.split())as out:
        for tag,pairs in sorted(sections.items()):
            for f in COLUMNS:
                x=sum(r[f]for r,s in pairs)
                y=sum(s[f]for r,s in pairs)
                up=sum(s[f]>r[f]for r,s in pairs)
                down=sum(s[f]<r[f]for r,s in pairs)
                out.writerow([tag,len(pairs),f,x,y,up,down,len(pairs)-up-down])
                if tag=='all'and f in ('ownerDead','ownerHits','ownerAttack','ownerContact','ownerBurn','deaths','kill','wolfLava','none','noHitOverlap','moving'):
                    print(tag,f,x,y,'up',up,'down',down)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Leave assertions on')
    p=ArgumentParser(description=__doc__)
    p.add_argument('--root',type=Path,default=HERE,help='Folder containing base and candidate')
    p.add_argument('--runner',type=Path,default=FIELD/'packs.py')
    a=p.parse_args()
    versions=[a.root/'base',a.root/'candidate']
    info=[json.loads((f/'origin.json').read_text(encoding='ascii'))for f in versions]
    assert info[0]['sites']==info[1]['sites'] and info[0]['jar']!=info[1]['jar']
    compare(*(pack(folder,a.runner)for folder in versions),a.root)
