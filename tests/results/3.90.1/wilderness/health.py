"""Health snapshots for wolf-armor comparisons on the actual Paper server.

EntityDamageEvent.getFinalDamage can be positive even if a wolf's coat
absorbs the entire blow. Read the entity's own HP at each census. Store
changes and the last actual sample, with a check on the reconstructed stream.
"""
from argparse import ArgumentParser
from collections import defaultdict
from hashlib import sha256
from pathlib import Path
import json
from study import HERE, digest, rows, write

ARMOR=('guard','escort','both')
def compress(sequence):
    data={}
    h=sha256()
    raw={}
    count=0
    for group,e in sequence:
        tick,slot,hp=(int(e[k])for k in ('tick','slot','hp'))
        key=group,e['area'],slot
        if key not in raw:raw[key]=sha256()
        raw[key].update(f'{tick},{hp}\n'.encode('ascii'))
        seq=data.setdefault(key,[0,[]])
        if seq[0]==0:assert tick==1 and hp==({-2:15520,-1:20000}.get(slot,40000))
        else:assert tick==(4 if seq[0]==1 else seq[0]+4),(key,tick,seq[0])
        assert 0<=hp<=(20000 if slot<0 else 40000)
        seq[0]=tick
        if not seq[1]or hp!=seq[1][-1][1]:seq[1].append([tick,hp])
        count+=1
    for (group,area,slot),(end,changes)in sorted(data.items()):
        proof=sha256()
        j=0
        for t in [1,*range(4,end+1,4)]:
            if j+1<len(changes)and changes[j+1][0]==t:j+=1
            h.update(f'{group},{area},{slot},{t},{changes[j][1]}\n'.encode('ascii'))
            proof.update(f'{t},{changes[j][1]}\n'.encode('ascii'))
        assert j==len(changes)-1 and proof.digest()==raw[group,area,slot].digest()
    assert count==sum(1+t//4 for t,seq in data.values())
    return data,dict(rows=count,expanded=h.hexdigest())

def raw(folder,root):
    source=json.loads((folder/'source.json').read_text())
    assert source.get('armor')in ARMOR
    data={}
    for tag in sorted(k.split('/')[0]for k in source['files']if k.endswith('/hits')):
        p=root/tag
        assert (p/'jar.sha256').read_text().strip()==source['jar']
        for k in ('hits','results','lifecycle','armor'):
            file=p/('lab-'+k+('.csv' if k=='results'else '.csv.gz'))
            assert digest(file)==source['files'][tag+'/'+k],file
        data[tag]=p/'lab-tracks.csv.gz'
    assert len(data)==16
    return data

def capture(folder,root):
    files=raw(folder,root)
    info=dict(inputs={tag:digest(p)for tag,p in files.items()})
    path=folder/'vitals.csv.gz'
    note=folder/'vitals.json'
    if path.exists()or note.exists():raise FileExistsError(path)
    data,stats=compress((tag,r)for tag,p in files.items()for r in rows(p))
    info.update(stats)
    with write(path)as out:
        out.writerow(['group','area','slot','last','tick','hp'])
        for (tag,area,i),(t,series)in sorted(data.items()):
            for k,v in series:out.writerow([tag,area,i,t,k,v])
    info['stored']=digest(path)
    note.write_text(json.dumps(info,sort_keys=True,indent=1)+'\n',encoding='ascii')
    assert read(folder)==data
    print('verified health',folder.name,len(data),stats['rows'],info['stored'][:12])

def read(folder):
    info=json.loads((folder/'vitals.json').read_text())
    path=folder/'vitals.csv.gz'
    assert info['stored']==digest(path)
    data={}
    for row in rows(path):
        key=row['group'],row['area'],int(row['slot'])
        end,t,hp=[int(row[k]) for k in ('last','tick','hp')]
        v=data.setdefault(key,[end,[]])
        assert v[0]==end
        assert t<=end and (not v[1]or v[1][-1][0]<t)
        v[1].append([t,hp])
    def expanded():
        for (tag,area,i),(last,series)in sorted(data.items()):
            j=0
            for t in [1,*range(4,last+1,4)]:
                if j+1<len(series) and series[j+1][0]==t:j+=1
                yield tag,dict(area=area,slot=i,tick=t,hp=series[j][1])
    check,proof=compress(expanded())
    assert all(info[k]==v for k,v in proof.items())and check==data
    return data

def ordinary():
    folder=HERE/'skirmish/candidate'
    origin=json.loads((folder/'origin.json').read_text())
    assert origin['jar']==json.loads((HERE/'sides/candidate/source.json').read_text())['jar']
    names={(e['seed'],e['area'],e['team'],e['style'],e['run'],e['escort']):e['group']
        for e in rows(HERE/'sides/candidate/lab-results.csv.gz')}
    def source():
        for e in rows(folder/'tracks.csv.gz'):
            if e['escort']!='0':
                yield names[e['seed'],e['area'],e['team'],e['style'],e['run'],e['escort']],e
    data,proof=compress(source())
    assert len(data)==4960
    return data

def index(data):
    groups=defaultdict(dict)
    for (name,area,i),v in data.items():groups[name,area][i]=v
    return groups

def validate(r,samples):
    slots=range(-2,r['team']+r['escort'])
    assert set(samples)==set(slots)
    count=samples[-2][0]
    assert samples[-1][0]==count and 0<=r['tick']-count<=4,(count,r['tick'])
    assert all(t<=count for t,_ in samples.values())
    for i,key in [(range(r['team']),'deaths'),(range(r['team'],r['team']+r['escort']),'escortDeaths')]:
        assert sum(samples[j][0]<count for j in i)<=r[key]
    if 'diedAt'in r:
        for i,t in r['diedAt'].items():
            assert 0<=t-samples[i][0]<=4,(t,samples[i])
    return [samples[s]for s in slots]

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=ARMOR)
    p.add_argument('--folder',type=Path,help='path to this armor archive, defaults to suits/MODE')
    p.add_argument('--capture',type=Path,help='raw per-armor trial root, for initial archival only')
    args=p.parse_args()
    folder=args.folder or HERE/'suits'/args.mode
    if json.loads((folder/'source.json').read_text())['armor']!=args.mode:raise ValueError('wrong armor archive')
    if args.capture:capture(folder,args.capture)
    else:print('verified',args.mode,len(read(folder)))
