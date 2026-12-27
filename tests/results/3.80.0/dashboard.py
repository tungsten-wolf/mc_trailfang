"""Assemble the local, dependency-free Korean report. Does not require a server."""
import argparse
import csv
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent


def read(path):
    with path.open(encoding='utf-8-sig', newline='') as src:
        return list(csv.DictReader(src))


def render(folder):
    sessions = read(folder / 'servers.csv')
    rows = read(folder / 'summary.csv')
    versions = ('3.79.0', '3.80.0')
    if any(len({r['sha256'] for r in sessions if r['version'] == v}) != 1 for v in versions):
        raise ValueError('Unexpected JARs')
    if len({r['paper'] for r in sessions}) != 1:
        raise ValueError('Server build mismatch')
    if len({r['key'] for r in rows}) != len(rows):
        raise ValueError('Duplicate indicators')
    payload = {
        'rows': rows,
        'direction': [r for r in read(folder / 'diagnostics.csv')
                      if r['test'] == 'direction' and r['batch'] == 'ahead']
            if (folder / 'diagnostics.csv').is_file() else [],
        'sha': next(r['sha256'] for r in sessions if r['version'] == versions[-1]),
        'repeat': [r for r in read(folder / 'travel-summary.csv') if r['scene'] == 'front6']
            if (folder / 'travel-summary.csv').exists() else [],
        'loads': [r for r in read(folder / 'travel-summary.csv')
                  if r['scene']=='BOTHWAY' and r['build'] in (versions[1],'scans-32')]
            if (folder / 'travel-summary.csv').exists() else [],
        'paper': sessions[0]['paper'],
        'cases': sum(int(r['rows']) for r in sessions if r['suite'] == 'field'),
        'duels': sum(int(r['rows']) for r in sessions if r['suite'] == 'duel'),
        'formations': sum(int(r['rows']) for r in read(folder / 'formation-servers.csv'))
            if (folder / 'formations.csv.gz').exists() else 0,
    }
    template = (HERE / 'view.html').read_text(encoding='utf-8')
    if template.count('__RESULTS__') != 1:
        raise ValueError('Missing marker')
    data = json.dumps(payload, ensure_ascii=False, separators=(',', ':'), allow_nan=False)
    return template.replace('__RESULTS__', data.replace('<', '\\u003c')).encode('utf-8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('folder', type=Path, default=HERE, nargs='?')
    parser.add_argument('--output', type=Path)
    parser.add_argument('--check', action='store_true')
    opt = parser.parse_args()
    out = opt.output or opt.folder / 'index.html'
    raw = render(opt.folder)
    if opt.check:
        if out.read_bytes().replace(b'\r\n', b'\n') != raw:
            raise ValueError('Different HTML')
    else:
        out.write_bytes(raw)
    print(out.name, len(raw), 'bytes')
