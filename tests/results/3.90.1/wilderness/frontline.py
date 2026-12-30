"""Did all the guards give up contact, or was the front always understaffed?

For the same pair, only compare full four-tick samples strictly before either ending.
These are positional observations. A close wolf may have no line of sight,
may be on cooldown, or may be responding to a more urgent threat.
"""
from argparse import ArgumentParser
from collections import defaultdict,Counter
from bisect import bisect_right
import json
from study import HERE, META, rows, write, digest
from absent import tag
from guard_paths import REF,STEPS,place,signature
from paired import bootstrap

FEATURES=('frames samples targeting near reach blade high dryHigh tall hold swapping withdrawn multiple closeSwap '
          'weakSwap fitSwap ready spare allOut noNear alone pair four swapAll swapNear lateSwap '
          'slowFoe noContact healthyGap windowLost over50 lastStand partialFallback noBite80 '
          'lowAttack firstContact nearDamage liveDamage blows cuts enemyBites earlyBites midBites lateBites earlyFrames midFrames lateFrames relief').split()

def files(a,name):
    root=place('ledge',a.suite,name)
    info=json.loads((root/'origin.json').read_text())
    assert info['jar']==signature(name,a.suite)
    for f in ('results','hits','tracks'):
        assert digest(root/(f+'.csv.gz'))==info['tables'][f]
    return root

def roster(path):
    def guard(r):return r['feral']=='0' and r['team']=='12' and r['style']in ('dry','pour')
    data={tag(r):r for r in rows(path/'results.csv.gz') if guard(r)}
    bites={k:[]for k in data}
    paid={k:[]for k in data}
    for r in rows(path/'hits.csv.gz'):
        if not guard(r):continue
        k=tag(r)
        v,w,t,d=(int(r[x])for x in ('victim','source','tick','damage'))
        if v==-1 and w>=0:bites[k].append(t)
        if 0<=v<12 and w==-1 and t>1:paid[k].append((t,d))
    assert len(data) in (124,128)
    for k,r in data.items():
        assert bites[k]==sorted(bites[k])and len(bites[k])==int(r['bites'])
    return data,bites,paid

def snapshots(path,cut):
    """Keep only the current tick. Each scene's frames must be monotone."""
    current={}
    for r in rows(path/'tracks.csv.gz'):
        if r['team']!='12'or r['feral']!='0'or r['style']not in ('dry','pour'):continue
        t=int(r['tick'])
        if t%4:continue
        slot=int(r['slot'])
        if slot>=12 or slot<-1:continue
        k=tag(r)
        if t>cut[k]:continue
        if k not in current:current[k]=t,{}
        u,seen=current[k]
        if t!=u:
            assert t==u+4 and -1 in seen
            yield k,u,seen
            seen={}
            current[k]=t,seen
        assert slot not in seen
        seen[slot]=(*(int(r[e])for e in ('x','y','z','hp','target','wet')),r['why'])
    for k,(u,seen)in current.items():
        assert u==cut[k]//4*4 and -1 in seen,(k,u,cut[k],list(seen))
        yield k,u,seen

