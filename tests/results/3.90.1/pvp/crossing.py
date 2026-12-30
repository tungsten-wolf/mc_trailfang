"""Which three guards could close before a second sword hit in flowing water?

The table covers every RAID_STREAM repeat. Positions and readiness belong
only to the first repeat, sampled one tick before each additional sword hit.
Both player-to-player and wolf-to-player ranges here are horizontal distances
between feet, not the server's damage tests.
"""
from argparse import ArgumentParser
from collections import defaultdict
from math import hypot
from pathlib import Path
from freeze import FRAME,read,writer
from small import ROOT,SAMPLES,PROBES,fingerprint

SCENE='FLOOD_PLAIN_RAID_STREAM_3_PLATE'
ID=('g3',SCENE)
FIELDS=FRAME[3:]
def dist(a,b):
    return round(hypot(int(a['x'])-int(b['x']),int(a['z'])-int(b['z']))/1000,3)

def get(root,sample,label,raw):
    run=SAMPLES[sample][0]
    stamp=(ROOT/sample/label/'origin.json')
    import json
    assert json.loads(stamp.read_text())['jar']==fingerprint(label)
    def group(r):return (r['batch'],r['scene'])==ID
    trials={int(r['run']):r for r in read(root/'flood.csv.gz') if group(r)}
    assert set(trials)==set(range(run,run+SAMPLES[sample][1]))
    waves=defaultdict(list)
    for e in read(root/'events.csv.gz'):
        if group(e) and e['type']=='HIT'and e['victim']=='-2':
            waves[int(e['run'])].append((int(e['tick']),int(e['attacker']),float(e['damage'])))
    for k,r in trials.items():
        assert waves[k][0]==(1,-1,8.)and len(waves[k])==1+int(r['hurtOwner'])
    path=root/'crossing.csv.gz'
    if raw:
        folder=raw/sample/label/'g3'
        assert (folder/'jar.sha256').read_text().strip()==fingerprint(label)
        assert not path.exists(),path
        with writer(path,FIELDS)as out:
            for r in read(folder/f'flood-{SCENE}-{run}.csv.gz'):
                out.writerow([r[k]for k in FIELDS])
    frames=defaultdict(dict)
    for r in read(path):
        a=frames[int(r['tick'])]
        i=int(r['slot'])
        assert i not in a and -2<=i<=2
        a[i]=r
    expected=range(1,int(trials[run]['t'])+int(trials[run]['result']=='LIMIT'))
    assert sorted(frames)==list(expected)
    assert all({-2,-1}<=f.keys() for f in frames.values())
    assert frames[1][-2]['hp']=='12000'
    archive=[{k:r[k]for k in FIELDS} for r in read(root/'samples.csv.gz') if group(r)]
    assert archive==[r for t,f in frames.items()if t==1 or not t%4 for r in f.values()]
    return trials,waves,frames

def check(sample,labels,raw):
    out=ROOT/sample
    with writer(out/'crossings.csv.gz','label run tick damage before gap slot dist wet ready why'.split())as log, \
            writer(out/'charges.csv.gz','label n placed ownerDead extraHits deaths wiped stalledWet attacks'.split())as summary:
        for label in labels:
            trials,waves,frames=get(out/label,sample,label,raw)
            start=SAMPLES[sample][0]
            for t,source,hp in waves[start][1:]:
                if source!=-1:continue
                f=frames[t-1]
                gap=dist(f[-2],f[-1])
                for i in range(3):
                    values=[]
                    if i in f:
                        r=f[i]
                        values=[dist(r,f[-1]),r['wet'],int(int(r['wait'])==0),r['why']]
                    log.writerow([label,start,t,hp,t-1,gap,i,*(values or ['']*4)])
            def total(k):return sum(int(r[k])for r in trials.values())
            data=[label,len(trials),sum(int(r['pours'])>0 for r in trials.values()),
                  total('ownerKill'),total('hurtOwner'),total('deaths'),sum(r['deaths']=='3' for r in trials.values()),
                  total('stalledWet'),total('bitesAll')]
            print(*data)
            summary.writerow(data)

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('sample',choices=SAMPLES)
    p.add_argument('labels',nargs='+',choices=PROBES)
    p.add_argument('--capture',type=Path,help='same raw directory as small.py, once per label')
    if not __debug__:p.error('Keep assertions enabled')
    args=p.parse_args()
    if len(set(args.labels))!=len(args.labels):p.error('duplicate label')
    check(args.sample,args.labels,args.capture)
