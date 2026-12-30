"""Repeat selected difficult sites without pooling them with the original sample."""
from __future__ import annotations

import argparse
import csv
from dataclasses import dataclass
from io import StringIO
from pathlib import Path

import natural
from verify import AFTER, BEFORE, HERE

ROOT = HERE / 'revisit'


@dataclass(frozen=True)
class Plan:
    seed: int
    site: str
    span: int = 320
    settle: int = 240


# Each replay uses the actual original feet and owner course. Sources
# were selected after looking at trial outcomes. These samples cannot
# stand in for a new set of randomly chosen locations.
PLANS = {
    'pocket': Plan(20261230, 's06_ridge'),
    'ledge': Plan(9840117, 's05_ridge', settle=1200),
    'swamp': Plan(20261230, 's08_bank'),
    'stroll': Plan(9840117, '*_bank', span=960, settle=1200),
}


def layout(path, plan, *, save=False):
    original = natural.DATA / f'{plan.seed}.csv'
    with original.open(encoding='ascii', newline='') as f:
        header, *all_rows = list(csv.reader(f))
    single = plan.site[0] != '*'
    out = StringIO()
    w = csv.writer(out, lineterminator='\n')
    w.writerow(header)
    if single:
        rows = [r for r in all_rows if r[1] + '_' + r[2] == plan.site]
        assert len(rows) == (16 if plan.site.endswith('_bank') else 32)
        for i in range(1, 9):
            for row in rows:
                w.writerow([row[0], f's{i:02d}', *row[2:]])
    else:
        rows = [r for r in all_rows if r[2] == 'bank']
        assert len(rows) == 8 * 16
        w.writerows(rows)
    expected = out.getvalue().encode('ascii')
    target = path / original.name
    if save and not target.exists():
        path.mkdir(parents=True, exist_ok=True)
        target.write_bytes(expected)
    assert natural.norm(target.read_bytes()) == expected
    return natural.routes(path, plan.seed, span=plan.span)


def dips(row):
    """The episode ends on the first of eight consecutive dry grounded ticks.

    Wet-air oscillation while treading water must not create several
    re-entries. A missing end is censored at the last frame.
    """
    start = dry = 0
    if not row['exit']:
        return
    for tick, *state in row['line'][row['exit'] + 7:]:
        wet, ground = state[6:8]
        if wet and not start:
            start = tick
        if not start:
            continue
        dry = dry + 1 if ground and not wet else 0
        if dry >= 8:
            yield start, tick - 7
            start = dry = 0
    if start:
        yield start, None


def inspect(path, plan, version, src=None):
    lanes = layout(path, plan)
    meta, raw = natural.payload(path, plan.seed, version, src, 88, span=plan.span)
    assert (meta['settle'], meta['rate']) == (plan.settle, 88)
    table, _, origin = natural.check(lanes, raw, True, span=plan.span)
    assert len(table) == len(lanes) * sum(natural.SIZES) == 176
    if plan.site[0] != '*':
        assert meta['waves'] == [1] * 8
        surfaces = {key: {} for key in lanes}
        for (key, x, z), cell in origin.items():
            surfaces[key][x, z] = cell
        assert all(s == next(iter(surfaces.values())) for s in surfaces.values())
    for record in table.values():
        episodes = list(dips(record))
        assert len(episodes) <= record['again']
        assert bool(episodes) == bool(record['backed'])
        record['dips'] = episodes
    return table, origin


def facts(data):
    out = natural.summary(data.values())
    episodes = [pair for r in data.values() for pair in r['dips']]
    recovered = [end - start for start, end in episodes if end]
    out.update(peak=max(r['still'] for r in data.values()), episodes=len(episodes),
               open=len(episodes) - len(recovered), longest=max(recovered, default=0),
               far=sum(r['endGap'] >= 8000 for r in data.values()))
    return out


def compare(key, plan):
    path = ROOT / key
    a, aa = inspect(path, plan, BEFORE)
    b, bb = inspect(path, plan, AFTER)
    assert aa == bb and a.keys() == b.keys()
    print(f'{key} {plan.seed} {plan.site} {plan.span} ticks, {len(a)} slots')
    for size in (None, 1, 3, 6, 12):
        pair = [{k:r for k, r in log.items() if not size or k[1] == size} for log in (a, b)]
        before, after = map(facts, pair)
        print(' ',size or 'all', ' '.join(f'{f}={before[f]}>{after[f]}' for f in
              'safe out settled backed loop peak injured hurtByFall dead warped far episodes open longest'.split()))
    for k in a:
        x, y = a[k], b[k]
        if y['warped'] or y['injured'] or y['dead'] or x['safe'] > y['safe'] or y['endWet']:
            print('  inspect', k, 'goal', y['goal'], 'fall', y['fall'], 'hp lost', y['hurt'],
                  'ports', y['port'], 'end gap', y['endGap'], 'wet again', y['dips'])


if __name__ == '__main__':
    if not __debug__:
        raise RuntimeError('Keep assertions enabled')
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--data', type=Path, default=ROOT, help='Keep a fresh set of captures here')
    cli.add_argument('--layouts', action='store_true')
    cli.add_argument('--case', choices=PLANS)
    cli.add_argument('--capture', type=Path, help='The field directory of a checks/run.py trial')
    cli.add_argument('--version', choices=(BEFORE, AFTER))
    args = cli.parse_args()
    ROOT = args.data
    if bool(args.capture) != bool(args.version) or args.capture and (not args.case or args.layouts):
        cli.error('Use --capture, --case and --version together without --layouts')
    for name, p in PLANS.items():
        if args.case and name != args.case:
            continue
        if args.layouts:
            layout(ROOT / name, p, save=True)
        elif args.capture:
            result, _ = inspect(ROOT / name, p, args.version, args.capture)
            print(name, args.version, facts(result))
        else:
            compare(name, p)
