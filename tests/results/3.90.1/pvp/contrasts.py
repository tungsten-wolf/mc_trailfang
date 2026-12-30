"""Reconstruct the cost of removing each decision from the same 3.90.1 build.

Each row pairs one ablation (off) with the unchanged release (on).
A larger number is not automatically better. Burdened by a longer fight,
a pack can lose more lives after saving the handler.
"""
from __future__ import annotations
from collections import Counter,defaultdict
from pathlib import Path
import argparse, json
from ablate import (HERE, RUNNER, NATURAL, keys, plan, matrix, offline, rivals,
                    cases, check_natural, verify_jar, audit)
from study import HERE as TERRAIN, rows, digest, write
from paired import endings, bootstrap
from absent import verify_escorts

def hashes():
    return {k:v for v,k in (s.split()for s in (HERE/'controls.sha256').read_text().splitlines() if s.strip())}

def settings(suite):
    if suite=='field':return {g:(*v,0,0)for g,v in matrix.matrix()}
    if suite=='logout':return {g:(*v,0)for g,v in offline.matrix('first')}
    if suite=='rival':return dict(rivals.matrix('first'))
    return {g:(*v[:4],0,v[-1])for g,v in cases(True)}

def archive(root,worlds,raw,jar,suite,mode,names):
    """Preserve all damage, water, and final outcomes. The full run holds replays."""
    assert names==plan(mode,suite)
    manifest={'jar':verify_jar(jar,mode),'runs':{},'files':{},'mode':mode,'suite':suite}
    for group in names:
        sector=settings(suite)[group][0]
        size=check_natural(raw/group,worlds,jar,suite,group)
        manifest['runs'][group]=dict(sector=sector,count=size,layout=digest(worlds/f'find{sector}'/'layout.csv'))
    root.mkdir(exist_ok=False,parents=True)
    for kind in (('results','hits','water','tracks') if suite in ('logout','rival') else ('results','hits','water')):
        header=None
        target=root/(kind+'.csv.gz')
        with write(target) as tab:
            for group in names:
                path=raw/group/('lab-'+kind+'.csv'+('' if kind=='results' else '.gz'))
                manifest['runs'][group][kind]=digest(path)
                for row in rows(path):
                    if header is None:
                        header=list(row)
                        tab.writerow(['group',*header])
                    assert list(row)==header
                    tab.writerow([group,*row.values()])
        manifest['files'][kind]=digest(target)
    (root/'origin.json').write_text(json.dumps(manifest,indent=2,sort_keys=True)+'\n',encoding='ascii')

def arena_reference(folder):
    assert json.loads((folder/'origin.json').read_text())['jar']==hashes()['full']
    return folder

def reference(suite):
    folder={'field':TERRAIN,'logout':TERRAIN/'offline'/'first',
            'rival':TERRAIN/'rivals'/'first','active':TERRAIN/'sides'}[suite]/'candidate'
    if suite=='active':assert json.loads((folder/'source.json').read_text())['jar']==hashes()['full']
    else:arena_reference(folder)
    return folder

