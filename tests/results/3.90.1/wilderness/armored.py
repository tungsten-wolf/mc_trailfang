"""Owner logout with armored wolves on one side or both sides.
Write trials only when explicit Paper input paths were given. All groups
are pairs at the same seed, location, team sizes, mode and player script.
"""
from argparse import ArgumentParser
from collections import defaultdict
from math import dist
from pathlib import Path
from types import SimpleNamespace
import json,subprocess,sys
from study import HERE,PAPER,META,rows,write,digest
from absent import audit,freeze,rivals,tag
from coat_audit import MODES,COUNTS
from paired import strata

HOME=HERE/'armored'
PROTOTYPES=('reserve','shelter','combined','watchstrike','dutystrike')
ARMIES=('plain',*MODES,'repeat',*PROTOTYPES)
OUTCOMES='cleanWin enemyDead deaths wipe unobserved escortDeaths bites bitesAfter hidAny returned struckAgain both'.split()
FIELDS=OUTCOMES+'tick enemyHp wolfHp escortHp guardWolfHits escortWolfHits dogHits ports escortTeleports stuck wet pour empty guardPlayerHits'.split()+COUNTS
TESTS='cleanWin deaths lostBy wipe escortDeaths both bites bitesAfter hidAny struckAgain guardBreaks escortBreaks'.split()

def protection(name):
    return '' if name=='plain' else name if name in MODES else 'both'

def plans(suite):
    return dict(rivals.matrix(suite))

def camp(suite,name):
    return HERE/'rivals'/suite/'candidate'if name=='plain'else HOME/'rivals'/suite/name

def reference(name):
    if name in PROTOTYPES:
        pairs=(line.split()for line in (HERE/'plating.sha256').read_text(encoding='ascii').splitlines())
        return {n:h for h,n in pairs}[name]
    return json.loads((HERE/'rivals/first/candidate/origin.json').read_text(encoding='ascii'))['jar']

def run(args,name):
    if name=='plain':return
    suite=args.suite
    dst=camp(suite,name)
    if (dst/'origin.json').exists():return
    armor=protection(name)
    jar=args.jars/('team-plating-'+name+'.jar') if name in PROTOTYPES else args.jar
    assert digest(jar)==reference(name)
    raw=args.raw/suite/name
    order=sorted(plans(suite),key=lambda s:(0 if '-12-12-'in s else 1,s))
    subprocess.run([sys.executable,'-Bu',PAPER/'rivals.py',args.paper,args.worlds,jar,raw,*order,
                    '--pack-armor',armor,'--suite',suite,'--jobs',str(args.jobs)],check=True)
    return freeze(dst.parent,suite,SimpleNamespace(raw=raw,worlds=args.worlds,jar=jar,label=name,armor=armor))

def read(suite,name,loaded=None):
    folder=camp(suite,name)
    origin=json.loads((folder/'origin.json').read_text(encoding='ascii'))
    assert origin['jar']==reference(name) and origin.get('armor','')==protection(name)
    data=audit(folder,suite) if loaded is None else loaded
    assert len(data)==(744 if suite=='first'else 512)
    for k,r in data.items():
        if name=='plain':r.update({f:0 for f in COUNTS})
        r['initial']={}
    for event in rows(folder/'tracks.csv.gz'):
        if event['tick']!='1':continue
        r=data[tag(event)]
        i=int(event['slot'])
        assert i not in r['initial']
        r['initial'][i]=tuple(int(event[f])for f in ('x','y','z'))
    for r in data.values():assert set(r['initial'])==set(range(-1,r['team']+r['escort']))
    return data

def compare(suite,arms,out):
    dst=HOME/suite
    dst.mkdir(exist_ok=True,parents=True)
    ref=arms['plain']
    assert all(set(ref)==set(v)for v in arms.values())
    if out:
        with write(dst/'games.csv.gz')as w:
            w.writerow([*META,'feral','escort','variant','movedSlots','maxDelta',*FIELDS])
            for k,v in sorted(ref.items()):
                for label,d in arms.items():
                    a=d[k]
                    changes=[dist(p,a['initial'][i])for i,p in v['initial'].items()]
                    w.writerow([*k,label,sum(x>0 for x in changes),round(max(changes),4),*(a[f]for f in FIELDS)])
    contrasts=[('plain',x)for x in MODES]+[('guard','both'),('escort','both')]+[('both',x)for x in ('repeat',*PROTOTYPES)]+[('repeat',x)for x in PROTOTYPES]
    results=[]
    for a,b in contrasts:
        if a not in arms or b not in arms:continue
        groups=defaultdict(list)
        for k in sorted(ref):
            x,y=arms[a][k].copy(),arms[b][k].copy()
            cut=min(x['tick'],y['tick'])
            for z in (x,y):z['lostBy']=sum(t<=cut for t in z['lethal'])
            for kind in ('all',k[3]):
                groups[k[5],kind,'*','*'].append((k[:2],x,y))
            groups[k[5],'all',k[4],k[6]].append((k[:2],x,y))
        for (feral,kind,n,m),g in sorted(groups.items()):
            if kind=='all' and n=='*':
                print(suite,a,b,'feral',feral,len(g),' '.join(f"{f}={sum(x[f]for k,x,y in g)}>{sum(y[f]for k,x,y in g)}"for f in TESTS))
            if out:
                for entry in strata(g,TESTS):results.append([a,b,feral,kind,n,m,*entry])
    if out:
        with write(dst/'comparisons.csv.gz')as w:
            w.writerow('a b feral style team escort pairs sites event old new up down mean low high'.split())
            w.writerows(results)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--suite',choices=('first','fresh','limited'),default='first')
    p.add_argument('--labels',nargs='+',choices=ARMIES,default=['plain',*MODES])
    p.add_argument('--jobs',type=int,default=1)
    for field in ('raw','paper','worlds','jar','jars'):p.add_argument('--'+field,type=Path)
    p.add_argument('--export',action='store_true',help='write games and comparisons for these completed conditions')
    args=p.parse_args()
    inputs=(args.raw,args.paper,args.worlds,args.jar,args.jars)
    if any(inputs)and not all(inputs):p.error('Pass all Paper input paths or none')
    if args.export and (not set(MODES)<=set(args.labels)or 'plain' not in args.labels):
        p.error('--export requires the four standard armor conditions')
    arms={}
    for label in dict.fromkeys(args.labels):
        loaded=run(args,label) if all(inputs) else None
        arms[label]=read(args.suite,label,loaded)
    if 'plain' in arms:compare(args.suite,arms,args.export)
