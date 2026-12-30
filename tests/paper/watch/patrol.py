"""Run the isolated post, pursuit and eligibility checks against one TrailFang jar."""
import argparse
import csv
import hashlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import checks

TESTS = {
    'travel': ('PatrolProbe', 4050, 'LONG,EDGE,OUT'),
    'balance': ('PatrolProbe', 4780, 'FRESH,PAIR,TIRED,CAMP,POSTGONE,NEWCAMP,OUTSIDE'),
    'moving': ('PatrolProbe', 5100, 'RECOVER,SWAY,EXTEND,TOWARD,MOMENT,REAPPEAR'),
    'gates': ('PatrolProbe', 1470, 'SOLO,ARMOR,BED,SWAP,NEUTRAL,FORGIVE,INVISIBLE,MIXED,RETURN,FOLLOW,CHASE,LURE,WOUND,NEWBED,FLIER'),
    'return': ('PostProbe', 1020, 'FAR,EXACT,NEAR,SEATED,FOLLOWER,BURNING,BLOCKED,CANCEL,POSTOUT,CLEARED'),
}


def verify(group, case, row, before=False, fixed=False):
    def require(success):
        if not success:
            raise ValueError(f'{group}/{case} failed: {row}')

    if group == 'return':
        moved = row['moved']
        require(row['unloaded'] > 0)
        if before or case in {'BLOCKED', 'CANCEL', 'NEAR', 'SEATED', 'FOLLOWER'}:
            require(moved == 0 and row['attempts'] == int(case == 'CANCEL' and not before))
            if case in {'NEAR', 'SEATED', 'FOLLOWER'}:
                require(row['loaded'] == 0)
        else:
            require(0 < row['unloaded'] <= row['loaded'] <= moved)
            require(row['attempts'] == row['active'] == row['sitting'] == 1)
            if case == 'BURNING':
                require(1 < row['miss'] <= 4.4)
            else:
                require(row['miss'] < .01)
            if case == 'CLEARED':
                require(moved > 400)
        return
    require(row['ports'] == row['lost'] == 0)
    if case != 'FOLLOW':
        require(row['home'] == row['wolves'])
    if group in ('travel', 'balance', 'moving'):
        require(row['unloaded'] == 1)
    if before or fixed:
        require(row['launch'] == row['low'] == row['high'] == 0)
    else:
        require(0 <= row['low'] <= row['launch'] <= row['high'] <= 784)
        require((row['launch'] > 0) == (row['sent'] > 0))
    if case != 'REAPPEAR':
        require(row['second'] == -1)
    if group in ('balance','moving'):
        if before or (fixed and case != 'REAPPEAR') or case in {'PAIR','TIRED','CAMP','OUTSIDE'}:
            require(row['sent'] == row['bites'] == 0)
            return
        require(row['empty'] == 0 and 0 < row['first'] < row['back'])
        if case == 'REAPPEAR':
            require(2 <= row['sent'] <= 3 and row['back'] < 500 and 1470 <= row['second'] < row['contact'])
            require(row['bites'] > 0)
            return
        require(row['sent'] == 2 and row['launch'] > 590)
        if case in {'POSTGONE','NEWCAMP','EXTEND'}:
            require(row['bites'] == 0 and row['max'] < 100 and row['back'] < 600)
        else:
            require(row['bites'] > 0 and row['first'] < row['contact'] < row['back'])
            require(row['max'] >= (607 if case == 'SWAY' else 587))
            require(row['high'] > row['launch'])
            if case == 'RECOVER':
                require(row['first'] >= 160)
            elif case == 'TOWARD':
                require(200 < row['first'] < 350)
            else:
                require(row['first'] < 100)
        return
    if case == 'CHASE':
        require(row['max'] <= 45 if before else row['max'] > 120 and row['bites'] > 0)
    elif before or case == ('OUT' if fixed else 'EDGE') or case in {'NEUTRAL', 'INVISIBLE', 'BED', 'ARMOR', 'FOLLOW'}:
        require(row['sent'] == row['bites'] == 0)
    else:
        require(row['sent'] == (1 if case in {'EDGE', 'SOLO', 'MIXED', 'NEWBED'} else 2))
        require(0 < row['first'] < row['back'])
        if row['wolves'] > 1:
            require(row['empty'] == 0)
        if case in {'LONG', 'EDGE', 'OUT', 'SOLO', 'MIXED'}:
            require(row['bites'] > 0 and row['first'] < row['contact'] < row['back'])
            require(row['max'] >= row['range'] - 3)
        else:
            require(row['bites'] == 0 and row['max'] < row['range'] - 10)


def read_group(folder, group, digest, before=False, fixed=False):
    probe, _, kinds = TESTS[group]
    if (folder / 'jar.sha256').read_text().strip() != digest:
        raise ValueError(f'jar mismatch at {folder}')
    data = {}
    with (folder / 'watch.csv').open(encoding='utf8', newline='') as stream:
        for line in csv.DictReader(stream):
            case = line['check']
            if case in data or line['passed'] != '1' or line['probe'] != probe:
                raise ValueError(line)
            record = {}
            for token in line['result'].split():
                k, v = token.split('=')
                record[k] = float(v) if '.' in v else int(v)
            verify(group, case, record, before, fixed)
            data[case] = record
    if set(data) != set(kinds.split(',')):
        raise ValueError(f'incomplete run at {folder}')
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('paper', type=Path)
    parser.add_argument('jar', type=Path)
    parser.add_argument('out', type=Path)
    variant = parser.add_mutually_exclusive_group()
    variant.add_argument('--baseline', action='store_true', help='expect 3.89.0 behaviour')
    variant.add_argument('--fixed', action='store_true', help='expect the 500-block control')
    parser.add_argument('--jobs', type=int, choices=range(1, len(TESTS)+1), default=1)
    args = parser.parse_args()
    paper, jar, out = (p.resolve() for p in (args.paper, args.jar, args.out))
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()

    def run(group):
        probe, duration, kinds = TESTS[group]
        checks.run(paper, jar, out / group, cases={probe: len(kinds.split(','))},
                   jvm=['-Dkinds=' + kinds, '-Dduration=' + str(duration), '-Drate=100'])
        return len(read_group(out / group, group, digest, args.baseline, args.fixed))

    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        groups = [k for k in TESTS if not args.fixed or k != "return"]
        print(sum(pool.map(run, groups)), 'guard checks passed')


if __name__ == '__main__':
    main()
