"""Check the public paired Paper samples and print attack and avoidance counts together."""
import argparse
import csv
from statistics import mean

from run import (AUDIT, BLUFF, CORNER_HEADER, CORNERS, COUNTS, HEADER, HERE, PILE_HEADER,
                 PRESSURE, RECOVERY, RECOVERY_HEADER, SCENES, TRACKING, TRACKING_HEADER,
                 CONFINED, CHASE, COVER, MOTION, RUSH, RUSH_HEADER)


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


WALLS = {
    'corners': (CORNERS, 12),
    'cornerlive': ('pot,crate,reverse,hot,wall,quick,water,trench,roof,remove,shut', 1),
}
PILES = {'piles': (BLUFF, 22), 'shieldrepeat': (BLUFF, 22), 'pilelive': (BLUFF, 1)}
ARCHERS = {'archers': ('archer,archer4,bankwall', 30), 'solo1': ('archer', 30), 'solo2': ('archer', 30)}
RECOVERIES = {
    'recovery': (RECOVERY, 12),
    'recoverylive': ('pit,nook,slot,soul,pane,lip,hinge,push,driven,coast,scaffold,flow,brook,petals,thorn,weight,low,unsafe', 1),
}
ESCAPES = {key + suffix: (cases, repeat)
           for key, cases in [('confined', CONFINED), ('chase', CHASE), ('cover', COVER)]
           for suffix, repeat in [('', 12), ('live', 1)]}
MOVEMENT = {**RECOVERIES, **ESCAPES}
RUSHES = {'rush': (RUSH, 12), 'rushlive': (RUSH, 1),
          'motion': (MOTION, 12), 'motionlive': (MOTION, 1)}
FOOTWORK = {'tracking': (TRACKING, 12), 'trackinglive': (TRACKING, 1)}
BOW_REPEATS = {f'repeats/bow{i}': ('archer', 30) for i in range(1, 5)}
ICE_REPEATS = {f'repeats/ice{i}': ('icepath,flat,skirmish', 30) for i in range(1, 3)}
SCENARIOS = {**BOW_REPEATS, **ICE_REPEATS, **SCHEDULE, **ADDITIONAL, **WALLS, **PILES, **ARCHERS, **MOVEMENT, **FOOTWORK, **RUSHES}
VERSIONS = {
    '3.49.1': ('3.49.0', '3.49.1'),
    '3.49.2': ('3.49.1', '3.49.2'),
    '3.49.3': ('3.49.2', '3.49.3'),
    '3.49.4': ('3.49.3', '3.49.4'),
    '3.49.5': ('3.49.4', '3.49.5'),
    '3.49.6': ('3.49.5', '3.49.6'),
    '3.49.7': ('3.49.6', '3.49.7'),
}


def columns(name):
    if name in RUSHES:
        return RUSH_HEADER
    if name in MOVEMENT:
        return RECOVERY_HEADER
    if name in FOOTWORK:
        return TRACKING_HEADER
    if name in WALLS:
        return CORNER_HEADER
    if name in PILES:
        return PILE_HEADER
    return COUNTS if name in ADDITIONAL or name in ICE_REPEATS else HEADER


