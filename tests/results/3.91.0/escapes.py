"""Fleeing an equipped player and responding after the player removes armor.

Input is deliberately limited to the two new maps, separate fresh and
turn/attack-limited opponents. A map is repeated in both conditions.
"""
from __future__ import annotations

from argparse import ArgumentParser
from collections import Counter, defaultdict
import json
from pathlib import Path
from types import SimpleNamespace
from tempfile import TemporaryDirectory
import math
import shutil
import subprocess
import sys

from escape_build import ARMS
import sentries
from verify import BEFORE, AFTER, HERE, ROOT, expected, sha

SOURCES = (BEFORE, AFTER)
STUDIES = ('fresh','limited')
LABELS = ('repeat', *ARMS)
FIELDS = ('cleanWin deaths lostBy wipe unobserved hitAfter returned directFinal recent15 '
          'airborne wetAtEnd inside reversed stalled guardPlayerHits dogFall ports').split()


def manifest():
    stamps = {s: h for h, s in (line.split() for line in (HERE/'escape.sha256').read_text().splitlines())}
    assert set(stamps)==set(ARMS) and len(set(stamps.values()))==len(ARMS)
    assert all(len(h)==64 for h in stamps.values())
    stamps['repeat']=expected(AFTER)
    for v in SOURCES:stamps[v]=expected(v)
    return stamps


def group(n,m):
    return f'{n}v{m}'


def plan(lib,suite,n,m):
    names={name for name in sentries.plan(lib,suite)
           if name.split('-')[2]==str(n) and name.split('-')[-1]==str(m)}
    assert len(names)==4
    return names


def collect(lib,o,suite,label):
    names=plan(lib,suite,o.n,o.m)
    jar=ROOT/'releases'/f'TrailFang-{AFTER}.jar' if label=='repeat' else o.jars/(label+'.jar')
    assert sha(jar)==manifest()[label]
    root=o.data/group(o.n,o.m)
    dest=root/'rivals'/suite/label
    raw=o.raw/suite/label
    if dest.exists():
        assert not o.overwrite_check, dest
        return
    if o.paper:
        subprocess.run([sys.executable,'-Bu',lib.api.PAPER/'rivals.py',o.paper,o.worlds,jar,raw,
                        *sorted(names),'--suite',suite,'--strong','--jobs',str(o.jobs)],check=True)
    root.mkdir(parents=True,exist_ok=True)
    with TemporaryDirectory(dir=root) as tmp:
        stage=Path(tmp)/'unpacked'/'rivals'/suite
        lib.absent.freeze(stage,suite,SimpleNamespace(raw=raw,worlds=o.worlds,jar=jar,label=label),names)
        output=Path(tmp)/'store'/'rivals'/suite/label
        src=stage/label
        lib.frames.compress(src,output)
        for f in src.glob('*.csv.gz'):
            if f.name!='tracks.csv.gz':shutil.copyfile(f,output/f.name)
        lib.frames.verify(output)
        lib.absent.audit(output,suite,names)
        dest.parent.mkdir(parents=True,exist_ok=True)
        output.rename(dest)


def losses(lib,folder,chosen):
    """Only count deaths with an actual lifecycle event, not lost observation.

    Coordinates are sampled, usually once per four ticks. No interpolation.
    A missing frame leaves a death uncategorized, never automatically safe.
    """
    dead={}
    tag=lib.absent.tag
    recent=defaultdict(list)
    for r in lib.api.rows(folder/'lifecycle.csv.gz'):
        k=tag(r)
        i=int(r['slot'])
        if k not in chosen or not 0<=i<chosen[k]['team'] or r['event']!='DIED':continue
        assert (k,i) not in dead
        dead[k,i]=int(r['tick'])
    for k,v in chosen.items():
        assert sum(key==k for key,i in dead)==v['deaths']
    for r in lib.api.rows(folder/'hits.csv.gz'):
        a=(tag(r),int(r['victim']))
        if a in dead:recent[a].append((int(r['tick']),int(r['source']),r['type']))
    track=defaultdict(dict)
    for r in lib.api.rows(folder/'tracks.csv.gz'):
        k=tag(r)
        if k not in chosen:continue
        i=int(r['slot'])
        if i!=-1 and (k,i) not in dead:continue
        t=int(r['tick'])
        assert t not in track[k,i]
        track[k,i][t]=(*(int(r[q])*.001 for q in 'xyz'), int(r['ground']),int(r['wet']),r['why'])
    for (k,i),t in dead.items():
        v=chosen[k]
        hist=recent[k,i]
        assert hist and not any(x[0]>t for x in hist)
        v['directFinal']+=int(hist[-1]==(t,-1,'ENTITY_ATTACK'))
        v['recent15']+=int(any(p==-1 and 0<t-j<=15 for j,p,_ in hist))
        dog=track[k,i]
        foe=track[k,-1]
        frames=sorted(j for j in dog.keys() & foe.keys() if 0<t-j<=49)
        if not frames:continue
        v['lastHidden']+=dog[frames[-1]][5]=='HIDING'
        v['wetAtEnd']+=dog[frames[-1]][4]
        v['airborne']+=sum(not dog[j][3] and not dog[j][4] for j in frames if t-j<=16)>=2
        v['inside']+=max(math.dist(dog[j][:3:2],foe[j][:3:2]) for j in frames)<6.75
        slow=back=0
        for a,b in zip(frames,frames[1:]):
            if t-b>22 or b-a>4:continue
            x,_,z=dog[a][:3]
            dx=dog[b][0]-x
            dz=dog[b][2]-z
            rx=x-foe[a][0]
            rz=z-foe[a][2]
            slow+=dog[b][3] and math.hypot(dx,dz)<.04*(b-a)
            back+=dx*rx+dz*rz<-.04*(b-a)*max(.01,math.hypot(rx,rz))
        v['reversed']+=back>=2
        v['stalled']+=slow>=2
    for v in chosen.values():
        for f in FIELDS+['lastHidden']:v.setdefault(f,0)
        for name in 'directFinal recent15 airborne wetAtEnd inside reversed stalled lastHidden'.split():
            assert 0<=v[name]<=v['deaths'],(name,v[name],v['deaths'])
        v['hitAfter']=int(v['bitesAfter']>0)


