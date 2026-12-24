"""Read-only GuardLab terrain and first-contact study. No player names or chat."""
import argparse
import bisect
from collections import Counter, defaultdict
import csv
from functools import lru_cache
from math import floor, hypot, cos, radians, sin, sqrt
from pathlib import Path

BAD={'COBWEB','WATER','LAVA','FIRE','SOUL_FIRE','POWDER_SNOW','SWEET_BERRY_BUSH','TNT','MAGMA_BLOCK',
     'CACTUS','CAMPFIRE','SOUL_CAMPFIRE','WITHER_ROSE','HONEY_BLOCK','SOUL_SAND'}
CUBE=((0.,0.,0.,1.,1.,1.),)
AIR=('AIR',())
WOLVES=('RED','BLUE','GREEN','YELLOW')
EPS=.0001


@lru_cache(maxsize=100000)
def original(x,y,z):
    # Solid grass / stone have identical support. Constrain all rays to the arena.
    if y<76 or y>84 or max(abs(x),abs(z))>22:
        return AIR
    if max(abs(x),abs(z))==22:
        return ('GLASS',CUBE) if y<84 else AIR
    depth=2 if z>=10 else 1 if z>=7 else 0
    h=min(3,5-abs(x)) if -12<=z<=-8 and abs(x)<=4 else 0
    if abs(x)>=19 and (abs(z+12)<=1 or abs(z+1)<=1):
        h=abs(x)-18
    if z<=-19 and abs(abs(x)-8)<=1:
        h=-z-18
    if y==76 or y<80-depth+h:
        return 'STONE',CUBE
    return ('WATER',CUBE) if y<80 else AIR


@lru_cache(maxsize=4096)
def decode(kind,item):
    mat,_,s=item.partition('@')
    if mat in ('AIR','CAVE_AIR','VOID_AIR'):
        return AIR
    if kind!='shape' or mat in BAD:
        return mat,CUBE
    return mat,tuple(tuple(int(c)/10000 for c in q.split('|')) for q in s.split('~') if q)


class Terrain:
    def __init__(self,path):
        self.events=[]
        with path.open(encoding='utf-8-sig',newline='') as f:
            for row in csv.reader(f):
                if len(row)!=6 or row[1] not in ('fluid','block','shape'):
                    continue
                t,k,x,y,z,b=row
                self.events.append((int(t),(int(x),int(y),int(z)),decode(k,b)))
        self.events.sort(key=lambda r:r[0])
        self.world={}
        self.i=0
        self.stamp=-1

    def advance(self,t):
        assert t>=self.stamp
        self.stamp=t
        while self.i<len(self.events) and self.events[self.i][0]<=t:
            _,k,b=self.events[self.i]
            self.world[k]=b
            self.i+=1

    def cell(self,i,j,k):
        return self.world.get((i,j,k)) or original(i,j,k)

    def clear(self,x,y,z):
        # Conservative same-level footing for the entire 0.60 x 0.60 body.
        # Non-full supports are excluded even where a toe could hold.
        b=floor(y+EPS)
        if abs(y-b)>EPS or abs(x)>22.7 or abs(z)>22.7:
            return False
        for i in range(floor(x-.29999),floor(x+.29999)+1):
            for k in range(floor(z-.29999),floor(z+.29999)+1):
                m,s=self.cell(i,b-1,k)
                if m in BAD or s!=CUBE:
                    return False
                m,s=self.cell(i,b,k)
                if m in BAD or s==CUBE:
                    return False
                for a,c,h,u,v,l in s:
                    if h<.85 and l>EPS and i+a<x+.29999 and i+u>x-.29999 and k+c<z+.29999 and k+v>z-.29999:
                        return False
        return True

    def room(self,w,p):
        x,y,z=w[:3]
        dx,dz=p[0]-x,p[2]-z
        dist=hypot(dx,dz)
        if dist<.01 or not self.clear(x,y,z):
            return -1,-1,-1
        ux,uz=dx/dist,dz/dist
        def way(a,b):
            for j,d in enumerate((.27,.54,.81,1.08,1.35,1.62)):
                if not self.clear(x+a*d,y,z+b*d):
                    return j
            return 6
        return way(-uz,ux),way(uz,-ux),way(-ux,-uz)


def weapon(m):
    if m.endswith(('_SWORD','_AXE')) or m in ('MACE','TRIDENT'):
        return 'melee'
    if m.endswith('_SPEAR'):
        return 'spear'
    if m in ('BOW','CROSSBOW'):
        return 'ranged'
    return 'other'


def offset(a,b):
    t=radians(a[3]);v=radians(a[4]);eye=1.27 if a[6] else 1.62
    dx,dy,dz=b[0]-a[0],b[1]+.425-(a[1]+eye),b[2]-a[2]
    dot=dz*cos(t)-dx*sin(t)
    return dot/max(.0001,hypot(dx,dz)),(dot*cos(v)-dy*sin(v))/max(.0001,hypot(dx,dy,dz))


