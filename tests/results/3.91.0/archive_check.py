"""Verify the cold upgrade using only the numerical record for each original wolf."""
from __future__ import annotations

import argparse
import csv
import io
import gzip
import json
from pathlib import Path
from statistics import median

from verify import BEFORE, AFTER, HERE, sha, expected

DEFAULT = HERE/'restart'
FIELDS = ('group slot nether button attempts arrived elapsed owner name armor standing following '
          'maxTickets tickets').split()


def inspect(raw):
    source = csv.DictReader(io.StringIO(raw.decode('ascii')))
    assert source.fieldnames == FIELDS
    times = {}
    tickets = set()
    for row in source:
        assert set(row) == set(FIELDS)
        g,i = int(row['group']),int(row['slot'])
        assert (g,i) not in times
        assert row['nether'] == str(i%2==1).lower()
        for k in ('button','arrived','owner','name','armor','standing','following'):
            assert row[k]=='true', (g,i,k)
        assert row['tickets']=='0' and row['attempts']=='1'
        tickets.add(int(row['maxTickets']))
        t = int(row['elapsed'])
        assert 1<=t<3500
        times[g,i] = t
    assert times.keys()=={(g,i) for g in range(6) for i in range(12)}
    assert len(tickets)==1 and 1<=max(tickets)<=2
    by_group=[[times[g,i] for i in range(12)] for g in range(6)]
    # A single owner can transfer at most one wolf per two server ticks.
    for g in by_group:
        ordered=sorted(g)
        assert all(b-a>=2 for a,b in zip(ordered,ordered[1:]))
    return dict(n=len(times), owners=len(by_group), nether=len(times)//2, peak=max(tickets),
                first=min(times.values()), last=max(times.values()), middle=median(times.values()), groups=by_group)


def save(src, to=DEFAULT):
    for name,version in (('origin',BEFORE),('jar',AFTER)):
        assert (src/(name+'.sha256')).read_text(encoding='ascii').strip()==expected(version)
    for phase in ('archive','disabled','restore'):
        log=(src/(phase+'.log')).read_text(encoding='utf8',errors='replace')
        assert 'CHECKS_OK '+phase in log and 'CHECKS_FAIL' not in log and 'ERROR]' not in log
        assert 'Enabling TrailFang v'+(BEFORE if phase=='archive' else AFTER) in log
    raw=(src/'check-restore.csv').read_bytes().replace(b'\r\n',b'\n')
    inspect(raw)
    to.mkdir(parents=True,exist_ok=False)
    dest=to/'seats.csv.gz'
    dest.write_bytes(gzip.compress(raw,mtime=0))
    meta=dict(before=expected(BEFORE), after=expected(AFTER),
              limits=[0,2], sha256=sha(dest))
    (to/'source.json').write_text(json.dumps(meta,indent=2,sort_keys=True)+'\n',encoding='ascii')


def load(folder=DEFAULT):
    src=folder/'seats.csv.gz'
    meta=json.loads((folder/'source.json').read_text(encoding='ascii'))
    assert meta['sha256']==sha(src)
    assert meta['before']==expected(BEFORE) and meta['after']==expected(AFTER)
    assert meta['limits']==[0,2]
    return inspect(gzip.decompress(src.read_bytes()))


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--capture',type=Path)
    p.add_argument('--data',type=Path,default=DEFAULT)
    o=p.parse_args()
    if o.capture: save(o.capture,o.data)
    print(load(o.data))
