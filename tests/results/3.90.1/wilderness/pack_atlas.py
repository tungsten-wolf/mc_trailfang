"""Build the offline comparison and incident finder. The replay files can
be generated separately in the same directory with view.py.
"""
from argparse import ArgumentParser
from pathlib import Path
from collections import Counter
import json,base64,random
from study import HERE, META, rows

SEEDS={'9840117':'A','24072603':'B','20261230':'C','61724083':'D'}
VERSIONS=['first','fresh','limited']
PARITY=('visitor','host','walk-visitor','walk-host')
SPAR=tuple('spar-'+role for role in PARITY)
CAMPS={'posts':'posts','opener':'opener','dual':'both','reply':'reply','duel':'duel','engage':'engage'}
FIELDS=('tick ownerDead ownerHits killedByPet cleanWin wipe deaths lostBy unobserved dogHits bites '
        'both guardWolfHits escortWolfHits escortDeaths struckAgain hidAny returned').split()

def numeric(r,prefix,field):
    # The absence of an owner, enemy pack or feral option is a structural
    # zero only. The UI suppresses those metrics outside their population.
    value=r.get(prefix+'_'+field)
    if value is None:return 0
    return int(value)

def terminal(pairs,staged):
    # Limit the cause panel to the 12v12 trials in the two new worlds.
    # Each link must identify the source match and an actual loss in it.
    cases={}
    for i,(phase,mode,site,style,n,m,wild,a,b) in enumerate(pairs):
        if mode=='team'and phase!='first'and n==m==12:
            cases[phase,site,style]=i
    reviews=[]
    for phase in ('fresh','limited'):
        for index,label in enumerate(('base','candidate')):
            folder=HERE/'ends'/phase/label
            if staged and not (folder/'chances.csv.gz').is_file():continue
            def ident(r):return SEEDS[r['seed']]+r['area'][1:],r['style'],int(r['slot']),int(r['tick'])
            check={ident(r):r for r in rows(folder/'chances.csv.gz')}
            incidents=[]
            count=Counter()
            for r in rows(folder/'last-hit.csv.gz'):
                if not int(r['common']) or r['team']!='12' or r['escort']!='12':continue
                site,style,slot,tick=ident(r)
                if staged and (phase,site,style)not in cases:continue
                j=cases[phase,site,style]
                assert int(r['run'])==10 and 0<=slot<12 and 0<tick<=min(v[FIELDS.index('tick')]for v in pairs[j][-2:])
                tests=check.pop(ident(r))
                count[j]+=1
                incidents.append([j,slot,tick,r['kind'],r['why'],*(int(r[f])for f in
                    ('hp','wasWet','wet','placed','opponent','gap20','near4','rivals4','attacked20','low20')),
                    int(tests['fit']),int(tests['strict'])])
            if not incidents and staged:continue
            assert not check
            for (p,site,style),idx in cases.items():
                if p==phase:assert count[idx]==pairs[idx][-2+index][FIELDS.index('lostBy')]
            rates={r['subset']:[int(r['fatal']),int(r['samples'])]for r in rows(folder/'seconds.csv.gz')}
            key=('critical-near','critical-far')
            reviews.append([phase,index,[rates[k]for k in key],incidents])
    assert staged or len(reviews)==4
    return reviews

