"""Check actual pack contact against the last strictly earlier 4-tick sample.
Population: active owner fights with a real enemy escort only.
No damage or actor identity is inferred from positions.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
from study import HERE,META,rows,write
from skirmish import tag,verify

def distance2(a,b):
    return sum((a[i]-b[i])**2 for i in range(3))

def analyse(row,frames):
    events=[tuple(int(x[k])for k in ('tick','source','victim'))for x in row['events']]
    n=row['team']
    positions=[j for j,(t,a,w)in enumerate(events)if w==-2 and a>=n and t>1]
    hits=[events[j][:2] for j in positions]
    c=Counter()
    c.update(played=row['tick'],owner=row['ownerDead'],fatal=row['killedByPet'])
    if c['fatal']:
        assert hits
        t,a=hits[-1]
        c['seenLast']=int(any(i==a for j,i in hits[:-1]))
        c['recentLast']=int(any(i==a and 0<t-j<=80 for j,i,v in events))
        last4=[a for t,a,v in events if v==-2 and t>1][-4:]
        c['last4']=int(len(set(last4))==4 and min(last4)>=n)
    details=[]
    for order,(t,a)in zip(positions,hits):
        assert t>1
        prev=max(1,(t-1)//4*4)
        g=frames.get(prev,{})
        c['hits']+=1
        c['repeat']+=any(i==a and 0<t-j<=80 for j,i,v in events)
        # An earlier event in the same tick is not an answer to this bite.
        replies=[j-t for j,i,w in events[order+1:] if w==a and 0<=i<n and 0<=j-t<=10]
        c['response']+=bool(replies)
        c['instant']+=bool(replies and min(replies)<=2)
        if a not in g or -2 not in g:
            c['missing']+=1
            continue
        p=g[-2]
        looking=g[a][4]==-2
        c['aim']+=looking
        c['nearAim']+=looking and distance2(g[a],p)<4800**2
        friends=[v for k,v in g.items() if 0<=k<n and distance2(v,p)<=4000**2]
        enemies=[v for k,v in g.items() if k>=n and distance2(v,p)<=4000**2]
        wet=sum(v[3] for v in friends)
        cover=sum(v[5]=='PET_SCREEN' for v in friends)
        c['near']+=bool(friends)
        c['near3']+=len(friends)>=3
        c['wet3']+=wet>=3
        c['screen']+=cover>0
        details.append([t,a,prev,int(looking),len(friends),wet,len(enemies),cover,min(replies,default=-1)])
    assert c['hits']==row['hitsPet']
    for tick,g in frames.items():
        # Complete four-tick windows only. This classifies individual
        # escorts, so the number of windows grows with escort size.
        if tick<4 or tick+4>row['tick'] or -2 not in g:continue
        for slot,dog in g.items():
            if slot<n or distance2(dog,g[-2])>=4800**2:continue
            target=dog[4]==-2
            hit=any(a==slot and 0<t-tick<=4 for t,a in hits)
            c['watched' if target else 'other']+=1
            if hit:c['followed' if target else 'surprise']+=1
    return c,details

def report(dual,label):
    root=HERE/('intercept' if dual else 'skirmish')/label
    data=verify(root)
    path=HERE/'escorts'/('help' if dual else 'active')
    path.mkdir(exist_ok=True,parents=True)
    frames=defaultdict(lambda:defaultdict(dict))
    for v in rows(root/'tracks.csv.gz'):
        if v['escort']=='0':continue
        frame=frames[tag(v)][int(v['tick'])]
        slot=int(v['slot'])
        assert slot not in frame
        frame[slot]=(*(int(v[f])for f in ('x','y','z','wet','target')),v['why'])
    assert len(frames)==248
    groups=defaultdict(Counter)
    names='played owner fatal seenLast recentLast last4 hits repeat response instant missing aim nearAim near near3 wet3 screen watched followed other surprise'.split()
    with write(path/f'signals-{label}.csv.gz')as out,write(path/f'incidents-{label}.csv.gz')as log:
        out.writerow([*META,'escort',*names])
        log.writerow([*META,'escort','hit','attacker','frame','aim','guards4','wet4','enemies4','screen4','replyDelay'])
        for k,g in sorted(frames.items()):
            v=data[k]
            result,lines=analyse(v,g)
            for h in lines:log.writerow([*k,*h])
            out.writerow([*k,*(result[s]for s in names)])
            for code in ['every',v['style']]:
                groups[code].update(result)
                if result['fatal']:groups['fatal_'+code].update(result)
    for group in sorted(groups):
        c=groups[group]
        assert c['missing']==0
        print(root.parent.name,label,group,'owner fatal aim/hits contact4 cover4 windowHits/windows',
              c['owner'],c['fatal'],f"{c['aim']}/{c['hits']}",c['near'],c['screen'],f"{c['followed']}/{c['watched']}")

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--defend',action='store_true')
    p.add_argument('--label',choices=['base','candidate'])
    a=p.parse_args()
    for id in ([a.label] if a.label else ('base','candidate')):report(a.defend,id)
