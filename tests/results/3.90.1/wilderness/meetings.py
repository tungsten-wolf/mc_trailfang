"""Compare the rival pack's duty separately from swings by the players.

One physical initiating swing in all conditions. The reply and duel
conditions add a real return swing in the same tick. The players can still
move, hold weapons and use water. Sweep damage is recorded separately. These are matched starts, not identical later actions.
"""
from argparse import ArgumentParser
from collections import Counter, defaultdict
import json
from study import HERE,META,write,rows
from skirmish import verify,tag
from paired import bootstrap
from escorts import measure

MODES={'follow':'skirmish','posts':'meet-posts','opener':'meet-opener','both':'meet-both',
       'reply':'meet-reply','duel':'meet-duel'}
DUTY=(('follow','posts'),('opener','both'),('reply','duel'))
SWINGS=(('follow','opener'),('posts','both'),('opener','reply'),('both','duel'),('reply','follow'),('duel','posts'))
LABELS=('base','candidate')
WINDOW='ownerBy biteBy lostBy petBy petActorsBy guardActorsBy pet80 guard80 rapidPairsBy changedBiterBy'.split()
FIELDS=('tick ownerDead cleanWin defended deaths wipe escortDeaths guardWolfHits escortWolfHits '
        'both hitsPet hitsPlayer killedByPet ownerHits guardPlayerHits helperHits bites friendly '
        'byPet byBlade byGround unresolved ownerMoved enemyMoved actualPour startSweep ownerAttack '
        'enemyAttack twoPlayersBit firstOwner firstEnemy firstExchange skipped').split()+WINDOW
INTERVALS='ownerDead cleanWin defended deaths lostBy wipe escortDeaths both hitsPet'.split()

def read(mode,label):
    src=HERE/MODES[mode]/label
    sha=json.loads((src/'origin.json').read_text())['jar']
    reference=json.loads((HERE/MODES['follow']/label/'origin.json').read_text())['jar']
    assert reference==sha
    data={}
    for key,v in verify(src).items():
        if v['escort']==0:continue
        assert key not in data and v['team'] in (6,12) and v['escort'] in (6,12)
        assert not v['barding'] and v['helper']==(mode not in ('opener','both'))
        assert v.get('openingOnly',0)==(mode not in ('follow','posts'))
        assert v.get('rivalGuards',0)==(mode in ('posts','both','duel'))
        assert v['deaths']==v['guardLoss'] and v['escortDeaths']==v['escortLoss']
        assert v['checked']==v['wolfTicks'] and not v['invalid']
        info=measure(v,v['tick'])
        for name in ('byPet','byBlade','byGround','unresolved'):v[name]=info[name]
        v['ownerMoved']=int(v['ownerInput']>0 and v['ownerWalk']>1000)
        v['enemyMoved']=int(v['enemyInput']>0 and v['enemyWalk']>1000)
        v['actualPour']=int(v['pour']>0)
        if v['style']=='dry':assert not v['actualPour']
        stats=Counter()
        starts=[]
        # Which actor drew real blood first? Keep ties; the clocks are server ticks.
        first={}
        for r in v['events']:
            t,a,w=(int(r[s])for s in ('tick','source','victim'))
            if t==1 and a==-1:
                if w==-2:starts.append(r)
                elif w>=0 and r['type']=='ENTITY_SWEEP_ATTACK':stats['startSweep']+=1
            if t==1 and a==-2:
                assert mode in ('reply','duel')
                if w==-1 and r['type']=='ENTITY_ATTACK':stats['reply']+=1
                else:assert w>=0 and r['type']=='ENTITY_SWEEP_ATTACK'
            if t>1 and a in (-1,-2):
                stats['ownerAttack' if a==-2 else 'enemyAttack']+=1
                assert mode in ('follow','posts'),(mode,key,r)
            if a<0:continue
            if w==-2:first.setdefault('owner',t)
            elif w==-1:first.setdefault('enemy',t)
            else:first.setdefault('exchange',t)
        assert len(starts)==1
        assert stats['reply']==(mode in ('reply','duel'))
        if v.get('rivalGuards'):
            v['allRose']=int(v['rivalRose']==v['escort'])
            v['anyRose']=int(v['rivalRose']>0)
            v['anyAim']=int(v['firstAim']>0)
            v['riseAfterBite']=int(v['anyRose'] and 'enemy' in first and v['firstRise']>=first['enemy'])
            v['aimBeforeBite']=int(v['anyAim'] and ('enemy' not in first or v['firstAim']<first['enemy']))
            v['swordBeforeRise']=int(v['anyRose'] and any(int(h['source'])==-2 and int(h['tick'])<v['firstRise']for h in v['events']))
        v['twoPlayersBit']=int('owner' in first and 'enemy' in first)
        v['skipped']=int(not first)
        for name in ('startSweep','ownerAttack','enemyAttack'):v[name]=stats[name]
        for x in ('owner','enemy','exchange'):
            v['first'+x.title()]=int(x in first and first[x]==min(first.values()))
        data[key]=v
    assert len(data)==248 and len({k[:2] for k in data})==31
    print(mode,label,' '.join(f'{f}={sum(v[f] for v in data.values())}' for f in
        ('ownerDead','cleanWin','deaths','escortDeaths','both','ownerMoved','enemyMoved','twoPlayersBit','startSweep')))
    return data

def starts(path):
    positions=defaultdict(dict)
    for r in rows(path/'tracks.csv.gz'):
        if r['tick']!='1' or r['escort']=='0':continue
        k=tag(r)
        slot=int(r['slot'])
        assert slot not in positions[k]
        positions[k][slot]=tuple(int(r[f])for f in ('x','y','z'))
    assert len(positions)==248
    for k,points in positions.items():assert set(points)==set(range(-2,int(k[4])+int(k[5])))
    return positions

