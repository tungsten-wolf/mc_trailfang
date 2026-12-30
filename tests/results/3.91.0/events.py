"""Real impact and heat plus trial spawner provenance over a cold reboot."""
from __future__ import annotations
import argparse
import csv
import gzip
import io
import json
from pathlib import Path
from verify import HERE, BEFORE, AFTER, KIT, expected, sha

DEFAULT=HERE/'events'
# Paper reports CONTACT for both stalagmites and magma. Use the damage
# key as well as the Bukkit cause to distinguish their armor semantics.
IMPACTS=dict(fall=('FALL','fall'),stalagmite=('CONTACT','stalagmite'),
             burn=('FIRE_TICK','on_fire'),floor=('CONTACT','hot_floor'))
HEADERS={'impact':'test,kit,cause,kind,first,raw,armor,loss,wear,ports,hits',
         'origin':'test,born,origin,daylight,lock,hit,ports'}


def checked(mode,raw):
    reader=csv.DictReader(io.StringIO(raw.decode('ascii')))
    assert reader.fieldnames==HEADERS[mode].split(',')
    rows={}
    for r in reader:
        assert None not in r and r['ports']=='0'
        k=(r['test'],r['kit']) if mode=='impact' else r['test']
        assert k not in rows
        rows[k]=r
    if mode=='impact':
        assert rows.keys()=={(t,k)for t in IMPACTS for k in KIT}
        for (t,k),v in rows.items():
            assert (v['cause'],v['kind'])==IMPACTS[t],v
            assert 28<=int(v['first'])<110 and int(v['raw'])>0 and v['hits']=='1',v
            ref=rows[t,'none']
            assert v['raw']==ref['raw'],(v,ref)
            assert 0<=int(v['loss'])<=int(v['raw']) and int(v['wear'])>=0
            if k=='none':assert v['loss']==v['raw'] and v['wear']==v['armor']=='0'
            if k=='vanilla':assert v['loss']=='0' and v['armor']=='11000' and int(v['wear'])>0
            if k.startswith('iron'):assert v['armor']=='15000'
    else:
        assert rows.keys()=={'ordinary','normal','ominous'}
        for k,v in rows.items():
            assert v['born']==v['origin']==('SPAWNER' if k=='ordinary' else 'TRIAL_SPAWNER'),v
            assert v['daylight']=='1'
            assert 0<=int(v['lock'])<=140 and 0<=int(v['hit'])<=140
            if k=='ordinary':assert v['lock']==v['hit']=='0'
    return rows


def save(src,dest,version):
    package=expected(version)
    bundle={}
    stamps={}
    for mode in HEADERS:
        root=src/mode
        assert (root/'jar.sha256').read_text().strip()==package
        for phase in (['impact'] if mode=='impact' else ['place','origin']):
            stamp=json.loads((root/(phase+'.json')).read_text(encoding='ascii'))
            assert stamp==dict(mode=phase,sha256=package,rate=20,disabled=False,count=1,offset=0)
            stamps[phase]=stamp['rate']
            log=(root/('server.log' if mode=='impact' else phase+'.log')).read_text(encoding='utf8',errors='replace')
            assert 'Enabling TrailFang v'+version in log and 'CHECKS_READY '+phase+' ' in log
            assert 'CHECKS_OK '+phase in log and 'ERROR]' not in log and 'CHECKS_FAIL' not in log
        raw=(root/('check-'+mode+'.csv')).read_bytes().replace(b'\r\n',b'\n')
        checked(mode,raw)
        bundle[mode]=gzip.compress(raw,mtime=0)
    folder=dest/version
    folder.mkdir(parents=True,exist_ok=False)
    hashes={}
    for name,data in bundle.items():
        file=folder/(name+'.csv.gz')
        file.write_bytes(data)
        hashes[name]=sha(file)
    meta=dict(sha256=package,rates=stamps,tables=hashes)
    (folder/'source.json').write_text(json.dumps(meta,sort_keys=True,indent=2)+'\n',encoding='ascii')


def read(root=DEFAULT):
    pairs=[]
    for version in (BEFORE,AFTER):
        folder=root/version
        meta=json.loads((folder/'source.json').read_text(encoding='ascii'))
        assert meta['sha256']==expected(version) and meta['rates']==dict(impact=20,place=20,origin=20)
        data={}
        for mode in HEADERS:
            file=folder/(mode+'.csv.gz')
            assert sha(file)==meta['tables'][mode]
            data[mode]=checked(mode,gzip.decompress(file.read_bytes()))
        pairs.append(data)
    a,b=pairs
    for (t,k),old in a['impact'].items():
        now=b['impact'][t,k]
        for f in ('test','kit','cause','kind','raw','armor','ports','hits'):assert old[f]==now[f]
        if k=='turtle' and t=='stalagmite':
            # CONTACT used to be treated as an armored hit here.
            # A stalagmite bypasses ordinary armor. The shell keeps
            # its 63% share of raw damage with one wear charge.
            assert int(old['loss'])==3812 and int(old['wear'])==7
            assert int(now['raw'])==9000 and int(now['loss'])==3330 and int(now['wear'])==6
        elif k in ('none','vanilla','turtle') or t=='floor':
            assert old['loss']==now['loss'] and old['wear']==now['wear'],(old,now)
        else:
            assert int(now['loss'])<int(old['loss']),(old,now)
            if k=='iron':
                raw=int(now['raw'])/1000
                curve=raw*(1-min(20,max(3,15-raw/2))/25)
                assert abs(int(now['loss'])-1000*curve)<=1,(old,now)
    for t in ('normal','ominous'):
        assert int(b['origin'][t]['hit'])>0 and int(b['origin'][t]['lock'])>0
    return pairs


def report(sets):
    for t in IMPACTS:
        rows=[p['impact'][t,'iron']for p in sets]
        print(t,'iron',int(rows[0]['raw'])/1e3,[int(r['loss'])/1e3 for r in rows])
    for t in ('normal','ominous','ordinary'):
        print(t,'after reboot, hit tick',[int(p['origin'][t]['hit'])for p in sets])


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--data',default=DEFAULT,type=Path)
    p.add_argument('--capture',type=Path)
    p.add_argument('--version',choices=(BEFORE,AFTER))
    o=p.parse_args()
    if o.capture:
        if not o.version:p.error('use --version with --capture')
        save(o.capture,o.data,o.version)
    else:report(read(o.data))
