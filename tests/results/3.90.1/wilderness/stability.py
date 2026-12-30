"""Do wins, rescues and new deaths persist across repeated, matched fights?

A/B-world input order, both team sizes and equipment must match. Two executions
of the same script have the same slot keys, not necessarily the same trajectory.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
from study import HERE,META,write,rows
from suits import read,SUITS,ROOT
from paired import strata

MAIN=('base','candidate','repeat0','repeat1')
BOOLEANS='ownerDead won both wipe killedByWolf'.split()
COUNTS='deaths lostBy escortDeaths bitesByPet bites guardWolfHits escortWolfHits'.split()
FIELDS=BOOLEANS+COUNTS

def games(labels):
    matches={}
    for label in labels:
        data=read(label)
        result={tuple(str(v[k])for k in (*META,'escort')):v for v in data.values()}
        assert len(data)==len(result)==248
        if matches:assert result.keys()==matches[labels[0]].keys()
        matches[label]=result
    return matches

def groups(trials):
    labels=list(trials)
    for k in sorted(trials[labels[0]]):
        row={label:data[k].copy()for label,data in trials.items()}
        cut=min(r['tick']for r in row.values())
        for r in row.values():
            r['lostBy']=sum(t<=cut for t in r['lethal'])
            assert all(r[f]in (0,1)for f in BOOLEANS)and r['lostBy']<=r['deaths']
        yield k,cut,row

def summary(parts,reference,fields):
    for (title,scope),g in parts.items():
        for r in strata(g,fields):
            yield [reference,title,scope,*r]

HEADER='study effect scope pairs sites field old new rises falls delta low high'.split()

def paired(results,folder):
    assert tuple(results)==MAIN
    tables=defaultdict(list)
    flips=Counter()
    with write(folder/'repeat-games.csv.gz')as w:
        w.writerow([*META,'escort','through',*(label+'_'+f for label in MAIN for f in FIELDS)])
        for k,cut,data in groups(results):
            w.writerow([*k,cut,*(data[label][f]for label in MAIN for f in FIELDS)])
            for scope in ('all',k[4]+'v'+k[5],k[3]):
                for a,b in (('base','candidate'),('repeat0','repeat1'),('base','repeat0'),('candidate','repeat1')):
                    tables[a+'-'+b,scope].append((k[:2],data[a],data[b]))
                for f in BOOLEANS:
                    old=data['base'][f]+data['repeat0'][f]
                    new=data['candidate'][f]+data['repeat1'][f]
                    flips[scope,f,old,new]+=1
    with write(folder/'repeat-counts.csv.gz')as w:
        w.writerow(['scope','field','oldCount','newCount','pairs'])
        for scope in sorted({k[0]for k in flips}):
            for f in BOOLEANS:
                for a in range(3):
                    for b in range(3):
                        w.writerow([scope,f,a,b,flips[scope,f,a,b]])
    for field in ('ownerDead','won','both','wipe'):
        cells=[flips['all',field,i,j]for i in range(3)for j in range(3)]
        assert sum(cells)==248
        print(field,cells,'stable decrease',cells[6],'stable increase',cells[2])
    with write(folder/'repeat-effects.csv.gz')as w:
        w.writerow(HEADER)
        w.writerows(summary(tables,'repeat',FIELDS))

def factorial(values):
    """Compare our armor with and without the other side's armor.
    The interaction is the difference of the two changes for the same site.
    """
    n,g,e,b=values
    return ((n,g),(e,b),(n,e),(g,b),(g-n,b-e))

def costs(results,folder):
    labels=('candidate','guard','escort','both')
    out=defaultdict(list)
    use=FIELDS+['guardBreaks','escortBreaks']
    changes=Counter()
    with write(folder/'armor-games.csv.gz')as w:
        w.writerow([*META,'escort','through',*(z+'_'+f for z in labels for f in use)])
        for k,cut,r in groups(results):
            w.writerow([*k,cut,*(r[z].get(f,0)for z in labels for f in use)])
            q={f:factorial([r[z].get(f,0)for z in labels]) for f in use}
            for i,label in enumerate(('ours','ours-when-theirs','theirs','theirs-when-ours','interaction')):
                a,b=({f:p[i][j] for f,p in q.items()}for j in (0,1))
                for scope in ('all',k[4]+'v'+k[5],k[3]):out[label,scope].append((k[:2],a,b))
            if not r['candidate']['ownerDead'] and r['both']['ownerDead']:
                changes['new']+=1
                changes['wolf']+=r['both']['killedByWolf']
                changes['guardDead']+=r['both']['deaths']
                changes['breaks']+=r['both']['guardBreaks']
                changes['guard']+=r['guard']['ownerDead']
                changes['escort']+=r['escort']['ownerDead']
    with write(folder/'armor-effects.csv.gz')as w:
        w.writerow(HEADER)
        for item in summary(out,'armor',use):
            w.writerow(item)
            if item[2]=='all' and item[5]in ('ownerDead','won','deaths'):print(*item[1:])
    print('new deaths vs bare',changes)

def assess(results,folder):
    with write(folder/'switches.csv.gz')as w:
        w.writerow([*META,'escort','v0','v0again','v1','v1again','guard','escort','both','finisher','lostGuard','broken'])
        stats=Counter()
        for k in sorted(results['base']):
            v=[results[label][k]['ownerDead'] for label in (*MAIN,'guard','escort','both')]
            r=results['both'][k]
            if v[3]==v[1]==v[-1]:continue
            if not v[1] and v[-1]:stats['new']+=1;stats['newAlsoBare']+=v[3]
            if v[1] and not v[-1]:stats['saved']+=1;stats['savedAlsoBare']+=1-v[3]
            w.writerow([*k,v[0],v[2],v[1],*v[3:],'wolf'if r['killedByWolf']else 'other'if r['ownerDead']else '',
                        r['deaths'],r['guardBreaks']])
    print('also changed on replay with no armor',stats)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('--armor-only',action='store_true')
    opts=p.parse_args()
    dest=ROOT/'stability'
    dest.mkdir(exist_ok=True)
    armored=games(('candidate',*SUITS))
    costs(armored,dest)
    if not opts.armor_only:
        runs=games(MAIN)
        paired(runs,dest)
        assess({**runs,**armored},dest)
