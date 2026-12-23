"""Check the public paired Paper samples and print attack and avoidance counts together."""
import argparse
import csv
from statistics import mean

from run import AUDIT, COUNTS, HEADER, HERE, PRESSURE, SCENES


ROOT = HERE.parents[1] / 'results'
SCHEDULE = {
    'guard': (SCENES, 12),
    'follow': ('blind,cut,cut4,abort,bank,bank4,bankturn,corner', 10),
    'realtime': ('bank4,bankturn,corner,cart,carttrigger,crystal,crystallow,cut4,archer,archer4', 1),
}


ADDITIONAL = {
    'pressure': (PRESSURE, 12),
    'repeat': ('flat,rim,trail,skirmish,shooter,pour,splash,sluice,icepath,scatter,fan,twin,stack', 24),
    'active': ('piston4,detour,snare,sand,edge,trail,shooter,skirmish,stack,twin,'
               'cache,drift,rose,blockade,pour,timed,shelf,brittle,icepath,cracking,iceguard', 1),
}


def load(version, name, release='3.49.2'):
    path = ROOT / release / version / (name + '.csv')
    if name in SCHEDULE or name in ADDITIONAL:
        scenes, count = (ADDITIONAL if name in ADDITIONAL else SCHEDULE)[name]
        keys, header = ['scene'], COUNTS if name in ADDITIONAL else HEADER
        expected = [(s,) for s in scenes.split(',') for _ in range(count)]
    else:
        plan = (HERE / (name + '.txt')).read_text(encoding='utf8')
        keys, header = AUDIT[:4], AUDIT
        expected = [(g, m, n, str(i)) for g, m, n, count in
                    (line.split() for line in plan.splitlines() if line.strip()) for i in range(int(count))]
    with path.open(newline='', encoding='utf8') as stream:
        reader = csv.DictReader(stream)
        rows = list(reader)
        if reader.fieldnames != header or [tuple(r[k] for k in keys) for r in rows] != expected:
            raise ValueError(f'{path} does not match the trial schedule')
    for i, row in enumerate(rows, 2):
        if None in row or None in row.values():
            raise ValueError(f'{path} line {i} has missing or extra fields')
        for k in header[len(keys):]:
            row[k] = int(row[k])
            if row[k] < (-1 if k in ('firstAfterTurn', 'freeze', 'toggle') else 0):
                raise ValueError(f'{path} line {i} has invalid {k}')
        if (row.get('missedCut') or row.get('mode') == 'trap' and row['freeze'] < 0 or
                name == 'visibility' and not row['blindTicks'] or name == 'switch' and row['toggle'] < 0):
            raise ValueError(f'{path} line {i} did not exercise the test')
        if name in ADDITIONAL:
            scene = row['scene']
            if (row['ports'] or row['firstAfterTurn'] > 120 or
                    row['cut'] != {'neck': 2, 'edge': 1}.get(scene, 0) or
                    row['shots'] != (6 if scene == 'shooter' else 0) or
                    row['cycles'] != (30 if scene in ('piston', 'piston4', 'wide', 'detour') else 0) or
                    scene in ('shelf', 'timed', 'sluice') and not row['pours'] or
                    scene in ('bluff', 'drybridge') and row['pours']):
                raise ValueError(f'{path} line {i} has an invalid trial or teleport')
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--release', choices=('3.49.1', '3.49.2'), default='3.49.2')
    release = parser.parse_args().release
    names = [*SCHEDULE, 'strict', 'visibility', 'switch']
    if release == '3.49.2':
        names.extend(ADDITIONAL)
    for version in (('3.49.0', '3.49.1') if release == '3.49.1' else ('3.49.1', '3.49.2')):
        data = {name: load(version, name, release) for name in names}
        print(version, sum(map(len, data.values())), 'trials')
        for name, rows in data.items():
            groups = {}
            for row in rows:
                key = row['scene'] if 'scene' in row else '/'.join(row[k] for k in AUDIT[:3])
                groups.setdefault(key, []).append(row)
            for key, group in groups.items():
                def total(*fields):
                    return sum(r[k] for r in group for k in fields)
                if name in ADDITIONAL:
                    hits = total('direct', 'sweep')
                    more = {k: total(k) for k in COUNTS[5:] if k != 'firstAfterTurn' and total(k)}
                    if key not in ('rose', 'brush', 'thorn', 'post', 'blockade', 'nearpost'):
                        first = [r['firstAfterTurn'] for r in group if r['firstAfterTurn'] >= 0]
                        more['resumed'] = len(first)
                        if first:
                            more['meanTicks'] = round(mean(first), 1)
                elif name in SCHEDULE:
                    hits = total('direct', 'sweep')
                    more = dict(arrows=total('arrows'), falls=total('falls'))
                    if key not in ('cut', 'cut4', 'abort', 'blind', 'carttrigger'):
                        more['resumed'] = sum(r['firstAfterTurn'] >= 0 for r in group)
                    if key.startswith('cart'):
                        more.update((k, total(k)) for k in ('idleZone', 'primedZone', 'fireZone', 'fastZone'))
                    if key.startswith('crystal'):
                        more.update((k, total(k)) for k in ('better', 'stale', 'worse', 'ignored'))
                else:
                    hits = total('damage')
                    more = {k: total(k) for k in ('heldHits', 'heldBites', 'heldDanger', 'blindTicks',
                                                  'blindBack', 'blindAmbush', 'residue') if total(k)}
                print(f'  {name}/{key} n={len(group)} hits={hits} bites={total("bites")} exposed={total("exposed")}',
                      *(f'{k}={v}' for k, v in more.items()))


if __name__ == '__main__':
    main()
