"""Test whether small guard groups leave a vulnerable handler at the same time.

The screening sample deliberately enriches the cases that failed in the main
test. Never pool it with the main results or with later confirmation.
"""
import argparse,csv,sys,subprocess,json
from collections import defaultdict
from pathlib import Path
from types import SimpleNamespace
from freeze import HERE,RUNNER,collect,digest,writer,read
from metrics import data
from shielding import KINDS,recorded

SELF=Path(__file__).resolve()
ROOT=HERE/'small'
ORIGINAL=('base','candidate')
DISABLE=('shore','relay','bank','rear')
PROBES=(*ORIGINAL,'repeat',*DISABLE,*KINDS)
# Same lane order for all arms, independent movement offsets per sample.
SAMPLES={'probe':(16,8,[3],100),'next':(32,12,[1,3],100),'full':(48,8,[1,3,6,12],100),
         'live':(64,8,[3],20)}
FIELDS='ownerKill byOwner hurtOwner ownerFullHit deaths lostBy wipe cleanWin stalledWet byBite bitesAll deadFirst bothAlive'.split()

def plans(sizes):
    # Keep feral guards separate. This setting is global for a Paper instance.
    for n in sizes:
        yield 'g'+str(n),[f'FLOOD_{zone}_{move}_{policy}_{n}_{gear}'
                   for line in ('PLAIN RAID PLATE DRY STREAM CYCLE',
                                'PLAIN KITE PLATE FEET',
                                'STAIR BACK PLATE STREAM',
                                'PLAIN KITE HEAVY DRY STREAM',
                                'PLAIN KITE COAT STREAM',
                                'PLAIN PUSH IRON CYCLE')
                   for zone,move,gear,*tests in [line.split()] for policy in tests]
        yield 'w'+str(n),[f'FLOOD_PLAIN_{move}_{policy}_{n}_HEAVY_NEAR'
                  for move in ('HUNT','SWAP','TRAP') for policy in ('DRY','STREAM')]

def fingerprint(label):
    if label=='repeat':label='candidate'
    if label=='base':
        return json.loads((HERE/label/'origin.json').read_text())['jar']
    if label=='candidate':label='full'
    if label in DISABLE or label=='full':
        return {n:d for d,n in (s.split()for s in (HERE/'controls.sha256').read_text().splitlines())}[label]
    return recorded()[label]

def launch(a,label,jar,raw):
    start,n,sizes,rate=SAMPLES[a.sample]
    assert digest(jar)==fingerprint(label)
    raw.mkdir(parents=True,exist_ok=True)
    for key,scenes in plans(sizes):
        out=raw/key
        if not out.exists():
            with (raw/(key+'-run.log')).open('ab')as f:
                subprocess.run([sys.executable,'-Bu',a.run,a.paper,jar,out,','.join(scenes),
                    '--repeat',str(n),'--rate',str(rate),'--offset',str(start),'--cycles','1','--trace'],
                    check=True,stdout=f,stderr=subprocess.STDOUT)
        assert (out/'jar.sha256').read_text().strip()==digest(jar)
        records=list(read(out/'trials.csv'))
        assert len(records)==len(scenes)*n
        assert {(r['scene'],int(r['run']))for r in records}=={(s,r)for s in scenes for r in range(start,start+n)}
        print(label,key,len(records),flush=True)
    dest=ROOT/a.sample/label
    if not dest.exists():
        collect(SimpleNamespace(out=dest,jar=jar,raw=[raw],runner=SELF,groups=None,sizes=sizes,offset=start,n=n))

def verified(sample,label):
    root=ROOT/sample/label
    manifest=json.loads((root/'origin.json').read_text())
    start,n,sizes,rate=SAMPLES[sample]
    assert manifest['jar']==fingerprint(label)
    assert [manifest[k]for k in ('offset','count','sizes')]==[start,n,sizes]
    assert manifest['batches'].keys()==dict(plans(sizes)).keys()
    matches=data(root,SELF)
    assert len(matches)==15*n*len(sizes)
    for k,r in matches.items():
        assert r['duty'] in ('GUARD','NEAR') and r['team']in sizes
        assert r['hitsLog'][0][:3]==(1,-2,-1)
        assert r['hurtOwner']==r['ownerAfter']
        r['bothAlive']=int(not r['ownerKill']and not r['wipe'])
        r['deadFirst']=int(r['ownerKill'] and not r['deaths'])
    return matches

def compare(sample,trials):
    labels=list(trials)
    keys=sorted(trials[labels[0]])
    dest=ROOT/sample
    assert all(set(d)==set(keys)for d in trials.values())
    with writer(dest/'paired.csv.gz','old new batch scene run cut'.split()+[s+'.'+f for s in 'ab'for f in FIELDS])as pairs, \
            writer(dest/'summary.csv.gz','old new team condition n field a b more fewer'.split())as totals:
        for l in ORIGINAL:
            for m in labels:
                if m==l or m=='base' or l not in trials:continue
                groups=defaultdict(list)
                for k in keys:
                    a,b=trials[l][k].copy(),trials[m][k].copy()
                    cutoff=min(a['until'],b['until'])
                    for x in (a,b):
                        x['lostBy']=sum(t<=cutoff for t in x['last'])
                        x['byOwner']=sum(1<t<=cutoff and v==-2 for t,v,h,d in x['hitsLog'])
                        x['byBite']=sum(t<=cutoff and v==-1 and h>=0 for t,v,h,d in x['hitsLog'])
                    pairs.writerow([l,m,*k,cutoff,*(r[f]for r in (a,b) for f in FIELDS)])
                    for style in ('all',a['duty'],a['style'],'dry'if a['policy']=='DRY'else 'wet'):
                        groups[a['team'],style].append((a,b))
                for (n,style),group in sorted(groups.items()):
                    for f in FIELDS:
                        aa,bb=(sum(pair[i][f]for pair in group)for i in (0,1))
                        up=sum(q[f]>p[f]for p,q in group)
                        down=sum(q[f]<p[f]for p,q in group)
                        totals.writerow([l,m,n,style,len(group),f,aa,bb,up,down])
                        if style=='all'and l=='candidate'and f in ('ownerKill','lostBy','wipe','byOwner','cleanWin'):
                            print(m,n,len(group),f,aa,bb,up,down)

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('sample',choices=SAMPLES)
    p.add_argument('labels',nargs='+',choices=PROBES)
    p.add_argument('--run',type=Path,default=RUNNER.with_name('run.py'))
    p.add_argument('--paper',type=Path)
    p.add_argument('--jars',type=Path)
    p.add_argument('--releases',type=Path,default=HERE.parents[3]/'releases')
    p.add_argument('--raw',type=Path)
    a=p.parse_args()
    assert len(set(a.labels))==len(a.labels)
    trials={}
    for label in a.labels:
        if a.raw:
            assert a.jars and a.paper
            if label in ORIGINAL or label=='repeat':
                jar=a.releases/('TrailFang-3.90.0.jar'if label=='base'else 'TrailFang-3.90.1.jar')
            else:
                jar=a.jars/(('team-ctrl'if label in DISABLE else 'team-smallctrl-')+label+'.jar')
            launch(a,label,jar,a.raw/a.sample/label)
        trials[label]=verified(a.sample,label)
    if len(trials)>1:compare(a.sample,trials)
