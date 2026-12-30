"""Repeat shore turns with a route-queue trace and evaluate late slips.

The first comparison runs without this extra trace. Do not infer a
particular internal cause from a teleport alone.
"""
from __future__ import annotations
import argparse
from collections import Counter,defaultdict
import csv
import gzip
import json
from pathlib import Path
import re

from verify import AFTER,BEFORE,HERE,arrive,audit_tracks,by_course,capture,expected,info,key,layout,paired,read,sha,unique

DATA=HERE/'corners'
HEADER='test,repeat,slot,tick,sought,age,rounds,found,failures,bad,delay,waiting,running,copies'
PLANS={'normal':(20,('cove','skid'),(BEFORE,AFTER)), 'fast':(88,('cove',),(AFTER,))}


def record(base,src,plan,version):
    rate,modes,versions=PLANS[plan]
    assert version in versions
    raw=(src/'cove/check-routes.csv').read_bytes().replace(b'\r\n',b'\n')
    assert raw.split(b'\n',1)[0]==HEADER.encode('ascii')
    assert re.fullmatch(rb'[a-zA-Z0-9,_\n-]+',raw)
    assert len(raw.splitlines())==1+260*704
    capture(src,base,version,modes,rate,8,0)
    dest=base/version
    trace=dest/'queue.csv.gz'
    assert not trace.exists()
    trace.write_bytes(gzip.compress(raw,mtime=0,compresslevel=6))
    meta={'sha256':sha(trace),'jar':expected(version),'tracks':sha(dest/'cove/tracks.csv.gz')}
    (dest/'queue.json').write_text(json.dumps(meta,indent=2,sort_keys=True)+'\n',encoding='ascii')


def queue(base,version):
    dest=base/version
    file=dest/'queue.csv.gz'
    assert json.loads((dest/'queue.json').read_text(encoding='ascii'))=={
        'sha256':sha(file),'jar':expected(version),'tracks':sha(dest/'cove/tracks.csv.gz')}
    with gzip.open(file,'rt',encoding='ascii',newline='') as f:
        rows=csv.DictReader(f)
        assert rows.fieldnames==HEADER.split(',')
        for r in rows:
            assert r['found'] in ('-','CLOSED','FOUND','LIMIT')
            assert int(r['age'])>=-1 and int(r['rounds']) in range(5)
            assert 0<=int(r['copies'])<=6
            assert 0<=int(r['waiting'])+int(r['running'])<=24
            yield r


def follow(base,version):
    states={}
    for batch in by_course(queue(base,version),260):
        for k,rows in batch.items():
            assert k not in states and len(rows)==260
            assert [int(r['tick']) for r in rows]==list(range(1,261))
            states[k]=rows
    assert len(states)==704
    return states


def report(base,version,mode,rate):
    meta=info(base,version,mode)
    assert (meta['rate'],meta['runs'],meta['first'])==(rate,8,0)
    table=unique(read(base,version,mode),key)
    layout(mode,table,meta)
    assert len(table)==704
    job=follow(base,version) if mode=='cove' else {}
    sets=defaultdict(Counter)

    def inspect(k,line,track):
        n=int(line['n'])
        tag=sets[n]
        tag['arrived']+=arrive(line)
        tag['ports']+=int(line['port'])>0
        tag['hurt']+=int(line['fall'])>0
        tag['total']+=1
        stop=next((i for i,t in enumerate(track) if int(t['port'])),len(track))
        if mode=='skid':
            if k[2]:return
            tag['leads']+=1
            tag['movedOnLanding']+=int(track[0]['x'])==611
            tag['lowerAfterLanding']+=any(int(r['y'])<70000 for r in track[:stop])
            before=next((i for i,r in enumerate(track[:stop]) if int(r['y'])<70000),None)
            tag['lateJump']+=before is not None and any(int(r['y'])>70000 for r in track[:before])
            return
        samples=job.pop(k)
        first=next((i for i,t in enumerate(track[:stop]) if t['trek']!='NONE'),stop)
        initial=samples[:first]
        standing=next((i for i,t in enumerate(track[:stop]) if
            t['wet']=='0' and t['land']=='1' and int(t['y'])==70000),stop)
        tag['shelf']+=standing<stop
        tag['diagonal']+=bool(line['dryDiagonal'])
        tag['top']+=bool(line['dryTop'])
        tag['active']+=first<stop
        tag['pending']+=any(int(r['age'])>=0 for r in initial)
        tag['busy']+=any(int(r['waiting'])+int(r['running'])==24 for r in initial)
        tag['maxAge']=max(tag['maxAge'],max((int(r['age']) for r in initial),default=0))
        if first==stop:
            tag['noPlan']+=1
            if initial:
                final=initial[-1]
                tag['lastPending']+=int(final['age'])>=0
                tag['lastDelayed']+=int(final['delay'])>0
                tag['anyFailure']+=any(int(r['failures'])>0 for r in initial)
                tag['noRequest']+=not any(int(r['sought']) for r in initial)
        if int(line['port'])>0 and version==AFTER:
            line['inspect']=(standing+1,first+1 if first<stop else None,stop+1,
                         int(samples[stop-1]['age']),int(samples[stop-1]['delay']),
                         max(int(r['failures']) for r in samples[:stop]))

    audit_tracks(base,version,mode,table,inspect)
    assert not job
    for n,v in sorted(sets.items()):
        print(rate,version,mode,n,dict(v))
    issues=[(k,r['inspect']) for k,r in table.items() if 'inspect'in r]
    if issues:print('warp, dry/plan/port/age/delay/maxFailures',len(issues),issues[:16])
    return table


def compare(data):
    for plan,(rate,modes,versions) in PLANS.items():
        for mode in modes:
            tables=[report(data/plan,v,mode,rate) for v in versions]
            if len(tables)==2:print(rate,mode,paired(*tables))
            else:
                a=report(data/'normal',AFTER,mode,20)
                print('20 -> 88',mode,paired(a,tables[0]))


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--capture',type=Path)
    p.add_argument('--version',choices=(BEFORE,AFTER))
    p.add_argument('--plan',choices=PLANS)
    p.add_argument('--data',type=Path,default=DATA)
    o=p.parse_args()
    if o.capture:
        if not o.plan or not o.version:p.error('Use --plan and --version with --capture')
        record(o.data/o.plan,o.capture,o.plan,o.version)
        for m in PLANS[o.plan][1]:report(o.data/o.plan,o.version,m,PLANS[o.plan][0])
    else:compare(o.data)
