"""Check the mobile owner and large-mob trials. An actor is followed for 480 ticks
even if the first wolf (the legacy BodyLane observer) dies before the end."""
from collections import Counter, defaultdict
from pathlib import Path
from contextlib import contextmanager
import argparse, csv, gzip, hashlib, io, json, math, runpy

HERE=Path(__file__).resolve().parent
FIELD=HERE.parents[2]/'paper/field'
KEY='batch scene run'.split()
OTHER={'PORT','VELOCITY','PUSH'}
def digest(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()

@contextmanager
def sheet(path,header):
    with path.open('wb')as raw,gzip.GzipFile(filename='',fileobj=raw,mode='wb',mtime=0,compresslevel=5)as f,io.TextIOWrapper(f,encoding='ascii',newline='')as out:
        w=csv.writer(out,lineterminator='\n')
        w.writerow(header)
        yield w

def read(folder,key):
    with gzip.open(folder/(key+'.csv.gz'),'rt',encoding='ascii',newline='')as f:
        yield from csv.DictReader(f)

def logs(root):
    events=defaultdict(list)
    checks={}
    for line in (root/'server.log').read_text(encoding='utf-8',errors='ignore').splitlines():
        if ' TEAM_EVENT 'in line:
            key,idx,t,kind,a,b,*data=line.split(' TEAM_EVENT ')[1].split()
            events[key,idx].append((int(t),kind,int(a),int(b),[float(d) for d in data]))
        elif ' TEAM_CHECK 'in line:
            key,idx,n=line.split(' TEAM_CHECK ')[1].split()
            assert (key,idx)not in checks
            checks[key,idx]=int(n)
        elif 'ERROR]'in line:raise ValueError(line)
    return checks,events

def contact(a,b):
    if not a[3] or not b[3]:return False
    half=(a[16]+b[16])*.5
    return abs(a[4]-b[4])<half and abs(a[6]-b[6])<half and a[5]<b[5]+b[23] and b[5]<a[5]+a[23]

def read_frames(path,n):
    frames=[[]for _ in range(n+2)]
    with gzip.open(path,'rt',encoding='ascii')as f:
        next(f)
        for line in f:
            a=line.split(',')
            step=a[17]
            a[17]='0'
            r=list(map(int,a))
            if step in ('RUN','WALK'):r[17]=1
            actor=frames[r[1]+2]
            assert r[0]==len(actor)+1
            actor.append(r)
    assert all(len(tape)==480 for tape in frames)
    return frames

def compute(tag,frames,events,checks,summary,incident,exposure):
    n=len(frames)-2
    expected=0
    for row in zip(*frames):
        alive=sum(a[3]for a in row)
        expected+=alive*(alive-1)//2
    assert expected==checks,(tag,expected,checks)
    hp=[t[0][10]for t in frames[2:]]
    assert max(hp)<=40000
    owner,enemy,*dogs=frames
    direct=defaultdict(list)
    heat=defaultdict(list)
    pushes=defaultdict(list)
    hurt=Counter()
    ports=0
    for t,kind,victim,source,d in events:
        assert -3<=source<n and -2<=victim<n and 0<=t<=480
        if kind in OTHER:
            if kind=='PUSH':pushes[victim].append(t)
            elif kind=='PORT' and victim>=0:ports+=1
        elif d[0]>0:
            if source==-1:direct[victim].append(t)
            hurt[victim]+=1
            if kind in ('LAVA','FIRE','FIRE_TICK','HOT_FLOOR','FALL'):heat[victim].append(t)
        incident.writerow([*tag,t,kind,victim,source,*d,*(['']*(6-len(d)))])
    ledge=0
    for i,tape in enumerate(frames):
        slot=i-2
        first=next((r[0]for r in tape if r[3] and r[12]),0)
        last=next((r[0] for r in tape if not r[3]),0)
        fell=min(heat[slot],default=0)
        origin=first or fell
        if not origin and not last:continue
        t=(origin or last)
        # Separate a direct blow, a knockback event and bounding-box overlap.
        # These are associations only. Never infer a force or its source from distance.
        prior=lambda table:max((j for j in table[slot] if t-35<=j<=t),default=0)
        hit=prior(direct)
        push=prior(pushes)
        k0=max(0,t-36)
        touch=max((q+1 for q in range(k0,t) if contact(tape[q],enemy[q]) and slot!=-1),default=0)
        near=max((q+1 for q in range(k0,t) if any(contact(tape[q],dog[q])for j,dog in enumerate(dogs)if j!=slot)),default=0)
        if i>=2 and first:ledge+=1
        r=tape[t-1];e=enemy[t-1]
        if hit:
            a=tape[hit-1];b=enemy[hit-1]
            dx=a[4]-b[4];dz=a[6]-b[6];heading=math.radians(b[22]/1000)
            angle=round(math.degrees(math.acos(max(-1,min(1,(dz*math.cos(heading)-dx*math.sin(heading))/max(1,math.hypot(dx,dz)))))),1)
        else:angle=''
        exposure.writerow([*tag,slot,first,fell,last,hit,push,touch,near,*r[4:7],*e[4:7],angle])
    dead=sum(1-tape[-1][3]for tape in dogs)
    ownersteps=sum(int(math.hypot(a[4]-b[4],a[6]-b[6]))for a,b in zip(owner,owner[1:])if a[17] and a[3])
    summary.writerow([*tag,n,checks,ownersteps,1-owner[-1][3],hurt[-2],len(direct[-2]),int(any(r[12] and r[3]for r in owner)),dead,ledge,
        sum(len(direct[j])for j in range(n)),ports,1-enemy[-1][3],int(any(r[12] and r[3]for r in enemy)),hurt[-1]])

def collect(sources,jar,folder,runner,crop):
    book=runpy.run_path(str(runner))
    provenance={'jar':digest(jar),'sites':digest(crop),'trials':{}}
    folder.mkdir(parents=True,exist_ok=False)
    with sheet(folder/'matches.csv.gz',KEY+'n checks walkMm ownerDead ownerHits ownerByMob ownerLava deaths wolfLava byMob ports kill mobLava mobHits'.split())as summary, \
            sheet(folder/'events.csv.gz',KEY+'tick type who source d1 d2 d3 d4 d5 d6'.split())as incident, \
            sheet(folder/'danger.csv.gz',KEY+'slot lava hurt death hit push touch otherWolf x y z threatX threatY threatZ headAngle'.split())as exposure:
        for key,n,repeat,cycles,ground,mobs in book['plans']():
            dirs=[p for path in sources for p in path.glob('*'+key) if (p/'trials.csv').exists() and (p/'jar.sha256').read_text().strip()==provenance['jar']]
            if len(dirs)!=1:raise ValueError((key,dirs))
            root=dirs[0]
            assert (root/'body-seed.txt').read_text().strip()=='84151'
            if key.startswith('N-'):assert (root/'body-crops.sha256').read_text().strip()==provenance['sites']
            checks,events=logs(root)
            scene=book['scenes'](ground,mobs)
            keys={(s,str(i))for s in scene for i in range(repeat*cycles)}
            assert set(checks)==keys
            trials=root/'trials.csv'
            with trials.open('rt',encoding='ascii')as f:assert {(r['scene'],r['run']) for r in csv.DictReader(f)}==keys
            provenance['trials'][key]=digest(trials)
            for s,i in sorted(keys):
                frames=read_frames(root/f'team-{s}-{i}.csv.gz',n)
                compute((key,s,i),frames,events[s,i],checks[s,i],summary,incident,exposure)
            print(key,len(keys),flush=True)
    (folder/'origin.json').write_text(json.dumps(provenance,indent=2)+'\n',encoding='ascii')

def audit(folder,runner):
    book=runpy.run_path(str(runner))
    origin=json.loads((folder/'origin.json').read_text())
    cases={(batch,s,str(i)):n for batch,n,repeat,cycles,gr,mobs in book['plans']()
        for s in book['scenes'](gr,mobs) for i in range(repeat*cycles)}
    assert set(origin['trials'])=={k[0]for k in cases}
    data={}
    for row in read(folder,'matches'):
        k=tuple(row[x] for x in KEY)
        assert k in cases and k not in data
        v={c:int(value)for c,value in row.items()if c not in KEY}
        assert 0<v['checks']<=480*(v['n']+2)*(v['n']+1)//2
        assert v['deaths']<=cases[k]==v['n'] and v['wolfLava']<=v['n']
        data[k]=v
    assert data.keys()==cases.keys()
    counters=defaultdict(Counter)
    for row in read(folder,'events'):
        k=tuple(row[x] for x in KEY)
        t=int(row['tick']);a=int(row['who']);b=int(row['source'])
        assert 0<=t<=480 and -2<=a<data[k]['n'] and -3<=b<data[k]['n']
        v=counters[k]
        if row['type']=='PORT' and a>=0:v['ports']+=1
        if row['type']in OTHER or float(row['d1'])<=0:continue
        if a==-2:
            v['ownerHits']+=1
            if b==-1:v['ownerByMob']+=1
        if a>=0 and b==-1:v['byMob']+=1
        if a==-1:v['mobHits']+=1
    unique=set()
    for row in read(folder,'danger'):
        k=tuple(row[x] for x in KEY);a=int(row['slot'])
        assert k in data and (k,a)not in unique
        unique.add((k,a))
        v=counters[k]
        if int(row['death'])>0:v[{-2:'ownerDead',-1:'kill'}.get(a,'deaths')]+=1
        if int(row['lava'])>0:v[{-2:'ownerLava',-1:'mobLava'}.get(a,'wolfLava')]+=1
        time=int(row['lava']) or int(row['hurt']) or int(row['death'])
        for s in ('hit','push','touch','otherWolf'):
            if int(row[s]):assert 0<=time-int(row[s])<=35
    stats=defaultdict(Counter)
    for k,v in data.items():
        for s in v.keys()-{'n','checks','walkMm'}:
            assert counters[k][s]==v[s],(k,s,counters[k][s],v[s])
        stats[k[0]].update(dict(trials=1,hurt=int(v['ownerHits']>0),**v))
    print(folder.name,origin['jar'][:12],len(data),'matches',sum(v['checks']for v in data.values()),'collision checks')
    for k,c in stats.items():
        print(k,*[c[s]for s in 'trials hurt ownerDead deaths wolfLava kill ports'.split()])
    return data

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('paths',nargs='*',type=Path)
    p.add_argument('--save',type=Path)
    p.add_argument('--jar',type=Path)
    p.add_argument('--sites',type=Path)
    p.add_argument('--runner',type=Path,default=FIELD/'packs.py')
    a=p.parse_args()
    targets=a.paths or [HERE/'base',HERE/'candidate']
    if a.save:
        collect(a.paths,a.jar,a.save,a.runner,a.sites)
        targets=[a.save]
    data=[audit(r,a.runner)for r in targets]
    if len(data)==2:assert data[0].keys()==data[1].keys()
