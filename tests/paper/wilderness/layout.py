"""Choose valid starts on an unmodified world. Selection uses terrain only.
The same twelve posts are reused in order for the smaller teams."""
from collections import defaultdict
from pathlib import Path
import argparse, csv, gzip


def read(path):
    fn=gzip.open if path.suffix=='.gz' else open
    with fn(path,'rt',encoding='ascii',newline='')as f:yield from csv.DictReader(f)


def choose(target,x0,z0,data,radius=13):
    height={p:int(r['y']) for p,r in data.items()}
    allowed={p for p,r in data.items() if r['safe']=='1' and r['feet'] not in ('SNOW','POWDER_SNOW','COBWEB')
             and 'VINE' not in r['feet'] and 'DRIPLEAF' not in r['ground']}
    wet={p for p,r in data.items() if r['wet']=='1'}
    tree={p for p,r in data.items() if r['ground'].endswith(('_LOG','_WOOD'))}
    candidates=[]
    for x in range(x0-radius,x0+radius+1):
        for z in range(z0-radius,z0+radius+1):
            home=x,z
            if home not in allowed: continue
            y=height[home]
            for dx,dz in ((1,0),(0,1),(-1,0),(0,-1)):
                def at(i,j=0):return x+i*dx-j*dz,z+i*dz+j*dx
                if any(at(i) not in allowed or height[at(i)]!=y for i in (1,2)):continue
                if any(at(0,i) not in allowed or abs(height[at(0,i)]-y)>1 for i in (-1,1)):continue
                # A real playable start. Trees, slabs, steps and water may
                # interrupt any route after the initial contact.
                valid={(i,j) for i in range(-6,1)for j in range(-4,5)
                       if at(i,j) in allowed and abs(height[at(i,j)]-y)<=2}
                found={(0,0)}
                edge=list(found)
                while edge and len(found)<23:
                    i,j=edge.pop(0)
                    for e in ((i-1,j),(i+1,j),(i,j+1),(i,j-1)):
                        if e in valid and e not in found and abs(height[at(i,j)]-height[at(*e)])<=1:
                            found.add(e);edge.append(e)
                if len(found)<15 or (-1,0) not in found or height[at(-1)]!=y:continue
                slots=sorted((p for p in found if p[0]<=-1),
                    key=lambda q:(1.25*q[0]**2+q[1]**2+abs(height[at(*q)]-y)*.25,q))
                if len(slots)<12:continue
                strip=[at(i,j) for i in range(2,15)for j in range(-5,6)]
                land=[height[q]for q in strip if q in allowed]
                if len(land)<24:continue
                stairs=sum(at(i,j)in allowed and at(i+1,j)in allowed and abs(height[at(i,j)]-height[at(i+1,j)])==1
                           for i in range(2,15)for j in (-3,-2,-1,0,1,2,3))
                path=sum(at(i,j)in allowed and abs(height[at(i,j)]-y)<=4 for i in range(3,10)for j in (-1,0,1))
                bank=sum(at(i,j)in wet for i in range(3,10)for j in range(-4,5))
                logs=sum(q in tree for q in strip)
                relief=sorted(land)[-4]-sorted(land)[3]
                biome=data[home]['biome']
                affinity=(biome==target)*12+(data[at(2)]['biome']==target)*6
                if target in ('river','swamp','stony_shore'):
                    affinity+=min(bank,21)*2.1+sum(q in wet for q in strip)*.09
                elif 'forest'in target or 'taiga'in target or target in ('jungle','cherry_grove'):
                    affinity+=min(13,logs)*2.9
                elif target!='plains':
                    affinity+=min(7,relief)*2.3+min(stairs,32)*.58
                else:affinity-=relief*1.5
                score=affinity+min(16,path)*1.2-.37*(abs(x-x0)+abs(z-z0))
                points=[home,at(2)]+[at(*slot)for slot in slots[:12]]
                candidates.append((score,[dx,dz,biome,relief,stairs,bank,logs,path],points))
    if not candidates:return choose(target,x0,z0,data,23) if radius<23 else None
    _,meta,pads=max(candidates,key=lambda r:r[0])
    return meta,[(x,height[x,z],z)for x,z in pads]


def layout(root,output):
    data=defaultdict(dict)
    for row in read(root/'lab-surface.csv.gz'):
        data[row['area']][int(row['x']),int(row['z'])]=row
    count=0
    with output.open('w',encoding='ascii',newline='')as out:
        w=csv.writer(out,lineterminator='\n')
        w.writerow('area target dx dz biome relief steps water logs path slot x y z'.split())
        for row in read(root/'lab-areas.csv'):
            area=row['area']
            target=row['target']
            r=choose(target,int(row['x']),int(row['z']),data[area])
            if r is None:
                print('No valid start',area,target)
                continue
            meta,pads=r
            count+=1
            print(area,target,*meta,pads[0])
            for i,p in enumerate(pads):w.writerow([area,target,*meta,i-2,*p])
    if count<7:raise RuntimeError('Too few usable sites')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('survey',type=Path)
    p.add_argument('output',type=Path)
    a=p.parse_args()
    layout(a.survey,a.output)
