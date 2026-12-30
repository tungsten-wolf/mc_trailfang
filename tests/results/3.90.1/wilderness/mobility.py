"""Post-run movement sensitivity. The full, matched sample remains primary.

Movement away from the start is an outcome, not a feature assigned before
battle. Recompute totals in pairs with a successful input and over one block
of horizontal travel per player in both runs. Identify severely pinned bots.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
import json
from study import HERE,rows,write,META,digest
from skirmish import variants,inputs,tag
from support import audit,MEETINGS,IRON
from paired import endings,strata

SUITES=('skirmish','intercept','rematch-fresh','rematch-limited',*('meet-'+x for x in MEETINGS))
BUILDS=('base','candidate')
FORMS=('all','input','moved')
KEY=(*META,'escort')
READ=('ownerDead cleanWin wipe deaths lostBy both escortDeaths ownerHits ownerStill enemyStill '
      'ownerShort enemyShort').split()
LOG=('tick walk input frames air water bites chain killed').split()

def data(folder):
    meta=json.loads((folder/'origin.json').read_text())
    for variant in variants(folder):
        source=HERE/variant/folder.name
        details=json.loads((source/'source.json').read_text(encoding='ascii'))
        assert details['jar']==meta['jar']
        audit(source)
    assert meta['jar']==json.loads((HERE/'skirmish'/folder.name/'origin.json').read_text())['jar']
    records={}
    hits=defaultdict(list)
    risk={}
    for event in inputs(folder,'hits'):
        k=tag(event)
        if int(k[-1])==0:continue
        hits[k].append(event)
    for e in inputs(folder,'results'):
        k=tag(e)
        if int(k[-1])==0:continue
        assert k not in records
        row=records[k]=Counter({f:int(s)for f,s in e.items()if s.lstrip('-').isdigit()})
        row['area']=e['area']
        row['cleanWin']=int(row['enemyDead'] and not row['environmentKills'])
        row['wipe']=int(row['deaths']==row['team'])
        row['both']=int(min(row['guardWolfHits'],row['escortWolfHits'])>0)
        row['lethal']=endings(row,[h for h in hits[k]if int(h['victim'])<row['team']])
        assert len(row['lethal'])==row['deaths']
        for role,i in (('owner',-2),('enemy',-1)):
            moving=row[role+'Input']
            walk=row[role+'Walk']
            row[role+'Still']=int(moving==0)
            row[role+'Short']=int(not moving or walk<=1000)
            if not row[role+'Short']:continue
            times=[int(h['tick'])for h in hits[k]if int(h['victim'])==i and int(h['source'])>=0]
            n=best=0
            prev=-99
            for tick in times:
                n=n+1 if 0<tick-prev<=11 else 1
                best=max(best,n)
                prev=tick
            risk[k,i]=Counter(tick=row['tick'],walk=walk,input=moving,bites=len(times),
                               chain=best,killed=row[role+'Dead'])
        row['input']=int(not (row['ownerStill'] or row['enemyStill']))
        row['moved']=int(not (row['ownerShort'] or row['enemyShort']))
    if risk:
        assert digest(folder/'tracks.csv.gz')==meta['tracks']
        for r in rows(folder/'tracks.csv.gz'):
            if r['slot']not in ('-1','-2') or int(r['tick'])<=1:continue
            key=tag(r),int(r['slot'])
            if key not in risk:continue
            q=risk[key]
            q['frames']+=1
            q['air']+=not int(r['ground'])and not int(r['wet'])
            q['water']+=int(r['wet'])
    assert len(records)==(124 if folder.parent.name in {'meet-'+x for x in IRON}else
                          384 if folder.parent.name.startswith('rematch-')else 248)
    return records,risk

def report(name):
    dest=HERE/'movement'
    dest.mkdir(exist_ok=True)
    ab={}
    with write(dest/(name+'-short.csv.gz'))as out:
        out.writerow([*KEY,'build','slot',*LOG])
        for label in BUILDS:
            ab[label],short=data(HERE/name/label)
            for (k,slot),r in sorted(short.items()):out.writerow([*k,label,slot,*(r[f]for f in LOG)])
    left,right=[ab[side]for side in BUILDS]
    assert left.keys()==right.keys()
    groups=defaultdict(list)
    for k,a in left.items():
        b=right[k]
        limit=min(a['tick'],b['tick'])
        for row in a,b:row['lostBy']=sum(t<=limit for t in row['lethal'])
        for form in FORMS:
            if form!='all' and not(a[form] and b[form]):continue
            for subset in ('all',k[4]+'v'+k[5]):groups[form,subset].append((a,b))
    with write(dest/(name+'.csv.gz'))as out:
        out.writerow(['filter','size','pairs',*[b+'_'+f for b in BUILDS for f in READ]])
        for (form,subset),pairs in sorted(groups.items()):
            cols=[sum(item[j][f]for item in pairs)for j in (0,1)for f in READ]
            out.writerow([form,subset,len(pairs),*cols])
            if subset=='all' and form!='input':
                print(name,form,len(pairs),*(f+':'+str(cols[i])+'>'+str(cols[i+len(READ)])for i,f in enumerate(READ)
                    if f in ('ownerDead','cleanWin','deaths','lostBy','both','ownerStill','enemyStill')))

ACTIVE=('skirmish','intercept','rematch-fresh','rematch-limited')
COMPARE=('ownerDead killedByPet hitsPet ownerHits cleanWin deaths lostBy later wipe both escortDeaths '
         'bites guardWolfHits escortWolfHits').split()

def pool():
    """Same world weights as the test matrix. All conditions at one site stay
    together. The resampling describes spread over places in these four maps.
    """
    dest=HERE/'movement'
    groups=defaultdict(list)
    ids=set()
    for name in ACTIVE:
        expected={}
        for row in rows(dest/(name+'.csv.gz')):
            if row['size']=='all':expected[row['filter']]=row
        assert expected['moved']['pairs']==expected['all']['pairs']
        subset=[]
        for r in rows(HERE/name/'paired.csv.gz'):
            if not int(r['escort']):continue
            k=(name,*tag(r))
            assert k not in ids
            ids.add(k)
            def state(prefix):
                state={f:int(r[prefix+'_'+f])for f in COMPARE if f!='later'}
                state['later']=state['deaths']-state['lostBy']
                assert state['later']>=0
                return state
            pair=((r['seed'],r['area']),state('old'),state('new'))
            for part in ('all',name,r['team']+'v'+r['escort'],'guard'+r['team']):
                groups[part].append(pair)
            if name!='intercept':groups['playerOnly'].append(pair)
            subset.append(pair)
        for pos,side in enumerate(BUILDS,1):
            for f in set(COMPARE).intersection(READ):
                assert sum(line[pos][f]for line in subset)==int(expected['all'][side+'_'+f])
    assert len(ids)==1264
    with write(dest/'pooled.csv.gz')as out:
        out.writerow('subset pairs sites metric base candidate up down delta lo hi'.split())
        for part,ls in sorted(groups.items()):
            for row in strata(ls,COMPARE):
                out.writerow([part,*row])
                if part=='all' or (part in ('12v12','guard12','guard6') and row[2] in ('lostBy','deaths')):
                    print(part,*row)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('suite',nargs='*')
    p.add_argument('--pool',action='store_true',help='only summarize the four completed active suites')
    a=p.parse_args()
    if a.pool:
        if a.suite:p.error('do not combine --pool with individual suites')
        pool()
    else:
        for name in a.suite or SUITES:
            if name not in SUITES:p.error(name)
            report(name)
        if not a.suite:pool()
