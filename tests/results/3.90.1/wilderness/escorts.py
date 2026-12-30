"""What does an enemy escort change? Keep the attacker, living defender,
or real logout and terrain fixed. Compare one factor at a time.
"""
from collections import Counter,defaultdict
import argparse
from study import HERE,META,write,rows
import absent,skirmish
from paired import bootstrap,strata

def load(condition,label):
    if condition in ('rematch-fresh','rematch-limited'):
        return skirmish.verify(HERE/condition/label)
    if condition=='active':
        return skirmish.verify(HERE/'skirmish'/label)
    if condition=='help':
        return skirmish.verify(HERE/'intercept'/label)
    out={}
    for kind in ('rivals','offline'):
        folder=HERE/kind/condition/label
        data=absent.audit(folder,condition)
        events=defaultdict(list)
        for e in rows(folder/'hits.csv.gz'):
            events[absent.tag(e)].append(e)
        for k,r in data.items():
            r['events']=events[k]
            r.setdefault('escort',0)
            identifier=k if kind=='rivals' else (*k,'0')
            assert identifier not in out
            out[identifier]=r
    return out

def measure(r,until):
    n=r['team']
    c=Counter()
    c['death']=r['deaths']
    c['unobserved']=r.get('unobserved',0)
    c['lost']=sum(t<=until for t in r['lethal'])
    c['later']=c['death']-c['lost']
    c['end']=r['tick']
    c['common']=until
    c['guardTicks']=r['wolfTicks']
    c['petsLost']=r.get('escortDeaths',0)
    c['owner']=r.get('ownerDead',0)
    c['ownerPet']=r.get('killedByPet',0)
    c['ownerBlade']=r.get('killedByPlayer',0)
    c['win']=r['cleanWin']
    c['wipe']=r['wipe']
    c['safe']=int(c['death']+c['unobserved']<n and not c['owner'])
    c['allSafe']=int(not c['death'] and not c['unobserved'] and not c['owner'])
    c['stuck']=r['stuck']
    pets=Counter()
    last=defaultdict(list)
    last_hit={}
    for e in r['events']:
        t,a,w,h=(int(e[x])for x in ('tick','source','victim','damage'))
        if 0<=w<n:
            last[w].append((t,a,h))
        if a>=0:
            if w>=0:
                assert w in last_hit and 0<=t-last_hit[w]<=80 and (a<n)!=(w<n)
                c['returns']+=1
                if t-last_hit[w]<=10:c['fast']+=1
            last_hit[a]=t
        if w>=n and 0<=a<n:
            pets[w]+=h
            c['petWounds']+=h
        if t>until:continue
        if 0<=w<n:
            kind='guardPet' if a>=n else 'guardBlade' if a==-1 else 'guardOther'
            c[kind]+=h
            c[kind+'N']+=1
        elif w==-2 and t>1:
            kind='tamerPet' if a>=n else 'tamerBlade' if a==-1 else 'tamerMap'
            c[kind]+=h
            c[kind+'N']+=1
        elif w==-1:
            if 0<=a<n:
                c['bites']+=1
                c['biteHP']+=h
            if a==-2:c['helper']+=1
        elif w>=n:
            if 0<=a<n:c['answers']+=1
            if a==-2:c['helpPet']+=1
    c['enough']=int(c['petWounds']>=40000)
    c['touched']=len(pets)
    c['peak']=max(pets.values(),default=0)
    c['stack']=int(c['peak']>=40000)
    # Healing can push someone above 40 total damage. Identify terminal
    # sources only for uniquely determined combinations of actual victims.
    deaths=Counter(r['lethal'])
    maybe=defaultdict(list)
    for hits in last.values():
        t,a,_=hits[-1]
        if sum(x[2]for x in hits)+len(hits)>=40000:
            maybe[t].append('byPet' if a>=n else 'byBlade' if a==-1 else 'byGround')
    for t,count in deaths.items():
        assert len(maybe[t])>=count
        for why in set(maybe[t]):
            c[why]+=max(0,count-(len(maybe[t])-maybe[t].count(why)))
    c['unresolved']=c['death']-sum(c[x]for x in ('byPet','byBlade','byGround'))
    assert c['unresolved']>=0
    assert c['returns']==r.get('guardWolfHits',0)+r.get('escortWolfHits',0)
    assert c['petWounds']==r.get('guardWolfDmg',0)
    return {**{k:r[k] for k in ('seed','area')},**{k:c[k] for k in FIELDS}}

FIELDS=('end common guardTicks owner ownerPet ownerBlade safe allSafe wipe win death unobserved lost later byPet byBlade byGround '
        'unresolved petsLost stuck guardPet guardBlade guardOther guardPetN guardBladeN guardOtherN '
        'tamerPet tamerBlade tamerMap tamerPetN tamerBladeN tamerMapN bites biteHP helper answers helpPet '
        'returns fast petWounds touched peak enough stack').split()
METRICS='owner death lost win safe wipe tamerPetN guardPet guardBlade'.split()

