"""Make a local index and recompute the non-overlapping headline samples.

Read only the actual two builds. Exclude exploratory JARs, solo opponents
and any repetition of the same archived trial under a different question.
"""
from argparse import ArgumentParser
from collections import defaultdict
from hashlib import sha256
from pathlib import Path
import json,sys
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE/'wilderness'))
from paired import strata
from study import rows,write,digest

W=HERE/'wilderness'
PREFIX='TrailFang-3.90.1-'
ACTIVE=('skirmish','intercept','rematch-fresh','rematch-limited')
ABSENT=('rivals/first','rivals/fresh','rivals/limited')
COMMON='cleanWin deaths lostBy later wipe bites both guardWolfHits escortWolfHits escortDeaths'.split()
WATCH='unobserved dogHits hidAny struckAgain blocked'.split()
HOME='ownerDead killedByPet hitsPet ownerHits'.split()
LAYERS=('active','logout','guard','feral')
SIZES=('all','6v6','6v12','12v6','12v12')
ASSETS=('atlas','parity','teams','teams-fresh','teams-limited','rivals','rivals-fresh','rivals-limited',
        'logout','logout-fresh','logout-limited','retaliation','exchanges','contact','d09',
        'wilderness','wilderness-limited','wilderness-unseen','pvp','camps','diagnosis','bastion','spar','armor')

def sources():
    hashes={}
    for label,ver in [('base','3.90.0'),('candidate','3.90.1')]:
        f=HERE.parents[2]/'releases'/('TrailFang-'+ver+'.jar')
        if not f.exists():f=Path('releases')/f.name
        expected=f.with_suffix('.jar.sha256').read_text().split()[0].lower()
        assert digest(f)==expected
        hashes[label]=expected
    groups=defaultdict(list)
    seen=set()
    for suite in ACTIVE+ABSENT:
        live=suite in ACTIVE
        folder=W/suite
        for label,jar in hashes.items():
            assert json.loads((folder/label/'origin.json').read_text())['jar']==jar
        read=COMMON+(HOME if live else WATCH)
        for r in rows(folder/'paired.csv.gz'):
            n=int(r['team'])
            m=int(r['escort'])
            if not m:
                assert suite=='skirmish'
                continue
            assert n in (6,12) and m in (6,12)
            site=(r['seed'],r['area'])
            ident=(suite,*site,r['style'],r['run'],n,m,r.get('feral'))
            assert ident not in seen
            seen.add(ident)
            def get(prefix):
                a={col:int(r[prefix+'_'+col])for col in read if col!='later'}
                assert a['lostBy']<=a['deaths']<=n-a.get('unobserved',0)
                assert a['escortDeaths']<=m
                assert bool(a['both'])==bool(a['guardWolfHits']and a['escortWolfHits'])
                a['later']=a['deaths']-a['lostBy']
                return a
            pair=(site,get('old'),get('new'))
            for role in (['active']if live else ['logout','feral' if int(r['feral'])else'guard']):
                for size in ['all',str(n)+'v'+str(m)]:
                    groups[role,size].append(pair)
    assert len(seen)==3032
    return hashes,groups

def compare(groups):
    report=defaultdict(dict)
    for role in LAYERS:
        for size in SIZES:
            g=groups[role,size]
            assert len(g)==dict(active=1264,logout=1768,guard=884,feral=884)[role]//(1 if size=='all' else 4)
            assert len({s for s,a,b in g})==63
            entry=report[role][size]=dict(n=len(g))
            for n,sites,metric,a,b,more,less,mean,lo,hi in strata(g,COMMON+(HOME if role=='active' else WATCH)):
                entry[metric]=dict(a=a,b=b,up=more,down=less,delta=mean,lo=lo,hi=hi)
    for path,live in [('movement/pooled.csv.gz',True),('escorts/post-version.csv.gz',False)]:
        for r in rows(W/path):
            role='active' if live else 'logout'
            size=r['subset']
            if not live and size in ('guard','feral'):role,size=size,'all'
            if size not in SIZES:continue
            state=report[role][size]
            assert state['n']==int(r['pairs']) and int(r['sites'])==63
            f=r['metric'if live else 'field']
            z=state[f]
            for k,col in [('a','base'),('b','candidate'),('up','up'),('down','down'),('delta','delta'),('lo','lo'),('hi','hi')]:
                assert z[k]==float(r[col]),(role,size,f,k,z[k],r[col])
    return report

