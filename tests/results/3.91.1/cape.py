"""Check each wolf's ascent over a projecting river bank.

The first dry step already satisfies the ordinary six-block condition.
Use only supported ticks before the first teleport to count steps.
"""
from __future__ import annotations

import argparse
import hashlib
from pathlib import Path
import statistics
from course_io import HERE, read_source, rows, series, verify

VERSIONS = ('3.91.0','3.91.1')
SIZES = (1,3,6,12)
CASES = {depth+a+b for depth in ('shoal','pool')
         for a,cross in (('east',('north','south')),('west',('north','south')),
                         ('north',('east','west')),('south',('east','west'))) for b in cross}


def load_source(src,jar,version=None):
    return read_source('cape',src,jar,version)


def observations(data,rate,version,src=None,warm=False):
    return series('cape',measure,data,rate,version,src,warm)


def measure(raw,version,stamp,collect=None):
    count=stamp['count']
    data=verify.unique(rows(raw,'cape'),verify.key)
    assert data.keys()=={(case,rep,slot) for case in CASES for rep in range(count)
                         for slot in range(SIZES[rep%4])}
    queue={}
    for batch in verify.by_course(rows(raw,'routes'),260):
        for key,series in batch.items():
            assert key not in queue
            assert [int(t['tick']) for t in series]==list(range(1,261))
            for t in series:
                assert t['found'] in ('-','CLOSED','FOUND','LIMIT')
                assert int(t['age'])>=-1 and int(t['rounds']) in range(5)
                assert 0<=int(t['copies'])<=6 and 0<=int(t['waiting'])+int(t['running'])<=24
            queue[key]=series
    assert queue.keys()==data.keys()

    def inspect(key,r,track):
        assert int(r['n'])==SIZES[key[1]%4] and int(r['wetStart'])>0
        assert int(r['fall'])>=int(r['fallHits'])>=0
        assert int(track[-1]['py'])==74000
        end=next((i for i,t in enumerate(track) if int(t['port'])),len(track))
        clean=track[:end]
        grounded=[t for t in clean if t['land']=='1' and t['wet']=='0']
        for level in range(70,75):
            r['y'+str(level)]=next((int(t['tick']) for t in grounded if int(t['y'])==level*1000),0)
        r['plan']=next((int(t['tick']) for t in clean if t['trek']!='NONE'),0)
        r['nearTop']=next((int(t['tick']) for t in grounded if int(t['y'])>=73000),0)
        r['safe']=verify.arrive(r)
        r['advanced']=r['safe'] and bool(r['y71'])
        r['upper']=r['safe'] and bool(r['nearTop'])
        r['plateau']=r['safe'] and bool(r['y74'])
        r['atEnd']=r['safe'] and int(r['endY'])>=73000 and int(r['dry'])>0
        r['elapsed']=end
        r['owner']=hashlib.sha256(','.join(t['p'+q] for t in track for q in 'xyz').encode()).hexdigest()
        assert all(int(a['port'])<=int(b['port']) for a,b in zip(track,track[1:]))
        held=queue.pop(key)
        r['asked']=any(int(t['sought']) for t in held[:end])
        r['waiting']=max((int(t['age']) for t in held[:end]),default=-1)
        r['failed']=max((int(t['failures']) for t in held[:end]),default=0)
        if collect:collect(key,r,track,held)

    assert verify.verify_tracks(rows(raw,'tracks'),version,'cape',data,inspect)==260*len(data)
    assert not queue
    return data


def summary(pairs):
    values=list(pairs.values())
    q=verify.metrics(values)
    for key in ('y70','y71','y72','y73','y74','plan','asked','failed','advanced','upper','plateau','atEnd'):
        q[key]=sum(bool(r[key]) for r in values)
    q['endWet']=sum(r['endWet'] for r in values)
    q['meanWet']=round(q.pop('wet')/len(values),2)
    times=[r['nearTop'] for r in values if r['upper']]
    q['medianUpper']=statistics.median(times) if times else None
    return q


def report(data,label,detail=False):
    print(label,summary(data))
    if detail:
        for n in SIZES:
            for move in (False,True):
                cases={k:v for k,v in data.items() if int(v['n'])==n and (k[1]%8>=4)==move}
                if cases:print(label,n,'walk' if move else 'wait',summary(cases))


def paired(a,b):
    assert a.keys()==b.keys()
    assert all(a[k]['owner']==b[k]['owner'] for k in a)
    for name in ('safe','advanced','upper','plateau','atEnd'):
        print(name,*(sum(bool(t[k][name]) for k in a) for t in (a,b)),
              'gained/lost',*(sum(x[k][name] and not y[k][name] for k in a) for x,y in ((b,a),(a,b))))


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--data',type=Path)
    parser.add_argument('--warm',action='store_true',help='Use the separate 220 tick control')
    parser.add_argument('--capture',type=Path,help='The completed cape directory, with --routes')
    parser.add_argument('--version',choices=VERSIONS)
    parser.add_argument('--rate',type=int,choices=(20,88))
    parser.add_argument('--detail',action='store_true')
    parser.add_argument('--smoke',type=Path,help='Inspect a single preliminary run, without archiving it')
    parser.add_argument('--jar',type=Path,help='Required for --smoke')
    opts=parser.parse_args()
    if not __debug__:raise RuntimeError('Assertions must be on')
    if not opts.data:opts.data=HERE/('cape-warm' if opts.warm else 'cape')
    if opts.smoke:
        if not opts.jar or opts.capture:parser.error('Use --smoke with --jar only')
        stamp,raw=load_source(opts.smoke,opts.jar)
        report(measure(raw,'smoke',stamp),stamp['sha256'][:12],opts.detail)
        return
    if opts.capture and not (opts.rate and opts.version):parser.error('Specify --version and --rate')
    for rate in ([opts.rate] if opts.rate else [20,88]):
        results=[]
        for v in ([opts.version] if opts.version else VERSIONS):
            stamp,raw=observations(opts.data,rate,v,opts.capture,opts.warm)
            res=measure(raw,v,stamp)
            results.append(res)
            report(res,(rate,v),opts.detail)
        if len(results)==2:paired(*results)


if __name__=='__main__':
    main()
