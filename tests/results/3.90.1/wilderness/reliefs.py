"""Check handover trials against the same guard/escort ratio in both published builds.

Count real casualties and completed bites. A four-tick reason sample only
establishes that the order was seen. It is not an independent intervention.
"""
from argparse import ArgumentParser
from collections import Counter, defaultdict
import json
from pathlib import Path
from math import dist
from study import META,HERE,rows,write,digest
from support import audit,DUOS,plans
from handover import KINDS
from suits import read,events,compare

DEST=HERE/'reliefs'
MODES=(*KINDS,'repeat')
def manifest(stage,duo,label):
    return DEST/stage/duo/label

def verify(folder,extra,duo,label):
    sigs={tag:s for s,tag in (r.split()for r in (HERE/'handover.sha256').read_text().splitlines())}
    ref=HERE/('sides-'+extra if extra else 'sides')/'candidate'
    sigs['repeat']=json.loads((ref/'source.json').read_text())['jar']
    m=json.loads((folder/'source.json').read_text())
    assert m.get('duo')==duo and m.get('extra','')==extra
    assert m['rivals'] and not m.get('armor') and not m.get('meeting') and not m.get('defend')
    assert m['jar']==sigs[label],label
    return events(folder,audit(folder),label)

def capture(folder,raw,extra,duo,results):
    # Keep all appearances of the experimental label, and a small audit
    # table for the observed guards. Source logs are hashed before sampling.
    tracks={}
    count=Counter()
    record=[]
    names=dict(plans(True,extra=extra,duo=duo))
    for name in names:
        root=raw/name
        for file,sha in json.loads((folder/'source.json').read_text())['files'].items():
            part,kind=file.split('/')
            if part!=name:continue
            assert digest(root/('lab-'+kind+('.csv' if kind=='results' else '.csv.gz')))==sha
        f=root/'lab-tracks.csv.gz'
        tracks[name]=digest(f)
        seen=set()
        data=defaultdict(dict)
        for e in rows(f):
            k=name,e['area']
            n=results[k]['team']
            t,i=int(e['tick']),int(e['slot'])
            if e['why']=='TRIAL_PEEL':assert 0<=i<n
            if i< -1 or i>=n:continue
            assert (k,t,i) not in seen
            seen.add((k,t,i))
            if i>=0:count[k]+=1
            data[k,t][i]=tuple(int(e[f])for f in ('x','y','z','hp','wet','target'))+(e['why'],)
        for (k,t),l in data.items():
            for i,dog in l.items():
                if dog[-1]!='TRIAL_PEEL':continue
                def gap(p):return -1 if p is None else round(dist(p[:3],dog[:3]))
                record.append([*k,t,i,*dog[3:6],gap(l.get(-1)),gap(data.get((k,t+20),{}).get(i))])
    assert set(count)==set(results)
    with write(folder/'orders.csv.gz')as out:
        out.writerow('group area tick slot hp wet target gap progress20'.split())
        out.writerows(sorted(record))
    with write(folder/'counts.csv.gz')as out:
        out.writerow(['group','area','guardFrames'])
        for key,c in sorted(count.items()):out.writerow([*key,c])
    (folder/'frames.json').write_text(json.dumps(dict(source=tracks,orders=digest(folder/'orders.csv.gz'),
        counts=digest(folder/'counts.csv.gz')),sort_keys=True,indent=1)+'\n',encoding='ascii')

def sword(folder,data):
    """Each HOLD is a decision tick, not necessarily a lost sword swing."""
    stream=defaultdict(list)
    applied=defaultdict(list)
    for e in rows(folder/'lab-hits.csv.gz'):
        if e['source']=='-1' and e['type']=='ENTITY_ATTACK':
            applied[e['group'],e['area']].append((int(e['tick']),int(e['victim'])))
    for e in rows(folder/'lab-sword.csv.gz'):
        k=e['group'],e['area']
        assert k in data
        r=data[k]
        t,aim,first=int(e['tick']),int(e['aim']),int(e['front'])
        status=e['decision']
        assert status in ('ATTACK','HOLD','FAR','MISS') and 1<=t<=r['tick']
        if status=='ATTACK':assert -2<=first<r['team'] and first!=-1
        if status=='HOLD':assert r['team']<=first<r['team']+r['escort']
        if status in ('FAR','MISS'):assert first==-3
        assert not stream[k] or stream[k][-1][0]<t
        stream[k].append((t,status,aim,first))
    assert stream.keys()==data.keys()
    fields='decisions holds episodes longest validAim repeatAim afterHold waitTicks laterHits direct swings'.split()
    sums=Counter()
    with write(folder/'sword.csv.gz')as out:
        out.writerow(['group','area',*fields])
        for k,r in sorted(data.items()):
            log=stream[k]
            assert log[0][:2]==(1,'ATTACK') and log[0][-1]==-2
            q=Counter()
            q['decisions']=len(log)-1
            attacks={(t,i) for t,mode,a,i in log if mode=='ATTACK'}
            assert set(applied[k])<=attacks,(k,set(applied[k])-attacks)
            q['direct']=len(applied[k])-1
            q['swings']=len(attacks)-1
            assert 0<=q['direct']<=q['swings']
            begin=last=-999
            want=None
            for t,mode,a,i in log[1:]:
                if mode=='HOLD':
                    q['holds']+=1
                    q['validAim']+=a==-2 or 0<=a<r['team']
                    if t!=last+1:
                        begin=t
                        want=a
                        q['episodes']+=1
                    elif a==want:q['repeatAim']+=1
                    last=t
                    q['longest']=max(q['longest'],t-begin+1)
                elif mode=='ATTACK' and t==last+1:
                    q['afterHold']+=1
                    q['waitTicks']+=t-begin
                    q['laterHits']+=(t,i) in applied[k]
            assert q['holds']==r['blocked'] and q['episodes']>=q['afterHold']
            sums.update(q)
            out.writerow([*k,*(q[f] for f in fields)])
    print(folder.name,'blade checks',len(data),*(f+'='+str(sums[f])for f in fields if f!='longest'))

