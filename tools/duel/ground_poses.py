"""Export recorded pre-jump poses, relative terrain and the actual aim to a small replay.
Uses ground_study.py's sample CSV. No account information is copied.
"""
from ground_study import Terrain, CUBE, WOLVES
from pathlib import Path
import argparse
from collections import defaultdict, Counter
from math import floor
import csv


def fixture(terrain,xyz):
    x,y,z=map(floor,xyz)
    rows=[]
    for i in range(-6,7):
        for k in range(-6,7):
            for h in range(-4,4):
                m,boxes=terrain.cell(x+i,y+h,z+k)
                if m in ('GRASS_BLOCK','GRAVEL') and boxes==CUBE:
                    m='STONE'
                if m==('STONE' if h<0 else 'AIR'):
                    continue
                extra=''
                if boxes!=CUBE and m!='AIR':
                    extra='@'+'~'.join('|'.join(str(round(q*10000)) for q in part) for part in boxes)
                rows.append(f'{i},{64+h},{k},{m}{extra}')
    return ';'.join(rows)


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('folder',type=Path)
    parser.add_argument('samples',type=Path)
    parser.add_argument('target',type=Path)
    args=parser.parse_args()
    cases=defaultdict(list)
    with args.samples.open(encoding='utf8',newline='') as f:
        for row in csv.DictReader(f):
            if row['jump']=='1' and row['weapon']=='melee' and float(row['cone'])>=.8660254 and 2<=float(row['dist'])<=4.25:
                cases[int(row['round'])].append((int(row['tick']),row['who']))
    files=sorted(args.folder.glob('round-*.csv'))
    shapes={};groups=Counter();poses=[]
    for n,keys in sorted(cases.items()):
        capture=files[n-1]
        terrain=Terrain(capture.with_suffix('.terrain'))
        ticks={t for t,w in keys}
        with capture.open(encoding='utf-8-sig',newline='') as f:
            rows={(int(r['tick']),r['actor']):r for r in csv.DictReader(f)
                  if r['event']=='sample' and int(r['tick']) in ticks}
        for t,who in sorted(keys):
            terrain.advance(t)
            p,w=rows[t,'P'],rows[t,who]
            original=[float(w[k]) for k in 'xyz']
            offsets=[floor(original[i])-(64 if i==1 else 0) for i in range(3)]
            points=[round(float(a[k])-offsets[i],7) for a in (w,p) for i,k in enumerate('xyz')]
            layout=fixture(terrain,original)
            id=shapes.setdefault(layout,len(shapes))
            group=next((k for k in ['LECTERN','POINTED_DRIPSTONE','END_ROD','HONEY_BLOCK'] if k in layout),'mixed')
            groups[group]+=1
            poses.append([n,t,who,id,*points,round(float(p['yaw']),5),round(float(p['pitch']),5),
                          p['hand'],int(float(w['biteWait'] or 0)),group])
    with args.target.open('x',encoding='utf8',newline='\n') as f:
        for s,i in shapes.items():
            f.write('map '+str(i)+' '+s+'\n')
        for rec in poses:
            f.write('pose '+' '.join(map(str,rec))+'\n')
    print(len(poses),'poses in',len(cases),'rounds, maps',len(shapes),groups)


if __name__=='__main__':
    main()
