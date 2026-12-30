"""Read synthetic bank trials. Never capture a log or an entity identifier."""
from __future__ import annotations
import csv
import gzip
import io
import json
from pathlib import Path
import re
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE.parent/'3.91.0'))
import verify
from corners import HEADER as QUEUE

SCHEMAS={
    'cape': {'cape':verify.HEADERS['course'], 'tracks':verify.HEADERS['tracks'], 'routes':QUEUE},
    'ford': {'ford':verify.HEADERS['course'], 'tracks':verify.HEADERS['tracks']},
}


def rows(raw,name):
    reader=csv.DictReader(io.StringIO(raw[name].decode('ascii')))
    assert reader.fieldnames==SCHEMAS[next(k for k in raw if k in SCHEMAS)][name].split(',')
    for row in reader:
        assert None not in row and None not in row.values()
        yield row


def read_source(mode,src,jar,version=None):
    schema=SCHEMAS[mode]
    stamp=json.loads((src/(mode+'.json')).read_text(encoding='ascii'))
    assert stamp['count'] in (4,8,12,16)
    assert stamp['rate'] in (20,70,88)
    expected=dict(count=stamp['count'],rate=stamp['rate'],offset=0,disabled=False,mode=mode,
                  sha256=verify.sha(jar))
    if 'warm' in stamp:expected['warm']=220
    assert stamp==expected
    assert (src/'jar.sha256').read_text().strip()==stamp['sha256']
    log=(src/'server.log').read_text(encoding='utf8',errors='replace')
    assert f'CHECKS_READY {mode} ' in log and f'CHECKS_OK {mode}' in log
    assert 'CHECKS_FAIL' not in log and 'ERROR]' not in log
    assert ('CHECKS_WARM 220' in log)==('warm' in stamp)
    if version:assert 'Enabling TrailFang v'+version in log
    raw={}
    for name,columns in schema.items():
        table=(src/f'check-{name}.csv').read_bytes().replace(b'\r\n',b'\n')
        assert table.startswith((columns+'\n').encode('ascii'))
        assert re.fullmatch(rb'[A-Za-z0-9_,\n-]+',table)
        assert not re.search(rb'[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-',table)
        raw[name]=table
    return stamp,raw


def series(mode,measure,data,rate,version,src=None,warm=False):
    jar=ROOT/'releases'/f'TrailFang-{version}.jar'
    path=data/str(rate)/version
    stamp=dict(count=8,rate=rate,offset=0,disabled=False,mode=mode,sha256=verify.sha(jar))
    if warm:stamp['warm']=220
    if src is not None:
        origin,items=read_source(mode,src,jar,version)
        assert origin==stamp
        measure(items,version,stamp)
        path.mkdir(exist_ok=False,parents=True)
        files={}
        for name,raw in items.items():
            file=path/f'{name}.csv.gz'
            file.write_bytes(gzip.compress(raw,compresslevel=6,mtime=0))
            files[name]=verify.sha(file)
        meta=dict(files=files,version=version,stamp=stamp)
        (path/'source.json').write_text(json.dumps(meta,indent=2,sort_keys=True)+'\n',encoding='ascii')
    meta=json.loads((path/'source.json').read_text(encoding='ascii'))
    assert meta['version']==version and meta['stamp']==stamp
    assert meta['files'].keys()==SCHEMAS[mode].keys()
    raw={}
    for name,digest in meta['files'].items():
        file=path/f'{name}.csv.gz'
        assert verify.sha(file)==digest
        raw[name]=gzip.decompress(file.read_bytes())
    return stamp,raw
