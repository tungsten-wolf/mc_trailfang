"""Measure one or four simultaneous pack fights on an otherwise isolated lab.
Always run the two releases serially. Keep the subset of lanes and the
tick interval identical within each pair, including any early termination.
"""
from argparse import ArgumentParser
from collections import defaultdict
from itertools import product
from pathlib import Path
from statistics import median
from math import ceil
import json,sys,subprocess
from study import HERE,PAPER,rows,write,digest
from absent import SEEDS,sites

LABELS=('base','candidate')
VERS=('3.90.0','3.90.1')
FIELDS=('server','ai')
DATA=HERE/'duration'
TEAMS=(6,12)
WORLDS=(2,3,4,5)
LANES={1:'s01',4:'s01,s02,s03,s04'}
MAX=440
SKIP=40

def matrix():
    # The version going first flips at each seed for every team / stress level.
    for j,(copies,n,style)in enumerate(product((1,4),TEAMS,('dry','pour'))):
        for world in WORLDS:
            first=(j+world)%2
            key=f'w{world}-{copies}-{n}-{style}'
            for i in (first,1-first):
                yield key,LABELS[i],(world,copies,n,style,i==first)

def version(label):
    return json.loads((HERE/'sides'/label/'source.json').read_text())['jar']

def start(p,key,label,case):
    world,copies,n,style,opening=case
    out=p.raw/key/label
    if out.is_dir():return out
    jar=p.releases/('TrailFang-'+VERS[LABELS.index(label)]+'.jar')
    assert digest(jar)==version(label)
    out.parent.mkdir(exist_ok=True,parents=True)
    with (out.parent/(label+'.log')).open('wb')as f:
        subprocess.run([sys.executable,'-Bu',PAPER/'run.py',p.paper,out,'--world',p.worlds/f'warm{world}',
                 '--layout',p.worlds/f'find{world}'/'layout.csv','--jar',jar,'--seed',str(SEEDS[world]),
                 '--pattern',style,'--pack',str(n),'--escort',str(n),'--support','fight','--offset','10',
                 '--rate','20','--span',str(MAX),'--timing','--lanes',LANES[copies]],
                 stdout=f,stderr=subprocess.STDOUT,check=True)
    return out

def capture(path,case,label):
    world,copies,n,style,opening=case
    assert (path/'jar.sha256').read_text().strip()==version(label)
    layout=sites('first'if world<4 else 'fresh')/(str(SEEDS[world])+'-layout.csv')
    assert (path/'layout.sha256').read_text().strip()==digest(layout)
    assert (path/'support.txt').read_text().strip()=='fight 0 20'
    assert not (path/'pack-armor.txt').exists()and not (path/'absence.txt').exists()
    result=list(rows(path/'lab-results.csv'))
    assert len(result)==copies and {r['area']for r in result}==set(LANES[copies].split(','))
    for e in result:
        assert (int(e['seed']),int(e['team']),int(e['escort']),e['style'],int(e['run']))==(SEEDS[world],n,n,style,10)
        assert not any(int(e[f])for f in ('invalid','guardOnGuard','escortOnEscort','afterOwner'))
        assert e['helper']=='1'and e['barding']=='0' and 1<int(e['tick'])<=MAX
        assert int(e['checked'])>0 and int(e['escortChecks'])>0
    meta=dict(world=world,lanes=copies,team=n,style=style,first=opening,jar=version(label),
              end={e['area']:int(e['tick']) for e in result},
              hashes={k:digest(path/('lab-'+k+'.csv')) for k in ('results','timing')})
    sample=[]
    for r in rows(path/'lab-timing.csv'):
        assert int(r['tick'])==len(sample)+1 and int(r['cycle'])==copies and r['scene']==style
        values=tuple(int(r[k+'Nanos'])for k in FIELDS)
        assert min(values)>=0
        sample.append(values)
    assert len(sample)==max(meta['end'].values())-1
    assert sum(v[0] for v in sample)>0 and sum(v[1] for v in sample)>0
    return meta,sample

