"""Print the 3.91.2 comparison from the saved rounds: python -B compare.py"""
import csv
import gzip
from pathlib import Path

HERE = Path(__file__).resolve().parent


def rows(name):
    with gzip.open(HERE / name, 'rt', encoding='utf-8', newline='') as f:
        return list(csv.DictReader(f))


def follow():
    for name in ('rims', 'climb'):
        for ver in ('3.91.1', '3.91.2'):
            if not (HERE / f'{name}-{ver}.csv.gz').is_file():
                continue
            r = rows(f'{name}-{ver}.csv.gz')
            ok = [x for x in r if int(x['goal']) > 0 and all(x[k] == '0' for k in ('port', 'fall', 'over', 'dead'))]
            print(f'{name:6} {ver} arrived {len(ok)}/{len(r)}')


def flood():
    arms = {v: {(x['scene'], x['run']): x for x in rows(f'flood-{v}.csv.gz')} for v in ('3.90.0', '3.91.1', '3.91.2')}
    shared = set.intersection(*(set(a) for a in arms.values()))
    for wet in (True, False):
        for ver, arm in arms.items():
            r = [arm[k] for k in shared if ('_DRY_' not in k[0]) == wet]
            print(f"flood {'wet' if wet else 'dry'} {ver} fights {len(r)}",
                  *(f'{k} {sum(int(x[k]) for x in r)}' for k in ('ownerKill', 'hurtOwner', 'deaths', 'bitesAll')))


if __name__ == '__main__':
    follow()
    flood()
