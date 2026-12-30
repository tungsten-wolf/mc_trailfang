"""Build an offline side-by-side player for the submitted bank trials.

The animal and pilot tracks come directly from verified Paper ticks. The
natural raster is surveyed. Fixed-course tiles follow FollowCheck's plan.
Compress by pack, so switching the selected wolf needs no more I/O.
"""
from __future__ import annotations
from argparse import ArgumentParser
from collections import Counter, defaultdict
import base64
import gzip
import json
import math
from pathlib import Path

import banks
import cape
import course_io
import crowding
import ford
import natural
from wild_charts import BIOMES

HERE = Path(__file__).resolve().parent
COURSES = dict(zip(ford.CASES, (
    '곧은 물가','벽 사이 한 칸','반 블록','물에 잠긴 반 블록','아치 아래','오르막',
    '좁은 부두','계단 다리','빙판 다리','꺾인 다리','굽은 오르막','질주하는 주인'), strict=True))


def encode(v):
    data = json.dumps(v, ensure_ascii=False, separators=(',',':')).encode('utf8')
    return base64.b64encode(gzip.compress(data, compresslevel=4, mtime=0)).decode('ascii')


def top_cape(name):
    side = name[4:] if name.startswith('pool') else name[5:]
    across = side.startswith(('east','west'))
    dx = 1 if 'east' in side else -1
    dz = 1 if 'south' in side else -1
    for u in range(-10,11):
        for v in range(-10,11):
            x,z = (u*dx, v*dz) if across else (v*dx, u*dz)
            wet = 0<=u<=5 and -7<=v and (v<0 or v==0 and u>0 or v==1 and u>2)
            y = 70 if wet or u==v==0 else 73-u if v==1 and 0<=u<=2 else 74
            yield [x,z,y,'WATER' if wet else 'STONE']


