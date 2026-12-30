"""Exercise real roster restores while other users hold all chunk tickets.

Only numerical records leave the temporary server. The queue is deliberately
saturated using two other existing chunks through TrailFang's ticket pool.
"""
from __future__ import annotations
import argparse
from collections import defaultdict
import csv
import io
import gzip
import json
from pathlib import Path
from statistics import median
import sys

HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[2]
sys.path.insert(0,str(HERE.parent/'3.91.0'))
from archive_check import FIELDS
from verify import sha

PLANS=(('3.91.0',220),('3.91.1',220),('3.91.1',660),('3.91.1',0))
INPUT='3.90.1'


def validate(data,delay):
    src=csv.DictReader(io.StringIO(data.decode('ascii')))
    assert src.fieldnames==FIELDS
    times={}
    peaks=set()
    missed=defaultdict(list)
    for row in src:
        assert set(row)==set(FIELDS)
        g,i=int(row['group']),int(row['slot'])
        assert (g,i) not in times and row['button']=='true'
        assert row['nether']==str(i%2==1).lower()
        assert row['tickets']=='0'
        peaks.add(int(row['maxTickets']))
        t=times[g,i]=int(row['elapsed'])
        if t:
            assert delay<=t<3500 and row['attempts']=='1'
            assert all(row[k]=='true' for k in ('arrived','owner','name','armor','standing','following'))
        else:
            assert row['attempts']=='0' and delay==220
            assert all(row[k]=='false' for k in ('arrived','standing','following'))
            assert all(row[k] in ('true','false') for k in ('owner','name','armor'))
            missed[g].append(i)
    assert times.keys()=={(g,i)for g in range(6)for i in range(12)}
    assert peaks=={2}
    results=sorted(t-delay for t in times.values() if t)
    assert results
    first=[]
    for g in range(6):
        stamps=sorted(times[g,i]for i in range(12)if times[g,i])
        assert stamps and all(b-a>=2 for a,b in zip(stamps,stamps[1:]))
        first.append(stamps[0]-delay)
    return dict(n=len(times),arrived=len(results),peak=max(peaks),missing=dict(missed),
                first=results[0],middle=median(results),last=results[-1],firstEach=first)


def capture(src,jar,delay):
    origin=sha(ROOT/'releases'/f'TrailFang-{INPUT}.jar')
    digest=sha(jar)
    assert (src/'origin.sha256').read_text().strip()==origin
    assert (src/'jar.sha256').read_text().strip()==digest
    for phase in ('archive','disabled','restore'):
        log=(src/(phase+'.log')).read_text(encoding='utf8',errors='replace')
        assert f'CHECKS_OK {phase}' in log and 'CHECKS_FAIL' not in log and 'ERROR]' not in log
        stamp=json.loads((src/(phase+'.json')).read_text())
        assert stamp['mode']==phase and stamp['sha256']==(origin if phase=='archive' else digest)
        assert stamp.get('hold',0)==(delay if phase=='restore' else 0)
        if phase=='restore' and delay:
            assert 'CHECKS_FREED '+str(delay) in log
            assert ('CHECKS_RETRIED 660' in log)==(delay==660)
    raw=(src/'check-restore.csv').read_bytes().replace(b'\r\n',b'\n')
    validate(raw,delay)
    return raw


def evidence(folder,version,delay,src):
    jar=ROOT/'releases'/f'TrailFang-{version}.jar'
    f=folder/(version+'-'+str(delay))
    meta={'jar':sha(jar),'version':version,'hold':delay,'limits':[0,2],
          'before':sha(ROOT/'releases'/f'TrailFang-{INPUT}.jar')}
    path=f/'groups.csv.gz'
    if src:
        raw=capture(src,jar,delay)
        f.mkdir(parents=True,exist_ok=False)
        path.write_bytes(gzip.compress(raw,mtime=0))
        rec=dict(meta,checksum=sha(path))
        (f/'source.json').write_text(json.dumps(rec,sort_keys=True,indent=2)+'\n',encoding='ascii')
    assert json.loads((f/'source.json').read_text())==dict(meta,checksum=sha(path))
    stats=validate(gzip.decompress(path.read_bytes()),delay)
    print(version,delay,stats)
    if version=='3.91.1':assert stats['arrived']==stats['n']


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Run with assertions')
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--data',type=Path,default=HERE/'tickets')
    cli.add_argument('--version',choices=('3.91.0','3.91.1'))
    cli.add_argument('--hold',type=int,choices=(0,220,660))
    cli.add_argument('--capture',type=Path)
    cli.add_argument('--smoke',type=Path)
    cli.add_argument('--jar',type=Path)
    o=cli.parse_args()
    if o.smoke:
        if not o.jar or o.hold is None or o.capture:cli.error('Use --smoke with --jar and --hold')
        print(sha(o.jar)[:12],o.hold,validate(capture(o.smoke,o.jar,o.hold),o.hold))
    else:
        if o.capture and (o.version,o.hold)not in PLANS:cli.error('One version and wait required')
        for v,n in PLANS:
            if o.version and o.version!=v or o.hold is not None and o.hold!=n:continue
            evidence(o.data,v,n,o.capture)
