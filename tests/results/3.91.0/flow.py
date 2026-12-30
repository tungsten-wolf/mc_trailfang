"""Guard packs fighting a sword and a bucket on an untouched surface.

No experiment here modifies the installed plugin. Archive only tick tables
from the embedded participants, never server logs, identities or world data.
"""
from __future__ import annotations

import argparse
from collections import Counter, defaultdict
from itertools import groupby
import json
from pathlib import Path
import shutil
import subprocess
import sys

from verify import BEFORE, AFTER, HERE, ROOT, expected, sha

STUDY = HERE.parent / BEFORE / 'wilderness'
ARMS = ('control','repeat','reserve','relay')
FILES = ('lab-windows.csv.gz','lab-results.csv','lab-hits.csv.gz')
NAMES = 'seen exposed wet slow placed threat reach overlap ready beyond'.split()
FULL = 'ownerDead ownerHits deaths wipe held won dogHits splashHits damage wetDamage bites marked'.split()
COMMON = NAMES + 'slowDogs firstTwo placedDogs dogHits hitsWet ownerHits bites damage wetDamage'.split()


def stamp(arm):
    if arm in ARMS[:2]:
        return expected(AFTER)
    return {a:d for d,a in (line.split() for line in
            (HERE/'flow.sha256').read_text(encoding='ascii').splitlines())}[arm]


def trials(lib):
    # Keep four attacker profiles and both pack sizes, including all
    # selected sites, whether or not the water reaches the wolves.
    return {name:cfg for name,cfg in lib.matrix() if cfg[3]=='pour'}


def simulate(lib, opts, arm, name, conf):
    n,armor,slow,case=conf
    raw=opts.capture/arm
    raw.mkdir(parents=True, exist_ok=True)
    folder=raw/name
    jar=(ROOT/'releases'/f'TrailFang-{AFTER}.jar' if arm in ARMS[:2]
         else opts.jars/f'{arm}.jar')
    assert sha(jar)==stamp(arm)
    layout=opts.worlds/'find2/layout.csv'
    assert sha(layout)==sha(opts.study/'sites/9840117-layout.csv')
    if not folder.exists():
        with (raw/(name+'.log')).open('wb') as log:
            subprocess.run([sys.executable,'-Bu',lib.PAPER,opts.paper,folder,
                '--world',opts.worlds/'warm2','--layout',layout,'--jar',jar,
                '--pattern',case,'--pack',str(n),'--rate','78','--offset','10',
                '--seed','9840117','--inspect','--coat',armor,*(['--limited'] if slow else [])],
                stdout=log,stderr=subprocess.STDOUT,check=True)
    lib.check(folder,jar,layout,name,conf)
    dest=opts.data/arm/name
    dest.mkdir(parents=True,exist_ok=True)
    meta={'arm':arm,'name':name,'config':list(conf),'rate':78,'jar':stamp(arm),
          'layout':sha(layout),'files':{f:sha(folder/f) for f in FILES}}
    for f in FILES:
        if not (dest/f).exists():shutil.copyfile(folder/f,dest/f)
        assert sha(dest/f)==meta['files'][f]
    path=dest/'origin.json'
    if not path.exists():path.write_text(json.dumps(meta,indent=2,sort_keys=True)+'\n',encoding='ascii')
    assert json.loads(path.read_text())==meta
    print('ok',arm,name,flush=True)


def locations(lib,root,arm,name,conf):
    path=root/arm/name
    n,gear,aim,style=conf
    meta=json.loads((path/'origin.json').read_text(encoding='ascii'))
    assert meta=={'arm':arm,'name':name,'config':list(conf),'rate':78,'jar':stamp(arm),
                  'layout':sha(lib.HERE/'sites/9840117-layout.csv'),'files':{f:sha(path/f) for f in FILES}}
    records={r['area']:r for r in lib.read(path/FILES[1])}
    assert len(records)==15
    for r in records.values():
        assert int(r['team'])==n and r['style']==style and ('capped' in r)==bool(aim)
        assert r['seed']=='9840117' and r['run']=='10'
        assert not int(r['afterOwner']) and not int(r['invalid']) and r['checked']==r['wolfTicks']
    return path,records


def geometry(lib,wet,path):
    """Last frame each tick. STREAM_SHIFT can persist after an order."""
    table=defaultdict(list)
    reader=lib.read(path/FILES[0])
    for (site,t),dogs in groupby(reader,lambda r:(r['area'],int(r['tick']))):
        pack=sorted(dogs,key=lambda d:(int(d['d']),int(d['slot'])))
        _,_,observed=next(wet.states(pack))
        c=Counter(dict(zip(NAMES,observed)))
        c['marked']=sum(v['why']=='STREAM_SHIFT' for v in pack)
        if c['slow']:
            for rank,d in enumerate(pack):
                if d['wet']=='1' and d['sword']=='1' and int(d['speed'])<100:
                    c['slowDogs']+=1
                    if d['placed']=='1':
                        c['placedDogs']+=1
                        c['firstTwo']+=rank<2
        assert bool(c['placed'])==bool(c['placedDogs'])
        assert len(table[site])+1==t
        table[site].append(c)
    return table


