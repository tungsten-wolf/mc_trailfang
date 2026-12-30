"""Audit natural overworld trials, recomputing outcomes from saved wolf positions.

Coordinates are thousandths of blocks. Keep only simulated actors by route, pack, and
slot. No server logs, world files, identities or Minecraft account data are exported.
"""
from __future__ import annotations
import argparse
from collections import Counter, defaultdict
import csv
import gzip
import hashlib
import io
import itertools
import json
import math
from pathlib import Path
import re
import statistics

from select_fields import SEEDS, HEADER
from verify import BEFORE, AFTER, HERE, expected, sha, repeated_jumps

DATA=HERE/'natural'
SIZES=(1,3,6,12)
SPAN=320
COLUMNS={
    'field':'test,n,slot,goal,exit,wet,dry,again,low,port,hurt,fall,firstHurt,firstFall,dead,endGap,arrivalTick,bodyChecks',
    'walk':'test,n,slot,tick,x,y,z,px,py,pz,wet,ground,port,hurt,fall,hp,drop',
    'map':'test,x,y,z,ground',
}


def routes(root, seed, *, span=SPAN):
    result={}
    with (root/f'{seed}.csv').open(encoding='ascii',newline='')as f:
        source=csv.DictReader(f)
        assert source.fieldnames==HEADER
        for r in source:
            assert int(r['seed'])==seed
            name=r['area']+'_'+r['kind']
            assert re.fullmatch(r's[01][0-9]_(bank|ridge)',name),name
            meta=r['kind'],r['biome'],int(r['drop']),int(r['depth'])
            route=result.setdefault(name,dict(meta=meta,starts={},owner={}))
            assert route['meta']==meta
            slot=int(r['slot'])
            target=route['starts'] if slot>=0 else route['owner']
            assert slot not in target
            target[slot]=(int(r['x']),int(r['y']),int(r['z']),r['ground'])
    for name,r in result.items():
        bank=r['meta'][0]=='bank'
        assert r['starts'].keys()==set(range(12))
        assert r['owner'].keys()==set(range(-4 if bank else -20,0))
        assert all((v[-1]=='WATER')==bank for v in r['starts'].values())
        assert bank or r['meta'][2]>=4
        # Reconstruct the entire planned owner trajectory from the layout.
        cells=[r['owner'][-i-1][:3]for i in range(len(r['owner']))]
        def centered(point):
            x,y,z=point
            return 1000*x+500,1000*y,1000*z+500
        track=[centered(cells[0])]*7
        for a,b in itertools.pairwise(cells):
            dx,dy,dz=(b[j]-a[j]for j in range(3))
            assert abs(dx)+abs(dz)==1 and abs(dy)<=1
            sy={0:[0]*4,1:[420,753,1001,1166,1249,1252,1177,1024,1000],
                -1:[0,0,0,-78,-234,-464,-768,-1000]}[dy]
            ox,oy,oz=centered(a)
            for t,y in enumerate(sy,1):
                length=max(t-3,0)/6 if dy==1 else min(t,4)/4
                track.append((ox+round(1000*length*dx),oy+y,oz+round(1000*length*dz)))
            assert track[-1]==centered(b)
        r.update(tick=len(track),pilot=track+[track[-1]]*(span-len(track)))
    return result


def norm(data):
    return data.replace(b'\r\n',b'\n')


def digest(data):
    return hashlib.sha256(data).hexdigest()


def records(raw,kind):
    header=COLUMNS[kind]
    assert raw.startswith((header+'\n').encode('ascii'))
    assert re.fullmatch(rb'[0-9a-zA-Z_,\n-]+',raw)
    assert not re.search(rb'[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-',raw)
    size=header.count(',')+1
    source=csv.reader(io.StringIO(raw.decode('ascii')))
    next(source)
    for r in source:
        assert len(r)==size and '' not in r,(kind,r)
        yield r


