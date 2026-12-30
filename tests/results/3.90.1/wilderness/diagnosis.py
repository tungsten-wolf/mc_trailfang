"""Build an offline, tick-level report. No coordinates from outside the isolated trials."""
import argparse,base64,json,gzip,math
from collections import Counter,defaultdict
from itertools import groupby
from pathlib import Path
from study import HERE, rows, digest
from windows import CATEGORIES,matrix,numbers
from support import audit,cases

def pack(obj):
    raw=json.dumps(obj,separators=(',',':')).encode()
    return base64.b64encode(gzip.compress(raw,compresslevel=5,mtime=0)).decode('ascii')

def timeline(folder):
    signals=rows(folder/'lab-windows.csv.gz')
    events=defaultdict(list)
    phases=defaultdict(Counter)
    series=defaultdict(list)
    for h in rows(folder/'lab-hits.csv.gz'):
        area,t,source,victim=h['area'],int(h['tick']),int(h['source']),int(h['victim'])
        kind=0 if victim==-1 and source>=0 else 1 if victim>=0 and source==-1 else 2 if victim==-2 and t>1 else 3
        if kind<3:events[area].append([t,kind,int(h['damage']),source if kind==0 else victim])
    for (area,t),group in groupby(signals,lambda r:(r['area'],int(r['tick']))):
        items=[numbers(v) for v in group]
        x=min(items,key=lambda v:v['d'])
        touch=[v for v in items if v['reach']]
        sword=[v for v in items if v['sword']]
        targeted=[v for v in touch if v['target']]
        if not touch:i=1 if sword else 0
        elif x['grace']:i=2
        elif not targeted:i=3
        elif all(v['wait'] for v in targeted):i=4
        else:i=5
        phases[area][CATEGORIES[i]]+=1
        assert len(series[area])==t-1
        series[area].append([i,len(touch),len(sword),sum(v['wet'] for v in items),sum(v['placed'] for v in items),
            x['d'],x['grace'],x['ownerGap'],len(items),x['rush'],x['cool']])
    output={}
    for r in rows(folder/'lab-results.csv'):
        area=r['area']
        output[area]=pack([series[area],events[area]])
        assert sum(h[1]==0 for h in events[area])==int(r['bites'])
        assert sum(h[1]==2 for h in events[area])==int(r['ownerHits'])
    return phases,output

def timing(root):
    result={}
    summary=list(rows(root/'summary.csv.gz'))
    manifest=json.loads((root/'origin.json').read_text(encoding='ascii'))
    for name,(n,coat,slow,mode) in matrix():
        path=root/name
        for f,h in manifest['groups'][name].items():assert digest(path/f)==h
        phases,frames=timeline(path)
        group={}
        for r in summary:
            if (int(r['team']),r['coat'],int(r['limited']),r['style'])!=(n,coat,slow,mode):continue
            site=r['area']
            item={key:int(value) for key,value in r.items() if key not in ('area','team','coat','style','limited')}
            assert all(item.get(key,0)==phases[site][key]for key in CATEGORIES)
            assert item['observed']==sum(phases[site].values())
            group[site]=dict(row=item,detail=frames[site])
        assert len(group)==15
        result[f'{n}-{coat}-{slow}-{mode}']=group
    return dict(jar=manifest['jar'],data=result)

def controls(root):
    data=audit(root)
    plan=dict(cases())
    group=defaultdict(Counter)
    for (name,site),row in data.items():
        sector,style,n,run,helper,gear,escort=plan[name]
        assert escort==0
        v=group[f'{n}-{style}-{helper}-{gear}']
        v.update({key:row[key]for key in 'won enemyDead held deaths helperHits helperHp ownerDead ownerHits wipe broken bites tick dogHits'.split()})
        v['count']+=1
    assert len(group)==16 and all(r['count']==31 for r in group.values())
    return group

def build(out):
    all_runs=[]
    for label in ['base','candidate']:
        values=timing(HERE/'windows'/label)
        values['controls']=controls(HERE/'support'/label)
        assert values['jar']==json.loads((HERE/'support'/label/'source.json').read_text())['jar']
        all_runs.append(values)
    sites={r['area']:r['biome']for r in rows(HERE/'sites/9840117-layout.csv')if r['slot']=='-2'}
    template=(HERE/'diagnosis.html').read_text(encoding='utf-8')
    assert template.count('/*REPORT*/')==1
    doc=json.dumps(dict(data=all_runs,sites=sites),separators=(',',':'))
    out.write_text(template.replace('/*REPORT*/',doc),encoding='utf-8')
    print(out.name,'480 timing trials, 992 equipment/response trials',out.stat().st_size,'bytes')

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('out',type=Path)
    build(p.parse_args().out)