def totals(lib,wet,path,records):
    table=geometry(lib,wet,path)
    standard=lib.local(path)
    assert standard.keys()==table.keys()==records.keys()
    for r in lib.read(path/FILES[2]):
        at,source,target,t=r['area'],int(r['source']),int(r['victim']),int(r['tick'])
        # The last hit can end the game before another sample is made.
        # It counts for the full game, only within cutoff for paired stats.
        frames=table[at]
        assert 1<=t<=int(records[at]['tick'])
        if t>len(frames):
            assert t==len(frames)+1
            frames.append(Counter())
        c=frames[t-1]
        if target>=0:
            c['dogHits']+=1
            c['damage']+=int(r['damage'])
            if source==-1 and int(r['wet']):
                c['hitsWet']+=1
                c['wetDamage']+=int(r['damage'])
        if target==-1 and source>=0:c['bites']+=1
        if target==-2 and t>1:c['ownerHits']+=1
    for site,frames in table.items():
        record=records[site]
        row=standard[site]
        overall=Counter()
        for c in frames:overall.update(c)
        for k,v in zip(NAMES,'observed unreachable wetGap pinnedGap - - contact overlap ready flatGap'.split()):
            if v!='-':assert overall[k]==row[v],(site,k,overall[k],row[v])
        for k in ('dogHits','bites','ownerHits'):
            assert overall[k]==int(record[k]),(site,k,overall[k],record[k])
        assert overall['hitsWet']==int(record['splashHits'])
        assert overall['damage']==int(record['dogDamage'])
        assert overall['wetDamage']==int(record['splashDamage'])
        for k in FULL:
            if k not in ('marked','damage','wetDamage'):overall[k]=row[k] if k not in record else int(record[k])
        yield site,overall,frames


def compare(lib,wet,opts):
    pairs=defaultdict(dict)
    groups=trials(lib)
    for name,conf in groups.items():
        for arm in ARMS:
            path,records=locations(lib,opts.data,arm,name,conf)
            for site,counts,frames in totals(lib,wet,path,records):
                key=(conf[0],site,name)
                assert arm not in pairs[key]
                if arm in ARMS[:2]:assert not counts['marked']
                pairs[key][arm]=counts,frames
    assert len(pairs)==120
    for key,group in pairs.items():
        assert set(group)==set(ARMS)
        cut=min(g[0]['seen'] for g in group.values())
        assert cut>0
        for arm,(counts,frames) in group.items():
            common=Counter()
            for c in frames[:cut]:common.update(c)
            assert common['seen']==cut and common['ready']<=common['reach']
            assert common['placed']<=common['slow']<=common['exposed']<=cut
            group[arm]=(counts,common)
    for size in (6,12):
        selection={k:v for k,v in pairs.items() if k[0]==size}
        assert len(selection)==60
        for i,(scope,names) in enumerate((('whole',FULL),('matched',COMMON))):
            print(size,scope,'n',*names)
            for arm in ARMS:
                counts=[v[arm][i] for v in selection.values()]
                print(size,arm,len(counts),*(sum(c[k] for c in counts) for k in names))
        for arm in ARMS[1:]:
            for i,keys in [(0,['ownerDead','deaths','held','won']),(1,['slow','placedDogs','ownerHits','dogHits','ready'])]:
                for stat in keys:
                    d={k:v[arm][i][stat]-v[ARMS[0]][i][stat] for k,v in selection.items()}
                    print(size,arm,'matched' if i else 'whole',stat,sum(d.values()),
                          'higher',sum(x>0 for x in d.values()),'lower',sum(x<0 for x in d.values()))
                    if opts.details and i==0 and stat in ('ownerDead','deaths'):
                        for k,x in d.items():
                            if x>0:print('  increase',k,x)
    return pairs


def main():
    if not __debug__: raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--data',type=Path,default=HERE/'flow')
    p.add_argument('--study',type=Path,default=STUDY)
    p.add_argument('--paper',type=Path)
    p.add_argument('--worlds',type=Path)
    p.add_argument('--jars',type=Path,help='Folder containing both disposable experiment jars')
    p.add_argument('--capture',type=Path)
    p.add_argument('--teams',nargs='+',type=int,choices=(6,12),default=[12,6])
    p.add_argument('--details',action='store_true')
    opts=p.parse_args()
    sys.path.insert(0,str(opts.study.resolve()))
    import windows,wet_windows
    assert windows.HERE==opts.study.resolve()
    if opts.capture:
        if not all([opts.paper,opts.worlds,opts.jars]):p.error('Use --paper, --worlds and --jars with --capture')
        for n in opts.teams:
            for i,(name,conf) in enumerate(trials(windows).items()):
                if n!=conf[0]:continue
                shift=i%len(ARMS)
                for arm in ARMS[shift:]+ARMS[:shift]:
                    simulate(windows,opts,arm,name,conf)
    else:compare(windows,wet_windows,opts)


if __name__=='__main__':main()
