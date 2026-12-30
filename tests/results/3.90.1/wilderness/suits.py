"""Compare armor, repeat trials and additional early cover variants.
Use one row per site/starting pair, including cases ending before the time limit.
"""
from collections import Counter,defaultdict
from argparse import ArgumentParser
import json
from study import HERE,rows,write,META
from support import audit
from paired import endings,bootstrap

SUITS=('guard','escort','both')
MOVE=('cue4','cue12')
SCREENS=('press','press2','ahead','combine')
ROOT=HERE/'suits'
FIELDS=('ownerDead killedByWolf ownerHits bitesByPet deaths lostBy wipe escortDeaths broken guardBreaks '
        'escortBreaks guardWear escortWear guardZero escortZero guardDeflected escortDeflected '
        'deflectedOnGuard deflectedOnEscort guardWolfHits escortWolfHits both '
        'bites helperHits dogHits dogDamage stuck won held tick common').split()

def verify_wear(path,matches,mode,damage):
    """Count item wear events and unhurt contacts with a coat separately."""
    start=defaultdict(dict)
    hp=defaultdict(dict)
    departed=defaultdict(dict)
    for e in rows(path/'lab-lifecycle.csv.gz'):
        k=e['group'],e['area']
        r=matches[k]
        t,i=int(e['tick']),int(e['slot'])
        assert 0<t<=r['tick'] and 0<=i<r['team']+r['escort']
        if e['event']=='DIED':
            assert i not in departed[k]
            departed[k][i]=t
    latest=defaultdict(list)
    for k,events in damage.items():
        for e in events:
            i=int(e['source'])
            if i>=0:latest[k,i].append(int(e['tick']))
    for e in rows(path/'lab-armor.csv.gz'):
        k=e['group'],e['area']
        r=matches[k]
        t,i,v,s=(int(e[x]) for x in ('tick','slot','value','source'))
        n=r['team']
        assert 0<t<=r['tick'] and 0<=i<n+r['escort']
        label='guard'if i<n else 'escort'
        style=e['event']
        if style=='START':
            assert t==1 and i not in start[k] and v==(0 if mode in (label,'both') else -1)
            start[k][i]=hp[k][i]=v
        elif style=='ZERO':
            assert start[k][i]==0 and v>=0
            r[label+'Zero']+=1
            if s>=0:
                assert (s<n)!=(i<n)
                # An armor-only hit may answer a recent, damaging attack.
                assert any(0<=t-a<=80 for a in latest[k,i]),(k,e,latest[k,i])
                r[label+'Deflected']+=1
                r['deflectedOn'+label.title()]+=v
        else:
            assert hp[k][i]>=0 and style in ('WEAR','BROKEN')
            if style=='BROKEN':
                assert v==-1
                r[label+'Breaks']+=1
            else:
                assert v>hp[k][i]
                r[label+'Wear']+=v-hp[k][i]
            hp[k][i]=v
    assert start.keys()==matches.keys()
    for k,r in matches.items():
        assert len(start[k])==r['team']+r['escort']
        assert r['deaths']==sum(i<r['team'] for i in departed[k])
        assert r['escortDeaths']==sum(i>=r['team'] for i in departed[k])
        assert r['broken']<=r['guardBreaks']
        # A positive damage event can be absorbed by wolf armor. Use actual
        # death events and their slots, not a cumulative-damage threshold.
        r['diedAt']=departed[k]
        r['lethal']=tuple(sorted(t for i,t in departed[k].items()if i<r['team']))

def read(name,extra=''):
    ref=HERE/('sides-'+extra if extra else 'sides')
    if name in ('base','candidate'):folder=ref/name
    elif name in MOVE+SCREENS:folder=HERE/'warnings'/(extra or 'first')/name
    else:
        assert not extra
        folder=ROOT/name
    data=audit(folder)
    details=json.loads((folder/'source.json').read_text(encoding='ascii'))
    assert details.get('extra','')==extra and details['rivals'] and not details.get('defend',False)
    if name in SCREENS:
        jar={n:s for s,n in (l.split()for l in (HERE.parent/'pvp'/'controls.sha256').read_text().splitlines())}[
            'press' if name=='press2' else name]
    elif name in MOVE:
        jar={n:s for s,n in (l.split()for l in (HERE/'movement.sha256').read_text().splitlines())}[name]
    else:
        label='base'if name in ('base','repeat0')else 'candidate'
        jar=json.loads((ref/label/'source.json').read_text(encoding='ascii'))['jar']
    assert details['jar']==jar
    assert details.get('armor','')==(name if name in SUITS else '')
    return events(folder,data,name)