def load(version, name, release='3.49.7'):
    path = ROOT / release / version / (name + '.csv')
    if name in SCENARIOS:
        scenes, count = SCENARIOS[name]
        keys, header = ['scene'], columns(name)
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
            if row[k] < (-1 if k in ('firstAfterTurn', 'freeze', 'toggle', 'fuseAt', 'arrived', 'firstBite') else 0):
                raise ValueError(f'{path} line {i} has invalid {k}')
        if (row.get('missedCut') or row.get('mode') == 'trap' and row['freeze'] < 0 or
                name == 'visibility' and not row['blindTicks'] or name == 'switch' and row['toggle'] < 0):
            raise ValueError(f'{path} line {i} did not exercise the test')
        if name in ADDITIONAL or name in WALLS or name in PILES:
            if row['ports'] or row['firstAfterTurn'] > 120:
                raise ValueError(f'{path} line {i} has an invalid time or teleport')
        if name in RUSHES:
            if (row['ports'] or row['falls'] or row['chain'] > row['direct'] or
                    not row['locked'] <= row['rear'] <= row['close'] <= 188 or
                    not row['direct'] <= row['swings'] <= row['aim'] <= 188 or
                    row['firstBite'] >= 190 or row['firstAfterTurn'] > 120 or
                    (row['firstBite'] != -1) != bool(row['bites'])):
                raise ValueError(f'{path} line {i} has invalid rush measurements')
        if name in FOOTWORK or name in MOVEMENT:
            pool = row['scene'].startswith(('pool','rod')) or row['scene'] in {'push', 'driven', 'coast', 'tide', 'shallows'}
            if (row['ports'] or row['chain'] > row['direct'] or row['falls'] > 1 or
                    row['firstAfterTurn'] > (430 if pool else 120)):
                raise ValueError(f'{path} line {i} has invalid combat measurements')
        if name in MOVEMENT:
            if (row['cleared'] != int(row['arrived'] >= 0) or row['arrived'] >= 190 or
                    row['cornerHits'] > row['direct'] or row['boxed'] > 188 or
                    row['idle'] > 188 or row['perched'] > 188 or row['hops'] > 188 or
                    (not pool and (row['boxed'] or row['cornerHits']))):
                raise ValueError(f'{path} line {i} has invalid recovery measurements')
        if name in FOOTWORK and max(row['ready'], row['entries'], row['late']) > 188:
            raise ValueError(f'{path} line {i} exceeds the tracking window')
        if name in WALLS:
            empty = {'wall', 'quick', 'mirror', 'offset', 'water', 'trench', 'cliff'}
            attempts = 0 if row['scene'] in empty else 2
            if (row['attempts'] != attempts or row['placed'] > attempts or row['chain'] > row['direct'] or
                    any(row[k] > 1 for k in ('before', 'escaped', 'side', 'outside', 'falls'))):
                raise ValueError(f'{path} line {i} has invalid corner measurements')
        if name in PILES:
            fuse = 82 + 4 * ((i - 2) % count) if row['scene'] in ('late', 'ignited') else -1
            if (row['fuseAt'] != fuse or row['beforeFuse'] > row['bites'] or
                    fuse == -1 and row['beforeFuse'] != row['bites']):
                raise ValueError(f'{path} line {i} does not match the fuse schedule')
        if name in ADDITIONAL:
            scene = row['scene']
            if (row['cut'] != {'neck': 2, 'edge': 1}.get(scene, 0) or
                    row['shots'] != (6 if scene == 'shooter' else 0) or
                    row['cycles'] != (30 if scene in ('piston', 'piston4', 'wide', 'detour') else 0) or
                    scene in ('shelf', 'timed', 'sluice') and not row['pours'] or
                    scene in ('bluff', 'drybridge') and row['pours']):
                raise ValueError(f'{path} line {i} has an invalid trial or teleport')
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--release', choices=VERSIONS, default='3.49.7')
    parser.add_argument('--repeats', action='store_true', help='read the independent extra batches')
    args = parser.parse_args()
    release = args.release
    names = [*SCHEDULE, 'strict', 'visibility', 'switch']
    if release != '3.49.1':
        names.extend(ADDITIONAL)
    if release in ('3.49.3', '3.49.4', '3.49.5'):
        names.extend([*WALLS, *PILES, *ARCHERS])
    if release in ('3.49.4', '3.49.5'):
        names.extend([*RECOVERIES, *FOOTWORK])
    if release == '3.49.5':
        names.extend(ESCAPES)
    if release == '3.49.6':
        names = ['rush', 'rushlive']
    if release == '3.49.7':
        names = list(RUSHES)
    if args.repeats:
        if release not in ('3.49.4', '3.49.5'):
            parser.error('the additional repeat batches are available with --release 3.49.4 or 3.49.5')
        names = [*BOW_REPEATS, *ICE_REPEATS]
    for version in VERSIONS[release]:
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
                if name in RUSHES:
                    hits = total('direct', 'sweep')
                    more = {}
                    for k in ('close', 'rear', 'locked', 'aim', 'swings', 'chain'):
                        more[k] = sum(r[k] for r in group)
                    first = [r['firstBite'] for r in group if r['firstBite'] >= 0]
                    more['bit'] = len(first)
                    if first:
                        more['meanTicks'] = round(mean(first), 1)
                    more['resumed'] = sum(r['firstAfterTurn'] >= 0 for r in group)
                elif name in MOVEMENT or name in FOOTWORK:
                    hits = total('direct', 'sweep')
                    first = [r['firstAfterTurn'] for r in group if r['firstAfterTurn'] >= 0]
                    more = {k: total(k) for k in columns(name)[5:]
                            if k not in ('firstAfterTurn', 'arrived', 'chain', 'idle') and total(k)}
                    more.update(resumed=len(first), worstChain=max(r['chain'] for r in group))
                    if first:
                        more['meanTicks'] = round(mean(first), 1)
                    if name in MOVEMENT:
                        reached = [r['arrived'] for r in group if r['arrived'] >= 0]
                        if reached:
                            more['meanExit'] = round(mean(reached), 1)
                        more['longestStill'] = max(r['idle'] for r in group)
                elif name in ADDITIONAL or name in WALLS or name in PILES or name in ICE_REPEATS:
                    hits = total('direct', 'sweep')
                    more = {k: total(k) for k in columns(name)[5:]
                            if k not in ('firstAfterTurn', 'fuseAt') and total(k)}
                    if name in PILES:
                        more['earlyTrials'] = sum(r['beforeFuse'] > 0 for r in group)
                    if key not in ('rose', 'brush', 'thorn', 'post', 'blockade', 'nearpost'):
                        first = [r['firstAfterTurn'] for r in group if r['firstAfterTurn'] >= 0]
                        more['resumed'] = len(first)
                        if first:
                            more['meanTicks'] = round(mean(first), 1)
                elif name in SCHEDULE or name in ARCHERS or name in BOW_REPEATS:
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
                                                  'blindBack', 'blindAmbush', 'residue', 'falls', 'ports') if total(k)}
                print(f'  {name}/{key} n={len(group)} hits={hits} bites={total("bites")} exposed={total("exposed")}',
                      *(f'{k}={v}' for k, v in more.items()))


if __name__ == '__main__':
    main()
