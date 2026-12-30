"""Run matched trials, with all sizes of one scenario in the same isolated Paper instance."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import argparse, hashlib, csv, sys, subprocess

HERE=Path(__file__).resolve().parent
# Each line shares a fixture. The first dry run always starts before any liquid.
GUARD = """PLAIN KITE DRY STREAM CYCLE PLATE
PLAIN STAND DRY FEET SELF PLATE
POST BACK DRY STREAM FEET PLATE
HALL KITE DRY STREAM DROP PLATE
RIDGE RUN DRY CROSS SELF PLATE
LAVA STAND DRY CROSS STREAM PLATE
PLAIN RAID DRY STREAM CYCLE PLATE
PLAIN KITE FEINT FEET DROP PLATE
LANES STAND DRY STREAM FEET PLATE
STAIR BACK DRY STREAM FEET PLATE
PLAIN KITE DRY STREAM CYCLE DEPTH
PLAIN CIRCLE DRY FEET SELF EDGE
PLAIN PUSH DRY STREAM CYCLE IRON
PLAIN KITE DRY STREAM CYCLE HEAVY
PLAIN RUN DRY SELF STREAM PLATE
PLAIN KITE DRY STREAM CYCLE COAT""".splitlines()
WILD = [(style,gear,duty) for duty in ('WILD','VACANT','NEAR')
        for style,gear in [('HUNT','HEAVY'),('KITE','PLATE'),('SWAP','HEAVY'),('TRAP','HEAVY')]
        if duty!='NEAR' or style!='KITE']
HELD = [("RUSH","PLATE"),("TURN","PLATE"),("RUSH","DEPTH"),("TURN","HEAVY"),("RUSH","IRON"),("TURN","COAT")]
MAGMA="""TUNNEL BAIT FROST
TUNNEL BAIT SNEAK
SIDE BAIT FROST
ROAD BAIT FROST
ROAD BAIT SNEAK
TUNNEL ONCE FROST
TUNNEL RAID FROST
TUNNEL BAIT NONE
ROAD SHIFT FROST
FLAT BAIT FROST
SKIP BAIT FROST
ROAD RAID FROST
SIDE RAID FROST
TUNNEL DODGE FROST
ROAD DODGE FROST
TUNNEL IRON FROST
ROAD IRON SNEAK""".splitlines()


def plans(sizes):
    # Compact, fixed-order development courses. Their lane placement differs
    # from the full comparison so these are never pooled with matched runs.
    for key, subset in [('dry', ((0,0),(6,0),(13,0),(3,0),(5,0))),
                        ('ford', ((0,1),(6,1),(2,1),(1,2),(0,2),(3,1))),
                        ('edge', ((9,2),(5,1),(8,2),(10,1),(11,2),(13,1)))]:
        yield key, [f'FLOOD_{v[0]}_{v[1]}_{v[2+j]}_{n}_{v[-1]}' for i,j in subset
                    for v in [GUARD[i].split()] for n in sizes]
    for i,test in enumerate(GUARD,1):
        terrain,style,*policies,gear=test.split()
        yield f'g{i:02}',[f'FLOOD_{terrain}_{style}_{policy}_{n}_{gear}' for n in sizes for policy in policies]
    for i,(style,gear) in enumerate(HELD,1):
        yield f'h{i:02}',[f'FLOOD_PLAIN_{style}_{policy}_{n}_{gear}' for n in sizes for policy in ('DRY','STREAM','CYCLE')]
    for i,(style,gear,duty) in enumerate(WILD,1):
        yield f'w{i:02}',[f'FLOOD_PLAIN_{style}_{policy}_{n}_{gear}_{duty}' for n in sizes for policy in ('DRY','STREAM')]
    for i,test in enumerate(MAGMA,1):
        course,style,gear=test.split()
        yield f'm{i:02}',[f'EMBER_{course}_{w}_{n}G_{style}_{gear}' for n in sizes for w in ('1' if course=='FLAT' else '12')]
    for j,group in enumerate(((0,1,2,3,4),(5,6,7,8)),1):
        yield f'f{j:02}',[f'EMBER_{course}_{w}_1_{style}_{gear}' for idx in group
                        for course,style,gear in [MAGMA[idx].split()] for w in '12']
    yield 'f03',[f'EMBER_TUNNEL_{w}_3_BAIT_FROST'for w in '12']


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('paper',type=Path)
    p.add_argument('jar',type=Path)
    p.add_argument('out',type=Path)
    p.add_argument('groups',nargs='*')
    p.add_argument('--jobs',type=int,default=1)
    p.add_argument('--sizes',default='1,3,6,12')
    p.add_argument('--n',type=int,default=6)
    p.add_argument('--rate',type=int,default=100)
    p.add_argument('--offset',type=int,default=0)
    p.add_argument('--timing',action='store_true')
    p.add_argument('--cycles',type=int,default=1)
    a=p.parse_args()
    sizes=list(map(int,a.sizes.split(',')))
    if not sizes or len(set(sizes))!=len(sizes) or set(sizes)-{1,3,6,12}:p.error('Invalid team sizes')
    options=dict(plans(sizes))
    tests=a.groups or [k for k in options if k not in ('ford','dry','edge')]
    if set(tests)-options.keys() or len(set(tests))!=len(tests):p.error('Unknown or repeated group')
    a.out.mkdir(parents=True,exist_ok=True)
    digest=hashlib.sha256(a.jar.read_bytes()).hexdigest()
    def run(key):
        path=a.out/key
        requested=options[key]
        cmd=[sys.executable,'-Bu',HERE/'run.py',a.paper,a.jar,path,','.join(requested),
             '--repeat',str(a.n),'--rate',str(a.rate),'--offset',str(a.offset),'--cycles',str(a.cycles),'--trace']
        if a.timing:cmd.append('--timing')
        if not path.exists():
            with (a.out/(key+'.log')).open('wb') as out:
                subprocess.run(cmd,stdout=out,stderr=subprocess.STDOUT,check=True)
        if (path/'jar.sha256').read_text().strip()!=digest:raise ValueError('Digest mismatch '+key)
        with (path/'trials.csv').open() as stream:
            records=list(csv.DictReader(stream))
        keys={(r['scene'],int(r['run'])) for r in records}
        if len(keys)!=len(records) or keys!={(s,i+a.offset) for s in requested for i in range(a.n*a.cycles)}:
            raise ValueError('Bad trial set '+key)
        if a.timing and not (path/'timing.csv').exists():raise ValueError('Missing timing '+key)
        print('ok',key,len(records),flush=True)
    with ThreadPoolExecutor(max_workers=a.jobs) as pool:
        for r in pool.map(run,tests):pass

if __name__=='__main__':
    main()
