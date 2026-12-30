"""Audit the same-time risk in mobile guard vs escort trials on C and D.

Use only strictly previous frames and event order up to the terminal hit.
Only guard deaths have an exposure denominator. Flat counts are not rates.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
from math import dist
import json

from study import HERE,rows,write,digest,META
from skirmish import tag,inputs
from losses import ROOT,PHASES,pack,CAUSES

KEY=[*META,'escort']
SIDES=('base','candidate')
FIELDS=('died blade sweep pet world wet placed early beforeFirst stranded slowNear alone surrounded '
        'attacked struckBack closeOrder seenInjured lowHPNoBite farOwner headcount').split()

def seconds(dest,frames,hits,ref,deaths):
    # Uniform starts even for guards that never died. Exclude truncated tails
    # and the observation at the final hit if it shares a tick with the frame.
    rowsBy=defaultdict(Counter)
    fields='samples fatal sword pet noBite ownBite counter wet grounded moving ready safeHandler friends signal struck dry window'.split()
    with write(dest/'intervals.csv.gz')as out:
        out.writerow([*KEY,*'tick slot hp wet ground target why bladeGap handlerGap foeHP healthy lastSword lastPet attacked wetFoe setUp priorStep fatal type nextStrike nextCounter'.split()])
        for (k,t),frame in sorted(frames.items()):
            if k[4:]!=('12','12') or t%20 or t+20>int(ref[k]['old_common']):continue
            player=frame[-1];owner=frame[-2]
            def gap(p,q):return round(dist(p[:3],q[:3]))
            apart=gap(owner,player)
            recent=[e for e in hits[k]if 0<t-e[0]<=80]
            following=[e for e in hits[k]if 0<e[0]-t<=20]
            pet=max((u for u,a,b,*z in recent if a>=12 and 0<=b<12),default=-1)
            for i,dog in sorted(frame.items()):
                if not 0<=i<12:continue
                last=deaths.get((k,i))
                if last and int(last['last'])==t:continue
                if last:assert int(last['last'])>t
                fatal=bool(last and int(last['last'])<=t+20)
                style=last['kind']if fatal else '-'
                condition='critical'if dog[3]<=8000 else 'wounded' if dog[3]<=16000 else 'other'
                space=gap(dog,player)
                ready=dog[5]==-1 and (dog[4]or dog[7]) and space<=5800
                safe=apart>=4250 and player[3]>6000
                healthy=sum(0<=j<12 and j!=i and mate[3]>=24000 and mate[5]==-1 and gap(player,mate)<=4500 and
                            abs(mate[1]-player[1])<=1300 for j,mate in frame.items())
                blade=max((u for u,a,b,*z in recent if a==-1 and b==i),default=-1)
                attacked=any(t-u<=20 and a==i for u,a,*z in recent)
                dry=not dog[4] and not player[4]
                setup=int(ready and safe and healthy>0)
                gated=int(setup and pet>0 and blade>0)
                prior=frames.get((k,t-20),{}).get(i)
                step=gap(dog,prior)if prior else -1
                bite=sum(a==i and b==-1 for u,a,b,*z in following)
                counter=sum(a==i and b>=12 for u,a,b,*z in following)
                if condition!='other':
                    out.writerow([*k,t,i,dog[3],dog[4],dog[7],dog[5],dog[6],space,apart,player[3],healthy,blade,
                                pet,int(attacked),player[4],setup,step,int(fatal),style,bite,counter])
                for group in ('all',condition,condition+('-water'if dog[4]else'-land'),
                              condition+('-near'if space<=3500 else'-far'),condition+('-open'if setup else'-other')):
                    z=rowsBy[group]
                    z.update(dict(samples=1,fatal=int(fatal),sword=style=='blade',pet=style=='pet',
                               noBite=not attacked,ownBite=bite,counter=counter,wet=dog[4],grounded=dog[7],moving=step>=1200,
                               ready=int(ready),safeHandler=safe,friends=healthy>=1,signal=pet>0,struck=blade>0,
                               dry=dry,window=gated))
    with write(dest/'seconds.csv.gz')as out:
        out.writerow(['subset',*fields])
        for group,c in sorted(rowsBy.items()):out.writerow([group,*(int(c[f])for f in fields)])
    assert sum(rowsBy[x]['samples']for x in ('critical','wounded','other'))==rowsBy['all']['samples']

def chances(dest,frames,hits,deaths,ref):
    # This part is retrospective. It describes what was visible in the
    # archive, not actual Minecraft sight lines or a guaranteed escape route.
    fields='seen low mobile active close ready support safe fit strong strict dry swap'.split()
    with write(dest/'chances.csv.gz')as out:
        out.writerow([*KEY,'slot','tick',*fields,*('prior_'+f for f in fields)])
        for (k,i),lost in sorted(deaths.items()):
            t=int(lost['last'])
            if k[4:]!=('12','12') or t>int(ref[k]['old_common']):continue
            seen=Counter();prior=Counter()
            for u in range((t-5)//4*4,max(0,t-61),-4):
                if u<4:continue
                frame=frames[k,u]
                dog=frame[i];player=frame[-1];owner=frame[-2]
                def gap(p,q):return dist(p[:3],q[:3])
                low=dog[3]<=16000
                mobile=bool(dog[4] or dog[7])
                active=dog[5]==-1
                close=gap(dog,player)<=5800
                ready=active and mobile and low and close
                healthy=sum(0<=j<12 and j!=i and mate[3]>=24000 and mate[5]==-1 and gap(player,mate)<=4500 and
                            abs(mate[1]-player[1])<=1300 for j,mate in frame.items())
                safe=gap(player,owner)>=4250 and player[3]>6000
                fit=ready and safe and healthy>=1
                rivals=any(0<u-v<=80 and a>=12 and 0<=b<12 for v,a,b,*z in hits[k])
                hurt=any(0<u-v<=80 and a==-1 and b==i for v,a,b,*z in hits[k])
                strict=fit and rivals and hurt
                at=dict(seen=1,low=low,mobile=mobile,active=active,close=close,ready=ready,support=healthy>=1,
                        safe=safe,fit=fit,strong=fit and healthy>=2,strict=strict,dry=strict and not dog[4] and not player[4],
                        swap=dog[6]=='PACK_SWAP')
                seen.update(at)
                if 20<t-u<=24:prior.update(at)
            assert seen['seen']<=14 and prior['seen']<=1
            out.writerow([*k,i,t,*(int(seen[c])for c in fields),*(int(prior[c])for c in fields)])

def measure(phase,side,ref,confirmed):
    folder=HERE/('rematch-'+phase)/side
    metadata=json.loads((folder/'origin.json').read_text(encoding='ascii'))
    assert digest(folder/'tracks.csv.gz')==metadata['tracks']
    combat={}
    deaths={}
    collect=defaultdict(set)
    for r in rows(ROOT/phase/side/'confirmed.csv.gz'):
        k=tag(r)
        if r['kind']=='escort':continue
        slot=int(r['slot']);t=int(r['last'])
        assert t>1 and (k,slot)not in deaths
        deaths[k,slot]=r
        before=max(1,(t-1)//4*4)
        collect[k].update([before,max(1,before-20)])
        if k[4:]==('12','12') and t<=int(ref[k]['old_common']):
            collect[k].update(range((t-5)//4*4,max(0,t-61),-4))
    for name,v in confirmed.items():
        k=tuple(str(v[c])for c in KEY)
        assert len(v['confirmed'])==int(ref[k][side+'_deaths'])
        combat[k]=v
    assert combat.keys()==ref.keys()
    hits=defaultdict(list)
    for r in inputs(folder,'hits'):
        k=tag(r)
        a,w,h,t=map(int,(r['source'],r['victim'],r['damage'],r['tick']))
        if h>0:hits[k].append((t,a,w,h,int(r['wet']),int(r['placed'])))
    issues=defaultdict(list)
    f=HERE/('sides-'+phase)/side/'lab-cover.csv.gz'
    if f.exists():
        for r in rows(f):
            k=tuple(r[q]for q in META)+(r['group'].split('-')[-1],)
            mask=int(r['orderMask'])
            for i in range(int(k[4])):
                if mask&(1<<i):issues[k,i].append(int(r['tick']))
    snaps=defaultdict(dict)
    exposure=defaultdict(Counter)
    dest=ROOT/phase/side
    outcome=defaultdict(Counter)
    for r in rows(folder/'tracks.csv.gz'):
        k=tag(r)
        t,i=int(r['tick']),int(r['slot'])
        if t in collect[k] or k[4:]==('12','12') and t%20==0:
            snaps[k,t][i]=(*(int(r[s])for s in ('x','y','z','hp','wet','target')),r['why'],int(r['ground']))
        if i<0 or i>=int(k[4]) or t>=int(ref[k]['old_common']):continue
        hp=int(r['hp'])
        cat='under8' if hp<=8000 else 'under16' if hp<=16000 else 'other'
        bucket=(int(k[4]),int(k[5]),k[3],r['why'],cat,int(r['wet']))
        exposure[bucket]['samples']+=1
    seconds(dest,snaps,hits,ref,deaths)
    chances(dest,snaps,hits,deaths,ref)
    with write(dest/'last-hit.csv.gz')as out:
        out.writerow([*KEY,*('slot tick kind common attacker prior hp why target wasWet wet placed '
                           'opponent owner gap20 near4 rivals4 incoming20 incoming80 recentBlade recentPet '
                           'attacked20 bitPlayer80 bitWolf80 order26 low20 active20 lastDamaged').split()])
        for (k,i),row in sorted(deaths.items()):
            n=int(k[4]);t=int(row['last'])
            src=int(row['source'])
            before=max(1,(t-1)//4*4)
            frame=snaps[k,before]
            prior=snaps.get((k,max(1,before-20)),{}).get(i)
            dog=frame[i]
            def distance(other):return dist(dog[:3],other[:3])
            def gap(j):return round(distance(frame[j]))if j in frame else -1
            owner=gap(-2);foe=gap(-1)
            path=round(distance(prior)) if prior and before>=24 else -1
            allies=sum(0<=j<n and j!=i and distance(z)<=4000 for j,z in frame.items())
            rivals=sum(j>=n and distance(z)<=4000 for j,z in frame.items())
            # The same tick may contain several incidents. Retain their recorded order.
            cut=max(j for j,h in enumerate(hits[k]) if h[2]==i)
            tick,a,w,h,wet,placed=hits[k][cut]
            assert (tick,a,w,h)==(t,src,i,int(row['hit']))
            log=hits[k][:cut]
            incoming=[(u,x)for u,x,b,z,*_ in log if b==i]
            recent=[(u,x)for u,x in incoming if t-u<=80]
            outgoing=[(u,x)for u,b,x,z,*_ in log if b==i and t-u<=80]
            last=t-incoming[-1][0]if incoming else -1
            hp=dog[3];kind=row['kind']
            by=t<=int(ref[k]['old_common'])
            order=int(any(0<t-u<26 for u in issues[k,i])) if f.exists()else -1
            blade=sum(x==-1 for u,x in recent)
            pet=sum(x>=n for u,x in recent)
            paid=sum(t-u<=20 for u,x in outgoing)
            enemy=sum(x==-1 for u,x in outgoing)
            counter=sum(x>=n for u,x in outgoing)
            low=int(prior[3]<=16000) if prior and before>=24 else -1
            active=int(prior[5]==-1)if prior and before>=24 else -1
            out.writerow([*k,i,t,kind,int(by),src,before,hp,dog[6],dog[5],dog[4],wet,placed,foe,
                          owner,path,allies,rivals,sum(t-u<=20 for u,x in recent),len(recent),blade,pet,
                          paid,enemy,counter,order,low,active,last])
            if not by:continue
            cat='under8' if hp<=8000 else 'under16' if hp<=16000 else 'other'
            bucket=(n,int(k[5]),k[3],dog[6],cat,dog[4])
            assert bucket in exposure
            exposure[bucket][kind]+=1
            c=outcome[k]
            c['died']+=1;c[kind]+=1;c['wet']+=wet;c['placed']+=placed
            c['early']+=t<=160
            c['beforeFirst']+=combat[k]['firstBite']<0 or t<=combat[k]['firstBite']
            c['stranded']+=0<=path<1200
            c['slowNear']+=0<=path<1200 and 0<=foe<=3500
            c['alone']+=allies==0
            c['surrounded']+=rivals>=3
            c['attacked']+=paid>0
            c['struckBack']+=counter>0
            c['closeOrder']+=order==1
            c['seenInjured']+=low==1
            c['lowHPNoBite']+=low==1 and paid==0
            c['farOwner']+=low==1 and 0<=foe<=3500 and owner>=6000
            c['headcount']+=allies
    assert sum(v['died']for v in outcome.values())==sum(int(r[side+'_lostBy'])for r in ref.values())
    with write(dest/'activity.csv.gz')as out:
        out.writerow(['team','escort','style','why','hp','wet','samples',*CAUSES])
        for key,c in sorted(exposure.items()):
            assert sum(c[f]for f in CAUSES)<=c['samples']
            out.writerow([*key,c['samples'],*(c[f]for f in CAUSES)])
    return outcome

def compute(phase):
    root=ROOT/phase
    p=HERE/('rematch-'+phase)
    ref={}
    for r in rows(p/'paired.csv.gz'):
        k=tag(r)
        assert k not in ref and r['old_common']==r['new_common']
        ref[k]=dict(r)
        for prefix,who in zip(('old','new'),SIDES):
            for f in ('deaths','lostBy'):
                ref[k][who+'_'+f]=r[prefix+'_'+f]
    assert len(ref)==384
    values={s:measure(phase,s,ref,pack(phase,s)) for s in SIDES}
    sections=defaultdict(list)
    for k in ref:
        pieces=k[4]+'v'+k[5]
        for key in ('all',pieces,k[3],pieces+'-'+k[3]):
            sections[key].append(k)
    with write(root/'risk.csv.gz')as out:
        out.writerow(['subset','n','side',*FIELDS])
        for label,keys in sorted(sections.items()):
            for s in SIDES:
                total=Counter()
                for k in keys:total.update(values[s][k])
                stats=[total[f]if f!='closeOrder' or s=='candidate' else ''for f in FIELDS]
                out.writerow([label,len(keys),s,*stats])
                if label in ('12v12','all')or label.startswith('12v12-'):
                    print(label,s,len(keys),*stats)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('phase',choices=PHASES)
    args=p.parse_args()
    print('subset side pairs',*FIELDS)
    compute(args.phase)
