"""How opposing guard packs become involved in the moving PvP test.

First targeting, first unsit and first damage are separately observed.
Only the manipulated conditions support a direct comparison of openers.
Selecting on an observed counter selects for contact after treatment.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
import json
from math import dist
from study import HERE,META,rows,write
from skirmish import tag,verify
from paired import strata
from parity import coordinates
from meetings import window

BASES=('base','candidate')
MODES=('posts','both','duel','engage')
OBS=('tick ownerDead enemyDead cleanWin deaths escortDeaths both guardWolfHits escortWolfHits '
     'ownerHits hitsPet bites struck aimed anyRose allRose early hitClose selfBlocked attempts earlyGuard '
     'nearCount beforeHit beforeUs ownersOnly survived responseEnd').split()

def inspect(r,mode):
    assert r['rivalGuards']and not r['barding']and r['openingOnly']==(mode in ('both','duel'))
    assert r['helper']==(mode!='both') and r['deaths']==r['guardLoss'] and r['escortDeaths']==r['escortLoss']
    p=[];seen=Counter()
    for e in r['events']:
        a,v,t=[int(e[s])for s in ('source','victim','tick')]
        if a==-2 and v==-1:
            assert e['type']=='ENTITY_ATTACK'
            p.append(t)
        if t==1 and a in (-2,-1)and v in (-2,-1):seen[a]+=1
    assert seen[-1]==1 and seen[-2]==(mode in ('duel','engage'))
    assert len(p)==r['helperHits']<=r['helperStrikes']
    if mode in ('duel','both'):assert len(p)==(mode=='duel')
    if mode=='posts':assert not p or p[0]>=9
    if mode in ('duel','engage'):assert p[0]==1
    aim=r['firstAim']
    # A first swing at the terminal tick has no comparable next observation.
    hit=p[0] if p else -1
    followed=int(hit>0 and hit<r['tick'])
    r.update(struck=int(hit>0),firstReturn=hit,aimed=int(aim>0),anyRose=int(r['rivalRose']>0),
             allRose=int(r['rivalRose']==r['escort']),early=int(0<aim<=80),
             delay=aim-hit if aim>0 and hit>0 else -1,followed=followed,
             responseEnd=int(hit>0 and not followed),hitClose=int(r['helperHits']and hit<=80),
             selfBlocked=int(r['blockedByPack']>0),attempts=r['helperStrikes'],survived=int(not r['ownerDead']),
             ownersOnly=int(r['ownerDead']and not r['enemyDead']),beforeHit=0,beforeUs=0,nearCount=0)
    limit=min(80,r['tick'])
    r['earlyGuard']=sum(int(e['tick'])<=limit and 0<=int(e['source'])<r['team'] and e['victim']=='-1'
                        for e in r['events'])
    for e in r['events']:
        if hit!=-1 and int(e['tick'])>=hit:continue
        if 0<=int(e['source'])<r['team'] and e['victim']=='-1':r['beforeHit']+=1
        if int(e['source'])>=r['team']and e['victim']=='-2':r['beforeUs']+=1
    return r

def read(mode,version):
    folder=HERE/('meet-'+mode)/version
    assert json.loads((folder/'origin.json').read_text())['jar']==json.loads((HERE/'skirmish'/version/'origin.json').read_text())['jar']
    data={k:inspect(r,mode)for k,r in verify(folder).items()}
    assert len(data)==248
    # Approximate, sampled distance. Do not infer a legal swing from it.
    last={}
    for frame in rows(folder/'tracks.csv.gz'):
        slot=int(frame['slot']);t=int(frame['tick'])
        if slot>=0 or t<9:continue
        k=tag(frame)
        r=data[k]
        if r['struck'] and t>=r['firstReturn']:continue
        key=(k,t)
        point=tuple(int(frame[s])for s in ('x','y','z'))
        if key in last:
            prev,loc=last.pop(key)
            assert prev!=slot
            if dist(loc,point)<=3200:r['nearCount']+=1
        else:last[key]=(slot,point)
    return data,coordinates(folder,data)

def summarize(partial):
    modes=MODES[:-1]if partial else MODES
    shelf=HERE/'initiations'
    shelf.mkdir(exist_ok=True)
    sets={};anchor=None
    full=[]
    for mode in modes:
        for build in BASES:
            data,start=read(mode,build)
            if anchor is None:anchor=start
            assert start.keys()==anchor.keys()
            for k,r in data.items():
                assert start[k]==anchor[k],k
                full.append([mode,build,*k,*(r[f]for f in ('firstAim','firstRise','firstReturn','delay','followed',*OBS))])
            sets[mode,build]=data
            print(mode,build,'struck aim',Counter((r['struck'],r['aimed'])for r in data.values()),
                  'next',sum(r['delay']==1 for r in data.values()),'late',sum(r['responseEnd']for r in data.values()))
    with write(shelf/'outcomes.csv.gz')as out:
        out.writerow(['mode','version',*META,'escort','firstAim','firstRise','firstReturn','delay','followed',*OBS])
        out.writerows(full)
    with write(shelf/'acquired.csv.gz')as out:
        out.writerow(['mode','baseAim','newAim','n','metric','base','candidate','up','down'])
        for mode in modes:
            a,b=[sets[mode,label]for label in BASES]
            for left in (0,1):
                for right in (0,1):
                    keys=[k for k in a if a[k]['aimed']==left and b[k]['aimed']==right]
                    for f in OBS:
                        x,y=([s[k][f]for k in keys]for s in (a,b))
                        out.writerow([mode,left,right,len(keys),f,sum(x),sum(y),sum(u<v for u,v in zip(x,y)),sum(u>v for u,v in zip(x,y))])
    comparisons=[((kind,'base'),(kind,'candidate'))for kind in modes]
    for label in BASES:
        for start,end in [('both','duel'),('posts','engage'),('duel','engage')]:
            if end in modes:comparisons.append(((start,label),(end,label)))
    with write(shelf/'effects.csv.gz')as out:
        out.writerow('modeA buildA modeB buildB ratio pairs sites field a b up down delta lo hi'.split())
        for start,end in comparisons:
            groups=defaultdict(list)
            for k,x in sets[start].items():
                y=sets[end][k]
                by=min(x['tick'],y['tick'])
                pair=(k[:2],window(x,by),window(y,by))
                for label in ['all',k[-2]+'v'+k[-1]]:groups[label].append(pair)
            for size,g in sorted(groups.items()):
                for record in strata(g,['ownerDead','cleanWin','deaths','lostBy','escortDeaths','both',
                                        'aimed','struck','petBy','biteBy','pet80','guard80','rapidPairsBy','changedBiterBy']):
                    out.writerow([*start,*end,size,*record])
                    if size=='all'and record[2]in ('ownerDead','cleanWin'):print(*start,*end,*record)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('--first',action='store_true',help='initial three completed modes')
    summarize(p.parse_args().first)
