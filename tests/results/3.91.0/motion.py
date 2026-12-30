"""Recover sampled follow and path flags alongside the natural playback.

These flags do not decide success. Absence of a Paper navigation path or
an active Trek leg does not exclude steering by another subsystem.
"""
from __future__ import annotations
import argparse
from collections import Counter, defaultdict
import csv
import gzip
import json
import math
from pathlib import Path
import re
import natural
import revisit
from verify import BEFORE, AFTER, HERE, sha, expected

COLUMNS = ('test,n,slot,tick,jumping,follow,rest,path,ix,nx,ny,nz,tx,ty,tz,vx,vy,vz,'
           'trek,air,wait,brake,nextStep,stepX,stepY,stepZ,launchX,launchY,launchZ')
HEADER = 'test,n,slot,first,last,follow,rest,path,trek'


def compress(src,table):
    # Run lengths are per slot and do not bridge an unobserved frame.
    groups=defaultdict(list)
    with (src/'check-steering.csv').open(encoding='ascii',newline='') as file:
        frames=csv.reader(file)
        assert next(frames)==COLUMNS.split(',')
        for row in frames:
            assert len(row)==29
            k=natural.key(row)
            tick=int(row[3])
            assert 2<=tick<=table[k]['bodyChecks']
            val=(*row[5:8],row[18])
            assert all(i in ('0','1') for i in val[:3])
            assert re.fullmatch('[A-Z_]{1,24}',val[3])
            seq=groups[k]
            assert not seq or tick>seq[-1][1]
            if seq and tick==seq[-1][1]+1 and seq[-1][2:]==list(val):
                seq[-1][1]=tick
            else:
                seq.append([tick,tick,*val])
    result=[HEADER]
    for k,seq in sorted(groups.items()):
        for rec in seq:
            result.append(','.join(map(str,(*k,*rec))))
    return ('\n'.join(result)+'\n').encode('ascii')


def record(folder,src,table,version):
    assert (src/'jar.sha256').read_text().strip()==expected(version)
    for name in natural.COLUMNS:
        file=src/('check-'+name+'.csv')
        assert natural.norm(file.read_bytes())==gzip.decompress((folder/(name+'.csv.gz')).read_bytes())
    raw=compress(src,table)
    store=folder/'motion.csv.gz'
    if not store.exists():store.write_bytes(gzip.compress(raw,compresslevel=6,mtime=0))
    assert gzip.decompress(store.read_bytes())==raw
    signature=folder/'motion.json'
    meta=dict(jar=expected(version),source=sha(folder/'source.json'),motion=sha(store))
    if not signature.exists():signature.write_text(json.dumps(meta,sort_keys=True,indent=2)+'\n',encoding='ascii')
    assert json.loads(signature.read_text())==meta


def attach(root,seed,version,table):
    folder=root/version/str(seed)
    store=folder/'motion.csv.gz'
    meta=json.loads((folder/'motion.json').read_text(encoding='ascii'))
    assert meta==dict(jar=expected(version),source=sha(folder/'source.json'),motion=sha(store))
    with gzip.open(store,'rt',encoding='ascii',newline='')as file:
        logs=csv.reader(file)
        assert next(logs)==HEADER.split(',')
        for k,r in table.items():r['motion']=[None]*len(r['line'])
        for row in logs:
            assert len(row)==9
            k=natural.key(row)
            r=table[k]
            start,end,*bits=map(int,row[3:8])
            assert 2<=start<=end<=r['bodyChecks']
            assert all(b in (0,1)for b in bits)
            assert re.fullmatch('[A-Z_]{1,24}',row[-1])
            assert all(p is None for p in r['motion'][start-1:end])
            r['motion'][start-1:end]=[(*bits,row[-1])]*(end-start+1)
    return table


def sampled_run(row,flags):
    if not flags:return False
    follow,rest,path,trek=flags
    wet,land,ports=row[7:10]
    return bool(follow and land and not wet and not path and trek=='NONE' and not ports)


def longest(item):
    run=peak=at=0
    for loc,flags in zip(item['line'],item['motion'],strict=True):
        run=run+1 if sampled_run(loc,flags) else 0
        if run>peak:
            peak=run
            at=loc[0]-run+1
    if peak<36:return None
    trail=item['line'][at-1:at-1+peak]
    steps=sum(math.dist(a[1:4],b[1:4])for a,b in zip(trail,trail[1:]))
    net=math.dist(trail[0][1:4],trail[-1][1:4])
    return [at,peak,round(steps),round(net)]


def describe(version,tag,table):
    groups=defaultdict(Counter)
    for k,r in table.items():
        group=groups[k[0].split('_')[1]]
        last=run=peak=closed=0
        group['dogs']+=1
        for row,flags in zip(r['line'],r['motion'],strict=True):
            tick,x,y,z,px,py,pz,wet,land,ports,*_=row
            if ports>last:
                print('  warp',version,tag,k,'tick',tick,'goal',r['goal'],'exit',r['exit'],
                      'prior dry follow streak without native path or Trek leg',run)
            last=ports
            if not flags:
                if 1<tick<=r['bodyChecks']:group['missing']+=1
                run=0
                continue
            follow,rest,path,trek=flags
            group['samples']+=1
            if wet:
                group['wet']+=1
                group['wetSpot']+=rest
                group['wetFollow']+=follow
            if sampled_run(row,flags):
                run+=1
                peak=max(run,peak)
                if run>=36 and r['goal'] and tick>=r['goal']+35:closed=1
            else:run=0
        clip=longest(r)
        assert (clip is not None)==(peak>=36)
        if clip:
            assert clip[1]==peak
            if peak>=80:print('  segment',version,tag,k,'start,ticks,travel,net (milliblocks)',clip)
        group['streak36']+=peak>=36
        group['streak36AfterArrival']+=closed
        group['peak']=max(group['peak'],peak)
    for kind,s in sorted(groups.items()):print(version,tag,kind,dict(s))


def audit(root,tag,version,src=None):
    repeated=tag in revisit.PLANS
    if repeated:
        plan=revisit.PLANS[tag]
        path=root/'revisit'/tag
        seed=plan.seed
        table,_=revisit.inspect(path,plan,version)
    else:
        seed=int(tag)
        assert seed in natural.SEEDS
        path=root/'natural'
        _,raw=natural.payload(path,seed,version)
        table,_,_=natural.check(natural.routes(path,seed),raw,True)
    if src:record(path/version/str(seed),src,table,version)
    attach(path,seed,version,table)
    describe(version,tag,table)


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--data',type=Path,default=HERE)
    parser.add_argument('--capture',type=Path,help='Original field folder, adjacent to the movement files')
    parser.add_argument('--case',choices=[*map(str,natural.SEEDS),*revisit.PLANS])
    parser.add_argument('--version',choices=[BEFORE,AFTER])
    args=parser.parse_args()
    if args.capture and not (args.case and args.version):parser.error('--capture needs --version and --case')
    for name in ([args.case]if args.case else [*map(str,natural.SEEDS),*revisit.PLANS]):
        for v in ([args.version]if args.version else [BEFORE,AFTER]):audit(args.data,name,v,args.capture)
