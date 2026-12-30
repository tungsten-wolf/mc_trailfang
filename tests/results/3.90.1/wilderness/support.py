"""Same movement and iron equipment. Either retaliate with the sword or just carry it.
Fresh wolf armor on every guard is an independent second factor.
"""
import argparse, itertools, json, subprocess, sys, runpy
from collections import Counter,defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from study import HERE, PAPER, digest, key, rows, write

WORLD_IDS={2:9840117,3:24072603,4:20261230,5:61724083}
EXTRA=('fresh','limited')
PARITY=('host','visitor')
TRAIL=tuple('walk-'+s for s in PARITY)
IRON=PARITY+TRAIL
MEETINGS=('posts','opener','both','reply','duel',*IRON)
SPAR=tuple('spar-'+s for s in IRON)
ENGAGE=('engage',)
SILENT=('opener','both')
REPLY=('reply','duel',*IRON)
def cases(rivals=False,defend=False,extra='',armor='',meeting=''):
    if meeting:
        assert rivals and not (extra or defend or armor) and meeting in MEETINGS+SPAR+ENGAGE
        for k,(sector,style,n,i,helper,barding,m) in cases(True):
            if meeting in IRON+SPAR and style!='dry':continue
            yield k,(sector,style,n,i,'watch' if meeting in SILENT else 'fight',barding,m)
        return
    if armor:
        assert rivals and not extra and not defend and armor in ('guard','escort','both')
        for k,p in cases(True):
            yield k,(*p[:5],int(armor!='escort'),p[-1])
        return
    if extra:
        assert extra in EXTRA and rivals and not defend
        for n,m,style,sector in itertools.product((6,12),(6,12),('pour','dry','kite'),(4,5)):
            yield f'{sector}-{style}-{n}-10-f0-{m}',(sector,style,n,10,'fight',0,m)
        return
    if rivals:
        for n,m,style,sector in itertools.product((6,12),(6,12),('pour','dry'),(2,3)):
            helper='defend' if defend else 'fight'
            yield f'{sector}-{style}-{n}-10-{helper[0]}0-{m}',(sector,style,n,10,helper,0,m)
        return
    for n,style,sector,helper,barding in itertools.product((6,12),('pour','dry'),(2,3),('fight','watch'),(1,0)):
        yield f'{sector}-{style}-{n}-10-{helper[0]}{barding}',(sector,style,n,10,helper,barding,0)

DUOS=('6v6','6v12','12v6','12v12')
def plans(rivals=False,defend=False,extra='',armor='',meeting='',duo=''):
    if duo:assert rivals and not (defend or armor or meeting) and duo in DUOS
    for tag,v in cases(rivals,defend,extra,armor,meeting):
        if not duo or duo==f'{v[2]}v{v[6]}':yield tag,v

def check_mode(out,meeting):
    assert (out/'spar.txt').is_file()==(meeting in SPAR)
    if meeting in SPAR:
        assert (out/'spar.txt').read_text().strip()=='iron'
        if meeting.endswith('visitor'):
            assert (out/'spar-single.txt').read_text().strip()=='single'
        meeting=meeting.removeprefix('spar-')
    mode='reply' if meeting in TRAIL else 'duel' if meeting in PARITY else meeting
    assert (out/'parity.txt').is_file()==(meeting in IRON)
    if meeting in IRON:assert (out/'parity.txt').read_text().strip()==meeting.removeprefix('walk-')
    assert (out/'meeting.txt').is_file()==bool(mode)
    if mode:assert (out/'meeting.txt').read_text().strip()==mode