def verify(root,suite,mode,names,complete=False):
    groups=settings(suite)
    sectors={matrix.SEEDS[z]:z for z in (2,3)}
    lookup={val:g for g,val in groups.items()}
    stations={z:{r['area']for r in rows(TERRAIN/'sites'/f'{seed}-layout.csv')} for seed,z in sectors.items()}
    if not complete:
        manifest=json.loads((root/'origin.json').read_text())
        assert set(manifest['runs'])==set(names)==set(plan(mode,suite))
        assert manifest['mode']==mode and manifest['suite']==suite and manifest['jar']==hashes()[mode]
        for group,m in manifest['runs'].items():
            z=groups[group][0]
            assert z==m['sector'] and len(stations[z])==m['count']
            assert digest(TERRAIN/'sites'/f'{matrix.SEEDS[z]}-layout.csv')==m['layout']
        for kind in (('results','hits','water','tracks') if suite in ('logout','rival') else ('results','hits','water')):
            assert digest(root/(kind+'.csv.gz'))==manifest['files'][kind]
    def stream(kind):
        file=root/(('lab-' if suite=='active' and complete else '')+kind+'.csv.gz')
        if file.stat().st_size<=24 and kind=='water':return
        for v in rows(file):
            seed=int(v['seed'])
            sector=sectors[seed]
            group=v.get('group')
            # Archived event streams carry a run label. The raw event
            # rows omit the two per-run choices present on results.
            if suite in ('logout','rival') and (not group or kind=='results'):
                assert 'feral' in v
            if suite in ('active','rival') and (not group or kind=='results'):
                assert 'escort' in v
            feral,m=groups[group][-2:] if group else (0,0)
            spec=(sector,v['style'],int(v['team']),int(v['run']),
                  int(v.get('feral',feral)),int(v.get('escort',m)))
            if group is None:group=lookup[spec]
            assert groups[group]==spec,(suite,kind,group,spec)
            if group in names:yield (group,v['area']),v
    full={}
    for tag,v in stream('results'):
        r=Counter({k:int(x) if x.lstrip('-').isdigit() else x for k,x in v.items()})
        assert tag not in full and not r['afterOwner'] and not r['invalid']
        assert r['checked']==r['wolfTicks'] and r['wet']==r['river']+r['bucket']
        if suite in ('logout','rival'):
            assert r['logout']==1 and r['absenceChecks']==r['tick']
            assert r['ownerHp']==-1 and not r['ownerDead'] and not r['ownerHits']
        if suite=='active':assert r['helper']==1 and not r['barding']
        if suite in ('active','rival'):assert r['escort']==groups[tag[0]][-1]
        assert r['team'] in (6,12) and r['tick']<= (880 if suite in ('logout','rival') else 640)
        r['group']=tag[0]
        full[tag]=r
    assert set(full)=={(k,site) for k in names for site in stations[groups[k][0]]}
    hits=defaultdict(list)
    accounts=defaultdict(Counter)
    for tag,v in stream('hits'):
        r=full[tag]
        h=accounts[tag]
        hits[tag].append(v)
        a,w,t,loss=[int(v[c])for c in ('source','victim','tick','damage')]
        assert 0<t<=r['tick'] and loss>=0
        if w==-2 and t>1:
            h['ownerHits']+=1
            h['ownerDamage']+=loss
            if a>=r['team']:r['petOnOwner']+=1
        if 0<=w<r['team']:
            h['dogHits']+=1
            h['dogDamage']+=loss
        if w==-1 and 0<=a<r['team']:
            h['bites']+=1
            h['biteDamage']+=loss
        if w==-1 and a==-2:h['helperHits']+=1
    for tag,v in stream('water'):
        accounts[tag][{'POUR':'pour','PICKUP':'picked','SPREAD':'flowCount'}[v['action']]]+=1
    last=defaultdict(dict)
    if suite in ('logout','rival'):
        for tag,frame in stream('tracks'):
            if int(frame['slot'])>=0:last[tag][int(frame['slot'])]=frame
    for tag,r in full.items():
        h=accounts[tag]
        if suite in ('active','rival'):verify_escorts(tag,r,hits[tag],h)
        for k in 'ownerHits ownerDamage dogHits dogDamage bites biteDamage helperHits pour picked flowCount'.split():
            assert h[k]==r[k],(root,tag,k,h[k],r[k])
        r['cleanWin']=int(bool(r['enemyDead'])and not r['environmentKills'])
        r['events']=hits[tag]
        r['lethal']=endings(r,[v for v in hits[tag] if 0<=int(v['victim'])<r['team']],last.get(tag))
        r['wipe']=int(r['team']==r['deaths'])
        r['held']=int(not r['ownerDead'] and r.get('absentAtEnd',r['deaths'])<r['team'])
    return full

