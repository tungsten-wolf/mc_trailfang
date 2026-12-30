"""Track the entire swim, exit and ascent behind the same moving player."""
from __future__ import annotations
import argparse
from collections import Counter
import math
from pathlib import Path
import statistics

from cape import SIZES, VERSIONS
from course_io import HERE, rows, read_source, series, verify

CASES='beach gate slab wetgate archway hill jettywalk risebridge icewalk hook ridgehook rush'.split()
GATE={'gate','slab','wetgate','jettywalk','rush','hook'}
TURN={'hook','ridgehook'}
UP={'rush','risebridge','ridgehook','hill'}


def pilot(name,rep):
    # Last water cell at X=13.5. Move a block every 5 ticks and
    # shift three cells sideways before approaching a narrow gate.
    direction=1 if rep%8<4 else -1
    gate=3*direction if name in GATE else 0
    lip=69500 if name in ('slab','wetgate') else 70000
    steps=[(2500,69450,500)]*7
    path=[(x,69450,0) for x in range(2,11)]
    path.extend((10,69450,j*direction)for j in range(1,abs(gate)+1))
    path.extend((x,69450,gate)for x in range(11,14))
    path.append((14,lip,gate))
    for j in range(1,13):
        side=max(0,j-5) if name in TURN else 0
        dy=min(3,j//3) if name in UP else 0
        path.append((14+j-side,70000+dy*1000,gate+direction*side))
    for (x,y,z),(a,b,c) in zip(path,path[1:]):
        swim=x<14
        dy=b-y
        length=9 if dy>600 else 7 if swim and dy else 5 if swim else 3 if name=='rush' else 4
        for i in range(1,length+1):
            u=i/length
            height=y+dy*u
            if dy>600:
                u=max(0,(i-3)/6)
                height=y+(0,420,753,1001,1166,1249,1252,1177,1024,1000)[i]
            elif dy:
                u=max(0,(i-2)/(length-2))
                height=y+dy*min(1,i*.5)
            steps.append((round(1000*(x+.5+(a-x)*u)),round(height),round(1000*(z+.5+(c-z)*u))))
    assert len(steps)<186
    return steps


def measure(raw,version,stamp,collect=None):
    summary=verify.unique(rows(raw,'ford'),verify.key)
    assert summary.keys()=={(name,rep,i) for name in CASES for rep in range(stamp['count'])
                            for i in range(SIZES[rep%4])}
    planned={}
    def audit(key,row,track):
        name,rep,slot=key
        assert int(row['n'])==SIZES[rep%4] and int(row['wetStart'])>0
        if key[:2] not in planned:planned[key[:2]]=pilot(name,rep)
        route=planned[key[:2]]
        expected=route+[route[-1]]*(len(track)-len(route))
        trail=[tuple(int(f['p'+axis]) for axis in 'xyz') for f in track]
        assert all(math.dist(p,q)<2 for p,q in zip(trail,expected,strict=True)),(key,version)
        assert int(row['goal'])==0 or int(row['goal'])>=len(route)
        assert all(int(b['port'])>=int(a['port']) and int(b['fall'])>=int(a['fall'])
                   for a,b in zip(track,track[1:]))
        step=next(i for i,a in enumerate(trail) if a[0]>=14000)
        row['exitOwner']=step+1
        row['stopOwner']=len(route)
        row['pilot']=tuple(trail)
        def pos(f):return tuple(int(f[axis]) for axis in 'xyz')
        row['start']=pos(track[0])
        row['safe']=verify.arrive(row)
        row['toExit']=int(row['exit'])-step-1 if verify.natural_exit(row) else None
        row['toOwner']=int(row['goal'])-len(route) if row['safe'] else None
        row['stable']=row['safe'] and int(row['dry'])>=8
        row['displaced']=int(row['endGap'])>8000
        row['before']=bool(int(track[step]['port']))
        row['distance']=math.dist(pos(track[step]),trail[step])/1000
        row['swam']=(int(track[42]['x'])-int(track[18]['x']))/1200 if not int(track[42]['port']) else None
        if collect:collect(key,row,track)
    assert verify.verify_tracks(rows(raw,'tracks'),version,'ford',summary,audit)==len(summary)*260
    return summary


def stats(table):
    rows=list(table.values())
    q=verify.metrics(rows)
    q['wet']=round(q['wet']/len(rows),2)
    for field in ('before','stable','displaced','endWet'):
        q[field]=sum(r[field] for r in rows)
    return q


def report(table,label,detail=False):
    print(label,stats(table))
    if detail:
        for name in CASES:
            d=stats({k:v for k,v in table.items() if k[0]==name})
            print(label,name,' '.join(f'{f}={n}'for f,n in d.items() if n))


def compare(a,b):
    assert a.keys()==b.keys()
    for key in a:
        assert a[key]['pilot']==b[key]['pilot']
        assert math.dist(a[key]['start'],b[key]['start'])<100
    change=verify.paired(a,b)
    print({k:v for k,v in change.items()if k!='goals'})
    for field in ('swam','distance','toExit','toOwner'):
        matched=[k for k in a if all(t[k][field] is not None and (field!='distance' or
                 not t[k]['before'])for t in (a,b))]
        if matched:
            print(field,len(matched),'mean',*[round(statistics.mean(t[k][field] for k in matched),3)
                  for t in (a,b)])
    for f in ('fall','port','over','again','endWet','hopping'):
        def count(t,k):
            return t[k]['still']>=3 if f=='hopping' else bool(int(t[k][f]))
        print(f,'up/down by course',*[dict(Counter(k[0] for k in x if count(y,k) and not count(x,k)))
              for x,y in ((a,b),(b,a))])


def main():
    if not __debug__:raise RuntimeError('Keep assertions')
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--data',type=Path)
    cli.add_argument('--warm',action='store_true',help='Use the separate 220 tick control')
    cli.add_argument('--version',choices=VERSIONS)
    cli.add_argument('--capture',type=Path)
    cli.add_argument('--rate',type=int,choices=(20,88))
    cli.add_argument('--smoke',type=Path)
    cli.add_argument('--jar',type=Path)
    cli.add_argument('--detail',action='store_true')
    o=cli.parse_args()
    if not o.data:o.data=HERE/('ford-warm' if o.warm else 'ford')
    if o.smoke:
        if o.capture or not o.jar:cli.error('--smoke needs --jar')
        src,raw=read_source('ford',o.smoke,o.jar)
        report(measure(raw,'smoke',src),src['sha256'][:12],o.detail)
        return
    if o.capture and not (o.rate and o.version):cli.error('Specify --version and --rate for capture')
    for rate in ([o.rate] if o.rate else (20,88)):
        tables=[]
        for v in ([o.version] if o.version else VERSIONS):
            meta,raw=series('ford',measure,o.data,rate,v,o.capture,o.warm)
            data=measure(raw,v,meta)
            report(data,(rate,v),o.detail)
            tables.append(data)
        if len(tables)==2:compare(*tables)


if __name__=='__main__':main()
