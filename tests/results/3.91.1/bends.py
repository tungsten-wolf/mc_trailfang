"""Short bank experiments on the same stationary-owner courses.

Arm hashes come from disposable builds. Samples do not count as extra
trials for the comparison of packaged releases.
"""
from __future__ import annotations

from argparse import ArgumentParser
from collections import Counter
import csv
import io
import json
import gzip
from pathlib import Path
import re
import statistics
import sys
import cape
import crowding
from course_io import HERE,verify,read_source,SCHEMAS

DETAIL='job,first,finish,peakReaders,dropped,active,pending,rounds,bank,failed,answer,nodes,incomplete'
ARMS=('hold6','hold3','free','recheck','finish','retire')
EXTRA={'finish','retire'}
MODES={'short':ARMS,'warm':('hold6','hold3','finish','retire')}


def hashes():
    entries={k:h for h,k in (s.split()for s in (HERE/'bends.sha256').read_text().splitlines())}
    assert len(set(entries.values()))==len(ARMS) and set(entries)==set(ARMS)
    return entries


def work(raw):
    data=csv.DictReader(io.StringIO(raw.decode('ascii')))
    assert data.fieldnames==DETAIL.split(',')
    seen=set()
    count=Counter()
    waits=[]
    for row in data:
        assert not any(v is None for v in row.values())
        answer=row.pop('answer')
        values={a:int(b) for a,b in row.items()}
        i=values['job']
        assert i>0 and i not in seen
        seen.add(i)
        first,end,drop=[values[x] for x in ('first','finish','dropped')]
        assert 0<=first<=end and (drop==-1 or first<=drop<=end)
        assert answer in ('-','FOUND','LIMIT','CLOSED')
        assert 0<=values['peakReaders']<=12 and 0<=values['rounds']<=4
        assert all(values[k] in (0,1) for k in ('active','pending','failed','bank','incomplete'))
        assert 0<=values['pending']<=values['active']<=int(drop>=0)
        assert values['nodes']>=0
        count['shared']+=values['peakReaders']>1
        count['dropped']+=drop>=0
        count['incomplete']+=values['incomplete']
        count['observed']+=1
        if values['pending'] and not values['incomplete']:
            waits.append(end-drop)
            count['pending']+=1
            count['nodes']+=values['nodes']
            count['over5']+=end-drop>5
            count['limit']+=answer=='LIMIT'
            count['notStarted']+=answer=='-'and values['failed']
    assert seen and seen==set(range(1,len(seen)+1))
    count['waitSum']=sum(waits)
    count['longest']=max(waits,default=0)
    return dict(count)


def measure(raw,stamp):
    tracks={}
    def sample(k,r,path,history):
        tracks[k]=dict(line=[(int(t['tick']),*[int(t[f])for f in ('x','y','z')],0,0,0,
                                int(t['wet']),int(t['land']),int(t['port']))for t in path],
                       bodyChecks=260)
    table=cape.measure(raw,'trial',stamp,sample)
    assert len(table)==352
    grouped={(case,int(table[k]['n']),i):row for k,row in tracks.items() for case,rep,i in [k]}
    assert len(grouped)==len(tracks)
    places=crowding.totals(crowding.position(grouped))
    summary=cape.summary(table)
    summary.update({k:places[k] for k in ('held20','held80','tail','tight','end')})
    summary['plannedPort']=sum(int(r['port'])>0 and r['plan']>0 for r in table.values())
    summary['twelvePort']=sum(int(r['port'])>0 and int(r['n'])==12 for r in table.values())
    if 'plans' in raw:
        summary.update(work(raw['plans']))
    return table,summary


def observe(data,arm,mode,src,jar):
    digest=hashes()[arm]
    stamp=dict(count=4,rate=88,offset=0,disabled=False,mode='cape',sha256=digest)
    if mode=='warm':stamp['warm']=220
    path=data/mode/arm
    tables=set(SCHEMAS['cape'])
    if arm in EXTRA:tables.add('plans')
    if src:
        assert verify.sha(jar)==digest
        check,items=read_source('cape',src,jar,'3.91.1')
        assert check==stamp
        if 'plans'in tables:
            b=(src/'check-plans.csv').read_bytes().replace(b'\r\n',b'\n')
            stats=work(b)
            log=(src/'server.log').read_text(encoding='utf8',errors='replace')
            assert re.search(r'CHECKS_PLANS '+str(stats['observed'])+r'\b',log)
            items['plans']=b
        measure(items,stamp)
        path.mkdir(parents=True,exist_ok=False)
        record=dict(arm=arm,mode=mode,stamp=stamp,files={})
        for name,blob in items.items():
            f=path/(name+'.csv.gz')
            f.write_bytes(gzip.compress(blob,compresslevel=6,mtime=0))
            record['files'][name]=verify.sha(f)
        (path/'origin.json').write_text(json.dumps(record,indent=2,sort_keys=True)+'\n',encoding='ascii')
    record=json.loads((path/'origin.json').read_text(encoding='ascii'))
    assert record['arm']==arm and record['mode']==mode and record['stamp']==stamp
    assert set(record['files'])==tables
    samples={}
    for name in tables:
        f=path/(name+'.csv.gz')
        assert verify.sha(f)==record['files'][name]
        samples[name]=gzip.decompress(f.read_bytes())
    return measure(samples,stamp)


if __name__=='__main__':
    cli=ArgumentParser(description=__doc__)
    cli.add_argument('--data',type=Path,default=HERE/'bends')
    cli.add_argument('--arm',choices=ARMS)
    cli.add_argument('--mode',choices=MODES)
    cli.add_argument('--capture',type=Path)
    cli.add_argument('--jar',type=Path)
    o=cli.parse_args()
    if not __debug__:cli.error('Keep assertions enabled')
    if o.capture and (not o.jar or not o.mode or o.arm not in MODES[o.mode]):
        cli.error('Capture one mode and arm using --jar')
    owner=None
    for name,arms in MODES.items():
        if o.mode and o.mode!=name:continue
        for arm in arms:
            if o.arm and o.arm!=arm:continue
            records,stats=observe(o.data,arm,name,o.capture,o.jar)
            targets={k:r['owner']for k,r in records.items()}
            if owner is not None:assert owner==targets
            owner=targets
            print(name,arm,*(f'{k}={v}' for k,v in stats.items() if k not in
                  ('hp','lost','hopping','dead','exited','meanWet','endDry','asked','failed','y70','y71','y72','y73','y74','advanced')))
