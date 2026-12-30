"""Compare equal start conditions and, separately, truncate both on first termination.

All base stations are paired by seed/coordinates, roster size, test and input pattern.
The two players still choose independently from what actually happened on their server.
"""
from collections import Counter,defaultdict
from itertools import combinations
import argparse, math, random, statistics
from study import HERE,META,key,rows,audit,write

def endings(row,hits,observed=None):
    """Recover lethal hit times with the terminal count and live wolf ticks.

    A survivor can have taken 40 damage in total with healing, so a cumulative
    threshold alone cannot count deaths. Each dead actor has a final hit. A
    player swing precedes this tick's census. Environmental events can come
    after it. Use the reported number of missing observations to disambiguate.
    Refuse to export a single cutoff count when more than one time set fits.
    """
    n,d=int(row['team']),int(row['deaths'])
    played=int(row['empty'])+int(row['homeTicks'])
    missing=n*played-int(row['wolfTicks'])
    received=defaultdict(list)
    for hit in hits:
        if int(hit['victim'])>=0:received[hit['victim']].append(hit)
    # Legacy probes counted !isValid() at the end. A living actor can
    # leave the simulation when an outlying shelter chunk unloads. If a
    # frame is missing AND observed damage cannot explain the disappearance,
    # keep a separate count. Never call this a death or a known survivor.
    low=high=0
    unseen={}
    if observed is not None:
        assert set(range(n)).issubset(observed)
        for slot in range(n):
            last=observed[slot]
            t=int(last['tick'])
            if t>=4*(played//4):continue
            following=[e for e in received[str(slot)] if int(e['tick'])>=t]
            if sum(int(e['damage'])+1 for e in following)>=int(last['hp'])-1:continue
            # At least one subsequent 4-tick frame is absent. Count the
            # missing census observations within that sampling interval.
            assert all(int(e['tick'])<=4*(t//4+1) for e in following)
            unseen[slot]=last
            low+=played-4*(t//4+1)+1
            high+=played-t
        row['absentAtEnd']=d
        row['unobserved']=len(unseen)
        row['lastKnown']=unseen
        d-=len(unseen)
        assert d>=0 and low<=missing,(key(row),unseen,missing)
        if 'guardLoss' in row:
            assert int(row['guardLoss'])==d,(key(row),d,row['guardLoss'],unseen)
        row['deaths']=d
        row['wipe']=int(d==n)
        if unseen and row['outcome']=='PACK':row['outcome']='UNOBSERVED'
    if not d:
        assert low<=missing<=high,(key(row),missing,low,high)
        return ()
    # Wolves start with 40 HP. Individual hits are rounded to .001 HP.
    possible={i:int(v[-1]['tick']) for i,v in received.items()
              if int(i) not in unseen and sum(int(y['damage']) for y in v)>=40000-len(v)}
    valid=set()
    for slots in combinations(possible,d):
        predicted=sum(played-possible[i]+1 for i in slots)
        late=sum(received[i][-1]['source']!='-1' for i in slots)
        if predicted-late+low<=missing<=predicted+high:
            valid.add(tuple(sorted(possible[i] for i in slots)))
    if len(valid)!=1:raise ValueError((key(row),valid,possible,d,missing))
    return next(iter(valid))

def measure(root,data,other):
    hits=defaultdict(list)
    for h in rows(root/'hits.csv.gz'):hits[key(h)].append(h)
    for k,v in data.items():
        events=hits[k]
        until=v['common']=min(v['tick'],other[k]['tick'])
        v['lostBy']=sum(t<=until for t in v['lethal'])
        v['ownerBy']=v['bitesBy']=v['dogBy']=v['hurtBy']=v['foeHits']=0
        v['fatalGround']=int(v['environmentKills']>0)
        v['rejoined']=int(v['afterReturn']>0)
        for h in events:
            t,victim,source=int(h['tick']),int(h['victim']),int(h['source'])
            if victim==-2 and t>1 and source==-1:v['foeHits']+=1
            if t>until:continue
            if victim==-2 and t>1:v['ownerBy']+=1
            if victim==-1 and source>=0:v['bitesBy']+=1
            if victim>=0:
                v['dogBy']+=1
                v['hurtBy']+=int(h['damage'])
        assert 0<=v['lostBy']<=v['deaths']
        assert until!=v['tick'] or v['lostBy']==v['deaths']
        v['intact']=int(v['absentAtEnd']==v['ownerDead']==0)
        v['survival']=int(v['survivors']>0)
        v['extra']=v['deaths']-v['lostBy']

def compare(folder,base=None,candidate=None):
    if base is None:base=audit(folder/'base')
    if candidate is None:candidate=audit(folder/'candidate')
    assert base.keys()==candidate.keys()
    for name,a,b in [('base',base,candidate),('candidate',candidate,base)]:
        measure(folder/name,a,b)
    return base,candidate

COLUMNS=('tick outcome ownerDead ownerHits foeHits deaths unobserved absentAtEnd survivors wipe defended intact cleanWin enemyDead bites '
         'dogHits dogDamage stuck flowStuck wolfTicks splashHits dogFall lava drown enemyFall fatalGround '
         'hid returned afterReturn rejoined picked pour common lostBy extra ownerBy bitesBy dogBy hurtBy').split()

def export(folder,pairs):
    with write(folder/'paired.csv.gz') as out:
        out.writerow(META+[label+'_'+k for label in ['old','new'] for k in COLUMNS])
        for k in sorted(pairs[0]):
            out.writerow([*k,*(x[k][field] for x in pairs for field in COLUMNS)])

def bootstrap(group,fields,reps=2500):
    # The unit is the terrain, retaining all input patterns in a sampled site.
    # Intervals describe stability across the sampled sites, not player win odds.
    sites=defaultdict(list)
    # Server threads finish arenas in different orders. Keep the same draws
    # bound to the same terrain even when a table is shuffled or regenerated.
    for old,new in group:
        assert str(old['seed'])==str(new['seed']) and old['area']==new['area']
        sites[str(old['seed']),old['area']].append((old,new))
    ordered=[sites[k]for k in sorted(sites)]
    assert len({len(a)for a in sites.values()})==1
    rng=random.Random(9840117)
    n=len(sites)
    samples=[rng.choices(range(n),k=n) for _ in range(reps)]
    for key in fields:
        values=[statistics.mean(b[key]-a[key] for a,b in trial) for trial in ordered]
        dist=sorted(sum(values[i] for i in s)/n for s in samples)
        yield (key,round(statistics.mean(values),5),round(dist[int(reps*.025)],5),round(dist[int(reps*.975)],5))

def strata(group,fields):
    """Differences per game, with a fixed number of sites from each world.
    Use these intervals for the pooled matrix, where A/B and C/D have
    different numbers of styles per site. Keep the two runs together.
    """
    by_site=defaultdict(list)
    for site,a,b in group:
        by_site[site].append((a,b))
    groups=defaultdict(list)
    sites=sorted(by_site)
    for index,(seed,area)in enumerate(sites):groups[seed].append(index)
    for ids in groups.values():
        assert len({len(by_site[sites[j]])for j in ids})==1
    rng=random.Random(9840117)
    draws=[[j for ids in groups.values()for j in rng.choices(ids,k=len(ids))]for _ in range(2500)]
    n=len(group)
    for f in fields:
        d=[sum(b[f]-a[f]for a,b in by_site[k])for k in sites]
        totals=sorted(sum(d[j]for j in choice)for choice in draws)
        x=sum(a[f]for k,a,b in group);y=sum(b[f]for k,a,b in group)
        changes=(sum(a[f]<b[f]for k,a,b in group),sum(a[f]>b[f]for k,a,b in group))
        mean,lo,hi=[round(v/n,5)for v in (y-x,totals[62],totals[-63])]
        yield n,len(sites),f,x,y,*changes,mean,lo,hi

def analyze(folder,pairs):
    by=defaultdict(list)
    for k,a in pairs[0].items():
        b=pairs[1][k]
        by[a['style'],a['team']].append((a,b))
    cols=('ownerDead ownerHits defended deaths unobserved wipe cleanWin intact stuck wolfTicks lostBy ownerBy bitesBy '
          'dogFall lava drown hid returned rejoined afterReturn').split()
    with write(folder/'totals.csv.gz') as out:
        out.writerow(['style','team','n',*[name+'_'+k for k in cols for name in ['old','new','up','down']]])
        for (style,n),group in sorted(by.items()):
            row=[style,n,len(group)]
            for k in cols:
                row.extend([sum(a[k]for a,b in group),sum(b[k]for a,b in group),
                            sum(b[k]>a[k]for a,b in group),sum(b[k]<a[k]for a,b in group)])
            out.writerow(row)
    with write(folder/'by-site.csv.gz') as out:
        out.writerow(['style','team','n','metric','delta','p025','p975'])
        for (style,n),group in sorted(by.items()):
            if style in ('wild','vacant','switch'):fields=['wipe','deaths','rejoined','cleanWin']
            else:fields=['ownerDead','defended','deaths','lostBy','cleanWin','ownerHits']
            for row in bootstrap(group,fields):out.writerow([style,n,len(group),*row])

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--suite',default='all',choices=('all','main','unseen','limited'))
    a=p.parse_args()
    for key_name in ['main','unseen','limited']:
        if a.suite not in ('all',key_name):continue
        root=HERE if key_name=='main'else HERE/key_name
        data=compare(root)
        export(root,data)
        analyze(root,data)
        print(key_name,len(data[0]),'matched, death times checked')
