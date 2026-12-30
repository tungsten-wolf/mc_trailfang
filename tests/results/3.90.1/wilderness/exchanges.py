"""One blade exchange, then real pack combat. Keep hit order within each tick.

Both owners are present, both pets and players can retaliate, neither player
swings after tick one. A new attacker is counted from damage, not targeting.
"""
from argparse import ArgumentParser
from collections import defaultdict, Counter
import json
from pathlib import Path
from study import HERE,rows,write
from support import audit,REPLY,IRON,TRAIL

IDS=('base','candidate')
STATS=('fights ownerDead fatal bitten hits actors changes terminalNew immediate '
       'windows answer26 followed26 other26 repliedThenOther same26 '
       'fell fellWhileAttacking anotherBeforeDeath anotherAfterDeath').split()
OP={-2:-1,-1:-2}

def bundle(k,r,hits,life):
    mode,v,seed,area,style,n,m=k
    tMax=int(r['tick'])
    assert int(r['team'])==n and int(r['escort'])==m and int(r['openingOnly'])
    assert bool(int(r['rivalGuards']))==(mode!='reply'and mode not in TRAIL)
    assert int(r.get('ironPair',0))==(mode in IRON) and not int(r['barding'])
    assert not int(r['invalid']) and int(r['checked'])==int(r['wolfTicks'])
    assert int(r['helperHits'])==int(r['helperStrikes'])==1
    losses={}
    for e in life:
        if e['event']!='DIED':continue
        idx,step=map(int,(e['slot'],e['tick']))
        assert 0<=idx<n+m and 1<=step<=tMax and idx not in losses
        losses[idx]=step
    assert sum(i<n for i in losses)==int(r['deaths'])==int(r['guardLoss'])
    assert sum(i>=n for i in losses)==int(r['escortDeaths'])==int(r['escortLoss'])
    seq=[]
    blades=[]
    cross=Counter()
    for e in hits:
        t,a,b,d=[int(e[f])for f in ('tick','source','victim','damage')]
        assert 1<=t<=tMax and (not seq or t>=seq[-1][0])
        assert -3<=a<n+m and -2<=b<n+m
        if a in OP:
            assert t==1
            if b==OP[a]:blades.append(a)
            else:assert e['type']=='ENTITY_SWEEP_ATTACK'
        if a>=0:
            assert b==(-1 if a<n else -2) or b>=0 and (a<n)!=(b<n)
            if b>=0:cross[a<n]+=1
        seq.append([t,a,b,d])
    assert cross[True]==int(r['guardWolfHits']) and cross[False]==int(r['escortWolfHits'])
    assert blades==([-2,-1] if mode.removeprefix('walk-')=='host' else [-1,-2])
    for i,step in losses.items():
        last=max(t for t,a,b,d in seq if b==i)
        assert abs(last-step)<=1 and not any(t>step+1 and a==i for t,a,b,d in seq)
    return dict(mode=mode,v=v,site=('A' if seed==9840117 else 'B')+area[1:],place=str(seed)+'-'+area,
                style=style,n=n,m=m,stop=tMax,pour=int(r['pour']),
                fallen=losses,dead=[int(r['ownerDead']),int(r['enemyDead'])],hits=seq)

def stats(g,side):
    n=g['n']
    step=g['stop']
    p=-2+side
    others=range(n,n+g['m']) if not side else range(n)
    seq=g['hits']
    cuts=[(j,t,a)for j,(t,a,b,d)in enumerate(seq) if b==p and a in others and d>0]
    s=Counter(fights=1,hits=len(cuts),bitten=int(bool(cuts)),ownerDead=g['dead'][side])
    last=next((a for t,a,b,d in reversed(seq)if b==p and d),None)
    s['fatal']=int(s['ownerDead'] and last in others)
    seen=set()
    info=[]
    for i,(j,t,a)in enumerate(cuts):
        new=a not in seen
        seen.add(a)
        s['firstContacts']+=new
        s['changes']+=int(i>0 and a!=cuts[i-1][2])
        if s['fatal'] and i==len(cuts)-1:s['terminalNew']+=new
        replies=[(l,u,w)for l,(u,w,v,h)in enumerate(seq) if l>j and u-t<26
                 and v==a and w>=0 and w not in others and h>0]
        close=replies[0] if replies else None
        follow=cuts[i+1] if i+1<len(cuts) and cuts[i+1][1]-t<26 else None
        s['immediate']+=bool(close and close[1]-t<=2)
        full=t+25<=step
        earlier=bool(follow and close and close[0]<follow[0] and follow[2]!=a)
        if full:
            s['windows']+=1
            s['answer26']+=bool(close)
            s['followed26']+=bool(follow)
            s['other26']+=bool(follow and follow[2]!=a)
            s['same26']+=bool(follow and follow[2]==a)
            s['repliedThenOther']+=earlier
        info.append([j,t,a,int(new),int(full),close[0] if close else -1,
                     follow[0] if follow else -1,int(earlier)])
    s['actors']=len(seen)
    assert s['actors']==s['firstContacts']
    assert s['followed26']==s['other26']+s['same26']
    for attacker,end in g['fallen'].items():
        if attacker not in others:continue
        s['fell']+=1
        mine=[(j,t)for j,t,a in cuts if a==attacker]
        if not mine:continue
        s['fellWhileAttacking']+=1
        final=mine[-1][0]
        kill=max(j for j,e in enumerate(seq)if e[2]==attacker)
        s['anotherBeforeDeath']+=any(a!=attacker and final<j<kill for j,t,a in cuts)
        s['anotherAfterDeath']+=any(a!=attacker and kill<j for j,t,a in cuts)
    return s,info

