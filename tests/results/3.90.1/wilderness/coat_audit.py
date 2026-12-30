"""Offline pack armor. Separate callbacks, equipment and death on Paper."""
from collections import defaultdict
from study import rows

MODES=('both','guard','escort')
COUNTS=[who+f for who in ('guard','escort')for f in ('Wear','Breaks','Zero','Deflected','Touched')]
def armor_events(folder,mode,data,hits,tag):
    assert mode in MODES
    state=defaultdict(dict)
    touched=defaultdict(set)
    attack=defaultdict(list)
    for k,r in data.items():
        for field in COUNTS:r[field]=0
        for e in hits[k]:
            if int(e['source'])>=0:attack[k,int(e['source'])].append(int(e['tick']))
    for e in rows(folder/'armor.csv.gz'):
        k=tag(e)
        r=data[k]
        t,i,v,s=(int(e[f])for f in ('tick','slot','value','source'))
        n,m=r['team'],r['escort']
        assert 1<=t<=r['tick'] and 0<=i<n+m,(k,e)
        who='guard'if i<n else 'escort'
        event=e['event']
        if event=='START':
            assert t==1 and i not in state[k] and s==-3 and v==(0 if mode in (who,'both')else -1),(k,e)
            state[k][i]=(v,t)
            continue
        old,last=state[k][i]
        assert old>=0 and last<=t,(k,e,old,last)
        if event=='ZERO':
            assert v>=0 and -3<=s<n+m
            if s>=0:
                assert (s<n)!=(i<n) and any(0<=t-a<=80 for a in attack[k,i]),(k,e,attack[k,i])
                r[who+'Deflected']+=1
            r[who+'Zero']+=1
            state[k][i]=(old,t)
        else:
            assert s==-3 and event in ('WEAR','BROKEN')
            if event=='BROKEN':
                assert v==-1
                r[who+'Breaks']+=1
            else:
                assert v>old
                r[who+'Wear']+=v-old
            touched[k,who].add(i)
            state[k][i]=(v,t)
    assert state.keys()==data.keys()
    for k,r in data.items():
        assert len(state[k])==r['team']+r['escort']
        for who in ('guard','escort'):
            r[who+'Touched']=len(touched[k,who])
            assert r[who+'Breaks']<=r[who+'Touched']

def losses(k,r,died,tracks):
    """Do not infer a death from event damage, or an unload from missing HP alone."""
    n=r['team']
    clocks=tuple(sorted(t for i,t in died.items()if i<n))
    assert len(clocks)==r['guardLoss']
    assert len(died)-len(clocks)==r['escortLoss']==r['escortDeaths']
    end=r['empty']+r['homeTicks']
    absent=r['deaths']
    unseen={i:tracks[i]for i in range(n)if i not in died and int(tracks[i]['tick'])<4*(end//4)}
    assert absent==len(unseen)+len(clocks),(k,died,unseen,absent)
    for i,t in died.items():
        assert int(tracks[i]['tick'])<=t<=r['tick']
    r.update(lethal=clocks,absentAtEnd=absent,unobserved=len(unseen),lastKnown=unseen,
             deaths=len(clocks),wipe=int(len(clocks)==n))
    if unseen and r['outcome']=='PACK':r['outcome']='UNOBSERVED'
