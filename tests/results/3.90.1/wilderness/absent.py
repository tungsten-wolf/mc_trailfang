"""Read and verify trials after real owner logout. No world, player data or log export."""
from contextlib import ExitStack
from collections import Counter,defaultdict
from pathlib import Path
import argparse,csv,gzip,json,sys,hashlib
from study import HERE,PAPER,META,KEYS,rows,write,key,digest
from paired import endings,bootstrap
sys.path.insert(0,str(PAPER))
from offline import SEEDS,SECTORS
import offline,rivals

def tag(r):return key(r)+tuple(r[f] for f in ('feral','escort') if f in r)

def sites(suite):return HERE/'sites' if suite=='first'else HERE/'unseen'/'sites'
def schedule_for(suite,with_pack,keep):
    if not with_pack:return offline.matrix(suite)
    return rivals.matrix(suite,full=keep is not None)

def freeze(root,suite,args,keep=None):
    with_pack=root.parent.name=='rivals'
    check=rivals.validate if with_pack else offline.check
    dest=root/args.label
    dest.mkdir(exist_ok=False,parents=True)
    manifest={'jar':digest(args.jar),'suite':suite,'tps':20,'groups':{}}
    armor=getattr(args,'armor','')
    if armor:
        assert with_pack and armor in ('guard','escort','both')
        manifest['armor']=armor
    with ExitStack() as stack:
        headers={}
        writers={k:stack.enter_context(write(dest/(k+'.csv.gz'))) for k in KEYS}
        for name,config in schedule_for(suite,with_pack,keep):
            if keep is not None and name not in keep:continue
            folder=args.raw/name
            n=check(folder,args.worlds,args.jar,config,suite=='limited',**({'armor':armor}if armor else {}))
            info={'n':n,'layout':(folder/'layout.sha256').read_text().strip()}
            manifest['groups'][name]=info
            kinds=list(KEYS)
            if armor:
                for kind in ('armor','posture'):
                    if kind not in writers:writers[kind]=stack.enter_context(write(dest/(kind+'.csv.gz')))
                    kinds.append(kind)
            if (folder/'lab-lifecycle.csv.gz').is_file():
                if 'lifecycle' not in writers:
                    writers['lifecycle']=stack.enter_context(write(dest/'lifecycle.csv.gz'))
                kinds.append('lifecycle')
            for kind in kinds:
                src=folder/('lab-'+kind+'.csv'+(''if kind=='results'else'.gz'))
                info[kind]=digest(src)
                with (gzip.open if src.suffix=='.gz'else open)(src,'rt',encoding='ascii',newline='')as f:
                    read=csv.reader(f)
                    cols=next(read)
                    if kind!='results':cols.extend(['feral','escort'] if with_pack else ['feral'])
                    if kind not in headers:
                        writers[kind].writerow(cols)
                        headers[kind]=cols
                    assert cols==headers[kind]
                    for row in read:
                        if kind!='results':row.extend(config[4:])
                        writers[kind].writerow(row)
    manifest['tables']={k:digest(dest/(k+'.csv.gz'))for k in writers}
    (dest/'origin.json').write_text(json.dumps(manifest,sort_keys=True,indent=2)+'\n',encoding='ascii')
    return audit(dest,suite,keep)

