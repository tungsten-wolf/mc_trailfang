"""Audit the existing SeatProbe and repeat standing and seated owner pushes independently."""
import argparse
from collections import Counter
import csv
import gzip
import io
import json
from math import hypot
from pathlib import Path
import re
import sys

from verify import HERE, ROOT, BEFORE, AFTER, expected, sha

sys.path.insert(0,str(ROOT / 'tests/paper/watch'))
from checks import run

DATA=HERE / 'bumps'
VERSIONS=(BEFORE,AFTER)
FIELDS='reset contacts path ground x z beforeX beforeZ afterX afterZ before after'.split()
FIELDS.extend(f'{axis}{i}' for i in range(1,13) for axis in ('x','z'))
SEATS='BARE RESISTANT TWICE SNEAKING LEDGE WALL DIAGONAL BUILDING SHOVED MAGMA STANDING'.split()


def extract_seat(folder,version):
    # The pre-existing watch harness aborts before writing watch.csv on
    # even one failed check. Preserve those tests too. No raw logs shipped.
    text=(folder/'SeatProbe.log').read_text(encoding='utf-8',errors='replace')
    assert f'Enabling TrailFang v{version}' in text and 'PROBE done' in text and 'ERROR]' not in text
    evidence=re.findall(r'\[SeatProbe\] PROBE (ok|FAIL) ([A-Z]+): (.*)',text)
    assert [v[1] for v in evidence]==SEATS
    assert all(re.fullmatch(r'pushed -?[\d.]+, sideways [\d.]+, then moved [\d.]+, [\d.]+ from the old seat, y [\d.]+, (seated|standing)',v)
               for _,_,v in evidence)
    return evidence


def record_seats(data,version,sources):
    rows=[extract_seat(src,version) for src in sources]
    assert rows
    dest=data/version
    dest.mkdir(parents=True,exist_ok=True)
    file=dest/'standing.json'
    record=dict(version=version,attempts=rows)
    if file.exists():
        old=json.loads(file.read_text(encoding='ascii'))
        assert old['attempts']==json.loads(json.dumps(rows[:len(old['attempts'])]))
    file.write_text(json.dumps(record,indent=2)+'\n',encoding='ascii')
    print(version,'SeatProbe', [r[-1] for r in rows])


def parse(raw,seated=False):
    fields = FIELDS if not seated else FIELDS[:12]+['sneak','cancelled','loss']+FIELDS[12:]+['x65','z65','x270','z270','lastLoss']
    rows={}
    for line in csv.DictReader(io.StringIO(raw.decode('ascii'))):
        assert line['probe']==('BumpProbe-seat' if seated else 'BumpProbe') and line['passed']=='1'
        t,i=map(int,line['check'].split('_'))
        values=list(map(int,line['result'].split()))
        assert (t,i) not in rows and len(values)==len(fields)
        v=rows[t,i]=dict(zip(fields,values))
        assert v['contacts'] in (0,1)
        if seated:
            assert v['reset']==0 and v['sneak']==(t+i)%2
            assert v['contacts']==1 and v['cancelled']==1-v['sneak'],(t,i,v)
            assert v['lastLoss']==v['loss']==1000*v['sneak'],(t,i,v)
        else:
            assert v['reset']==(t+i)%2
        assert v['path'] in (0,1) and v['ground'] in (0,1)
        assert max(map(abs,values))<20000
    assert rows.keys()=={(t,i) for t in range(12)for i in range(8)}
    return rows


def capture(data,version,raw,paper,seated=False):
    out=raw.resolve()/version
    if seated:out=out/'seated'
    if paper and not (out/'watch.csv').is_file():
        run(paper.resolve(),ROOT / 'releases'/f'TrailFang-{version}.jar',out,cases={('BumpProbe-seat' if seated else 'BumpProbe'):96})
    assert (out/'jar.sha256').read_text().strip()==expected(version)
    trace=(out/'watch.csv').read_bytes().replace(b'\r\n',b'\n')
    parse(trace,seated)
    dest=data/version
    dest.mkdir(parents=True,exist_ok=True)
    file=dest/('seated.csv.gz' if seated else 'standing.csv.gz')
    assert not file.exists()
    file.write_bytes(gzip.compress(trace,mtime=0))
    (dest/('seated.json' if seated else 'source.json')).write_text(json.dumps(dict(version=version,jar=expected(version),trace=sha(file)),
                                               indent=2,sort_keys=True)+'\n',encoding='ascii')


