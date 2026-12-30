"""Read-only analysis of guard reach, attack clocks and terrain, at server tick resolution.

Each living wolf contributes a single sample at the end of the player's turn.
These are opportunities observed by the probe. Vanilla motion between that and
the wolf's turn can change the picture. Hits come from damage events.
"""
import argparse, csv, gzip, hashlib, json, shutil, subprocess, sys, itertools, math, statistics
from concurrent.futures import ThreadPoolExecutor
from study import write
from collections import Counter,defaultdict
from itertools import groupby
from pathlib import Path

HERE=Path(__file__).resolve().parent
CATEGORIES='safe unreachable waiting unassigned cool ready'.split()
def read(path):
    with (gzip.open if path.suffix=='.gz' else open)(path,'rt',encoding='ascii',newline='')as f:
        yield from csv.DictReader(f)
def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def numbers(r):
    return {k:int(v) if k not in ('area','style','outcome','why','pause') else v for k,v in r.items()}

def scan(signals,records,events):
    data={r['area']:numbers(r) for r in records}
    result={place:Counter() for place in data}
    history=defaultdict(list)
    last_hit={}
    for h in events:
        s=h['area']
        t,v,a=int(h['tick']),int(h['victim']),int(h['source'])
        if v>=0 and a==-1:history[s,t].append(v)
        if v==-1 and a>=0:
            history[s,t].append(-1-a)
            if last_hit.get(s):
                elapsed=t-last_hit[s]
                result[s]['intervals']+=1
                result[s]['gapOver30']+=int(elapsed>30)
                result[s]['gapOver60']+=int(elapsed>60)
                result[s]['longGap']=max(result[s]['longGap'],elapsed)
                result[s]['excessTicks']+=max(0,elapsed-10)
                result[s]['chain']+=int(elapsed<=12)
            last_hit[s]=t
        if v==-2 and a==-1 and t>1:result[s]['enemyOwner']+=1
    streak=Counter()
    last_atom=Counter()
    for (area,tick),items in groupby(signals,lambda r:(r['area'],int(r['tick']))):
        frames=[numbers(v) for v in items]
        r=result[area]
        assert len(frames)==len(set(a['slot']for a in frames))<=data[area]['team']
        assert last_atom[area]+1==tick
        last_atom[area]=tick
        r['observed']+=1
        r['checks']+=len(frames)
        engaged=[x for x in frames if x['reach']]
        sword=[x for x in frames if x['sword']]
        targeted=[x for x in engaged if x['target']]
        live=[x for x in targeted if not x['wait']]
        e=frames[0]
        if not engaged:phase='unreachable' if sword else 'safe'
        elif e['grace']:phase='waiting'
        elif not targeted:phase='unassigned'
        elif not live:phase='cool'
        else:phase='ready'
        r[phase]+=1
        if phase=='unreachable':
            streak[area]+=1
            r['longest']=max(r['longest'],streak[area])
            if any(x['wet']for x in sword):r['wetGap']+=1
            if any(x['placed']for x in sword):r['bucketGap']+=1
            if any(x['wet'] and x['speed']<100 for x in sword):r['pinnedGap']+=1
            if all(x['xz']>1900 for x in sword):r['flatGap']+=1
            elif all(x['d']>1900 for x in sword):r['heightGap']+=1
            else:r['blindGap']+=1
            if e['cool']>=900:r['fullSword']+=1
            if e['ownerGap']<4500:r['beside']+=1
            if e['grace']:r['protectedGap']+=1
        else:streak[area]=0
        if engaged:
            r['contact']+=1
            if len(engaged)>=2:r['overlap']+=1
            if len(live)>1 and not e['grace']:r['surplus']+=1
        if e['grace']:r['allGrace']+=1
        elif not engaged:
            r['openDry' if not sword else 'openGap']+=1
        if live and e['grace']>0:r['notYet']+=1
        if sword and all(x['wet']for x in sword):r['allWetAtBlade']+=1
        if e['rush']:r['rushTicks']+=1
        if e['ownerGap']<4500:r['ownerNear']+=1
        if e['ownerGap']<4500 and not engaged:r['ownerBare']+=1
        for x in frames:
            if x['attempt']:r['coolStarts']+=1
            if x['wait']==0 and x['reach'] and x['target']:r['available']+=1
            if x['pause']!='-':r['pause'+x['pause']]+=1
            if x['sword'] and not x['reach']:
                r['gaps']+=1
                if x['wet']:r['soaked']+=1
                if x['speed']<100:r['still']+=1
        for hit in history[area,tick+1]:
            # For timing, use the previous frame, before the next swing.
            if hit>=0:
                r['incoming']+=1
                if not engaged:r['noCounter']+=1
                if not any(x['slot']!=hit and x['d']<=3400 for x in frames):r['isolated']+=1
                if not any(x['slot']!=hit and x['reach']for x in frames):r['noMate']+=1
        if phase=='ready' and not any(y<0 for y in history[area,tick]+history[area,tick+1]):r['passed']+=1
    for place,r in result.items():
        v=data[place]
        assert r['checks']==v['checked']
        assert r['observed'] in (v['tick'],v['tick']-1)
        r['firstBite']=v['firstBite']
        assert sum(r[k]for k in CATEGORIES)==r['observed']
        assert r['unreachable']==r['flatGap']+r['heightGap']+r['blindGap']
        assert r['contact']==sum(r[k]for k in CATEGORIES[2:])
        r['won']=int(v['enemyDead'] and not v['environmentKills'])
        r['held']=int(not v['ownerDead'] and v['deaths']<v['team'])
        r['wipe']=int(v['deaths']==v['team'])
        for key in ['tick','deaths','ownerDead','enemyDead','ownerHits','bites','biteDamage','dogHits','sweeps',
                    'dogDamage','splashHits','stuck','flowStuck','pour','dogFall','drown','lava','ownerWalk','enemyWalk']:
            r[key]=v[key]
    return result

