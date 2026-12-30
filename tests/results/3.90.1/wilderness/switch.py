"""Separate hiding, resuming pursuit, contact and damage after the armor change.
Uses matched logouts, with and without enemy escorts.
"""
from collections import defaultdict, Counter
from argparse import ArgumentParser
from study import HERE,META,write,rows
from absent import tag,comparison

FIELDS='before after reentered hitAgain follower far close near afterTarget afterHit ended won frames inReach onDrop above dropFrames petGuard guardPet'.split()

def read(root,suite):
    raw=HERE/suite/'first'
    a,b=comparison(raw,('base','candidate'))
    def get(label,data):
        path=raw/label
        info={k:Counter(before=v['bites']-v['bitesAfter'],after=v['bitesAfter'],
                  reentered=int(v['returned']>0),hitAgain=int(v['afterReturn']>0),
                  afterHit=int(v['bitesAfter']>0),ended=int(v['tick']<260),won=v['cleanWin'])
              for k,v in data.items() if v['style']=='switch'}
        for r in rows(path/'hits.csv.gz'):
            if r['style']!='switch' or int(r['tick'])<260:continue
            key=tag(r)
            src,dst,n=(int(r[x])for x in ('source','victim','team'))
            if 0<=src<n<=dst:info[key]['guardPet']+=1
            if 0<=dst<n<=src:info[key]['petGuard']+=1
        batches=defaultdict(lambda:defaultdict(list))
        for r in rows(path/'tracks.csv.gz'):
            if r['style']!='switch' or int(r['tick'])<260 or int(r['slot'])>=int(r['team']):continue
            pt=(*(int(r[j])for j in ('slot','x','y','z','target')),r['why'])
            batches[tag(r)][int(r['tick'])].append(pt)
        for k,frames in batches.items():
            v=info[k]
            for t,actors in frames.items():
                f=next(pt for pt in actors if pt[0]==-1)
                wolves=[w for w in actors if w[0]>=0]
                dist=lambda w:sum((w[i]-f[i])**2 for i in (1,2,3))
                if t==260:
                    v['far']=int(not any(dist(w)<=32000**2 for w in wolves))
                    v['close']=int(any(dist(w)<=6000**2 for w in wolves))
                    v['follower']=int(any(w[4]==-1 for w in wolves))
                if any(dist(w)<=10000**2 for w in wolves):v['near']=1
                for w in wolves:
                    if w[4]!=-1:continue
                    v['afterTarget']=1
                    v['frames']+=1
                    v['inReach']+=int(dist(w)<=1900**2)
                    if w[5]=='BANK_HOLD':
                        v['onDrop']=1
                        v['dropFrames']+=1
                        v['above']+=int(w[2]-f[2]>3350)
        return info
    x,y=get('base',a),get('candidate',b)
    assert x.keys()==y.keys()
    with write(root/(suite+'-pairs.csv.gz'))as out:
        out.writerow([*META,'feral','escort',*[s+'_'+f for s in ('old','new')for f in FIELDS]])
        for k in sorted(x):
            out.writerow([*k[:5],a[k]['feral'],a[k].get('escort',0),*(v[k][f]for v in (x,y)for f in FIELDS)])
    with write(root/(suite+'-groups.csv.gz'))as out:
        out.writerow(['seed','feral','result','n',*[s+'_'+f for s in ('old','new')for f in FIELDS]])
        for site in ['9840117','24072603','both']:
            for feral in [0,1]:
                for result,sign in [('all',None),('lost',-1),('new',1)]:
                    g=[k for k in x if a[k]['feral']==feral and site in ('both',k[0])
                       and (sign is None or y[k]['won']-x[k]['won']==sign)]
                    out.writerow([site,feral,result,len(g),*(sum(v[k][f]for k in g)for v in (x,y)for f in FIELDS)])
                    if site=='both':
                        print(suite,feral,result,len(g),*['/'.join(str(sum(v[k][f]for k in g))
                              for v in (x,y))for f in ('won','close','afterTarget','afterHit','onDrop')])

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--suite',choices=['offline','rivals'])
    a=p.parse_args()
    path=HERE/'switch'
    path.mkdir(exist_ok=True)
    for suite in ([a.suite]if a.suite else ('offline','rivals')):read(path,suite)
