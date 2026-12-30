"""Measure existing guard bites on wolves, with the last strictly earlier
position sample and a later sample. These are positions, not velocity or new
damage permissions. A short fight contributes to coverage but not to all
fixed-horizon outcomes. Count the next hit separately from the same attacker.
"""
from argparse import ArgumentParser
from collections import defaultdict
from math import hypot
from study import HERE,META,rows,write
from skirmish import tag,inputs

ROLES=('duel','engage','posts','reply')
def bearing(center,friend,rival):
    ax,az=rival[0]-center[0],rival[1]-center[1]
    dx,dz=rival[0]-friend[0],rival[1]-friend[1]
    a,b=hypot(ax,az),hypot(dx,dz)
    if min(a,b)<200:return 'overlap',None
    cosine=max(-1.,min(1.,(ax*dx+az*dz)/(a*b)))
    return ('away' if cosine>=.4 else 'toward' if cosine<=-.4 else 'across'),round(cosine,4)

def distance(a,b):
    return round(hypot(a[0]-b[0],a[1]-b[1]))

def scan(n,end,events,track):
    charged={}
    last={}
    used=set()
    for order,(t,a,v)in enumerate(events):
        if a>=n:
            last[a]=t
            if v==-2:charged[a]=t,order
        if not 0<=a<n or v<n or v not in charged:continue
        origin,incident=charged[v]
        if t-origin>=26 or incident in used:continue
        used.add(incident)
        # First real counter per injury to the handler. An answer may
        # follow a second injury to another guard within the same window.
        prev=max(1,4*((t-1)//4))
        later=4*((t+7)//4)
        assert 1<=t-prev<=4 and 4<=later-t<=7
        old=track.get(prev,{})
        new=track.get(later,{})
        if not all(i in old for i in (-2,a,v)):
            raise AssertionError((order,t,prev,a,v))
        axis,dot=bearing(old[-2],old[a],old[v])
        gap=distance(old[v],old[-2])
        after=distance(new[v],new[-2]) if v in new and -2 in new else None
        nearby=sum(i>=n and i!=v and p[2]==-2 and distance(p,old[-2])<=2650 for i,p in old.items())
        incoming=[(j-t,b)for j,b,w in events[order+1:]if b>=n and w==-2 and j-t<=26]
        following=incoming[0]if incoming else None
        lag=t-origin
        yield dict(event=incident,bite=origin,counter=t,guard=a,dog=v,lag=lag,rest=t-last[v],
                   before=prev,after=later,axis=axis,dot=dot,threats=nearby,
                   focus=int(old[v][2]==-2),gap=gap,nextGap=after,seen=int(after is not None),
                   shift=None if after is None else after-gap,window=int(t+26<=end),
                   nextTick=None if not following else following[0]+t,nextDog=None if not following else following[1],
                   same=int(any(k==v for j,k in incoming)),swapped=int(bool(following and following[1]!=v)),
                   rapid=int(bool(following and following[0]<=12)),hits=len(incoming))

def summarize(cases):
    pool=[r for r in cases if r['window']]
    gap=[r for r in cases if r['seen']]
    return [len(cases),len(gap),sum(r['gap'] for r in gap),sum(r['shift'] for r in gap),
            len(pool),*(sum(r[f]for r in pool)for f in ('same','swapped','rapid','hits'))]

def report(mode,version):
    root=HERE/('meet-'+mode)/version
    info={tag(r):r for r in inputs(root,'results')}
    assert len(info)==248
    loc=defaultdict(lambda:defaultdict(dict))
    attacks=defaultdict(list)
    for e in inputs(root,'hits'):
        attacks[tag(e)].append(tuple(int(e[k])for k in ('tick','source','victim')))
    for s in rows(root/'tracks.csv.gz'):
        k=tag(s)
        t,i=int(s['tick']),int(s['slot'])
        if i==-1:continue
        assert i not in loc[k][t]
        loc[k][t][i]=tuple(int(s[f])for f in ('x','z','target'))
    assert attacks.keys()==info.keys()==loc.keys()
    dest=HERE/'angles'
    dest.mkdir(exist_ok=True)
    name=mode+'-'+version
    group=defaultdict(list)
    fields=None
    with write(dest/(name+'.csv.gz'))as w:
        for k,r in sorted(info.items()):
            events=attacks[k]
            n,m,end=(int(r[f])for f in ('team','escort','tick'))
            inc=sum(a>=n and v==-2 for t,a,v in events)
            answers=list(scan(n,end,events,loc[k]))
            assert len(answers)<=inc and len(answers)<=int(r['guardWolfHits'])
            for e in answers:
                if not fields:
                    fields=list(e)
                    w.writerow([*META,'escort',*fields])
                assert list(e)==fields and 0<=e['guard']<n<=e['dog']<n+m
                w.writerow([*k,*e.values()])
                for key in ('all',e['axis']):
                    for count in ('all','crowd' if e['threats'] else 'alone'):
                        for lag in ('all','early' if e['lag']<=6 else 'middle' if e['lag']<=13 else 'late'):
                            group[key,count,lag].append(e)
    with write(dest/(name+'-totals.csv.gz'))as w:
        w.writerow('axis traffic lag cases seen gap shift window same swapped rapid hits'.split())
        for k,g in sorted(group.items()):
            s=summarize(g)
            w.writerow([*k,*s])
            if k[1:] == ('all','all'):print(name,*k,*s)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('modes',nargs='*',default=list(ROLES))
    from picket_run import TRIALS
    p.add_argument('--versions',choices=('base','candidate',*TRIALS),nargs='+',default=['candidate','base'])
    a=p.parse_args()
    for role in a.modes:
        if role not in ROLES:p.error(role)
        for v in a.versions:report(role,v)
