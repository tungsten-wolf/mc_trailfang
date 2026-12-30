"""Check detours and the response to a weaker foe without relaxing attack permissions."""
from argparse import ArgumentParser
from collections import defaultdict, Counter
from pathlib import Path
from types import SimpleNamespace
import json, math

from study import HERE,META,rows,write
from absent import audit,freeze,rivals,offline,tag
from paired import bootstrap

# Sharing the real server's recordings excludes any need to simulate motion
# or infer what an enemy hidden behind a block would have looked like.
METRICS=('cleanWin deaths lostBy wipe unobserved bites bitesAfter struckAgain noBite returned '
         'guardWolfHits escortWolfHits dogFall lava drown ports tick tracking '
         'postFrames cliff rescue seeking hold tight joined hitAfter retargeted near close lowest stuck').split()
TOP=HERE/'routes'

def plan(mode,kind):
    items=rivals.matrix if kind=='rivals'else offline.matrix
    if mode=='shelf':
        return {k for k,c in items('first')if c[1]=='switch'}
    raise ValueError(mode)

def marks(folder,matches,chosen,start=260):
    state=defaultdict(lambda:defaultdict(list))
    for r in rows(folder/'tracks.csv.gz'):
        k=tag(r)
        if k not in chosen or int(r['slot'])>=matches[k]['team']:continue
        t=int(r['tick'])
        if t<start:continue
        state[k][t].append((int(r['slot']),*(int(r[f])for f in ('x','y','z','hp','target')),r['why']))
    by={}
    for k in chosen:
        v=matches[k]
        scores=by[k]=Counter(v)
        scores['hitAfter']=int(v['bitesAfter']>0)
        for t,actors in state[k].items():
            target=next(a for a in actors if a[0]==-1)
            total,ready,hidden,nearCount,inReach=0,0,0,0,0
            for w in actors:
                if w[0]<0:continue
                gap=math.dist(w[1:4],target[1:4])/1000
                if t==260:
                    if gap<=32:scores['near']=1
                    if gap<=6:scores['close']=1
                if gap<=32 and w[4]>=22000:
                    ready+=1
                    if w[6].startswith('HIDING'):hidden+=1
                    if gap<=12:nearCount+=1
                if gap<=1.90:inReach+=1
                if w[5]!=-1:continue
                scores['retargeted']=1 # actual tracking, LOS is not inferred
                total+=1
                scores['postFrames']+=1
                scores['tight']+=gap<=1.90
                if gap<=6:scores['seeking']+=1
                if w[6]=='BANK_HOLD' and w[2]-target[2]>3350:
                    scores['cliff']+=1
                    scores['hold']=1
                if w[6]=='BANK_RESCUE':scores['rescue']+=1
                scores['lowest']=min(gap,scores.get('lowest',65.0))
            if t<370:
                for field,count in (('fit',ready),('hiddenFit',hidden),('under12',nearCount),
                                    ('focusPeak',total),('reachPeak',inReach)):
                    scores[field]=max(scores[field],count)
            if total>=3:scores['joined']=1
        scores['lowest']=round(scores.get('lowest',-1),3)
    return by

def report(mode,kind,extra=True):
    trial=TOP/mode/kind/'first'
    dest=trial if extra else TOP/'control'/kind
    dest.mkdir(parents=True,exist_ok=True)
    variants=[(HERE/kind/'first'/label,None)for label in ('base','candidate')]
    names=plan(mode,kind)
    if extra:variants.append((trial/mode,names))
    matrices=[]
    for folder,keep in variants:
        matches=audit(folder,'first',keep)
        if keep is not None:
            hashes={tag:d for d,tag in (l.split()for l in (HERE/'routes.sha256').read_text().splitlines())}
            assert json.loads((folder/'origin.json').read_text())['jar']==hashes[mode]
        keys={k for k,r in matches.items() if k[3]=='switch'}
        assert len(keys)==(248 if kind=='rivals' else 124)
        matrices.append(marks(folder,matches,keys))
    assert all(m.keys()==matrices[0].keys() for m in matrices)
    labels=['base','candidate']+([mode] if extra else [])
    groups=defaultdict(list)
    with write(dest/'detours.csv.gz')as out:
        out.writerow([*META,'feral','escort',*[s+'_'+f for s in labels for f in METRICS]])
        for k in sorted(matrices[0]):
            data=[m[k]for m in matrices]
            common=min(r['tick']for r in data[-2:])
            for i,r in enumerate(data):
                until=common if i>=len(data)-2 else min(r['tick'],data[1]['tick'])
                r['lostBy']=sum(x<=until for x in r['lethal'])
            for name in ('all',k[5],k[5]+'-'+k[4]):groups[name].append(data[-2:])
            out.writerow([*k[:6],k[6]if len(k)>6 else 0,*(r[f]for r in data for f in METRICS)])
    with write(dest/'intervals.csv.gz')as out:
        out.writerow(['feral','pairs','field',*labels[-2:],'up','down','mean','lo','hi'])
        for name,pairs in sorted(groups.items()):
            for f,delta,lo,hi in bootstrap(pairs,'cleanWin deaths lostBy wipe dogFall bitesAfter hold cliff hitAfter'.split()):
                x,y=[sum(p[i][f]for p in pairs)for i in (0,1)]
                up=sum(a[f]<b[f]for a,b in pairs)
                down=sum(a[f]>b[f]for a,b in pairs)
                out.writerow([name,len(pairs),f,x,y,up,down,delta,lo,hi])
                if name in ('0','1','all'):print(name,len(pairs),f,x,y,up,down,lo,hi)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--mode',choices=['shelf'],default='shelf')
    p.add_argument('--kind',choices=['rivals','offline'],default='rivals')
    p.add_argument('--reference',action='store_true')
    for name in ('worlds','jar','raw'):p.add_argument('--'+name,type=Path)
    a=p.parse_args()
    if a.raw:
        assert a.worlds and a.jar and not a.reference
        freeze(TOP/a.mode/a.kind/'first','first',SimpleNamespace(label=a.mode,
          raw=a.raw,worlds=a.worlds,jar=a.jar),plan(a.mode,a.kind))
    report(a.mode,a.kind,not a.reference)
