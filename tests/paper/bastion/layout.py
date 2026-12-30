"""Choose connected standing positions inside each surveyed bastion. No pasted blocks."""
from collections import defaultdict, deque
import csv, gzip
from pathlib import Path
import argparse, math
PREF={'bridge':'bridge/bridge_pieces/bridge','units':'units/center_pieces/center_','treasure':'treasure/bases/lava_basin','hoglin_stable':'hoglin_stable/large_stables/inner_'}
STURDY={'BLACKSTONE','POLISHED_BLACKSTONE_BRICKS','CRACKED_POLISHED_BLACKSTONE_BRICKS','GILDED_BLACKSTONE','POLISHED_BLACKSTONE','CHISELED_POLISHED_BLACKSTONE','BASALT','SMOOTH_BASALT','POLISHED_BASALT','GOLD_BLOCK'}

def read(directory, name):
    p = directory/("lab-"+name)
    with (gzip.open(p,"rt",encoding="ascii") if name.endswith(".gz") else p.open(encoding="ascii")) as stream:
        yield from csv.DictReader(stream)

def connected(floor, start):
    q=deque([start]); dist={start:0}
    while q:
        at=q.popleft()
        x,y,z=at
        if dist[at]>=19:continue
        for dx,dz in [(1,0),(0,1),(-1,0),(0,-1)]:
            for dy in (0,1,-1):
                p=(x+dx,y+dy,z+dz)
                if p in dist or p not in floor or dy==1 and floor[at]<3 or dy==-1 and floor[p]<3:continue
                dist[p]=dist[at]+1;q.append(p)
    return dist

def pick(name,pieces,floor):
    best=None
    for item in pieces:
        if not item['kind'].startswith(PREF[name.rstrip('0123456789')]):continue
        left,base,top,right,ceiling,bottom=[int(item[k]) for k in ('minX','minY','minZ','maxX','maxY','maxZ')]
        level=base+(5 if name.startswith("bridge") else 3 if name.startswith("treasure") else 1)
        for x,y,z in sorted(floor):
            if y!=level or not(left<=x<=right and top<=z<=bottom):continue
            start=(x,y,z)
            ring=sum((x+dx,y,z+dz)in floor for dx in (-1,0,1) for dz in (-1,0,1))
            if ring<6: continue
            pads=connected(floor,start)
            raw=[(i,j,k)for (i,j,k),d in pads.items()if d<=14 and (i-x)**2+(k-z)**2>=12 and abs(j-y)<=2]
            spacious=[(i,j,k)for i,j,k in raw if all((i+dx,j,k+dz) in pads for dx in (0,1) for dz in (0,1))]
            angles={round(4*math.atan2(k-z,i-x)/math.pi)%8 for i,j,k in raw}
            squares=[(i,j,k) for i,j,k in pads if (i+.5-x)**2+(k+.5-z)**2>=2.7**2 and
                all((i+dx,j,k+dz)in pads for dx in (0,1)for dz in (0,1))]
            if not squares:continue
            quality=min(3,len(squares))*4+ring*4+len(angles)*3+min(len(spacious),14)+min(30,len(raw))*.2-.6*math.hypot(x-(left+right)/2,z-(top+bottom)/2)
            if best is None or quality>best[0]:best=(quality,start,pads,squares,item)
    if not best:raise ValueError(name)
    _,start,pads,spacious,i=best
    if len(pads)<14 or not spacious:raise ValueError((name,start,len(pads),len(spacious)))
    print(name,i['kind'],start,len(pads),len(spacious))
    for (x,y,z),d in sorted(pads.items(),key=lambda row:(row[1],row[0])):
        space=all((x+dx,y,z+dz) in pads for dx in (0,1)for dz in (0,1))
        yield [name,i['id'],x,y,z,d,int(space)]

def main(directory,output):
    parts=defaultdict(list)
    surfaces=defaultdict(dict)
    for item in read(directory,'pieces.csv'): parts[item['site']].append(item)
    for v in read(directory,'surfaces.csv.gz'):
        if v['floor'] in STURDY and int(v['space'])>=2:surfaces[v['site']][tuple(int(v[k])for k in 'xyz')]=int(v['space'])
    with output.open('w',encoding='ascii',newline='') as out:
        writer=csv.writer(out,lineterminator='\n')
        writer.writerow(('site','piece','x','y','z','distance','square'))
        for key in sorted(parts):writer.writerows(pick(key,parts[key],surfaces[key]))

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory',type=Path)
    parser.add_argument('output',type=Path)
    args=parser.parse_args()
    main(args.directory,args.output)
