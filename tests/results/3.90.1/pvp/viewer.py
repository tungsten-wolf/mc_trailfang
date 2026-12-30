"""Build a portable before/after viewer with one physical trajectory per scenario."""
import argparse, base64, gzip, json
from pathlib import Path
from collections import defaultdict
from audit import audit, key, compare
from freeze import HERE, read, RUNNER

def blob(value):
    return base64.b64encode(gzip.compress(json.dumps(value,ensure_ascii=True,
        separators=(',',':')).encode(),compresslevel=5,mtime=0)).decode()

def load(folder,runner):
    meta=json.loads((folder/'origin.json').read_text())
    data=audit(folder,runner)
    code={}
    traces={k:{'p':[[]for _ in range(r['team']+2)],'h':[]} for k,r in data.items() if k[2]==meta['offset']}
    for r in read(folder/'samples.csv.gz'):
        trace=traces[key(r)]
        why=code.setdefault(r['why'],len(code))
        trace['p'][int(r['slot'])+2].append([int(r['tick']),*(None if not r[s] else int(r[s])
             for s in 'x y z hp wet wait srcX srcZ'.split()),why])
    for r in read(folder/'events.csv.gz'):
        trace=traces.get(key(r))
        if trace is None:continue
        if r['type']=='HIT':
            trace['h'].append([int(r['tick']),int(r['victim'])+2,int(r['attacker'])+2,
                    r['kind'],float(r['damage'])])
        else:trace['h'].append([int(r['tick']),-2,-2,r['type'],0])
    groups=defaultdict(list)
    for k,r in data.items():
        groups[k[:2]].append((k,r))
    scores={}
    for q,group in sorted(groups.items()):
        first,r=min(group)
        assert first in traces
        water=r['water']
        tags='terrain style policy gear' if water else 'course plan width bootsMode'
        info=[r[t]for t in tags.split()]
        scene=q[1]
        score=[]
        for k,v in sorted(group):
            outcome='OWNER' if v['ownerKill'] else 'FOE' if v['foeKill'] else 'PACK' if v['wipe'] else 'LIMIT'
            score.append(dict(r=k[2],o=outcome,
                 **{s:v[s]for s in ('deaths wipe ownerKill cleanWin ownerAfter bitesAll afterDeath endOwner endFoe '
                    'loss biteLoss ports').split()},
                 **({s:v[s]for s in ('stalledWet wet inFight splashHits distinct pours pickups fled reengage '
                    'afterSwap t hidden maxHidden neutralHit sweep').split()} if water else
                    {s:v[s]for s in ('paid hurtPets multiple playerHeat foeCross firstReturn homeAtReturn').split()})))
        assert len(score)==meta['count']
        trace=traces[first]
        trace['h'].sort(key=lambda v:v[0])
        assert any(trace['p'])
        scores[scene]=dict(w=water,b=q[0],n=r['team'],d=r['duty'],tags=info,a=score,t=blob(trace))
    return dict(sha=meta['jar'],why=list(code),scores=scores),data

def build(args):
    root=HERE
    sets=[]
    for tag in ['base','candidate']:
        current,body=load(root/tag,args.runner)
        if tag=='base':old=body
        else:compare(old,body)
        for case in current['scores'].values():case['fresh']=False
        if not args.skip_fresh:
            extra,new=load(root/'fresh'/tag,args.runner)
            if tag=='base':first=new
            else:compare(first,new)
            assert extra['sha']==current['sha']
            current['freshWhy']=extra['why']
            for k,v in extra['scores'].items():
                v['fresh']=True
                current['scores']['test_'+k]=v
        sets.append(current)
    assert sets[0]['scores'].keys()==sets[1]['scores'].keys()
    template=(HERE/'replay.html').read_text(encoding='utf-8')
    assert template.count('/*SETS*/')==1
    args.out.write_text(template.replace('/*SETS*/',json.dumps(sets,ensure_ascii=True,separators=(',',':'))),encoding='utf8')
    total=sum(len(s['a'])for k in sets for s in k['scores'].values())
    print(args.out,len(sets[0]['scores']),'matched scenes',total,'rounds',args.out.stat().st_size,'bytes')

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('out',type=Path)
    p.add_argument('--runner',type=Path,default=RUNNER)
    p.add_argument('--skip-fresh',action='store_true')
    build(p.parse_args())