def ranges(mode,version,example=None):
    if example:
        events={name:list(rows(example/('lab-'+name+'.csv'+('' if name=='results'else'.gz'))))
                for name in ('results','hits','lifecycle')}
        assert (example/'jar.sha256').read_text().strip()==json.loads((HERE/'skirmish'/version/'origin.json').read_text())['jar']
    else:
        root=HERE/('camp-'+mode)/version
        audit(root)
        manifest=json.loads((root/'source.json').read_text())
        assert manifest['meeting']==mode and manifest['jar']==json.loads((HERE/'skirmish'/version/'origin.json').read_text())['jar']
        events={name:list(rows(root/('lab-'+name+'.csv.gz'))) for name in ('results','hits','lifecycle')}
    def key(e):return e.get('group',''),e['area']
    grouped=defaultdict(list);life=defaultdict(list)
    for e in events['hits']:grouped[key(e)].append(e)
    for e in events['lifecycle']:life[key(e)].append(e)
    covered=set()
    for r in events['results']:
        q=key(r)
        assert q not in covered
        covered.add(q)
        group=(mode,version,int(r['seed']),r['area'],r['style'],int(r['team']),int(r['escort']))
        yield group,bundle(group,r,grouped[q],life[q])
    assert covered==grouped.keys() and life.keys()<=covered
    assert len(covered)==(15 if example else 124 if mode in IRON else 248)

def build(out,example=None,links=False):
    trials=[]
    marks=[]
    summary=defaultdict(Counter)
    expected=[('duel','candidate')] if example else [(m,v)for m in REPLY for v in IDS]
    for mode,v in expected:
        records=dict(ranges(mode,v,example))
        for key,g in sorted(records.items()):
            trials.append(g)
            for side in range(2):
                s,events=stats(g,side)
                marks.extend([*key,side,*e]for e in events)
                for n,m in [(0,0),(g['n'],g['m'])]:
                    summary[mode,v,side,n,m].update(s)
        c=summary[mode,v,0,0,0]
        print(mode,v,*[c[f]for f in 'fights fatal terminalNew hits actors changes windows answer26 repliedThenOther fell'.split()])
    if not example:
        dest=HERE/'exchanges'
        dest.mkdir(exist_ok=True)
        assert len(trials)==1984
        with write(dest/'attacks.csv.gz')as w:
            w.writerow('mode build seed area style n m side position tick attacker first full answer next changedAfter'.split())
            w.writerows(marks)
        with write(dest/'totals.csv.gz')as w:
            w.writerow(['mode','build','side','n','m',*STATS])
            for k,s in sorted(summary.items()):w.writerow([*k,*(s[f]for f in STATS)])
    if links:
        assert not example
        for tag in ('parity','camps'):assert (out.parent/('TrailFang-3.90.1-'+tag+'.html')).is_file()
    body=(HERE/'exchanges.html').read_text(encoding='utf8')
    assert body.count('/*RESULT*/')==1
    doc=json.dumps(dict(games=trials,links=links,pilot=example is not None),separators=(',',':'),ensure_ascii=True)
    out.write_text(body.replace('/*RESULT*/',doc.replace('</','<\\/')),encoding='utf8')
    print(out,len(trials),'games',len(marks),'actual wolf bites against players',out.stat().st_size)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('out',type=Path)
    parser.add_argument('--example',type=Path,help='15 fights in the 2-pour-12-10-f0-12 duel pilot')
    parser.add_argument('--links',action='store_true')
    a=parser.parse_args()
    build(a.out,a.example,a.links)
