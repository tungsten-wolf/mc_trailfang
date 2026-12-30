"""Check two different failures after real owner logout against an escorted player.

'ledge' studies ordinary groups of 12 on both enemy sizes. 'escape' follows
feral guards, both sizes, with a strictly pre-lethal sample for each identified
loss. The movement changes in passage.py and stairs.py are experimental.
"""
from argparse import ArgumentParser
from collections import defaultdict
from types import SimpleNamespace
from pathlib import Path
import json, subprocess, sys

from study import HERE, PAPER, META, rows, write, digest
from absent import tag, rivals, freeze, audit
from paired import bootstrap
from routes import marks
from retreat import analyze, PHASES

REF=('base','candidate')
TURNS=('turn','drain','exit','surface','strand')
CONTROLS=('relay','single','answer','account','keep','consume','bank')
REPLACEMENT=('replace','reform','reserve')
STEPS=('repeat','shelf',*CONTROLS,*REPLACEMENT)
PROFILES={'escape':TURNS,'ledge':STEPS}
SHARED=('cleanWin deaths lostBy wipe unobserved escortDeaths bites guardWolfHits escortWolfHits '
        'bitesAfter guardPlayerHits dogFall lava drown stuck ports tick').split()
MORE={'escape':('observedDeath seenLast lifeKnown hiddenLast wetHidden dryHidden frozenHidden '
                'isolatedLast finalBlade finalPet hitAfter fled returnSeen during after hotLoss swims bankAims swimmers').split(),
      'ledge':('postFrames tight cliff rescue hold joined maxGap drySpell latePet noPet missingBite '
               'spread hitAfter peakHeight understaffed supported staggered trials reliefGuards').split()}
COLUMNS=META+['feral','escort']

def select(kind,suite):
    return {name for name,(_,style,n,i,feral,m)in rivals.matrix(suite)
            if (feral if kind=='escape'else (not feral and n==12 and style in ('dry','pour')))}

def signature(label,suite):
    if label=='repeat':label='candidate'
    if label in REF:
        return json.loads((HERE/'rivals'/suite/label/'origin.json').read_text())['jar']
    file=HERE/('escape.sha256' if label in TURNS else 'routes.sha256'if label=='shelf'
               else 'replacement.sha256'if label in REPLACEMENT else '../pvp/controls.sha256')
    return {k:h for h,k in (line.split() for line in file.read_text().splitlines())}[label]

def place(kind,suite,label):
    return (HERE if label in REF else HERE/kind)/'rivals'/suite/label

def run(a,kind,suite,label,names):
    root=place(kind,suite,label)
    if label in REF or (root/'origin.json').exists():return
    pattern='team-leave-' if label in TURNS else 'team-' if label=='shelf'else 'team-next-'if label in REPLACEMENT else 'team-ctrl'
    jar=a.repeat_jar if label=='repeat'else a.jars/(pattern+label+'.jar')
    assert digest(jar)==signature(label,suite)
    raw=a.raw/kind/suite/label
    first='4-dry-12-12-1-12' if kind=='escape' else '5-dry-12-12-0-12'
    ordered=sorted(names,key=lambda x:(x!=first,x))
    subprocess.run([sys.executable,'-Bu',PAPER/'rivals.py',a.paper,a.worlds,jar,raw,*ordered,
                    '--suite',suite,'--jobs',str(a.jobs)],check=True)
    freeze(root.parent,suite,SimpleNamespace(label=label,raw=raw,worlds=a.worlds,jar=jar),names)

