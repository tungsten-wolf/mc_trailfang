"""Read complete, including failed, original collar and goat-horn trials.

Each additional batch has 12 independent owners with 3 wolves each, facing
2 husks apiece. Distances are from Paper locations, in thousandths of a block,
relative to each owner's starting point. The horn is used at tick zero.
"""
import argparse
from collections import Counter
import csv
import io
import json
from pathlib import Path
import re
import sys

from verify import HERE, ROOT, BEFORE, AFTER, expected, sha

sys.path.insert(0,str(ROOT/'tests/paper/watch'))
from checks import run

VERSIONS=(BEFORE,AFTER)
GROUPS={'TeamProbe':15,'HornProbe':8}
HURT=re.compile(r'bites (\d+) before, (\d+) in 5 s, (\d+) in the next 25 s, the last wolf came within (\d+\.\d), at \[([\d, ]*)\]')
BATCHES=4
LANES=12


def profile(plan):
    if plan in GROUPS:return plan,GROUPS[plan],[]
    assert re.fullmatch(r'hurt[1-4]',plan)
    return 'HornProbe',LANES,['-DreportHurt=true','-Dkinds='+','.join(['hurt']*LANES)]


def read_log(path,name,n,record,version):
    text=(path/(name+'.log')).read_text(encoding='utf-8',errors='replace')
    assert 'PROBE done' in text and 'ERROR]' not in text
    assert f'Enabling TrailFang v{version}' in text
    lines=re.findall(r'\] PROBE (ok|FAIL|hurt_path) (.+)',text)
    assert len(lines)==n*(42 if record else 1)
    outfile=io.StringIO()
    writer=csv.writer(outfile,lineterminator='\n')
    writer.writerow(('probe','check','passed','result'))
    traces=[]
    current=[]
    for act,value in lines:
        if act=='hurt_path':
            assert record
            nums=list(map(int,value.split(',')))
            assert len(nums)==25 and nums[0]==5*len(current)
            current.append(nums)
            continue
        label,_,result=value.partition(':')
        assert act=='ok' or label=='hurt'
        writer.writerow((name,label.strip(),int(act=='ok'),result.strip()))
        if record:
            assert len(current)==41
            traces.append(current)
            current=[]
    raw=outfile.getvalue().encode('ascii')
    if (path/'watch.csv').exists():
        assert (path/'watch.csv').read_bytes().replace(b'\r\n',b'\n')==raw
    else:
        assert re.search(r'PROBE FAIL hurt:',text)
    return raw,traces


def inspect(raw,name,n,tracks):
    assert re.fullmatch(rb"[a-zA-Z0-9,. _+=/?%():'\"\-\[\]\n]+",raw)
    assert not re.search(rb'[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-',raw)
    rows=csv.DictReader(io.StringIO(raw.decode('ascii')))
    assert rows.fieldnames==['probe','check','passed','result']
    checks=Counter()
    stats=Counter()
    for i,row in enumerate(rows):
        assert set(row)==set(rows.fieldnames)
        assert row['probe']==name and row['passed'] in ('0','1')
        assert row['check'] and max(map(len,row.values()))<=512
        checks[row['check']]+=1
        ok=int(row['passed'])
        stats['tests']+=1
        stats['passed']+=ok
        if row['check']!='hurt':
            assert ok and not tracks
            continue
        m=HURT.fullmatch(row['result'])
        assert m
        before,leaving,next25=map(int,m.groups()[:3])
        gap=float(m.group(4))
        if gap!=6:
            assert ok==int(before>0 and leaving==0 and next25>0 and gap<6)
        stats['hurt']+=1
        stats['reengaged']+=int(next25>0)
        stats['quiet']+=int(leaving==0)
        if not tracks:continue
        path=tracks[i]
        assert len(path)==41
        for tick,v in enumerate(path):
            assert len(v)==25 and v[0]==tick*5
            assert all(type(x) is int and abs(x)<1000000 for x in v)
            assert all(v[j] in (0,1)for j in (4,5,9,10,14,15))
        distances=[[sum((v[j+d]-v[16+d])**2 for d in range(3))**.5/1000
                    for v in path] for j in (1,6,11)]
        sampled=max(min(d[1:21])for d in distances)
        assert sampled+.053>=gap
        if not ok:
            stats['outside']+=int(gap>=6)
            stats['caughtAfter']+=int(gap>=6 and all(min(d[21:])<6 for d in distances))
    assert sum(checks.values())==n
    if tracks:assert len(tracks)==n and checks==Counter({'hurt':n})
    return checks,stats


