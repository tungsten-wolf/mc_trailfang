"""Check how early two copies of a fight diverged.

The relief experiment cannot change movement during the opening 64 ticks.
The 70-tick delay starts when each guard first acquires this player. A PET
response, steering order or observed position after that gate is not an
independent control. Keep all fights in the headline comparison.
"""
from argparse import ArgumentParser
from collections import defaultdict
from math import dist
from study import HERE,META,rows,write
from frontline import files,roster
from guard_paths import REPLACEMENT
from absent import tag

CUT=64
LABELS=('repeat',*REPLACEMENT)
COLUMNS=[*META,'feral','escort']

def read(args,name):
    path=files(args,name)
    cases,bites,_=roster(path)
    frames=defaultdict(dict)
    ledger=defaultdict(list)
    first={}
    for e in rows(path/'tracks.csv.gz'):
        k=tag(e)
        if k not in cases:continue
        t=int(e['tick'])
        if e['why']=='TRIAL_RELIEF':
            assert name in REPLACEMENT and t>CUT
            first.setdefault(k,t)
        if t>CUT:continue
        slot=int(e['slot'])
        frames[k][t,slot]=tuple(int(e[z]) for z in ('x','y','z','hp','target','wet'))
    for e in rows(path/'hits.csv.gz'):
        k=tag(e)
        if k in cases and int(e['tick'])<=CUT:
            ledger[k].append((*(int(e[f])for f in ('tick','source','victim','damage')),e['type']))
    for k,v in cases.items():
        end=int(v['tick'])
        events=bites[k]
        first_hit=events[0] if events else -1
        assert int(v['firstBite'])==first_hit
        assert sum(t==1 for t,slot in frames[k])==int(v['escort'])+13
        yield k,dict(end=end,open=sorted(ledger[k]),poses=frames[k],first=first_hit,trial=first.get(k,-1),
            quiet=max(b-a for a,b in zip([0]+events,events+[end])),
            opening=sum(t<=CUT for t in events),later=sum(t>CUT for t in events),
            won=int(int(v['enemyDead']) and not int(v['environmentKills'])),d=int(v['deaths']))

def probe(a,b):
    # Compare the actual positions in the files (milli-blocks), not just pads.
    x,y=a['poses'],b['poses']
    start=max(dist(x[k][:3],y[k][:3]) for k in x if k[0]==1)
    delta=sorted(t for t,i in x.keys()|y.keys() if x.get((t,i))!=y.get((t,i)))
    return dict(maxInitial=round(start,4),sameStart=int(start==0),sameFrames=int(not delta),
        split=delta[0] if delta else -1,sameDamage=int(a['open']==b['open']),
        sameBite=int((a['first'] if a['opening'] else 0)==(b['first'] if b['opening'] else 0)),
        observed=int(b['trial']>0))

def report(args):
    ref=dict(read(args,'candidate'))
    inc='end first trial quiet opening later won d'.split()
    split='maxInitial sameStart sameFrames split sameDamage sameBite observed'.split()
    out=HERE/'ledge'/args.suite
    out.mkdir(exist_ok=True,parents=True)
    with write(out/'openings.csv.gz')as table,write(out/'initial.csv.gz')as sums:
        table.writerow([*COLUMNS,'treatment',*split,*[x+'_'+k for x in ('ref','trial')for k in inc]])
        sums.writerow(['label','group','n','metric','base','test','up','down'])
        for lab in args.labels:
            arm=dict(read(args,lab))
            assert ref.keys()==arm.keys()
            groups=defaultdict(list)
            for k in sorted(ref):
                x,y=ref[k],arm[k]
                flags=probe(x,y)
                table.writerow([*k,lab,*(flags[f]for f in split),*(m[f]for m in(x,y)for f in inc)])
                groups['all'].append((x,y))
                for f in ('sameStart','sameFrames','sameDamage','sameBite','observed'):
                    if flags[f]:groups[f].append((x,y))
                if not flags['sameDamage']:groups['differentDamage'].append((x,y))
            for group,g in groups.items():
                for f in ('won','d','opening','later','quiet'):
                    sums.writerow([lab,group,len(g),f,sum(x[f]for x,y in g),sum(y[f]for x,y in g),
                            sum(x[f]<y[f]for x,y in g),sum(x[f]>y[f]for x,y in g)])
            for name,g in groups.items():
                print(lab,name,len(g),'won',sum(x['won']for x,y in g),sum(y['won']for x,y in g),
                       'lost',sum(x['d']for x,y in g),sum(y['d']for x,y in g))

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('suite',choices=['first','fresh','limited'])
    p.add_argument('labels',choices=LABELS,nargs='+')
    args=p.parse_args()
    assert len(set(args.labels))==len(args.labels)
    report(args)
