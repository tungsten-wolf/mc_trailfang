"""Lossless four-tick traces. Rebuild a conventional CSV with --csv.

Each row of the compact table describes one actor within a block of
at most 32768 source rows. Location units are still .001 blocks.
Integers in step columns start at zero for each row. Other sequences
contain absolute values. Row numbers restore the interleaving of arenas.
"""
from collections import defaultdict
from hashlib import sha256
from itertools import accumulate
from pathlib import Path
from argparse import ArgumentParser
import csv,gzip,json

BASE='seed area run style team tick slot x y z hp wet placed ground target why'.split()
LAYOUTS=[BASE+t for t in ([],['feral'],['escort'],['feral','escort'])]
SERIES='rowStep tickStep xStep yStep zStep hpStep wet placed ground target why'.split()
CHUNK=32768

def compact_header(original):
    if original not in LAYOUTS:raise ValueError(original)
    return ['block',*original[:5],*original[16:],'slot',*SERIES]

def source_header(header):
    for layout in LAYOUTS:
        if compact_header(layout)==header:return layout
    raise ValueError(header)

def deltas(seq):
    last=0
    for n in seq:
        current=int(n)
        yield str(current-last)
        last=current

def flush(out,block,actors):
    for actor,values in actors.items():
        columns=[' '.join(deltas(seq) if i<6 else seq)for i,seq in enumerate(zip(*values,strict=True))]
        out.writerow([block,*actor,*columns])

def flatten(reader):
    """Yield ordinary rows in order. Refuse ragged columns and missing or duplicate ordinals."""
    original=source_header(reader.fieldnames)
    block=0
    keep=[None]*CHUNK
    used=0
    for row in reader:
        if None in row:raise ValueError('extra fields')
        i=int(row['block'])
        if i!=block:
            if i!=block+1 or used!=CHUNK:raise ValueError('incomplete block')
            yield from keep
            keep=[None]*CHUNK
            block=i
            used=0
        head=[row[f]for f in BASE[:5]]
        slot=row['slot']
        tail=[row[f]for f in original[16:]]
        series=[row[c].split()for c in SERIES]
        if not series[0]:raise ValueError('empty actor')
        for j in range(6):series[j]=accumulate(map(int,series[j]))
        for ix,t,x,y,z,hp,water,flow,ground,target,reason in zip(*series,strict=True):
            if not 0<=ix<CHUNK or keep[ix]is not None:raise ValueError('bad row number')
            keep[ix]=[*head,str(t),slot,str(x),str(y),str(z),str(hp),water,flow,ground,target,reason,*tail]
            used+=1
    for r in keep[:used]:
        if r is None:raise ValueError('incomplete final block')
        yield r

def inflate(reader):
    original=source_header(reader.fieldnames)
    for fields in flatten(reader):
        yield dict(zip(original,fields,strict=True))

def expand(src,out=None):
    checksum=sha256()
    size=0
    with gzip.open(src,'rt',encoding='ascii',newline='')as f:
        reader=csv.DictReader(f)
        header=reader.fieldnames
        original=source_header(header)if header[0]=='block'else header
        assert original in LAYOUTS
        def emit(fields):
            # All fields in the trace format are integers or enum names.
            data=(','.join(fields)+'\n').encode('ascii')
            checksum.update(data)
            if out is not None:out.write(data)
        emit(original)
        sequence=flatten(reader)if header[0]=='block'else (list(r.values())for r in reader)
        for r in sequence:
            emit(r)
            size+=1
    return size,checksum.hexdigest()

def file_hash(p):return sha256(p.read_bytes()).hexdigest()

def compress(folder,dest):
    from study import write
    source=folder/'tracks.csv.gz'
    target=dest/'tracks.csv.gz'
    src=folder/'origin.json'
    index=dest/src.name
    assert folder.resolve()!=dest.resolve()
    old=json.loads(src.read_text(encoding='ascii'))
    assert 'frameArchive'not in old
    h=file_hash(source)
    stamp=file_hash(src)
    if index.is_file():
        info=json.loads(index.read_text(encoding='ascii'))['frameArchive']
        if info['original']==h and info['origin']==stamp and info['stored']==file_hash(target):
            return info
        raise ValueError('Use a new output directory for a changed recording')
    dest.mkdir(exist_ok=True,parents=True)
    raw=sha256()
    count=0
    with gzip.open(source,'rb')as f:
        for line in iter(lambda:f.read(1<<20),b''):raw.update(line)
    with gzip.open(source,'rt',encoding='ascii',newline='')as f,write(target)as out:
        reader=csv.reader(f)
        header=next(reader)
        out.writerow(compact_header(header))
        actors=defaultdict(list)
        block=0
        for r in reader:
            assert len(r)==len(header)
            if count and count%CHUNK==0:
                flush(out,block,actors)
                block+=1
                actors.clear()
            actor=(*r[:5],*r[16:],r[6])
            actors[actor].append((count%CHUNK,r[5],*r[7:16]))
            count+=1
        flush(out,block,actors)
    # Exact equality includes the header, event order and final line break.
    assert expand(target)==(count,raw.hexdigest())
    compressed=file_hash(target)
    assert file_hash(src)==stamp and file_hash(source)==h
    if 'tables'in old:
        assert old['tables']['tracks']==h
        old['tables']['tracks']=compressed
    elif 'tracks'in old:
        assert old['tracks']==h
        old['tracks']=compressed
    else:assert 'cases'in old
    meta=old['frameArchive']=dict(frames=count,original=h,origin=stamp,stored=compressed,csv=raw.hexdigest())
    index.write_text(json.dumps(old,indent=2,sort_keys=True)+'\n',encoding='ascii',newline='\n')
    return meta

def verify(folder,out=None):
    p=folder/'tracks.csv.gz'
    info=json.loads((folder/'origin.json').read_text(encoding='ascii')).get('frameArchive')
    if info:assert file_hash(p)==info['stored']
    n,h=expand(p,out)
    if info:assert (n,h)==(info['frames'],info['csv'])
    return n,h

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('folder',type=Path)
    opts=p.add_mutually_exclusive_group()
    opts.add_argument('--csv',type=Path)
    opts.add_argument('--compact',type=Path)
    a=p.parse_args()
    if a.csv:
        with a.csv.open('xb')as out:print(*verify(a.folder,out))
    else:
        total=0
        for src in sorted(a.folder.rglob('tracks.csv.gz')):
            if not src.with_name('origin.json').exists():continue
            rel=src.parent.relative_to(a.folder)
            if a.compact:
                dest=a.compact/rel
                entry=compress(src.parent,dest)
                count=entry['frames']
                print(rel,count,src.stat().st_size,(dest/src.name).stat().st_size,flush=True)
            else:
                count,h=verify(src.parent)
                print(rel,count,h,flush=True)
            total+=count
        if not total:raise ValueError('No trace tables')
        print(total,'frames')
