"""Offline GuardLab geometry experiment. Does not steer entities or contact a server."""
import argparse
import csv
from dataclasses import dataclass
from heapq import heappop, heappush
import json
import math
from pathlib import Path
import statistics
import time

# A rectangle is (x0,z0,x1,z1). Slices use recorded X,Z,Y order.
EPS = 1e-7
HAZARD = {'COBWEB','FIRE','SOUL_FIRE','LAVA','WATER','POWDER_SNOW','SWEET_BERRY_BUSH','WITHER_ROSE'}
UNSAFE_TOP = HAZARD | {'POINTED_DRIPSTONE','MAGMA_BLOCK','CACTUS','TNT'}
CUBE = (0,0,0,1,1,1)


def expand(box, r):
    return box[0]-r, box[1]-r, box[2]+r, box[3]+r


def common(a, b):
    q = max(a[0],b[0]),max(a[1],b[1]),min(a[2],b[2]),min(a[3],b[3])
    return q if q[2]-q[0] > EPS and q[3]-q[1] > EPS else None


def holds(q, p):
    return q[0]-EPS <= p[0] <= q[2]+EPS and q[1]-EPS <= p[1] <= q[3]+EPS


def bands(bounds, areas, *, gaps=False):
    """Vertical sweep of a rectangle union, or of its complement.

    Merge adjacent strips if their full Z intervals agree. No sampled grid,
    bounding hull or triangle generation. Shared edges are not obstacles.
    """
    boxes = [q for b in areas if (q:=common(b,bounds))]
    xs = sorted({bounds[0],bounds[2]} | {x for b in boxes for x in (b[0],b[2])})
    done, prev = [], {}
    for x,u in zip(xs, xs[1:]):
        if u-x <= EPS:
            continue
        active = sorted((z,v) for a,z,b,v in boxes if a<u and b>x)
        intervals = []
        for z,v in active:
            if intervals and z <= intervals[-1][1]+EPS:
                intervals[-1] = (intervals[-1][0], max(v,intervals[-1][1]))
            else:
                intervals.append((z,v))
        if gaps:
            free, last = [], bounds[1]
            for z,v in intervals+[(bounds[3],bounds[3])]:
                if z-last>EPS:
                    free.append((last,z))
                last = v
            intervals = free
        curr = {}
        for z,v in intervals:
            i = prev.get((z,v))
            if i is None:
                i = len(done)
                done.append((x,z,u,v))
            else:
                done[i] = (done[i][0],z,u,v)
            curr[(z,v)] = i
        prev = curr
    return done


def gate(a,b):
    # Adjacent convex cells must share an edge of nonzero length.
    for axis in (0,1):
        j = 1-axis
        left,right = max(a[j],b[j]),min(a[j+2],b[j+2])
        if right-left>EPS and (abs(a[axis+2]-b[axis])<EPS or abs(a[axis]-b[axis+2])<EPS):
            point = max(a[axis],b[axis]),(left+right)/2
            return point if axis==0 else point[::-1]
    return None


def locate(cells, point):
    return [i for i,c in enumerate(cells) if holds(c, point)]


def route(cells, start, end):
    # Use a midpoint per gateway. This proves connectivity, not optimality.
    goals = set(locate(cells,end))
    queue = [(0.,i,start,[start]) for i in locate(cells,start)]
    seen = set()
    while queue:
        cost,i,point,path = heappop(queue)
        if i in seen:
            continue
        if i in goals:
            return path+[end]
        seen.add(i)
        for j,b in enumerate(cells):
            if j not in seen and (at:=gate(cells[i],b)) is not None:
                heappush(queue,(cost+math.dist(point,at),j,at,path+[at]))
    return []


@dataclass
class Slice:
    bounds: tuple
    floor: list
    solid: list
    risks: list

    def mesh(self, half):
        # First merge all coplanar tops. The swept foot square must not
        # touch any missing part of their union or any body obstruction.
        unsupported = bands(self.bounds,self.floor,gaps=True)
        blocked = [expand(q,half) for q in unsupported+self.solid+self.risks]
        return bands(expand(self.bounds,-half),blocked,gaps=True)


def layer(bounds, boxes, y, height):
    floor,solid,risks = [],[],[]
    for mat,x,z,lo,u,v,hi in boxes:
        rect = (x,z,u,v)
        if abs(hi-y)<EPS and mat not in UNSAFE_TOP:
            floor.append(rect)
        if lo<y+height-EPS and hi>y+EPS:
            (risks if mat in HAZARD else solid).append(rect)
    return Slice(bounds,floor,solid,risks)