def first(seq,t,until):
    i=bisect.bisect_right(seq,t)
    return seq[i] if i<len(seq) and seq[i]<=until else 10**9


def study(path,index,store,numbers):
    terrain=path.with_suffix('.terrain')
    numbers['screened']+=1
    if not terrain.is_file():
        numbers['no terrain']+=1
        return
    actors=defaultdict(dict)
    direct=defaultdict(list)
    bites=defaultdict(list)
    injuries=defaultdict(list)
    mode=None
    end=0
    version=''
    with path.open(encoding='utf-8-sig',newline='') as f:
        for r in csv.DictReader(f):
            if None in r.values():
                continue
            t=int(r['tick']);who=r['actor']
            end=max(t,end)
            if r['event']=='damage' and float(r['damage'])>0:
                if who=='P' and r['cause'].startswith('ENTITY_ATTACK-'):
                    bites[r['cause'].split('-')[1]].append(t)
                if who in WOLVES:
                    injuries[who].append(t)
                    if r['cause']=='ENTITY_ATTACK-P':
                        direct[who].append(t)
            if r['event']!='sample':
                continue
            pt=(float(r['x']),float(r['y']),float(r['z']))
            if who=='P':
                if mode is None:
                    mode=r.get('mode') or 'DUEL'
                    version=r['version']
                    if mode!='DUEL' or abs(pt[0]+5.5)>.02 or abs(pt[2]-.5)>.02:
                        numbers['other session']+=1
                        return
                actors['P'][t]=(*pt,float(r['yaw']),float(r['pitch']),weapon(r['hand']),r['sneak']=='true',r['water']=='true')
            elif who in WOLVES:
                actors[who][t]=(*pt,r['ground']=='true',r['water']=='true',r['target']=='true',r['los']=='true',
                    int(float(r['biteWait'] or 0)),r.get('loadout') or 'standard',r.get('support') or '')
    if not actors['P']:
        numbers['empty']+=1
        return
    numbers['arena']+=1
    events=[]
    for k in WOLVES:
        wolf=actors[k]
        if not wolf:
            continue
        for t,w in wolf.items():
            p=actors['P'].get(t)
            if not p or not w[3] or w[4] or not w[5] or not w[6] or p[7] or t+16>end:
                continue
            dist=hypot(w[0]-p[0],w[2]-p[2])
            if not 1.65<dist<=8 or abs(w[1]-p[1])>1.36 or max(abs(w[0]),abs(w[2]))>22.7:
                continue
            if first(injuries[k],t-7,t+1)<10**9:
                continue
            nxt=wolf.get(t+1)
            if not nxt:
                continue
            jump=.31<=nxt[1]-w[1]<=.43 and not nxt[3]
            # A fixed cadence cannot count the same first event twice per wolf.
            regular=(t+index*3+WOLVES.index(k)*5)%16==0
            if not (jump or regular):
                continue
            yaw,cone=offset(p,w)
            got=first(direct[k],t,t+16)
            bit=first(bites[k],t,t+16)
            outcome='direct' if got<bit else 'bite' if bit<got else 'both' if got<10**9 else 'none'
            chain=first(direct[k],got,got+28) if got<bit else 10**9
            combo=chain<first(bites[k],t,t+44) and chain<10**9
            before=wolf.get(t-3,w)
            speed=hypot(w[0]-before[0],w[2]-before[2])/3
            events.append((t,k,w,p,regular,jump,dist,yaw,cone,outcome,combo,speed))
    if not events:
        numbers['no window']+=1
        return
    numbers['with window']+=1
    world=Terrain(terrain)
    for t,k,w,p,regular,jump,dist,yaw,cone,outcome,combo,speed in sorted(events):
        world.advance(t)
        l,r,b=world.room(w,p)
        store.writerow((index,version,t,k,int(regular),int(jump),p[5],w[8],round(dist,4),round(p[1]-w[1],4),
                        round(yaw,5),round(cone,5),w[7],l,r,b,outcome,int(combo),round(speed,4),
                        *[round(n,4) for n in w[:3]+p[:3]],w[9]))
        numbers['windows']+=regular
        numbers['takeoffs']+=jump


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('folder',type=Path)
    parser.add_argument('out',type=Path)
    parser.add_argument('--last',type=int,default=None)
    args=parser.parse_args()
    numbers=Counter()
    with args.out.open('x',encoding='utf8',newline='') as f:
        out=csv.writer(f)
        out.writerow('round version tick who regular jump weapon gear dist delta yaw cone wait left right back first combo speed x y z px py pz support'.split())
        for i,path in enumerate(sorted(args.folder.glob('round-*.csv'))[:args.last],1):
            study(path,i,out,numbers)
            if i%50==0:
                print(i,dict(numbers),flush=True)
    print('complete',dict(numbers))


if __name__=='__main__':
    main()
