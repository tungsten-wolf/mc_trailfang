"""Audit the counterfactual order at decision time and match to actual hits.
No inference from a nearby dot in a four-tick sample is used for eligibility.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
import json
from study import HERE,META,write
from skirmish import inputs,tag
from turns import LABELS
from picket_run import expected

FIELDS=('ready weak multi offer swap delayed changedHit sameFirst sameOther lost next12 other12 alive26'
        ' incoming26 original26').split()

def code(row):
    return tuple(int(row[k])for k in ('tick','source','victim'))

def confirm(label,n,m,end,events,choices):
    accepted=set()
    consumed=set()
    for row in choices:
        t,w,a,b,count,weak,age=(int(row[k]) for k in 'tick dog first chosen options weak age'.split())
        first,best=(None if not row[k] else int(row[k]) for k in ('cosFirst','cosChosen'))
        action=row['action']
        assert action in ('KEEP','WOULD','SWAP','HOLD') and label in LABELS
        assert 1<=t<=end and 0<=age<26 and 0<=w<n+m and 0<=a<n+m and 0<=b<n+m
        own=w>=n
        assert (a<n)==(b<n)==own and weak in (0,1)
        assert 1<=count<=(n if own else m) and (a==b or count>=2)
        assert all(x is None or -1000<=x<=1000 for x in (first,best))
        assert first is None or best is not None and first<=best
        assert (a!=b or first==best)
        if count==1:assert a==b
        owner=-2 if own else -1
        # The victim's damage may have happened on either side of the
        # plugin scheduler's clock boundary within the very same tick.
        wound=[j for j,x,y in events if j<=t and x==w and y==owner]
        assert wound and abs(t-wound[-1]-age)<=1,(row,wound)
        hold=action=='HOLD'
        offered=action in ('WOULD','SWAP')
        if offered:
            assert weak and a!=b and (action=='WOULD')==(label=='observe')
            assert first is not None and first<=200 and best>=400 and best-first>=550
        if hold:
            assert label=='angle4' and weak and age<4 and a==b and first<=-400
        elif weak and first is not None and first<200 and best>=401 and best-first>=552:
            assert offered
        if not hold:
            claim=t,w,a
            assert claim not in accepted
            accepted.add(claim)
        dealt=[x for j,x,y in events if j==t and y==w and (0<=x<n if own else n<=x<n+m)]
        if hold:assert a not in dealt
        replaced=int(action=='SWAP' and b in dealt)
        if replaced:
            assert (t,b,w) not in consumed
            consumed.add((t,b,w))
        after=[(j,x) for j,x,y in events if t<j<=t+26 and y==owner and (n<=x<n+m if own else 0<=x<n)]
        ran=int(t+26<=end)
        next12=bool(after and after[0][0]<=t+12)
        item=dict(ready=int(not hold),weak=weak*int(not hold),multi=int(count>1),offer=int(offered),
                  swap=int(action=='SWAP'),delayed=int(hold),changedHit=replaced,
                  sameFirst=int(a in dealt),sameOther=int(bool(dealt) and a not in dealt),lost=int(not dealt),
                  next12=ran*int(next12),other12=ran*int(next12 and after[0][1]!=w),alive26=ran,
                  incoming26=ran*len(after),original26=ran*int(any(x==w for j,x in after)))
        assert list(item)==FIELDS
        yield 'us' if own else 'them',action,item

def run(mode,label):
    folder=HERE/('meet-'+mode)/label
    source=json.loads((HERE/('camp-'+mode)/label/'source.json').read_text())
    assert source['turns'] and source['screenTrial'] and source['jar']==expected(label)
    rounds={tag(r):r for r in inputs(folder,'results')}
    decisions=defaultdict(list)
    events=defaultdict(list)
    for r in inputs(folder,'hits'):events[tag(r)].append(code(r))
    for r in inputs(folder,'turns'):decisions[tag(r)].append(r)
    assert len(rounds)==248 and decisions and decisions.keys()<=rounds.keys()==events.keys()
    target=HERE/'screens'/mode
    target.mkdir(exist_ok=True,parents=True)
    table=defaultdict(Counter)
    with write(target/(label+'-turns.csv.gz'))as w:
        w.writerow([*META,'escort','side','action',*FIELDS])
        for k,v in sorted(rounds.items()):
            groups=defaultdict(Counter)
            for side,action,facts in confirm(label,int(v['team']),int(v['escort']),int(v['tick']),events[k],decisions[k]):
                groups[side,action].update(facts)
                if action!='HOLD':groups[side,'eligible'].update(facts)
            for (side,action),c in sorted(groups.items()):
                w.writerow([*k,side,action,*(c[f]for f in FIELDS)])
                table[side,action].update(c)
                table[side,action]['battles']+=1
    with write(target/(label+'-decisions.csv.gz'))as w:
        w.writerow(['side','action','battles',*FIELDS])
        for k,c in sorted(table.items()):
            result=[*k,c['battles'],*(c[f]for f in FIELDS)]
            w.writerow(result)
            if k[0]=='us':print(mode,label,*result)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=['posts','duel','engage'])
    p.add_argument('labels',nargs='*',default=list(LABELS))
    args=p.parse_args()
    for variant in args.labels:
        if variant not in LABELS:p.error(variant)
        run(args.mode,variant)