def events(folder,data,name):
    damage=defaultdict(list)
    for e in rows(folder/'lab-hits.csv.gz'):
        damage[e['group'],e['area']].append(e)
    if name in SUITS:verify_wear(folder,data,name,damage)
    for result in rows(folder/'lab-results.csv.gz'):
        k=result['group'],result['area']
        r=data[k]
        r['area']=result['area']
        r['style']=result['style']
        n=r['team']
        if name not in SUITS:r['lethal']=endings(r,[e for e in damage[k]if int(e['victim'])<n])
        owner=[int(e['source']) for e in damage[k]if int(e['victim'])==-2 and int(e['tick'])>1]
        r['killedByWolf']=int(bool(r['ownerDead'] and owner[-1]>=n))
        r['bitesByPet']=sum(i>=n for i in owner)
        assert not r['petStrikes'] and not r['guardOnGuard'] and not r['escortOnEscort']
    return data

def contrasts(extra):
    if extra:return [('candidate',v)for v in ('cue4','cue12')]
    return [('base','candidate'),('repeat0','repeat1'),('base','repeat0'),('candidate','repeat1'),
            ('candidate','cue4'),('candidate','cue12'),('candidate','press'),('candidate','ahead'),('candidate','combine'),('candidate','guard'),('candidate','escort'),
            ('candidate','both'),('guard','both'),('escort','both')]

def compare(a,b,x,y,base):
    assert x.keys()==y.keys()
    pairs=defaultdict(list)
    stem=base/(a+'-'+b)
    with write(stem.with_suffix('.csv.gz')) as out:
        out.writerow([*META,'escort',*[s+'_'+f for s in ('a','b')for f in FIELDS]])
        for k in sorted(x):
            left,right=x[k].copy(),y[k].copy()
            assert all(left[f]==right[f]for f in [*META,'escort'])
            t=min(left['tick'],right['tick'])
            for r in left,right:
                r['common']=t
                r['lostBy']=sum(i<=t for i in r['lethal'])
            out.writerow([*(left[f]for f in (*META,'escort')),*(r[f]for r in (left,right) for f in FIELDS)])
            for group in ('all',left['style'],str(left['team'])+'v'+str(left['escort'])):
                pairs[group].append((left,right))
    with write(base/(stem.name+'-totals.csv.gz'))as out:
        out.writerow(['group','n','field','a','b','increases','decreases','mean','lo','hi'])
        for group,ls in sorted(pairs.items()):
            intervals={k:list(rest)for k,*rest in bootstrap(ls,'ownerDead deaths lostBy won wipe bitesByPet'.split())}
            for f in FIELDS:
                old=sum(r[f]for r,_ in ls)
                new=sum(r[f]for _,r in ls)
                pos=sum(i[f]<j[f]for i,j in ls)
                neg=sum(i[f]>j[f]for i,j in ls)
                out.writerow([group,len(ls),f,old,new,pos,neg,*intervals.get(f,['','',''])])
                if group=='all'and f in ('ownerDead','deaths','lostBy','won','wipe','bitesByPet','guardBreaks','escortBreaks'):
                    print(a,b,len(ls),f,old,new,pos,neg,*intervals.get(f,()))

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--pair',nargs=2)
    p.add_argument('--check',nargs='+')
    p.add_argument('--extra',choices=['fresh','limited'],default='')
    opts=p.parse_args()
    results=ROOT/('report-'+opts.extra if opts.extra else 'report')
    if opts.check:
        for k in opts.check:read(k,opts.extra)
    else:
        results.mkdir(parents=True,exist_ok=True)
        pairs=[opts.pair]if opts.pair else contrasts(opts.extra)
        batches={k:read(k,opts.extra)for k in sorted({x for pair in pairs for x in pair})}
        for a,b in pairs:compare(a,b,batches[a],batches[b],results)
