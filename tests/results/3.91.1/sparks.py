"""Separate waiting at the starting block from an actual mid-air hazard."""
from __future__ import annotations

import argparse
from collections import defaultdict
import csv
import gzip
import io
import json
import math
from pathlib import Path
import re
import statistics
import sys

HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[2]
sys.path.insert(0,str(HERE.parent/'3.91.0'))
from verify import sha

SCENES='WIDESPARK WIDEDRIP WIDECINDER WIDESTREAM'.split()
VERSIONS=('3.90.1','3.91.0','3.91.1')
TRACE='scene,run,tick,x,y,z,ground,path,follow,ask,pending,bad,failed,delay,way,flying,change,ports'
SCORES='scene,run,ports,firstPort,unsafe,portDistance,arrived,bites,firstBite,wolfHits,ownerHits,burnTicks,lavaTicks,fallTicks,lost,jumps,furthest,peak,wolfDamage,shots,struck,allyHits,breakSounds,whines,leaks,helped,self,guard,hazard,blocked,ownerHp,mateHp,travel,backTicks,lastMove,firstTarget,targetTicks,turned,packArrival,packPorts,packFalls,packBurns,release,airTicks,changedZ,thermalDamage,hover'
LANES=16


def capture(src,jar,version=None):
    assert (src/'jar.sha256').read_text().strip()==sha(jar)
    log=(src/'server.log').read_text(encoding='utf8',errors='replace')
    assert 'PROBE done' in log and 'ERROR]' not in log
    if version:assert 'Enabling TrailFang v'+version in log
    summary=(src/'trials.csv').read_bytes().replace(b'\r\n',b'\n')
    tag='APPROACH '
    trace=('\n'.join([TRACE]+[x.split(tag,1)[1]for x in log.splitlines() if tag in x])+'\n').encode('ascii')
    for blob in (summary,trace):
        assert re.fullmatch(rb'[-a-zA-Z0-9,.\n_]+',blob)
        assert not re.search(rb'[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-',blob)
    return {'scores':summary,'approach':trace}


def read(rows):
    scores={}
    seen=defaultdict(list)
    reader=csv.DictReader(io.StringIO(rows['scores'].decode('ascii')))
    assert reader.fieldnames==SCORES.split(',')
    for r in reader:
        assert None not in r and None not in r.values()
        key=r.pop('scene'),int(r.pop('run'))
        assert key not in scores
        values=scores[key]={k:float(v) for k,v in r.items() if v}
        assert all(math.isfinite(v) for v in values.values())
    assert scores.keys()=={(scene,i) for scene in SCENES for i in range(LANES)}
    reader=csv.DictReader(io.StringIO(rows['approach'].decode('ascii')))
    assert reader.fieldnames==TRACE.split(',')
    for r in reader:
        assert None not in r and None not in r.values()
        key=r.pop('scene'),int(r.pop('run'))
        assert key in scores
        for k,v in r.items():
            if k in ('ground','path','follow','ask','pending','flying'):
                assert v in ('true','false')
                r[k]=int(v=='true')
            elif k=='way':
                assert v in ('NONE','WALK','LEAP','HOP','DROP','CLIMB','SWIM','DIVE')
            elif k in ('x','y','z'):
                r[k]=float(v)
                assert math.isfinite(r[k])
            else:r[k]=int(v)
        seen[key].append(r)
    assert scores.keys()==seen.keys()
    for k,rs in seen.items():
        assert [r['tick'] for r in rs]==list(range(1,171)),(k,len(rs))
        q=scores[k]
        assert (q['shots'],q['ports'])==(rs[-1]['change'],rs[-1]['ports'])
        assert all(a['ports']<=b['ports'] for a,b in zip(rs,rs[1:]))
        stop=next((i for i,r in enumerate(rs) if r['ports']),len(rs))
        if stop<len(rs):assert stop+1==q['firstPort']
        prior=rs[:stop]
        def first(flag):return next((r['tick'] for r in prior if flag(r)),0)
        q['firstStep']=first(lambda r:math.hypot(r['x']-rs[0]['x'],r['z']-rs[0]['z'])>.10)
        q['firstSeek']=first(lambda r:r['ask'] or r['pending'])
        q['firstRoute']=first(lambda r:r['way']!='NONE')
        q['firstLaunch']=first(lambda r:r['flying'])
        q['firstChange']=first(lambda r:r['change'])
        q['queue']=sum(r['pending'] for r in prior[:(int(q['firstStep']) or stop)])
        q['unmoved']=int(not q['firstStep'])
        q['waiting']=int(not q['firstStep'] and bool(prior) and prior[-1]['pending'])
        q['rejections']=max((r['failed'] for r in prior),default=0)
        q['ready']=int(q['arrived']>=0 and not q['ports'])
        q['risk']=int(bool(q['burnTicks'] or q['lavaTicks'] or q['fallTicks'] or q['unsafe']))
        q['untested']=int(not q['shots'])
        if not q['firstStep']:assert not q['firstChange']
    return scores