def verify_escorts(k,v,events,c):
    """Every counter must answer the specific hitter of this team, while that hit was recent."""
    n,m=v['team'],v['escort']
    assert 0<=v['escortDeaths']<=m and m<=v['escortChecks']<=m*v['tick']
    assert v['escortMoving']<=v['escortChecks'] and v['escortWolfTicks']+v['escortOther']<=v['escortChecks']
    assert not v['guardOnGuard'] and not v['escortOnEscort']
    last={}
    hurt={}
    guards=set()
    escort=set()
    for e in events:
        t,w,a,loss=(int(e[x]) for x in ('tick','victim','source','damage'))
        assert w<n+m and a<n+m
        if w>=0 and loss>0:hurt[w]=t
        if 0<=w<n and a==-1:
            c['guardPlayerHits']+=1
            c['bladeDamage']+=loss
        if n<=w and a==-1:c['friendly']+=1
        if a<0:continue
        if w==-1:assert a<n
        elif w==-2:assert a>=n and 'helper' in v
        else:
            assert w>=0 and (a<n)!=(w<n), (k,e)
            assert w in last and 0<=t-last[w]<=80,(k,e,last)
            assert e['type']=='ENTITY_ATTACK' and loss>=0,(k,e)
            if loss==0:
                # RidgeProbe.damage requires a positive final double. The
                # CSV reports round(HP*1000), so sub-0.0005 hits appear
                # as 0. Require a preceding wound within the hurt window.
                # Keep the real callback, add zero to the reported damage.
                assert w in hurt and 0<=t-hurt[w]<10,(k,e,hurt)
                c['roundedCross']+=1
            if a<n:
                guards.add(a)
                c['guardWolfHits']+=1
                c['guardWolfDmg']+=loss
                c.setdefault('firstCross',t)
            else:
                escort.add(a)
                c['escortWolfHits']+=1
                c['escortWolfDmg']+=loss
                c.setdefault('firstRetaliation',t)
        last[a]=t
    assert len(guards)==v['guardBiters'] and len(escort)==v['escortBiters']
    for field in ('firstCross','firstRetaliation'):
        assert v[field]==c.get(field,-1),(k,field)
    for field in ('guardPlayerHits bladeDamage friendly guardWolfHits guardWolfDmg escortWolfHits escortWolfDmg').split():
        assert v[field]==c[field],(k,field,v[field],c[field])
    v['roundedCross']=c['roundedCross']
    v['engaged']=int(bool(guards or escort))
    v['both']=int(bool(guards and escort))
    v['guarded']=int(v['blocked']>0)
    v['disciplined']=int(not v['friendly'])