def local(folder):
    return scan(read(folder/'lab-windows.csv.gz'),list(read(folder/'lab-results.csv')),read(folder/'lab-hits.csv.gz'))

def quick(folders):
    cols='observed contact unreachable pinnedGap waiting cool ready passed bites dogHits deaths wipe ownerDead won held'.split()
    print('n',' '.join(cols))
    for folder in folders:
        if not (folder/'lab-windows.csv.gz').is_file() or not (folder/'lab-results.csv').is_file():continue
        data=local(folder)
        r=sum(data.values(),Counter())
        print(folder.parent.name+'/'+folder.name,len(data),*[r[k]for k in cols])


PAPER=HERE.parents[2]/'paper/wilderness/run.py'
ORDER=['std','slow','iron','ironslow']

def matrix():
    for n,profile,case in itertools.product([6,12],ORDER,['pour','dry']):
        name=f'2-{n}-{profile}-{case}-10'
        yield name,(n,'iron' if 'iron' in profile else 'netherite',int('slow' in profile),case)
def check(folder,jar,layout,name,config):
    n,armor,slow,case=config
    assert (folder/'jar.sha256').read_text().strip()==sha(jar)
    assert (folder/'layout.sha256').read_text().strip()==sha(layout)
    assert (folder/'inspection.txt').read_text().split()==[armor,str(slow),'78']
    logs=(folder/'server.log').read_text(encoding='utf-8',errors='ignore')
    assert 'RIDGE_OK 15 ' in logs and 'RIDGE_FAIL' not in logs and 'ERROR]' not in logs
    data=list(read(folder/'lab-results.csv'))
    assert len(data)==15 and len({x['area'] for x in data})==15
    for r in data:
        assert r['style']==case and int(r['team'])==n and r['seed']=='9840117' and r['run']=='10'
        assert r['wolfTicks']==r['checked'] and int(r['invalid'])==0
        assert ('capped' in r)==bool(slow)
    return data

