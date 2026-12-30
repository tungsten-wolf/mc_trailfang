"""Run real PvP between an offline tamer's guards and a player with standing escorts.
The matching no-escort control is in offline.py, same input index and fixed 20 TPS setting.
"""
import argparse,csv,subprocess,sys
from concurrent.futures import ThreadPoolExecutor
from itertools import product
from pathlib import Path
from offline import SEEDS,SECTORS,HERE,check

def matrix(suite,full=False):
    kinds=('dry','pour','switch') if suite=='first'else ('dry','pour')
    if full:kinds=(*kinds,'wild') if 'switch' in kinds else (*kinds,'switch','wild')
    for sector,style,feral,pair in product(SECTORS[suite],kinds,(0,1),((6,6),(12,12),(6,12),(12,6))):
        n,m=pair
        yield f'{sector}-{style}-{n}-12-{feral}-{m}',(sector,style,n,12,feral,m)

def validate(out,worlds,jar,plan,limited,armor=''):
    marker=out/'pack-armor.txt'
    assert (marker.read_text(encoding='ascii').strip() if marker.exists() else '')==armor,(out,armor)
    if armor:assert all((out/('lab-'+k+'.csv.gz')).is_file() for k in ('armor','lifecycle','posture'))
    size=check(out,worlds,jar,plan[:-1],limited)
    assert int((out/'escort.txt').read_text())==plan[-1]
    with (out/'lab-results.csv').open(newline='',encoding='ascii')as f:
        for r in csv.DictReader(f):
            assert int(r['escort'])==plan[-1]
            assert int(r['escortChecks'])>=int(r['escort'])
            assert 0<=int(r['escortMoving'])<=int(r['escortChecks'])
            assert not int(r['guardOnGuard']) and not int(r['escortOnEscort']),r
    return size

def launch(item):
    name,plan=item
    sector,style,n,i,feral,m=plan
    limited=args.suite=='limited'
    out=args.out/name
    if not out.exists():
        with (args.out/(name+'.log')).open('wb')as f:
            subprocess.run([sys.executable,'-Bu',HERE/'run.py',args.paper,out,'--world',args.worlds/f'warm{sector}',
                '--layout',args.worlds/f'find{sector}'/'layout.csv','--jar',args.jar,'--seed',str(SEEDS[sector]),
                '--pattern',style,'--pack',str(n),'--offset',str(i),'--rate','20','--span','880',
                '--offline','--escort',str(m),*(['--feral']if feral else []),
                *(['--pack-armor',args.pack_armor]if args.pack_armor else []),
                *(['--limited']if limited else [])],check=True,stdout=f,stderr=subprocess.STDOUT)
    print('ok',name,validate(out,args.worlds,args.jar,plan,limited,args.pack_armor),flush=True)

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    for field in ('paper','worlds','jar','out'):parser.add_argument(field,type=Path)
    parser.add_argument('keys',nargs='*')
    parser.add_argument('--suite',choices=SECTORS,default='first')
    parser.add_argument('--strong',action='store_true',help='also accept wild and switch on all sectors')
    parser.add_argument('--pack-armor',choices=('both','guard','escort'),default='')
    parser.add_argument('--jobs',type=int,default=1)
    args=parser.parse_args()
    plan=dict(matrix(args.suite,args.strong))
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
