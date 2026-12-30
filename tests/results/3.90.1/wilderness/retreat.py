"""Locate casualties in time relative to first retreat and reacquisition.

A time boundary refers to the first observed state of any member. A member
can be killed at the decision boundary or at another post. Do not interpret
the intervals as the individual action of a wolf.
"""
from argparse import ArgumentParser
from collections import defaultdict,Counter
from math import dist
from study import HERE, META, rows, write
from absent import audit, tag

FIELDS=('deaths cleanWin wipe unobserved lostInWin lostWithoutWin never waited250 fled late retreatBeforeLoss '
        'returnSeen struckAgain before same during after without neverWin beforeFirst first80 first160 '
        'incoming afterBite fromPet fromBlade seenLast dogHits guardPlayerHits escortWolfHits guardWolfHits '
        'bites biters ticks firstGuard firstLoss firstHide firstBack observedDeath lifeKnown finalBlade finalPet '
        'finalOther hiddenLast isolatedLast lastReach lossBeforeBite hotLoss wetDeath wetHidden dryHidden healthyFoe frozenHidden').split()
PHASES=('first','fresh','limited')

def analyze(root,suite,scatter,keep=None):
    lab={k:r for k,r in audit(root,suite,keep).items()if r['feral']==1}
    kills=defaultdict(dict)
    terminal=defaultdict(dict)
    file=root/'lifecycle.csv.gz'
    if file.exists():
        for e in rows(file):
            k=tag(e)
            if k not in lab or e['event']!='DIED' or int(e['slot'])>=lab[k]['team']:continue
            t,i=int(e['tick']),int(e['slot'])
            assert i not in kills[k]
            kills[k][i]=t
    by=defaultdict(list)
    for e in rows(root/'hits.csv.gz'):
        k=tag(e)
        if k not in lab:continue
        t,v,a,h=[int(e[f])for f in ('tick','victim','source','damage')]
        if 0<=v<lab[k]['team']:
            terminal[k][v]=(t,a)
            by[k].append((t,v,a,h))
    logged={(k,v)for k in kills for v in kills[k]}
    # Older runs have the exact multiset of fatal ticks but no lifecycle log.
    # Resolve an identity only if every remaining possible victim for that tick
    # is required. Each identified death still needs a terminal damage event.
    for k,r in lab.items():
        missing=Counter(r['lethal'])
        totals=Counter()
        for t,v,a,h in by[k]:totals[v]+=h+1
        for v in kills[k]:
            t=terminal[k][v][0]
            assert missing[t]>0
            missing[t]-=1
        for t,count in missing.items():
            if not count:continue
            possible=[v for v,(end,_)in terminal[k].items()if end==t and totals[v]>=40000 and v not in kills[k] and v not in r.get('lastKnown',{})]
            assert len(possible)>=count,(k,t,possible,count)
            if len(possible)==count:
                for v in possible:kills[k][v]=t
    # Retain one compact snapshot per observed fatal hit, strictly earlier.
    strokes=defaultdict(Counter)
    swimmers=defaultdict(set)
    last=defaultdict(dict)
    before=defaultdict(set)
    for k,r in lab.items():
        for v,t in kills[k].items():
            u=terminal[k][v][0]
            assert abs(t-u)<=1
            if u>1:
                when=max(1,4*((u-1)//4))
                before[k].update((when,max(1,when-20)))
    for e in rows(root/'tracks.csv.gz'):
        k=tag(e)
        if k not in lab:continue
        t,i=int(e['tick']),int(e['slot'])
        if 0<=i<lab[k]['team'] and e['why'] in ('HIDING_SWIM','HIDING_LAND'):
            strokes[k]['swims' if e['why']=='HIDING_SWIM' else 'bankAims']+=1
            swimmers[k].add(i)
        if t in before[k] and i<lab[k]['team']:
            last[k].setdefault(t,{})[i]=[*(int(e[f])for f in ('x','y','z','hp','target')),e['why'],int(e['wet']),int(e['ground'])]
    output={}
    for k,r in lab.items():
        n=r['team']
        hit=r['firstBite']
        lost=r['lethal']
        assert len(lost)==r['deaths']
        a,b=r['exile'],r['return']
        assert (a>=0)==bool(r['hid']) and (b>=0)==bool(r['returned'])
        assert b<0 or b>=a
        c=Counter(r)
        c.update(strokes[k])
        c['swimmers']=len(swimmers[k])
        c.update(dict(lostInWin=r['deaths']*r['cleanWin'],lostWithoutWin=r['deaths']*(1-r['cleanWin']),
                      never=int(a<0),waited250=int(a>=250),fled=int(a>=0),late=int(bool(lost and a>min(lost))),
                      retreatBeforeLoss=int(a>=0 and (not lost or a<min(lost))),returnSeen=int(b>=0),
                      neverWin=int(r['cleanWin'] and a<0),ticks=r['tick'],firstGuard=hit,firstLoss=min(lost,default=-1),
                      firstHide=a,firstBack=b))
        for t in lost:
            key='without' if a<0 else 'before'if t<a else 'same'if a==t or b==t else 'after'if 0<=b<t else 'during'
            c[key]+=1
            c['first80']+=t<=80
            c['first160']+=t<=160
            c['beforeFirst']+=int(hit<0 or t<hit)
        assert sum(c[f]for f in ('without','before','same','during','after'))==r['deaths']
        c['lossBeforeBite']=int(bool(lost)and (hit<0 or min(lost)<hit))
        for v in kills[k]:
            t,a=terminal[k][v]
            c['lifeKnown']+=1
            c['observedDeath']+=(k,v)in logged
            c['finalBlade'if a==-1 else'finalPet'if a>=n else'finalOther']+=1
            if t<=1:continue
            snapshot=last[k].get(max(1,4*((t-1)//4)),{})
            if v not in snapshot or -1 not in snapshot:continue
            x=snapshot[v]
            target=snapshot[-1]
            c['hotLoss']+=target[3]>=7000
            alone=not any(0<=slot!=v and dist(q[:3],x[:3])<=4000 for slot,q in snapshot.items())
            c['hiddenLast']+=x[5].startswith('HIDING')
            c['isolatedLast']+=alone
            c['lastReach']+=dist(target[:3],x[:3])<=1900
            c['seenLast']+=1
            when=max(1,4*((t-1)//4))
            prior=last[k].get(max(1,when-20),{}).get(v)
            step=round(dist(x[:3],prior[:3]))if prior and when>20 else -1
            c['wetDeath']+=x[6]
            hidden=x[5].startswith('HIDING')
            c['wetHidden']+=bool(hidden and x[6])
            c['dryHidden']+=bool(hidden and not x[6])
            c['frozenHidden']+=bool(hidden and 0<=step<1200)
            c['healthyFoe']+=target[3]>=16000
            # RidgeProbe records only live wolves. Rounded HP can be zero.
            live=[q for slot,q in snapshot.items()if 0<=slot!=v]
            scatter.writerow([*k,v,t,int((k,v) in logged),a,when,x[5],x[3],x[6],x[7],target[3],round(dist(target[:3],x[:3])),step,
                          sum(dist(x[:3],q[:3])<=4000 for q in live),sum(dist(target[:3],q[:3])<=1900 for q in live),
                          r['exile'],r['return'],r['cleanWin']])
        assert c['lifeKnown']<=c['deaths']
        assert c['finalBlade']+c['finalPet']+c['finalOther']==c['lifeKnown']
        for t,v,a,h in by[k]:
            if t==1 or a!=-1 and a<n:continue
            c['incoming']+=1
            c['afterBite']+=0<hit<t
            c['fromPet']+=a>=n
            c['fromBlade']+=a==-1
        output[k]=c
    return output

def report(suite,label):
    base=HERE/'rivals'/suite
    where=HERE/'retreat'/suite
    where.mkdir(exist_ok=True,parents=True)
    with write(where/(label+'-deaths.csv.gz'))as w:
        w.writerow([*META,'feral','escort',*'victim tick lifecycle source prior reason hp wet ground foeHp gap move20 close4 reach exile back cleanWin'.split()])
        records=analyze(base/label,suite,w)
    groups=defaultdict(list)
    subset=FIELDS[:FIELDS.index('firstGuard')]+FIELDS[FIELDS.index('observedDeath'):]
    with write(where/(label+'.csv.gz'))as w:
        w.writerow([*META,'feral','escort',*FIELDS])
        for key,r in sorted(records.items()):
            w.writerow([*key,*(r[f]for f in FIELDS)])
            for style in (r['style'],'all'):
                groups[r['team'],r['escort'],style].append(r)
    with write(where/(label+'-totals.csv.gz'))as w:
        w.writerow(['team','escort','style','cases',*subset])
        for (n,m,style),v in sorted(groups.items()):
            c={f:sum(d[f]for d in v)for f in subset}
            w.writerow([n,m,style,len(v),*(c[f]for f in subset)])
            if m==12:
                print(suite,label,n,m,style,len(v),*(str(c[f])for f in ('deaths cleanWin lostWithoutWin never fled '
                      'late returnSeen before same during after without first160 beforeFirst lifeKnown finalBlade '
                      'finalPet seenLast hiddenLast isolatedLast hotLoss').split()))

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--suite',choices=PHASES,nargs='+',default=PHASES)
    p.add_argument('--label',nargs='+',choices=('base','candidate'),default=('base','candidate'))
    a=p.parse_args()
    for s in a.suite:
        for v in a.label:report(s,v)