def shared(a,b):
    t=min(a['tick'],b['tick'])
    for r in (a,b):
        r['common']=t
        r['lostBy']=sum(x<=t for x in r['lethal'])
        r['ownerBy']=sum(1<int(v['tick'])<=t and v['victim']=='-2' for v in r['events'])
        r['biteBy']=sum(int(v['tick'])<=t and v['victim']=='-1' and 0<=int(v['source'])<r['team']for v in r['events'])

NAMES='tick common ownerDead ownerHits ownerBy deaths unobserved lostBy wipe held cleanWin bites biteBy stuck flowStuck dogHits hid returned afterReturn guardWolfHits escortWolfHits escortDeaths both petOnOwner helperHits'.split()
ARENA='ownerKill touchedOwner deaths wipe cleanWin bitesAll'.split()

def contrasts(base,runner,suites):
    by={}
    for suite in (*NATURAL,'arena'):
        if suites and suite not in suites:continue
        batches=[(m,n) for m,s,n in keys() if s==suite]
        if suite=='arena':
            reference_scores=audit(arena_reference(HERE/'candidate'),runner)
        else:
            names=set(g for m,groups in batches for g in groups)
            reference_scores=verify(reference(suite),suite,'full',names,True)
        for mode,names in batches:
            root=base/mode/suite
            if suite=='arena':
                assert json.loads((root/'origin.json').read_text())['jar']==hashes()[mode]
                altered=audit(root,runner)
                assert {k[0]for k in altered}==set(names)
            else:
                altered=verify(root,suite,mode,names)
            assert set(altered)=={k for k in reference_scores if k[0]in names}
            pairs=[]
            for key in sorted(altered):
                x=altered[key]
                y=reference_scores[key].copy()
                if suite!='arena':shared(x,y)
                pairs.append((x,y))
            if suite=='arena':
                # Some scenarios deliberately lack a nearby owner.
                selectors=[('batch',lambda r:r['batch']),('team',lambda r:str(r['team']))]
            else:selectors=[('team',lambda r:str(r['team'])),('group',lambda r:r['group'])]
            for kind,fn in [('all',lambda r:'all'),*selectors]:
                for val in sorted({fn(x) for x,_ in pairs}):
                    by[suite,mode,kind,val]=[(x,y)for x,y in pairs if fn(x)==val]
    return by

def run(base,runner,suites):
    out=base/('summary' if not suites else 'summary-'+'-'.join(suites))
    by=contrasts(base,runner,suites)
    with write(out.with_suffix('.csv.gz'))as tab:
        tab.writerow('suite mode level selection pairs metric off on larger smaller delta p025 p975'.split())
        for (suite,mode,kind,sel),group in by.items():
            fields=ARENA if suite=='arena'else NAMES
            bands={}
            if suite!='arena' and kind in ('all','team'):
                for f,mean,lo,hi in bootstrap(group,fields):bands[f]=[mean,lo,hi]
            for field in fields:
                off,on=[sum(pair[i][field]for pair in group)for i in (0,1)]
                tab.writerow([suite,mode,kind,sel,len(group),field,off,on,
                              sum(b[field]>a[field]for a,b in group),sum(b[field]<a[field]for a,b in group),
                              *bands.get(field,[round((on-off)/len(group),5),'',''])])
            if kind=='all':
                print(suite,mode,len(group),*[f+"="+"->".join(str(sum(p[i][f]for p in group))for i in (0,1))
                    for f in (ARENA if suite=='arena' else 'ownerDead deaths lostBy cleanWin bites'.split())])

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--runner',type=Path,default=RUNNER)
    p.add_argument('--root',type=Path,default=HERE/'controls')
    p.add_argument('suites',nargs='*')
    args=p.parse_args()
    assert all(q in (*NATURAL,'arena')for q in args.suites)
    run(args.root,args.runner,args.suites)
