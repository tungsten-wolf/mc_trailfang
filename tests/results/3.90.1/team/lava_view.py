"""Build a portable replay of first lava contacts from the measured Paper traces."""
from argparse import ArgumentParser
import base64, collections, gzip, itertools, json
from pathlib import Path
from verify import HERE,read,digest
from splashes import group,EARLY,LATE

def geometry(path):
    source=gzip.open(path,'rb').read() if path else __import__('sites').sample('explore',13)
    rows=source.decode('ascii').splitlines()
    kinds=[name.removeprefix('minecraft:').split('[')[0]for name in rows[0].split(';')]
    groups=[]
    for i,line in enumerate(rows[1:]):
        f=line.split(',')
        num,seed,x,y,z=map(int,f[:5])
        size=len(f[12])//625
        assert num==i and size==y-9
        groups.append(dict(label=[seed,x,y,z],tiles=f[12],low=8-size))
    assert len(groups)==24
    return dict(kinds=kinds,maps=groups)

def collect(folder):
    base=folder/'splashes'
    manifest=json.loads((base/'archive.json').read_text())
    assert digest(base/'clip.csv.gz')==manifest['clip']
    assert json.loads((folder/'origin.json').read_text())['jar']==manifest['jar']
    matches={group(row):row for row in read(folder,'matches')}
    events=collections.defaultdict(list)
    for r in read(folder,'events'):
        events[group(r)].append([int(r['tick']),r['type'],int(r['who']),int(r['source']),float(r['d1'])])
    meta={(group(r),int(r['slot'])):r for r in read(base,'summary')}
    sets=[]
    for (key,index),s in itertools.groupby(read(base,'clip'),lambda r:(group(r),int(r['case']))):
        game=matches[key]
        info=meta.pop((key,index))
        name,trial=key[1:3]
        _,floor,mob,first=name.split('_')
        t=int(info['first'])
        low,high=max(1,t-EARLY),min(480,t+LATE)
        n=int(game['n'])
        seats=[[] for _ in range(n+2)]
        ext=[None for _ in seats]
        for r in s:
            i=int(r['slot'])+2
            assert len(seats[i])==int(r['tick'])-low
            flags=sum(int(r[f])<<j for j,f in enumerate(('alive','ground','hot','burn','intent')))
            seats[i].append([round(int(r[f])/10)for f in ('x','y','z','hp','head')]+[int(r['target']),flags])
            if ext[i] is None:ext[i]=[int(r['width'])/1000,int(r['height'])/1000]
        assert all(len(s)==high-low+1 for s in seats)
        archive=dict(frames=seats,dims=ext,events=[e for e in events[key] if low<=e[0]<=high and index in e[2:4]])
        token=base64.b64encode(gzip.compress(json.dumps(archive,separators=(',',':')).encode(),mtime=0)).decode()
        sets.append(dict(version=folder.name,k=key[0][0],floor=floor,mob=mob,target=first,n=n,run=int(trial),
                         slot=index,start=low,end=high,t=t,cause=info['mix'],clip=token,
                         **{k:int(info[k])for k in ('death','hit','age','push','teammate','ownerOverlap',
                           'touch','airborne','drop','laterPort','lastFloor','interrupted')}))
    assert not meta
    return sets

def build(out,sites,labels,root=HERE):
    records=[]
    summaries=[]
    for label in labels:
        for r in read(root/label,'matches'):
            summaries.append([label,int(r['n']),r['scene'].split('_')[2],r['batch'][0],
                             *[int(r[f])for f in 'wolfLava deaths ownerLava ownerDead'.split()]])
        records.extend(collect(root/label))
    doc=dict(geography=geometry(sites),records=records,results=summaries)
    text=(HERE/'lava-contact.html').read_text(encoding='utf8')
    assert text.count('/*CASES*/')==1
    out.write_text(text.replace('/*CASES*/',json.dumps(doc,ensure_ascii=True,separators=(',',':')).replace('</','<\\/')),encoding='utf8')
    print(out,len(summaries),'fights',len(records),'incidents',out.stat().st_size)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('out',type=Path)
    p.add_argument('--sites',type=Path)
    p.add_argument('--root',type=Path,default=HERE)
    p.add_argument('--label',choices=['base','candidate'])
    a=p.parse_args()
    build(a.out,a.sites,[a.label]if a.label else ['base','candidate'],a.root)
