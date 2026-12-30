"""Collect physical PvP trials. No server files or player identifiers in the result."""
from collections import Counter, defaultdict
from contextlib import contextmanager
from pathlib import Path
import argparse
import csv
import gzip
import hashlib
import io
import json
import runpy

HERE=Path(__file__).resolve().parent
RUNNER=HERE.parents[2]/'paper/field/battles.py'
META='batch scene run'.split()
EVENT=META+'tick type victim attacker kind damage x z wet groundY foeX'.split()
FRAME=META+'tick slot x y z hp wet wait why srcX srcZ'.split()
NOTES='endOwner endFoe cleanWin afterDeath firstReturn homeAtReturn'.split()


def digest(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()


def read(path):
    f=gzip.open(path,'rt',encoding='ascii',newline='') if path.suffix=='.gz' else path.open(encoding='ascii',newline='')
    with f:
        yield from csv.DictReader(f)


@contextmanager
def writer(path,header):
    with path.open('wb') as f, gzip.GzipFile(filename='', mode='wb',mtime=0,fileobj=f,compresslevel=6) as gz:
        with io.TextIOWrapper(gz,encoding='ascii',newline='') as g:
            rows=csv.writer(g,lineterminator='\n')
            rows.writerow(header)
            yield rows


def log_rows(path, water, keys, sample, frames):
    # Damage, bucket events and end-of-round checks exist for every run.
    # Full trajectories are only recorded for the first repeat of a scene.
    prefix='] FLOOD_' if water else '] EMBER_'
    events=defaultdict(list)
    end=False
    with path.open(encoding='utf8',errors='replace')as stream:
        for line in stream:
            if 'ERROR]' in line or 'PROBE FAIL' in line:
                raise ValueError((path,line[:240]))
            if 'PROBE done' in line:
                end=True
            if prefix not in line:
                continue
            what,scene,number,tick,*vals=line.split(prefix,1)[1].split()
            key=scene,int(number)
            if key not in keys:
                raise ValueError((path,key))
            t=int(tick)
            if what=='HIT':
                v,a,kind,amount,*rest=vals
                if water:
                    wet,x,z=rest
                    fx=''
                else:
                    x,z,fx=rest
                    wet=''
                events[key].append((t,what,int(v),int(a),kind,float(amount),x,z,wet,'',fx))
            elif what in ('POUR','FILL'):
                x,y,z=vals
                events[key].append((t,what,'','','','',x,z,'',y,''))
            elif int(number)==sample and what in ('PLAYER','PATH'):
                if what=='PLAYER':
                    x,y,z,hp,hx,hz=vals
                    frames[key][t][-2]=[hx,'',hz,None,'','','OWNER','','']
                    frames[key][t][-1]=[x,y,z,hp,'','','PLAYER','','']
                elif t%2==0:
                    slot,x,y,z,hp,ground,target,*extra=vals
                    why,wait=extra or ['UNOBSERVED','']
                    frames[key][t][int(slot)]=[x,y,z,hp,'',wait,why,'','']
    if not end:
        raise ValueError('No complete probe '+str(path))
    return events


def frame_rows(root,key,row,water,frames,events,out):
    group=row['batch']
    n=int(row['team'])
    if water:
        file=root/f'flood-{key[0]}-{key[1]}.csv.gz'
        for r in read(file):
            t=int(r['tick'])
            if t!=1 and t%4:continue
            out.writerow([group,*key,t,r['slot']]+[r[k]for k in 'x y z hp wet wait why srcX srcZ'.split()])
        return -1,-1
    # The attack log records final damage after armor. The moving owner has
    # 20 HP, without regeneration, food or absorption in this fixture.
    home=20
    hits=Counter()
    for t,what,v,a,kind,lost,*rest in events:
        if what=='HIT' and v==-2:hits[t]+=lost
    outwards=False
    first=count=-1
    width=int(row['width'])
    for t,slots in sorted(frames.items()):
        home=max(0,home-hits[t-1]-hits[t])
        if -2 not in slots or -1 not in slots:raise ValueError((group,key,t))
        slots[-2][3]=home
        x=float(slots[-1][0])
        if x>8.35+width:outwards=True
        elif outwards and x<7.90 and first<0:
            first=t
            count=sum(int(slot)>=0 and float(v[0])<7.90 for slot,v in slots.items())
        if t==2 or t%4==0:
            for slot,q in sorted(slots.items()):
                out.writerow([group,*key,t,slot]+['' if z=='' else round(float(z)*1000) for z in q[:4]]+q[4:])
    if not frames or (not 0<=count<=n and first!=-1):raise ValueError((group,key))
    return first,count


def collect(args):
    out=args.out
    out.mkdir(parents=True,exist_ok=True)
    expected=dict(runpy.run_path(str(args.runner))['plans'](args.sizes))
    groups=args.groups or [k for k in expected if k not in ('ford','dry','edge')]
    if len(groups)!=len(set(groups)) or set(groups)-expected.keys():
        raise ValueError('Unexpected group')
    origin={'jar':digest(args.jar),'offset':args.offset,'count':args.n,'sizes':args.sizes,
            'samples':'first repeat, positions in thousandths, tick 1 or 2 and every fourth tick','batches':{}}
    records={'flood':[],'ember':[]}
    with writer(out/'events.csv.gz',EVENT) as hits,writer(out/'samples.csv.gz',FRAME) as samples:
        for group in groups:
            water=expected[group][0].startswith('FLOOD')
            roots=[folder/group for folder in args.raw if (folder/group/'trials.csv').exists()]
            if len(roots)!=1:raise ValueError((group,roots))
            root=roots[0]
            if (root/'jar.sha256').read_text().strip()!=origin['jar']:raise ValueError('JAR '+group)
            trials=list(read(root/'trials.csv'))
            keys={(r['scene'],int(r['run'])) for r in trials}
            if (len(keys)!=len(trials) or keys!={(s,i)for s in expected[group] for i in range(args.offset,args.offset+args.n)}):
                raise ValueError('Different sample '+group)
            origin['batches'][group]={'csv':digest(root/'trials.csv'),'scenes':expected[group]}
            frames=defaultdict(lambda:defaultdict(dict))
            events=log_rows(root/'server.log',water,keys,args.offset,frames)
            for r in sorted(trials,key=lambda q:(expected[group].index(q['scene']),int(q['run']))):
                item={'batch':group,**r}
                key=r['scene'],int(r['run'])
                activity=events[key]
                for e in activity:
                    hits.writerow([group,*key,*e])
                if key[1]==args.offset:
                    back,near=frame_rows(root,key,item,water,frames[key],activity,samples)
                else:back=near=-1
                def final(slot,flag):
                    return max((e[0] for e in activity if e[2]==slot),default=-1) if int(item[flag]) else -1
                owner=final(-2,'ownerKill' if water else 'ownerDead')
                foe=final(-1,'foeKill' if water else 'foeDead')
                clean=int(foe>=0 and owner<0)
                late=sum(e[2]==-1 and e[3]>=0 and e[0]>owner for e in activity) if owner>=0 else 0
                item.update(zip(NOTES,[owner,foe,clean,late,back,near]))
                records['flood' if water else 'ember'].append(item)
            print(group,len(trials),flush=True)
    for name,rows in records.items():
        if not rows:continue
        header=list(rows[0])
        with writer(out/(name+'.csv.gz'),header) as f:
            for row in rows:
                if list(row)!=header:raise ValueError('Columns changed '+row['batch'])
                f.writerow(row.values())
    (out/'origin.json').write_text(json.dumps(origin,indent=2)+'\n',encoding='ascii')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('jar',type=Path)
    p.add_argument('out',type=Path)
    p.add_argument('raw',type=Path,nargs='+')
    p.add_argument('--groups',nargs='+')
    p.add_argument('--runner',type=Path,default=RUNNER)
    p.add_argument('--sizes',type=lambda a:list(map(int,a.split(','))),default='1,3,6,12')
    p.add_argument('--offset',type=int,default=8)
    p.add_argument('--n',type=int,default=8)
    collect(p.parse_args())