def iron():
    ref=defaultdict(dict)
    for r in rows(W/'parity/balance.csv.gz'):
        if (r['n'],r['m'])==('12','6'):
            ref[r['leftOpens']][r['metric']]=[int(r['base']),int(r['candidate'])]
    g=list(rows(W/'parity/verdicts.csv.gz'))
    assert len(g)==496 and min(int(r['cut'])for r in g)==80
    for j,v in enumerate(('base','candidate')):
        for order in ('first','second','all'):
            sample=[r for r in g if r['build']==v and r['m']!=r['n']and
                    (order=='all'or (r['leftSide']==r['first'])==(order=='first'))]
            assert len(sample)==(124 if order=='all'else 62)
            for metric,value in ref[order].items():
                assert sum(int(r[metric])for r in sample)==value[j]
    return ref

def guard_cases(partial):
    # Explicit condition selection matters. All samples below have two guard
    # packs, with a scripted exchange in duel and engage only.
    src=list(rows(W/'initiations/outcomes.csv.gz'))
    report={}
    for mode in ('posts','both','duel','engage'):
        if partial and not any(r['mode']==mode for r in src):continue
        versions={}
        for v in ('base','candidate'):
            sample=[r for r in src if r['mode']==mode and r['version']==v]
            assert len(sample)==248
            versions[v]={k:sum(int(r[k])for r in sample)for k in ('ownerDead','aimed','both','cleanWin','struck')}
            assert versions[v]['aimed']==sum(int(r['firstAim'])>0 for r in sample)
        report[mode]={k:[versions[v][k]for v in ('base','candidate')]for k in versions['base']}
    for v in ('base','candidate'):
        sample=list(rows(W/'camp-duel'/v/'lab-hits.csv.gz'))
        def distinct(a,b):
            return {int(r['damage'])for r in sample if int(r['victim'])==b and
                    (int(r['source'])>=0 if a==0 else int(r['source'])==a and r['tick']=='1')}
        assert distinct(-1,-2)=={4480}and distinct(-2,-1)=={1488}
        assert distinct(0,-2)=={1920}and distinct(0,-1)=={928}
    return report

def arena():
    groups={}
    for r in rows(HERE/'pvp/summaries.csv.gz'):
        if r['series']=='g'and r['level']=='all' and r['metric']in ('ownerKill','deaths','cleanWin','stalledWet'):
            assert r['duty']=='GUARD'
            groups.setdefault(r['team'],{})[r['metric']]=[int(r['base']),int(r['candidate'])]
    assert set(groups)==set('0 1 3 6 12'.split())
    return groups

def render(out,partial):
    jars,groups=sources()
    data=dict(stats=compare(groups),iron=iron(),arena=arena(),hashes=jars,guards=guard_cases(partial))
    data['links']={s:PREFIX+s+'.html'for s in ASSETS if (out.parent/(PREFIX+s+'.html')).is_file()}
    assert partial or len(data['links'])==len(ASSETS),(set(ASSETS)-data['links'].keys())
    raw=(HERE/'review.html').read_text(encoding='utf8')
    assert raw.count('__DATA__')==1
    out.write_text(raw.replace('__DATA__',json.dumps(data,separators=(',',':'))),encoding='utf8',newline='\n')
    print(out,len(data['links']),'replays',len(groups),'panels',sha256(out.read_bytes()).hexdigest()[:12])

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('output',type=Path)
    p.add_argument('--available',action='store_true',help='development preview with existing local links')
    a=p.parse_args()
    render(a.output.resolve(),a.available)