def score(path,cut,bites,paid):
    result=defaultdict(Counter)
    for k,t,frame in snapshots(path,cut):
        boundary=bisect_right(bites[k],t)
        elapsed=t-(bites[k][boundary-1]if boundary else 0)
        c=result[k]
        cx,cy,cz,hp=frame[-1][:4]
        near=swap=retreat=hand=healthy=ready=close=live=0
        for slot,(x,y,z,life,target,water,why) in frame.items():
            if slot<0 or not life:continue
            live+=1
            c['samples']+=1
            c['relief']+=why=='TRIAL_RELIEF'
            c['targeting']+=target==-1
            sq=(x-cx)**2+(y-cy)**2+(z-cz)**2
            above=y-cy>3350
            c['high']+=above
            c['dryHigh']+=bool(above and not water)
            c['hold']+=bool(above and why=='BANK_HOLD')
            c['reach']+=sq<=1900**2
            c['blade']+=sq<=3250**2
            if why=='PACK_SWAP':
                c['swapping']+=1
                c['weakSwap']+=life<=22000
                c['fitSwap']+=life>22000
                swap+=1
            if sq<=5100**2 and target==-1:
                near+=1
                if why=='PACK_SWAP':hand+=1
                else:close+=1
                if life>22000:healthy+=1
                if abs(y-cy)<=1100 and life>22000 and why!='PACK_SWAP':ready+=1
                if why in ('PACK_SWAP','KEEP_OFF','RELIEF'):retreat+=1
        c['frames']+=1
        c['earlyFrames'if t<=160 else 'midFrames'if t<=320 else 'lateFrames']+=1
        c['near']+=near
        c['ready']+=ready
        c['spare']+=healthy
        c['tall']+=any(p[1]-cy>3350 for p in frame.values())
        c['multiple']+=swap>=2
        c['withdrawn']+=swap>0
        c['closeSwap']+=hand
        c['allOut']+=not close
        c['noNear']+=not near
        c['alone']+=close==1
        c['pair']+=close>=2
        c['four']+=close>=4
        c['swapAll']+=near>0 and not close
        c['swapNear']+=hand>0
        c['lateSwap']+=elapsed>=60 and swap>0
        c['slowFoe']+=0<hp<=7000
        c['noContact']+=elapsed>=60
        c['healthyGap']+=elapsed>=60 and healthy>=2
        c['windowLost']+=elapsed>=60 and not close and hand>0 and healthy>0
        c['over50']+=elapsed>=60 and live>=6 and not close
        c['lastStand']+=0<hp<=7000 and close==0
        c['partialFallback']+=near>=2 and retreat==near
        c['noBite80']+=elapsed>=80
        c['lowAttack']+=elapsed>=80 and 0<hp<=7000
    for k,r in result.items():
        end=cut[k]
        assert r['frames']==end//4
        assert 0<=r['closeSwap']<=r['near']<=r['samples']
        assert r['allOut']==r['swapAll']+r['noNear']
        assert r['pair']+r['alone']+r['allOut']==r['frames']
        assert r['fitSwap']+r['weakSwap']==r['swapping']
        b=[t for t in bites[k]if t<=end]
        r['firstContact']=int(bool(b))
        r['enemyBites']=len(b)
        r['earlyBites']=sum(t<=160 for t in b)
        r['midBites']=sum(160<t<=320 for t in b)
        r['lateBites']=sum(t>320 for t in b)
        assert r['enemyBites']==r['earlyBites']+r['midBites']+r['lateBites']
        for t,d in paid[k]:
            if t>end:continue
            r['blows']+=1
            r['liveDamage']+=d
            if any(t-10<=q<=t for q in b):
                r['nearDamage']+=d
                r['cuts']+=1
    assert result.keys()==cut.keys()
    return result

def compare(a,u,v):
    paths=[files(a,lab)for lab in (u,v)]
    (x,l1,h1),(y,l2,h2)=[roster(p)for p in paths]
    assert x.keys()==y.keys()
    common={k:min(int(r['tick']),int(y[k]['tick']))-1 for k,r in x.items()}
    labels=[u,v]
    scores=[score(p,common,bites,paid)for p,bites,paid in zip(paths,[l1,l2],[h1,h2])]
    root=HERE/'ledge'/a.suite
    root.mkdir(exist_ok=True,parents=True)
    stem='front-'+u+'-'+v
    groups=defaultdict(list)
    with write(root/(stem+'.csv.gz'))as out:
        out.writerow([*META,'feral','escort','reference','label','win','lastCompared',*FEATURES])
        def won(r):return int(r['enemyDead']) and not int(r['environmentKills']) and int(r['bites'])>0
        for k in sorted(x):
            tagWin=('no','new','lost','won')[2*int(won(x[k]))+int(won(y[k]))]
            pair=[m[k]for m in scores]
            for label,r in zip(labels,pair):
                out.writerow([*k,u,label,tagWin,common[k],*(r[f]for f in FEATURES)])
                r['seed'],r['area']=k[:2]
            for key in ('all',tagWin,k[3],k[6]):groups[key].append(pair)
    with write(root/(stem+'-totals.csv.gz'))as out:
        out.writerow('category n field a b up down delta lo hi'.split())
        for label,g in sorted(groups.items()):
            draws={f:(d,lo,hi)for f,d,lo,hi in bootstrap(g,FEATURES)} if label=='all'else {}
            for f in FEATURES:
                first,last=[sum(p[i][f]for p in g)for i in (0,1)]
                up=sum(b[f]>a[f]for a,b in g)
                down=sum(b[f]<a[f]for a,b in g)
                out.writerow([label,len(g),f,first,last,up,down,*draws.get(f,('','',''))])
                if label in ('all','lost')and f in ('frames samples high swapping fitSwap multiple noNear pair '
                                'swapAll noContact healthyGap over50 enemyBites earlyBites midBites lateBites relief blows').split():
                    print(label,len(g),f,first,last,up,down,*draws.get(f,()))

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('suite',choices=('first','fresh','limited'))
    p.add_argument('names',nargs='+',choices=REF+STEPS)
    a=p.parse_args()
    assert len(a.names)>=2
    for m in a.names[1:]:compare(a,a.names[0],m)
