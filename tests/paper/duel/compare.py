"""Check the public paired Paper samples and print attack and avoidance counts together."""
import csv
from pathlib import Path

from run import AUDIT, HEADER, HERE, SCENES


ROOT = HERE.parents[1] / 'results' / '3.49.1'
SCHEDULE = {
    'guard': (SCENES, 12),
    'follow': ('blind,cut,cut4,abort,bank,bank4,bankturn,corner', 10),
    'realtime': ('bank4,bankturn,corner,cart,carttrigger,crystal,crystallow,cut4,archer,archer4', 1),
}


def load(version, name):
    path = ROOT / version / (name + '.csv')
    if name in SCHEDULE:
        scenes, count = SCHEDULE[name]
        keys, header = ['scene'], HEADER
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
    return rows


def main():
    for version in ('3.49.0', '3.49.1'):
        data = {name: load(version, name) for name in (*SCHEDULE, 'strict', 'visibility', 'switch')}
        print(version, sum(map(len, data.values())), 'trials')
        for name, rows in data.items():
            groups = {}
            for row in rows:
                key = row['scene'] if 'scene' in row else '/'.join(row[k] for k in AUDIT[:3])
                groups.setdefault(key, []).append(row)
            for key, group in groups.items():
                def total(*fields):
                    return sum(r[k] for r in group for k in fields)
                if name in SCHEDULE:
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
