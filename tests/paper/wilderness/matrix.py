"""Matched trials on the generated Overworlds. A fresh copy per condition."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import csv
import hashlib
import subprocess
import sys

HERE=Path(__file__).resolve().parent
ORIGINAL={2:9840117,3:24072603}
UNSEEN={4:20261230,5:61724083}
SEEDS={**ORIGINAL,**UNSEEN}
KINDS=('pour','dry','kite','wild','switch','vacant')
def matrix(unseen=False):
    if unseen:
        for n in (6,12):
            for style in KINDS:
                for sector in UNSEEN:
                    yield f'w{sector}-{style}-{n:02}-6', (sector,style,n,6)
        return
    for run in (6,7,8):
        for n in ((6,12,3,1) if run==6 else (6,12)):
            for style in KINDS:
                if run>6 and style=='vacant':continue
                for sector in ORIGINAL:
                    yield f'w{sector}-{style}-{n:02}-{run}', (sector,style,n,run)

def digest(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()

def verify(root,worlds,config,jar,limited=False):
    sector,style,size,run=config
    layout=worlds/f'find{sector}'/'layout.csv'
    for file,tag in ((layout,'layout'),(jar,'jar')):
        if digest(file)!=(root/(tag+'.sha256')).read_text().strip():raise ValueError(root)
    log=(root/'server.log').read_text(encoding='utf-8',errors='ignore')
    assert 'RIDGE_OK ' in log and 'RIDGE_FAIL' not in log and 'ERROR]' not in log,root
    with layout.open()as f:
        areas={row['area'] for row in csv.DictReader(f)}
    with (root/'lab-results.csv').open()as f:
        rows=list(csv.DictReader(f))
    assert len(rows)==len(areas) and {row['area'] for row in rows}==areas,root
    for row in rows:
        assert (int(row['seed']),row['style'],int(row['team']),int(row['run']))==(SEEDS[sector],style,size,run)
        assert ('capped' in row)==limited
        assert int(row['invalid'])==int(row['afterOwner'])==0, (root,row)
        assert int(row['wet'])==int(row['bucket'])+int(row['river'])
        assert row['wolfTicks']==row['checked']
        if style=='dry':assert int(row['pour'])==0
    return len(rows)

def launch(key):
    config=plans[key]
    sector,style,size,run=config
    out=args.out/key
    if not out.exists():
        stop=880 if style in ('wild','switch','vacant') else 640
        with (args.out/(key+'.log')).open('wb')as f:
            subprocess.run([sys.executable,'-Bu',HERE/'run.py',args.paper,out,'--seed',str(SEEDS[sector]),
                '--world',args.worlds/f'warm{sector}','--layout',args.worlds/f'find{sector}'/'layout.csv',
                '--jar',args.jar,'--pack',str(size),'--pattern',style,'--offset',str(run),
                '--span',str(stop),'--rate',str(args.rate),*(['--limited'] if args.limited else [])],stdout=f,stderr=subprocess.STDOUT,check=True)
    print('ok',key,verify(out,args.worlds,config,args.jar,args.limited),flush=True)

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('paper',type=Path)
    p.add_argument('worlds',type=Path)
    p.add_argument('jar',type=Path)
    p.add_argument('out',type=Path)
    p.add_argument('keys',nargs='*')
    p.add_argument('--jobs',type=int,default=1)
    p.add_argument('--rate',type=int,default=90)
    p.add_argument('--unseen',action='store_true',help='Two fresh worlds at 20 TPS, one run per group')
    p.add_argument('--limited',action='store_true',help='Use constrained aim on the second pair of seeds')
    args=p.parse_args()
    if args.limited:args.unseen=True
    if args.unseen:args.rate=20
    plans=dict(matrix(args.unseen))
    args.out.mkdir(exist_ok=True,parents=True)
    errors=[]
    with ThreadPoolExecutor(max_workers=args.jobs)as pool:
        tasks={key:pool.submit(launch,key)for key in (args.keys or plans)}
        for key,job in tasks.items():
            try:job.result()
            except Exception as exc:
                errors.append(key)
                print(key,exc,file=sys.stderr)
    if errors:raise SystemExit('Failed '+' '.join(errors))