def audit(folder,suite,keep=None):
    with_pack=folder.parent.parent.name=='rivals'
    manifest=json.loads((folder/'origin.json').read_text(encoding='ascii'))
    assert manifest['suite']==suite and manifest['tps']==20
    schedule=dict(schedule_for(suite,with_pack,keep))
    if keep is not None:
        assert keep and set(keep)<=schedule.keys()
        schedule={k:v for k,v in schedule.items()if k in keep}
    assert set(manifest['groups'])==schedule.keys()
    armor=manifest.get('armor','')
    if armor:
        assert with_pack and set(manifest['tables'])==set(KEYS)|{'lifecycle','armor','posture'}
        assert all({'armor','posture','lifecycle'}<=g.keys() for g in manifest['groups'].values())
    else:assert set(KEYS)<=set(manifest['tables'])<=set(KEYS)|{'lifecycle'}
    for k in manifest['tables']:assert digest(folder/(k+'.csv.gz'))==manifest['tables'][k]
    expected=set()
    recorded=set()
    for name,(sector,style,n,run,*teams)in schedule.items():
        layout=sites(suite)/(str(SEEDS[sector])+'-layout.csv')
        meta=manifest['groups'][name]
        pos={r['area'] for r in rows(layout)}
        assert meta['layout']==digest(layout) and meta['n']==len(pos)
        if 'lifecycle' in meta:
            recorded.update((str(SEEDS[sector]),area,str(run),style,str(n),*map(str,teams))for area in pos)
        for area in pos:expected.add((str(SEEDS[sector]),area,str(run),style,str(n),*map(str,teams)))
    data={}
    for r in rows(folder/'results.csv.gz'):
        k=tag(r)
        assert k not in data and k in expected
        v=data[k]={field:(x if field in ('style','area','outcome')else int(x))for field,x in r.items()}
        assert v['logout']==1 and v['absenceChecks']==v['tick'] and v['ownerHp']==-1
        for field in 'ownerWalk ownerInput ownerDamage ownerHits ownerDead invalid afterOwner'.split():assert not v[field],(k,field)
        assert 1<=v['tick']<=880 and v['outcome']in ('FOE','PACK','LIMIT')
        assert v['tracking']<=v['checked']==v['wolfTicks'] and v['wet']==v['river']+v['bucket']
        assert v['team']in (6,12)and 0<=v['returned']<=v['hid']<=v['team'] and v['biters']<=v['team']
        assert v['feral'] or not v['hid']
        assert v['style']in ('pour','kite')or not v['pour']
        assert ('capped'in v)==(suite=='limited')
        v['wipe']=int(v['deaths']==v['team'])
        assert (v['outcome']=='PACK')==bool(v['wipe'])
        v['intact']=int(not v['deaths'])
        v['cleanWin']=int(v['outcome']=='FOE' and not v['environmentKills']and v['bites']>0)
        v['struckAgain']=int(v['afterReturn']>0)
        v['survivors']=v['team']-v['deaths']
        v['hidAny']=int(v['hid']>0)
        v['noBite']=int(v['bites']==0)
        v['afterFirst']=int(v['bitesAfter']>0)
        v['stayed']=int(not v['wipe'] and v['outcome']=='LIMIT')
        v['lostPost']=int(v['empty']>0)
    assert data.keys()==expected
    events=defaultdict(list)
    for r in rows(folder/'hits.csv.gz'):
        k=tag(r)
        assert 0<int(r['tick'])<=data[k]['tick']and '-2'not in (r['source'],r['victim'])
        events[k].append(r)
    cnt=defaultdict(Counter)
    for r in rows(folder/'water.csv.gz'):
        k=tag(r)
        assert 0<int(r['tick'])<=data[k]['tick']
        cnt[k][{'POUR':'pour','SPREAD':'flowCount','PICKUP':'picked'}[r['action']]]+=1
    tracks=defaultdict(dict)
    for r in rows(folder/'tracks.csv.gz'):
        k=tag(r)
        actor,t=int(r['slot']),int(r['tick'])
        assert -1<=actor<data[k]['team']+data[k].get('escort',0) and 1<=t<=data[k]['tick'] and (t==1 or t%4==0)
        assert actor not in tracks[k] or int(tracks[k][actor]['tick'])<t
        tracks[k][actor]=r
    if armor:
        from coat_audit import armor_events,losses
        armor_events(folder,armor,data,events,tag)
        from readiness import check as check_postures
        check_postures(folder,armor,data,events,tag)
    for k,v in data.items():
        assert len(tracks[k])==v['team']+1+v.get('escort',0),(k,len(tracks[k]))
        c=cnt[k]
        if with_pack:verify_escorts(k,v,events[k],c)
        biters=set()
        for event in events[k]:
            t,w,a,loss=(int(event[x])for x in ('tick','victim','source','damage'))
            if t==1 and w==0 and a==-1:c['opener']+=1
            if a>=0 and w==-1:
                c['bites']+=1;c['biteDamage']+=loss;biters.add(a)
                c.setdefault('firstBite',t)
                if t>=260:c['bitesAfter']+=1
            if 0<=w<v['team']:
                c['dogHits']+=1;c['dogDamage']+=loss
                if a==-1 and event['wet']=='1':
                    c['splashHits']+=1;c['splashDamage']+=loss
                field={'ENTITY_SWEEP_ATTACK':'sweeps','LAVA':'lava','DROWNING':'drown','FALL':'dogFall'}.get(event['type'])
                if field:c[field]+=1
        assert c['opener']==1 and c.get('firstBite',-1)==v['firstBite'] and len(biters)==v['biters']
        for field in ('bites biteDamage dogDamage dogHits bitesAfter splashHits splashDamage sweeps lava drown '
                      'dogFall pour picked flowCount').split():assert v[field]==c[field],(k,field,c[field],v[field])
        if armor:continue
        v['lethal']=endings(v,[e for e in events[k] if int(e['victim'])<v['team']],tracks[k])
        assert v['survivors']+v['deaths']+v['unobserved']==v['team']
    if recorded:
        died=defaultdict(dict)
        removed=defaultdict(set)
        for e in rows(folder/'lifecycle.csv.gz'):
            k=tag(e)
            assert k in recorded
            r=data[k]
            slot,t=int(e['slot']),int(e['tick'])
            assert 0<=slot<r['team']+r.get('escort',0) and 1<=t<=r['tick']
            if e['event']=='DIED':
                assert slot not in died[k]
                died[k][slot]=t
            if 'UNLOAD' in e['event']:removed[k].add(slot)
        for k in recorded:
            r=data[k]
            if armor:
                losses(k,r,died[k],tracks[k])
                assert r['survivors']+r['deaths']+r['unobserved']==r['team']
            assert sum(i<r['team']for i in died[k])==r['deaths'],(k,died[k],r['deaths'])
            assert sum(i>=r['team']for i in died[k])==r.get('escortDeaths',0),(k,died[k])
            assert not set(died[k]).intersection(r['lastKnown'])
        print('event coverage',len(recorded),'deaths',sum(map(len,died.values())), 'unloads',sum(map(len,removed.values())))
    print(suite,folder.name,len(data),'matches',sum(r['absenceChecks']for r in data.values()),'offline checks',manifest['jar'][:12])
    return data