def freeze(args):
    manifest={}
    series={}
    for key,label,case in matrix():
        path=start(args,key,label,case)
        metadata,values=capture(path,case,label)
        manifest[key+'/'+label]=metadata
        series[key,label]=values
        print('ok',key,label,len(values),flush=True)
    DATA.mkdir(parents=True,exist_ok=True)
    dest=DATA/'ticks.csv.gz'
    with write(dest) as w:
        w.writerow(['match','version','tick','serverNanos','aiNanos'])
        for (key,label),values in series.items():
            for i,row in enumerate(values,1):w.writerow([key,label,i,*row])
    meta=dict(runs=manifest,ticks=digest(dest),rate=20,limit=MAX)
    (DATA/'origin.json').write_text(json.dumps(meta,sort_keys=True,indent=2)+'\n',encoding='ascii')

def read():
    origin=json.loads((DATA/'origin.json').read_text())
    assert origin['rate']==20 and origin['limit']==MAX
    assert origin['ticks']==digest(DATA/'ticks.csv.gz')
    runs=origin['runs']
    data=defaultdict(list)
    sequence=[]
    for e in rows(DATA/'ticks.csv.gz'):
        k=e['match'],e['version']
        s=data[k]
        if not s:sequence.append(k)
        assert int(e['tick'])==1+len(s)
        s.append((int(e['serverNanos']),int(e['aiNanos'])))
        assert min(s[-1])>=0
    assert len(runs)==len(data)==len(list(matrix()))
    assert sequence==[(k,v)for k,v,_ in matrix()]
    for key,label,(world,copies,n,style,first)in matrix():
        meta=runs[key+'/'+label]
        assert (world,copies,n,style,first)==tuple(meta[k]for k in ('world','lanes','team','style','first'))
        assert meta['jar']==version(label) and len(meta['end'])==copies
        assert len(data[key,label])==max(meta['end'].values())-1<MAX
    return data,runs

def ms(n):return round(n/1e6,4)
def summarize(values):
    assert values
    stats=[]
    for i in (0,1):
        sample=sorted(z[i]for z in values)
        stats.extend([ms(median(sample)),ms(sample[ceil(.95*len(sample))-1]),ms(sample[-1])])
    return stats+[sum(z[0]>=50_000_000 for z in values)]
def report():
    data,runs=read()
    rowsByPool=defaultdict(list)
    columns=['serverMedian','serverP95','serverMax','aiMedian','aiP95','aiMax','server50']
    # All selected battles still in progress. A tick ends before the probe reads
    # its duration, so t must be strictly less than both earliest finish ticks.
    with write(DATA/'per-run.csv.gz')as w:
        w.writerow(['match','version','lanes','team','world','style','first','end','ticks',*columns])
        for key,label,(world,copies,n,style,first)in matrix():
            stop=min(t for v in LABELS for t in runs[key+'/'+v]['end'].values())-1
            assert stop>SKIP,(key,stop)
            part=data[key,label][SKIP:stop]
            assert len(part)==stop-SKIP
            stats=summarize(part)
            w.writerow([key,label,copies,n,world,style,int(first),stop,len(part),*stats])
            rowsByPool[copies,n,label].append((len(part),*stats))
    with write(DATA/'summary.csv.gz')as w:
        w.writerow(['lanes','team','version','runs','ticks',*columns])
        for key,group in sorted(rowsByPool.items()):
            assert len(group)==2*len(WORLDS)
            stats=[round(median(q),4)for q in list(zip(*group))[1:-1]]
            row=[*key,len(group),sum(q[0]for q in group),*stats,sum(q[-1]for q in group)]
            print(*row)
            w.writerow(row)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('--releases',type=Path,default=HERE.parents[3]/'releases')
    for name in ('paper','worlds','raw'):p.add_argument('--'+name,type=Path)
    p.add_argument('--pilot',action='store_true',help='only run the first pair in a fresh directory')
    a=p.parse_args()
    if any((a.raw,a.worlds,a.paper,a.pilot)):
        if not all((a.raw,a.worlds,a.paper)):p.error('need --paper --worlds --raw')
        if a.pilot:
            for key,label,case in list(matrix())[:2]:
                info,sample=capture(start(a,key,label,case),case,label)
                print('pilot',key,label,info['end'],len(sample))
            raise SystemExit()
        freeze(a)
    report()