def run(args):
    args.meeting=getattr(args,'meeting','')
    runner=runpy.run_path(str(PAPER/'matrix.py'))
    args.raw.mkdir(exist_ok=True,parents=True)
    def launch(pair):
        name,(sector,style,n,i,helper,barding,m)=pair
        out=args.raw/name
        encounter=args.meeting.removeprefix('spar-')
        if not out.exists():
            with (args.raw/(name+'.log')).open('wb')as f:
                subprocess.run([sys.executable,'-Bu',PAPER/'run.py',args.paper,out,'--world',args.worlds/f'warm{sector}',
                    '--layout',args.worlds/f'find{sector}'/'layout.csv','--seed',str(runner['SEEDS'][sector]),
                    '--jar',args.jar,'--pattern',style,'--pack',str(n),'--rate','20','--offset',str(i),
                    '--support',helper,'--escort',str(m), *(
                        ['--meeting','reply' if encounter in TRAIL else 'duel','--parity',
                         encounter.removeprefix('walk-')] if encounter in IRON else
                        ['--meeting',args.meeting] if args.meeting else ['--observe-cover'] if m else []),
                    *(['--spar'] if args.meeting in SPAR else []),
                    *(['--screen-trial'] if getattr(args,'screen_trial',False) else []),
                    *(['--observe-sword'] if getattr(args,'duo','') else []),
                    *(['--limited'] if args.extra=='limited' else []), *(['--pack-armor',args.armor] if args.armor else ['--barding'] if barding else [])],stdout=f,stderr=subprocess.STDOUT,check=True)
        assert (out/'support.txt').read_text().strip()==f'{helper} {barding} 20'
        if m:assert int((out/'escort.txt').read_text())==m
        check_mode(out,args.meeting)
        if args.armor:assert (out/'pack-armor.txt').read_text().strip()==args.armor
        assert runner['verify'](out,args.worlds,(sector,style,n,i),args.jar,args.extra=="limited")==(15 if sector==2 else 16)
        print('ok',name,flush=True)
    with ThreadPoolExecutor(max_workers=args.jobs)as jobs:
        list(jobs.map(launch,plans(args.rivals,args.defend,args.extra,args.armor,args.meeting,getattr(args,'duo',''))))

def freeze(args):
    args.meeting=getattr(args,'meeting','')
    root=args.out
    root.mkdir(exist_ok=False,parents=True)
    origin={'jar':digest(args.jar),'rate':20,'rivals':args.rivals,'defend':args.defend,'extra':args.extra,'armor':args.armor,'layouts':{},'files':{}}
    take=['results.csv','hits.csv.gz','water.csv.gz']
    if args.meeting:origin['meeting']=args.meeting
    if getattr(args,'screen_trial',False):origin['screenTrial']=True
    if getattr(args,'duo',''):origin['duo']=args.duo
    if args.armor:take.extend(['lifecycle.csv.gz','armor.csv.gz'])
    elif args.meeting or origin.get('duo'):take.append('lifecycle.csv.gz')
    if origin.get('duo'):take.append('sword.csv.gz')
    if args.meeting in SPAR:take.append('spar.csv.gz')
    if args.rivals:
        groups=[args.raw/k/'lab-cover.csv.gz' for k,_ in plans(args.rivals,args.defend,args.extra,args.armor,args.meeting,getattr(args,'duo',''))]
        if all(g.is_file()for g in groups):
            origin['cover']=True
            take.append('cover.csv.gz')
        elif any(g.exists()for g in groups):raise ValueError("Mixed coverage in "+str(args.raw))
        if origin.get('screenTrial'):
            for flag in ('turns','gate'):
                trials=[g.with_name(f'lab-{flag}.csv.gz') for g in groups]
                if all(g.is_file() for g in trials):
                    origin[flag]=True
                    take.append(flag+'.csv.gz')
                elif any(g.exists()for g in trials):raise ValueError("Mixed "+flag+" probes in "+str(args.raw))
    for item in take:
        first=True
        with write(root/('lab-'+item.split('.')[0]+'.csv.gz'))as f:
            for group,case in plans(args.rivals,args.defend,args.extra,args.armor,args.meeting,getattr(args,'duo','')):
                sector,style,n,i,helper,barding,m=case
                out=args.raw/group
                check_mode(out,args.meeting)
                assert (out/'screen-trial.txt').is_file()==bool(origin.get('screenTrial'))
                if args.armor:assert (out/'pack-armor.txt').read_text().strip()==args.armor
                layout=digest(args.worlds/f'find{sector}'/'layout.csv')
                assert layout==(out/'layout.sha256').read_text().strip()
                assert digest(args.jar)==(out/'jar.sha256').read_text().strip()
                assert (out/'support.txt').read_text().strip()==f'{helper} {barding} 20'
                origin['layouts'][str(sector)]=layout
                for row in rows(out/('lab-'+item)):
                    if first:
                        f.writerow(['group',*row.keys()])
                        first=False
                    f.writerow([group,*row.values()])
                origin['files'][group,item.split('.')[0]]=digest(out/('lab-'+item))
    origin['files']={'/'.join(k):v for k,v in origin['files'].items()}
    origin['packed']={key:digest(root/f'lab-{key}.csv.gz')for key in [item.split('.')[0] for item in take]}
    (root/'source.json').write_text(json.dumps(origin,sort_keys=True,indent=1)+'\n',encoding='ascii')
    audit(root)

