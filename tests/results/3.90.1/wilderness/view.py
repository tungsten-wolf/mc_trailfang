"""Create a standalone Korean wilderness report. Needs no world files or web server."""
from pathlib import Path
import argparse, json, gzip, base64
from collections import defaultdict
from study import HERE, rows, audit, key
from paired import compare

def blob(obj):
    raw=json.dumps(obj,ensure_ascii=True,separators=(',',':')).encode('ascii')
    return base64.b64encode(gzip.compress(raw,compresslevel=5,mtime=0)).decode('ascii')

def coords(r):
    return [int(r[s])for s in ('x','y','z')]

def atlas(folder):
    sites={}
    blocks=[]
    for file in sorted(folder.glob('*-layout.csv'),reverse=True):
        seed=file.name.split('-')[0]
        survey={r['area']:r for r in rows(folder/(seed+'-lab-areas.csv'))}
        grids=defaultdict(dict)
        for r in rows(folder/(seed+'-lab-surface.csv.gz')):
            if r['ground'] not in blocks:blocks.append(r['ground'])
            x,y,z=coords(r)
            grids[r['area']][x,z]=[y,blocks.index(r['ground']),int(r['depth'])]
        for r in rows(file):
            if r['slot']!='-2':continue
            area=r['area']
            x0,z0=[int(survey[area][s])-38 for s in ('x','z')]
            grid=[grids[area][x0+x,z0+z] for z in range(77) for x in range(77)]
            sites[seed+'-'+area]=dict(seed=seed,area=area,biome=r['biome'],xyz=coords(r),ox=x0,oz=z0,
                relief=int(r['relief']),water=int(r['water']),logs=int(r['logs']),grid=blob(grid))
    return sites,blocks

def archive(folder,all_rows,paired=False,offline=False,active=False,pack_only=False):
    if pack_only:
        assert active
        all_rows={k:v for k,v in all_rows.items() if v['escort']}
    index=key
    if offline:
        from absent import tag
        index=tag
    if active:
        from skirmish import tag,inputs
        index=tag
    run=next(iter(all_rows))[2] if offline or active else '6'
    keys={k:i for i,k in enumerate(sorted(k for k in all_rows if k[2]==run))}
    code={}
    traces=[]
    for k in keys:
        traces.append({'p':[[]for _ in range(int(k[4])+(int(k[-1]) if active or len(k)==7 else 0)+2)],'h':[],'w':[]})
    for r in rows(folder/'tracks.csv.gz'):
        if pack_only and r['escort']=='0':continue
        p=traces[keys[index(r)]]['p'][int(r['slot'])+2]
        why=code.setdefault(r['why'],len(code))
        p.append([int(r['tick']),*coords(r),int(r['hp']),int(r['wet'])+int(r['placed']),why])
    for r in (inputs(folder,'hits') if active else rows(folder/'hits.csv.gz')):
        if r['run']==run and (not pack_only or r['escort']!='0'):
            traces[keys[index(r)]]['h'].append([int(r['tick']),int(r['victim'])+2,
                int(r['source'])+2,int(r['damage']),*coords(r),r['type']])
    for r in (inputs(folder,'water') if active else rows(folder/'water.csv.gz')):
        if r['run']==run and (not pack_only or r['escort']!='0'):
            traces[keys[index(r)]]['w'].append([int(r['tick']),*coords(r),r['action']])
    keep=('tick outcome deaths bites ownerHits stuck flowStuck wolfTicks dogHits ownerHp enemyHp firstBite '
          'cleanWin ownerDead wipe defended pour picked hid returned afterReturn splashHits wet').split()
    if offline:
        keep.remove('defended')
        keep.extend('common lostBy feral maxRange tracking firstLock biters exile return absenceChecks sweeps intact empty'.split())
    elif paired:keep.extend('common lostBy ownerBy bitesBy dogBy'.split())
    if 'escort' in next(iter(all_rows.values())):
        keep.extend(('escort escortDeaths guardWolfHits escortWolfHits firstCross firstRetaliation guardWolfDmg '
                     'escortWolfDmg bladeDamage guardPlayerHits guardBiters escortBiters blocked friendly both').split())
    if active:keep.extend(('helperHits hitsPlayer hitsPet hitsMap killedByPet killedByPlayer killedByMap '
                           'petStrikes petBlocks swordTouches swordDamage directPet').split())
    scores=[]
    for k,v in sorted(all_rows.items()):
        scores.append(dict(site=k[0]+'-'+k[1],n=v['team'],m=v['style'],r=v['run'],i=keys.get(k,-1),**{s:v[s] for s in keep}))
        scores[-1]['unobserved']=v.get('unobserved',0)
        scores[-1]['lastKnown']={str(slot):[int(f['tick']),int(f['hp'])] for slot,f in v.get('lastKnown',{}).items()}
        if active:
            scores[-1]['fallen']=v['lethal']
            scores[-1]['hurt']=[int(r['tick']) for r in v['events'] if r['victim']=='-2' and int(r['tick'])>1]
    return dict(scores=scores,data=[blob(t)for t in traces],why=list(code),
                sha=json.loads((folder/'origin.json').read_text())['jar'])

