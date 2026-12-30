"""Pair moving defenders with and without an enemy escort on the same natural terrain.
Tracks alone are additional files. Damage, water and results come from support.py.
"""
from collections import Counter,defaultdict
from pathlib import Path
import argparse,json
from study import HERE,META,rows,key,digest,write
from paired import endings,bootstrap
from support import cases,audit,EXTRA,MEETINGS,IRON,SPAR,ENGAGE

def variants(folder):
    kind=folder.parent.name
    if kind.startswith('meet-'):return ('camp-'+kind[5:],)
    if kind.startswith('rematch-'):return ('sides-'+kind.split('-',1)[1],)
    return ('defend',) if kind=='intercept' else ('support','sides')
def area(args):
    if getattr(args,'meeting',''):return 'meet-'+args.meeting
    return 'rematch-'+args.extra if args.extra else ('intercept' if args.defend else 'skirmish')

def include(variant,helper,barding):
    return (helper!='watch' or variant.startswith('camp-')) and not barding

def plan_for(variant):
    if variant.startswith('camp-'):return cases(True,meeting=variant[5:])
    return cases(variant!='support',variant=='defend',variant.partition('-')[2])

def inputs(folder,kind):
    for variant in variants(folder):
        base=HERE/variant/folder.name
        pairs=dict(plan_for(variant))
        for r in rows(base/('lab-'+kind+'.csv.gz')):
            plan=pairs[r['group']]
            if not include(variant,plan[4],plan[5]):continue
            assert int(r.get('escort',plan[6]))==plan[6]
            r['escort']=str(plan[6])
            yield r

def tag(r):return key(r)+(r['escort'],)

def export(args):
    target=HERE/area(args)/args.label
    target.mkdir(parents=True,exist_ok=False)
    origin={'groups':{}}
    with write(target/'tracks.csv.gz')as out:
        header=None
        for variant in variants(target):
            raw=args.solo if variant=='support' else args.pack
            info=json.loads((HERE/variant/args.label/'source.json').read_text(encoding='ascii'))
            assert origin.setdefault('jar',info['jar'])==info['jar']
            for name,(sec,style,n,run,helper,armor,m)in plan_for(variant):
                if not include(variant,helper,armor):continue
                path=raw/name
                assert (path/'jar.sha256').read_text().strip()==info['jar']
                for kind in ('results','hits','water'):
                    ext=''if kind=='results'else'.gz'
                    assert digest(path/('lab-'+kind+'.csv'+ext))==info['files'][name+'/'+kind]
                tracks=path/'lab-tracks.csv.gz'
                origin['groups'][name]=digest(tracks)
                for row in rows(tracks):
                    if header is None:
                        header=list(row)
                        out.writerow([*header,'escort'])
                    assert header==list(row) and int(row['team'])==n and row['style']==style
                    out.writerow([*row.values(),m])
    origin['tracks']=digest(target/'tracks.csv.gz')
    (target/'origin.json').write_text(json.dumps(origin,indent=2,sort_keys=True)+'\n',encoding='ascii')
    return verify(target)

def verify(target):
    meta=json.loads((target/'origin.json').read_text(encoding='ascii'))
    assert digest(target/'tracks.csv.gz')==meta['tracks']
    assert set(meta['groups'])=={k for v in variants(target)for k,plan in plan_for(v) if include(v,plan[4],plan[5])}
    for variant in variants(target):
        source=HERE/variant/target.name
        manifest=json.loads((source/'source.json').read_text(encoding='ascii'))
        assert manifest['jar']==meta['jar']
        if variant.startswith('camp-'):assert manifest['meeting']==variant[5:]
        audit(source)
    data={}
    for r in inputs(target,'results'):
        k=tag(r)
        assert k not in data
        v=data[k]={name:int(x) if x.lstrip('-').isdigit()else x for name,x in r.items()}
        assert v['helper']==(target.parent.name not in ('meet-opener','meet-both')) and v['barding']==0 and 0<v['tick']<=640
        v['cleanWin']=int(v['enemyDead'] and not v['environmentKills'])
        v['wipe']=int(v['deaths']==v['team'])
        v['defended']=int(not v['ownerDead'] and not v['wipe'])
        v['both']=int(v.get('guardWolfHits',0)>0 and v.get('escortWolfHits',0)>0)
        for f in 'firstCross firstRetaliation'.split():v.setdefault(f,-1)
        for f in ('guardWolfHits escortWolfHits guardBiters escortBiters escortDeaths guardWolfDmg escortWolfDmg '
                  'friendly blocked bladeDamage guardPlayerHits').split():v.setdefault(f,0)
    expected=32*3*2*2 if target.parent.name.startswith('rematch-') else 31*2*2*(3 if target.parent.name=='skirmish' else 2)
    if target.parent.name in {'meet-'+x for x in IRON+SPAR}:expected=31*2*2
    assert len(data)==expected
    hits=defaultdict(list)
    for h in inputs(target,'hits'):hits[tag(h)].append(h)
    tracks=defaultdict(dict)
    for r in rows(target/'tracks.csv.gz'):
        k=tag(r)
        s,t=int(r['slot']),int(r['tick'])
        assert -2<=s<data[k]['team']+data[k]['escort'] and 1<=t<=data[k]['tick'] and (t==1 or t%4==0)
        assert t>tracks[k].get(s,0)
        tracks[k][s]=t
    for k,v in data.items():
        assert len(tracks[k])==2+v['team']+v['escort']
        received=Counter()
        last=None
        for event in hits[k]:
            a,w,t,hp=map(int,(event['source'],event['victim'],event['tick'],event['damage']))
            if w==-2 and t>1:
                assert a<0 or a>=v['team'],(k,event)
                last='Pet'if a>=v['team']else 'Player'if a==-1 else 'Map'
                received['hits'+last]+=1
                received['damage'+last]+=hp
            if v['escort']==0 and 0<=w<v['team'] and a==-1:
                v['guardPlayerHits']+=1
                v['bladeDamage']+=hp
            if a==-2 and w>=v['team']:
                received['swordTouches']+=1
                received['swordDamage']+=hp
                if event['type']=='ENTITY_ATTACK':received['directPet']+=1
            if w>=0 and w<v['team'] and a>=v['team']:received['petCost']+=hp
        v.setdefault('petStrikes',0)
        v.setdefault('petBlocks',0)
        for s in ('swordTouches','swordDamage','directPet','petCost'):v[s]=received[s]
        assert v['directPet']<=v['petStrikes']
        assert v['petCost']==v['escortWolfDmg']
        for s in ('Pet','Player','Map'):
            v['hits'+s]=received['hits'+s]
            v['damage'+s]=received['damage'+s]
            v['killedBy'+s]=int(v['ownerDead'] and last==s)
        assert sum(v['hits'+s]for s in ('Pet','Player','Map'))==v['ownerHits']
        assert sum(v['damage'+s]for s in ('Pet','Player','Map'))==v['ownerDamage']
        assert not v['ownerDead'] or last is not None
        v['lethal']=endings(v,[h for h in hits[k]if int(h['victim'])<v['team']])
        v['events']=hits[k]
    return data

