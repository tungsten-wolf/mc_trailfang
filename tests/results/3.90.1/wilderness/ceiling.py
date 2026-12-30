"""How much can redirecting only hits that already landed accomplish?

This is an optimistic replay bound, not a new combat outcome. Freeze each
timestamp and all the opposing pack's recorded attacks. Keep the 80-tick
trigger and (optionally) a minimum gap between equal-damage bites. Relax
distance, sight, cooldown assignments, witness selection and healing.
"""
from collections import Counter,defaultdict
from bisect import bisect_right
import argparse
from study import HERE,write,META
from escorts import load

def capacity(ticks,activations,gap):
    # Earliest eligible time leaves the most space after it. Each chosen
    # timestamp may stand in for *one* of several hits at that time if gap>0.
    next_tick=0
    count=0
    for t in ticks:
        i=bisect_right(activations,t)
        if t>=next_tick and i and t-activations[i-1]<=80:
            count+=1
            next_tick=t+gap
    return count

def bounds(row):
    n,m=row['team'],row['escort']
    pulses=defaultdict(list)
    landed=Counter()
    times=[]
    all_times=[]
    damage=Counter()
    last={}
    gaps=[]
    for e in row['events']:
        t,a,v,h=(int(e[x])for x in ('tick','source','victim','damage'))
        if a>=n:
            assert v==-2 or 0<=v<n
            pulses[a].append(t)
        if not 0<=a<n:continue
        assert v==-1 or v>=n
        all_times.append(t)
        if v<n:continue
        assert h<=4000,(h,n,m)
        assert pulses[v] and 0<=t-pulses[v][-1]<=80
        if v in last:gaps.append(t-last[v])
        times.append(t)
        last[v]=t
        landed[v]+=1
        damage[v]+=h
    assert sorted(all_times)==all_times and len(times)==row['guardWolfHits']
    def cap(window,events=times):
        return max((capacity(events,acts,window) for acts in pulses.values()),default=0)
    eligible=cap(0)
    equal=cap(10)
    displaced=cap(10,all_times)
    peak=max(damage.values(),default=0)
    assert peak<=eligible*4000<=len(times)*4000 and equal<=eligible and equal<=displaced
    return dict(bites=len(times),hurt=len(damage),total=sum(damage.values()),peak=peak,
            attempts=len(all_times),opponents=len(pulses),recent=eligible,gap10=equal,retarget=displaced,
            supply=int(sum(damage.values())>=40000),one=int(peak>=40000),
            enough=int(eligible>=10),spaced=int(equal>=10),divert=int(displaced>=10),
            fewerThan10=sum(g<10 for g in gaps),minGap=min(gaps,default=-1),killed=row['escortDeaths'])

def report(condition,labels):
    folder=HERE/'escorts'/condition
    folder.mkdir(parents=True,exist_ok=True)
    for label in labels:
        data=load(condition,label)
        groups=defaultdict(list)
        with write(folder/f'ceiling-{label}.csv.gz') as out:
            header=None
            for k,v in sorted(data.items()):
                if not v['escort']:continue
                r=bounds(v)
                if header is None:
                    header=list(r)
                    out.writerow([*META,'feral','escort',*header])
                out.writerow([*(v[f]for f in META),v.get('feral',''),v['escort'],*(r[x]for x in header)])
                groups[v['team'],v['escort']].append(r)
                groups['all','all'].append(r)
        print('label guards escorts fights bites enough_in_total actual40 any80 gap10 divert gap<10 killed')
        for key,g in groups.items():
            print(label,*key,len(g),*[sum(v[f]for v in g)for f in 'bites supply one enough spaced divert fewerThan10 killed'.split()])

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=['active','help','first','fresh','limited'])
    p.add_argument('--label',choices=['base','candidate'])
    a=p.parse_args()
    report(a.mode,[a.label] if a.label else ('base','candidate'))