def payload(root,seed,version,src=None,rate=None,*,span=SPAN):
    layout=root/f'{seed}.csv'
    folder=root/version/str(seed)
    if src is not None:
        stamp=json.loads((src/'field.json').read_text(encoding='ascii'))
        settle=stamp.pop('settle',240)
        assert stamp.pop('span',SPAN)==span
        assert settle in (240,1200,2400)
        assert stamp==dict(mode='field',disabled=False,count=1,offset=0,rate=rate,sha256=expected(version))
        assert (src/'jar.sha256').read_text().strip()==expected(version)
        assert (src/'layout.sha256').read_text().strip()==sha(layout)
        log=(src/'server.log').read_text(encoding='utf8',errors='replace')
        assert 'CHECKS_OK field' in log and 'ERROR]' not in log and 'CHECKS_FAIL' not in log
        assert 'Enabling TrailFang v'+version in log
        waves=re.findall(r'CHECKS_READY field (\d+) (\d+)',log)
        assert len(waves)>0
        start=0
        for a,b in waves:
            assert int(a)==start and 1<=int(b)<=4
            start+=int(b)
        assert start==len(routes(root,seed))
        raw={k:norm((src/f'check-{k}.csv').read_bytes()) for k in COLUMNS}
        check(routes(root,seed,span=span),raw,span=span)
        folder.mkdir(parents=True,exist_ok=False)
        meta=dict(version=version,seed=seed,rate=rate,settle=settle,waves=[int(b)for a,b in waves],
                  layout=digest(norm(layout.read_bytes())),sha256=expected(version),tables={})
        if span!=SPAN:meta['span']=span
        for k,v in raw.items():
            dest=folder/(k+'.csv.gz')
            dest.write_bytes(gzip.compress(v,compresslevel=6,mtime=0))
            meta['tables'][k]=sha(dest)
        (folder/'source.json').write_text(json.dumps(meta,indent=2,sort_keys=True)+'\n',encoding='ascii')
    meta=json.loads((folder/'source.json').read_text(encoding='ascii'))
    assert meta.get('span',SPAN)==span
    assert meta['layout']==digest(norm(layout.read_bytes())) and meta['seed']==seed
    assert meta['sha256']==expected(version) and meta['version']==version
    assert meta.setdefault('settle',240) in (240,1200,2400)
    assert 20<=meta['rate']<=150 and all(1<=n<=4 for n in meta['waves'])
    assert sum(meta['waves'])==len(routes(root,seed))
    assert meta['tables'].keys()==COLUMNS.keys()
    result={}
    for k,h in meta['tables'].items():
        file=folder/(k+'.csv.gz')
        assert sha(file)==h
        result[k]=gzip.decompress(file.read_bytes())
    return meta,result


def key(r):
    return r[0],int(r[1]),int(r[2])


BORDER=15


