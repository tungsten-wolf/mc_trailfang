"""Count real attacks, wearer concentration and break events separately.

Positive Paper damage callbacks can precede absorption by a vanilla coat.
Never convert them to HP loss or infer a kill. Slots are local to one game.
Run armored.py for the end-to-end replay checks and death ledger.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
from absent import tag
from armored import MODES,camp,protection
from study import rows

SIDES=('guard','escort')


def profile(name):
    src=camp('first',name)
    games={tag(v):v for v in rows(src/'results.csv.gz')}
    assert len(games)==744
    counts=defaultdict(Counter)
    contacts=defaultdict(Counter)
    gear=defaultdict(dict)
    for h in rows(src/'hits.csv.gz'):
        k=tag(h)
        r=games[k]
        srcid,i,t=map(int,(h['source'],h['victim'],h['tick']))
        n,m=int(r['team']),int(r['escort'])
        # Positive callbacks have already passed the observer's double
        # comparison. A value below .0005 can round to 0 in millipoints.
        assert 1<=t<=int(r['tick']) and int(h['damage'])>=0
        if i<0:continue
        assert i<n+m
        group=SIDES[int(i>=n)]
        key=k,group
        if h['damage']=='0':counts[key]['rounded']+=1
        if srcid==-1:
            assert group=='guard'
            assert h['type'] in ('ENTITY_ATTACK','ENTITY_SWEEP_ATTACK')
            counts[key]['sweep' if 'SWEEP' in h['type'] else 'direct']+=1
        elif srcid>=0:
            assert srcid<n+m and (srcid<n)!=(i<n)
            counts[key]['bites']+=1
            contacts[key][i]+=1
        else:
            counts[key]['environment']+=1
    mode=protection(name)
    if mode:
        for h in rows(src/'armor.csv.gz'):
            k=tag(h)
            r=games[k]
            n,m=int(r['team']),int(r['escort'])
            i,t,v=map(int,(h['slot'],h['tick'],h['value']))
            group=SIDES[int(i>=n)]
            key=k,group
            assert 0<=i<n+m and 1<=t<=int(r['tick'])
            state=gear[key]
            event=h['event']
            if event=='START':
                assert t==1 and i not in state and v==(0 if mode in ('both',group) else -1)
                state[i]=v
                continue
            assert state[i]>=0
            if event=='ZERO':
                counts[key]['zero']+=1
                continue
            if event=='BROKEN':
                assert v==-1
                counts[key]['broken']+=1
            else:
                assert event=='WEAR' and v>state[i]
                counts[key]['maxWear']=max(counts[key]['maxWear'],v)
            state[i]=v
    for k,r in games.items():
        for who in SIDES:
            key=k,who
            q=counts[key]
            n=int(r['team' if who=='guard' else 'escort'])
            if mode:assert len(gear[key])==n
            crosses=int(r['escortWolfHits' if who=='guard' else 'guardWolfHits'])
            bites=contacts[key]
            assert crosses==q['bites']==bites.total()
            q['slots']=n
            q['bitten']=len(bites)
            q['once']=sum(v==1 for v in bites.values())
            q['eight']=sum(v>=8 for v in bites.values())
            q['maxBites']=max(bites.values(),default=0)
    return games,counts


def report(label,split=False):
    games,log=profile(label)
    for feral in (('all','0','1') if split else ('all',)):
        keys={key for key,v in games.items() if feral in ('all',v['feral'])}
        for group in SIDES:
            stats=[log[k,group] for k in keys]
            total=Counter()
            for q in stats:total.update(q)
            for f in ('maxBites','maxWear'):total[f]=max(q[f] for q in stats)
            print(label,feral,len(keys),group,*[f'{f}={total[f]}' for f in
                'slots bites bitten once eight maxBites direct sweep environment maxWear broken zero rounded'.split()])
    return set(games)


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('--arms',nargs='+',default=['plain',*MODES],choices=('plain',*MODES))
    p.add_argument('--split',action='store_true')
    o=p.parse_args()
    sets=[report(label,o.split)for label in o.arms]
    assert all(s==sets[0]for s in sets)