def build(out,staged,check):
    def collect(mode,folder,phase,expected):
        inputs=folder/'paired.csv.gz'
        if staged and not inputs.exists():return
        seen=set()
        for r in rows(inputs):
            seed,area,run,style,n=[r[k]for k in META]
            wild,m=int(r.get('feral','0')),int(r.get('escort','0'))
            active=mode in ('team','sword') or mode in CAMPS or mode in PARITY+SPAR
            assert run==('10'if active else '12')
            pattern=[phase,mode,SEEDS[seed]+area[1:],style,int(n),m,wild]
            assert tuple(pattern) not in seen
            seen.add(tuple(pattern))
            k=seed+'-'+area
            assert k in labels and n in ('6','12') and m in (0,6,12)
            assert active or mode==('rivals' if m else 'logout')
            for s in ('old','new'):
                assert all(s+'_'+key in r for key in (['tick','ownerDead','ownerHits','killedByPet'] if active
                           else ['unobserved','returned','struckAgain']))
                assert all(s+'_'+key in r for key in ['deaths','lostBy','cleanWin','wipe','bites'])
                if m:assert all(s+'_'+key in r for key in ['guardWolfHits','escortWolfHits','both','escortDeaths'])
                assert 0<int(r[s+'_tick'])<=(640 if active else 880)
                assert int(r[s+'_lostBy'])<=int(r[s+'_deaths'])<=int(n)-numeric(r,s,'unobserved')
                pattern.append([numeric(r,s,key)for key in FIELDS])
            pairs.append(pattern)
        assert len(seen)==expected,(mode,phase,len(seen),expected)
        filename='spar' if mode in SPAR else 'parity' if mode in PARITY else 'camps' if mode in CAMPS else 'teams' if mode in ('team','sword')else mode
        asset='TrailFang-3.90.1-'+filename+(''if phase=='first'else '-'+phase)+'.html'
        if check:assert (out.parent/asset).is_file(),asset
        replays[mode+'-'+phase]=asset

    labels={}
    sites={}
    for directory in (HERE/'sites',HERE/'unseen'/'sites'):
        for layout in sorted(directory.glob('*-layout.csv')):
            seed=layout.name.split('-')[0]
            for r in rows(layout):
                if r['slot']!='-2':continue
                key=seed+'-'+r['area']
                tag=SEEDS[seed]+r['area'][1:]
                assert key not in labels
                labels[key]=tag
                sites[tag]=[key,r['biome'],*[int(r[x])for x in ['x','y','z','relief','water']]]
    assert len(labels)==63
    replays={}
    pairs=[]
    collect('team',HERE/'skirmish','first',372)
    collect('sword',HERE/'intercept','first',248)
    if not staged or (out.parent/'TrailFang-3.90.1-camps.html').exists():
        for mode,suffix in CAMPS.items():
            if staged and mode=='engage':
                observed=HERE/'initiations'/'outcomes.csv.gz'
                if not observed.exists() or not any(x['mode']=='engage'for x in rows(observed)):continue
            collect(mode,HERE/('meet-'+suffix),'first',248)
    if not staged or (out.parent/'TrailFang-3.90.1-parity.html').exists():
        for mode in PARITY:
            if staged and mode.startswith('walk-') and not (HERE/'parity'/'duties.csv.gz').exists():continue
            collect(mode,HERE/('meet-'+mode),'first',124)
    if not staged or (out.parent/'TrailFang-3.90.1-spar.html').exists():
        for mode in SPAR:collect(mode,HERE/('meet-'+mode),'first',124)
    for phase in VERSIONS:
        if phase!='first':collect('team',HERE/('rematch-'+phase),phase,384)
        collect('logout',HERE/'offline'/phase,phase,620 if phase=='first'else 640)
        collect('rivals',HERE/'rivals'/phase,phase,744 if phase=='first'else 512)
    assert pairs and (staged or len(pairs)==7536)
    # Use the same deterministic draws as paired.bootstrap. The markup
    # sorts by (seed as text, area), independent of Paper's finish order.
    draws={n:base64.b64encode(bytes(random.Random(9840117).choices(range(n),k=2500*n))).decode('ascii')
             for n in (31,32)}
    document=dict(ends=terminal(pairs,staged),fields=FIELDS,files=replays,sites=sites,rows=pairs,draws=draws)
    template=(HERE/'pack-atlas.html').read_text(encoding='utf8')
    assert template.count('/*PAIRS*/')==1
    out.write_text(template.replace('/*PAIRS*/',json.dumps(document,ensure_ascii=True,
                   separators=(',',':')).replace('</','<\\/')),encoding='utf8')
    print(len(pairs),'pairs',len(set(replays.values())),'replay files',out,out.stat().st_size)

if __name__=='__main__':
    opts=ArgumentParser(description=__doc__)
    opts.add_argument('out',type=Path)
    opts.add_argument('--available',action='store_true',help='only complete tables already present')
    opts.add_argument('--check-links',action='store_true')
    o=opts.parse_args()
    build(o.out,o.available,o.check_links)
