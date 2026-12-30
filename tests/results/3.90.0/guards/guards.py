"""Verify Paper patrol probes and paired mortal combat rounds. No server needed to replay the tables."""
from collections import defaultdict
from pathlib import Path
import argparse
import csv
import hashlib
import json
import sys
from fixed import FIXED_SHA

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
sys.path.insert(0, str(ROOT / 'tests/paper/watch'))
import patrol

VERSIONS = ('3.89.0', '3.90.0')
FIXED = 'fixed500'
PATROLS = (VERSIONS[0], FIXED, VERSIONS[1])
GAMES = {'none': ('human', 'rebirth'), 'iron': ('human', 'rebirth'),
         'diamond': ('human', 'open', 'dash'), 'best': ('human', 'work', 'rebirth')}
SIZE = 32
EXTRA = {'diamond': ('dash',), 'best': ('work',)}
SQUAD = 3
FILES = ('pursuit', 'recall', 'positions', 'combat', 'control', 'extra')
STRINGS = {'scene', 'result', 'gear', 'map', 'version', 'hash'}


def fingerprint(version):
    if version == FIXED:
        return FIXED_SHA
    file = ROOT / f'releases/TrailFang-{version}.jar'
    record = file.with_name(file.name + '.sha256')
    digest = record.read_text(encoding='utf8').split()[0].lower()
    if file.is_file() and hashlib.sha256(file.read_bytes()).hexdigest() != digest:
        raise ValueError(file)
    return digest


def check(flag, message):
    if not flag:
        raise ValueError(message)


def load_games(folder, gear, kind, digest, seeds=range(SIZE), control=False):
    arena = folder / f'{kind}-{SQUAD}'
    check((arena / 'tested.sha256').read_text().strip() == digest, arena)
    settings = arena / 'guard-settings.yml'
    if control:
        check(settings.read_text(encoding='ascii').splitlines() ==
              ['settings-version: 53', 'combat:', '  guard-skirmish: false'], arena)
    else:
        check(not settings.exists(), arena)
    bouts, ends, margins = {}, {}, {}
    for line in (arena / 'server.log').read_text(encoding='utf8', errors='replace').splitlines():
        for key, series, n in [('DUELCHECK result ', bouts, 20), ('DUELCHECK mortal ', ends, 9),
                               ('DUELCHECK margin ', margins, 3)]:
            if key not in line:
                continue
            row = line.split(key)[1].split(',')
            check(len(row) == n and row[0] not in series, row)
            series[row[0]] = row
    check(set(bouts) == set(ends) == set(margins) == {f'new{kind}{n}' for n in seeds}, arena)
    for seed in seeds:
        name = f'new{kind}{seed}'
        r, e = bouts[name], ends[name]
        check(r[1:4] == [str(seed), kind, str(SQUAD)] and e[1:4] == [kind, str(SQUAD), str(seed)], name)
        yield dict(gear=gear, map=kind, seed=seed, wolves=SQUAD, result=e[4], ticks=int(e[5]),
                   dead=SQUAD-int(e[6]), hp=float(e[7]), ore=int(e[8]) if kind == 'work' else 0,
                   revivals=int(e[8]) if kind == 'rebirth' else 0, meals=int(e[8]) if kind not in ('rebirth','work') else 0,
                   direct=int(r[4])+int(r[7]), sweep=int(r[5])+int(r[8]), bites=int(r[6])+int(r[9]),
                   rear=int(r[10]), entries=int(r[11]), solo=int(r[12]), stuck=int(r[13]), ports=int(r[16]),
                   axisMax=float(margins[name][1]), below=float(margins[name][2]))


