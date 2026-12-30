"""How often is a second wolf already threatening the player before an answer?
The distances are descriptive. No sight line or attack permission is inferred.
"""
from argparse import ArgumentParser
from collections import defaultdict,Counter
from study import HERE,META,rows,write
from skirmish import inputs,tag
from angles import distance

FIELDS=('fast rapidOther near alone first second four marked nearby free recent recovering'
        ' handler answered').split()

def inspect(n,w,old,guard,time,bite,before,events):
    home=before[-2]
    rival=before[w]
    gap=distance(home,rival)
    others=sorted((distance(home,q),j)for j,q in before.items() if j>=n and j!=old and q[2]==-2)
    rank=next((i for i,(_,j)in enumerate(others,1)if j==w),None)
    j=next(i for i,(t,a,v)in enumerate(events) if t==bite and a==w and v==-2)
    # Use complete earlier ticks for history. Later events in the same tick
    # are deliberately excluded when asking whether a friend hit it first.
    attacks=[(t,v) for t,a,v in events[:j] if a==w and time-80<t<time]
    last=time-attacks[-1][0] if attacks else None
    helpers=[i for i,p in before.items() if 0<=i<n and abs(p[3]-rival[3])<=1450 and i!=guard and distance(rival,p)<1900]
    available=[i for i in helpers if not any(time-18<t<time and a==i for t,a,v in events[:j])]
    return dict(gap=gap,rank=rank,last=last,marked=int(rival[2]==-2),first=int(rank==1),second=int(rank in (1,2)),
                four=int(gap<4000),nearby=int(bool(helpers)),free=int(bool(available)),
                recent=int(bool(attacks)),recovering=int(last is not None and last<18),
                handler=int(any(v==-2 for t,v in attacks)),
                answered=int(any(0<=a<n and v==w and time<=t for t,a,v in events[:j])))

def profile(mode,version):
    root=HERE/('meet-'+mode)/version
    events=defaultdict(list)
    positions=defaultdict(lambda:defaultdict(dict))
    for e in inputs(root,'hits'):
        events[tag(e)].append(tuple(int(e[q])for q in ('tick','source','victim')))
    for e in rows(root/'tracks.csv.gz'):
        i=int(e['slot'])
        if i!=-1:
            positions[tag(e)][int(e['tick'])][i]=tuple(int(e[q])for q in ('x','z','target','y'))
    assert len(events)==248 and positions.keys()==events.keys()
    table=defaultdict(Counter)
    name=mode+'-'+version
    out=HERE/'angles'
    with write(out/(name+'-second.csv.gz'))as writer:
        writer.writerow([*META,'escort','event','counter','guard','dog','before','nextDog','nextTick',
                         'gap','rank','last',*FIELDS])
        for z in rows(out/(name+'.csv.gz')):
            if not int(z['window']):continue
            k=tag(z)
            event,t,a,w,b=(int(z[f])for f in 'event counter guard dog before'.split())
            assert 0<t-b<=4
            rapid=int(z['rapid'])
            other=rapid*int(z['swapped'])
            nearby=bool(int(z['threats']))
            stats=dict(fast=rapid,rapidOther=other,near=int(nearby),alone=int(not nearby))
            if other:
                i,j=int(z['nextDog']),int(z['nextTick'])
                assert i!=w and t<=j<=t+12
                stats.update(inspect(int(z['team']),i,w,a,t,j,positions[k][b],events[k]))
            writer.writerow([*k,event,t,a,w,b,z['nextDog'],z['nextTick'],*(stats.get(q) for q in ['gap','rank','last',*FIELDS])])
            for key in ('all',z['axis']):
                for group in ('all','crowd' if nearby else 'alone'):
                    dest=table[key,group]
                    dest['windows']+=1
                    dest.update({f:stats.get(f,0) for f in FIELDS})
    with write(out/(name+'-waves.csv.gz'))as writer:
        writer.writerow(['axis','traffic','windows',*FIELDS])
        for group,c in sorted(table.items()):
            assert c['second']<=c['marked']<=c['rapidOther']<=c['fast']<=c['windows']==c['near']+c['alone']
            values=[*group,c['windows'],*(c[f]for f in FIELDS)]
            writer.writerow(values)
            if group[0]=='all':print(name,*values)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    from picket_run import TRIALS
    p=ArgumentParser(description=__doc__)
    p.add_argument('modes',nargs='*',default=['duel','engage'],choices=None)
    p.add_argument('--versions',choices=['base','candidate',*TRIALS],nargs='+',default=['base','candidate'])
    args=p.parse_args()
    for m in args.modes:
        if m not in ['duel','engage','posts','reply']:p.error(m)
        for v in args.versions:profile(m,v)
