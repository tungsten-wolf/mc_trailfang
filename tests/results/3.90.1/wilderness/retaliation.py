"""Trace the two enemy wolf deaths in the exploratory wounded-attacker screen.
Reconcile all hits on that same wolf, dated post-hit orders and actual removals.
Only selected incidents carry tracks. All outcomes remain in the full source.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
from pathlib import Path
import json,base64,gzip
from study import HERE,rows,write,digest
from view import atlas
from orders import examine

FULL=HERE/'warnings'/'fresh'/'press'
DEST=HERE/'retaliation'
EXAMPLES={'4-kite-12-10-f0-12':('s01',16,'C01'),'5-pour-12-10-f0-6':('s03',15,'D03')}
PLOTS=('tracks','lifecycle')

def capture(raw):
    info=json.loads((FULL/'source.json').read_text())
    DEST.mkdir(exist_ok=True)
    manifest={'jar':info['jar'],'original':{},'clips':{}}
    for kind in PLOTS:
        header=None
        file=DEST/('clip-'+kind+'.csv.gz')
        with write(file) as tab:
            for group,(site,slot,label)in EXAMPLES.items():
                src=raw/group
                assert (src/'jar.sha256').read_text().strip()==info['jar']
                for check in ('results','hits','cover','water'):
                    name='lab-'+check+'.csv'+(''if check=='results'else'.gz')
                    assert digest(src/name)==info['files'][group+'/'+check]
                p=src/('lab-'+kind+'.csv.gz')
                manifest['original'][group+'/'+kind]=digest(p)
                for r in rows(p):
                    if r['area']!=site:continue
                    if header is None:
                        header=list(r)
                        tab.writerow(['group',*header])
                    assert header==list(r)
                    tab.writerow([group,*r.values()])
        manifest['clips'][kind]=digest(file)
    (DEST/'clips.json').write_text(json.dumps(manifest,sort_keys=True,indent=1)+'\n',encoding='ascii')

def trial(file,group,area):
    return (e for e in rows(file)if e['group']==group and e['area']==area)

def scene(group,k,m,site,blocks):
    area,slot,label=EXAMPLES[group]
    n=m['team']
    end=m['tick']
    ordered={}
    for r in trial(FULL/'lab-cover.csv.gz',group,area):
        if int(r['source'])!=slot:continue
        t=int(r['tick'])
        assert t not in ordered
        mask=int(r['orderMask'])
        ordered[t]=dict(t=t,health=int(r['hp']),hurt=int(r['victim']),assigned=[i for i in range(n) if mask&(1<<i)])
    loss={}
    for r in trial(DEST/'clip-lifecycle.csv.gz',group,area):
        if r['event']=='DIED':loss[int(r['slot'])]=int(r['tick'])
    assert slot in loss and sum(0<=i<n for i in loss)==m['deaths']
    assert sum(i>=n for i in loss)==m['escortLoss']==m['escortDeaths']==1
    last=None
    hp=40000
    events=[]
    guards=Counter()
    direct=0
    for r in trial(FULL/'lab-hits.csv.gz',group,area):
        t,w,a,h=map(int,(r['tick'],r['victim'],r['source'],r['damage']))
        if slot not in (a,w):continue
        assert 1<=t<=loss[slot] and r['type']=='ENTITY_ATTACK'
        out=slot==a
        fellow=w if out else a
        if out:
            assert ordered[t]['health']==hp and ordered[t]['hurt']==w and 0<=w<n
            last=t
        else:
            assert 0<=a<n and last is not None and 0<=t-last<=80
            hp-=h
            guards[a]+=1
            assert 0<=hp<40000 and h==4000
        assigned=ordered[last]['assigned']
        marked=not out and fellow in assigned and t-last<26
        if marked:direct+=1
        events.append(dict(t=t,out=out,other=fellow,hp=hp/1000,loss=h/1000,
                           spent=t-last,react=last,assigned=assigned,marked=marked,
                           x=int(r['x'])/1000,z=int(r['z'])/1000,wet=int(r['wet'])))
    assert hp==0 and len(guards)>0 and sum(guards.values())==10
    assert loss[slot]==events[-1]['t'] and set(ordered)=={e['t']for e in events if e['out']}
    points=defaultdict(list)
    for r in trial(DEST/'clip-tracks.csv.gz',group,area):
        assert r['seed']==k[0] and int(r['team'])==n
        s,t=int(r['slot']),int(r['tick'])
        assert t==1 or t%4==0 and t<=end
        assert not points[s] or points[s][-1][0]<t
        hp=int(r['hp'])/1000
        if s==slot:
            expected=[e for e in events if e['t']<t]
            if t not in {e['t']for e in events}:
                assert hp==(expected[-1]['hp'] if expected else 40)
        points[s].append([t,int(r['x'])/1000,int(r['z'])/1000,hp,int(r['wet']),r['why'],int(r['y'])/1000])
    assert set(points)==set(range(-2,n+m['escort']))
    assert points[slot][-1][3]==4 and 0<loss[slot]-points[slot][-1][0]<=4
    grid=json.loads(gzip.decompress(base64.b64decode(site['grid'])))
    colors=[0 if 'AIR' in b else 1 if 'SAND' in b else 2 if 'STONE' in b else 3 if 'LOG' in b else 4 if 'LEAVES' in b else 5 for b in blocks]
    terrain=[[y,colors[i],d]for y,i,d in grid]
    logs=list(trial(FULL/'lab-water.csv.gz',group,area))
    water=[[int(r['tick']),int(r['x']),int(r['z']),r['action']]for r in logs]
    assert sum(r[-1]=='POUR'for r in water)==m['pour']
    print(label,'at',loss[slot],'guards',len(guards),'incoming',len(ordered),'selected within 26t',direct)
    return dict(label=label,slot=slot,team=n,enemy=m['escort'],style=m['style'],end=end,
                dead=loss,won=m['won'],handler=m['ownerDead'],guardDeaths=m['deaths'],attacks=events,
                history=points,issue=list(ordered.values()),count=len(guards),matched=direct,water=water,
                grid=terrain,ox=site['ox'],oz=site['oz'],biome=site['biome'],place='-'.join(k),bites=m['bites'])

def build(out,links=False):
    info=json.loads((DEST/'clips.json').read_text())
    assert info['jar']==json.loads((FULL/'source.json').read_text())['jar']
    for kind in PLOTS:assert info['clips'][kind]==digest(DEST/('clip-'+kind+'.csv.gz'))
    data,_=examine('press','fresh')
    assert len(data)==384
    losses={k for k,v in data.items()if v['escortDeaths']}
    assert losses=={(g,v[0])for g,v in EXAMPLES.items()}
    sites,blocks=atlas(HERE/'unseen'/'sites')
    clips=[]
    for g,(a,s,l)in EXAMPLES.items():
        record=data[g,a]
        k=str(record['seed']),a
        clips.append(scene(g,k,record,sites['-'.join(k)],blocks))
    doc=dict(clips=clips,sha=info['jar'],links=links,cases=len(data),pets=sum(v['escort']for v in data.values()))
    if links:assert (out.parent/'TrailFang-3.90.1-teams-fresh.html').is_file()
    if out:
        template=(HERE/'retaliation.html').read_text(encoding='utf8')
        assert template.count('/*CASES*/')==1
        body=template.replace('/*CASES*/',json.dumps(doc,separators=(',',':'),ensure_ascii=True).replace('</','<\\/'))
        out.write_text(body,encoding='utf8')
        print(out,out.stat().st_size)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('out',nargs='?',type=Path)
    p.add_argument('--capture',type=Path)
    p.add_argument('--links',action='store_true')
    opts=p.parse_args()
    if opts.capture:capture(opts.capture)
    build(opts.out,opts.links)
