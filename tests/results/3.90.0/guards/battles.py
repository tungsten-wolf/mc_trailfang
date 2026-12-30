"""Run the 96 by 96 flat guard controls, preserving one log per gear and map."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import subprocess
import sys
import guards as g


def campaigns():
    for label, version in [('old', g.VERSIONS[0]), ('new', g.VERSIONS[1]), ('off', g.VERSIONS[1])]:
        for gear in ('diamond', 'best', 'iron', 'none'):
            yield f'{label}-{gear}', (label, version, gear, g.GAMES[gear], 0)
        if label != 'off':
            for gear, maps in g.EXTRA.items():
                yield f'{label}-extra-{gear}', (label, version, gear, maps, g.SIZE)


def main():
    plans = dict(campaigns())
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('paper', type=Path)
    parser.add_argument('out', type=Path)
    parser.add_argument('--only', nargs='+', choices=plans)
    parser.add_argument('--jobs', type=int, default=1, choices=range(1, 9))
    args = parser.parse_args()

    def run(key):
        label, version, gear, maps, start = plans[key]
        jar = g.ROOT / f'releases/TrailFang-{version}.jar'
        folder = args.out / label / (('extra-' if start else '') + gear)
        folder.parent.mkdir(parents=True, exist_ok=True)
        cmd = [sys.executable, '-Bu', g.ROOT / 'tests/paper/duel/concert.py', args.paper, jar, folder,
               '--arms', 'new', '--kinds', ','.join(maps), '--wolves', str(g.SQUAD), '--mortal', gear,
               '--size', str(g.SIZE), '--begin', str(start), '--jobs', '1', '--broad-floor']
        if label == 'off':
            cmd.append('--no-skirmish')
        with folder.with_suffix('.log').open('xb') as output:
            subprocess.run(cmd, stdout=output, stderr=subprocess.STDOUT, check=True)
        games = [dict(version=version, hash=g.fingerprint(version), **row)
                 for kind in maps for row in g.load_games(folder, gear, kind, g.fingerprint(version),
                                                        range(start, start+g.SIZE), control=label == 'off')]
        g.validate_games(games, version, g.fingerprint(version), {gear: maps}, range(start, start+g.SIZE))
        print(key, len(games), 'rounds, maximum coordinate', max(r['axisMax'] for r in games), flush=True)

    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        list(pool.map(run, args.only or plans.keys()))


if __name__ == '__main__':
    main()
