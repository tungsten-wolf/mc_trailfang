"""Validate both sets of Paper runs. Keep numbers and scenario names only."""
import argparse
from collections import Counter
import hashlib
from pathlib import Path
import re
import shutil

import compare
import companions
from collect import read_csv, validate, write_csv

HERE = companions.MANIFEST.parent
VERSIONS = companions.VERSIONS
TABLES = {
    'field': 'trials.csv.gz', 'duel': 'duels.csv.gz', 'detail': 'duel-details.csv.gz',
    'timing': 'timing.csv.gz', 'adventure': 'adventure.csv', 'door': 'door.csv',
    'reach': 'reach.csv', 'sessions': 'servers.csv',
}


def field_batches():
    specs = read_csv(companions.MANIFEST)
    for row in read_csv(compare.MANIFEST):
        if row['set'] in companions.FIELD_REGRESSION:
            specs.append(dict(row, batch=row['set']))
    return specs


def collect(source, target, partial=False):
    data = {k: [] for k in TABLES}
    missing = []
    for version in VERSIONS:
        plugin = companions.ROOT / 'releases' / f'TrailFang-{version}.jar'
        digest = hashlib.sha256(plugin.read_bytes()).hexdigest()

        def folder(key):
            result = source(version, key)
            if not (result / 'jar.sha256').exists():
                missing.append((version, key))
                return None
            if (result / 'jar.sha256').read_text().strip() != digest:
                raise ValueError(f'JAR mismatch in {result}')
            return result

        def record(path, key, suite, count):
            paper = validate(path, version, digest, duel=suite == 'duel')
            data['sessions'].append(dict(version=version, batch=key, suite=suite,
                                         paper=paper, rows=count, sha256=digest))

        def add(table, key, rows):
            data[table].extend(dict(version=version, batch=key, **row) for row in rows)

        for spec in field_batches():
            key = spec['batch']
            path = folder(key)
            if path is None:
                continue
            n = int(spec['repeat']) * int(spec['cycles'])
            first = int(spec.get('offset', 0))
            rows = read_csv(path / 'trials.csv')
            scenes = spec['scenes'].split(',')
            expected = {(name, i) for name in scenes for i in range(first, first + n)}
            if {(row['scene'], int(row['run'])) for row in rows} != expected or len(rows) != len(expected):
                raise ValueError(f'Incomplete trials or duplicate IDs in {path}')
            record(path, key, 'field', len(rows))
            add('field', key, rows)
            if key.startswith('normal'):
                samples = read_csv(path / 'timing.csv')
                if {r['scene'] for r in samples} != set(scenes):
                    raise ValueError(f'Missing timing data in {path}')
                add('timing', key, samples)
        for i, expected in enumerate(compare.ADVENTURE):
            key = f'adventure{i}'
            path = folder(key)
            if path is None:
                continue
            lines = (path / 'adventure.txt').read_text(encoding='utf8').splitlines()
            if sorted(x.split()[0] for x in lines) != sorted(expected.split(',')):
                raise ValueError(f'Adventure scene mismatch in {path}')
            record(path, key, 'adventure', len(lines))
            for line in lines:
                scene, *items = line.split(' | ')
                for item in items:
                    label, value = item.rsplit(' ', 1)
                    float(value)
                    add('adventure', key, [dict(scene=scene, metric=label, mean=value)])
        for key in (*companions.DUELS, 'pvpdoor'):
            path = folder(key)
            if path is None:
                continue
            if key == 'pvpdoor':
                rows = read_csv(path / 'all.csv')
                path = path / 'door-3'
            else:
                rows = read_csv(path / 'results.csv')
            if not rows:
                raise ValueError(f'Empty results in {path}')
            record(path, key, 'duel', len(rows))
            log = (path / 'server.log').read_text(encoding='utf-8', errors='replace')
            match = re.findall(r'DUELCHECK body bites (\d+) far (\d+) longer than vanilla (\d+)', log)
            if len(match) != 1:
                raise ValueError(f'Missing reach result in {path}')
            bites, far, longer = match[0]
            add('reach', key, [dict(bites=bites, far=far, longerThanVanilla=longer)])
            add('duel', key, [dict(row=i, **r) for i, r in enumerate(rows)])
            if key == 'pvpdoor':
                names = 'scene,wolves,seed,firstCross,untilHalf,untilAll,singleCrossings,totalCrossings,aloneTicks'.split(',')
                crossings = [dict(zip(names, line.split(','), strict=True))
                             for line in re.findall(r'DUELCHECK door ([\w,.-]+)', log)]
                if len(crossings) != 24 or {int(r['seed']) for r in crossings} != set(range(24)):
                    raise ValueError(f'Door measurement incomplete in {path}')
                add('door', key, crossings)
            for name in ('coverage', 'exposure', 'footwork', 'sword', 'windows'):
                table = path / (name + '.csv')
                if table.exists():
                    add('detail', key, [dict(metric=name, **r) for r in read_csv(table)])

    if partial:
        for v in VERSIONS:
            print(v, 'pending', *[k for version, k in missing if version == v])
        return
    if missing:
        raise ValueError(f'Missing results {missing}')
    # Adventure output has one line per scenario. Optional metrics appear
    # only when the event is observed. Match scenes, not the number of fields.
    for key in ('field', 'duel', 'door'):
        samples = [Counter((r['batch'], r['scene']) for r in data[key] if r['version'] == v) for v in VERSIONS]
        if samples[0] != samples[1]:
            raise ValueError(f'Unmatched {key} samples {samples[0] - samples[1]}, {samples[1] - samples[0]}')
    target.mkdir(parents=True, exist_ok=True)
    for key, rows in data.items():
        write_csv(target / TABLES[key], rows)
        print(key, len(rows))
    for name in ('batches.csv', 'trace-change.csv'):
        if target.resolve() != HERE:
            shutil.copyfile(HERE / name, target / name)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('out', type=Path, help='Run tree created by companions.py')
    parser.add_argument('target', type=Path, help='Fresh directory for the measurements')
    parser.add_argument('--check', action='store_true', help='Check completed batches without writing')
    opt = parser.parse_args()
    if opt.target.exists() and not opt.check:
        parser.error('Use a fresh output directory')
    collect(lambda version, key: opt.out / version / key, opt.target, opt.check)
