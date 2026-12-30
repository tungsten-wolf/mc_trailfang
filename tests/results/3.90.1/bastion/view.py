"""Build an offline report. The selected replay is always run 0, never a picked win."""
from check import *
def nth(x, scale=1000):
    return int(x)/scale


def build(folder):
    trials=audit(folder)
    meta=json.loads((folder/'origin.json').read_text(encoding='ascii'))
    seats=defaultdict(list)
    for d in read(folder/'layout.csv'):
        seats[d['site']].append(tuple(int(d[k]) for k in 'xyz'))
    def origin(s):
        x,y,z=seats[s][0]
        return (x+.5,y,z+.5)
    def pos(s,x,y,z):
        a,b,c=origin(s)
        return [round((x-a)*10),round((z-c)*10),round((y-b)*10)]
    pieces={(r['site'],int(r['id'])):r['kind'] for r in read(folder/'pieces.csv.gz')}
    maps={}
    for s in SITES:
        piece=next(t['piece'] for t in trials if t['site']==s)
        maps[s]=dict(o=origin(s),path=pieces[s,piece],ground=[pos(s,x+.5,y,z+.5) for x,y,z in seats[s]])
    actors=defaultdict(lambda:defaultdict(list))
    for r in read(folder/'frames.csv.gz'):
        g,s,i=key(r)
        assert i==0
        xyz=pos(s,*(nth(r[k])for k in 'xyz'))
        kind=('PLAYER','WOLF','PIGLIN','PIGLIN_BRUTE','HOGLIN').index(r['kind'])
        actor=[int(r['slot']),kind,*xyz,round(nth(r['hp'])*10),int(r['goal']),int(r['lava'])+2*int(r['fire'])]
        actors[g+'-'+s][int(r['t'])].append(actor)
    clips={k:[[t,m] for t,m in a.items() if t==1 or t%4==0 or t==next(reversed(a))] for k,a in actors.items()}
    events=defaultdict(list)
    for r in read(folder/'events.csv.gz'):
        if r['run']!='0':continue
        if r['action']=='hit':
            events[r['group']+'-'+r['site']].append([int(r[k])for k in ('t','slot','other','value')]+[r['type']])
    keys='site group run pack ticks dead wolfLost mobHits envHits firstSwitch waves bites wolfKills mobOwnerTicks mobWolfTicks crossHits travel wolfLava lavaTicks contacts'.split()
    return dict(conditions=GROUPS,sites=SITES,trials=[{k:v[k]for k in keys}for v in trials],maps=maps,clips=clips,hits=events,origin=meta)


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output',type=Path)
    args=parser.parse_args()
    data=build(HERE)
    body=json.dumps(data,ensure_ascii=False,separators=(',',':')).replace('<','\\u003c')
    html=(HERE/'view.template.html').read_text(encoding='utf8')
    assert html.count('__DATA__')==1
    args.output.write_text(html.replace('__DATA__',body),encoding='utf8')
    print(len(data['trials']),len(data['clips']),args.output.stat().st_size)
