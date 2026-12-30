"""Only the visiting wolves change duty. Match the iron gear, positions,
opening order, movement logic, pack sizes and both builds. One row per fight.
Never include the guard-only arm twice when adding up trials.
"""
from collections import defaultdict
from math import dist
import json
from parity import BUILDS,side,coordinates
from support import PARITY
from skirmish import verify
from paired import bootstrap
from study import HERE,META,write

ROOT=HERE/'parity'
KINDS=('walk','posts')
FIELDS=('ownerDead enemyDead ownerKilled enemyKilled both dead escortDead ownerWolfHits enemyWolfHits '
        'ownerBiters enemyBiters first80Owner first80Enemy activeAim active80 whoFirst bothMoved tick '
        'cut ownerBy enemyBy ownerActorsBy enemyActorsBy first80OwnerBy first80EnemyBy').split()
COMPARE='ownerDead enemyDead ownerKilled enemyKilled both ownerBy enemyBy first80OwnerBy first80EnemyBy'.split()

def profile(k,r):
    n=int(k[-2])
    host=side(r,True)
    visitor=side(r,False)
    assert host['swing']==visitor['swing'] and 0<host['swing']<20000
    incoming=[];outgoing=[]
    for e in r['events']:
        t,a,b=map(int,(e['tick'],e['source'],e['victim']))
        if a>=n and b==-2:incoming.append((t,a))
        if 0<=a<n and b==-1:outgoing.append((t,a))
    assert len(incoming)==host['bitten']==visitor['playerBites']
    assert len(outgoing)==visitor['bitten']==host['playerBites']
    return dict(seed=r['seed'],area=r['area'],ownerDead=host['dead'],enemyDead=visitor['dead'],
                ownerKilled=host['killed'],enemyKilled=visitor['killed'],both=r['both'],
                dead=host['lost'],escortDead=visitor['lost'],ownerWolfHits=len(incoming),enemyWolfHits=len(outgoing),
                ownerBiters=len({v for t,v in incoming}),enemyBiters=len({v for t,v in outgoing}),
                first80Owner=sum(t<=80 for t,_ in incoming),first80Enemy=sum(t<=80 for t,_ in outgoing),
                activeAim=int(r['firstAim']>0),active80=int(0<r['firstAim']<=80),
                whoFirst=int(bool(incoming)and (not outgoing or incoming[0][0]<outgoing[0][0])),
                bothMoved=host['moved']*visitor['moved'],tick=r['tick'],incoming=incoming,outgoing=outgoing)

def until(s,cut):
    q=dict(s,cut=cut)
    for prefix,key in (('owner','incoming'),('enemy','outgoing')):
        hits=[(t,i) for t,i in s[key]if t<=cut]
        q[prefix+'By']=len(hits)
        q[prefix+'ActorsBy']=len({i for t,i in hits})
        q['first80'+prefix.title()+'By']=sum(t<=80 for t,_ in hits)
    return q

def run():
    ROOT.mkdir(exist_ok=True)
    pairs=defaultdict(list)
    appendix=[]
    for version in BUILDS:
        jar=json.loads((HERE/'skirmish'/version/'origin.json').read_text())['jar']
        for first in PARITY:
            sets={};starts={}
            for kind in KINDS:
                name=('walk-'if kind=='walk'else '')+first
                path=HERE/('meet-'+name)/version
                assert json.loads((path/'origin.json').read_text())['jar']==jar
                trials=verify(path)
                starts[kind]=coordinates(path,trials)
                sets[kind]={}
                for k,v in trials.items():
                    assert k[3]=='dry'and v['ironPair']==v['openingOnly']==1 and v['hostOpens']==(first=='host')
                    assert v['rivalGuards']==(kind=='posts') and v['attempt']==v['pour']==0
                    sets[kind][k]=profile(k,v)
            l,r=(sets[z]for z in KINDS)
            assert l.keys()==r.keys() and len(l)==124
            for k,a in sorted(l.items()):
                b=r[k]
                before,after=(starts[z][k]for z in KINDS)
                difference=[dist(before[j],after[j])for j in before]
                edge=round(max(difference),3)
                cut=min(a['tick'],b['tick'])
                u,v=until(a,cut),until(b,cut)
                for who in ('all',first):
                    for category in ('all',k[4]+'v'+k[5]):
                        pairs[version,who,category].append((u,v))
                appendix.append([version,first,*k,edge,sum(d>0 for d in difference),
                                 *(q[f]for q in (u,v)for f in FIELDS)])
    with write(ROOT/'role-change.csv.gz')as out:
        out.writerow(['version','first',*META,'escort','maxDelta','different',*(c+'_'+f for c in KINDS for f in FIELDS)])
        out.writerows(appendix)
    with write(ROOT/'duties.csv.gz')as out:
        out.writerow('build first size pairs metric walk posts up down delta lo hi'.split())
        for key,g in sorted(pairs.items()):
            ci={f:row for f,*row in bootstrap(g,COMPARE)}
            for f in FIELDS:
                x=sum(a[f]for a,b in g);y=sum(b[f]for a,b in g)
                up=sum(b[f]>a[f]for a,b in g);down=sum(b[f]<a[f]for a,b in g)
                out.writerow([*key,len(g),f,x,y,up,down,*ci.get(f,[round((y-x)/len(g),5),'',''])])
                if key[1:]==('all','all') and f in COMPARE:print(key[0],f,len(g),x,y,up,down,*ci[f])
    assert len(appendix)==496

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    run()
