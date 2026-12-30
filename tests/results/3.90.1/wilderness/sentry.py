"""Look at re-engagement separately from surviving and merely reacquiring a foe.

All direct comparisons use the same seed, area, team sizes and script.
First = original switch trials with real owner logout and enemy escorts.
Fresh / limited = new worlds with or without the opponent's aim limits.
There the 'wild' condition keeps the enchanted gear for the full fight.
"""
from collections import defaultdict
from argparse import ArgumentParser
from pathlib import Path
from types import SimpleNamespace
import json,subprocess,sys
from study import HERE,PAPER,META,write,digest
from absent import rivals,freeze,audit
from paired import bootstrap
from routes import marks

ROOT=HERE/'sentry'
OLD=('base','candidate')
MAIN=('signal','spacing','rally')
KINDS=OLD+MAIN
FIELDS=('cleanWin deaths lostBy wipe unobserved escortDeaths bites bitesAfter returned struckAgain '
        'retargeted joined hitAfter close near fit hiddenFit under12 focusPeak reachPeak '
        'hold cliff dogFall drown lava ports stuck guardWolfHits escortWolfHits hidAny hid empty tick').split()

def plan(suite):
    kinds={'switch'}if suite=='first'else {'wild','switch'}
    return {name for name,(_,kind,n,i,feral,m)in rivals.matrix(suite,full=True)
            if kind in kinds and feral}

def folder(suite,label):
    if suite=='first' and label in OLD:return HERE/'rivals'/suite/label
    return ROOT/'rivals'/suite/label

def expected(label):
    if label in OLD:return json.loads((HERE/'rivals/first'/label/'origin.json').read_text())['jar']
    hashes={m:h for h,m in (line.split()for line in (HERE/'rally.sha256').read_text().splitlines())}
    return hashes[label]

def run(a,label,names):
    suite=a.suite
    dest=folder(suite,label)
    if (dest/'origin.json').is_file()or suite=='first' and label in OLD:return
    raw=a.raw/suite/label
    releases={'base':'TrailFang-3.90.0.jar','candidate':'TrailFang-3.90.1.jar'}
    jar=a.releases/releases[label] if label in releases else a.jars/('team-'+label+'.jar')
    assert digest(jar)==expected(label)
    subprocess.run([sys.executable,'-Bu',PAPER/'rivals.py',a.paper,a.worlds,jar,raw,*sorted(names),
                    '--suite',suite,'--jobs',str(a.jobs),'--strong'],check=True)
    freeze(dest.parent,suite,SimpleNamespace(label=label,raw=raw,worlds=a.worlds,jar=jar),names)

def read(suite,label):
    src=folder(suite,label)
    assert json.loads((src/'origin.json').read_text())['jar']==expected(label)
    records=audit(src,suite,None if suite=='first' and label in OLD else plan(suite))
    keep={k for k,r in records.items()if r['feral']==1 and r['style']in ('wild','switch')}
    assert len(keep)==(124 if suite=='first'else 256)
    result=marks(src,records,keep)
    for k,v in result.items():
        assert v['fit']>=v['hiddenFit'] and v['fit']>=v['under12']
        assert max(v['fit'],v['focusPeak'],v['reachPeak'])<=v['team']
    return result

def comparison(suite,series):
    labels=list(series)
    dest=ROOT/suite
    dest.mkdir(parents=True,exist_ok=True)
    assert all(set(m)==set(series[labels[0]]) for m in series.values())
    keys=sorted(series[labels[0]])
    with write(dest/'frames.csv.gz') as w:
        w.writerow([*META,'feral','escort','label',*(f for f in FIELDS if f!='lostBy')])
        for k in keys:
            for label,d in series.items():
                w.writerow([*k,label,*(d[k][f]for f in FIELDS if f!='lostBy')])
    if suite=='first' and set(OLD)<=series.keys():
        with write(dest/'discovery.csv.gz')as w:
            w.writerow(['n','formerWin','nowWin','nCases','label',*(f for f in FIELDS if f!='lostBy')])
            for n in ('6','12'):
                for a in (1,0):
                    for b in (1,0):
                        sub=[k for k in keys if k[4]==n and series['base'][k]['cleanWin']==a and series['candidate'][k]['cleanWin']==b]
                        for lab in OLD:
                            w.writerow([n,a,b,len(sub),lab,*(sum(series[lab][k][f]for k in sub)for f in FIELDS if f!='lostBy')])
        print('discovery',dest/'discovery.csv.gz')
    with write(dest/'comparisons.csv.gz') as w:
        w.writerow(['from','to','style','n','pairs','field','a','b','up','down','delta','lo','hi'])
        for a,b in [('base','candidate'),*(('candidate',z)for z in labels if z not in OLD)]:
            if not {a,b}<=series.keys():continue
            groups=defaultdict(list)
            for k in keys:
                x,y=series[a][k].copy(),series[b][k].copy()
                for q in (x,y):q['lostBy']=sum(t<=min(x['tick'],y['tick'])for t in q['lethal'])
                for n in (k[4],'any'):groups[k[3],n].append((x,y))
            for (s,n),group in sorted(groups.items()):
                for f,d,lo,hi in bootstrap(group,FIELDS):
                    x=sum(p[f]for p,q in group)
                    y=sum(q[f]for p,q in group)
                    up=sum(q[f]>p[f]for p,q in group)
                    down=sum(q[f]<p[f]for p,q in group)
                    w.writerow([a,b,s,n,len(group),f,x,y,up,down,d,lo,hi])
                    if n!='any'and f in ('cleanWin','deaths','wipe','hitAfter','focusPeak'):
                        print(a,b,s,n,len(group),f,x,y,up,down,d,lo,hi)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--suite',choices=('first','fresh','limited'),default='first')
    p.add_argument('--labels',choices=KINDS,nargs='+',default=KINDS)
    for f in ('raw','paper','worlds','jars'):p.add_argument('--'+f,type=Path)
    p.add_argument('--releases',type=Path,default=HERE.parents[3]/'releases')
    p.add_argument('--jobs',type=int,default=1)
    a=p.parse_args()
    if a.raw:
        assert a.paper and a.worlds and a.jars
        for mode in a.labels:run(a,mode,plan(a.suite))
    if len(a.labels)>1:comparison(a.suite,{lab:read(a.suite,lab)for lab in a.labels})
    else:read(a.suite,a.labels[0])
