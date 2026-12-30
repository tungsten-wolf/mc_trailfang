"""Build a tick-by-tick wolf armor ledger for the four matched 3.90.1 equipment trials.

Use the server's equipment inspection ticks, never move a change back to the
nearest hit. Damage and armor wear have different units.
"""
from argparse import ArgumentParser
from collections import defaultdict,Counter
from pathlib import Path
import json
from study import HERE,rows
import health
from suits import ROOT,SUITS,read

OPTIONS=('candidate','guard','escort','both')
KEYS='seed area run team escort style'.split()
TOTALS='ownerDead won deaths escortDeaths both guardBreaks escortBreaks guardWear escortWear guardWolfHits escortWolfHits'.split()
DAMAGE=('ENTITY_ATTACK','ENTITY_SWEEP_ATTACK','FALL','DROWNING','LAVA','FIRE','FIRE_TICK',
        'SUFFOCATION','FREEZE','CONTACT','HOT_FLOOR','FLY_INTO_WALL','WORLD_BORDER','VOID')

def action(folder):
    result=defaultdict(list)
    for e in rows(folder/'lab-hits.csv.gz'):
        r=result[e['group'],e['area']]
        t,i,j,d=(int(e[z])for z in ('tick','victim','source','damage'))
        assert d>0 and (not r or r[-1][0]<=t)
        r.append([t,i,j,d,DAMAGE.index(e['type'])])
    if folder.parent==ROOT:
        for e in rows(folder/'lab-armor.csv.gz'):
            code={'START':-4,'ZERO':-3,'WEAR':-2,'BROKEN':-1}[e['event']]
            if code==-4:continue
            t,i,j,v=(int(e[z])for z in ('tick','slot','source','value'))
            result[e['group'],e['area']].append([t,i,j,v,code])
    for events in result.values():
        events.sort(key=lambda x:x[0])
    return result

def group(r,events,mode,samples):
    n,m=r['team'],r['escort']
    sizes=(n,m)
    assert len(r['lethal'])==r['deaths']
    stats={z:r.get(z,0) for z in TOTALS}
    stats['tick']=r['tick']
    counts=Counter()
    wear={}
    for t,i,j,v,k in events:
        assert 1<=t<=r['tick'] and -2<=i<n+m and -3<=j<n+m
        if k>=0:
            if i>=0 and j>=0:
                assert (i<n)!=(j<n)
                f='guard' if j<n else 'escort'
                counts[f+'WolfHits']+=1
                counts[f+'WolfDmg']+=v
            continue
        f='guard' if i<n else 'escort'
        assert 0<=i<n+m and mode in (f,'both')
        prev=wear.get(i,0)
        if k==-3:
            counts[f+'Zero']+=1
        elif k==-2:
            assert v>prev>=0
            counts[f+'Wear']+=v-prev
            wear[i]=v
        else:
            assert k==-1 and prev>=0 and v==-1
            counts[f+'Breaks']+=1
            wear[i]=-1
    for f,z in zip(('guard','escort'),sizes):
        for field in ('WolfHits','WolfDmg','Breaks','Wear','Zero'):
            k=f+field
            assert counts[k]==r.get(k,0),(mode,k,counts[k],r.get(k))
        assert counts[f+'Breaks']<=z
    assert bool(stats['both'])==bool(counts['guardWolfHits']and counts['escortWolfHits'])
    return dict(stats,events=events,loss=r['lethal'],hp=health.validate(r,samples),died=r.get('diedAt',{}),
                ownerHp=r['ownerHp'],enemyHp=r['enemyHp'],guardHp=r['wolfHp'],escortHp=r['escortHp'])

def load(mode):
    folder=HERE/'sides'/mode if mode=='candidate'else ROOT/mode
    data=read(mode)
    actions=action(folder)
    assert data.keys()==actions.keys()and len(data)==248
    hp=health.index(health.ordinary()if mode=='candidate'else health.read(folder))
    assert data.keys()==hp.keys()
    return {key:(tuple(r[f]for f in KEYS),group(r,actions[key],mode,hp[key]))for key,r in data.items()}

def build(out,both_only=False):
    metadata={}
    for seed,letter in ((9840117,'A'),(24072603,'B')):
        for r in rows(HERE/f'sites/{seed}-layout.csv'):
            if r['slot']=='-2':
                metadata[seed,r['area']]=(letter+r['area'][1:],r['biome'])
    assert len(metadata)==31
    modes=('candidate','both')if both_only else OPTIONS
    variants=[load(mode)for mode in modes]
    keys=variants[0].keys()
    assert all(v.keys()==keys for v in variants)
    data=[]
    for key in sorted(keys):
        ident={v[key][0]for v in variants}
        assert len(ident)==1
        seed,area,run,n,m,style=ident.pop()
        assert n in (6,12)and m in (6,12)and run==10 and style in ('dry','pour')
        place,biome=metadata[seed,area]
        data.append(dict(site=place,biome=biome,n=n,m=m,style=style,variants=[v[key][1]for v in variants]))
    assert len({(r['site'],r['n'],r['m'],r['style'])for r in data})==len(data)
    for i,z in enumerate(modes):
        print(z,len(data),{f:sum(r['variants'][i][f]for r in data)for f in TOTALS})
    template=(HERE/'coats.html').read_text(encoding='utf8')
    assert template.count('__TRIALS__')==1
    payload=json.dumps(dict(trials=data,kinds=DAMAGE,modes=modes),separators=(',',':'),allow_nan=False)
    page=template.replace('__TRIALS__',payload.replace('<',r'\u003c'))
    out.write_text(page,encoding='utf8',newline='\n')
    print(out,out.stat().st_size)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('out',type=Path)
    parser.add_argument('--both-only',action='store_true',help='limit to both packs wearing armor vs neither')
    args=parser.parse_args()
    build(args.out,args.both_only)
