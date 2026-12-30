"""Replay hard natural sites and recheck real impacts and a cold reboot.

The comparison uses the saved 3.91.0 layouts and references. No whole-world
state is imported. Each before/after pair has its own surface equality check.
"""
from __future__ import annotations
from argparse import ArgumentParser
import gzip
import json
from pathlib import Path
import sys

HERE=Path(__file__).resolve().parent
OLD='3.91.0'
NEW='3.91.1'
sys.path.insert(0,str(HERE.parent/OLD))
import verify
import events
import motion
import revisit
import redips

CASES=(*revisit.PLANS,'events','disabled')


def impacts(root,reference,src=None):
    if src:events.save(src,root,NEW)
    baseline=events.read(reference/'events')[1]
    path=root/NEW
    meta=json.loads((path/'source.json').read_text(encoding='ascii'))
    assert meta['sha256']==verify.expected(NEW)
    assert meta['rates']==dict(impact=20,place=20,origin=20)
    assert set(meta['tables'])==set(events.HEADERS)
    for mode in events.HEADERS:
        file=path/(mode+'.csv.gz')
        assert verify.sha(file)==meta['tables'][mode]
        rows=events.checked(mode,gzip.decompress(file.read_bytes()))
        for k,r in rows.items():
            old=baseline[mode][k]
            if mode=='impact':
                assert all(old[c]==v for c,v in r.items()if c!='first'),(k,old,r)
            else:
                assert all(r[c]==old[c]for c in ('born','origin','daylight','ports'))
                for f in ('lock','hit'):
                    assert (int(r[f])>0)==(int(old[f])>0)==(k!='ordinary')
                print(k,'lock, hit',old['lock'],old['hit'],'->',r['lock'],r['hit'])
        print(mode,len(rows),'checked')


def disabled(root,reference,src=None):
    folder=root/'disabled'
    package=verify.expected(NEW)
    dest=folder/'armor.csv.gz'
    catalog=folder/'source.json'
    status=dict(mode='armor',sha256=package,disabled=True,rate=20,count=1,offset=0)
    verify.info(reference/'paper',verify.OFF,'armor')
    base=list(verify.read(reference/'paper',verify.OFF,'armor'))
    def normalize(rows):
        table=verify.unique(rows,lambda r:(r['kind'],r['kit']))
        assert len(table)==612
        return table
    import csv
    import io
    def assess(data):
        rows=csv.DictReader(io.StringIO(data.decode('ascii')))
        assert rows.fieldnames==verify.HEADERS['armor'].split(',')
        assert normalize(rows)==normalize(base)
    if src:
        path=src/'armor'
        assert (path/'jar.sha256').read_text().strip()==package
        log=(path/'server.log').read_text(encoding='utf8',errors='replace')
        assert 'Enabling TrailFang v'+NEW in log and 'CHECKS_OK armor' in log
        assert 'ERROR]' not in log and 'CHECKS_FAIL' not in log
        assert json.loads((path/'armor.json').read_text(encoding='ascii'))==status
        raw=(path/'check-armor.csv').read_bytes().replace(b'\r\n',b'\n')
        assess(raw)
        folder.mkdir(parents=True,exist_ok=False)
        dest.write_bytes(gzip.compress(raw,mtime=0))
        catalog.write_text(json.dumps(dict(status=status,file=verify.sha(dest)),indent=2,sort_keys=True)+'\n',encoding='ascii')
    assert json.loads(catalog.read_text(encoding='ascii'))==dict(status=status,file=verify.sha(dest))
    assess(gzip.decompress(dest.read_bytes()))
    print('Disabled, unchanged',len(base))


def field(root,reference,key,src=None,details=False):
    plan=revisit.PLANS[key]
    path=root/key
    prior=reference/'revisit'/key
    a,aa=revisit.inspect(prior,plan,OLD)
    if src:revisit.layout(path,plan,save=True)
    b,bb=revisit.inspect(path,plan,NEW,src)
    assert aa==bb and a.keys()==b.keys()
    if src:motion.record(path/NEW/str(plan.seed),src,b,NEW)
    for folder,version,rows in ((prior,OLD,a),(path,NEW,b)):
        motion.attach(folder,plan.seed,version,rows)
        for k,r in rows.items():
            if not r['again']:continue
            team={i[-1]:s for i,s in rows.items() if k[:2]==i[:2]}
            seq=redips.entries(team,k[-1])
            assert r['dips']==[(t,t+e['ticks'] if not e['unresolved']else None)for t,e in seq]
            if details:
                for t,e in seq:print(version,key,k,t,dict(e))
    for n in (0,1,3,6,12):
        first,now=[revisit.facts({k:r for k,r in rows.items() if not n or k[1]==n})for rows in (a,b)]
        print(key,n or 'all',*(f'{f}={first[f]}>{now[f]}'for f in
            'safe out settled backed loop peak injured hurtByFall dead warped far episodes open longest'.split()))
    for k,r in b.items():
        if r['injured'] or r['warped'] or r['dead'] or r['endWet'] or a[k]['safe']>r['safe']:
            print(key,k,'first hurt',r['firstHurt'],'ports',r['port'],'last',r['endGap'],'again',r['dips'])


if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--reference',type=Path,default=HERE.parent/OLD)
    p.add_argument('--data',type=Path,default=HERE/'continuity')
    p.add_argument('--case',choices=CASES)
    p.add_argument('--capture',type=Path)
    p.add_argument('--detail',action='store_true')
    o=p.parse_args()
    if not __debug__:p.error('Keep assertions enabled')
    if o.capture and not o.case:p.error('Use --capture with --case')
    for key in ([o.case] if o.case else CASES):
        if key=='events':impacts(o.data/'events',o.reference,o.capture)
        elif key=='disabled':disabled(o.data,o.reference,o.capture)
        else:field(o.data,o.reference,key,o.capture,o.detail)
