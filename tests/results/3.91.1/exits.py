"""Recheck an uphill corner where a wave of twelve may back into water.

Each trial uses eight repetitions of one previously observed natural site.
The site was selected after observing the problem, not drawn at random.
Both the chosen exit and the actual first supporting block are retained.
"""
from argparse import ArgumentParser
from collections import Counter, defaultdict
import csv
import gzip
from io import StringIO
import json
from pathlib import Path
import re

from exits_build import ARMS, HERE
import banks
import elevation
import redips
import natural
import revisit
from verify import sha,expected


PLAN=revisit.Plan(9840117,'s06_bank',settle=1200)
ORDER=('old','retire','repeat',*ARMS)
NARROW=(-466,63,-486)
EXITS='test,n,slot,tick,age,targetX,targetY,targetZ,active'


def hashes():
    stamps={k:v for v,k in (r.split()for r in (HERE/'exits.sha256').read_text().splitlines())}
    assert set(stamps)==set(ARMS)
    stamps.update(old=expected('3.91.0'),retire=expected('3.91.1'),repeat=expected('3.91.1'))
    return stamps


def verify_exit_logs(source,table,surface):
    reader=csv.reader(StringIO(source.decode('ascii')))
    assert next(reader)==EXITS.split(',')
    tracks=defaultdict(list)
    seen=0
    for row in reader:
        assert len(row)==9
        k=natural.key(row)
        t,age,x,y,z,active=map(int,row[3:])
        assert 2<=t<=table[k]['bodyChecks'] and age in (0,1) and active in (0,1)
        assert x%1000==z%1000==500 and (k[0],x//1000,z//1000)in surface
        assert not tracks[k] or t>tracks[k][-1][0]
        tracks[k].append((t,active,(x//1000,y//1000,z//1000)))
        seen+=1
    for k,r in table.items():
        r['decisions']=tracks[k]
    return seen


def read(path,arm,src=None,jar=None,rate=88):
    layout=revisit.layout(path,PLAN)
    folder=path/arm
    digest=hashes()[arm]
    fields=[*natural.COLUMNS,'exits']
    signature=dict(sha256=digest,arm=arm,layout=sha(path/f'{PLAN.seed}.csv'),rate=rate,
                   settle=PLAN.settle,waves=[1]*len(layout))
    if src:
        assert sha(jar)==digest and (src/'jar.sha256').read_text().strip()==digest
        assert (src/'layout.sha256').read_text().strip()==signature['layout']
        log=(src/'server.log').read_text(encoding='utf8',errors='replace')
        assert 'Enabling TrailFang v'+('3.91.0' if arm=='old' else '3.91.1') in log
        assert 'CHECKS_OK field' in log and 'ERROR]' not in log and 'CHECKS_FAIL' not in log
        assert re.findall(r'CHECKS_READY field (\d+) (\d+)',log)==[(str(i),'1')for i in range(len(layout))]
        assert json.loads((src/'field.json').read_text())==dict(sha256=digest,rate=rate,settle=PLAN.settle,
                                                                mode='field',count=1,offset=0,disabled=False)
        blobs={k:natural.norm((src/('check-'+k+'.csv')).read_bytes())for k in fields}
        table,_,ground=natural.check(layout,blobs,True)
        seen=verify_exit_logs(blobs['exits'],table,ground)
        assert re.findall(r'CHECKS_EXITS (\d+)',log)==[str(seen)]
        folder.mkdir(parents=True,exist_ok=False)
        info=dict(signature,files={})
        for name,blob in blobs.items():
            file=folder/(name+'.csv.gz')
            file.write_bytes(gzip.compress(blob,mtime=0))
            info['files'][name]=sha(file)
        (folder/'source.json').write_text(json.dumps(info,indent=2,sort_keys=True)+'\n',encoding='ascii')
    info=json.loads((folder/'source.json').read_text(encoding='ascii'))
    files=info.pop('files')
    assert info==signature and set(files)==set(fields)
    raw={}
    for field in fields:
        file=folder/(field+'.csv.gz')
        assert sha(file)==files[field]
        raw[field]=gzip.decompress(file.read_bytes())
    table,start,ground=natural.check(layout,raw,True)
    verify_exit_logs(raw['exits'],table,ground)
    maps=defaultdict(dict)
    for (name,x,z),v in ground.items():maps[name][x,z]=v
    assert len(maps)==8 and all(m==maps[next(iter(maps))]for m in maps.values())
    return table,start,ground


def describe(table,arm,details):
    for size in (0,1,3,6,12):
        pack={k:r for k,r in table.items() if not size or k[1]==size}
        facts=natural.summary(pack.values())
        c=Counter()
        chosen=Counter()
        dry=Counter()
        for k,r in pack.items():
            c.update(redips.preflight({s[-1]:entry for s,entry in pack.items() if s[:2]==k[:2]},k[-1]))
            first=[(t,pos) for t,active,pos in r['decisions'] if active and (not r['exit'] or t<=r['exit'])]
            if first:
                c['steered']+=1
                t,pos=first[0]
                chosen[pos]+=1
                c['changed']+=any(q!=pos for _,q in first)
                c['oneUp']+=r['line'][t-1][5]-1000*pos[1]==1000
                c['elsewhere']+=pos!=NARROW
            if r['exit']:
                f=r['line'][r['exit']-1]
                dry[tuple(v//1000 for v in f[1:4])]+=1
            c['two']+=bool(r['safe'] and elevation.station(r)['near2'])
            for t,end in revisit.dips(r):
                c['excursions']+=1
                c['open']+=not end
                c['long']+=(end or len(r['line'])+1)-t>=40
        print(arm,size or 'all',len(pack),*[k+'='+str(facts[k])for k in
              'safe out backed wet endWet hurtByFall drop injured dead warped'.split()],
              'two='+str(c['two']),'chosenCorner='+str(chosen[NARROW]),'dryCorner='+str(dry[NARROW]),
              *[k+'='+str(c[k])for k in 'steered oneUp elsewhere changed excursions open long earlyReturn earlyNear earlyDrop'.split()])
        if details and size==12:
            print(arm,'first selected',chosen.most_common())
            print(arm,'first dry',dry.most_common())


if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--data',type=Path,default=HERE/'exits'/'corner')
    p.add_argument('--arm',choices=ORDER)
    p.add_argument('--capture',type=Path)
    p.add_argument('--rate',type=int,default=88,choices=[20,88])
    p.add_argument('--jar',type=Path)
    p.add_argument('--layout',action='store_true')
    p.add_argument('--details',action='store_true')
    o=p.parse_args()
    if not __debug__:p.error('Keep assertions enabled')
    if o.layout:
        revisit.layout(o.data,PLAN,save=True)
        raise SystemExit
    if o.capture and (not o.arm or not o.jar):p.error('Specify one arm and its jar')
    terrain=None
    for key in ([o.arm]if o.arm else ORDER):
        t,start,m=read(o.data,key,o.capture,o.jar,o.rate)
        if terrain is not None:assert terrain==m
        terrain=m
        describe(t,key,o.details)
