"""Check actual reservation decisions against the initiating bite and the
next 14 ticks. Complete bite windows and individual orders are separate:
two guards can be chosen on one hit. The sampled motive is not a hit."""
from argparse import ArgumentParser
from collections import Counter,defaultdict
import json
from study import HERE,META,rows,write
from skirmish import inputs,tag
from backstop import LABELS
from picket_run import expected

FIELDS=('initiators orders held ready visible screen marked next14 aimed14 picked14 other14'
        ' before14 changed14 doubles').split()

def examine(label,n,m,end,hits,orders,moves):
    assert label in LABELS
    by_event=defaultdict(list)
    for row in orders:
        t,a,b,w,held,d,r=(int(row[k])for k in 'tick attacker nextDog guard retained gap reach'.split())
        assert 1<=t<=end and 0<=w<n+m and 0<=a<n+m and 0<=b<n+m and a!=b
        us=w<n
        assert (a>=n)==(b>=n)==us
        owner=-2 if us else -1
        assert (t,a,owner) in hits
        assert held in (0,1) and 0<=d<=4500 and 0<=r<=4800
        if label=='gate':assert held==0
        if label=='reservebite':assert held==1
        by_event[t,a,owner].append((w,b,held))
    for (t,a,owner),assign in sorted(by_event.items()):
        us=owner==-2
        guards={x for x,_,_ in assign}
        targets={x for _,x,_ in assign}
        assert 1<=len(assign)<=2 and len(guards)==len(targets)==len(assign)
        assert len(assign)<2 or (n if us else m)>=7
        assert a not in targets
        full=t+14<=end
        # Explicitly exclude the initiating tick. Later events in that
        # tick are neither evidence of a later recovery nor a new turn.
        events=[(j,x,y) for j,x,y in hits if t<j<=t+14]
        after=[(j,x)for j,x,y in events if y==owner and (n<=x<n+m if us else 0<=x<n)]
        hits_by=[(j,x,y)for j,x,y in events if x in guards and y in targets]
        marked=[(j,x,y)for j,x,y in hits_by if any(x==w and y==b for w,b,_ in assign)]
        selected=set(y for j,x,y in marked)
        screens={w for j,w in moves if t<=j<t+14 and w in guards}
        if label=='reservebite':assert not screens
        # Only credit hits strictly earlier than the next registered
        # damage tick. Concurrent damage has no reliable causal order.
        ahead=any(j<(after[0][0] if after else t+15) for j,x,y in marked)
        first=after[0][1] if after else None
        item=dict(initiators=1,orders=len(assign),held=sum(v for w,b,v in assign),
                  ready=int(full),visible=len(assign)*int(full),screen=len(screens),marked=len(selected),
                  next14=int(full and bool(after)),aimed14=int(full and first in targets),
                  picked14=int(full and bool(marked)),other14=int(full and first is not None and first!=a),
                  before14=int(full and ahead),changed14=int(full and ahead and first not in targets and first is not None),
                  doubles=int(len(assign)>1))
        assert list(item)==FIELDS
        yield 'us' if us else 'them',item

def run(mode,label):
    folder=HERE/('meet-'+mode)/label
    source=json.loads((HERE/('camp-'+mode)/label/'source.json').read_text())
    assert source['gate'] and source['screenTrial'] and source['jar']==expected(label)
    rounds={tag(r):r for r in inputs(folder,'results')}
    hits,orders,moves=(defaultdict(list) for i in range(3))
    for r in inputs(folder,'hits'):hits[tag(r)].append(tuple(int(r[k])for k in ('tick','source','victim')))
    for r in inputs(folder,'gate'):orders[tag(r)].append(r)
    for r in rows(folder/'tracks.csv.gz'):
        if r['why']=='TRIAL_GATE':moves[tag(r)].append((int(r['tick']),int(r['slot'])))
    assert len(rounds)==248 and orders.keys()<=rounds.keys()==hits.keys()
    assert moves.keys()<=orders.keys()
    target=HERE/'screens'/mode
    target.mkdir(exist_ok=True,parents=True)
    table=defaultdict(Counter)
    with write(target/(label+'-gate.csv.gz'))as w:
        w.writerow([*META,'escort','side',*FIELDS])
        for k,v in sorted(rounds.items()):
            groups=defaultdict(Counter)
            for side,facts in examine(label,int(v['team']),int(v['escort']),int(v['tick']),hits[k],orders[k],moves[k]):
                groups[side].update(facts)
            for side,c in sorted(groups.items()):
                w.writerow([*k,side,*(c[f]for f in FIELDS)])
                table[side].update(c)
                table[side]['battles']+=1
    with write(target/(label+'-gate-totals.csv.gz'))as w:
        w.writerow(['side','battles',*FIELDS])
        for k in ('us','them'):
            c=table[k]
            result=[k,c['battles'],*(c[f]for f in FIELDS)]
            w.writerow(result)
            print(mode,label,*result)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=['posts','duel','engage'])
    p.add_argument('labels',nargs='*',default=list(LABELS))
    args=p.parse_args()
    for variant in args.labels:
        if variant not in LABELS:p.error(variant)
        run(args.mode,variant)
