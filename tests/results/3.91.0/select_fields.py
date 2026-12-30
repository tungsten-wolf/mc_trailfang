"""Choose natural banks and exposed turns solely from pre-existing terrain surveys.
Regeneration doesn't need a server or either combat plugin.
"""
from collections import defaultdict,Counter
from pathlib import Path
import argparse
import csv
import gzip
import io

HERE=Path(__file__).resolve().parent
SURVEYS=HERE.parent/'3.90.1'/'wilderness'
SEEDS=(9840117,24072603,20261230,61724083)
DIRS=((1,0),(-1,0),(0,1),(0,-1))
HEADER='seed,area,kind,biome,drop,depth,slot,x,y,z,ground'.split(',')


def survey(root,seed):
    prefix=root/('sites' if seed in SEEDS[:2] else 'unseen/sites')
    zones=defaultdict(dict)
    with gzip.open(prefix/f'{seed}-lab-surface.csv.gz','rt',encoding='ascii')as src:
        for row in csv.DictReader(src):
            square=zones[row['area']]
            point=int(row['x']),int(row['z'])
            assert point not in square
            square[point]=row
    assert all(len(cells)==77**2 for cells in zones.values())
    return zones


def paths(start, step, segments):
    x,z=start
    dx,dz=step
    yield start
    for length,turn in segments:
        for _ in range(length):
            x+=dx;z+=dz
            yield x,z
        if turn:
            dx,dz=-dz*turn,dx*turn


def select(data):
    h={p:int(r['y'])for p,r in data.items()}
    dry={p for p,r in data.items()if r['safe']=='1' and r['feet'] in ('AIR','SHORT_GRASS','FERN')
         and r['head']=='AIR' and r['ground'] not in ('CACTUS','MAGMA_BLOCK','FARMLAND','DIRT_PATH')
         and 'LEAVES' not in r['ground'] and 'DRIPLEAF' not in r['ground']}
    wet={p for p,r in data.items()if r['wet']=='1' and r['feet']==r['head']=='AIR'}
    deep={p for p in wet if int(data[p]['depth'])>=2}
    def climb(a,b):return h[b]-h[a]
    def passable(route):
        return all(p in dry for p in route) and all(abs(climb(a,b))<=1 for a,b in zip(route,route[1:]))
    def adj(p):
        for dx,dz in DIRS:yield p[0]+dx,p[1]+dz
    def dry_team(start,heading):
        # A connected standing area behind the player in their initial direction.
        dx,dz=heading
        x,z=start
        seen={start}
        frontier=[start]
        team=[]
        for p in frontier:
            for q in adj(p):
                if q in seen or q not in dry or abs(climb(p,q))>1:continue
                s,t=q[0]-x,q[1]-z
                if not -5<=s*dx+t*dz<=0 or abs(t*dx-s*dz)>3 or abs(climb(start,q))>2:continue
                seen.add(q);team.append(q);frontier.append(q)
                if len(team)==12:return team
        return []
    def next_to_drop(p):
        return max([h[p]-h[q] for q in adj(p)if q in h and q not in wet]+[0])
    falls={p:next_to_drop(p)for p in dry}
    ridge=[]
    for turn in sorted(p for p in dry if falls[p]>=4):
        for dx,dz in DIRS:
            for sign in (1,-1):
                # Point the corner towards open space: the forward or
                # inside neighbour drops, but the player has a legal turn.
                for bias in (0,1):
                    origin=turn[0]-dx*(11+bias),turn[1]-dz*(11+bias)
                    line=list(paths(origin,(dx,dz),[(11,sign),(8,0)]))
                    if not passable(line):continue
                    near=[falls[p]for p in line]
                    if max(near)<4:continue
                    changes=sum(abs(climb(a,b))for a,b in zip(line,line[1:]))
                    score=10*sum(d>=4 for d in near[7:15])+sum(min(9,d) for d in near)+changes
                    ridge.append((score,max(near),line,(dx,dz)))
    result=[]
    for _,drop,route,heading in sorted(ridge,reverse=True):
        team=dry_team(route[0],heading)
        if team:
            result.append(('ridge',route,team,drop,0))
            break

    shore=[]
    for x,z in sorted(wet):
        for dx,dz in DIRS:
            toe=x+dx,z+dz
            if toe not in dry or not 0<=climb((x,z),toe)<=1:continue
            trail=list(paths(toe,(dx,dz),[(3,0)]))
            if not passable(trail):continue
            found={(x,z)}
            frontier=[(x,z)]
            team=[]
            for p in frontier:
                for q in adj(p):
                    if q in found or q not in wet or h[q]!=h[x,z]:continue
                    s,t=q[0]-x,q[1]-z
                    depth=-(s*dx+t*dz)
                    if not 0<=depth<=5 or abs(t*dx-s*dz)>4:continue
                    found.add(q);frontier.append(q)
                    if depth>=1:team.append(q)
            if len(team)<12:continue
            # Intermix the front and rear rows. The same ordered subset
            # is used for all pack sizes, independently of the plugin.
            team.sort(key=lambda p:((p[0]-x+3*dx)**2+(p[1]-z+3*dz)**2,p))
            team=team[:12]
            depth=sum(p in deep for p in team)
            side=sum(q in h and h[q]>h[toe] for p in trail[:2] for q in adj(p))
            relief=sum(abs(climb(a,b)) for a,b in zip(trail,trail[1:]))
            score=6*climb((x,z),toe)+depth+3*side+relief
            shore.append((score,depth,trail,team))
    if shore:
        _,depth,route,team=max(shore)
        result.append(('bank',route,team,max(falls[p]for p in route),depth))
    return result


def produce(root,seed):
    out=io.StringIO()
    writer=csv.writer(out,lineterminator='\n')
    writer.writerow(HEADER)
    n=Counter()
    for key,data in sorted(survey(root,seed).items()):
        for kind,route,team,drop,depth in select(data):
            assert len(set(team))==12 and len(set(route))==len(route)
            assert not (set(team)&set(route))
            n[kind]+=1
            pads=list(enumerate(team))+[(-i-1,p) for i,p in enumerate(route)]
            for slot,p in pads:
                x,z=p
                r=data[p]
                writer.writerow([seed,key,kind,data[route[0]]['biome'],drop,depth,slot,x,r['y'],z,r['ground']])
    print(seed,dict(n),flush=True)
    return out.getvalue().encode('ascii')


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--surveys',type=Path,default=SURVEYS)
    p.add_argument('--layouts',type=Path,default=HERE/'natural')
    p.add_argument('--save',action='store_true')
    o=p.parse_args()
    for seed in SEEDS:
        data=produce(o.surveys,seed)
        dest=o.layouts/f'{seed}.csv'
        if o.save:
            o.layouts.mkdir(parents=True,exist_ok=True)
            with dest.open('xb')as file:file.write(data)
        else:
            assert data==dest.read_bytes().replace(b'\r\n',b'\n'), seed