def data(src,rate,version,root):
    path=root/str(rate)/version
    jar=ROOT/'releases'/f'TrailFang-{version}.jar'
    if src:
        tables=capture(src,jar,version)
        read(tables)
        path.mkdir(parents=True,exist_ok=False)
        checks={}
        for name,blob in tables.items():
            f=path/f'{name}.csv.gz'
            f.write_bytes(gzip.compress(blob,mtime=0))
            checks[name]=sha(f)
        meta=dict(jar=sha(jar),version=version,rate=rate,files=checks)
        (path/'source.json').write_text(json.dumps(meta,indent=2,sort_keys=True)+'\n',encoding='ascii')
    info=json.loads((path/'source.json').read_text(encoding='ascii'))
    assert info['version']==version and info['rate']==rate and info['jar']==sha(jar)
    assert info['files'].keys()=={'scores','approach'}
    raw={}
    for name,digest in info['files'].items():
        f=path/f'{name}.csv.gz'
        assert sha(f)==digest
        raw[name]=gzip.decompress(f.read_bytes())
    return read(raw)


def report(scores,label,details=False):
    for case in SCENES+['all']:
        part={k:v for k,v in scores.items() if k[0]==case or case=='all'}
        count=' '.join(f'{k}={sum(int(s[k]) for s in part.values())}' for k in
                       ('ready','ports','risk','unmoved','untested','waiting'))
        print(label,case,len(part),count,'median',
              {k:statistics.median([s[k] for s in part.values() if s[k]>0] or [None])
               for k in ('firstStep','firstSeek','firstRoute','firstChange','queue')})
    if details:
        print('scenario run seek step route change pending failed firstPort arrived risk')
        for k,r in sorted(scores.items()):
            print(*k,*[int(r[f]) for f in
                'firstSeek firstStep firstRoute firstChange queue rejections firstPort arrived risk'.split()])


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--data',type=Path,default=HERE/'sparks')
    cli.add_argument('--capture',type=Path)
    cli.add_argument('--version',choices=VERSIONS)
    cli.add_argument('--rate',type=int,choices=(20,88))
    cli.add_argument('--detail',action='store_true')
    cli.add_argument('--smoke',type=Path)
    cli.add_argument('--jar',type=Path)
    o=cli.parse_args()
    if o.smoke:
        if o.capture or not o.jar:cli.error('Use --smoke with --jar')
        report(read(capture(o.smoke,o.jar)),sha(o.jar)[:12],o.detail)
    else:
        if o.capture and not(o.version and o.rate):cli.error('--capture requires --version and --rate')
        for rate in ([o.rate] if o.rate else (20,88)):
            for v in ([o.version] if o.version else VERSIONS):
                report(data(o.capture,rate,v,o.data),(rate,v),o.detail)
