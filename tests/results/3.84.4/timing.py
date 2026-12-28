"""Three exploratory ways to react to a long-range release. Never install a pilot JAR."""
import argparse
from collections import defaultdict
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
from trials import ROOT, FIELD, HERE, digest, trial, release, build_control
from collect import read, identity
from motion import rows, windows

MODES = ('off', 'full', 'wait', 'slope', 'turn')
GRADES = ('down', 'up', 'flat')
SCENES = 'PIGSPEAR,PIGRUN,PIGSCREEN,PIGBUSY'


def args(grade):
    flags = '--ambient-time 0 --sensor-seed 7021 --owner-motion --owner-dodge normal --posture --spear-wide --spear-armor'
    if grade != 'flat':
        flags += ' --spear-slope ' + grade
    return trial(SCENES, 24, 4, 262600, 78, 521, 7421, 329, 461, flags=flags)


def variant(source, mode):
    # While we are running away, a quick reversal can carry us right down
    # the line if the piglin raises the weapon again before we make contact.
    anchor = '        double step = Math.sqrt(1-side*side);'
    assert mode in MODES[2:] and source.count(anchor) == 1
    flags = '\n                && Math.abs(at.getY()-base.getY()) > .2' if mode == 'slope' else ''
    start = """        if (now - lowered < 3 && mob instanceof org.bukkit.entity.Piglin && mob.getTarget() == c.wolf
                && gap > Tactics.meleeReach(c.wolf,mob) + 1.4 && x*v.getX()+z*v.getZ() < -.05""" + flags + """) {
            var pace = c.wolf.getVelocity();
            if (x*pace.getX()+z*pace.getZ() < -.045) """
    cmd = 'return false;' if mode != 'turn' else """{
                double lateral = x*pace.getZ()-z*pace.getX();
                side = Math.copySign(.83, Math.abs(lateral) > .03 ? lateral : side);
            }"""
    return source.replace(anchor, start+cmd+'\n        }\n'+anchor)


def build(scratch, mode):
    if mode == 'full':
        return release('full')
    if mode == 'off':
        return build_control(scratch)
    with tempfile.TemporaryDirectory(prefix='timing-',dir=scratch) as tmp:
        copy = Path(tmp)
        for part in ('src/main', 'deps', 'scripts'):
            shutil.copytree(ROOT/part, copy/part)
        f = copy/'src/main/java/dev/trailfang/SpearPause.java'
        f.write_text(variant(f.read_text('utf8'),mode),'utf8',newline='\n')
        subprocess.run([sys.executable, '-B', 'scripts/build.py'],cwd=copy,check=True)
        jar = copy/'releases/TrailFang-3.84.4.jar'
        out = scratch/(mode+'-'+digest(jar)[:16]+'.jar')
        if not out.exists():
            shutil.copyfile(jar,out)
        assert digest(out)==digest(jar)
        return out


def inspect(folder, grade, mode):
    log=(folder/'server.log').read_text('utf8',errors='replace')
    assert 'PROBE done' in log and 'Stopping server' in log and 'ERROR]' not in log
    assert '[TrailFang] Enabling TrailFang v3.84.4' in log and "PROBE FAIL" not in log
    assert (folder/'launch.txt').read_text().strip()==' '.join(args(grade))
    key=lambda r:(r['scene'],r['run'])
    records=read(folder/'trials.csv')
    assert len(records)==384
    assert {key(r) for r in records}=={(s,str(i))for s in SCENES.split(',')for i in range(262600,262696)}
    starts=defaultdict(list)
    for name in ('starts','actors'):
        for row in rows(folder,name):
            starts[tuple(row[:2])].append(row[2:])
    hp={tuple(r[:2]):float(r[13]) for r in rows(folder,'weapons')}
    deaths=defaultdict(set)
    lost={}
    for row in rows(folder,'hits'):
        if float(row[6])>0 and float(row[6])>=float(row[7])-.00009:
            deaths[tuple(row[:2])].add(row[4])
            if row[4]=='W':
                lost[tuple(row[:2])]=int(row[-1])
    signals,_=windows(folder,include_motion=False)
    by=defaultdict(list)
    for w in signals:
        by[key(w)].append(w)
    result=[]
    for r in records:
        k=key(r)
        assert (hp[k]<=0)==('M1' in deaths[k])
        assert int(r['lost'])==(k in lost)
        assert int(r['unsafe'])==int(r['allyHits'])==0
        done=int('M1' in deaths[k] and (not k[0].endswith("BUSY") or 'M2' in deaths[k]))
        assert done<=int(r['blocked']=='0')
        ws=sorted(by[k],key=lambda x:int(x['tick']))
        if mode=='off':
            assert not any(w['moves']for w in ws)
        item=dict(mode=mode,grade=grade,scene=k[0],run=k[1],layout=identity(json.dumps(sorted(starts[k]))),
                  ownerHits=int(r['ownerHits']),wolfHits=int(r['wolfHits']),ownerDeaths=int(r['self']),
                  wolfDeaths=int(r['lost']),cleared=done,wolfDied=lost.get(k,''))
        if ws:
            item.update(ws[0])
        result.append(item)
    return result


def run(paper,out,mode,grades):
    out.mkdir(parents=True,exist_ok=True)
    jar=build(out,mode)
    for grade in grades:
        folder=out/(grade+'-'+mode)
        assert not folder.exists(),folder
        print('Starting',folder.name,digest(jar),flush=True)
        with (out/(folder.name+'.log')).open('wb') as log:
            subprocess.run([sys.executable,'-B',FIELD/'run.py',paper,jar,folder,*args(grade)],
                           stdout=log,stderr=subprocess.STDOUT,check=True)
        assert (folder/'jar.sha256').read_text().strip()==digest(jar)
        (folder/'launch.txt').write_text(' '.join(args(grade))+'\n','ascii')
        data=inspect(folder,grade,mode)
        (out/(folder.name+'.json')).write_text(json.dumps(data,separators=(',',':')),'ascii')
        print('Checked',folder.name,len(data),*[sum(r[k]for r in data)
                  for k in ('ownerHits','wolfHits','ownerDeaths','wolfDeaths','cleared')],flush=True)


if __name__=='__main__':
    if not __debug__:
        raise RuntimeError('Enable assertions')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('paper',type=Path)
    p.add_argument('out',type=Path)
    p.add_argument('mode',choices=MODES)
    p.add_argument('--grades',nargs='+',choices=GRADES,default=GRADES)
    opts=p.parse_args()
    run(opts.paper.resolve(),opts.out.resolve(),opts.mode,opts.grades)