def check(folder,label,data):
    record=json.loads((folder/'frames.json').read_text())
    assert set(record['source'])==set(k[0] for k in data)
    for name in ('orders','counts'):assert digest(folder/(name+'.csv.gz'))==record[name]
    dead={}
    for e in rows(folder/'lab-lifecycle.csv.gz'):
        if e['event']=='DIED':
            k=e['group'],e['area']
            dead[k,int(e['slot'])]=int(e['tick'])
    marks=defaultdict(list)
    frames={}
    for r in rows(folder/'counts.csv.gz'):
        k=r['group'],r['area']
        assert k not in frames
        frames[k]=int(r['guardFrames'])
        assert data[k]['team']<=frames[k]<=data[k]['wolfTicks']
    assert frames.keys()==data.keys()
    for k,r in data.items():
        assert sum((k,i) in dead for i in range(r['team']))==r['deaths'],k
    rounded=Counter()
    indices=set()
    for e in rows(folder/'orders.csv.gz'):
        k=e['group'],e['area']
        t,i,h=int(e['tick']),int(e['slot']),int(e['hp'])
        assert 0<=i<data[k]['team'] and 1<=t<=data[k]['tick']
        assert t%4==0 and (k,i,t) not in indices
        # RidgeProbe.read only samples valid live wolves. At the 0.001 HP
        # precision a small positive remainder rounds to zero, including
        # survivors. Check every such observation against actual deaths.
        assert 0<=h<=16000 and t<=dead.get((k,i),data[k]['tick']),(k,i,h,t)
        if h==0:rounded[k]+=1
        indices.add((k,i,t));marks[k,i].append(t)
    if label=='repeat':assert not indices
    with write(folder/'activation.csv.gz')as out:
        out.writerow(['group','area','sampled','guards','views','deathAfter','death40','nearZeroFrames'])
        for k,v in sorted(data.items()):
            chosen=[i for i in range(v['team'])if marks[k,i]]
            switches=sum(len(marks[k,i])for i in chosen)
            assert 0<=switches<=frames[k]
            casualty=[dead[k,i]-min(marks[k,i])for i in chosen if (k,i) in dead]
            assert all(e>=0 for e in casualty)
            out.writerow([*k,frames[k],len(chosen),switches,len(casualty),sum(g<=40 for g in casualty),rounded[k]])
    print(label,'observed',len(indices),'frames,',sum(bool(a)for a in marks.values()),'guards,',
          len({k for (k,i),ts in marks.items()if ts}),'fights out of',len(data))

def report(stage,duo,labels,raw=None):
    extra='' if stage=='first' else stage
    baseline={n:{k:v for k,v in read(n,extra).items()if f"{v['team']}v{v['escort']}"==duo}
              for n in ('base','candidate')}
    assert len(baseline['base'])==(62 if not extra else 96)
    dest=DEST/stage/duo
    for v in labels:
        folder=manifest(stage,duo,v)
        data=verify(folder,extra,duo,v)
        if raw:capture(folder,raw,extra,duo,data)
        check(folder,v,data)
        sword(folder,data)
        for label,left in baseline.items():compare(label,v,left,data,dest)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('stage',choices=('first','fresh','limited'))
    p.add_argument('duo',choices=DUOS)
    p.add_argument('labels',nargs='+',choices=MODES)
    p.add_argument('--capture',type=Path)
    a=p.parse_args()
    if a.capture and len(a.labels)!=1:p.error('give the raw run of one trial')
    report(a.stage,a.duo,a.labels,a.capture)