def collect(version, path, control=None):
    before = version == VERSIONS[0]
    digest = fingerprint(version)
    tables = {k: [] for k in FILES}
    stamp = dict(version=version, hash=digest)
    for group, (probe, duration, _) in patrol.TESTS.items():
        if version == FIXED and group == 'return':
            continue
        home = path(group)
        raw = patrol.read_group(home, group, digest, before, version == FIXED)
        for scene, row in raw.items():
            tables['recall' if group == 'return' else 'pursuit'].append(dict(**stamp, scene=scene, **row))
        if group != 'return':
            for line in (home / (probe + '.log')).read_text(encoding='utf8', errors='replace').splitlines():
                if ' ROUTE ' not in line:
                    continue
                scene, t, i, x, y, z, valid, sitting, actor = line.split(' ROUTE ')[1].split()
                check(scene in raw and 0 <= int(t) <= duration and valid == 'true', line)
                tables['positions'].append(dict(version=version, scene=scene, tick=int(t), wolf=int(i),
                        x=float(x), y=float(y), z=float(z), sitting=int(sitting == 'true'), player=float(actor)))
    if version == FIXED:
        return tables
    for gear, kinds in GAMES.items():
        home = path(gear)
        batches = [(home, range(SIZE))]
        if (home / 'continued').is_dir():
            batches = [(home, range(SIZE // 2)), (home / 'continued', range(SIZE // 2, SIZE))]
        for kind in kinds:
            for folder, seeds in batches:
                for row in load_games(folder, gear, kind, digest, seeds):
                    tables['combat'].append(dict(**stamp, **row))
            if control is not None:
                for row in load_games(control(gear), gear, kind, digest, control=True):
                    tables['control'].append(dict(**stamp, skirmish=0, **row))
            if kind in EXTRA.get(gear, ()):
                for row in load_games(path('extra-' + gear), gear, kind, digest, range(SIZE, 2*SIZE)):
                    tables['extra'].append(dict(**stamp, **row))
    return tables


def validate(tables):
    expected_cases = {k for group, (_, _, names) in patrol.TESTS.items() if group != 'return'
                      for k in names.split(',')}
    for version in PATROLS:
        digest = fingerprint(version)
        positions = defaultdict(dict)
        for p in tables['positions']:
            check(p['version'] in PATROLS, p)
            if p['version'] != version:
                continue
            series = positions[p['scene']]
            key = p['tick'], p['wolf']
            check(key not in series and p['sitting'] in (0, 1), p)
            series[key] = p['x']
        check(set(positions) == expected_cases, version)
        for group, (_, duration, scenarios) in patrol.TESTS.items():
            if version == FIXED and group == 'return':
                continue
            table = 'recall' if group == 'return' else 'pursuit'
            cases = scenarios.split(',')
            for scene in cases:
                rec, = (r for r in tables[table] if r['version'] == version and r['scene'] == scene)
                check(rec['hash'] == digest, rec)
                patrol.verify(group, scene, rec, version == VERSIONS[0], version == FIXED)
                if table == 'pursuit':
                    expected = {(t, i) for t in range(0, duration+1, 100) for i in range(rec['wolves'])}
                    check(set(positions[scene]) == expected, (version, scene, len(positions[scene])))
                    check(all(abs(x) <= rec['max']+.02 for x in positions[scene].values()), rec)
        if version != FIXED:
            validate_games(tables['combat'], version, digest)
            validate_games(tables['extra'], version, digest, EXTRA, range(SIZE, 2*SIZE))
    validate_games(tables['control'], VERSIONS[1], fingerprint(VERSIONS[1]))
    check(all(r['skirmish'] == 0 for r in tables['control']), 'wrong control settings')
    check(len(tables['recall']) == 20 and len(tables['pursuit']) == 93, 'bad patrol record count')
    rounds = sum(map(len, GAMES.values())) * SIZE
    check(len(tables['combat']) == len(VERSIONS) * rounds and len(tables['control']) == rounds
          and len(tables['extra']) == len(VERSIONS) * SIZE * sum(map(len, EXTRA.values())),
          'bad round count')


def validate_games(rows, version, digest, games=GAMES, seeds=range(SIZE)):
    actual = set()
    for row in rows:
        if row['version'] != version:
            continue
        key = row['gear'], row['map'], row['seed']
        check(key not in actual and row['hash'] == digest, row)
        check(0 < row['ticks'] <= 1600 and 0 <= row['dead'] <= row['wolves'] == SQUAD, row)
        check(row['result'] in ('wolves', 'player', 'none') and row['ports'] >= 0, row)
        # All of these fights take place on level ground. Fail on a platform
        # exit even if the wolf died without a teleport.
        check(0 < row['axisMax'] < 47 and row['below'] == 0, row)
        # The original rounds and the toggle control are no-port checks.
        # In the independent follow-up, surface all displacements, including
        # legitimate rescues, instead of selecting only rounds without them.
        if games is EXTRA and row['ports']:
            print('Additional battle with a teleport', version, key, row['ports'])
        else:
            check(row['ports'] == 0, row)
        check((row['result'] == 'player') == (row['dead'] == SQUAD), row)
        check(row['result'] != 'none' or row['ticks'] == 1600, row)
        check(all(row[k] >= 0 for k in ('direct','sweep','bites','ore','revivals','meals','hp')), row)
        actual.add(key)
    check(actual == {(g, k, s) for g in games for k in games[g] for s in seeds}, version)


def save(folder, name, rows):
    with (folder / (name + '.csv')).open('w', encoding='utf8', newline='') as f:
        writer = csv.DictWriter(f, rows[0].keys(), lineterminator='\n')
        writer.writeheader()
        writer.writerows(rows)


def read(folder):
    def typed(k, v):
        return v if k in STRINGS else float(v) if '.' in v else int(v)

    tables = {}
    for name in FILES:
        with (folder / (name + '.csv')).open(encoding='utf8', newline='') as f:
            tables[name] = [{k: typed(k, v) for k, v in row.items()} for row in csv.DictReader(f)]
    return tables


def summary(rows, versions=VERSIONS, combinations=GAMES):
    for gear, kinds in combinations.items():
        for kind in (*kinds, 'all'):
            for version in versions:
                games = [r for r in rows if r['gear'] == gear and r['version'] == version and
                         (kind == 'all' or r['map'] == kind)]
                count = lambda field: sum(g[field] for g in games)
                yield dict(version=version, gear=gear, map=kind, rounds=len(games), dead=count('dead'),
                           deathsIn=sum(r['dead'] > 0 for r in games), wins=sum(r['result'] == 'wolves' for r in games),
                           wiped=sum(r['dead'] == SQUAD for r in games), timeouts=sum(r['result'] == 'none' for r in games),
                           received=count('direct')+count('sweep'), direct=count('direct'), sweep=count('sweep'),
                           bites=count('bites'), ore=count('ore'), revivals=count('revivals'), ticks=count('ticks'),
                           ports=count('ports'))


def build(folder, sources=None, html=None, control=None, fixed=None):
    if sources:
        check(control is not None and fixed is not None, 'missing control games or fixed-distance probes')
        versions = [collect(v, source, control if v == VERSIONS[1] else None)
                for v, source in zip(VERSIONS, sources, strict=True)]
        versions.append(collect(FIXED, fixed))
        tables = {k: [row for version in versions for row in version[k]] for k in FILES}
        validate(tables)
        folder.mkdir(parents=True, exist_ok=True)
        for name in FILES:
            save(folder, name, tables[name])
    tables = read(folder)
    validate(tables)
    tables['summary'] = list(summary(tables['combat']))
    save(folder, 'summary', tables['summary'])
    tables['off'] = list(summary(tables['control'], VERSIONS[1:]))
    save(folder, 'control-summary', tables['off'])
    save(folder, 'extra-summary', [r for r in summary(tables['extra'], combinations=EXTRA) if r['map'] != 'all'])
    if html:
        data = json.dumps({k:[{x:y for x,y in r.items() if x != 'hash'} for r in rows]
                           for k, rows in tables.items() if k != 'control'}, separators=(',', ':'), allow_nan=False)
        template = (HERE / 'view.template.html').read_text(encoding='utf8')
        check(template.count('__TABLES__') == 1, 'bad template')
        html.write_text(template.replace('__TABLES__', data), encoding='utf8')
    print('Patrol and combat data verified', {k:len(v) for k,v in tables.items()})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--collect', type=Path, nargs=2, metavar=('OLD','NEW'))
    parser.add_argument('--control', type=Path, help='3.90.0 battles with guard-skirmish disabled')
    parser.add_argument('--fixed', type=Path, help='patrol probes with the 500-block control')
    parser.add_argument('--out', type=Path, default=HERE)
    parser.add_argument('--html', type=Path)
    args = parser.parse_args()
    sources = [p.joinpath for p in args.collect] if args.collect else None
    if bool(args.collect) != bool(args.control) or bool(args.collect) != bool(args.fixed):
        parser.error('--collect, --fixed and --control must be used together')
    build(args.out, sources, args.html, args.control.joinpath if args.control else None,
          args.fixed.joinpath if args.fixed else None)


if __name__ == '__main__':
    main()
