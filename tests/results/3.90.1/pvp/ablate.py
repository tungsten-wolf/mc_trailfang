"""Remove one decision at a time and rerun the corresponding Paper encounters.

All paths are explicit. Existing directories are verified, never repaired
or overwritten. See README.md for the baseline runs with all rules active.
"""
from __future__ import annotations
import argparse, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from freeze import HERE, RUNNER, collect
from audit import audit
from controls import COMBOS
from types import SimpleNamespace
sys.path.insert(0,str(HERE.parent/'wilderness'))
from study import PAPER, digest
sys.path.insert(0,str(PAPER))
import matrix, offline, rivals
from support import cases

# Deliberately shared small sets. Interaction estimates require all four
# combinations on exactly the same scenes and with the same starting offsets.
DRY_WET='g01 g04 g07 g10 g14 g16'.split()
WILD='w01 w02 w03 w04'.split()
ARENA={
    'single':DRY_WET,'shore':DRY_WET,'neither':DRY_WET,
    'relay':DRY_WET,'edge':'g05 g06 g09'.split(),'rear':'g07 w09 m07 m12'.split(),
    'cross':[f'm{i:02}' for i in range(1,18)], 'hide':WILD, 'late':WILD,
}
FIELD=('single','shore','neither','relay','bank')
AMBUSH=('answer','account','keep','consume')
DEFENSE=('cover','answer','keep','consume')
NATURAL=('field','logout','rival','active')
MODES=tuple(k for k in COMBOS if k!='full')

def plan(mode,suite):
    if suite=='arena':return ARENA.get(mode,[])
    if suite=='field' and mode in FIELD:
        kinds=('dry','pour','kite') if mode in ('single','shore','neither') else ('dry','pour')
        return [k for k,(_,style,n,run)in matrix.matrix() if run==6 and n in (6,12) and style in kinds]
    if suite=='logout' and mode in ('late','hide'):
        return [k for k,(_,style,n,run,feral)in offline.matrix('first')
                if style in ('wild','switch','pour') and feral]
    if suite=='rival' and mode in AMBUSH:
        return [k for k,(_,style,n,run,feral,m)in rivals.matrix('first')
                if (style,n,feral,m) in {('dry',6,0,6),('dry',6,0,12),('pour',12,0,12),
                                       ('pour',12,1,6),('switch',12,1,12)}]
    if suite=='active' and mode in ('focus','press','combine','ahead'):
        return [k for k,_ in cases(True)]
    if suite=='active' and mode in DEFENSE:
        return [k for k,(_,style,n,run,helper,barding,m) in cases(True) if n==m]
    return []

def keys(selected=None):
    return [(mode,kind,names) for mode in MODES for kind in ('arena',*NATURAL)
            if (not selected or mode in selected or kind in selected or mode+'-'+kind in selected)
            and (names:=plan(mode,kind))]

def verify_jar(path,mode):
    known={key:d for d,key in (l.split()for l in (HERE/'controls.sha256').read_text().splitlines() if l.strip())}
    assert set(known)==set(COMBOS) and len(set(known.values()))==len(known)
    if digest(path)!=known[mode]:raise ValueError((mode,path))
    return known[mode]

def check_natural(path,worlds,jar,suite,k):
    if suite=='field':
        return matrix.verify(path,worlds,dict(matrix.matrix())[k],jar)
    if suite=='rival':
        return rivals.validate(path,worlds,jar,dict(rivals.matrix('first'))[k],False)
    if suite=='logout':
        return offline.check(path,worlds,jar,dict(offline.matrix('first'))[k],False)
    sector,style,n,i,helper,barding,m=dict(cases(True))[k]
    assert (path/'support.txt').read_text().strip()=='fight 0 20'
    assert int((path/'escort.txt').read_text())==m
    return matrix.verify(path,worlds,(sector,style,n,i),jar)

def run_one(opts,item,runner):
    mode,suite,names=item
    raw=opts.raw/mode/suite
    jar=opts.jars/f'team-ctrl{mode}.jar'
    verify_jar(jar,mode)
    if opts.run:
        raw.mkdir(parents=True,exist_ok=True)
        def call(key,*args):
            with (raw/(key+'-run.log')).open('ab') as f:
                subprocess.run([sys.executable,'-Bu',*args],stdout=f,stderr=subprocess.STDOUT,check=True)
        if suite=='arena':
            call('arena',runner,opts.paper,jar,raw,*names,'--jobs','1','--n','8','--offset','8','--sizes','1,3,6,12')
        elif suite=='active':
            for k in names:
                target=raw/k
                sector,style,n,i,helper,barding,m=dict(cases(True))[k]
                if not target.exists():
                    call(k,PAPER/'run.py',opts.paper,target,'--world',opts.worlds/f'warm{sector}',
                         '--layout',opts.worlds/f'find{sector}'/'layout.csv','--seed',str(matrix.SEEDS[sector]),
                         '--jar',jar,'--pattern',style,'--pack',str(n),'--offset',str(i),'--rate','20',
                         '--support','fight','--escort',str(m))
                check_natural(target,opts.worlds,jar,suite,k)
                print(mode,suite,k,'ok',flush=True)
        else:
            entry={'field':'matrix','rival':'rivals','logout':'offline'}[suite]
            call(suite,PAPER/(entry+'.py'),opts.paper,opts.worlds,jar,raw,*names,'--jobs','1')
    if opts.freeze:
        root=opts.out/mode/suite
        if suite=='arena':
            if not root.exists():
                collect(SimpleNamespace(out=root,raw=[raw],runner=runner,jar=jar,groups=names,
                                        offset=8,n=8,sizes=[1,3,6,12]))
            audit(root,runner,jar)
        else:
            from contrasts import archive,verify
            if not root.exists():archive(root,opts.worlds,raw,jar,suite,mode,names)
            verify(root,suite,mode,names)
    print('done',mode,suite,len(names),flush=True)

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('sets',nargs='*',help='modes, suite names or mode-suite, e.g. cover-active')
    for q in ('paper','worlds','raw','jars'):p.add_argument('--'+q,type=Path)
    p.add_argument('--out',type=Path,default=HERE/'controls')
    p.add_argument('--runner',type=Path,default=RUNNER)
    p.add_argument('--jobs',type=int,default=1)
    p.add_argument('--run',action='store_true')
    p.add_argument('--freeze',action='store_true')
    opts=p.parse_args()
    valid=set(MODES)|{'arena',*NATURAL}|{a+'-'+b for a,b,_ in keys()}
    if set(opts.sets)-valid:p.error('Unknown intervention')
    groups=keys(opts.sets)
    if not (opts.run or opts.freeze):
        for mode,kind,names in groups:print(mode,kind,len(names),' '.join(names))
        print(len(groups),'batches,',sum(len(c)for _,_,c in groups),'servers')
    else:
        for arg in ('worlds','raw','jars',*(['paper']if opts.run else [])):
            if not getattr(opts,arg):p.error('--'+arg+' required')
        with ThreadPoolExecutor(max_workers=opts.jobs) as pool:
            list(pool.map(lambda item:run_one(opts,item,opts.runner),groups))