def build(out,pilot=None,unseen=False,limited=False,offline=None,rivals=False,active=False,defend=False,extra=None,meetings=False,parity=False,walk=False,spar=False,engage=False):
    if extra:
        unseen=True
        limited=extra=='limited'
    root=HERE/'limited' if limited else HERE/'unseen' if unseen else HERE
    folder=pilot or root/'base'
    if extra:sites,blocks=atlas(HERE/'unseen'/'sites')
    elif not offline:sites,blocks=atlas(folder.parent/'sites')
    if parity:
        import skirmish
        trials=[]
        levels=('visitor','host','walk-visitor','walk-host') if walk else ('visitor','host')
        for mode in levels:
            root=HERE/(('meet-spar-' if spar else 'meet-')+mode)
            pairs=skirmish.comparison(root)
            for i,(name,scores) in enumerate(zip(['base','candidate'],pairs)):
                part=archive(root/name,scores,True,False,True,True)
                if mode!='visitor':assert part['sha']==trials[i]['sha']
                trials.append(part)
        assert len(trials)==len(levels)*2 and all(len(x['data'])==124 for x in trials)
    elif active:
        import skirmish
        root=HERE/('rematch-'+extra if extra else 'skirmish')
        pairs=skirmish.comparison(root)
        trials=[archive(root/name,scores,True,False,True,meetings) for name,scores in zip(['base','candidate'],pairs)]
        if meetings:
            common={k for k in pairs[0] if k[-1]!='0'}
            assert len(common)==248
            modes=('posts','opener','both','reply','duel')+ (('engage',) if engage else ())
            for mode in modes:
                root=HERE/('meet-'+mode)
                scores_by_version=skirmish.comparison(root)
                for i,(name,scores) in enumerate(zip(['base','candidate'],scores_by_version)):
                    assert set(scores)==common
                    part=archive(root/name,scores,True,False,True,True)
                    assert part['sha']==trials[i]['sha']
                    trials.append(part)
            assert len(trials)==2+2*len(modes) and all(len(x['data'])==248 for x in trials)
        if defend:
            root=HERE/'intercept'
            sword_runs=skirmish.comparison(root)
            for i,(name,scores) in enumerate(zip(['base','candidate'],sword_runs)):
                assert set(scores)=={k for k in pairs[i]if k[-1]!='0'}
                one=archive(root/name,scores,True,False,True)
                assert one['sha']==trials[i]['sha']
                trials.append(one)
    elif offline:
        from absent import comparison,sites as areas
        root=HERE/('rivals' if rivals else 'offline')/offline
        sites,blocks=atlas(areas(offline))
        limited=offline=='limited'
        unseen=offline!='first'
        pairs=comparison(root,['base','candidate'])
        trials=[archive(root/name,scores,True,True) for name,scores in zip(['base','candidate'],pairs)]
    elif pilot:trials=[archive(folder,audit(folder,False))]
    else:
        pairs=compare(root)
        trials=[archive(root/name,scores,True) for name,scores in zip(['base','candidate'],pairs)]
    for trial in trials:
        assert set(s['site'] for s in trial['scores'])==set(sites)
        assert {s['i']for s in trial['scores'] if s['i']>=0}==set(range(len(trial['data'])))
    doc=json.dumps(dict(sites=sites,blocks=blocks,sets=trials,meetings=meetings or parity,parity=parity,walk=walk,spar=spar,engage=engage,extra=extra,offline=offline,rivals=rivals or active,active=active,defend=defend,unseen=unseen or limited,limited=limited),separators=(',',':'),ensure_ascii=True)
    template=(HERE/'replay.html').read_text(encoding='utf-8')
    assert template.count('/*TRIALS*/')==1
    out.write_text(template.replace('/*TRIALS*/',doc),encoding='utf-8')
    print(out,len(sites),'sites',sum(len(t['scores']) for t in trials),'trials',
          sum(len(t['data']) for t in trials),'traces',out.stat().st_size,'bytes')

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('out',type=Path)
    parser.add_argument('--pilot',type=Path)
    parser.add_argument('--unseen',action='store_true')
    parser.add_argument('--limited',action='store_true')
    parser.add_argument("--active",action="store_true")
    parser.add_argument('--walk',action='store_true',help='add both swing orders with standing companion wolves')
    parser.add_argument('--engage',action='store_true',help='add sustained guard combat after a mutual first exchange')
    parser.add_argument('--spar',action='store_true',help='show sustained iron combat instead of first-exchange-only')
    parser.add_argument('--parity',action='store_true',help='matching iron gear, dodges and no sword hits after the first exchange')
    parser.add_argument('--meetings',action='store_true',help='rival duty, unilateral and mutual first-swing controls')
    parser.add_argument('--defend',action='store_true',help='also compare guarding against the attacking wolves with the iron sword')
    parser.add_argument("--rivals",action="store_true")
    parser.add_argument("--offline",choices=("first","fresh","limited"))
    parser.add_argument('--extra',choices=('fresh','limited'),help='active fights on the two validation worlds')
    args=parser.parse_args()
    if args.engage and not args.meetings:parser.error('use --engage with --active --meetings')
    if args.spar and not args.parity:parser.error('use --spar with --active --parity')
    if args.walk and not args.parity:parser.error('use --walk with --active --parity')
    if args.parity and (not args.active or args.defend or args.extra or args.meetings):parser.error('use --parity with --active alone')
    if args.meetings and (not args.active or args.defend or args.extra):parser.error('use --meetings with --active alone')
    if args.extra and (not args.active or args.defend):parser.error('use --extra with --active alone')
    if args.defend and not args.active:parser.error('use --defend with --active')
    if args.active and (args.rivals or args.offline or args.unseen or args.limited or args.pilot):parser.error('use --active on its own')
    if args.rivals and not args.offline:parser.error('pass --offline first, fresh or limited with --rivals')
    build(args.out,args.pilot,args.unseen,args.limited,args.offline,args.rivals,args.active,args.defend,args.extra,args.meetings,args.parity,args.walk,args.spar,args.engage)
