"""Disentangle the switch opponent's kit change and return to the guard post.

The opponent always starts in full gear with a sweeping sword. From tick 260
two independent switches can replace the kit and steer towards the original post
through tick 369. The default 'switch' test is the 'both' cell. These are
fresh runs with their own tick log, not reused samples from problem discovery.
"""
import argparse, csv, gzip, json, sys, subprocess
from pathlib import Path
from types import SimpleNamespace
from collections import Counter, defaultdict

from study import HERE, PAPER, META, key, rows, write, digest
from absent import tag, freeze, audit, rivals, SEEDS
from paired import bootstrap
from routes import marks

TOP=HERE/'change'
POLICIES=('both','disarm','return','steady')
LABELS=('base','candidate')
PLAN={name:args for name,args in rivals.matrix('first')
      if args[1]=='switch' and args[2]==12 and args[4]==1}
FIELDS=('cleanWin deaths lostBy wipe dogFall near close retargeted joined tight hold '
        'afterFirst bitesAfter afterReturn returned hidAny escortDeaths dogHits '
        'guardWolfHits escortWolfHits unobserved turned within switched').split()
HEADER=[*META,'tick','policy','pieces','hand','towardPost','gap','nearest','feral','escort']

def check_tick(r,policy):
    t=int(r['tick'])
    assert t>=259 and r['policy']==policy
    unarmed=t>=260 and policy in ('both','disarm')
    assert int(r['pieces'])==(0 if unarmed else 4), r
    assert r['hand']==('WOODEN_SWORD' if unarmed else 'NETHERITE_SWORD'),r
    assert int(r['towardPost'])==int(260<=t<370 and policy in ('both','return')),r
    assert min(int(r['gap']),int(r['nearest']))>=100
    return t

def run(a,policy,label,root):
    raw=a.raw/policy/label
    raw.mkdir(parents=True,exist_ok=True)
    jar=getattr(a,label)
    assert digest(jar)==json.loads((HERE/'rivals/first'/label/'origin.json').read_text())['jar']
    for name,config in PLAN.items():
        z,style,n,i,feral,m=config
        folder=raw/name
        if not folder.exists():
            with (raw/(name+'.log')).open('wb')as f:
                subprocess.run([sys.executable,'-Bu',PAPER/'run.py',a.paper,folder,'--world',a.worlds/f'warm{z}',
                    '--layout',a.worlds/f'find{z}'/'layout.csv','--jar',jar,'--seed',str(SEEDS[z]),
                    '--pattern',style,'--pack',str(n),'--offset',str(i),'--rate','20','--span','880',
                    '--offline','--escort',str(m),'--feral','--change',policy],check=True,stdout=f,stderr=subprocess.STDOUT)
        assert (folder/'change.txt').read_text().strip()==policy
        assert (folder/'lab-change.csv.gz').is_file()
        print(policy,label,name,rivals.validate(folder,a.worlds,jar,config,False),flush=True)
    out=root/label
    if not (out/'origin.json').is_file():
        freeze(root,'first',SimpleNamespace(label=label,raw=raw,worlds=a.worlds,jar=jar),PLAN)
    hashes={}
    with write(out/'decisions.csv.gz') as w:
        w.writerow(HEADER)
        for name,config in PLAN.items():
            source=raw/name/'lab-change.csv.gz'
            hashes[name]=digest(source)
            for r in rows(source):
                assert list(r)==HEADER[:-2]
                check_tick(r,policy)
                w.writerow([*r.values(),*config[4:]])
    hashes['export']=digest(out/'decisions.csv.gz')
    (out/'decisions.json').write_text(json.dumps(hashes,indent=2,sort_keys=True)+'\n',encoding='ascii')

def read(policy,label):
    folder=TOP/policy/'rivals/first'/label
    src=folder/'decisions.csv.gz'
    hashes=json.loads((folder/'decisions.json').read_text())
    assert set(hashes)==set(PLAN)|{'export'} and hashes['export']==digest(src)
    assert json.loads((folder/'origin.json').read_text())['jar']==json.loads(
        (HERE/'rivals/first'/label/'origin.json').read_text())['jar']
    data=audit(folder,'first',PLAN)
    records=marks(folder,data,set(data))
    assert len(records)==62
    ends={}
    for r in rows(src):
        assert list(r)==HEADER
        k=tag(r)
        rec=records[k]
        t=check_tick(r,policy)
        assert t==ends.get(k,258)+1
        ends[k]=t
        if 260<=t<370:
            rec['turned']+=int(r['towardPost'])
            rec['within']+=int(int(r['gap'])<=6000)
            rec['switched']=int(r['pieces']=='0')
    for k,v in records.items():
        last=ends.get(k,258)
        # Terminal death can be reported at next pre-input census.
        assert max(258,v['tick']-1)<=last<=max(258,v['tick']), (k,last,v['tick'])
        if last>=260:assert bool(v['switched'])==(policy in ('both','disarm'))
    print('decisions',policy,label,len(ends),sum(t-258 for t in ends.values()))
    return records

def report(series):
    cells=[(p,l) for p in POLICIES for l in LABELS]
    ref=series[cells[0]]
    assert all(s.keys()==ref.keys() for s in series.values())
    groups={}
    for policy in POLICIES:
        groups[policy]=((policy,'base'),(policy,'candidate'))
    for label in LABELS:
        for u,v in (('steady','disarm'),('return','both'),('steady','return'),('disarm','both')):
            groups[label+'_'+u+'_'+v]=((u,label),(v,label))
    with write(TOP/'effects.csv.gz')as totals, write(TOP/'trials.csv.gz')as details:
        totals.writerow(['contrast','n','field','a','b','up','down','delta','lo','hi'])
        details.writerow([*META,'feral','escort','policy','label',*[f for f in FIELDS if f!='lostBy']])
        for k in sorted(ref):
            for p,l in cells:
                details.writerow([*k,p,l,*(series[p,l][k][f]for f in FIELDS if f!='lostBy')])
        for name,(u,v) in groups.items():
            pairs=[]
            for k in sorted(ref):
                a,b=(series[i][k].copy() for i in (u,v))
                common=min(a['tick'],b['tick'])
                for r in (a,b):r['lostBy']=sum(t<=common for t in r['lethal'])
                pairs.append((a,b))
            for f,d,lo,hi in bootstrap(pairs,FIELDS):
                x=sum(a[f]for a,b in pairs)
                y=sum(b[f]for a,b in pairs)
                up=sum(a[f]<b[f]for a,b in pairs)
                down=sum(a[f]>b[f]for a,b in pairs)
                totals.writerow([name,len(pairs),f,x,y,up,down,d,lo,hi])
                if f in ('cleanWin','deaths','afterFirst'):print(name,f,x,y,'+',up,'-',down,d,lo,hi)

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    for field in ['paper','worlds','raw',*LABELS]:p.add_argument('--'+field,type=Path)
    p.add_argument('--policy',choices=POLICIES,nargs='+',default=POLICIES)
    p.add_argument('--label',choices=LABELS,nargs='+',default=LABELS)
    a=p.parse_args()
    series={}
    for policy in a.policy:
        for label in a.label:
            if a.raw:
                assert a.worlds and a.paper and getattr(a,label)
                run(a,policy,label,TOP/policy/'rivals/first')
            series[policy,label]=read(policy,label)
    if len(series)==len(LABELS)*len(POLICIES):report(series)
