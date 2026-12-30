"""How informative is looking at the player? Compare simple warnings on the
same actor windows. No assumptions about a guaranteed block or a new attack.
"""
import argparse, itertools, math
from collections import defaultdict,Counter
from study import HERE,META,write,rows
from skirmish import tag,verify

RULES='aim close ready press select pair'.split()
FIELDS='windows given hit correct complete urgent watched anyHit picked first'.split()
# Read at the end of t. The next complete 4 ticks and the next 5..12
# ticks are separate prediction targets. Censored windows never count as
# misses; recall uses all hits, even if the encounter ended early.

def distance(a,b):
    return math.dist(a[:3],b[:3])

def select(group,before,n,now,last,span):
    """Only inputs available at t: earlier positions, targets and damage."""
    owner=group.get(-2)
    if not owner:return {k:() for k in RULES}
    close,aim,ready,press=set(),set(),set(),set()
    rank=[]
    for i,w in group.items():
        if i<n or w[3]!=-2:continue
        d=distance(w,owner)
        if d>=4800:continue
        aim.add(i)
        if d<=2650:close.add(i)
        # A bite can fail to reset an attack clock. Treat a recent
        # positive hit by the same dog as evidence of a pause only.
        rest=max(last.get(i,-1000)+18-now,last.get(-2,-1000)+10-now)
        if rest>span:continue
        ready.add(i)
        old=distance(before[i],before[-2]) if i in before and -2 in before else d
        closing=max(-1250,min(1250,old-d))
        if d<=2300 or d<=4000 and d-.85*closing<=2700:
            press.add(i)
        rank.append((d-.6*closing+max(0,rest-3)*140,i))
    order=[i for score,i in sorted(rank)]
    return dict(aim=aim,close=close,ready=ready,press=press,select=order[:1],pair=order[:2])

def scores(row,frames):
    n=row['team']
    hits=sorted((int(r['tick']),int(r['source']),int(r['victim']))for r in row['events'])
    incoming=[(t,i)for t,i,j in hits if i>=n and j==-2 and t>1]
    assert len(incoming)==row['hitsPet'] and len(incoming)==len(set(incoming))
    # One real bite is counted at most once for recall, even if the
    # early interval overlaps another early interval.
    scores=defaultdict(Counter)
    predicted=defaultdict(set)
    names=[('next',1,4),('early',5,12)]
    last={}
    cursor=0
    for t,group in sorted(frames.items()):
        if t%4 or t>=row['tick']:continue
        while cursor<len(hits) and hits[cursor][0]<=t:
            tick,i,j=hits[cursor];cursor+=1
            if i>=n:last[i]=tick
            if j==-2:last[-2]=tick
        for phase,lo,hi in names:
            future={(tick,i)for tick,i in incoming if lo<=tick-t<=hi}
            choices=select(group,frames.get(t-4,{}),n,t,last,hi)
            for rule,targets in choices.items():
                c=scores[phase,rule]
                good={(tick,i)for tick,i in future if i in targets}
                predicted[phase,rule].update(good)
                if t+hi>row['tick']:continue
                c['windows']+=1
                c['given']+=len(targets)
                c['hit']+=len(future)
                c['correct']+=len({i for tick,i in good})
                c['complete']+=bool(targets)
                c['urgent']+=bool(good)
                c['watched']+=bool(choices['aim'])
                c['anyHit']+=bool(future)
    for phase,rule in itertools.product((s[0]for s in names),RULES):
        c=scores[phase,rule]
        c['picked']=len(predicted[phase,rule])
        c['first']=int(bool(incoming) and incoming[0] in predicted[phase,rule])
        c['hits']=len(incoming)
        c['hurt']=int(bool(incoming))
        assert c['correct']<=c['given'] and c['picked']<=c['hits']
    return scores

def report(which,label):
    path=HERE/which/label
    data=verify(path)
    groups=defaultdict(Counter)
    bundles=defaultdict(lambda:defaultdict(dict))
    for x in rows(path/'tracks.csv.gz'):
        if x['escort']=='0':continue
        t,slot=int(x['tick']),int(x['slot'])
        if slot!=-2 and slot<int(x['team']):continue
        actors=bundles[tag(x)][t]
        assert slot not in actors
        actors[slot]=tuple(int(x[k])for k in ('x','y','z','target'))
    assert set(bundles)=={k for k in data if int(k[-1])}
    base=HERE/'escorts'/which
    base.mkdir(exist_ok=True,parents=True)
    fields=FIELDS+['hits','hurt']
    with write(base/f'cue-{label}.csv.gz')as out:
        out.writerow([*META,'escort','phase','rule',*fields])
        for k,frames in sorted(bundles.items()):
            for (phase,rule),c in sorted(scores(data[k],frames).items()):
                out.writerow([*k,phase,rule,*(c[f] for f in fields)])
                groups[phase,rule].update(c)
    with write(base/f'cue-totals-{label}.csv.gz')as out:
        out.writerow(['phase','rule',*fields])
        for (phase,rule),c in sorted(groups.items()):
            out.writerow([phase,rule,*(c[f]for f in fields)])
            print(phase,rule,*[str(c[u])+'/'+str(c[v]) for u,v in (
                ('correct','given'), ('urgent','complete'),('picked','hits'),('first','hurt'))])
    ref=HERE/'escorts'/('active'if which=='skirmish'else'help')/f'signals-{label}.csv.gz'
    if which in ('skirmish','intercept') and ref.exists():
        first=groups['next','aim']
        for a,b in (('watched','given'),('followed','correct'),('hits','hits')):
            assert sum(int(r[a]) for r in rows(ref))==first[b],(which,label,a,b)

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--set',choices=['skirmish','intercept','rematch-fresh','rematch-limited'])
    p.add_argument('--label',choices=['base','candidate'])
    opts=p.parse_args()
    for which in [opts.set]if opts.set else ['skirmish','intercept','rematch-fresh','rematch-limited']:
        for label in [opts.label]if opts.label else ['base','candidate']:
            report(which,label)