def audit(root):
    manifest=json.loads((root/'source.json').read_text(encoding='ascii'))
    rivals=manifest.get('rivals',False)
    defend=manifest.get('defend',False)
    extra=manifest.get('extra','')
    armor=manifest.get('armor','')
    meeting=manifest.get('meeting','')
    duo=manifest.get('duo','')
    spar=meeting in SPAR
    mode=meeting.removeprefix('spar-')
    assert ('spar' in manifest.get('packed',{}))==spar
    count=(5 if armor or duo or spar else 4 if meeting else 3)+int(manifest.get('cover',False))
    for flag in ('turns','gate'):
        assert bool(manifest.get(flag))==(flag in manifest.get('packed',{}))
        if manifest.get(flag):
            assert manifest.get('screenTrial')
            count+=1
    if duo:assert 'sword' in manifest['packed']
    if meeting or duo:assert 'lifecycle' in manifest['packed']
    if manifest.get('screenTrial'):
        assert meeting in ('posts','duel','engage') and manifest.get('cover')
    assert bool(manifest.get('cover'))==('cover' in manifest.get('packed',{}))
    for k,sha in manifest.get('packed',{}).items():
        assert digest(root/f'lab-{k}.csv.gz')==sha
    assert manifest['rate']==20 and len(manifest['files'])==count*len(dict(plans(rivals,defend,extra,armor,meeting,duo)))
    sites={}
    for sector in ((4,5) if extra else (2,3)):
        seed=WORLD_IDS[sector]
        path=(HERE/'unseen' if extra else HERE)/'sites'/f'{seed}-layout.csv'
        assert digest(path)==manifest['layouts'][str(sector)]
        sites[sector]={r['area'] for r in rows(path)}
    data={}
    plan=dict(plans(rivals,defend,extra,armor,meeting,duo))
    for row in rows(root/'lab-results.csv.gz'):
        tag,site=row['group'],row['area']
        sector,style,n,i,helper,barding,m=plan[tag]
        assert site in sites[sector]
        assert int(row['seed'])==WORLD_IDS[sector]
        assert ('capped' in row)==(extra=='limited')
        assert row['style']==style and int(row['run'])==i and int(row['team'])==n
        r=Counter({k:int(v)for k,v in row.items()if k not in ('group','area','style','outcome')})
        assert r['checked']==r['wolfTicks'] and not r['invalid'] and not r['afterOwner']
        assert r['escort']==m
        assert ('ironPair' in r)==(mode in IRON)
        if mode in IRON:
            assert r['ironPair']==1 and r['hostOpens']==(mode.removeprefix('walk-')=='host') and style=='dry'
            assert min(r['ownerInput'],r['enemyInput'],r['ownerWalk'],r['enemyWalk'])>=0
        assert ('openingOnly' in r)==bool(meeting)
        if meeting:
            assert r['rivalGuards']==(mode in ('posts','both','duel',*PARITY,*ENGAGE))
            assert r['openingOnly']==(meeting in SILENT+REPLY)
            if meeting in REPLY:assert r['helperStrikes']==r['helperHits']==1
            assert r['rivalOnOwner']+r['rivalElsewhere']==r['escortOther']
            assert r['rivalSeated']<=r['rivalGuards']*r['escortChecks']
            assert 0<=r['rivalRose']<=m*r['rivalGuards']
            for k,b in (('firstAim','rivalOnOwner'),('firstRise','rivalRose')):
                assert (1<=r[k]<=r['tick']) if r[b] else r[k]==-1
            if r['rivalGuards']:
                assert bool(r['rivalRose'])==(r['rivalSeated']<r['escortChecks'])
        assert r['barding']==barding and r['helper']==(helper in ('fight','defend'))
        assert r['broken']<=n*barding
        if helper not in ('fight','defend'):assert not (r['helperStrikes'] or r['helperHits'] or r['helperWolf'])
        assert (tag,site) not in data
        r['won']=int(r['enemyDead'] and not r['environmentKills'])
        r['held']=int(not r['ownerDead'] and r['deaths']<n)
        r['wipe']=int(r['deaths']==n)
        data[tag,site]=r
    assert set(data)=={(tag,site)for tag,c in plan.items()for site in sites[c[0]]}
    stats=defaultdict(Counter)
    hits=defaultdict(list)
    for v in rows(root/'lab-hits.csv.gz'):
        key=v['group'],v['area']
        s=stats[key]
        if rivals:hits[key].append(v)
        victim,source,tick,hp=(int(v[f])for f in ('victim','source','tick','damage'))
        assert 0<tick<=data[key]['tick']
        if meeting and data[key]['openingOnly'] and source in (-2,-1):
            assert tick==1 and (source==-1 or meeting in REPLY),(key,v)
            if source==-2 and victim==-1:assert v['type']=='ENTITY_ATTACK'
        if victim==-2 and source==-1 and tick==1:s['start']+=1
        if victim==-2 and tick>1:s['ownerHits']+=1
        if victim==-1 and source==-2:
            # A sweep while defending against a dog can clip its handler.
            # These are real hits, not extra swings aimed at the player.
            assert v['type'] in ('ENTITY_ATTACK','ENTITY_SWEEP_ATTACK')
            s['helperHits']+=1
            s['helperHp']+=hp
            s['sweptPlayer']+=v['type']=='ENTITY_SWEEP_ATTACK'
        if victim==-1 and source>=0:s['bites']+=1;s['biteDamage']+=hp
        if 0<=victim<data[key]['team'] and source==-2:s['helperWolf']+=1
        if victim>=data[key]['team'] and source==-2:
            s['helperPets']+=1
            s['helperPetsDamage']+=hp
            if v['type']=='ENTITY_ATTACK':s['helperPetHits']+=1
        if victim==-2 and source>=data[key]['team']:s['ownerBitten']+=1
        if 0<=victim<data[key]['team']:s['dogHits']+=1;s['dogDamage']+=hp
    if meeting or duo:
        deaths=defaultdict(dict)
        for e in rows(root/'lab-lifecycle.csv.gz'):
            key=e['group'],e['area']
            s=data[key]
            i,t=int(e['slot']),int(e['tick'])
            assert int(e['team'])==s['team'] and 0<=i<s['team']+s['escort'] and 1<=t<=s['tick']
            if e['event']!='DIED':continue
            assert i not in deaths[key]
            deaths[key][i]=t
            last=max((int(v['tick']) for v in hits[key] if int(v['victim'])==i),default=-4)
            assert abs(last-t)<=1,(key,i,t,last)
        for key,r in data.items():
            assert sum(i<r['team'] for i in deaths[key])==r['guardLoss']==r['deaths'],key
            assert sum(i>=r['team'] for i in deaths[key])==r['escortLoss']==r['escortDeaths'],key
    for v in rows(root/'lab-water.csv.gz'):
        stats[v['group'],v['area']][{'POUR':'pour','PICKUP':'picked','SPREAD':'flowCount'}[v['action']]]+=1
    for key,r in data.items():
        if rivals:
            from absent import verify_escorts
            verify_escorts(key,r,hits[key],stats[key])
            if mode in IRON+ENGAGE:
                order=[]
                for event in hits[key]:
                    if (spar or mode in ENGAGE) and event['tick']!='1':continue
                    if event['source']in('-2','-1')and event['victim']in('-2','-1'):
                        assert event['tick']=='1' and event['type']=='ENTITY_ATTACK'
                        order.append(int(event['source']))
                assert order==([-2,-1] if mode.removeprefix('walk-')=='host' else [-1,-2]),(key,order)
            for f in ('helperPets','helperPetsDamage','ownerBitten','helperPetHits'):
                r[f]=stats[key][f]
            assert r['helperPetHits']<=r['petStrikes']
            if not (defend or spar):assert not r['petStrikes']
        swept=stats[key]['sweptPlayer']
        assert swept<=r['petStrikes'] and r['helperHits']-swept<=r['helperStrikes'],(key,swept)
        assert stats[key]['start']==1
        for f in 'ownerHits helperHits helperHp bites biteDamage helperWolf dogHits dogDamage pour picked flowCount'.split():
            assert stats[key][f]==r[f],(key,f,stats[key][f],r[f])
    print(root.name,len(data),'matches',manifest['jar'][:12])
    return data