def compare(condition,source,helped=None):
    old,new=source
    assert set(old)==set(new)
    for k,a in old.items():
        b=new[k]
        if not a['escort']:continue
        yield 'version',a,b
        if condition.startswith('rematch-'):continue
        for label,pack in zip(('base','candidate'),source):
            yield 'escort_'+label,pack[(*k[:-1],'0')],pack[k]
        if helped:
            for label,pack,dual in zip(('base','candidate'),source,helped):
                yield 'sword_'+label,pack[k],dual[k]
            yield 'version_sword',helped[0][k],helped[1][k]
        if 'feral' in a and a['feral']:
            for label,pack in zip(('base','candidate'),source):
                yield 'wild_'+label,pack[(*k[:-2],'0',k[-1])],pack[k]

def write_report(condition,source,helped):
    folder=HERE/'escorts'/condition
    folder.mkdir(parents=True,exist_ok=True)
    groups=defaultdict(list)
    with write(folder/'pairs.csv.gz')as out:
        out.writerow(['contrast',*META,'feral','escort',*[s+'_'+f for s in ('a','b')for f in FIELDS]])
        for group,a,b in compare(condition,source,helped):
            assert all(a[k]==b[k]for k in META)
            t=min(a['tick'],b['tick'])
            x,y=measure(a,t),measure(b,t)
            out.writerow([group,*(b[k] for k in META),b.get('feral',''),b['escort'],
                          *(item[k]for item in (x,y)for k in FIELDS)])
            for style in (b['style'],'any'):
                groups[group,style,b['team'],b.get('feral',''),b['escort']].append((x,y))
    with write(folder/'totals.csv.gz')as out,write(folder/'intervals.csv.gz')as ci:
        prefix='contrast style team feral escort pairs'.split()
        out.writerow([*prefix,*[s+'_'+f for f in FIELDS for s in ('a','b','up','down')]])
        ci.writerow([*prefix,'measure','mean','lo','hi'])
        for k,g in sorted(groups.items()):
            row=[*k,len(g)]
            for f in FIELDS:
                row.extend([sum(p[i][f]for p in g)for i in (0,1)])
                row.extend([sum(y[f]>x[f]for x,y in g),sum(y[f]<x[f]for x,y in g)])
            out.writerow(row)
            if k[1]!='any':continue
            for result in bootstrap(g,METRICS):ci.writerow([*k,len(g),*result])
            if k[0]=='version':
                print(*k,len(g),*['->'.join(str(sum(p[i][f]for p in g))for i in (0,1))
                        for f in ('owner','death','lost','byPet','win','enough','stack')])

def squad_summary():
    """Hold the original post, guard status and input constant as enemy
    escorts go from zero to six to twelve. Count each solo fight once.
    """
    fields='deaths unobserved wipe cleanWin bites dogHits hidAny struckAgain'.split()
    groups=defaultdict(list)
    versions=defaultdict(list)
    for phase in ('first','fresh','limited'):
        table={}
        for name in ('rivals','offline'):
            for r in rows(HERE/name/phase/'paired.csv.gz'):
                if r['style']not in (('dry','pour','switch')if phase=='first'else ('dry','pour')):continue
                k=(*[r[f]for f in META],r['feral'])
                size=int(r.get('escort','0'))
                if k not in table:table[k]={}
                assert size not in table[k]
                table[k][size]={label:{f:int(r[prefix+'_'+f])for f in fields}
                                for prefix,label in (('old','base'),('new','candidate'))}
                if name=='rivals':
                    for label,prefix in (('base','old'),('candidate','new')):
                        for f in ('both','guardWolfHits','escortWolfHits','escortDeaths','lostBy'):
                            table[k][size][label][f]=int(r[prefix+'_'+f])
        assert len(table)==(372 if phase=='first'else 256)
        for k,choices in sorted(table.items()):
            assert set(choices)=={0,6,12}
            role='feral'if k[-1]=='1'else 'guard'
            for large in (6,12):
                for grp in ('all',role,k[4]+'v'+str(large)):
                    versions[grp].append((k[:2],choices[large]['base'],choices[large]['candidate']))
            for a,b in ((0,6),(0,12),(6,12)):
                for version in ('base','candidate'):
                    groups[version,role,a,b].append((k[:2],choices[a][version],choices[b][version]))
    with write(HERE/'escorts'/'post-size.csv.gz')as out:
        out.writerow('version status escortsA escortsB pairs sites field a b up down delta lo hi'.split())
        for key,g in sorted(groups.items()):
            assert len(g)==442
            for row in strata(g,fields):
                out.writerow([*key,*row])
                if key[0]=='candidate'and row[2] in ('cleanWin','deaths'):print(*key,*row)
    with write(HERE/'escorts'/'post-version.csv.gz')as out:
        out.writerow('subset pairs sites field base candidate up down delta lo hi'.split())
        for key,g in sorted(versions.items()):
            assert len(g)==(1768 if key=='all'else 884 if key in ('guard','feral')else 442)
            for row in strata(g,fields+['both','guardWolfHits','escortWolfHits','escortDeaths','lostBy']):
                out.writerow([key,*row])
                if key=='all':print(key,*row)

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('suite',choices=['pool','active','first','fresh','limited','rematch-fresh','rematch-limited'])
    args=p.parse_args()
    def read(mode):return [load(mode,label)for label in ('base','candidate')]
    if args.suite=='pool':squad_summary()
    else:write_report(args.suite,read(args.suite),read('help') if args.suite=='active' else None)