def seated_report(data,version):
    root=data/version
    trace=root/'seated.csv.gz'
    assert json.loads((root/'seated.json').read_text())==dict(version=version,jar=expected(version),trace=sha(trace))
    rows=parse(gzip.decompress(trace.read_bytes()),True)
    for sneak in (0,1):
        part=[x for x in rows.values() if x['sneak']==sneak]
        assert len(part)==48
        c=Counter()
        for r in part:
            c['contacts']+=r['contacts']
            c['cancelled']+=r['cancelled']
            c['loss']+=r['loss']
            c['beforeMove']+=hypot(r['beforeX'],r['beforeZ'])>20
            c['offStart']+=hypot(r['x'],r['z'])>20
            c['positive']+=r['after']>r['before']
            c['x65']+=r['x65']>700
            c['side']+=abs(r['z65'])>=300
            c['drift']+=hypot(r['x270']-r['x65'],r['z270']-r['z65'])>=300
        print('BumpProbe-seat',version,'sneaking' if sneak else 'ordinary',len(part),dict(c))


def report(data,version,partial=False):
    d=data/version
    file=d/'standing.csv.gz'
    meta=json.loads((d/'source.json').read_text())
    assert meta==dict(version=version,jar=expected(version),trace=sha(file))
    rows=parse(gzip.decompress(file.read_bytes()))
    if not partial:
        seats=json.loads((d/'standing.json').read_text())
        assert seats['version']==version and seats['attempts']
        for j,run in enumerate(seats['attempts']):
            assert [k for status,k,_ in run]==SEATS
            assert all(status in ('ok','FAIL') for status,_,_ in run)
            print('SeatProbe',version,j+1,[k for status,k,_ in run if status=='FAIL'],run[-1][2])
    for reset in (0,1):
        part=[r for r in rows.values() if r['reset']==reset]
        assert len(part)==48
        metrics=Counter()
        for r in part:
            metrics['contact']+=r['contacts']
            metrics['path']+=r['path']
            metrics['movedBefore']+=hypot(r['beforeX'],r['beforeZ'])>20
            metrics['positiveImpulse']+=r['after']>r['before']
            metrics['first3Out']+=max(r['x'+str(t)]for t in (1,2,3))>700
            metrics['x9']+=r['x9']>700
            metrics['clear9']+=hypot(r['x9'],r['z9'])>700
            metrics['anyClear']+=max(hypot(r[f'x{t}'],r[f'z{t}']) for t in range(1,13))>700
        print('BumpProbe',version,'stopPath' if reset else 'free',len(part),dict(metrics))


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--data',type=Path,default=DATA)
    p.add_argument('--paper',type=Path)
    p.add_argument('--capture',type=Path)
    p.add_argument('--seated', action='store_true', help='Record the additional seated trial')
    p.add_argument('--seat',type=Path,nargs='+')
    p.add_argument('--version',choices=VERSIONS)
    o=p.parse_args()
    if o.paper and not o.capture:p.error('--paper needs --capture')
    if o.seat:
        if not o.version:p.error('--seat needs --version')
        record_seats(o.data,o.version,o.seat)
    if o.capture:
        for v in ([o.version]if o.version else VERSIONS):
            capture(o.data,v,o.capture,o.paper,o.seated)
            if o.seated:seated_report(o.data,v)
            else:report(o.data,v,True)
    elif not o.seat:
        for v in VERSIONS:
            if not o.seated:report(o.data,v)
            seated_report(o.data,v)
