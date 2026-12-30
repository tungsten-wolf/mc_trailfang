"""Freeze an isolated generated-world bastion run and audit all impacts."""
from pathlib import Path
from collections import Counter, defaultdict
from statistics import median
import argparse, csv, gzip, io, hashlib, json, sys

HERE = Path(__file__).resolve().parent
STEMS = ('bridge', 'hoglin_stable', 'treasure', 'units')
SITES = [s+str(i) for s in STEMS for i in (1, 2)]
TRIALS = 12
GROUPS = ['0','1','3','6','12','coat','diamond','swarm0','swarm3','slow0','slow3']
SCHEMA = {key:(int(key[-1]) if key.startswith(('swarm','slow')) else
               int(key) if key.isdigit() else 3,
               key if key in ('coat','diamond') else 'iron',
               200 if key.startswith('slow') else 120,
               'swarm' if key.startswith('swarm') else 'mixed') for key in GROUPS}


def digest(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()


def read(p):
    with (gzip.open(p,'rt',encoding='ascii') if p.name.endswith('.gz') else p.open(encoding='ascii',newline='')) as f:
        yield from csv.DictReader(f)


def write(p, rows):
    it=iter(rows)
    row=next(it)
    with p.open('wb') as plain, gzip.GzipFile(filename='',mode='wb',mtime=0,fileobj=plain) as gz, io.TextIOWrapper(gz,'ascii',newline='') as f:
        writer=csv.DictWriter(f,fieldnames=list(row),lineterminator='\n')
        writer.writeheader()
        writer.writerow(row)
        writer.writerows(it)


def collect(root, tag, jar, survey, layout, out):
    out.mkdir(exist_ok=True, parents=True)
    paths={g:root/(tag+'-'+str(n)+'-'+kit+'-'+str(cd)+'-'+pattern+'-0') for g,(n,kit,cd,pattern) in SCHEMA.items()}
    head={'jar':digest(jar),'seed':78540,'layout':digest(layout),'frames':'first run per site and group, ticks 1 and every 2'}
    for g,p in paths.items():
        for key in ('jar','layout'):
            assert (p/(key+'.sha256')).read_text().strip()==head[key],(g,key)
        assert int((p/'seed.txt').read_text().strip())==head['seed']
        log=(p/'server.log').read_text(encoding='utf8',errors='replace')
        assert 'BASTION_OK' in log and 'BASTION_FAIL' not in log and 'ERROR]' not in log,g
    (out/'origin.json').write_text(json.dumps(head,indent=2)+'\n',encoding='ascii')
    (out/'layout.csv').write_bytes(layout.read_bytes())
    for name in ('sites.csv','pieces.csv','surfaces.csv.gz'):
        write(out/(name if name.endswith('.gz') else name+'.gz'),read(survey/('lab-'+name)))
    for name in ('trials.csv','events.csv.gz','frames.csv.gz'):
        def feed():
            for group,p in paths.items():
                for row in read(p/('lab-'+name)):
                    if not name.startswith('frames') or row['run']=='0':
                        yield {'group':group,**row}
        write(out/(name if name.endswith('.gz') else name+'.gz'),feed())


def key(r):
    return (r['group'],r['site'],int(r['run']))


def pair(a,b):
    return a=='HOGLIN' and b in ('PIGLIN','PIGLIN_BRUTE') or b=='HOGLIN' and a in ('PIGLIN','PIGLIN_BRUTE')


def audit(folder):
    meta=json.loads((folder/'origin.json').read_text())
    assert digest(folder/'layout.csv')==meta['layout']
    assert {r['site'] for r in read(folder/'sites.csv.gz') if int(r['seed'])==meta['seed']}==set(SITES)
    starts={r['site']:r for r in read(folder/'layout.csv') if r['distance']=='0'}
    rooms={(r['site'],r['id']):r for r in read(folder/'pieces.csv.gz')}
    for site,a in starts.items():
        room=rooms[site,a['piece']]
        assert all(int(room['min'+k.upper()])<=int(a[k])<=int(room['max'+k.upper()]) for k in 'xyz')
    data={}
    for r in read(folder/'trials.csv.gz'):
        k=key(r)
        assert k not in data
        g,s,i=k
        assert r['piece']==starts[s]['piece']
        v={a:(b if a in ('group','site','kit','pattern') else int(b)) for a,b in r.items()}
        n,kit,cd,style=SCHEMA[g]
        assert (v['pack'],v['kit'],v['cooldown'],v['pattern'])==(n,kit,cd,style)
        assert v['span']==1200 and 1<=v['ticks']<=v['span'] and (v['dead'] or v['ticks']==v['span'])
        assert v['mutualLive']==0 and 0<=v['wolfLost']<=n and v['contacts']>0
        assert v['waves']*3==v['piglin']+v['brute']+v['hoglin']+v['undelivered']
        assert v['dead']==(v['hp']==0) and v['moveTicks']>0 and v['travel']>0
        data[k]=v
    assert set(data)=={(g,s,i) for g in GROUPS for s in SITES for i in range(TRIALS)}, len(data)
    entities=defaultdict(lambda:{-1:'PLAYER'})
    impact=defaultdict(Counter)
    cross=Counter()
    for r in read(folder/'events.csv.gz'):
        k=key(r)
        n=data[k]['pack']
        ids=entities[k]
        a,b=int(r['slot']),int(r['other'])
        action,cause=r['action'],r['type']
        q=int(r['value'])
        if action in ('start','spawn'):
            assert a not in ids
            ids[a]=cause
            if action=='start':
                assert 0<=a<n and cause=='WOLF' and q==40000
            else:
                assert a>=max(10,n) and cause in ('PIGLIN_BRUTE','PIGLIN','HOGLIN')
                if q:impact[k]['crossbow']+=1
            continue
        assert action=='hit' and q>0 and a in ids,(k,r)
        target,source=ids[a],ids.get(b)
        if pair(source,target):
            cross[source,target,cause]+=1
            impact[k]['crossHits']+=1
            impact[k]['crossDamage']+=q
        if a==-1:
            animal=source in ('PIGLIN','PIGLIN_BRUTE','HOGLIN')
            impact[k]['mobHits' if animal else 'envHits']+=1
            impact[k]['ownerDamage' if animal else 'envDamage']+=q
            if animal and cause=='PROJECTILE':
                impact[k]['shotHits']+=1
                impact[k]['shotDamage']+=q
        elif target=='WOLF':
            impact[k]['wolfHits']+=1
            impact[k]['wolfDamage']+=q
        elif source=='WOLF':
            impact[k]['bites']+=1
            impact[k]['bitDamage']+=q
    for k,r in data.items():
        kinds=Counter(entities[k].values())
        assert [kinds[v] for v in ('WOLF','PIGLIN','PIGLIN_BRUTE','HOGLIN')]==[r[v] for v in ('pack','piglin','brute','hoglin')]
        for name in ('ownerDamage','envDamage','mobHits','envHits','wolfHits','wolfDamage','crossHits','crossDamage',
                     'shotHits','shotDamage','crossbow','bites','bitDamage'):
            assert r[name]==impact[k][name], (k,name,r[name],impact[k][name])
    seen=set()
    for f in read(folder/'frames.csv.gz'):
        k=key(f)
        ids=entities[k]
        t=int(f['t'])
        assert k[2]==0 and 1<=t<=data[k]['ticks'] and (t==1 or t%2==0)
        assert ids[int(f['slot'])]==f['kind'] and not pair(f['kind'],ids.get(int(f['goal'])))
        seen.add(k)
    assert seen=={(g,s,0)for g in GROUPS for s in SITES}
    print(len(data),'encounters,',sum(v['contacts']for v in data.values()),'contact checks,',dict(cross))
    return list(data.values())


def describe(data):
    for g in GROUPS:
        b=[r for r in data if r['group']==g]
        print(g,'n',len(b),'median',median(r['ticks']for r in b),'cap',sum(1-r['dead'] for r in b),
              'lost',sum(r['wolfLost']for r in b),'queued',sum(r['undelivered']for r in b),
              'switch',sum(r['firstSwitch']>=0 for r in b),'lava',sum(r['lavaTicks']>0 for r in b))


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--raw',type=Path)
    p.add_argument('--survey',type=Path)
    p.add_argument('--jar',type=Path)
    p.add_argument('--layout',type=Path)
    p.add_argument('--tag',default='base')
    p.add_argument('--out',type=Path,default=HERE)
    a=p.parse_args()
    if a.raw:
        if not all((a.survey,a.jar,a.layout)): p.error('Collection needs --survey, --layout and --jar')
        collect(a.raw,a.tag,a.jar,a.survey,a.layout,a.out)
    describe(audit(a.out))
