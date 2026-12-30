"""Compare six to twelve within a build, holding the other pack fixed.

Changing the number changes spawn pads, spacing, the fight and its duration.
Both sides share the installed plugin. Whole-fight outcomes only. In particular
the cross-version "lostBy" at one size is not a time cutoff at the other size.
"""
from argparse import ArgumentParser
from collections import defaultdict
from study import HERE, META, rows, write
from paired import bootstrap

PHASES=('first','fresh','limited')
SETS={'active':'skirmish','help':'intercept','offline':'offline','rivals':'rivals'}
LIVE=('active','help')
FIELDS=('ownerDead killedByPet ownerHits hitsPet cleanWin wipe deaths fraction unobserved '
        'intact ticks guardWolfHits escortWolfHits escortDeaths blocked stuck').split()

def read(folder):
    data={}
    for r in rows(folder/'paired.csv.gz'):
        key=tuple(r[k]for k in META[:4])+ (r.get('feral',''),int(r['team']),int(r.get('escort',0)))
        assert key not in data and key[5]in (6,12) and key[6]in (0,6,12)
        def arm(v):
            obj={a[len(v):]:int(s)for a,s in r.items()if a.startswith(v)and a[len(v):] in [*FIELDS,'tick']}
            assert 0<=obj['deaths']<=key[5] and obj['deaths']+obj.get('unobserved',0)<=key[5]
            obj['ticks']=obj.pop('tick')
            obj['fraction']=obj['deaths']/key[5]
            obj['intact']=int(not obj['deaths'] and not obj.get('unobserved',0)and not obj.get('ownerDead',0))
            obj.update(seed=key[0],area=key[1])
            return obj
        data[key]=(arm('old_'),arm('new_'))
    return data

def contrasts(data):
    for axis in ('guard','escort'):
        by=defaultdict(dict)
        for k,d in data.items():
            n,m=k[5:]
            size,held=(n,m) if axis=='guard'else (m,n)
            if size:
                assert size not in by[k[:5]+(held,)]
                by[k[:5]+(held,)][size]=d
        for key,values in sorted(by.items()):
            assert set(values)=={6,12},key
            yield axis,key,values[6],values[12]

def report(phase,mode):
    root=HERE/SETS[mode]
    if mode not in LIVE:root/=phase
    elif phase!='first':
        assert mode=='active'
        root=HERE/('rematch-'+phase)
    matrix=read(root)
    assert len(matrix)==({'active':372,'help':248,'rivals':744,'offline':620}if phase=='first'
                        else {'active':384,'rivals':512,'offline':640})[mode]
    dest=HERE/'size'/phase/mode
    dest.mkdir(exist_ok=True,parents=True)
    keys=['axis','feral','other','strategy']
    block=defaultdict(list)
    with write(dest/'paired.csv.gz')as out:
        out.writerow([*keys,'seed','area','run',*[v+str(n)+'_'+f for v in ('old','new')for n in (6,12)for f in FIELDS]])
        for axis,k,small,large in contrasts(matrix):
            seed,area,run,style,feral,held=k
            out.writerow([axis,feral,held,style,seed,area,run,*(d.get(f,'')for version in range(2)
                             for d in (small[version],large[version]) for f in FIELDS)])
            for typ in (style,'all'):
                block[axis,feral,held,typ].append((small,large))
    with write(dest/'summary.csv.gz')as out:
        out.writerow([*keys,'pairs','version','field','six','twelve','more','fewer','delta','lo','hi'])
        for k,g in sorted(block.items()):
            assert len({(a[0]['seed'],a[0]['area'])for a,b in g})==(31 if phase=='first'else 32)
            if k[-1]!='all':assert len(g)==(31 if phase=='first'else 32)
            fields=[f for f in FIELDS if f in g[0][0][0]]
            for index,ver in enumerate(('old','new','difference')):
                if index<2:
                    arms=[(x[index],y[index])for x,y in g]
                else:
                    # Paired change in the marginal result. Keep both versions
                    # together when resampling a site.
                    def change(r):
                        return dict(seed=r[0]['seed'],area=r[0]['area'],**{f:r[1][f]-r[0][f]for f in fields})
                    arms=[(change(x),change(y))for x,y in g]
                selected=[f for f in fields if k[-1]=='all' and f in ('ownerDead','cleanWin','wipe','deaths','fraction','hitsPet')]
                ci={f:vals for f,*vals in bootstrap(arms,selected)}if selected else {}
                for f in fields:
                    x,y=(sum(p[i][f]for p in arms)for i in (0,1))
                    up=sum(a[f]<b[f]for a,b in arms)
                    down=sum(a[f]>b[f]for a,b in arms)
                    d,lo,hi=ci.get(f,(round((y-x)/len(arms),5),'',''))
                    out.writerow([*k,len(arms),ver,f,x,y,up,down,d,lo,hi])
                    if k[0]=='guard'and k[2]==12 and k[-1]=='all'and ver=='new'and f in ('ownerDead','deaths','cleanWin'):
                        print(phase,mode,k[1]or 'live',len(arms),f,x,y,up,down,d,lo,hi)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--phase',nargs='+',choices=PHASES,default=PHASES)
    p.add_argument('--mode',nargs='+',choices=SETS,default=SETS)
    a=p.parse_args()
    for phase in a.phase:
        for mode in a.mode:
            if mode=='help'and phase!='first':continue
            report(phase,mode)
