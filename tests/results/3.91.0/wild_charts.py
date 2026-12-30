"""Add natural terrain to the same offline track reader as the fixed courses."""
from __future__ import annotations
from collections import defaultdict
import json
import gzip
import natural
import revisit
import motion
import elevation
from verify import BEFORE, AFTER, paired, arrive

BIOMES={
    'badlands':'악지','bamboo_jungle':'대나무 정글','beach':'해변','birch_forest':'자작나무 숲',
    'dark_forest':'어두운 숲','dappled_forest':'Dappled Forest','forest':'숲','frozen_ocean':'얼어붙은 바다',
    'jungle':'정글','meadow':'초원','old_growth_birch_forest':'키 큰 자작나무 숲',
    'old_growth_pine_taiga':'키 큰 소나무 타이가','old_growth_spruce_taiga':'키 큰 가문비나무 타이가',
    'plains':'평원','river':'강','savanna':'사바나','snowy_plains':'눈 덮인 평원',
    'snowy_taiga':'눈 덮인 타이가','sparse_jungle':'듬성듬성한 정글','stony_shore':'돌 해안',
    'sunflower_plains':'해바라기 평원','swamp':'늪','taiga':'타이가','windswept_gravelly_hills':'자갈 언덕',
    'windswept_hills':'바람 부는 언덕','windswept_savanna':'바람 부는 사바나',
}
MODES=dict(bank='야생 물가',ridge='야생 절벽')
RETEST=dict(swamp='늪지 재시험',pocket='초원 턱 재시험',ledge='언덕 재시험',stroll='물가 960틱')


def track(r):
    points=[]
    for row,state in zip(r['line'],r['motion'],strict=True):
        t,x,y,z,ox,oy,oz,w,g,ports,hurt,fall,hp,drop=row
        flags=w+g*2
        leg=None
        if state:
            follow,rest,path,leg=state
            flags+=path*4+follow*8+rest*512
        points.append([x,y,z,0,0,0,flags,ports,fall,leg,hp,drop])
    return points


def stats(r,water):
    names='exit goal wetTicks again port lowest endGap fall dry dead firstFall still hopTick'.split()
    values={k:r[{'wetTicks':'wet','lowest':'low'}.get(k,k)]for k in names}
    values.update(wetStart=int(water),over=0,endWet=r['endWet'],drop=r['drop'])
    if "dips" in r:
        values["dips"] = r["dips"]
    values.update(elevation.station(r))
    segment=motion.longest(r)
    if segment:values['segment']=segment
    return values


def audit(tables):
    p=paired(*tables)
    for row,side in zip(tables,p['goals'],strict=True):
        side['lost']=side['fall']
        for field in ('near1','near2'):
            side[field]=sum(arrive(r) and bool(r[field]) for r in row.values())
    return p


def add(root,compact,maps,cases,sums,seeds=natural.SEEDS):
    def samples():
        for seed in seeds:
            yield root,seed,natural.routes(root,seed),natural.both(root,[seed],keep=True)
    _append(samples(),compact,maps,cases,sums,MODES,natural.SPAN)


def repeats(compact,maps,cases,sums,root=revisit.ROOT):
    for key,title in RETEST.items():
        plan=revisit.PLANS[key]
        path=root/key
        a,aa=revisit.inspect(path,plan,BEFORE)
        b,bb=revisit.inspect(path,plan,AFTER)
        assert aa==bb and a.keys()==b.keys()
        data={(plan.seed,*k):(a[k],b[k]) for k in a}
        _append([(path,plan.seed,revisit.layout(path,plan),data)],
                compact,maps,cases,sums,{key:title},plan.span,key)


def _append(samples,compact,maps,cases,sums,labels,span,retest=None):
    games={kind:[{},{}]for kind in labels}
    headings=defaultdict(dict)
    rates=set()
    for root,seed,layout,data in samples:
        for i,v in enumerate((BEFORE,AFTER)):
            motion.attach(root,seed,v,{k[1:]:row[i] for k,row in data.items()})
        folder=root/BEFORE/str(seed)
        rates.add(json.loads((folder/'source.json').read_text(encoding='ascii'))['rate'])
        surfaces=defaultdict(list)
        for tag,x,y,z,kind in natural.records(gzip.decompress((folder/'map.csv.gz').read_bytes()),'map'):
            x,y,z=int(x)*1000,int(y)*1000,int(z)*1000
            surfaces[tag].append([kind,x,x+1000,y-1000,y,z,z+1000])
        for name,route in layout.items():
            mode,biome,drop,depth=route['meta']
            h='water' if mode=='bank' else 'land'
            area=name.split('_')[0]
            s=f'{seed}_{area}'
            title=BIOMES.get(biome,biome)+' · '+str(natural.SEEDS.index(seed)+1)+'-'+area[1:]
            if retest:
                mode=retest
                if revisit.PLANS[mode].site[0]!='*':
                    title=BIOMES.get(biome,biome)+' · '+str(int(area[1:]))+'회차'
            headings[mode][s]=title
            g=f'{mode}-{s}'
            assert g not in maps
            maps[g]=surfaces[name]
            for idx,n in enumerate(natural.SIZES):
                rows=[data[seed,name,n,i]for i in range(n)]
                traces=[]
                for side in (0,1):
                    traces.append([route['pilot'],*[track(row[side])for row in rows]])
                summary=[]
                for i,row in enumerate(rows):
                    pair=[stats(row[side],h=='water')for side in (0,1)]
                    for side in (0,1):games[mode][side][s,idx,i]=pair[side]
                    summary.append(pair)
                cases.append(dict(m=mode,s=s,r=idx,n=n,h=h,t=title,g=g,same=True,stats=summary,
                                  seed=seed,area=area,biome=biome,cliff=drop,depth=depth,arrive=route['tick'],
                                  tr=compact(traces)))
        print('natural map',seed,len(layout),'routes',flush=True)
        del data
    assert len(rates)==1
    for mode,title in labels.items():
        detail={}
        for s,t in headings[mode].items():
            subset=[{k:r for k,r in a.items()if k[0]==s}for a in games[mode]]
            detail[s]=dict(title=t,**audit(subset))
        count=len(detail)*len(natural.SIZES)
        frames=len(games[mode][0])*2*span
        sums[mode]=dict(title=title,repeat=bool(retest),span=span,count=count,aligned=count,frames=frames,rate=next(iter(rates)),
                        detail=detail,**audit(games[mode]))