def report(data,rivals=False,defend=False,extra=''):
    fields='ownerDead deaths wipe won held bites helperHits helperWolf broken'.split()
    if rivals:
        fields+='escortDeaths both guardWolfHits escortWolfHits friendly blocked'.split()
        if defend:fields+='ownerBitten petStrikes helperPetHits helperPets helperPetsDamage petBlocks'.split()
        print('team style escorts',' '.join(fields))
        for n,m,style in itertools.product((6,12),(6,12),('dry','pour','kite') if extra else ('dry','pour')):
            groups={g for g,c in cases(True,defend,extra) if c[1:3]==(style,n) and c[-1]==m}
            print(n,style,m,*['->'.join(str(sum(v[field]for (g,_),v in items.items() if g in groups))for items in data) for field in fields])
        return
    print('team style helper armor',' '.join(fields))
    for size,style,helper,barding in itertools.product((6,12),('pour','dry'),('watch','fight'),(0,1)):
        groups=[g for g,c in cases()if c[1:3]==(style,size)and c[4:6]==(helper,barding)]
        sums=[sum((v for (g,site),v in batch.items()if g in groups),Counter())for batch in data]
        print(size,style,helper,barding,*['->'.join(str(v[k])for v in sums)for k in fields])

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    for arg in ('paper','worlds','raw','out','jar'):p.add_argument('--'+arg,type=Path)
    p.add_argument('--meeting',choices=MEETINGS+SPAR+ENGAGE,default='',help='duty of the second pack and sword use, including one real swing per player')
    p.add_argument('--armor',default='',choices=['guard','escort','both'],help='same active pack fight with fresh wolf armor')
    p.add_argument('--duo',choices=DUOS,default='',help='capture one force ratio for an experimental sentinel rotation')
    p.add_argument('--rivals',action='store_true')
    p.add_argument('--defend',action='store_true',help='also engage hostile escorts when no direct player swing is available')
    p.add_argument('--jobs',type=int,default=1)
    p.add_argument('--extra',choices=EXTRA,default='',help='paired fights in the second two worlds, with or without the turn limit')
    args=p.parse_args()
    if args.meeting:
        if args.extra or args.armor or args.defend or not args.out:p.error('use --meeting with its own --out path')
        args.rivals=True
    if args.armor:
        if args.extra or args.defend or not args.out:p.error('use --armor with its own --out path')
        args.rivals=True
    if args.extra and args.defend:p.error('choose --extra or --defend')
    if args.extra:args.rivals=True
    if args.defend:args.rivals=True
    if args.duo:
        if args.armor or args.meeting or args.defend or not args.out:p.error('use --duo with its own --out path')
        args.rivals=True
    if args.paper:run(args)
    if args.out:freeze(args)
    if not args.paper and not args.out:report([audit(HERE/(('sides-'+args.extra) if args.extra else 'defend' if args.defend else 'sides' if args.rivals else 'support')/v)for v in ['base','candidate']],args.rivals,args.defend,args.extra)