def comparison(root):
    a,b=[verify(root/name) for name in ('base','candidate')]
    assert a.keys()==b.keys()
    for k in a:
        cut=min(a[k]['tick'],b[k]['tick'])
        for v in (a[k],b[k]):
            v['common']=cut
            v['lostBy']=sum(t<=cut for t in v['lethal'])
            v['ownerBy']=sum(1<int(r['tick'])<=cut and r['victim']=='-2'for r in v['events'])
            v['bitesBy']=sum(int(r['tick'])<=cut and r['victim']=='-1' and 0<=int(r['source'])<v['team']for r in v['events'])
            v['dogBy']=sum(int(r['tick'])<=cut and 0<=int(r['victim'])<v['team'] for r in v['events'])
    return a,b

def report(root):
    a,b=comparison(root)
    by=defaultdict(list)
    for k,r in a.items():by[r['style'],r['team'],r['escort']].append((r,b[k]))
    fields=('ownerDead ownerHits hitsPet hitsPlayer hitsMap killedByPet killedByPlayer killedByMap damagePet damagePlayer '
            'deaths lostBy wipe defended cleanWin bites helperHits both escortDeaths guardWolfHits escortWolfHits '
            'bladeDamage blocked friendly guardBiters escortBiters tick common ownerBy '
            'petStrikes petBlocks swordTouches swordDamage directPet petCost').split()
    with write(root/'totals.csv.gz')as tab,write(root/'by-site.csv.gz')as ci:
        tab.writerow(['style','team','escort','pairs',*[s+'_'+f for f in fields for s in ('old','new','up','down')]])
        ci.writerow(['style','team','escort','pairs','metric','delta','p025','p975'])
        for k,group in sorted(by.items()):
            row=[*k,len(group)]
            for f in fields:
                row.extend([sum(v[i][f]for v in group)for i in (0,1)])
                row.extend([sum(y[f]>x[f] for x,y in group),sum(y[f]<x[f] for x,y in group)])
            tab.writerow(row)
            for item in bootstrap(group,('ownerDead','hitsPet','deaths','lostBy','cleanWin','defended')):
                ci.writerow([*k,len(group),*item])
            print(*k,*['->'.join(str(sum(v[i][f]for v in group))for i in(0,1))for f in ('ownerDead','hitsPet','deaths','cleanWin')])
    with write(root/'paired.csv.gz')as tab:
        tab.writerow([*META,'escort',*[s+'_'+f for s in ('old','new') for f in fields]])
        for k in sorted(a):tab.writerow([*k,*(r[f]for r in (a[k],b[k])for f in fields)])

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--label',choices=('base','candidate'))
    for arg in ('solo','pack'):p.add_argument('--'+arg,type=Path)
    p.add_argument('--defend',action='store_true')
    p.add_argument('--extra',choices=EXTRA,default='')
    p.add_argument('--meeting',choices=MEETINGS+SPAR+ENGAGE,default='')
    args=p.parse_args()
    if sum(map(bool,(args.extra,args.defend,args.meeting)))>1:p.error('choose --extra, --defend or --meeting')
    root=HERE/area(args)
    if args.label and (args.solo or args.defend or args.extra or args.meeting) and args.pack:export(args)
    elif args.label:verify(root/args.label)
    else:report(root)
