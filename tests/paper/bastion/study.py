"""Re-run the generated bastion experiment, keeping server state outside the repository."""
import argparse
import csv
import hashlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import runpy
import subprocess
import sys

HERE = Path(__file__).resolve().parent
CHECK = HERE.parents[1] / 'results/3.90.1/bastion/check.py'
SCHEMA = runpy.run_path(str(CHECK))['SCHEMA']


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('paper', type=Path)
    parser.add_argument('jar', type=Path)
    parser.add_argument('out', type=Path)
    parser.add_argument('--groups', default=','.join(SCHEMA))
    parser.add_argument('--jobs', type=int, default=1)
    parser.add_argument('--rate', type=int, default=100)
    parser.add_argument('--cycles', type=int, default=12)
    parser.add_argument('--survey', type=Path, help='Completed survey directory with worlds and CSV files')
    args = parser.parse_args()
    groups = args.groups.split(',')
    if not groups or len(groups)!=len(set(groups)) or not set(groups)<=set(SCHEMA):
        parser.error('Choose unique groups from '+','.join(SCHEMA))
    if not (1<=args.jobs<=len(groups) and 20<=args.rate<=120 and 1<=args.cycles<=48):
        parser.error('Check jobs, rate and cycles')
    out = args.out.resolve()
    out.mkdir(exist_ok=True,parents=True)
    paper, jar = args.paper.resolve(), args.jar.resolve()
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    survey = args.survey.resolve() if args.survey else out/'survey'
    layout = out/'layout.csv'
    launch = [sys.executable,'-Bu',HERE/'run.py',paper]
    if not (survey/'worlds/practice').is_dir():
        if args.survey:
            parser.error('Missing survey world')
        subprocess.run([*launch,survey,'--survey','--copies','2'],check=True)
    if not layout.exists():
        subprocess.run([sys.executable,'-Bu',HERE/'layout.py',survey,layout],check=True)
    geometry = hashlib.sha256(layout.read_bytes()).hexdigest()

    def test(group):
        n,kit,delay,pattern = SCHEMA[group]
        path = out/f'base-{n}-{kit}-{delay}-{pattern}-0'
        if not path.exists():
            with (out/(path.name+'.log')).open('wb') as log:
                subprocess.run([*launch,path,'--jar',jar,'--world',survey,'--layout',layout,
                                '--pack',str(n),'--kit',kit,'--cooldown',str(delay),'--pattern',pattern,
                                '--rate',str(args.rate),'--cycles',str(args.cycles)],
                               check=True,stdout=log,stderr=subprocess.STDOUT)
        for key,expected in [('jar',digest),('layout',geometry)]:
            if (path/(key+'.sha256')).read_text().strip()!=expected:
                raise ValueError(f'{group} has the wrong {key} digest')
        with (path/'lab-trials.csv').open() as f:
            rows=list(csv.DictReader(f))
        if len(rows)!=8*args.cycles or any(int(r['mutualLive']) or int(r['undelivered']) for r in rows):
            raise ValueError(f'Invalid sample for {group}')
        print(group, len(rows), flush=True)

    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        list(pool.map(test,groups))
    if set(groups)==set(SCHEMA) and args.cycles==12:
        subprocess.run([sys.executable,'-Bu',CHECK,'--raw',out,'--survey',survey,'--layout',layout,
                        '--jar',jar,'--out',out/'results'],check=True)


if __name__=='__main__':
    main()
