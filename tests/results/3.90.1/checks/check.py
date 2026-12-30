"""Compare existing duel courses, 6/12 wolf group tactics and dispatch.

All rows and the per-JVM bite audits are retained. The two sets of old
probe labels ('new' and 'off') enable or disable concert in *either* JAR.
They never denote a TrailFang version here.
"""
import argparse,csv,gzip,hashlib,json,math,re,runpy,sys,subprocess
from collections import Counter,defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from statistics import median
HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[3]
CASE=('base','candidate')
SPECS={
    'iron':'marsh,webs,honey,lake,trap,human',
    'best':'work,human',
    'diamond':'work,human,door',
    'long':'human,dash,rescue,fort,rim,magma,gap,pool',
}
PLANS={'switch':1,'visibility':10,'strict':179}
TESTS='RAID3 RAID6 RAID12 MEMORY ANCHOR DISGUISE PEACE HIDDEN STRONG RECENT RAIDEDGE BLOOD BLEED REPEAT REPEAT12 LONG12'.split()
def inputs(repo):
    runner=repo/'tests/paper/duel/run.py'
    d=runpy.run_path(str(runner))
    batch={}
    def chunk(test,modes,scene,n=15):
        scenes=d[scene].split(',')
        for i in range(0,len(scenes),n):
            key=test+str(i//n+1) if len(scenes)>n else test
            batch[key]=modes.split()+['--scenes',','.join(scenes[i:i+n])]
    for s in ['confined','chase','recovery','cover']:chunk(s,'--recovery',s.upper(),18)
    for s in ['strand','pressure','rim','shake','corners','rush','tracking']:chunk(s,'--'+s,s.upper(),16 if s!='rim' else 18)
    chunk('motion','--rush-motion','MOTION',16)
    batch.update(dict(followBucket='--pressure --bucket-follow --scenes pour,splash,bluff'.split(),
     normal=[],guard=['--guard'],shield='--escort --server-sword --windows --scenes'.split()+[d['TRANSITIONS']],
     human='--escort --human --windows'.split(),escort='--escort --server-sword --windows'.split()))
    for s in ['piles','range','defense','ward','intent','body','swim','fins']:batch[s]=['--'+s]
    for course in ['gate','grove','ridge','silk','embers']:batch[course]='--escort --human --windows --course'.split()+[course]
    for s in ['switch','strict','visibility']:batch[s]=['--plan',s]
    assert len(batch)==50
    return batch

def run(a,repo):
    """Collect only in an empty, isolated working directory."""
    dest=a.run
    dest.mkdir(parents=True,exist_ok=False)
    a.duels=dest/'duels'
    a.duel_tag=a.label
    a.concert=dest/'concert'
    a.normal=dest/'regular'
    a.wild=dest/'wild'
    a.duels.mkdir()
    a.concert.mkdir()
    jobs=inputs(repo)
    (a.duels/'args.json').write_text(json.dumps(jobs,indent=2),encoding='utf8')
    common=[a.paper,a.jar]
    commands=[]
    for k,opt in jobs.items():
        commands.append([repo/'tests/paper/duel/run.py',*common,a.duels/(a.label+'-'+k),
                         '--repeat',str(3 if k in PLANS else 4),*opt])
    for mode,kinds in SPECS.items():
        opts=['--wolves','6,12','--jobs','1']
        if mode!='long':opts+=['--mortal',mode]
        if mode in ('long','iron'):opts+=['--arms','off,new','--size','4']
        else:opts+=['--arms','new','--size','6','--broad-floor']
        commands.append([repo/'tests/paper/duel/concert.py',*common,a.concert/mode,'--kinds',kinds,*opts])
    for normal in (False,True):
        commands.append([repo/'tests/paper/watch/revenge.py',*common,a.normal if normal else a.wild,
                         *(['--normal']if normal else [])])
    def execute(job):
        index,command=job
        with (dest/f'probe-{index}.log').open('wb')as f:
            subprocess.run([sys.executable,'-Bu',*command],check=True,stdout=f,stderr=subprocess.STDOUT)
        print('done',index,command[3],flush=True)
    with ThreadPoolExecutor(max_workers=a.jobs)as pool:
        list(pool.map(execute,enumerate(commands)))

def digest(path):return hashlib.sha256(path.read_bytes()).hexdigest()

def read(p):
    with p.open(encoding='utf8',newline='')as f:
        return list(csv.DictReader(f))

def save(a,repo,dest):
    name='3.90.0'if a.label=='base'else '3.90.1'
    jar=digest(a.jar)
    assert jar==digest(repo/'releases'/f'TrailFang-{name}.jar')
    trials={}
    groups={}
    patrol={}
    evidence={}
    def check(folder,tag):
        assert (folder/'tested.sha256').read_text().strip().lower()==jar
        raw=folder/'server.log'
        s=raw.read_text(encoding='utf8',errors='replace')
        assert 'ERROR]'not in s and 'PROBE FAIL' not in s and 'TrailFang v'+name in s
        sheet=folder/'results.csv'
        rows=read(sheet)
        e=evidence[tag]={'log':digest(raw),'table':digest(sheet),'rows':len(rows)}
        if tag in PLANS:
            assert 'PROBE done'in s and s.count('PROBE AUDIT ')==len(rows)
        else:
            assert 'DUELCHECK done'in s and 'DUELCHECK version '+name in s
            hits=re.findall(r'DUELCHECK body bites (\d+) far (\d+) longer than vanilla (\d+)',s)
            assert len(hits)==1
            e['bites'],e['far'],e['beyond']=map(int,hits[0])
        return rows,s.splitlines()
    args=json.loads((a.duels/'args.json').read_text())
    assert args==inputs(repo)
    for k in args:
        trials[k]=check(a.duels/(a.duel_tag+'-'+k),k)[0]
    for mode,kinds in SPECS.items():
        directory=a.concert/mode
        seen=[]
        for kind in kinds.split(','):
            for n in (6,12):
                tag=f'{mode}/{kind}-{n}'
                x,lines=check(directory/f'{kind}-{n}',tag)
                seen+=x
                notes=defaultdict(dict)
                for line in lines:
                    for extra in ('mortal','door','work'):
                        marker='DUELCHECK '+extra+' '
                        if marker not in line:continue
                        scene,*detail=line.split(marker)[1].split(',')
                        assert extra not in notes[scene]
                        notes[scene][extra]=detail
                assert set(notes)<={v['scene']for v in x}
                groups[tag]=[{**v,**notes[v['scene']]} for v in x]
        assert seen==read(directory/'all.csv'),mode
    for label,path in (('regular',a.normal),('wild',a.wild)):
        assert (path/'jar.sha256').read_text().strip().lower()==jar
        patrol[label]=read(path/'watch.csv')
    data=dict(version=name,jar=jar,inputs=args,trials=trials,groups=groups,patrol=patrol,evidence=evidence)
    audit(data,repo)
    packet=json.dumps(data,separators=(',',':'),ensure_ascii=True).encode()
    with dest.open('xb')as f,gzip.GzipFile(filename='',fileobj=f,mode='wb',mtime=0)as g:
        g.write(packet)
    print(dest,len(packet),digest(dest))

def identities(k,rows):
    if k in PLANS:
        return [(r['ground'],r['mode'],r['wolves'],r['run'])for r in rows]
    freq=Counter()
    keys=[]
    for r in rows:
        scene=r['scene']
        freq[scene]+=1
        keys.append((scene,str(freq[scene]),r.get('run','')))
    return keys

def audit(data,repo):
    label=data['version']
    assert label in ('3.90.0','3.90.1')
    assert digest(repo/'releases'/f'TrailFang-{label}.jar')==data['jar']
    assert data['inputs']==inputs(repo)
    obs=data['trials']
    assert obs.keys()==data['inputs'].keys()
    for name,rows in obs.items():
        assert len(rows)==len(set(identities(name,rows)))>0
        if name in PLANS:assert len(rows)==PLANS[name]
        else:assert set(Counter(r['scene']for r in rows).values())=={4},name
        for r in rows:
            assert int(r['ports'])>=0 and int(r.get('bites',0))>=0
    assert min(int(r['interval']) for r in obs['body'] if int(r['interval'])>0)>=18
    assert not any(int(r['bites']) for r in obs['range'] if r['scene']=='wall1')
    groups=data['groups']
    expected={f'{m}/{k}-{n}' for m,kinds in SPECS.items()for k in kinds.split(',')for n in (6,12)}
    assert len(expected)==38 and set(groups)==expected
    for tag,rows in groups.items():
        mode,part=tag.split('/')
        k,n=part.split('-')
        both=mode in ('long','iron')
        assert len(rows)==(8 if both else 6)
        wanted={arm+k+str(t)for arm in (('new','off')if both else ('new',))for t in range(4 if both else 6)}
        assert {r['scene']for r in rows}==wanted
        for r in rows:
            assert (r['wolves'],r['kind'])==(n,k)
            assert r['scene']==r['scene'][:3]+k+r['seed']
            assert ('mortal'in r)==(mode!='long')
            if mode=='long':continue
            kind,size,seed,winner,tick,left,hp,other=r['mortal']
            assert (kind,size,seed)==(k,n,r['seed'])
            assert winner in ('wolves','player','none') and 0<=int(left)<=int(n)and int(tick)>0
            assert math.isfinite(float(hp))
    assert data['evidence'].keys()==obs.keys()|groups.keys()
    for k,d in data['evidence'].items():
        assert len(d['log'])==len(d['table'])==64
        assert d['rows']==len((obs if k in obs else groups)[k])
        if k not in PLANS:
            assert d['far']==0 and 0<=d['beyond']<=d['bites']
    assert data['evidence']['body']['bites']==sum(int(r['bites'])for r in obs['body'])
    assert set(data['patrol'])=={'regular','wild'}
    for switch,p in data['patrol'].items():
        assert len(p)==len(TESTS)and {r['check']for r in p}==set(TESTS)
        for r in p:
            assert r['passed']=='1' and r['probe']==('PatrolProbe-wild' if switch=='wild'else 'PatrolProbe')
            stats=dict(k.split('=')for k in r['result'].split())
            n=int(stats['wolves'])
            assert n in {3,6,12}and 0<=int(stats['sent'])<=n and 0<=int(stats['home'])<=n
            if r['check'] in {'HIDDEN','STRONG'}:assert int(stats['sent'])==0
    print(label,'duel',sum(map(len,obs.values())),'concert',sum(map(len,groups.values())),
          'patrol',sum(map(len,data['patrol'].values())),'reach',
          sum(d.get('bites',0)for d in data['evidence'].values()),'far 0')
    return data

def report(a,b,root=HERE):
    assert a['inputs']==b['inputs']
    rowsets=[a,b]
    summaries=[]
    def record(group,scene,metric,u,v):
        assert len(u)==len(v)
        summaries.append((group,scene,metric,len(u),sum(u),sum(v),sum(x<y for x,y in zip(u,v)),
                          sum(x>y for x,y in zip(u,v))))
    for tag,rows in a['trials'].items():
        other=b['trials'][tag]
        assert identities(tag,rows)==identities(tag,other)
        for field in 'ports bites direct sweep exposed falls ownerHits wolfHits missedCut'.split():
            if field in rows[0]:
                record('duel',tag,field,*[[int(r[field])for r in d] for d in (rows,other)])
    for tag,rows in a['groups'].items():
        other=b['groups'][tag]
        assert identities(tag,rows)==identities(tag,other)
        for arm in {'off','new'}:
            sub=[[r for r in items if r['scene'].startswith(arm)]for items in (rows,other)]
            if not sub[0]:continue
            name=tag+'/'+arm
            for field in ('hits','sweeps','bites'):
                record('concert',name,field,*[[sum(int(r[field+i])for i in ('1','2'))for r in part]for part in sub])
            if 'mortal' in rows[0]:
                record('concert',name,'deaths',*[[int(r['wolves'])-int(r['mortal'][5]) for r in p]for p in sub])
                for flag in ('wolves','player','none'):
                    record('concert',name,flag,*[[int(r['mortal'][3]==flag) for r in p]for p in sub])
    for mode in ('regular','wild'):
        tables=[{r['check']:dict(q.split('=')for q in r['result'].split())for r in d['patrol'][mode]}for d in rowsets]
        for test in TESTS:
            for field in 'sent bites home lost empty ports'.split():
                record('patrol',mode+'/'+test,field,*[[int(t[test][field])]for t in tables])
    with (root/'pairs.csv').open('w',encoding='ascii',newline='')as f:
        w=csv.writer(f,lineterminator='\n')
        w.writerow('suite scene field n base candidate up down'.split())
        w.writerows(sorted(summaries))
    for group,name,field,n,left,right,up,down in summaries:
        if (group=='duel' and field=='ownerHits' or
            group=='patrol' and field=='sent' and left!=right or
            group=='concert' and field=='wolves'and 'new'in name):
            print(name,field,n,left,right,up,down)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--repo',type=Path,default=ROOT)
    p.add_argument('--out',type=Path,default=HERE,help='Directory of saved summaries for both variants')
    p.add_argument('--label',choices=CASE)
    p.add_argument('--jobs',type=int,default=1)
    p.add_argument('--duel-tag')
    p.add_argument('--collect',action='store_true')
    for k in ('paper','duels','wild','normal','concert','jar','run'):
        p.add_argument('--'+k,type=Path)
    a=p.parse_args()
    if a.run:
        assert a.label and a.paper and a.jar
        run(a,a.repo)
    if a.run or a.collect:
        assert a.label and a.duel_tag and a.duels and a.concert and a.wild and a.normal and a.jar
        a.out.mkdir(parents=True,exist_ok=True)
        save(a,a.repo,a.out/(a.label+'.json.gz'))
    data=[]
    for label in ([a.label]if a.label else CASE):
        with gzip.open(a.out/(label+'.json.gz'),'rt',encoding='ascii')as f:
            obs=audit(json.load(f),a.repo)
        assert obs['version']==('3.90.0'if label=='base'else '3.90.1')
        data.append(obs)
    if not a.label:report(*data,root=a.out)