def initial(x,y,z):
    # GuardLab.initialBlock, restricted to the known dry part of the arena.
    if max(abs(x),abs(z))>22 or z>=7 or y<76:
        raise ValueError("outside the reproduced dry arena")
    if y==76:
        return 'BEDROCK'
    edge = max(abs(x),abs(z))==22
    step = min(3,5-abs(x)) if -12<=z<=-8 and abs(x)<=4 else 0
    if not edge and abs(x)>=19 and (abs(z+12)<=1 or abs(z+1)<=1):
        step = abs(x)-18
    if not edge and z<=-19 and abs(abs(x)-8)<=1:
        step = -z-18
    if edge and y<=83:
        return 'GLASS'
    if not edge and y==79+step:
        return 'GRASS_BLOCK'
    return 'STONE' if y<80+step else 'AIR'


def blocks(path,t,bounds,y):
    units = {}
    with path.open('rb') as r:
        for tick,kind,x,h,z,item in csv.reader(row.decode('utf-8-sig') for row in r if row.endswith(b'\n')):
            if int(tick)>t or kind not in ('shape','block','fluid'):
                continue
            key = int(x),int(z),int(h)
            mat,_,s = item.partition('@')
            parts = [tuple(int(c)/10000 for c in box.split('|')) for box in s.split('~') if box]
            if kind!='shape' or mat in HAZARD:
                parts=[CUBE]
            units[key] = mat,parts
    boxes = []
    for x in range(bounds[0],bounds[2]):
        for z in range(bounds[1],bounds[3]):
            for h in range(math.floor(y)-2,math.floor(y)+3):
                mat,parts = units.get((x,z,h),(initial(x,h,z),[CUBE]))
                if mat=='AIR':
                    continue
                for a,b,c,d,e,f in parts:
                    boxes.append((mat,x+a,z+b,h+c,x+d,z+e,h+f))
    return boxes

def direct_clear(view,r,a,b):
    # Independent slab test for the centre moving through the raw expanded
    # body obstacles. It does not imply a solid floor below the segment.
    for cell in view.solid+view.risks:
        q = expand(cell,r-EPS)
        lo,hi = 0.,1.
        for i in range(2):
            d = b[i]-a[i]
            if abs(d)<EPS:
                if a[i]<q[i] or a[i]>q[i+2]:
                    hi=-1
                continue
            ends = (q[i]-a[i])/d,(q[i+2]-a[i])/d
            lo,hi = max(lo,min(ends)),min(hi,max(ends))
        if hi>lo+EPS:
            return False
    return True


def verify_floor(view,r,p):
    # Check an independent partition of just the footprint. Each little
    # rectangle must be covered by a source top face. Handles shared seams.
    body=expand((*p,*p),r)
    if common(body,view.bounds) != body:
        return False
    if not direct_clear(view,r,p,p):
        return False
    pieces = [q for box in view.floor if (q:=common(body,box))]
    for axis in (0,1):
        cuts = sorted({body[axis],body[axis+2]} | {x for q in pieces for x in (q[axis],q[axis+2])})
        if axis==0:
            xs = cuts
        else:
            zs = cuts
    return all(any(holds(q,((x+u)/2,(z+v)/2)) for q in pieces)
               for x,u in zip(xs,xs[1:]) for z,v in zip(zs,zs[1:]) if u-x>EPS and v-z>EPS)


def geometry(sample):
    _,_,a,b,width,h,y,bounds,boxes=sample
    view=layer(bounds,boxes,y,h)
    cells=view.mesh(width/2)
    path=route(cells,a,b)
    return view,cells,path


def examine(sample,loops):
    n,t,a,b,width,h,y,bounds,boxes=sample
    view,cells,path=geometry(sample)
    r=width/2
    for p,q in zip(path,path[1:]):
        assert direct_clear(view,r,p,q), (n,p,q)
        assert any(holds(c,p) and holds(c,q) for c in cells)
        for i in range(21):
            u=tuple(x+(z-x)*i/20 for x,z in zip(p,q))
            assert verify_floor(view,r,u),(n,p,q,u)
    length=sum(math.dist(p,q) for p,q in zip(path,path[1:]))
    checks=point_test(view,width,cells)
    times=[]
    for _ in range(loops):
        before=time.perf_counter_ns()
        geometry(sample)
        times.append((time.perf_counter_ns()-before)/1e6)
    center_legal=bool(locate(cells,a))
    print(n,'grid checks',checks,'tops',len(view.floor),'solids',len(view.solid),'cells',len(cells),
          'start',center_legal,'line_clear',direct_clear(view,r,a,b),'route',round(length,3),
          'median_ms',round(statistics.median(times),4),
          'p95_ms',round(sorted(times)[math.ceil(.95*loops)-1],4))
    return dict(n=n,t=t,a=a,b=b,y=y,bounds=bounds,width=width,height=h,raw=view.solid,
                floor=view.floor,risks=view.risks,free=cells,trace=path)