def comparison(root,labels):
    suite=root.name
    a,b=[audit(root/name,suite)for name in labels]
    assert a.keys()==b.keys()
    for k in a:
        cut=min(a[k]['tick'],b[k]['tick'])
        for x in [a[k],b[k]]:
            x['common']=cut
            x['lostBy']=sum(t<=cut for t in x['lethal'])
    return a,b

def report(root,pairs):
    groups=defaultdict(list)
    with_pack=root.parent.name=='rivals'
    params=['feral','escort'] if with_pack else ['feral']
    for key,a in pairs[0].items():
        groups[a['style'],a['team'],*(a[p] for p in params)].append((a,pairs[1][key]))
    fields=('deaths unobserved absentAtEnd lostBy wipe cleanWin intact biters bites dogHits dogDamage stuck empty hidAny hid returned '
            'afterReturn struckAgain noBite survivors ports dogFall drown lava pour picked sweeps tick common tracking').split()
    if with_pack:fields.extend(('escortDeaths guardWolfHits escortWolfHits guardWolfDmg escortWolfDmg guardPlayerHits '
                                'bladeDamage blocked friendly guardBiters escortBiters engaged both guarded escortTeleports roundedCross').split())
    with write(root/'totals.csv.gz')as out,write(root/'by-site.csv.gz')as intervals:
        out.writerow(['style','team',*params,'n',*[s+'_'+field for field in fields for s in ['old','new','up','down']]])
        intervals.writerow(['style','team',*params,'n','metric','delta','p025','p975'])
        for k,g in sorted(groups.items()):
            row=[*k,len(g)]
            for field in fields:
                row.extend((sum(a[field]for a,b in g),sum(b[field]for a,b in g),
                            sum(b[field]>a[field]for a,b in g),sum(b[field]<a[field]for a,b in g)))
            out.writerow(row)
            for interval in bootstrap(g,('deaths','lostBy','wipe','cleanWin','struckAgain','intact')):
                intervals.writerow([*k,len(g),*interval])
            print(*k,len(g),*['->'.join(str(sum(r[i][field]for r in g))for i in [0,1])for field in ('deaths','wipe','cleanWin','struckAgain')])
    with write(root/'observation-gaps.csv.gz')as gaps:
        gaps.writerow(['label',*META,*params,'slot','lastFrame','hp','x','y','z','why','end'])
        for name,data in zip(('base','candidate'),pairs):
            for k,v in sorted(data.items()):
                for slot,f in v['lastKnown'].items():
                    gaps.writerow([name,*k,slot,*(f[x] for x in ('tick','hp','x','y','z','why')),v['tick']])
    with write(root/'paired.csv.gz')as out:
        out.writerow([*META,*params,*[x+'_'+field for x in ('old','new')for field in fields]])
        for k in sorted(pairs[0]):out.writerow([*k,*(b[k][field]for b in pairs for field in fields)])
if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--suite',choices=SECTORS)
    p.add_argument('--rivals',action='store_true',help='also require a real escort pack and verify each counter')
    p.add_argument('--label',choices=['base','candidate'])
    for arg in ('raw','jar','worlds'):p.add_argument('--'+arg,type=Path)
    args=p.parse_args()
    for suite in ([args.suite] if args.suite else SECTORS):
        root=HERE/('rivals' if args.rivals else 'offline')/suite
        if args.raw:freeze(root,suite,args)
        elif args.label:audit(root/args.label,suite)
        else:report(root,comparison(root,['base','candidate']))