def start(args):
    def one(item):
        name,conf=item
        folder=args.raw/name
        n,armor,slow,case=conf
        if not folder.exists():
            with (args.raw/(name+'.log')).open('wb')as stream:
                subprocess.run([sys.executable,'-Bu',PAPER,args.paper,folder,'--world',args.worlds/'warm2',
                    '--layout',layout,'--jar',args.jar,'--pattern',case,'--pack',str(n),'--rate','78',
                    '--offset','10','--seed','9840117','--inspect','--coat',armor,*(['--limited'] if slow else [])],
                    stdout=stream,stderr=subprocess.STDOUT,check=True)
        check(folder,args.jar,layout,name,conf)
        print('ok',name,flush=True)
    layout=args.worlds/'find2/layout.csv'
    args.raw.mkdir(exist_ok=True,parents=True)
    with ThreadPoolExecutor(args.jobs)as pool:list(pool.map(one,matrix()))

def collect(args):
    dest=args.out
    dest.mkdir(exist_ok=False,parents=True)
    manifest={'jar':sha(args.jar),'layout':sha(args.worlds/'find2/layout.csv'),'groups':{}}
    for name,conf in matrix():
        folder=args.raw/name
        check(folder,args.jar,args.worlds/'find2/layout.csv',name,conf)
        target=dest/name
        target.mkdir()
        files=['lab-windows.csv.gz','lab-hits.csv.gz','lab-results.csv']
        for f in files:shutil.copyfile(folder/f,target/f)
        manifest['groups'][name]={f:sha(target/f) for f in files}
    (dest/'origin.json').write_text(json.dumps(manifest,indent=2)+'\n',encoding='ascii')
    summarize(dest,True)

def summarize(dest,save=False):
    manifest=json.loads((dest/'origin.json').read_text(encoding='ascii'))
    assert set(manifest['groups'])==dict(matrix()).keys()
    assert manifest['layout']==sha(HERE/'sites/9840117-layout.csv')
    seen={};results=[]
    for name,(n,armor,slow,case) in matrix():
        target=dest/name
        for f,h in manifest['groups'][name].items():assert sha(target/f)==h
        record=list(read(target/'lab-results.csv'))
        assert len(record)==15
        for r in record:
            assert int(r['team'])==n and r['style']==case and ('capped' in r)==bool(slow)
            assert not int(r['afterOwner']) and not int(r['invalid'])
        stats=local(target)
        for area,c in sorted(stats.items()):
            key=(area,n,armor,slow,case)
            assert key not in seen;seen[key]=c
            results.append((key,c))
    cols=sorted(set().union(*(c.keys() for pair,c in results)))
    if save:
        with write(dest/'summary.csv.gz')as out:
            out.writerow(['area','team','coat','limited','style',*cols])
            for key,c in results:out.writerow([*key,*(c[tag]for tag in cols)])
    data=list(read(dest/'summary.csv.gz'))
    assert len(data)==len(results)==240
    for r,(key,c)in zip(data,results):
        assert tuple(r[k]for k in ['area','team','coat','limited','style'])==tuple(map(str,key))
        assert all(int(r[k])==c[k]for k in cols)
    print(dest.name,len(data),'rounds',sum(c['checks']for c in seen.values()),'wolf-ticks')
    return seen

def report(a,b):
    assert a.keys()==b.keys()
    cols='ownerDead deaths wipe won held bites contact unreachable pinnedGap observed'.split()
    print('team armor limited style',' '.join(cols))
    for n,armor,slow,case in dict(matrix()).values():
        group=[k for k in a if k[1:]==(n,armor,slow,case)]
        print(n,armor,slow,case,*['->'.join(str(sum(s[k][c]for k in group)) for s in [a,b])for c in cols])

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--paper',type=Path)
    p.add_argument('--worlds',type=Path)
    p.add_argument('--jar',type=Path)
    p.add_argument('--raw',type=Path)
    p.add_argument('--out',type=Path)
    p.add_argument('--jobs',type=int,default=1)
    args=p.parse_args()
    if args.paper:start(args)
    if args.out:collect(args)
    if not args.paper and not args.out:
        report(*(summarize(HERE/'windows'/label) for label in ['base','candidate']))