def read(lib,o,suite,label):
    if label in SOURCES:
        src=sentries.location(lib,sentries.DATA,suite,label)
        names=sentries.plan(lib,suite)
    else:
        src=o.data/group(o.n,o.m)/'rivals'/suite/label
        names=plan(lib,suite,o.n,o.m)
    meta=json.loads((src/'origin.json').read_text())
    assert meta['jar']==manifest()[label] and not meta.get('armor')
    if 'frameArchive' in meta:lib.frames.verify(src)
    rows=lib.absent.audit(src,suite,names)
    picked={k:Counter(v) for k,v in rows.items() if (v['team'],v['escort'])==(o.n,o.m)}
    assert len(picked)==64
    assert all(v['logout']==1 and v['absenceChecks']==v['tick'] and v['feral']==1 and
               v['style'] in ('wild','switch') and not v['guardOnGuard'] and
               not v['escortOnEscort'] for v in picked.values())
    losses(lib,src,picked)
    return picked


def report(lib,all_rows):
    print('style','arm','matches',*FIELDS,'lastHidden','deaths per fight paired vs 3.91.0')
    baseline=all_rows[AFTER]
    for style in ('wild','switch'):
        keys=sorted(k for k,v in baseline.items() if v['style']==style)
        for name,rows in all_rows.items():
            assert rows.keys()==baseline.keys()
            pairs=[]
            for key in keys:
                a,b=Counter(baseline[key]),Counter(rows[key])
                stop=min(a['tick'],b['tick'])
                for row in a,b:
                    row['lostBy']=sum(j<=stop for j in row['lethal'])
                pairs.append((a,b))
            sums=[sum(v[field] for p,v in pairs)for field in FIELDS+['lastHidden']]
            interval=list(lib.paired.bootstrap(pairs,['deaths']))[0][1:]
            print(style,name,len(keys),*sums,*(round(q,4) for q in interval))


def main():
    cli=ArgumentParser(description=__doc__)
    cli.add_argument('--study',type=Path,default=sentries.STUDY)
    cli.add_argument('--data',type=Path,default=HERE/'escapes')
    cli.add_argument('--raw',type=Path)
    cli.add_argument('--jars',type=Path)
    cli.add_argument('--paper',type=Path)
    cli.add_argument('--worlds',type=Path)
    cli.add_argument('--suite',choices=STUDIES)
    cli.add_argument('--n',type=int,choices=(6,12),default=12)
    cli.add_argument('--m',type=int,choices=(6,12),default=6)
    cli.add_argument('--jobs',type=int,default=1)
    cli.add_argument('--controls',nargs='*',choices=LABELS,default=list(LABELS))
    cli.add_argument('--overwrite-check',action='store_true')
    cli.add_argument('--collect-only',action='store_true')
    o=cli.parse_args()
    if not __debug__:cli.error('Keep assertions enabled')
    if o.raw and not(o.jars and o.worlds):cli.error('Need --jars and --worlds for collection')
    if (o.paper or o.collect_only) and not o.raw:cli.error('Need --raw')
    if len(set(o.controls))!=len(o.controls):cli.error('Duplicate controls')
    lib=sentries.libraries(o.study)
    for suite in ([o.suite] if o.suite else STUDIES):
        for name in o.controls:
            if o.raw:collect(lib,o,suite,name)
        if o.collect_only:continue
        arms={name:read(lib,o,suite,name) for name in (*SOURCES,*o.controls)}
        report(lib,arms)


if __name__=='__main__':main()
