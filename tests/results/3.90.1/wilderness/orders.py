"""Check issued cover assignments, then measure subsequent bites.

A token represents a real order from PackRelations (COVER). This is not a claim
that the wolf walked, or that the enemy would have hit without the order.
No later event can change the denominator of assignments already observed.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
import json
from study import HERE,META,rows,write
from suits import read,ROOT,SCREENS,MOVE

def directory(name,extra):
    if name in SCREENS+MOVE:return HERE/'warnings'/(extra or 'first')/name
    if name in ('candidate','base'):return HERE/('sides-'+extra if extra else 'sides')/name
    assert not extra
    return ROOT/name

def near_candidates(events,n):
    ledger=Counter()
    for entry in events:
        t,w,a,loss=(int(entry[f])for f in ('tick','victim','source','damage'))
        if w>=n:ledger[w]+=loss+1
        if 0<=w<n<=a and ledger[a]>=8000 and entry['type']=='ENTITY_ATTACK':
            return True
    return False

def examine(name,extra):
    root=directory(name,extra)
    fights=read(name,extra)
    real=json.loads((root/'source.json').read_text()).get('cover',False)
    events=defaultdict(list)
    grants=defaultdict(list)
    for e in rows(root/'lab-hits.csv.gz'):events[e['group'],e['area']].append(e)
    if real:
        for e in rows(root/'lab-cover.csv.gz'):
            k=e['group'],e['area']
            assert k in fights
            r=fights[k]
            assert all(str(r[f])==e[f] for f in ('seed','team','style','area','run'))
            grants[k].append(e)
    summary=defaultdict(Counter)
    for k,r in fights.items():
        n=r['team']
        log=events[k]
        r['possible']=int(near_candidates(log,n))
        if not real:continue
        seen=[(i,e) for i,e in enumerate(log)if int(e['source'])>=n
              and (e['victim']=='-2'or 0<=int(e['victim'])<n)and e['type']=='ENTITY_ATTACK']
        assert len(grants[k])==len(seen)
        for (index,e),o in zip(seen,grants[k]):
            assert all(o[f]==e[f] for f in ('tick','victim','source'))
            t,a,v,hp,injured,mask=(int(o[f])for f in ('tick','source','victim','hp','wounded','orderMask'))
            assert n<=a<n+r['escort'] and 0<=mask<1<<n and mask.bit_count()<=2
            assert injured in (0,1) and (hp==32000 or injured==(hp<32000))
            if v!=-2 and mask:assert name in ('press','press2','combine')and injured,(name,k,o)
            label=('owner'if v==-2 else 'pack',injured)
            counts=summary[label]
            counts['incoming']+=1
            if not mask:continue
            r['issued']+=1
            if v!=-2:r['guardCover']+=1
            counts['assignments']+=1
            counts['selected']+=mask.bit_count()
            counts['near']+=int(o['gap'])<=4800
            end=t+26
            after=[(int(x['source']),int(x['victim']))for x in log[index+1:] if int(x['tick'])<end]
            answer=any(0<=b<n and mask&(1<<b) and w==a for b,w in after)
            counts['counter']+=answer
            counts['sameFoe']+=(a,-2)in after
            any_foe=any(w==-2 and b>=n for b,w in after)
            counts['anyPet']+=any_foe
            # The interval is [t,t+26). Its final observed tick is t+25.
            if end-1<=r['tick']:
                counts['observed']+=1
                counts['counterFull']+=answer
                counts['sameFoeFull']+=(a,-2)in after
                counts['anyPetFull']+=any_foe
                counts['nearFull']+=int(o['gap'])<=4800
    if real:
        assert summary and summary.get(('owner',0),Counter())['assignments']+summary.get(('owner',1),Counter())['assignments']>0
        for label,c in sorted(summary.items()):print(name,*label,dict(c))
    return fights,summary

def report(names,extra):
    root=ROOT/('report-'+extra if extra else 'report')
    root.mkdir(exist_ok=True,parents=True)
    fields='incoming assignments selected near counter sameFoe anyPet observed counterFull sameFoeFull anyPetFull nearFull'.split()
    groups={}
    with write(root/('orders-'+'-'.join(names)+'.csv.gz'))as w:
        w.writerow(['name','victim','hpUnderOrEqual32',*fields])
        for name in names:
            groups[name],summary=examine(name,extra)
            for k,c in sorted(summary.items()):w.writerow([name,*k,*(c[f]for f in fields)])
    if len(names)!=2:return
    a,b=[groups[l]for l in names]
    assert a.keys()==b.keys()
    # This is an outcome-based diagnostic of eligibility, never a randomised
    # subgroup. It uses the cumulative rounded damage only as an upper bound.
    fields='possible ownerDead killedByWolf bitesByPet deaths won'.split()
    with write(root/('opportunity-'+'-'.join(names)+'.csv.gz'))as w:
        w.writerow([*META,'escort',*[z+'_'+f for z in names for f in fields]])
        for k in sorted(a):
            x,y=a[k],b[k]
            w.writerow([*(x[f]for f in (*META,'escort')),*(r[f]for r in (x,y) for f in fields)])
    for n in [0,1,2]:
        indexes=[k for k in a if a[k]['possible']+b[k]['possible']==n]
        print(n,len(indexes),*['/'.join(str(sum(r[k][f]for k in indexes)) for r in (a,b))for f in fields])

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('names',nargs='+')
    p.add_argument('--extra',choices=('fresh','limited'),default='')
    args=p.parse_args()
    report(args.names,args.extra)
