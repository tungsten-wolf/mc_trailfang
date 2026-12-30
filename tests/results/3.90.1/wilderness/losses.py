"""Partition each combat loss by the last actual hit and how long both runs lasted.

The split is exact arithmetic. A cut at the first end does not tell us how a
stopped fight would have continued or prove that a change in duration caused a loss.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
from pathlib import Path
import json
from study import HERE, META, rows,write,digest
from orders import directory
from suits import read
from paired import bootstrap

PHASES=('fresh','limited')
LABELS=('base','candidate','press')
ROOT=HERE/'ends'
CAUSES=('blade','sweep','pet','world')
FIELDS=('ownerDead won deaths lostBy later wipe escortDeaths tick common extra playerHits received '
        'bitesByPet killedByWolf guardWolfHits escortWolfHits bladeDamage dogHits exposed').split()
SPLIT=tuple(p+s for p in CAUSES for s in ('','By','Later'))

def preserve(raw,mode,which):
    folder=directory(which,mode)
    src=folder/'source.json'
    evidence=json.loads(src.read_text(encoding='ascii'))
    packets=sorted({e.split('/')[0] for e in evidence['files']})
    assert len(packets)==24
    dest=ROOT/mode/which
    dest.mkdir(exist_ok=False,parents=True)
    manifest=dict(reference=digest(src),jar=evidence['jar'],events={})
    file=dest/'lifecycle.csv.gz'
    with write(file)as out:
        schema=None
        for name in packets:
            here=raw/name
            assert (here/'jar.sha256').read_text().strip()==manifest['jar']
            for kind in ('hits','results','water'):
                ext=''if kind=='results'else'.gz'
                assert digest(here/('lab-'+kind+'.csv'+ext))==evidence['files'][name+'/'+kind]
            data=here/'lab-lifecycle.csv.gz'
            manifest['events'][name]=digest(data)
            for r in rows(data):
                if schema is None:
                    schema=list(r);out.writerow(['group',*schema])
                assert list(r)==schema
                out.writerow([name,*r.values()])
    manifest['saved']=digest(file)
    (dest/'events.json').write_text(json.dumps(manifest,sort_keys=True,indent=1)+'\n',encoding='ascii')

def reason(n,a,k):
    if a==-1:
        assert k in ('ENTITY_ATTACK','ENTITY_SWEEP_ATTACK','PLAYER_ATTACK'),k
        return 'sweep' if k=='ENTITY_SWEEP_ATTACK' else 'blade'
    if a>=n:
        assert k=='ENTITY_ATTACK'
        return 'pet'
    assert a==-3,(a,k)
    return 'world'

def pack(phase,label):
    active=read(label,phase)
    source=directory(label,phase)
    dest=ROOT/phase/label
    archive=dest/'lifecycle.csv.gz'
    doc=json.loads((dest/'events.json').read_text())
    assert doc['reference']==digest(source/'source.json')
    assert doc['saved']==digest(archive) and len(doc['events'])==24
    assert doc['jar']==json.loads((source/'source.json').read_text())['jar']
    history=defaultdict(list)
    owner=defaultdict(list)
    for r in rows(source/'lab-hits.csv.gz'):
        k=r['group'],r['area']
        w,a,t,h=[int(r[f]) for f in ('victim','source','tick','damage')]
        if w>=0:history[k,w].append((t,a,r['type'],h))
        if w==-2 and t>1:owner[k].append(t)
    dead=defaultdict(dict)
    with write(dest/'confirmed.csv.gz')as out:
        out.writerow([*META,'escort','slot','death','last','source','hit','kind'])
        for r in rows(archive):
            k=r['group'],r['area']
            v=active[k]
            t,w=int(r['tick']),int(r['slot'])
            assert 1<=t<=v['tick'] and 0<=w<v['team']+v['escort']
            assert all(r[f]==str(v[f])for f in META)
            if r['event']!='DIED':continue
            assert w not in dead[k]
            h,a,attack,damage=history[k,w][-1]
            assert abs(h-t)<=1 and damage>0
            kind=reason(v['team'],a,attack) if w<v['team']else 'escort'
            dead[k][w]=(h,kind)
            out.writerow([*(v[f]for f in META),v['escort'],w,t,h,a,damage,kind])
    assert len(active)==384
    for k,v in active.items():
        v['confirmed']=[(h,s) for w,(h,s)in dead[k].items() if w<v['team']]
        assert sum(w>=v['team']for w in dead[k])==v['escortDeaths']
        assert sorted(t for t,s in v['confirmed'])==sorted(v['lethal']),(k,v['confirmed'],v['lethal'])
        assert len(v['confirmed'])==v['deaths']
        v['playerHits']=v['ownerHits']
        v['playerTimes']=owner[k]
        assert len(owner[k])==v['ownerHits']
    return active

def round_stats(v,cut):
    d=Counter(v)
    d['common']=cut
    d['extra']=d['tick']-cut
    d['received']=sum(t<=cut for t in v['playerTimes'])
    d['lostBy']=sum(t<=cut for t,s in v['confirmed'])
    d['later']=d['deaths']-d['lostBy']
    # Live guard-ticks through the cutoff. Count the tick of the terminal hit.
    d['exposed']=d['team']*cut-sum(max(0,cut-t)for t,s in v['confirmed'])
    for t,which in v['confirmed']:
        d[which]+=1
        d[which+('By' if t<=cut else 'Later')]+=1
    assert d['lostBy']+d['later']==sum(d[f]for f in CAUSES)==d['deaths']
    assert sum(d[f+'By']for f in CAUSES)==d['lostBy']
    return d

def compare(phase,x,y,left,right):
    assert left.keys()==right.keys()
    path=ROOT/phase
    subsets=defaultdict(list)
    with write(path/(x+'-'+y+'.csv.gz'))as tab:
        tab.writerow([*META,'escort','outcome','build',*FIELDS,*SPLIT])
        for k in sorted(left):
            first,second=left[k],right[k]
            assert all(first[f]==second[f]for f in (*META,'escort'))
            cut=min(first['tick'],second['tick'])
            a,b=(round_stats(r,cut)for r in (first,second))
            owner=('bothDead' if b['ownerDead'] else 'saved') if a['ownerDead']else ('newLoss'if b['ownerDead']else 'bothLive')
            for group in ('all',owner,str(a['team'])+'v'+str(a['escort']),a['style']):
                subsets[group].append((a,b))
            for label,entry in ((x,a),(y,b)):
                tab.writerow([*(entry[f]for f in META),entry['escort'],owner,label,*(entry[f]for f in FIELDS+list(SPLIT))])
    with write(path/(x+'-'+y+'-stats.csv.gz'))as out:
        out.writerow('subset pairs field a b up down mean lo hi'.split())
        for group,items in sorted(subsets.items()):
            fields='deaths lostBy later bladeBy petBy bladeLater petLater'.split()
            dist={f:stats for f,*stats in bootstrap(items,fields)} if group=='all'else {}
            for f in FIELDS+list(SPLIT):
                u=sum(a[f]for a,b in items);v=sum(b[f]for a,b in items)
                out.writerow([group,len(items),f,u,v,sum(a[f]<b[f]for a,b in items),
                              sum(a[f]>b[f]for a,b in items),*dist.get(f,['','',''])])
                if group=='all' and f in fields:print(phase,x,y,f,u,v,*dist.get(f,()))

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('phase',choices=PHASES)
    parser.add_argument('--capture',nargs=3,type=Path,metavar=('BASE','CANDIDATE','PRESS'))
    a=parser.parse_args()
    if a.capture:
        for k,folder in zip(LABELS,a.capture):preserve(folder,a.phase,k)
    sets={name:pack(a.phase,name) for name in LABELS}
    for x,y in zip(LABELS,LABELS[1:]):compare(a.phase,x,y,sets[x],sets[y])
