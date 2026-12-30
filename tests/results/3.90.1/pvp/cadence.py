"""Matched diagnostic tick windows on G01, with two builds run serially.
This is a short synthetic workload. See wilderness/duration.py for 20 TPS
field measurements and fights against a second pack.
"""
from argparse import ArgumentParser
from collections import defaultdict
from itertools import product
from math import ceil
from pathlib import Path
from statistics import median
import csv, json, runpy, subprocess, sys

from freeze import HERE, RUNNER, digest, read, writer

DATA = HERE / 'cadence'
VERSIONS = {'base':'3.90.0', 'candidate':'3.90.1'}
ROUNDS = 4
CYCLES = 3
SPAN = 540
SKIP = 40
TEAMS = (6,12)
SCENES = [f'FLOOD_PLAIN_KITE_{style}_{n}_PLATE'
          for n in TEAMS for style in ('DRY','STREAM','CYCLE')]
ARGS = ['g01','--jobs','1','--n','1','--cycles',str(CYCLES),'--timing','--rate','60','--sizes','6,12']


def order():
    for i in range(ROUNDS):
        for j, label in enumerate(list(VERSIONS)[::(-1 if i % 2 else 1)]):
            yield i, label, j == 0


def identity(label):
    return json.loads((HERE / label / 'origin.json').read_text())['jar']


def capture(p, i, label, first):
    name = f'{i}-{label}'
    folder = p.raw / name
    out = folder / 'g01'
    jar = p.releases / f'TrailFang-{VERSIONS[label]}.jar'
    assert digest(jar) == identity(label)
    if not out.exists():
        subprocess.run([sys.executable,'-Bu',p.runner,p.paper,jar,folder,*ARGS],check=True)
    assert (out / 'jar.sha256').read_text().strip() == identity(label)
    log = (out / 'server.log').read_text(encoding='utf8',errors='replace')
    assert 'PROBE done' in log and 'PROBE FAIL' not in log and 'ERROR]' not in log
    meta = dict(jar=identity(label), first=first, args=ARGS, label=label, round=i,
                trials=digest(out/'trials.csv'),timing=digest(out/'timing.csv'))
    trials = list(read(out / 'trials.csv'))
    raw = list(read(out / 'timing.csv'))
    safe = ['scene','run','t','result','team','policy','duty']
    data = DATA / name
    data.mkdir(exist_ok=True,parents=True)
    for path, records, keys in [('stops',trials,safe), ('ticks',raw,['cycle','scene','tick','aiNanos','serverNanos'])]:
        target = data / f'{path}.csv.gz'
        if target.exists():
            assert list(read(target)) == [{k:r[k] for k in keys} for r in records]
        else:
            with writer(target, keys) as w:
                w.writerows([[r[k] for k in keys] for r in records])
        meta[path] = digest(target)
    source = data / 'source.json'
    if source.exists():
        assert json.loads(source.read_text()) == meta
    else:
        source.write_text(json.dumps(meta,indent=2)+'\n')
    print('captured', name, flush=True)


def check(folder, i, label, first):
    meta = json.loads((folder / 'source.json').read_text())
    assert (meta['label'],meta['round'],meta['first'],meta['args']) == (label,i,first,ARGS)
    assert meta['jar'] == identity(label)
    for k in ('ticks','stops'):
        assert digest(folder / f'{k}.csv.gz') == meta[k]
    stops = {}
    for r in read(folder/'stops.csv.gz'):
        key = (int(r['run']),r['scene'])
        assert key not in stops and r['duty']=='GUARD' and r['result'] in ('LIMIT','OWNER','FOE','PACK')
        assert r['scene'] == f"FLOOD_PLAIN_KITE_{r['policy']}_{r['team']}_PLATE"
        stops[key]=int(r['t'])
        assert 1 <= stops[key] <= SPAN
    phases = list(product(range(CYCLES), SCENES))
    assert set(stops)==set(phases)
    ticks = defaultdict(list)
    for r in read(folder/'ticks.csv.gz'):
        key = int(r['cycle']),r['scene']
        pair = int(r['serverNanos']),int(r['aiNanos'])
        assert pair[0]>0 and pair[1]>=0
        assert key in stops and int(r['tick'])==len(ticks[key])+1
        ticks[key].append(pair)
    assert list(ticks) == phases and all(len(v)==SPAN for v in ticks.values())
    return stops, ticks


def summary(pairs):
    result = [len(pairs)]
    for j in range(2):
        x = sorted(p[j] for p in pairs)
        result.extend(f'{z/1e6:.4f}' for z in (median(x), x[ceil(.95*len(x))-1], max(x)))
    return result+[sum(x[0]>=50_000_000 for x in pairs)]


def report():
    all_runs = {}
    for i,label,first in order():
        all_runs[i,label] = check(DATA/f'{i}-{label}',i,label,first)
    groups = defaultdict(list)
    cases = []
    for i,cycle,scene in product(range(ROUNDS),range(CYCLES),SCENES):
        key = cycle,scene
        end = min(all_runs[i,label][0][key] for label in VERSIONS)
        # Omit the first cycle (JIT), load-in ticks, and all post-fight time.
        if not cycle or end<=SKIP+1:
            continue
        for label in VERSIONS:
            sample = all_runs[i,label][1][key][SKIP:end-1]
            assert len(sample)==end-SKIP-1
            cases.append([i,cycle,scene,label,SKIP+1,end-1,*summary(sample)])
            groups[scene,label].extend(sample)
    assert set(groups)==set(product(SCENES,VERSIONS))
    columns='count serverMedian serverP95 serverMax aiMedian aiP95 aiMax server50'.split()
    print('scene version', *columns)
    for k,v in groups.items():
        print(*k, *summary(v))
    return ['round','cycle','scene','version','start','last',*columns],cases


def main():
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('--runner',type=Path,default=RUNNER)
    parser.add_argument('--paper',type=Path)
    parser.add_argument('--raw',type=Path)
    parser.add_argument('--releases',type=Path,default=HERE.parents[3]/'releases')
    parser.add_argument('--write',action='store_true')
    p=parser.parse_args()
    if not __debug__: parser.error('enable assertions')
    assert dict(runpy.run_path(str(p.runner))['plans'](TEAMS))['g01']==SCENES
    if p.raw:
        if not p.paper:parser.error('--raw requires --paper')
        for args in order():
            capture(p,*args)
    header,cases=report()
    dest=DATA/'paired.csv.gz'
    if p.write:
        with writer(dest,header) as w:w.writerows(cases)
    assert list(read(dest))==[dict(zip(header,map(str,x)))for x in cases]


if __name__=='__main__':
    main()
