"""Recheck legacy movement, equipment and dimension suites against both release jars."""
from __future__ import annotations

import argparse
from collections import Counter, defaultdict
import csv
import gzip
import io
import json
from math import isfinite
from pathlib import Path
import re
import sys
from tempfile import TemporaryDirectory
from statistics import mean, median

from verify import AFTER, BEFORE, HERE, ROOT, expected, sha

PAPER = ROOT / 'tests/paper'
# speed imports the adjacent duel/run.py, not checks/run.py.
sys.path.insert(0, str(PAPER/'duel'))
import speed
sys.path.insert(0, str(PAPER/'checks'))
import regress

FOLDER = HERE/'regression'
VERSIONS = (BEFORE, AFTER)
TRACKS = ('pace', 'swim')
DIMENSIONS = ('home','archive','discover')
LAND = [k for k in regress.FIELD if k not in (*DIMENSIONS,'rough')]
NUMBER = re.compile(r'-?(?:\d+(?:\.\d+)?|\.\d+)(?:E-?\d+)?')


def export(src, out, version):
    """No server logs, world files, player data or UUIDs leave the sandbox."""
    digest = expected(version)
    assert not out.exists(), out
    with TemporaryDirectory(dir=out.parent) as tmp:
        tmp = Path(tmp)
        filed = {}
        for mode in regress.ALL:
            lab = src / mode
            for file in ('finished.sha256','tested.sha256' if mode in TRACKS else 'jar.sha256'):
                assert (lab/file).read_text(encoding='ascii').strip() == digest, (mode, file)
            name = mode + ('.txt.gz' if mode == 'rough' else '.csv.gz')
            f = tmp/name
            if mode in TRACKS:
                speed.export(lab, f, mode)
            else:
                text = ('watch.csv' if mode in regress.WATCH else
                        'adventure.txt' if mode == 'rough' else 'trials.csv')
                raw = (lab / text).read_bytes().replace(b'\r\n',b'\n')
                check_table(mode, raw)
                f.write_bytes(gzip.compress(raw, mtime=0))
            filed[mode] = dict(name=name, sha256=sha(f))
        manifest = dict(version=version, sha256=digest, files=filed)
        (tmp/'source.json').write_text(json.dumps(manifest,indent=2,sort_keys=True)+'\n', encoding='ascii')
        load(tmp, version)
        out.mkdir()
        for srcfile in sorted(tmp.iterdir()):
            srcfile.replace(out/srcfile.name)
        print('saved',version,len(filed),'suites')


def check_table(mode, raw):
    """Check the numerical schema of each field lane and limit the two human-readable probes."""
    assert len(raw)<4_000_000 and raw.endswith(b'\n') and all(b==10 or 32 <= b < 127 for b in raw)
    assert not re.search(rb'\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-|/Users/|\\|://|@', raw)
    stream = io.StringIO(raw.decode('ascii'))
    if mode == 'rough':
        stats = {}
        for line in stream:
            scene, *parts = line.strip().split(' | ')
            assert scene not in stats and scene in regress.FIELD[mode] and parts
            data = stats[scene] = {}
            for pair in parts:
                metric, number = pair.rsplit(' ',1)
                assert metric not in data and re.fullmatch(r'[a-zA-Z0-9% ./_()+-]+',metric)
                assert NUMBER.fullmatch(number) and isfinite(float(number))
                data[metric] = float(number)
        assert stats.keys() == set(regress.FIELD[mode])
        return stats

    reader = csv.DictReader(stream)
    header = reader.fieldnames
    assert header and len(set(header)) == len(header)
    assert all(re.fullmatch('[A-Za-z][A-Za-z0-9_]*',k) for k in header)
    if mode in regress.WATCH:
        assert header == ['probe','check','passed','result']
        records = list(reader)
        assert len(records) == regress.WATCH[mode]
        for row in records:
            assert row.keys()==set(header) and row['probe']==mode and row['passed']=='1' and row['check']
            assert len(row['check'])<500 and len(row['result'])<500
        return records

    assert header[:2] == ['scene','run']
    data = {}
    for row in reader:
        assert row.keys()==set(header)
        key = row.pop('scene'),int(row.pop('run'))
        assert key not in data and key[0] in regress.FIELD[mode]
        values = {}
        for field,s in row.items():
            if s in ('true','false'):
                values[field] = int(s=='true')
            elif s == '':
                values[field] = None
            else:
                assert NUMBER.fullmatch(s) and isfinite(float(s)), (mode,key,field,s)
                values[field] = float(s)
        data[key] = values
    assert set(data)=={(s,i) for s in regress.FIELD[mode] for i in range(4)}, mode
    return data


def load(d, version):
    meta = json.loads((d/'source.json').read_text(encoding='ascii'))
    assert meta['version'] == version and meta['sha256'] == expected(version)
    assert meta['files'].keys() == set(regress.ALL)
    result = {}
    for m, source in meta['files'].items():
        name = m+('.txt.gz' if m=='rough' else '.csv.gz')
        f = d/name
        assert source==dict(name=name, sha256=sha(f))
        if m in TRACKS:
            groups = speed.read_tracks(d,m)
            # Unlike field lanes, duel numbers all runs from 1 across scenes.
            scenes = (speed.run.PACE if m == 'pace' else speed.run.SWIM).split(',')
            assert {(s,i) for s,i,_ in groups} == {
                (s,j*3+offset) for j,s in enumerate(scenes) for offset in (1,2,3)
            }
            result[m] = groups
        else:
            result[m] = check_table(m,gzip.decompress(f.read_bytes()))
    return result