def check_posts(sets,dest):
    from math import dist
    # t=1 already includes the initiating attack. Compare the recorded
    # coordinates instead of assuming every candidate stand was identical.
    with write(dest/'positions.csv.gz')as out:
        out.writerow([*META,'escort','duty','build','same','maxDelta','movedSlots'])
        ref=starts(HERE/MODES['follow']/'candidate')
        for lab,results in sets.items():
            m,l=lab
            data=ref if lab==('follow','candidate') else starts(HERE/MODES[m]/l)
            assert data.keys()==results.keys()==ref.keys()
            changed=0
            for k,slots in sorted(data.items()):
                lengths=[dist(ref[k][i],p)for i,p in slots.items()]
                out.writerow([*k,m,l,int(not any(lengths)),round(max(lengths),4),sum(x>0 for x in lengths)])
                changed+=int(any(lengths))
            print('initial coordinates differ from candidate follow',m,l,changed)
    with write(dest/'posts.csv.gz')as out:
        fields=('rivalRose escort rivalSeated escortChecks rivalOnOwner rivalElsewhere firstRise firstAim firstBite '
                'anyRose allRose anyAim riseAfterBite aimBeforeBite swordBeforeRise').split()
        out.writerow([*META,'escort','duty','build',*fields])
        for (m,l),data in sets.items():
            if m not in ('posts','both','duel'):continue
            for k,v in sorted(data.items()):out.writerow([*k,m,l,*(v[f]for f in fields)])
            print('wake',m,l,' '.join(f'{f}={sum(v[f]for v in data.values())}'for f in fields[9:]))

def window(v,until):
    out=v.copy()
    out['ownerBy']=sum(1<int(e['tick'])<=until and e['victim']=='-2' for e in v['events'])
    out['biteBy']=sum(int(e['tick'])<=until and e['victim']=='-1' and 0<=int(e['source'])<v['team'] for e in v['events'])
    out['lostBy']=sum(t<=until for t in v['lethal'])
    n=v['team']
    taken=[(int(e['tick']),int(e['source']))for e in v['events']if e['victim']=='-2'
           and int(e['source'])>=n and int(e['tick'])<=until]
    sent=[(int(e['tick']),int(e['source']))for e in v['events']if e['victim']=='-1'
          and 0<=int(e['source'])<n and int(e['tick'])<=until]
    assert len(taken)<=out['ownerBy'] and len(sent)==out['biteBy']
    out['petBy']=len(taken)
    out['petActorsBy']=len({i for t,i in taken})
    out['guardActorsBy']=len({i for t,i in sent})
    out['pet80']=sum(t<=80 for t,i in taken)
    out['guard80']=sum(t<=80 for t,i in sent)
    out['rapidPairsBy']=sum(t-u<=11 for (u,a),(t,b) in zip(taken,taken[1:]))
    out['changedBiterBy']=sum(a!=b for (u,a),(t,b) in zip(taken,taken[1:]))
    return out

def collect(labels,modes):
    dest=HERE/'meetings'
    dest.mkdir(exist_ok=True)
    sets={(m,l):read(m,l) for m in modes for l in labels}
    check_posts(sets,dest)
    ref=set(next(iter(sets.values())))
    assert all(set(group)==ref for group in sets.values())
    with write(dest/'rounds.csv.gz')as out:
        take=FIELDS[:-len(WINDOW)]
        out.writerow([*META,'escort','duty','build',*take])
        for (m,l),runs in sets.items():
            for k,v in sorted(runs.items()):out.writerow([*k,m,l,*(v[f]for f in take)])
    plan=[]
    if len(labels)==2:plan.extend(((m,'base'),(m,'candidate')) for m in modes)
    for l in labels:
        plan.extend(((a,l),(b,l))for a,b in DUTY+SWINGS if a in modes and b in modes)
    with write(dest/'contrasts.csv.gz')as tab:
        tab.writerow(['modeA','buildA','modeB','buildB','style','team','escort','n','field','a','b','up','down','delta','lo','hi'])
        for start,end in plan:
            groups=defaultdict(list)
            for k in sorted(ref):
                x,y=sets[start][k],sets[end][k]
                cut=min(x['tick'],y['tick'])
                one=window(x,cut),window(y,cut)
                for kind in (('any','any','any'),(k[3],'any','any'),('any',k[4],k[5]),k[3:]):groups[kind].append(one)
            for cell,group in groups.items():
                # 31 sites per contrast. Draw sites with replacement and retain
                # all team sizes and all water conditions at each sampled site.
                ci={f:[d,lo,hi]for f,d,lo,hi in bootstrap(group,INTERVALS)} if cell==('any','any','any')else {}
                for f in FIELDS:
                    first=sum(a[f]for a,b in group)
                    second=sum(b[f]for a,b in group)
                    up=sum(a[f]<b[f]for a,b in group)
                    down=sum(a[f]>b[f]for a,b in group)
                    tab.writerow([*start,*end,*cell,len(group),f,first,second,up,down,*ci.get(f,[round((second-first)/len(group),5),'',''])])
                    if cell==('any','any','any') and f in ('ownerDead','deaths','lostBy','cleanWin','both','escortDeaths'):
                        print(*start,*end,f,first,second,up,down,*ci[f])

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--check',choices=MODES)
    p.add_argument('--label',choices=LABELS)
    args=p.parse_args()
    if args.check:
        for l in ([args.label] if args.label else LABELS):read(args.check,l)
    elif args.label:p.error('--label needs --check')
    else:collect(LABELS,list(MODES))
