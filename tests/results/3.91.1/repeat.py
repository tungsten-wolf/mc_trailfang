"""Re-run the last release's checks and compare individual outcomes.
The reference is archived once. Each new observation includes its own jar hash.
"""
from __future__ import annotations
import argparse
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
BEFORE, AFTER = '3.91.0','3.91.1'
sys.path.insert(0,str(HERE.parent/BEFORE))
import verify as v
import posts
import regression

# plan -> modes, requested tick rate, repeat count, repeat index
PLANS = {'paper': (v.MODES,88,8,0),
         'regular': (('banks','rims','shoal'),20,4,4),
         'guards': (('post',),88,4,0)}
SUITES = (*PLANS,'regression')


def capture(root,folder,suite,requested):
    dst=folder/suite
    if suite=='regression':
        assert not requested
        dst.mkdir(parents=True,exist_ok=True)
        regression.export(root,dst/AFTER,AFTER)
        return
    modes,rate,count,offset=PLANS[suite]
    assert not requested or set(requested)<=set(modes)
    v.capture(root,dst,AFTER,requested or modes,rate,count,offset)


def basic(data,version,mode):
    key=(lambda r:(r['kind'],r['kit'])) if mode=='armor' else (lambda r:r['test'])
    t=v.unique(v.read(data,version,mode),key)
    if mode=='armor':
        assert len(t)==612 and len({k for k,item in t})==51
        assert {item for k,item in t}==set(v.KIT)
    elif mode=='recall':
        good={'SINGLE','NETHER','GROUP','SECOND'}
        assert set(t)==good|{'LOCAL','OTHER','CANCEL','NOGROUND','CHANGED','VETO','QUIT','INACTIVE'}
        for k,r in t.items():
            assert int(r['tickets'])==0 and int(r['button'])==int(k not in ('LOCAL','OTHER'))
            assert (int(r['unloaded'])>0)==(k!='LOCAL')
            assert int(r['arrived'])==int(k in good) and int(r['attempt'])==int(k in good or k=='VETO')
            assert (r['here']=='true')==(k in good or k=='LOCAL')
            if k in good:
                assert int(r['loaded'])>0 and r['sameOwner']==r['gear']==r['recorded']=='true'
                assert r['sitting']=='false'
            if k in ('CHANGED','NOGROUND','INACTIVE','VETO'):assert int(r['loaded'])>0
    elif mode=='trial':
        assert len(t)==20
        for name,r in t.items():
            assert r['origin']==('CUSTOM' if name=='ordinary' else
                'SPAWNER' if name.startswith('ordinary') or name=='regular' else 'TRIAL_SPAWNER')
            assert r['real']==('1' if name=='live' else '0') and r['ports']=='0'
        for k in ('ordinary','regular','wall','pet','named','start40'):
            assert int(t[k]['lock'])==int(t[k]['hit'])==0,k
        for k in ('live','day','other','breeze','skeleton','start31'):
            assert int(t[k]['hit'])>0 and int(t[k]['lock'])>0,k
        for k in ('ordinary28','ordinary42','trial28','trial42','trial48','trial49'):
            assert t[k]['passed']=='1' and int(t[k]['hit'])>int(t[k]['hitsAfter']),k
        for k in ('flee','trial42','trial48'):
            assert int(t[k]['hitsAfter'])>0 and int(t[k]['beyond32'])>0,k
        for k in ('trial49','beyond','ordinary42'):
            assert t[k]['hitsAfter']=='0' and int(t[k]['late'])==0,k
    else:
        raise ValueError(mode)
    return t


def load(folder,version,suite,mode):
    if suite=='regression':
        src=folder/version
        obs=regression.load(src,version)
        regression.pace(src,obs['pace'])
        regression.speed.water(src,True)
        return obs
    meta=v.info(folder,version,mode)
    _,rate,count,first=PLANS[suite]
    assert (meta['rate'],meta['runs'],meta['first'])==(rate,count if mode in v.TRACKED else 1,first)
    if mode=='post':return posts.observed(folder,version)[1]
    if mode not in v.COURSES:return basic(folder,version,mode)
    table=v.unique(v.read(folder,version,mode),v.key)
    v.layout(mode,table,meta)
    span=345 if mode in ('rims','climb') else 260
    assert v.audit_tracks(folder,version,mode,table)==len(table)*span
    return {k:r for k,r in table.items() if k[0]!='pool'}


def compare(name,a,b,detail):
    assert a.keys()==b.keys()
    summary=v.paired(a,b)
    x,y=summary['goals']
    print(name,len(a),*(f'{k}={x[k]}>{y[k]}' for k in x if k!='n' and (x[k] or y[k] or k=='fall')),
          *(f'{f}={summary[f]}' for f in ('gained','missed','newFalls','arrivalTicks')))
    if detail:
        for k in sorted(a):
            one,two=a[k],b[k]
            if v.arrive(one) and not v.arrive(two) or any(int(one[f])==0<int(two[f]) for f in ('port','fall','over')):
                print('changed',name,*k,*[(f,one[f],two[f]) for f in ('goal','fall','over','port','endGap','again')])
    return summary


def report(root,ref,suite,requested,detail,old_only):
    modes=PLANS[suite][0] if suite in PLANS else ['regression']
    if requested:
        assert suite!='regression' and set(requested)<=set(modes)
        modes=requested
    combined={}
    for mode in modes:
        a=load(ref/suite,BEFORE,suite,mode)
        b=load(root/suite,AFTER,suite,mode) if not old_only else a
        assert a.keys()==b.keys()
        if mode=='regression':
            regression.compare(a,b,detail)
        elif mode=='post':
            for version,items in ((BEFORE,a),(AFTER,b)):
                if old_only and version==AFTER:continue
                print(mode,version,posts.summarize(items.values()))
        elif mode in v.COURSES:
            compare(mode,a,b,detail)
            group='shorelines' if mode in v.SWIM else 'ground'
            bank=combined.setdefault(group,({},{}))
            for dest,items in zip(bank,(a,b)):
                dest.update({(mode,*k):r for k,r in items.items()})
        else:
            if mode=='armor':
                for k in a:assert a[k]==b[k],(k,a[k],b[k])
            print(mode,len(a),'checks per version')
    for name,tables in combined.items():compare(suite+' '+name,*tables,False)


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument('suites',nargs='*')
    cli.add_argument('--capture',type=Path)
    cli.add_argument('--data',type=Path,default=HERE/'repeat')
    cli.add_argument('--reference',type=Path,default=HERE.parent/BEFORE)
    cli.add_argument('--modes',nargs='+')
    cli.add_argument('--baseline-only',action='store_true')
    cli.add_argument('--detail',action='store_true')
    args=cli.parse_args()
    if not set(args.suites)<=set(SUITES):cli.error('Choose from '+', '.join(SUITES))
    if args.modes and len(args.suites)!=1:cli.error('Use --modes with a single suite')
    if args.capture:
        if args.baseline_only or len(args.suites)!=1:cli.error('Capture one suite at a time')
        capture(args.capture,args.data,args.suites[0],args.modes)
    for name in args.suites or SUITES:
        report(args.data,args.reference,name,args.modes,args.detail,args.baseline_only)