def test():
    flat=Slice((0,0,3,2),[(x,z,x+1,z+1) for x in range(3) for z in range(2)],[],[])
    assert flat.mesh(.3)==[(.3,.3,2.7,1.7)]
    # A shallower gap than the body, or an exactly touching pair of
    # corners, cannot produce an edge with positive clearance.
    assert not gate((0,0,1,1),(1,1,2,2))
    for width in (.599,.600,.601):
        q=Slice((0,0,3,2),flat.floor,[(1,0,2,1-width/2),(1,1+width/2,2,2)],[])
        assert bool(route(q.mesh(.3),(.45,1),(2.55,1)))==(width>.6)
    new=Slice(flat.bounds,flat.floor,[],[(1,0,2,2)])
    assert not route(new.mesh(.3),(.45,1),(2.55,1))
    # The same XZ belongs to two different decks, and a low ceiling
    # only blocks the lower deck.
    for ceiling in (.84,.86):
        decks=[('STONE',0,0,-1,3,2,0),('GLASS',0,0,ceiling,3,2,ceiling+1)]
        assert bool(layer(flat.bounds,decks,0,.85).mesh(.3))==(ceiling>.85)
        assert layer(flat.bounds,decks,ceiling+1,.85).mesh(.3)==flat.mesh(.3)
    # Treat a hole as unsupported and an empty hitbox web as a risk.
    pit=Slice((0,0,3,2),[(0,0,1,2),(1.03,0,3,2)],[],[])
    assert not route(pit.mesh(.3),(.45,1),(2.55,1))
    assert bands((0,0,2,2),[(0,0,2,2),(0,0,2,2)])==[(0,0,2,2)]
    print('PASS contiguous floor, diagonal contact, narrow gates, webs and stacked decks')



def point_test(view,width,cells):
    # Independent 1/8-block lattice, shifted away from zero-area boundaries.
    checks=0
    for ix in range(view.bounds[0]*8,view.bounds[2]*8):
        for iz in range(view.bounds[1]*8,view.bounds[3]*8):
            point=(ix/8+.055,iz/8+.055)
            assert bool(locate(cells,point)) == verify_floor(view,width/2,point),point
            checks+=1
    return checks


def main():
    from pressure import complete
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('recording',type=Path,nargs='?',help='GuardLab arena CSV with matching .terrain')
    parser.add_argument('--tick',type=int)
    parser.add_argument('--wolf',choices=['RED','BLUE','YELLOW','GREEN'],default='RED')
    parser.add_argument('--goal',type=float,nargs=2,metavar=('X','Z'),help='proposed destination on this layer')
    parser.add_argument('--rounds',type=int,default=1)
    parser.add_argument('--out',type=Path)
    args=parser.parse_args()
    if not args.recording:
        test()
        return
    if args.tick is None or args.tick < 0 or not args.goal or not 1<=args.rounds<=1000:
        parser.error("provide --tick T --goal X Z and 1 to 1000 iterations")
    frame={r['actor']:r for r in complete(args.recording)
           if r['event']=='sample' and int(r['tick'])==args.tick}
    if (frame.get('P',{}).get('mode')!='DUEL' or args.wolf not in frame
            or frame[args.wolf]['ground']!='true'):
        parser.error("choose a grounded wolf at a recorded arena tick")
    row=frame[args.wolf]
    x,y,z,width,height=(float(row[key]) for key in ('x','y','z','bodyWidth','bodyHeight'))
    goal=tuple(args.goal)
    bounds=max(-22,math.floor(x)-6),max(-22,math.floor(z)-6),min(23,math.floor(x)+7),min(7,math.floor(z)+7)
    if y<78 or not all(bounds[0]<px<bounds[2] and bounds[1]<pz<bounds[3] for px,pz in ((x,z),goal)):
        parser.error("start and goal must be near each other on the dry part of the arena")
    terrain=args.recording.with_suffix('.terrain')
    if not terrain.is_file():
        parser.error("missing matching .terrain")
    boxes=blocks(terrain,args.tick,bounds,y)
    result=examine((args.wolf,args.tick,(x,z),goal,width,height,y,bounds,boxes),args.rounds)
    if args.out:
        with args.out.open('x',encoding='utf8') as dst:
            json.dump(result,dst,ensure_ascii=False,allow_nan=False)


if __name__=='__main__':
    main()