def spacing(root,results):
    """Count gaps after a bite including the trailing interval.
    A crowded bite has another guard within four blocks of that guard
    in the previous sample. A second measure requires support near the foe.
    """
    events=defaultdict(list)
    pets={}
    for e in rows(root/'hits.csv.gz'):
        k=tag(e)
        if k not in results:continue
        victim,source,t=[int(e[f]) for f in ('victim','source','tick')]
        if 0<=source<int(k[4]):
            if victim==-1:events[k].append((t,source))
            if victim>=int(k[4]):pets.setdefault(k,t)
    samples=defaultdict(lambda:defaultdict(dict))
    follow=defaultdict(set)
    relief=defaultdict(set)
    for k,v in results.items():
        ticks=[t for t,i in events[k]]
        v['missingBite']=int(not ticks)
        v['noPet']=int(k not in pets)
        v['latePet']=int(k in pets and pets[k]>260)
        assert len(ticks)==v['bites'] and ticks==sorted(ticks)
        v['maxGap']=max((b-a for a,b in zip(ticks,ticks[1:]+[v['tick']])),default=0)
        v['drySpell']=int(v['maxGap']>=160)
        follow[k].update(max(1,(t-1)//4*4)for t in ticks if t>1)
    for e in rows(root/'tracks.csv.gz'):
        k=tag(e)
        if k not in results:continue
        slot,t=int(e['slot']),int(e['tick'])
        if e['why']=='TRIAL_RELIEF':
            assert 0<=slot<12
            results[k]['trials']+=1
            relief[k].add(slot)
        if t not in follow[k] or slot>=int(k[4]) or slot==-2:continue
        samples[k][t][slot]=tuple(int(e[z]) for z in ('x','y','z','hp'))
    def close(x,y):return sum((x[i]-y[i])**2 for i in range(3))<=4000**2
    for k,v in results.items():
        v['reliefGuards']=len(relief[k])
        for t,slot in events[k]:
            if t<=1:continue
            frame=samples[k][max(1,(t-1)//4*4)]
            if slot not in frame or -1 not in frame:continue
            others=[p for i,p in frame.items()if 0<=i!=slot and p[3]>0]
            v['spread']+=not any(close(frame[slot],p)for p in others)
            v['peakHeight']=max(v['peakHeight'],max((p[1]-frame[-1][1]for p in others),default=0))
            near=sum(close(frame[-1],p)for p in others)
            v['understaffed']+=near==0
            v['supported']+=near>=1
            v['staggered']+=near>=2
        assert v['understaffed']+v['supported']<=v['bites']

def read(kind,suite,label,dest):
    folder=place(kind,suite,label)
    names=select(kind,suite) if label not in REF else None
    assert json.loads((folder/'origin.json').read_text())['jar']==signature(label,suite)
    if kind=='escape':
        with write(dest/(label+'-last.csv.gz'))as w:
            w.writerow([*COLUMNS,*'victim tick lifecycle source prior reason hp wet ground foeHp gap move20 close4 reach exile back cleanWin'.split()])
            data=analyze(folder,suite,w,names)
        assert any(r['swimmers'] for r in data.values())==(label in ('surface','strand')),label
        for k,r in data.items():r['hitAfter']=int(r['bitesAfter']>0)
    else:
        matches=audit(folder,suite,names)
        keys={k for k,r in matches.items() if r['team']==12 and not r['feral'] and r['style']in ('dry','pour')}
        data=marks(folder,matches,keys,start=1)
        spacing(folder,data)
        assert (sum(r['trials']for r in data.values())>0)==(label in REPLACEMENT),label
    assert len(data)==({'first':372,'fresh':256,'limited':256}[suite] if kind=='escape'else (124 if suite=='first'else 128))
    return data

def compare(kind,suite,records,dest):
    fields=SHARED+MORE[kind]
    first=next(iter(records.values()))
    keys=sorted(first)
    assert all(d.keys()==first.keys() for d in records.values())
    with write(dest/'trials.csv.gz')as w:
        w.writerow([*COLUMNS,'label',*(f for f in fields if f!='lostBy')])
        for k in keys:
            for label,data in records.items():
                w.writerow([*k,label,*(data[k][f]for f in fields if f!='lostBy')])
    with write(dest/'summary.csv.gz')as w:
        w.writerow('from to group n field a b up down mean lo hi'.split())
        for l,m in [('base','candidate'),*(('candidate',x)for x in records if x not in REF)]:
            if l not in records or m not in records:continue
            groups=defaultdict(list)
            for k in keys:
                a,b=(records[t][k].copy()for t in (l,m))
                cut=min(a['tick'],b['tick'])
                for r in a,b:r['lostBy']=sum(t<=cut for t in r['lethal'])
                for group in ('all',k[3],k[4]+'v'+k[6]):groups[group].append((a,b))
            for group,pairs in sorted(groups.items()):
                for f,mean,lo,hi in bootstrap(pairs,fields):
                    x=sum(a[f]for a,b in pairs)
                    y=sum(b[f]for a,b in pairs)
                    up=sum(b[f]>a[f]for a,b in pairs)
                    down=sum(b[f]<a[f]for a,b in pairs)
                    w.writerow([l,m,group,len(pairs),f,x,y,up,down,mean,lo,hi])
                    if group=='all'and f in 'cleanWin deaths lostBy wipe hiddenLast frozenHidden wetHidden cliff maxGap spread'.split():
                        print(kind,suite,l,m,len(pairs),f,x,y,up,down,lo,hi)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('kind',choices=PROFILES)
    p.add_argument('suite',choices=PHASES)
    p.add_argument('labels',nargs='+')
    p.add_argument('--jobs',type=int,default=1)
    p.add_argument('--repeat-jar',type=Path,default=HERE.parents[3]/'releases/TrailFang-3.90.1.jar')
    for name in ('raw','jars','worlds','paper'):p.add_argument('--'+name,type=Path)
    a=p.parse_args()
    assert len(set(a.labels))==len(a.labels) and set(a.labels)<=set(PROFILES[a.kind]+REF)
    if a.raw:
        assert a.jars and a.worlds and a.paper
        for label in a.labels:run(a,a.kind,a.suite,label,select(a.kind,a.suite))
    dest=HERE/a.kind/a.suite
    dest.mkdir(parents=True,exist_ok=True)
    series={lab:read(a.kind,a.suite,lab,dest)for lab in a.labels}
    if len(series)>1:compare(a.kind,a.suite,series,dest)
