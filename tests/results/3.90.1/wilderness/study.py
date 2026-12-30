"""Verify and export the wilderness trial tables. Run without a server after export."""
from collections import Counter, defaultdict
from contextlib import contextmanager,ExitStack
import argparse,csv,gzip,io,json,hashlib,sys,shutil,runpy
from pathlib import Path

HERE=Path(__file__).resolve().parent
PAPER=HERE.parents[2]/'paper/wilderness'
META='seed area run style team'.split()
TEXT={'style','area','outcome'}
KEYS=('results','hits','water','tracks')

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def rows(path):
    open_file=gzip.open if path.suffix=='.gz' else open
    with open_file(path,'rt',encoding='ascii',newline='') as f:
        reader=csv.DictReader(f)
        if path.name=='tracks.csv.gz' and reader.fieldnames and reader.fieldnames[0]=='block':
            from frames import inflate
            yield from inflate(reader)
        else:yield from reader

@contextmanager
def write(path):
    with path.open('wb')as raw,gzip.GzipFile(filename='',mode='wb',fileobj=raw,compresslevel=6,mtime=0)as f,io.TextIOWrapper(f,encoding='ascii',newline='')as out:
        yield csv.writer(out,lineterminator='\n')

def key(r):
    return tuple(r[k]for k in META)

def preserve(worlds,out,unseen):
    survey=runpy.run_path(str(PAPER/'matrix.py'))
    out.mkdir(exist_ok=True,parents=True)
    for n,seed in survey['UNSEEN' if unseen else 'ORIGINAL'].items():
        source=worlds/f'find{n}'
        assert int((source/'seed.txt').read_text())==seed
        for name in ('layout.csv','lab-areas.csv','lab-surface.csv.gz'):
            dst=out/(str(seed)+'-'+name)
            if dst.exists() and digest(dst)!=digest(source/name):raise ValueError(dst)
            shutil.copyfile(source/name,dst)

def freeze(roots,jar,worlds,out,only,unseen=False,limited=False):
    runner=runpy.run_path(str(PAPER/'matrix.py'))
    preserve(worlds,out.parent/'sites',unseen)
    plans=dict(runner['matrix'](unseen))
    source={'limited':limited,'jar':digest(jar),'cases':{},'unseen':unseen,'seeds':runner['UNSEEN' if unseen else 'ORIGINAL']}
    out.mkdir(exist_ok=False,parents=True)
    heads={}
    with ExitStack() as stack:
        sheets={n:stack.enter_context(write(out/(n+'.csv.gz')))for n in KEYS}
        for name in only or plans:
            plan=plans[name]
            folder=[p/name for p in roots if (p/name/'lab-results.csv').exists()]
            if len(folder)!=1:raise ValueError((name,folder))
            p=folder[0]
            n=runner['verify'](p,worlds,plan,jar,limited)
            source['cases'][name]=[n,digest(p/'lab-results.csv'),digest(p/'layout.sha256')]
            for kind in KEYS:
                src=p/('lab-'+kind+'.csv'+('' if kind=='results' else '.gz'))
                open_file=gzip.open if src.suffix=='.gz' else open
                with open_file(src,'rt',encoding='ascii',newline='')as f:
                    reader=csv.reader(f)
                    head=next(reader)
                    if kind not in heads:
                        heads[kind]=head
                        sheets[kind].writerow(head)
                    assert heads[kind]==head
                    for row in reader:
                        # Keep the first run's trajectory at 5 Hz at normal
                        # playback speed. All other outcomes and events remain.
                        if kind!='tracks' or int(row[2])==6:
                            assert len(row)==len(head)
                            sheets[kind].writerow(row)
    (out/'origin.json').write_text(json.dumps(source,indent=2)+'\n',encoding='ascii')
    from last_seen import capture
    capture(out,roots)
    return audit(out,require_all=not only)