def top_ford(name, rep):
    # Walkable layer under the arch. Show the columns, not its roof.
    sign = 1 if rep<4 else -1
    side = 3*sign if name in ford.GATE else 0
    narrow = name in ('jettywalk','hook','risebridge','icewalk','ridgehook')
    grid = {}
    for x in range(-10,15):
        for z in range(-7,8):
            water = -9<=x<=13 and abs(z)<7
            grid[x,z] = 70, ('WATER' if water else 'STONE')
    if name in ford.GATE:
        for z in range(-7,8):
            if z!=side:grid[14,z] = 73,'STONE'
    if name in ('slab','wetgate'):
        grid[14,side] = 69.5, ('WET_SLAB' if name=='wetgate' else 'SLAB')
    x=14
    for j in range(1,13):
        turn = name in ford.TURN
        if turn and j>5:side+=sign
        else:x+=1
        y = 70 + (min(3,j//3) if name in ford.UP else 0)
        width = 3 if j<=3 else 0 if narrow and j<11 else 1 if turn else 3
        for z in range(-width,width+1):
            cell = (x+z,side) if turn and j>5 else (x,side+z)
            grid[cell] = y, ('PACKED_ICE' if name=='icewalk' else 'STONE')
    if name=='archway':
        for x in range(14,17):
            for z in (-2,2):grid[x,z] = 73,'PILLAR'
    for (i,j),(y,kind) in grid.items():yield [i,j,y,kind]


def fixed_record(mode, key, row, frames, queue=None):
    line=[]
    for i,t in enumerate(frames):
        bits=sum(int(t[name])<<j for j,name in enumerate(('wet','land','path','follow','wetRoute')))
        record=[int(t[q]) for q in ('x','y','z')]+[bits,int(t['port']),int(t['fall']),t['trek']]
        if queue:
            a=queue[i]
            record.extend([int(a['age']),a['found'],int(a['failures']),int(a['waiting'])])
        line.append(record)
    def first(field):
        return next((i+1 for i,t in enumerate(frames) if int(t[field])),0)
    safe = int(row['safe'])
    target = int(row['nearTop']) if mode=='cape' else int(row['goal'])
    good = int(bool(row['upper'] if mode=='cape' else row['stable']))
    pilot = [[int(t['p'+q]) for q in 'xyz'] for t in frames]
    # Include the first dry tick on the low shelf even if the later
    # teleport prevented a qualifying eight-tick exit.
    low = int(row['y70']) if mode=='cape' else int(row['exit'])
    return dict(safe=safe,ok=good,target=target,goal=int(row['goal']),dry=low,
                port=first('port'),fall=first('fall'),lost=int(row['over'])>0,
                wet=int(row['wetTicks']),again=int(row['again']),line=line), pilot


def natural_record(r):
    frames=[]
    pilot=[]
    for t,state in zip(r['line'],r['motion'],strict=True):
        tick,x,y,z,ox,oy,oz,w,g,port,dmg,fall,hp,drop=t
        follow,rest,path,action=state or (0,0,0,'')
        bits=w+2*g+4*path+8*follow+32*rest
        frames.append([x,y,z,bits,port,fall,action])
        pilot.append([ox,oy,oz])
    return dict(safe=r['safe'],ok=r['two'],target=r['near2'],goal=r['goal'],dry=r['exit'],
                port=next((i+1 for i,v in enumerate(frames) if v[4]),0),
                fall=r['firstFall'],lost=bool(r['drop']),wet=r['wet'],again=r['again'],
                line=frames), pilot


def pack(group,label,detail,rate,blocks,records):
    a,b=records
    n=len(a)
    assert a.keys()==b.keys()==set(range(n))
    pilot=a[0][1]
    assert all(t[1]==pilot for table in records for t in table.values())
    count=len(pilot)
    data=[]
    stats=[]
    for table in records:
        stats.append([])
        tracks=[table[i][0]['line'] for i in range(n)]
        assert all(len(track)==count for track in tracks)
        data.append(tracks)
        streak=Counter()
        longest=Counter()
        start={}
        for tick,samples in enumerate(zip(*tracks,strict=True),1):
            dry=[(i,*v[:3]) for i,v in enumerate(samples) if v[3]&3==2 and not v[4]]
            close,_=crowding.at_positions(dry)
            for i in range(n):
                streak[i]=streak[i]+1 if i in close else 0
                if streak[i]>longest[i]:
                    longest[i]=streak[i]
                    start[i]=tick-streak[i]+1
        for i in range(n):
            meta={k:v for k,v in table[i][0].items() if k!='line'}
            stats[-1].append(dict(meta,tight=longest[i],since=start.get(i,0)))
    return dict(kind=group,label=label,detail=detail,rate=rate,n=n,ticks=count,stats=stats,
                blob=encode(dict(map=sorted(blocks),pilot=pilot,lines=data)))


def fields(path=banks.DATA,reference=banks.REFERENCE,seeds=banks.SEEDS):
    for seed in seeds:
        sets,_=banks.observations(path,seed,reference)
        parts=[banks.features(s[1])[0] for s in sets]
        layout=natural.routes(path,seed)
        surface=defaultdict(list)
        for (name,x,z),(y,kind) in sets[0][3].items():surface[name].append([x,z,y,kind])
        for name,n in sorted(parts[0]):
            mode,biome,drop,depth=layout[name]['meta']
            label=BIOMES.get(biome,biome)+' · '+str(banks.SEEDS.index(seed)+1)+'-'+name[1:3]
            detail=f'시드 {seed} · {name}'
            data=[{i:natural_record(rec) for i,rec in group[name,n].items()} for group in parts]
            yield pack(mode,label,detail,sets[0][0]['rate'],surface[name],data)


def fixed(mode,rate,warm=False):
    path=HERE/(mode+('-warm' if warm else ''))
    results=[]
    module=cape if mode=='cape' else ford
    totals=[]
    for v in cape.VERSIONS:
        meta,raw=course_io.series(mode,module.measure,path,rate,v,warm=warm)
        group=defaultdict(dict)
        def collect(key,r,track,queue=None):
            group[key[:2]][key[2]]=fixed_record(mode,key,r,track,queue)
        totals.append(module.measure(raw,v,meta,collect))
        results.append(group)
    assert results[0].keys()==results[1].keys()
    module.paired(*totals) if mode=='cape' else module.compare(*totals)
    for name,rep in sorted(results[0]):
        if mode=='cape':
            side=name[4:] if name.startswith('pool') else name[5:]
            for en,ko in [('east','동'),('west','서'),('north','북'),('south','남')]:
                side=side.replace(en,ko)
            label=('깊은 물' if name.startswith('pool') else '얕은 물')+' · '+'→'.join(side)
            label+=(' · 대기' if rep<4 else ' · 이동')
            blocks=top_cape(name)
        else:
            label=COURSES[name]+' · '+('A' if rep<4 else 'B')
            blocks=top_ford(name,rep)
        detail=f'{name} · 입력 {rep} · 지형 준비 후 {220 if warm else 32}틱'
        yield pack(mode+('warm' if warm else ''),label,detail,rate,blocks,
                   [g[name,rep] for g in results])


def write(output,versions,packs):
    assert len(versions)==2 and len(packs)>0
    source=HERE/'river.html'
    html=source.read_text(encoding='utf8')
    assert html.count('__BUNDLE__')==1
    data=json.dumps(dict(versions=versions,packs=packs),ensure_ascii=False,separators=(',',':'))
    output.parent.mkdir(parents=True,exist_ok=True)
    output.write_bytes(html.replace('__BUNDLE__',data.replace('<',r'\u003c')).encode('utf8'))
    print(output,len(packs),'packs,',sum(p['n']for p in packs),'pairs,',output.stat().st_size,'bytes')


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Enable checks')
    cli=ArgumentParser(description=__doc__)
    cli.add_argument('output',type=Path)
    cli.add_argument('--reference',type=Path,default=banks.REFERENCE,help='3.91.0 natural data folder')
    o=cli.parse_args()
    matches=list(fields(reference=o.reference))
    for rate in (20,88):
        matches.extend(fixed('cape',rate,True))
        matches.extend(fixed('cape',rate))
        matches.extend(fixed('ford',rate))
    write(o.output,cape.VERSIONS,matches)
