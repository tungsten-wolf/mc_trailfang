"""Feral guards versus a player with a standing wolf pack after an actual logout."""
from __future__ import annotations

import argparse
from collections import defaultdict
import json
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
from types import SimpleNamespace

from verify import BEFORE, AFTER, HERE, ROOT, expected, sha

STUDY = HERE.parent / BEFORE / 'wilderness'
DATA = HERE / 'sentries'
SUITES = ('first','fresh','limited')
VERSIONS = (BEFORE,AFTER)
METRICS = ('cleanWin deaths lostBy wipe unobserved escortDeaths hitAfter struckAgain retargeted '
           'returned hidAny afterReturn guardWolfHits escortWolfHits guardPlayerHits dogFall stuck ports').split()


def libraries(study):
    sys.path.insert(0, str(study.resolve()))
    import absent, frames, sentry, paired, study as api, routes
    assert api.HERE == study.resolve()
    return SimpleNamespace(absent=absent,frames=frames,sentry=sentry,paired=paired,api=api,routes=routes)


def location(lib,data,suite,version):
    if version==BEFORE:return lib.sentry.folder(suite,'candidate')
    return data/'rivals'/suite/version


def plan(lib,suite):
    names = lib.sentry.plan(suite)
    assert len(names)==(8 if suite=='first' else 16)
    return names


def collect(lib,root,raw,suite,paper,worlds,jobs):
    """The prior release has already been checked on these same sites."""
    names=plan(lib,suite)
    jar=ROOT/'releases'/f'TrailFang-{AFTER}.jar'
    target=location(lib,root,suite,AFTER)
    if target.exists():raise FileExistsError(target)
    if paper is not None:
        runner=lib.api.PAPER/'rivals.py'
        subprocess.run([sys.executable,'-Bu',runner,paper,worlds,jar,raw,*sorted(names),
                        '--suite',suite,'--strong','--jobs',str(jobs)],check=True)
    # Keep the physical source and export only non-identifying tables. Verify
    # that frame deltas reconstruct the identical uncompressed CSV byte stream.
    root.mkdir(parents=True,exist_ok=True)
    with TemporaryDirectory(dir=root) as tmp:
        stage=Path(tmp)/'unpacked'/'rivals'/suite
        args=SimpleNamespace(raw=raw,worlds=worlds,jar=jar,label=AFTER)
        lib.absent.freeze(stage,suite,args,names)
        output=Path(tmp)/'store'/'rivals'/suite/AFTER
        source=stage/AFTER
        lib.frames.compress(source,output)
        for f in source.glob('*.csv.gz'):
            if f.name!='tracks.csv.gz':shutil.copyfile(f,output/f.name)
        lib.frames.verify(output)
        lib.absent.audit(output,suite,names)
        target.parent.mkdir(parents=True,exist_ok=True)
        if not output.resolve().is_relative_to(Path(tmp).resolve()) or not target.resolve().is_relative_to(root.resolve()):
            raise ValueError('Unexpected output path')
        output.rename(target)


def load(lib,root,suite,version):
    folder=location(lib,root,suite,version)
    meta=json.loads((folder/'origin.json').read_text(encoding='ascii'))
    assert meta['jar']==expected(version) and not meta.get('armor')
    if 'frameArchive' in meta:lib.frames.verify(folder)
    # The original suite contains other matches. Audit the whole source
    # before selecting the recorded feral equipment-switch condition.
    names=plan(lib,suite)
    all_rows=lib.absent.audit(folder,suite,None if suite=='first' and version==BEFORE else names)
    picked={k for k,v in all_rows.items() if v['feral']==1 and v['style'] in ('wild','switch')}
    assert len(picked)==(124 if suite=='first' else 256)
    results=lib.routes.marks(folder,all_rows,picked)
    assert results.keys()==picked
    return results,meta


def compare(lib,root,suite):
    (a,x),(b,y)=[load(lib,root,suite,v)for v in VERSIONS]
    assert a.keys()==b.keys()
    for i in plan(lib,suite):
        for f in ('layout','n'):assert x['groups'][i][f]==y['groups'][i][f]
    pairs={}
    for key in sorted(a):
        p,q=a[key],b[key]
        assert p['feral']==q['feral']==1 and p['escort']==q['escort'] in (6,12)
        assert p['team']==q['team'] in (6,12)
        stop=min(p['tick'],q['tick'])
        for s in p,q:
            s['common']=stop
            s['lostBy']=sum(t<=stop for t in s['lethal'])
            assert 0<=s['lostBy']<=s['deaths']<=s['team']
            assert s['hitAfter']==int(s['bitesAfter']>0)
            assert not s['guardOnGuard'] and not s['escortOnEscort']
            assert s['logout']==1 and s['absenceChecks']==s['tick']
        pairs[key]=(p,q)
    return pairs


def report(lib,suite,pairs,by_size=False):
    fields=METRICS
    groups=defaultdict(list)
    for (p,q) in pairs.values():
        for n,m in ([(0,0),(p['team'],p['escort'])] if by_size else [(0,0)]):
            groups[p['style'],n,m].append((p,q))
    report=[]
    for (style,n,m),group in sorted(groups.items()):
        summary={}
        for k,d,lo,hi in lib.paired.bootstrap(group,fields):
            left=sum(p[k] for p,q in group)
            right=sum(q[k] for p,q in group)
            up=sum(p[k]<q[k] for p,q in group)
            down=sum(p[k]>q[k] for p,q in group)
            summary[k]=(left,right,up,down,d,lo,hi)
        print(suite,style,n,m,len(group),*(f'{k}={summary[k][0]}>{summary[k][1]}'for k in
              ('cleanWin','hitAfter','deaths','lostBy','wipe','unobserved')),summary['cleanWin'][-2:])
        report.append(dict(suite=suite,style=style,n=n,m=m,pairs=len(group),summary=summary))
    return report


def main():
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--study',type=Path,default=STUDY)
    p.add_argument('--data',type=Path,default=DATA)
    p.add_argument('--suite',choices=SUITES,nargs='+',default=list(SUITES))
    p.add_argument('--paper',type=Path,help='Start isolated Paper instances before capture')
    p.add_argument('--worlds',type=Path)
    p.add_argument('--capture',type=Path,help='Root of per-suite raw observations')
    p.add_argument('--jobs',type=int,default=1)
    p.add_argument('--size',action='store_true')
    p.add_argument('--html',type=Path)
    p.add_argument('--summary',type=Path)
    args=p.parse_args()
    if args.paper and not args.capture:p.error('--paper requires --capture')
    if args.capture and not args.worlds:p.error('--capture requires --worlds')
    if not 1<=args.jobs<=4:p.error('use one to four workers')
    if len(args.suite)!=len(set(args.suite)):p.error('repeated suite')
    lib=libraries(args.study)
    archive={}
    result=[]
    for suite in args.suite:
        if args.capture:collect(lib,args.data,args.capture/suite,suite,args.paper,args.worlds,args.jobs)
        pairs=compare(lib,args.data,suite)
        result.extend(report(lib,suite,pairs,args.size))
        if args.html:archive[suite]=pairs
    if args.summary:
        args.summary.parent.mkdir(parents=True,exist_ok=True)
        packet=dict(versions=VERSIONS,hashes=list(map(expected,VERSIONS)),groups=result)
        args.summary.write_text(json.dumps(packet,sort_keys=True,indent=2)+'\n',encoding='ascii')
    if args.html:
        import sentry_view
        sentry_view.render(lib,args.data,archive,result,args.html)


if __name__=='__main__':main()
