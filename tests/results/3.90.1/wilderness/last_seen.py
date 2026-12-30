"""Reconcile a missing wolf with its last recorded frame, damage and removal events.

The main archive includes full trajectories for input 6. Keep one last frame
per guard in *every* input, including 7 and 8. Preserve the raw census,
without converting an unloaded wolf into a kill or a confirmed survivor.
"""
from argparse import ArgumentParser
from pathlib import Path
from collections import defaultdict
from contextlib import ExitStack
import csv, gzip, json
from study import META, key, rows, write, digest

INDEX='observation.json'

def capture(dest,roots):
    origin=json.loads((dest/'origin.json').read_text(encoding='ascii'))
    info={'jar':origin['jar'],'sources':{},'tables':{}}
    names=('last','lifecycle')
    with ExitStack()as stack:
        writers={}
        heads={}
        def save(table,head,records):
            if table not in writers:
                heads[table]=head
                writers[table]=stack.enter_context(write(dest/(table+'.csv.gz')))
                writers[table].writerow(head)
            assert head==heads[table] and head[:5]==META and head[5:7]==['tick','slot']
            writers[table].writerows(records)
        for name,(n,raw,fp) in origin['cases'].items():
            folder,=[p/name for p in roots if (p/name/'lab-results.csv').exists()]
            assert digest(folder/'lab-results.csv')==raw and digest(folder/'layout.sha256')==fp
            assert (folder/'jar.sha256').read_text().strip()==origin['jar']
            file=folder/'lab-tracks.csv.gz'
            life=folder/'lab-lifecycle.csv.gz'
            source=info['sources'][name]=dict(results=raw,tracks=digest(file))
            expected={(*key(r),str(i)) for r in rows(folder/'lab-results.csv')for i in range(int(r['team']))}
            last={}
            with gzip.open(file,'rt',encoding='ascii',newline='')as f:
                reader=csv.reader(f)
                head=next(reader)
                for r in reader:
                    if r[6] in ('-2','-1'):continue
                    assert len(r)==len(head)
                    k=(*r[:5],r[6])
                    assert k not in last or int(last[k][5])<int(r[5])
                    last[k]=r
                assert set(last)==expected
                save('last',head,(last[k]for k in sorted(last)))
            if life.exists():
                source['lifecycle']=digest(life)
                with gzip.open(life,'rt',encoding='ascii',newline='')as f:
                    reader=csv.reader(f)
                    save('lifecycle',next(reader),reader)
    for table in writers:info['tables'][table]=digest(dest/(table+'.csv.gz'))
    (dest/INDEX).write_text(json.dumps(info,indent=2)+'\n',encoding='ascii')

def verify(dest,origin,data,events,frames):
    from paired import endings
    info=json.loads((dest/INDEX).read_text(encoding='ascii'))
    assert info['jar']==origin['jar'] and info['sources'].keys()==origin['cases'].keys()
    logged=set()
    for name,source in info['sources'].items():
        assert source['results']==origin['cases'][name][1] and len(source['tracks'])==64
        if 'lifecycle'in source:
            assert len(source['lifecycle'])==64
            logged.add(name)
    assert set(info['tables'])==({'last','lifecycle'} if logged else {'last'})
    for table,h in info['tables'].items():assert digest(dest/(table+'.csv.gz'))==h
    last=defaultdict(dict)
    for r in rows(dest/'last.csv.gz'):
        k=key(r)
        v=data[k]
        slot,t,hp=(int(r[s])for s in ['slot','tick','hp'])
        assert 0<=slot<v['team'] and 1<=t<=v['tick'] and (t==1 or t%4==0) and 0<=hp<=40000,(k,slot,t,hp)
        assert slot not in last[k]
        if v['run']==6:assert frames[k][slot]==r,(k,slot)
        last[k][slot]=r
    assert last.keys()==data.keys()
    seen=set()
    died=defaultdict(dict)
    unloaded=defaultdict(set)
    if logged:
        sector={int(se):int(i)for i,se in origin['seeds'].items()}
        for k,v in data.items():
            name=f"w{sector[v['seed']]}-{v['style']}-{v['team']:02}-{v['run']}"
            assert name in origin['cases']
            if name in logged:seen.add(k)
        for r in rows(dest/'lifecycle.csv.gz'):
            k=key(r)
            assert k in seen
            slot,t=int(r['slot']),int(r['tick'])
            assert 0<=slot<data[k]['team'] and 1<=t<=data[k]['tick']
            if r['event']=='DIED':
                assert slot not in died[k]
                died[k][slot]=t
            if 'UNLOAD'in r['event']:unloaded[k].add(slot)
    for k,v in data.items():
        v['lethal']=endings(v,events[k],last[k])
        assert len(v['lethal'])==v['deaths']
        v['survivors']=v['team']-v['absentAtEnd']
        v['defended']=int(v['survivors']>0 and not v['ownerDead'])
        if k in seen:
            assert len(died[k])==v['deaths'] and set(v['lastKnown'])<=unloaded[k],(k,died[k],unloaded[k])
            assert not set(died[k])&set(v['lastKnown'])
            terminal={int(e['victim']):int(e['tick']) for e in events[k]}
            assert tuple(sorted(terminal[i]for i in died[k]))==v['lethal']
            assert all(abs(t-terminal[i])<=1 for i,t in died[k].items())
    print('missing',sum(v['unobserved']for v in data.values()),'event coverage',len(seen),
          'confirmed deaths',sum(map(len,died.values())),'unloads',sum(map(len,unloaded.values())))

if __name__=='__main__':
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('folder',type=Path)
    parser.add_argument('roots',nargs='+',type=Path)
    args=parser.parse_args()
    capture(args.folder,args.roots)
    from study import audit
    audit(args.folder)
