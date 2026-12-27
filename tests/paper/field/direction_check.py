"""Replicate the small 20 TPS directional sample in new trials, without pooling the two runs."""
import argparse
from collections import Counter
from pathlib import Path
import subprocess
import sys

from companions import HERE, ROOT, VERSIONS
from collect import read_csv, validate, write_csv
from formations import digest

SCENES = "WALKWAY,SPRINTWAY,LOOKBACKWAY,STRAFEWAY,TURNWAY,CURVEWAY,BOTHWAY,LIVEWAY"
CONTROL = 'before-direction'
CONTROL_SHA = '9498fe696bb37737f8f4eb42d0acb31d3140ea36404e0dd08b6573abb59b7d5a'


def commands(paper, base, control=None, scan_check=False):
    labels = [VERSIONS[0], CONTROL, VERSIONS[1]]
    if scan_check:
        labels.append('scans-32')
    for v in labels:
        if v == CONTROL and control is None:
            continue
        version = VERSIONS[1] if v == 'scans-32' else v
        jar = control if v == CONTROL else ROOT / 'releases' / f'TrailFang-{version}.jar'
        if v == CONTROL and digest(jar) != CONTROL_SHA:
            raise ValueError('Different control file')
        dest = base / v
        args = [sys.executable, '-B', HERE / 'run.py', paper, jar, dest, SCENES,
                '--repeat', '32', '--cycles', '2', '--offset', '48', '--rate', '20', '--timing']
        if v == 'scans-32':
            args += ['--local-scans', '32']
        yield v, jar, dest, args


def collect(base, target, control=None, scan_check=False):
    trials, servers, ticks = [], [], []
    for v, jar, dest, _ in commands(None, base, control, scan_check):
        sha = digest(jar)
        version = VERSIONS[1] if v in (CONTROL, 'scans-32') else v
        flag = dest / 'scan-limit.txt'
        if (v=='scans-32' and flag.read_text(encoding='ascii').strip()!='32') or (v!='scans-32' and flag.exists()):
            raise ValueError(f'Unexpected performance override in {dest}')
        paper = validate(dest, version, sha)
        data = read_csv(dest / 'trials.csv')
        samples = read_csv(dest / 'timing.csv')
        expected = Counter((s, i) for s in SCENES.split(',') for i in range(48, 112))
        if Counter((r['scene'], int(r['run'])) for r in data) != expected:
            raise ValueError(f'Different trial numbers for {v}')
        if 'PROBE done' not in (dest / 'server.log').read_text(encoding='utf-8', errors='replace'):
            raise ValueError(f'Incomplete probe for {v}')
        servers.append(dict(build=v, paper=paper, rows=len(data), ticks=len(samples), sha256=sha,
                            scanLimit=32 if v=='scans-32' else 24))
        trials.extend(dict(build=v, **r) for r in data)
        ticks.extend(dict(build=v, **r) for r in samples)
    target.mkdir(parents=True, exist_ok=True)
    write_csv(target / 'travel-servers.csv', servers)
    write_csv(target / 'travel.csv.gz', trials)
    write_csv(target / 'travel-timing.csv.gz', ticks)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('paper', type=Path)
    p.add_argument('base', type=Path)
    p.add_argument('--target', type=Path)
    p.add_argument('--dry-run', action='store_true')
    p.add_argument('--collect-only', action='store_true')
    p.add_argument('--scan-check', action='store_true', help='Repeat 3.80.0 with a 32-scan limit')
    p.add_argument('--control', type=Path, help='Original internal build only. Omit for a two-release run.')
    opt = p.parse_args()
    if opt.collect_only and not opt.target:
        p.error('Need --target for --collect-only')
    if not opt.collect_only:
        jobs = list(commands(opt.paper, opt.base, opt.control, opt.scan_check))
        if not opt.dry_run and any(dest.exists() for _, _, dest, _ in jobs):
            p.error('Choose a fresh output folder')
        for v, jar, _, args in jobs:
            print(v, *args, flush=True)
            if not opt.dry_run:
                sha = digest(jar)
                subprocess.run(args, check=True)
                if digest(jar) != sha:
                    raise ValueError(f'JAR changed during the run for {v}')
    if opt.target and not opt.dry_run:
        collect(opt.base, opt.target, opt.control, opt.scan_check)


if __name__ == '__main__':
    main()
