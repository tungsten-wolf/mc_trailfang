"""Generate the stationary D09 example directly from the archived Paper tables.
The chart displays measured horizontal distance and altitude. No physics replay.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
from pathlib import Path
from math import hypot
import json,base64,gzip
from study import HERE,rows,digest
from absent import tag,verify_escorts
from paired import endings
from guard_paths import REF,STEPS,place,signature

CASE=('61724083','s09','12','dry','12','0','12')
NAMES={'base':'3.90.0','candidate':'3.90.1','repeat':'3.90.1 반복',
       'shelf':'내리막 우회','replace':'검에 맞은 직후 교대','reform':'오래 못 물 때 재진입',
       'reserve':'두 조건과 체력 완화','relay':'동료 쪽 이탈 끔','single':'교대 배치 끔',
       'answer':'호위의 제한 반격 끔','account':'적 호위 비용 끔','keep':'플레이어 물기 우선 끔',
       'consume':'반격 1회 제한 끔','bank':'물가 턱 이동 끔'}

def load(label):
    root=place('ledge','fresh',label)
    info=json.loads((root/'origin.json').read_text())
    assert info['jar']==signature(label,'fresh')
    assert info['suite']=='fresh' and info['tps']==20
    def read(key):
        path=root/(key+'.csv.gz')
        assert digest(path)==info['tables'][key]
        return [r for r in rows(path)if r['area']=='s09'and tag(r)==CASE]
    r,=read('results')
    v={k:int(x)if x.lstrip('-').isdigit()else x for k,x in r.items()}
    events=read('hits')
    assert v['logout'] and v['absenceChecks']==v['tick'] and not v['invalid'] and not v['afterOwner']
    assert v['guardOnGuard']==v['escortOnEscort']==v['friendly']==v['pour']==0
    frames=defaultdict(dict)
    observed={}
    for f in read('tracks'):
        s,t=int(f['slot']),int(f['tick'])
        assert -1<=s<24 and s not in frames[t] and (t==1 or t%4==0)
        if s>=0:observed[s]=f
        frames[t][s]=[*(int(f[x]) for x in ('x','y','z','hp','wet','target')),f['why']]
    length=v['tick']
    assert sorted(frames)==[1,*range(4,max(frames)+1,4)] and 0<=length-max(frames)<=4
    assert set(frames[1])==set(range(-1,24))
    assert int(r['friendly'])==0
    verify_escorts(CASE,v,events,Counter())
    fatal=endings(v,[e for e in events if 0<=int(e['victim'])<12],observed)
    assert not v['unobserved']
    hits=[]
    bites=[]
    for e in events:
        t,src,dst,d=[int(e[f])for f in ('tick','source','victim','damage')]
        assert 1<=t<=length
        hits.append([t,src,dst,d,e['type']])
        if dst==-1 and 0<=src<12:bites.append(t)
    assert len(bites)==v['bites'] and bites==sorted(bites)
    terminal={v:t for t,s,v,d,kind in hits if 0<=v<12}
    fallen={}
    # Identify a victim only if the terminal hit is unique or every
    # possible victim of that same tick died in the event census.
    for tick,count in Counter(fatal).items():
        candidates=[i for i,t in terminal.items() if t==tick and
                    sum(d+1 for _,_,j,d,_ in hits if i==j)>=40000]
        if len(candidates)==count:fallen.update({i:tick for i in candidates})
    if 'lifecycle'in info['tables']:
        for e in read('lifecycle'):
            if e['event']=='DIED'and int(e['slot'])<12:
                idx=int(e['slot'])
                assert terminal[idx]in fatal and abs(terminal[idx]-int(e['tick']))<=1
                fallen[idx]=terminal[idx]
    assert Counter(fallen.values())==Counter(fatal),(label,fallen,fatal)
    gap=max(((b-a,a,b)for a,b in zip(bites,bites[1:]+[length])),default=(0,0,0))
    positions=[]
    cliff=0
    for t,actors in sorted(frames.items()):
        ox,oy,oz,hp,*_=actors[-1]
        agents=[]
        for i in range(24):
            if i not in actors:
                agents.append(None)
                continue
            x,y,z,life,wet,target,reason=actors[i]
            agents.append([round(hypot(x-ox,z-oz)),y-oy,life,reason,wet,target])
            cliff+=i<12 and reason=='BANK_HOLD' and target==-1 and y-oy>3350
        positions.append([t,oy,hp,agents])
    return dict(name=NAMES[label],id=label,sha=info['jar'],end=length,hits=hits,bites=bites,
                deaths=v['deaths'],escorts=v['escortDeaths'],fatal=fatal,fallen=fallen,gap=gap,cliff=cliff,enemy=v['enemyHp'],
                against=v['escortWolfHits'],returned=v['guardWolfHits'],outcome=v['outcome'],frames=positions)

def build(out,labels):
    assert len(labels)==len(set(labels))>=2 and set(REF)<=set(labels)
    trials=[load(label)for label in labels]
    origin=next(r for r in rows(HERE/'unseen/sites/61724083-layout.csv')if r['area']=='s09' and r['slot']=='-2')
    data=dict(trials=trials,site=[origin[k]for k in ('biome','x','y','z','relief')])
    blob=json.dumps(data,ensure_ascii=True,separators=(',',':')).encode('ascii')
    text=(HERE/'slope.html').read_text(encoding='utf8')
    assert text.count('/*DATA*/')==1
    out.write_text(text.replace('/*DATA*/',base64.b64encode(gzip.compress(blob,compresslevel=7,mtime=0)).decode('ascii')),encoding='utf8')
    for d in trials:print(d['id'],d['end'],d['cliff'],d['deaths'],d['enemy'],len(d['bites']),d['gap'])
    print(out,out.stat().st_size)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('out',type=Path)
    p.add_argument('--labels',choices=(*REF,*STEPS),nargs='+')
    a=p.parse_args()
    build(a.out,a.labels if a.labels else [s for s in (*REF,*STEPS)if (place('ledge','fresh',s)/'origin.json').exists()])