def check(layout,raw,keep=False,*,span=SPAN):
    origin={}
    for name,x,y,z,block in records(raw['map'],'map'):
        coord=name,int(x),int(z)
        assert name in layout and coord not in origin and re.fullmatch('[A-Z_0-9]+',block)
        origin[coord]=(int(y),block)
    expected_cells=set()
    for name,r in layout.items():
        pads=[*r['starts'].values(),*r['owner'].values()]
        xx,_,zz,_=zip(*pads)
        expected_cells.update((name,x,z)for x in range(min(xx)-BORDER,max(xx)+BORDER+1)for z in range(min(zz)-BORDER,max(zz)+BORDER+1))
    assert origin.keys()==expected_cells
    table={}
    for row in records(raw['field'],'field'):
        k=key(row)
        assert k not in table
        table[k]=dict(zip(COLUMNS['field'].split(',')[3:],map(int,row[3:]),strict=True))
    assert table.keys()=={(a,n,i)for a in layout for n in SIZES for i in range(n)}
    paths=defaultdict(list)
    for r in records(raw['walk'],'walk'):
        k=key(r)
        assert k in table
        paths[k].append(tuple(map(int,r[3:])))
    assert paths.keys()==table.keys()
    starts={}
    for k,obs in table.items():
        name,n,i=k
        fields=layout[name]
        bank=fields['meta'][0]=='bank'
        assert obs['arrivalTick']==fields['tick']
        line=paths[k]
        assert len(line)==span
        alive=obs['bodyChecks']
        assert 0<alive<=span and obs['dead']==int(alive<span)
        fall=0
        hurt=0
        ports=0
        last=False
        ground=entered=wet=exited=again=goal=firstHurt=firstFall=0
        lowest=10**9
        final=hadFall=0
        for t,(tick,x,y,z,px,py,pz,w,g,port,dmg,f,hp,drop) in enumerate(line,1):
            assert t==tick and (px,py,pz)==fields['pilot'][t-1],(k,t,(px,py,pz),fields['pilot'][t-1])
            if BORDER>=15:assert (name,x//1000,z//1000) in origin,(k,t,x,z)
            assert w in (0,1) and g in (0,1) and port>=ports and dmg>=hurt and f>=fall
            assert dmg>=f and hp>=0 and drop>=0
            assert (hp>0)==(t<=alive)
            if t==1:
                sx,sy,sz,_=fields['starts'][i]
                starts[k]=(x,y,z)
                # The first recorded frame is one live physics step after spawn.
                assert math.dist((sx*1000+500,sy*1000-(460 if bank else 0),sz*1000+500),starts[k])<800,(k,starts[k])
            elif port==ports and t<=alive:
                assert math.dist(line[t-2][1:4],(x,y,z))<=3002,(k,t)
            if dmg and not hurt:firstHurt=t
            if f and not fall:firstFall=t
            ports=port
            hurt=dmg
            fall=f
            if t>alive:continue
            lowest=min(y,lowest)
            if w:
                if not last and exited:again+=1
                wet+=1
                if t<=10:entered+=1
            ground=ground+1 if g and not w else 0
            if ground>=8 and not exited:exited=t-7
            dist=math.dist((x,y,z),(px,py,pz))
            if ground and t>=fields['tick']:
                if dist<5998 and not goal:goal=t
                if obs['goal']==t:assert dist<=6002,(k,t,dist)
            if t==obs['goal']:
                assert ground and t>=fields['tick']
            if drop>3000:hadFall=1
            last=w
            if t==span:final=dist
        assert not bank or entered>0
        if goal:
            assert 0<obs['goal']<=goal,(k,obs,goal)
        if obs['goal'] and obs['goal']!=goal:
            at=line[obs['goal']-1]
            assert abs(math.dist(at[1:4],at[4:7])-6000)<2,(k,obs['goal'],goal)
        seen=dict(wet=wet,exit=exited,dry=ground,again=again,port=ports,hurt=hurt,fall=fall,
                  firstHurt=firstHurt,firstFall=firstFall,low=lowest)
        assert all(obs[f]==v for f,v in seen.items()),(k,seen,obs)
        assert not final or abs(obs['endGap']-final)<2,(k,obs['endGap'],final)
        obs.update(endWet=int(last),drop=hadFall,near=int(bool(obs['goal'])),
                   out=int(exited>0 and not ports and not obs['dead']),
                   safe=int(bool(obs['goal']) and not ports and not fall and not obs['dead']),
                   settled=int(ground>=8 and not ports and not fall and not obs['dead']),
                   backed=int(again>0),warped=int(ports>0),hurtByFall=int(fall>0),
                   injured=int(hurt>0),firstWet=entered)
        obs['still'], obs['hopTick'] = repeated_jumps(
            (r[0],r[1],r[2],r[3],r[7],r[8])for r in line[:alive])
        obs['hopping']=int(obs['still']>=3)
        obs['loop']=int(obs['still']>=8)
        if keep:obs['line']=line
    return table,starts,origin


def summary(rows):
    n=len(rows)
    flags='near safe out settled endWet backed hopping loop injured hurtByFall drop dead warped'.split()
    stats={f:sum(r[f]for r in rows)for f in flags}
    for f in ('wet','endGap','fall'):
        stats[f]=round(sum(r[f]for r in rows)/(n if f=='wet'else 1000),2)
    stats['endGap']=round(stats['endGap']/n,2)
    return stats


def both(root=DATA,seeds=SEEDS,keep=False):
    rows={}
    for seed in seeds:
        d=routes(root,seed)
        a,b=[payload(root,seed,v)for v in (BEFORE,AFTER)]
        for k in ('rate','layout','seed','waves','settle'):assert a[0][k]==b[0][k]
        left,right=[check(d,p,keep) for _,p in (a,b)]
        assert left[2]==right[2], (seed,'surface changed; rerun both after allowing more time for fluids')
        assert left[0].keys()==right[0].keys()
        for k,r in left[0].items():
            move=math.dist(left[1][k],right[1][k])
            rows[seed,*k]=(r,right[0][k],move,d[k[0]]['meta'])
    return rows


def report(table,details):
    print('first physics frame, slots differing',sum(m>0 for _,_,m,_ in table.values()),
          'peak Δ',round(max(m for _,_,m,_ in table.values())/1000,4))
    for kind in ('bank','ridge'):
        group={k:p for k,p in table.items()if p[3][0]==kind}
        print(kind,len({k[:2]for k in group}),'places')
        for n in (0,*SIZES):
            sample={k:p for k,p in group.items()if n==0 or k[2]==n}
            if not sample:continue
            scores=[summary([pair[i]for pair in sample.values()])for i in (0,1)]
            print(n or 'all',len(sample),' '.join(f'{f}={scores[0][f]}>{scores[1][f]}'for f in scores[0]))
            if n:continue
            for f in ('near','safe','out','settled','endWet','hopping','loop','injured','hurtByFall','warped'):
                changed=Counter(y[f]-x[f]for x,y,_,_ in sample.values())
                sites=Counter()
                for k,(x,y,_,m)in sample.items():
                    sites[k[:2]]+=y[f]-x[f]
                print(' ',f,'slots +',changed[1],'-',changed[-1],'sites +',sum(v>0 for v in sites.values()),'-',sum(v<0 for v in sites.values()))
            if details:
                for k,(x,y,_,m)in sample.items():
                    if y['hurtByFall'] or y['dead'] or x['safe']>y['safe'] or y['endWet']:
                        print(k,m[1],*[{f:r[f]for f in ('goal','wet','exit','endGap','port','dry','fall','firstFall','dead')}for r in (x,y)])


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--data',type=Path,default=DATA)
    p.add_argument('--capture',type=Path,help='Parent folder containing old2, new2, ... or use --prefix')
    p.add_argument('--prefix',default='')
    p.add_argument('--rate',type=int,default=70)
    p.add_argument('--seed',type=int,nargs='+',choices=SEEDS,default=SEEDS)
    p.add_argument('--details',action='store_true')
    o=p.parse_args()
    if o.capture:
        for seed in o.seed:
            for version in (BEFORE,AFTER):
                tag=('Old' if version==BEFORE else 'New')+str(SEEDS.index(seed)+2)
                payload(o.data,seed,version,o.capture/(o.prefix+tag)/'field',o.rate)
    report(both(o.data,o.seed),o.details)