def audit(folder,require_all=True):
    runner=runpy.run_path(str(PAPER/'matrix.py'))
    origin=json.loads((folder/'origin.json').read_text(encoding='ascii'))
    sites=folder.parent/'sites'
    unseen=origin.get('unseen',False)
    seeds=runner['UNSEEN' if unseen else 'ORIGINAL']
    assert {int(i):s for i,s in origin['seeds'].items()}==seeds
    wanted=set()
    plans=dict(runner['matrix'](unseen))
    assert not require_all or set(origin['cases'])==set(plans),folder
    layouts={str(seed):{r['area']:r for r in rows(sites/f'{seed}-layout.csv') if r['slot']=='-2'}
             for seed in seeds.values()}
    for name,(n,raw,fingerprint)in origin['cases'].items():
        ix,style,team,run=plans[name]
        seed=str(runner['SEEDS'][ix])
        assert n==len(layouts[seed]) and len(raw)==64
        assert fingerprint==hashlib.sha256((digest(sites/f'{seed}-layout.csv')+'\n').encode()).hexdigest() or \
               fingerprint==hashlib.sha256((digest(sites/f'{seed}-layout.csv')+'\r\n').encode()).hexdigest()
        wanted.update((seed,area,str(run),style,str(team))for area in layouts[seed])
    data={}
    cnt=defaultdict(Counter)
    for r in rows(folder/'results.csv.gz'):
        k=key(r)
        assert k in wanted and k not in data
        v={col:value if col in TEXT else int(value) for col,value in r.items()}
        n=v['team']
        assert n in (1,3,6,12) and 0<=v['deaths']<=n
        assert ('capped' in v)==origin.get('limited',False)
        if 'capped' in v:assert all(0<=v[s]<=v['tick'] for s in ['delayed','capped','offTarget'])
        assert not v['invalid'] and not v['afterOwner']
        assert 1<=v['tick']<=(880 if v['style']in ('wild','vacant','switch')else 640)
        assert v['tick']-1<=v['empty']+v['homeTicks']<=v['tick']
        assert v['longest']<=v['empty'] and v['peakWet']<=n
        assert v['wet']==v['river']+v['bucket']
        assert 0<=v['flowStuck']<=v['stuck']<=v['slow']<=v['wet']<=v['checked']==v['wolfTicks']
        assert 0<=v['returned']<=v['hid']<=n and 0<=v['afterReturn']<=v['bites']
        assert v['picked']<=v['pour']<=v['attempt']
        if v['style']not in ('pour','kite'):assert v['pour']==v['bucket']==0
        assert v['outcome']==('OWNER'if v['ownerDead']else 'FOE'if v['enemyDead']else 'PACK'if v['deaths']==n else 'LIMIT'),k
        assert not v['ownerDead'] or v['ownerHp']==0
        assert not v['enemyDead'] or v['enemyHp']==0
        v['cleanWin']=int(v['outcome']=='FOE' and not v['environmentKills'] and v['bites']>0)
        v['wipe']=int(v['deaths']==n)
        v['defended']=int(not v['wipe'] and not v['ownerDead'])
        v['touched']=int(v['ownerHits']>0)
        v['placement']=int(v['pour']>0)
        v['withdrew']=int(v['exile']>=0)
        v['resumed']=int(v['return']>=0)
        data[k]=v
    assert data.keys()==wanted
    events=defaultdict(list)
    for r in rows(folder/'hits.csv.gz'):
        k=key(r)
        v=data[k]
        s=cnt[k]
        hit,t,a,b=int(r['damage']),int(r['tick']),int(r['victim']),int(r['source'])
        assert 1<=t<=v['tick'] and -2<=a<v['team'] and -3<=b<v['team'] and hit>=0
        if t==1 and b==-1 and a==(0 if v['style']in ('wild','vacant','switch') else -2):
            s['opener']+=1
        if a==-2:
            if t>1:s['ownerHits']+=1;s['ownerDamage']+=hit
            if r['type']=='FALL':s['ownerFall']+=1
        elif a==-1:
            if b>=0:
                s['bites']+=1
                s['biteDamage']+=hit
                if 'first' not in s:s['first']=t
                if t>=260:s['bitesAfter']+=1
            if r['type']=='FALL':s['enemyFall']+=1
        else:
            events[k].append(r)
            s['dogHits']+=1;s['dogDamage']+=hit
            mark={'FALL':'dogFall','LAVA':'lava','DROWNING':'drown','ENTITY_SWEEP_ATTACK':'sweeps'}.get(r['type'])
            if mark:s[mark]+=1
            if r['wet']=='1' and b==-1:s['splashHits']+=1;s['splashDamage']+=hit
    for r in rows(folder/'water.csv.gz'):
        k=key(r)
        assert 1<=int(r['tick'])<=data[k]['tick']
        cnt[k][{'POUR':'pour','PICKUP':'picked','SPREAD':'flowCount'}[r['action']]]+=1
    if 'frameArchive'in origin:assert digest(folder/'tracks.csv.gz')==origin['frameArchive']['stored']
    tracks=defaultdict(Counter)
    frames=defaultdict(dict)
    for r in rows(folder/'tracks.csv.gz'):
        k=key(r)
        v=data[k]
        t=int(r['tick']);slot=int(r['slot'])
        assert v['run']==6 and -2<=slot<v['team'] and (t==1 or t%4==0) and 1<=t<=v['tick']
        assert tracks[k][slot]<t
        tracks[k][slot]=t
        frames[k][slot]=r
    for k,v in data.items():
        s=cnt[k]
        assert s['opener']==1 and s.get('first',-1)==v['firstBite'],k
        if v['run']==6:assert len(tracks[k])==v['team']+2
        for field in ('bites biteDamage ownerHits ownerDamage ownerFall enemyFall dogHits sweeps dogDamage dogFall drown lava '
                      'splashHits splashDamage pour picked flowCount bitesAfter').split():
            assert s[field]==v[field],(k,field,v[field],s[field])
    from last_seen import verify,INDEX
    if require_all or (folder/INDEX).exists():verify(folder,origin,data,events,frames)
    print(folder.name,len(data),'matches',len(tracks),'traces',origin['jar'][:12])
    return data

def report(a,b):
    assert a.keys()==b.keys()
    g=defaultdict(list)
    for k in a:
        g[a[k]['style'],a[k]['team']].append((a[k],b[k]))
    keys='deaths unobserved wipe ownerDead touched cleanWin defended stuck afterReturn'.split()
    print('style team trials',' '.join(keys))
    for (sty,n),pairs in sorted(g.items()):
        print(sty,n,len(pairs),*['->'.join(str(sum(r[i][field]for r in pairs))for i in range(2))for field in keys])

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('paths',nargs='*',type=Path)
    p.add_argument('--freeze',type=Path)
    p.add_argument('--worlds',type=Path)
    p.add_argument('--jar',type=Path)
    p.add_argument('--only',nargs='+')
    p.add_argument('--unseen',action='store_true')
    p.add_argument('--limited',action='store_true')
    args=p.parse_args()
    if args.limited:args.unseen=True
    if args.freeze:freeze(args.paths,args.jar,args.worlds,args.freeze,args.only,args.unseen,args.limited)
    else:
        root=HERE/'limited' if args.limited else HERE/'unseen' if args.unseen else HERE
        data=[audit(r)for r in args.paths or [root/'base',root/'candidate']]
        if len(data)==2:report(*data)
