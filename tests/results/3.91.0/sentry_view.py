"""Build the offline pack comparison from audited Paper traces."""
from __future__ import annotations

from base64 import b64encode
import json
from pathlib import Path
import zlib

from sentries import VERSIONS, expected, location

SAVE = ('tick outcome bites bitesAfter biteDamage enemyHp deaths lostBy unobserved cleanWin '
        'escortDeaths dogHits guardPlayerHits guardWolfHits escortWolfHits firstBite '
        'hid returned afterReturn common focusPeak retargeted hitAfter').split()


class Stream:
    """All arenas run concurrently. Compress per match without retaining all frames."""
    def __init__(self):
        self.buf=bytearray()
        self.zip=zlib.compressobj(level=4,wbits=31)
        self.count=0

    def append(self,row):
        raw=(',' if self.count else '[')+json.dumps(row,separators=(',',':'))
        self.buf.extend(self.zip.compress(raw.encode('ascii')))
        self.count+=1

    def finish(self):
        assert self.count
        self.buf.extend(self.zip.compress(b']'))
        self.buf.extend(self.zip.flush())
        return b64encode(self.buf).decode('ascii')


def logs(lib,folder,selected,why):
    buf={k:Stream()for k in selected}
    for r in lib.api.rows(folder/'tracks.csv.gz'):
        k=lib.absent.tag(r)
        if k not in buf:continue
        code=why.setdefault(r['why'],len(why))
        buf[k].append([int(r[x])for x in ('tick','slot','x','y','z','hp','wet','target','ground')]+[code])
    for r in lib.api.rows(folder/'hits.csv.gz'):
        k=lib.absent.tag(r)
        if k not in buf:continue
        buf[k].append([int(r[x])for x in ('tick','source','victim','damage','x','y','z')]+[r['type']])
    return {k:stream.finish()for k,stream in buf.items()}


def render(lib,root,archive,result,out):
    from view import atlas
    sites={}
    traces=[]
    games=[]
    boards={}
    why={}
    for name,pairs in archive.items():
        place=lib.absent.sites(name)
        if place not in boards:
            areas,terrain=atlas(place)
            assert not set(areas)&sites.keys()
            for a in areas.values():a['types']=terrain
            sites.update(areas)
            boards[place]=len(areas)
        left,right=[logs(lib,location(lib,root,name,v),pairs,why) for v in VERSIONS]
        for k,(p,q) in pairs.items():
            area=k[0]+'-'+k[1]
            assert area in sites and p['common']==q['common']
            stats=[{col:v[col]for col in SAVE} for v in (p,q)]
            games.append(dict(id=len(games),site=area,n=p['team'],m=p['escort'],suite=name,
                              gear=p['style'],stats=stats))
            traces.append((left[k],right[k]))
    assert games and len(traces)==len(games) and len(why)==len(set(why.values()))
    meta=dict(sites=sites,versions=VERSIONS,sha=[expected(v)for v in VERSIONS],
              reasons=list(why),games=games,
              groups=[dict(suite=r['suite'],gear=r['style'],n=r['n'],m=r['m'],
                           delta=r['summary']['cleanWin'][4:])for r in result])
    page=Path(__file__).with_name('sentry.html').read_text(encoding='utf-8')
    before,after=page.split('/*PAIRS*/')
    out.parent.mkdir(parents=True,exist_ok=True)
    with out.open('w',encoding='utf-8',newline='\n')as destination:
        destination.write(before)
        destination.write(json.dumps(meta,separators=(',',':')).replace('<',r'\u003c'))
        destination.write(',traces=[')
        for i,t in enumerate(traces):
            if i:destination.write(',\n')
            destination.write(json.dumps(t))
        destination.write(']')
        destination.write(after)
    print(out,len(games),'pairs',len(sites),'sites',len(why),'states',out.stat().st_size,'bytes')
