"""Verify the stored observations without starting a Minecraft server."""
from __future__ import annotations

import argparse
from pathlib import Path
from subprocess import run
import sys

from verify import AFTER, BEFORE, HERE, expected


def main():
    if not __debug__:
        raise RuntimeError('Keep assertions enabled')
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--html', type=Path, help='Also render both offline reports in this directory')
    cli.add_argument('--browser', action='store_true', help='Exercise the reports in Playwright Chromium')
    cli.add_argument('--study', type=Path, default=HERE.parent / BEFORE / 'wilderness',
                     help='Path to the archived prior wilderness study')
    args = cli.parse_args()
    if args.browser and not args.html:
        cli.error('--browser requires --html')
    snapshots = {v:expected(v) for v in (BEFORE, AFTER)}
    for version, digest in snapshots.items():
        print(version, digest, flush=True)

    def audit(script, *arguments):
        print('\n--', script, *arguments, flush=True)
        run([sys.executable, '-Bu', HERE/(script+'.py'), *arguments], check=True)

    audit('select_fields', '--surveys', args.study.resolve())
    audit('verify')
    audit('verify', '--data', HERE/'regular', '--modes', 'banks', 'rims', 'shoal')
    for name in ('events', 'archive_check', 'charts', 'posts', 'natural', 'revisit', 'endpoints',
                 'motion', 'elevation', 'corners', 'regression', 'bumps', 'watch_orders'):
        audit(name)
    audit('flow', '--study', args.study.resolve())
    audit('escapes', '--study', args.study.resolve())
    packs = ['--size', '--study', args.study.resolve()]
    if args.html:
        folder = args.html.resolve()
        folder.mkdir(parents=True, exist_ok=True)
        checks = folder/f'TrailFang-{AFTER}-checks.html'
        guards = folder/f'TrailFang-{AFTER}-sentries.html'
        audit('viewer', checks)
        packs.extend(['--html', guards])
    audit('sentries', *packs)
    if args.browser:
        audit('check_view', checks)
        audit('check_sentry', guards)
    assert snapshots == {v:expected(v) for v in snapshots}
    print('\nVerified both releases and the paired observations.')


if __name__ == '__main__':
    main()
