"""Audit the ordinary combat probes independently of the long patrol and survival trials."""
import argparse
from collections import Counter
import csv
from pathlib import Path
import re
from statistics import median

from guards import HERE, VERSIONS, check, fingerprint, save

SCENES = {
    'body': 'lure1 lure3 decoy1 decoy3 shove plain ledge ledge3',
    'range': 'seen1 wall1 near1 near3 far1 far3 gone1 gone3 back1 back3 walkNear1 walkNear3 walkFar1 walkFar3',
    'mobs': 'zombie1 zombie3 mortal1 mortal3',
    'ward': 'push1 push3 turn1 turn3 step1 step3 dodge1 dodge3',
    'defense': 'ownerWalk1 ownerWalk3 ownerSprint1 ownerSprint3 chaseSprint1 chaseSprint3 post1 post3',
}
MAPS = ('cliff', 'isle', 'lava')
BATCHES = ((0, 20), (20, 80))
TABLES = (*SCENES, 'reach', 'edge')


def read(path):
    with path.open(encoding='utf8', newline='') as f:
        return list(csv.DictReader(f))


def collect(scratch):
    tables = {k: [] for k in TABLES}
    for version in VERSIONS:
        digest = fingerprint(version)
        stamp = dict(version=version, hash=digest)
        folder = scratch / version

        def check_log(p):
            check((p / 'tested.sha256').read_text().strip().lower() == digest, p)
            log = (p / 'server.log').read_text(encoding='utf8', errors='replace')
            check('DUELCHECK version ' + version in log, p)
            return log

        for name in SCENES:
            p = folder / name
            log = check_log(p)
            if name == 'body':
                evidence = re.findall(r'DUELCHECK body bites (\d+) far (\d+) longer than vanilla (\d+)', log)
                check(len(evidence) == 1, p)
                bites, far, longer = evidence[0]
                tables['reach'].append(dict(**stamp, bites=bites, far=far, longer=longer))
            tables[name].extend(dict(**stamp, **row) for row in read(p / 'results.csv'))
        for begin, count in BATCHES:
            p = folder / f'edge-{begin}'
            for kind in MAPS:
                check('-Dknock=1' in check_log(p / f'{kind}-3'), p)
            rounds = read(p / 'all.csv')
            check(len(rounds) == 2 * len(MAPS) * count, p)
            for row in rounds:
                check(begin <= int(row['seed']) < begin + count, row)
                tables['edge'].append(dict(**stamp, **row))
    return tables


def audit(tables):
    for version in VERSIONS:
        digest = fingerprint(version)
        rows = {}
        for name, data in tables.items():
            check(all(r['version'] in VERSIONS for r in data), name)
            rows[name] = [r for r in data if r['version'] == version]
            check(all(r['hash'] == digest for r in rows[name]), name)
        for name, names in SCENES.items():
            group = rows[name]
            expected = Counter({k: 3 if name == 'body' else 6 for k in names.split()})
            check(Counter(r['scene'] for r in group) == expected, (name, version))
            check([int(r['run']) for r in group] == list(range(1, len(group)+1)), name)
            check(all(int(r['ports']) >= 0 and int(r['bites']) >= 0 for r in group), name)
        reach, = rows['reach']
        check(int(reach['bites']) == sum(int(r['bites']) for r in rows['body']), reach)
        check(int(reach['far']) == 0 and 0 <= int(reach['longer']) <= int(reach['bites']), reach)
        check(min(int(r['interval']) for r in rows['body'] if int(r['interval']) > 0) >= 18, version)
        check(all(int(r['bites']) == 0 for r in rows['range'] if r['scene'] == 'wall1'), version)
        for name in ('body', 'range'):
            for scene in ('lure1', 'lure3') if name == 'body' else ('far1', 'far3', 'gone1', 'gone3'):
                group = [r for r in rows[name] if r['scene'] == scene]
                print(version, scene, 'median X/held/empty/bites',
                      *(median(float(r[k]) for r in group) if k in group[0] else '-'
                        for k in ('farthest', 'held', 'empty', 'bites')))
        for name in ('defense', 'ward', 'mobs'):
            print(version, name, 'owner hits/wolf hits/bites',
                  *(sum(int(r[k]) for r in rows[name]) for k in ('ownerHits', 'wolfHits', 'bites')))
        expected = {arm + k + str(i): (k, i) for k in MAPS for arm in ('off', 'new')
                    for start, n in BATCHES for i in range(start, start+n)}
        for r in rows['edge']:
            check(expected.pop(r['scene'], None) == (r['kind'], int(r['seed'])), r)
            check(int(r['wolves']) == 3 and int(r['falls']) >= 0, r)
        check(not expected, expected)
        for k in MAPS:
            for arm in ('off', 'new'):
                group = [r for r in rows['edge'] if r['scene'].startswith(arm + k)]
                print(version, k, arm, 'rounds affected/events/hits/bites',
                      sum(int(r['falls']) > 0 for r in group), sum(int(r['falls']) for r in group),
                      *(sum(int(r[field + t]) for r in group for t in ('1','2')) for field in ('hits', 'bites')))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--collect', type=Path, help='parent of the two Paper output folders')
    parser.add_argument('--out', type=Path, default=HERE / 'checks')
    args = parser.parse_args()
    if args.collect:
        tables = collect(args.collect)
        audit(tables)
        args.out.mkdir(parents=True, exist_ok=True)
        for name, rows in tables.items():
            save(args.out, name, rows)
    tables = {k: read(args.out / (k + '.csv')) for k in TABLES}
    audit(tables)
    print(sum(len(rows) for k, rows in tables.items() if k != 'reach'), 'ordinary combat checks verified')


if __name__ == '__main__':
    main()
