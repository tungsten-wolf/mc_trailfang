"""Reproduce the 3/6/12 wolf bridge, basalt and ravager contact trials."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import argparse, subprocess, sys
HERE=Path(__file__).resolve().parent
RESULTS=HERE.parents[1]/'results/3.90.1/team'
RATES={'Q':110,'N':100,'R':105,'B':105}
MOBS='SLIME MAGMA IRON RAVAGER HOGLIN'.split()
SIZES={'pack':3,'six':6,'twelve':12}

def plans():
    for group,n in SIZES.items():
        yield f'Q-{group}-0',n,6,2,['BASINTEE'],MOBS
        yield f'N-{group}-0',n,6,4,['NATURAL'],MOBS
    yield 'R-pack-0',3,12,2,['BASINTEE','STEM','BASINRIM'],['RAVAGER']
    for group in ('six','twelve'):
        yield f'B-{group}-0',SIZES[group],12,2,['BASINTEE'],['RAVAGER']

def scenes(ground,mobs):
    return [f'BODY_{s}_{m}_{mode}' for s in ground for m in mobs for mode in ('FIGHT','HUNT')]

def execute(job):
    key,_,size,cycles,floors,mobs=job
    q=args.out/key
    config=[sys.executable,'-Bu',HERE/'run.py',args.paper,args.jar,q,','.join(scenes(floors,mobs)),
        '--nether','--repeat',str(size),'--cycles',str(cycles),'--rate',str(args.rate or RATES[key[0]]),
        '--body-team',key.split('-')[1],'--body-seed','84151','--team-motion','run','--team-ticks','480']
    if key[0]=='N':config+=['--body-crops',crop]
    with (args.out/(key+'.log')).open('wb')as f:subprocess.run(config,stdout=f,stderr=subprocess.STDOUT,check=True)
    print('ok',key,flush=True)

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('paper',type=Path)
    p.add_argument('jar',type=Path)
    p.add_argument('out',type=Path)
    p.add_argument('--jobs',type=int,default=1)
    p.add_argument('--rate',type=int,help='Override the requested rate of each original batch')
    args=p.parse_args()
    sys.path.insert(0,str(RESULTS))
    import sites
    args.out.mkdir(exist_ok=False,parents=True)
    crop=args.out/'explore12.gz'
    sites.write('explore',crop,13)
    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        list(pool.map(execute,plans()))