def save(file,raw):
    if not file.exists():file.write_bytes(raw)
    assert file.read_bytes()==raw


def capture(data,version,source,paper,plans):
    target=data/version
    target.mkdir(parents=True,exist_ok=True)
    for plan in plans:
        name,n,args=profile(plan)
        path=source/version/plan
        jar=ROOT/'releases'/f'TrailFang-{version}.jar'
        assert sha(jar)==expected(version)
        if paper and not path.exists():
            try:
                run(paper.resolve(),jar,path.resolve(),cases={name:n},jvm=args)
            except RuntimeError as e:
                if not str(e).startswith('Failed HornProbe, see '):raise
            assert sha(jar)==expected(version)
            save(path/'run.sha256',(expected(version)+'\n').encode('ascii'))
        stamp=next((p for p in [path/'jar.sha256',path/'run.sha256'] if p.exists()),None)
        if stamp:assert stamp.read_text().strip()==expected(version)
        else:
            # The strict legacy observer stopped before writing the checksum on failure.
            assert plan=='HornProbe' and (path/'HornProbe.log').exists()
        raw,tracks=read_log(path,name,n,bool(args),version)
        _,stats=inspect(raw,name,n,tracks)
        print(version,plan,stats,flush=True)
        if not stamp:assert stats['passed']<n
        save(target/(plan+'.csv'),raw)
        if args:save(target/(plan+'.json'),(json.dumps(tracks,separators=(',',':'))+'\n').encode('ascii'))
        if not stamp:save(target/(plan+'.unstamped'),b'Log version only\n')
    if len(plans)==len(GROUPS)+BATCHES:
        meta=manifest(target,version)
        save(target/'manifest.json',(json.dumps(meta,sort_keys=True,indent=2)+'\n').encode('ascii'))


def manifest(target,v):
    files=[p for p in target.iterdir() if p.suffix in ('.csv','.json','.unstamped')
           and p.name not in ('source.json','manifest.json')]
    assert all(re.fullmatch(r'(TeamProbe.csv|HornProbe.(csv|unstamped)|hurt[1-4].(csv|json))',p.name)
               for p in files)
    return {'jar':expected(v),'records':{f.name:sha(f)for f in files}}


def load(data,version,plans):
    target=data/version
    if len(plans)==len(GROUPS)+BATCHES:
        assert json.loads((target/'manifest.json').read_text())==manifest(target,version)
    result={}
    extra=Counter()
    for plan in plans:
        name,n,args=profile(plan)
        tracks=json.loads((target/(plan+'.json')).read_bytes()) if args else []
        checks,stats=inspect((target/(plan+'.csv')).read_bytes(),name,n,tracks)
        result[plan]=checks
        if args:
            assert tracks
            extra.update(stats)
        else:
            if (target/(plan+'.unstamped')).exists():
                assert stats['passed']<n
                print(version,plan,'original observer did not emit a checksum')
            print(version,plan,stats)
    print(version,'additional hurt',extra)
    return result


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--paper',type=Path)
    p.add_argument('--capture',type=Path)
    p.add_argument('--data',type=Path,default=HERE/'orders')
    p.add_argument('--first',action='store_true',help='Only inspect the original groups')
    o=p.parse_args()
    if o.paper and not o.capture:p.error('--paper requires --capture')
    plans=list(GROUPS)+([] if o.first else [f'hurt{i+1}' for i in range(BATCHES)])
    if o.capture:
        for v in VERSIONS:capture(o.data,v,o.capture,o.paper,plans)
    a,b=[load(o.data,v,plans) for v in VERSIONS]
    assert a==b
    print('Same orders and counts in both releases')