def counts(records, fields):
    return {k:sum(r.get(k,0) or 0 for r in records.values()) for k in fields.split()}


def course(records):
    first = lambda r: r['arrived'] >= 0 and not r['ports']
    reached = {k for k,r in records.items() if first(r)}
    return reached, {k for k,r in records.items() if any(r.get(c,0)>0 for c in
                    ('unsafe','burnTicks','lavaTicks','fallTicks','packFalls','packBurns','fallDamage','thermalDamage'))}


def compare(a, b, verbose=False):
    assert a.keys()==b.keys()
    for k in regress.WATCH:
        assert Counter(r['check'] for r in a[k]) == Counter(r['check'] for r in b[k]),k
    print('watch',sum(len(b[k]) for k in regress.WATCH),'per release')
    for k in TRACKS:
        assert a[k].keys()==b[k].keys()
    for scene,vals in b['rough'].items():
        print('adventure',scene,a['rough'][scene],'->',vals)
    for mode in DIMENSIONS:
        fields = 'unloaded arrived badState original earlyLoad tickets unsafe'
        print(mode,len(a[mode]),counts(a[mode],fields),'->',counts(b[mode],fields))
        if verbose:
            for k,row in b[mode].items():
                print(k,row)
    assert sorted(t for k in LAND if k!='atlas' for t in regress.FIELD[k])==sorted(regress.ROUTE.split())
    groups = [['atlas'],[m for m in LAND if m!='atlas']]
    if verbose:
        groups += [[m] for m in LAND if m!='atlas']
    for modes in groups:
        left,right=[{k:r for name in modes for k,r in rec[name].items()} for rec in (a,b)]
        assert left.keys()==right.keys() and len(left)==sum(len(regress.FIELD[m])*4 for m in modes)
        ka,ha=course(left)
        kb,hb=course(right)
        def describe(keys):return dict(sorted(Counter(k[0]for k in keys).items()))
        print('+'.join(modes),len(left),'arrivals without ports',len(ka),'->',len(kb),
              'new',describe(kb-ka),'lost',describe(ka-kb))
        print('hazard signals',len(ha),'->',len(hb),'new',describe(hb-ha),'lost',describe(ha-hb))
        fields = 'unsafe fallTicks fallDamage packFalls packBurns burnTicks lavaTicks ports packPorts lost wolfDamage'
        for records in (left,right):
            print('  ', counts(records,fields))
        if ka&kb:
            before,after=[[data[k]['arrived'] for k in ka&kb] for data in (left,right)]
            print(len(before),'paired arrivals (ticks)',round(mean(before),2),'->',round(mean(after),2))
        if verbose:
            for k in sorted((ka-kb)|(hb-ha)):
                print('check',k,left[k],right[k])


def pace(folder, tracks):
    # speed.ground(..., True) is the 3.50.0 no-bonus profile. Both
    # versions in this comparison have an existing +22% combat
    # movement attribute. Keep the actual path input factor at 1.
    speeds=speed.ground(folder, False)
    bonus=.22
    native=median(speeds['vanilla'])
    assert 3.94<native<3.99
    assert abs(median(speeds['input1.0'])-native)<.08
    assert abs(median(speeds['waterGuard'])-2)<.05
    fight=('base1','rush1','learn1','base4','rush4','learn4','transfer')
    for scene in fight:
        target=native*(1+bonus)**2
        assert abs(median(speeds[scene])-target)<.08, scene
    for (scene,trial,slot), series in tracks.items():
        if scene in fight or scene=='waterGuard':
            start=42 if scene=='transfer' else 3
            limit=.3*(1.0 if scene=='waterGuard' else 1+bonus)
            for r in series[start:]:
                assert r['factor']<=1.000001 and r['input']<=limit+.000001 and r['attribute']<=limit+.000001, (
                    folder,scene,trial,slot,r)
            assert any(abs(r['attribute']-limit)<.000001 for r in series[start:])
        if scene=='waterOwner':
            print('swimming owner',trial,'path ticks',sum(r['path'] for r in series),
                  'final gap',round(series[-1]['gap'],3),
                  'factor',round(max(r['factor'] for r in series),3))


def report(folder, verbose):
    a,b = [load(folder/version,version) for version in VERSIONS]
    for version,record in zip(VERSIONS,(a,b),strict=True):
        pace(folder/version,record['pace'])
        speed.water(folder/version, True)
    compare(a,b,verbose)


if __name__ == '__main__':
    if not __debug__: raise RuntimeError('Keep assertions enabled')
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--capture',type=Path)
    p.add_argument('--version',choices=VERSIONS)
    p.add_argument('--data',type=Path,default=FOLDER)
    p.add_argument('--verbose',action='store_true')
    args=p.parse_args()
    if args.capture:
        if not args.version: p.error('specify --version with --capture')
        args.data.mkdir(parents=True,exist_ok=True)
        export(args.capture,args.data/args.version,args.version)
    else:
        report(args.data,args.verbose)
