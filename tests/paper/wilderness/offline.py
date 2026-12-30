"""Wild terrain, real tamer logouts, ordinary and wild guards.
Each condition gets a fresh copy of the survey world and its own JVM.
"""
from collections import Counter,defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from itertools import product
import argparse,subprocess,sys
from matrix import SEEDS,verify

HERE=Path(__file__).resolve().parent
KINDS=('pour','wild','switch','dry','kite')
SECTORS={'first':(2,3),'fresh':(4,5),'limited':(4,5)}
def matrix(suite):
    for sector,style,n,feral in product(SECTORS[suite],KINDS,(6,12),(1,0)):
        yield f'{sector}-{style}-{n}-12-{feral}',(sector,style,n,12,feral)
def check(out,worlds,jar,plan,limited):
    import csv
    sector,style,n,run,feral=plan
    count=verify(out,worlds,(sector,style,n,run),jar,limited)
    assert (out/'absence.txt').read_text(encoding='ascii').strip()==f'{feral} {int(limited)} 20'
    with (out/'lab-results.csv').open(encoding='ascii',newline='') as f:
        for r in csv.DictReader(f):
            assert int(r['feral'])==feral and r['logout']=='1' and r['absenceChecks']==r['tick']
            assert r['ownerHp']=='-1' and all(r[k]=='0'for k in ['ownerWalk','ownerInput','ownerDead','ownerHits','ownerDamage'])
            assert r['outcome']in ('LIMIT','PACK','FOE')
            assert int(r['biters'])<=n and 0<=int(r['tracking'])<=int(r['wolfTicks'])
            if not feral:assert not int(r['hid'])
    return count

def launch(item):
    name,plan=item
    sector,style,n,run,feral=plan
    limited=args.suite=='limited'
    out=args.out/name
    if not out.exists():
        with (args.out/(name+'.log')).open('wb')as f:
            subprocess.run([sys.executable,'-Bu',HERE/'run.py',args.paper,out,'--world',args.worlds/f'warm{sector}',
                '--layout',args.worlds/f'find{sector}'/'layout.csv','--jar',args.jar,'--seed',str(SEEDS[sector]),
                '--pattern',style,'--pack',str(n),'--offset',str(run),'--rate','20','--span','880','--offline',
                *(['--feral']if feral else []), *(['--limited']if limited else [])],check=True,stdout=f,stderr=subprocess.STDOUT)
    print('ok',name,check(out,args.worlds,args.jar,plan,limited),flush=True)
if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    for field in ('paper','worlds','jar','out'):p.add_argument(field,type=Path)
    p.add_argument('keys',nargs='*')
    p.add_argument('--suite',choices=SECTORS,default='first')
    p.add_argument('--jobs',type=int,default=1)
    args=p.parse_args()
    plan=dict(matrix(args.suite))
    args.out.mkdir(exist_ok=True,parents=True)
    errors=[]
    with ThreadPoolExecutor(max_workers=args.jobs)as pool:
        tasks={k:pool.submit(launch,(k,plan[k]))for k in (args.keys or plan)}
        for k,j in tasks.items():
            try:j.result()
            except Exception as exc:
                print('failed',k,exc,file=sys.stderr,flush=True)
                errors.append(k)
    if errors:raise SystemExit('Failed '+' '.join(errors))
