"""Compare swimming behind a moving owner while Paper or Trek steers.

These races have a submerged owner moving 0.20 blocks along X every tick.
They do not model combat, waiting ashore, the bank exit or the dive command.
"""
from __future__ import annotations
import argparse
from collections import Counter,defaultdict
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

VERSIONS=('3.90.1','3.91.0','3.91.1')
FIELDS={
    'pace':'scene run tick wolf x y z factor attribute input path ground gap bites ports'.split(),
    'swimmer':'run tick wet owner following running trek pending routed waiting order'.split(),
}
STEPS=122
COUNT=24


def check(data):
    records=defaultdict(dict)
    for name,header in FIELDS.items():
        f=csv.DictReader(io.StringIO(data[name].decode('ascii')))
        assert f.fieldnames==header
        for row in f:
            assert row.keys()==set(header) and None not in row.values()
            key=int(row.pop('run')),int(row.pop('tick'))
            item=records[key]
            for k,v in row.items():
                assert k not in item
                if k in ('wet','owner','following','running','pending','routed','waiting','path','ground'):
                    assert v in ('true','false')
                    item[k]=v=='true'
                elif k=='scene':
                    assert v=='waterOwner'
                    item[k]=v
                elif k=='trek':
                    assert v in ('NONE','WALK','END','HOP','SWIM','DROP','LEAP','CLIMB','DIVE')
                    item[k]=v
                else:
                    value=float(v)
                    assert math.isfinite(value) and abs(value)<100000
                    item[k]=value
    assert records.keys()=={(trial,t) for trial in range(1,COUNT+1) for t in range(STEPS)}
    groups={}
    for trial in range(1,COUNT+1):
        rows=groups[trial]=[records[trial,t] for t in range(STEPS)]
        for t,row in enumerate(rows):
            assert len(row)==sum(map(len,FIELDS.values()))-4
            assert not row['ports'] and not row['bites'] and not row['wolf']
            assert abs(row['attribute']-.30)<.00001
            assert 0<=row['factor']<=1.46401
            gap=math.dist((row['x'],row['y'],row['z']),(-8+.20*t,99.45,.5))
            assert abs(gap-row['gap'])<.002,(trial,t,gap,row['gap'])
            if t>3:assert row['wet'] and row['owner'],(trial,t,row)
        assert -22.6<rows[0]['x']<-22.2
    return groups


def collect(folder,jar,version=None):
    digest=sha(jar)
    assert (folder/'tested.sha256').read_text(encoding='ascii').strip()==digest
    log=(folder/'server.log').read_text(encoding='utf8',errors='replace')
    assert 'DUELCHECK done' in log and 'ERROR]' not in log
    if version:assert 'DUELCHECK version '+version in log
    data={}
    for name,columns in FIELDS.items():
        tag=f'DUELCHECK {name} '
        text=[s.split(tag,1)[1] for s in log.splitlines() if tag in s]
        data[name]=('\n'.join([','.join(columns),*text])+'\n').encode('ascii')
        assert re.fullmatch(rb'[0-9A-Za-z,_.\n-]+',data[name])
    return data


def extract(data,version,plan,src=None):
    jar=ROOT/'releases'/f'TrailFang-{version}.jar'
    target=data/plan/version
    if src:
        items=collect(src,jar,version)
        check(items)
        target.mkdir(parents=True,exist_ok=False)
        files={}
        for name,b in items.items():
            path=target/f'{name}.csv.gz'
            path.write_bytes(gzip.compress(b,mtime=0))
            files[name]=sha(path)
        stamp=dict(jar=sha(jar),plan=plan,version=version,files=files)
        (target/'source.json').write_text(json.dumps(stamp,indent=2,sort_keys=True)+'\n',encoding='ascii')
    meta=json.loads((target/'source.json').read_text(encoding='ascii'))
    assert meta['jar']==sha(jar) and meta['version']==version and meta['plan']==plan
    assert meta['files'].keys()==FIELDS.keys()
    raw={}
    for name,digest in meta['files'].items():
        path=target/f'{name}.csv.gz'
        assert sha(path)==digest
        raw[name]=gzip.decompress(path.read_bytes())
    return check(raw)


def describe(trials,label,detail=False):
    switches=Counter()
    rates=defaultdict(list)
    settings=defaultdict(list)
    spread=[]
    finals=[]
    for trial,rows in trials.items():
        finals.append(rows[-1]['gap'])
        spread.append(20*(rows[103]['x']-rows[56]['x'])/47)
        last=None
        for t in range(16,122):
            r=rows[t]
            step=(r['x']-rows[t-1]['x'])*20
            route=r['trek'] if r['trek']!='NONE' else 'native' if r['path'] else 'other'
            action=(route,round(r['factor'],3))
            if action!=last:
                switches[action]+=1
                last=action
            rates[route].append(step)
            settings[action].append(step)
        if detail:
            print(trial,'path',sum(r['path'] for r in rows),'water',sum(r['wet'] for r in rows),
                  'speed',round(spread[-1],3),'gap',round(finals[-1],3))
    def stats(xs):
        return tuple(round(f(xs),4) for f in (min,statistics.median,statistics.mean,max))
    print(label,len(trials),'min/median/mean/max, X per 20 ticks',stats(spread),'last gap',stats(finals),
          'gap>16',sum(v>16 for v in finals))
    for k,v in sorted(rates.items()):
        print('  steer',k,len(v),stats(v))
    for k,v in sorted(settings.items()):
        if len(v)>12:print('  state',k,'starts',switches[k],'ticks',len(v),'median',round(statistics.median(v),4))


def main():
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--data',type=Path,default=HERE/'swimming')
    cli.add_argument('--capture',type=Path)
    cli.add_argument('--version',choices=VERSIONS)
    cli.add_argument('--plan',choices=('sprint','live'))
    cli.add_argument('--detail',action='store_true')
    cli.add_argument('--smoke',type=Path)
    cli.add_argument('--jar',type=Path)
    o=cli.parse_args()
    if o.smoke:
        if o.capture or not o.jar:cli.error('Use --smoke with --jar')
        describe(check(collect(o.smoke,o.jar)),sha(o.jar)[:12],o.detail)
        return
    if o.capture and not(o.version and o.plan):cli.error('--capture requires --version and --plan')
    for speed in ([o.plan] if o.plan else ('sprint','live')):
        for v in ([o.version] if o.version else VERSIONS):
            describe(extract(o.data,v,speed,o.capture),(speed,v),o.detail)


if __name__=='__main__':
    main()
