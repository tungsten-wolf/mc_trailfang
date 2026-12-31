"""Run owner/stranger, sitting, and cliff checks in disposable local Paper worlds."""
import argparse
import csv
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from lanes import PROPERTIES

PROBES = {'TeamProbe': 15, 'HornProbe': 8, 'SeatProbe': 14, 'PushProbe': 9, 'EdgeProbe': 2, 'RescueProbe': 20, 'RestProbe': 12}


EXTRA = {'WatchProbe': 17, 'WildProbe': 6, 'HerdProbe': 3, 'BoatProbe': 11, 'SquadProbe': 7, 'SquadProbe-local': 7, 'GearProbe': 8, 'ShellProbe': 9,
         'TemperamentProbe': 3, 'TemperamentProbe-lenient': 3, 'TemperamentProbe-exclusive': 3}


def run(paper, jar, out, extended=False, *, cases=None, jvm=()):
    out.mkdir(parents=True, exist_ok=False)
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    server = paper / 'server.jar' if (paper / 'server.jar').exists() else paper / 'paper.jar'
    rows = []
    with tempfile.TemporaryDirectory(dir=out, prefix='check-', ignore_cleanup_errors=True) as tmp:
        home = Path(tmp)
        classes = home / 'classes'
        classes.mkdir()
        deps = [*paper.glob('versions/26.4/*.jar'), *paper.glob('libraries/**/*.jar')]
        cp = os.pathsep.join(p.as_posix() for p in deps)
        (home / 'compile.args').write_text(f'-cp "{cp}"', encoding='utf-8')
        subprocess.run(['javac', '-J-Dfile.encoding=UTF-8', '-nowarn', '--release', '25', '-proc:none',
                        '-encoding', 'UTF-8', '-d', classes, '@compile.args', *sorted((HERE/'probe').glob('*.java'))],
                       cwd=home, check=True)
        if cases is None:
            cases = PROBES | EXTRA if extended else PROBES
        for name, expected in cases.items():
            probe, _, temper = name.partition('-')
            extra = [f'-Dtemper={temper}'] if temper else []
            root = home / name
            plugins = root / 'plugins'
            plugins.mkdir(parents=True)
            for folder in ('libraries', 'cache', 'versions'):
                shutil.copytree(paper / folder, root / folder)
            shutil.copyfile(server, root / 'paper.jar')
            shutil.copyfile(paper / 'eula.txt', root / 'eula.txt')
            shutil.copyfile(jar, plugins / 'TrailFang.jar')
            if name == 'PatrolProbe-wild':
                (plugins / 'TrailFang').mkdir()
                with zipfile.ZipFile(jar) as source:
                    config = source.read('config.yml').decode('utf-8')
                flag = "  wild:\n    enabled: false"
                if config.count(flag) != 1:
                    raise ValueError('Unexpected wild switch')
                (plugins / 'TrailFang/config.yml').write_text(
                    config.replace(flag, flag.replace('false', 'true')), encoding='utf-8')
            if name == 'SquadProbe-local':
                (plugins / 'TrailFang').mkdir()
                (plugins / 'TrailFang/config.yml').write_text(
                    'combat:\n  guard-pursuit-distance: 0\n  guard-skirmish: false\n', encoding='utf-8')
            if hashlib.sha256((plugins / 'TrailFang.jar').read_bytes()).hexdigest() != digest:
                raise ValueError('JAR changed during test')
            with zipfile.ZipFile(plugins / 'Probe.jar', 'w') as z:
                desc = (HERE / 'paper-plugin.yml').read_text(encoding='utf-8')
                z.writestr('paper-plugin.yml', desc.replace('WatchProbe', probe))
                for cl in classes.rglob('*.class'):
                    z.write(cl, cl.relative_to(classes))
            settings = PROPERTIES.replace('max-players=1', 'max-players=100')
            (root / 'server.properties').write_text(settings+'online-mode=false\nenforce-secure-profile=false\n',
                                                     encoding='ascii')
            (root / 'config').mkdir()
            (root / 'config/paper-global.yml').write_text('update-checker:\n  enabled: false\n', encoding='ascii')
            log = out / (name + '.log')
            with log.open('wb') as stream:
                subprocess.run(['java', *jvm, *extra, '-XX:ActiveProcessorCount=3', '-Xms384m', '-Xmx2G', '-jar',
                                'paper.jar', '--nogui'], cwd=root, stdout=stream, stderr=subprocess.STDOUT,
                               stdin=subprocess.DEVNULL, timeout=480, check=True)
            text = log.read_text(encoding='utf-8', errors='replace')
            checks = [(label.strip(), result.strip()) for line in re.findall(r'PROBE ok (.+)', text)
                      for label, _, result in [line.partition(':')]]
            if len(checks) != expected or 'PROBE done' not in text or 'PROBE FAIL' in text or 'ERROR]' in text:
                raise RuntimeError(f'Failed {name}, see {log}')
            rows.extend((name, label, 1, result) for label, result in checks)
            print(name, len(checks), 'passed', flush=True)
    with (out / 'watch.csv').open('w', encoding='utf-8', newline='') as dest:
        writer = csv.writer(dest, lineterminator='\n')
        writer.writerow(('probe', 'check', 'passed', 'result'))
        writer.writerows(rows)
    (out / 'jar.sha256').write_text(digest + '\n', encoding='ascii')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('paper', type=Path, help='Initialized Paper 26.4 with accepted EULA')
    parser.add_argument('jar', type=Path)
    parser.add_argument('out', type=Path, help='New folder for logs and watch.csv')
    parser.add_argument('--extended', action='store_true', help='Also check reports, wild packs, boats, squads, gear and all temperaments')
    args = parser.parse_args()
    run(args.paper.resolve(), args.jar.resolve(), args.out.resolve(), args.extended)
