"""Where feral guardians were before a death, with denominators.

Measure the last snapshot strictly before the hit, never a corpse's position.
Keep four-tick observations and confirmed deaths separate. Report whole rounds
and stop both pack sizes at the earlier end for a second view. These groups
describe situations; an exposure rate alone cannot establish causation.
"""
from argparse import ArgumentParser
from collections import Counter,defaultdict
from math import dist
from study import HERE, META, rows,write
from absent import tag
from retreat import PHASES
from paired import bootstrap

LABELS=('base','candidate')
LEVELS=('alone','near','cluster')
FIELDS=('lost alone near cluster hidden hidingAlone hidingNear wet sameTime sameFraction '
        'atRisk contact isolatedRisk hidingRisk crowdedRisk first160 stuck20 separated20 '
        'beforeBack incidents cleanWin deaths fraction').split()

def part(k):
    # Same location, commands and enemy size. Leave out our pack size.
    return k[:4]+k[5:]

def compute(suite,label):
    base=HERE/'retreat'/suite
    out=base/'spacing'
    out.mkdir(exist_ok=True)
    data={}
    earlier=defaultdict(dict)
    for r in rows(base/(label+'.csv.gz')):
        k=tag(r)
        data[k]=Counter(seed=r['seed'],area=r['area'],size=int(r['team']),end=int(r['ticks']),
                        cleanWin=int(r['cleanWin']),deaths=int(r['deaths']),seen=int(r['seenLast']))
        earlier[part(k)][int(k[4])]=int(r['ticks'])
    assert all(set(q)=={6,12} for q in earlier.values())
    cut={k:min(pair.values())for k,pair in earlier.items()}
    fatalities={}
    for r in rows(base/(label+'-deaths.csv.gz')):
        ident=(tag(r),int(r['prior']),int(r['victim']))
        assert ident not in fatalities
        fatalities[ident]=r
    contacts=defaultdict(list)
    for e in rows(HERE/'rivals'/suite/label/'hits.csv.gz'):
        k=tag(e)
        if k in data and e['victim']=='-1' and 0<=int(e['source'])<int(k[4]):
            contacts[k].append((int(e['tick']),int(e['source'])))
    exposures=defaultdict(Counter)
    timing={}
    frames={}
    with write(out/(label+'-moments.csv.gz'))as moments:
        moments.writerow([*META,'feral','escort','slot','fatal','prior','hp','reason','wet','neighbours','allyGap','foeGap',
                          'awayFor','hiddenFor','closeFor','moved20','common','within',
                          'nearHidden','nearTarget','nearRange','aimRange','othersRange','recent20','recent40',
                          'anyOther20','nearestSlot','nearestReason','nearestTarget','lastBite','source','cleanWin'])
        def commit(k):
            t,snap=frames[k]
            assert -1 in snap
            foe=snap[-1][0]
            c=data[k]
            shared=cut[part(k)]
            for i,(xyz,hp,why,wet,aim) in snap.items():
                if i<0:continue
                # The live check precedes the server's millihitpoint rounding.
                # A live guard can legitimately have less than 0.0005 HP.
                assert hp>=0
                distances=[dist(xyz,z[0])for j,z in snap.items()if j>=0 and i!=j]
                nearest=round(min(distances,default=-1))
                nearby=sum(d<=4000 for d in distances)
                gap=dist(xyz,foe)
                zone=LEVELS[0 if nearby==0 else 1 if nearby<=2 else 2]
                hidden=why.startswith('HIDING')
                detail=(int(k[4]),int(k[6]),k[3],zone,int(hidden),wet,int(gap<=3500))
                group=exposures[detail]
                group['frames']+=1
                c['atRisk']+=1
                c['isolatedRisk']+=nearby==0
                c['crowdedRisk']+=nearby>=3
                c['hidingRisk']+=hidden
                c['contact']+=gap<=3500
                last=timing.get((k,i),(0,-1,-1,-1))
                def since(flag,at):return -1 if not flag else at if at>0 and t-last[0]<=4 else t
                begin=(since(nearby==0,last[1]),since(hidden,last[2]),since(gap<=3500,last[3]))
                timing[k,i]=(t,*begin)
                if t<shared:group['sharedFrames']+=1
                r=fatalities.pop((k,t,i),None)
                if r is None:continue
                u=int(r['tick'])
                assert 0<u-t<=4 and nearby==int(r['close4']) and round(gap)==int(r['gap'])
                assert why==r['reason'] and hp==int(r['hp']) and wet==int(r['wet'])
                before=tuple(t-v if v>0 else -1 for v in begin)
                moved=int(r['move20'])
                group['lost']+=1
                group['sharedDeaths']+=u<=shared
                c['lost']+=1;c[zone]+=1;c['wet']+=wet;c['hidden']+=hidden
                c['hidingAlone']+=hidden and nearby==0
                c['hidingNear']+=hidden and nearby>0
                c['sameTime']+=u<=shared
                c['separated20']+=before[0]>=20
                c['first160']+=u<=160
                c['stuck20']+=0<=moved<1200
                c['beforeBack']+=int(r['back'])<0 or int(r['back'])>u
                live={j:v for j,v in snap.items()if j>=0 and j!=i}
                near={j:v for j,v in live.items()if dist(v[0],xyz)<=4000}
                first=min(live,key=lambda j:dist(live[j][0],xyz),default=-1)
                # Spatial proxy only. Neither line of sight nor cooldown
                # can be recovered from these frames. Check real hits too.
                close={j for j,v in live.items()if dist(v[0],foe)<=1900}
                aiming={j for j,v in near.items()if v[4]==-1}
                escaping=sum(v[2].startswith('HIDING') for v in near.values())
                previous=[(f,j)for f,j in contacts[k] if j!=i and f<u]
                ago=u-previous[-1][0] if previous else -1
                def recent(span):
                    return len({j for f,j in previous if u-f<=span and j in near})
                assert len(near)==nearby and len(close)==int(r['reach'])
                moments.writerow([*k,i,u,t,hp,why,wet,nearby,nearest,round(gap),*before,moved,shared,int(u<=shared),
                                  escaping,len(aiming),len(close&near.keys()),len(close&aiming),len(close),recent(20),
                                  recent(40),int(0<ago<=20),first,live[first][2]if first>=0 else 'NONE',
                                  live[first][4]if first>=0 else -3,ago,r['source'],r['cleanWin']])
        for row in rows(HERE/'rivals'/suite/label/'tracks.csv.gz'):
            k=tag(row)
            if k not in data:continue
            i=int(row['slot'])
            if i>=int(k[4]):continue
            t=int(row['tick'])
            if k in frames and frames[k][0]!=t:
                assert frames[k][0]<t
                commit(k)
                del frames[k]
            snap=frames.setdefault(k,(t,{}))[1]
            assert i not in snap
            snap[i]=(tuple(int(row[q])for q in ('x','y','z')),int(row['hp']),row['why'],int(row['wet']),int(row['target']))
        for k in frames:commit(k)
        assert not fatalities
    with write(out/(label+'-exposure.csv.gz'))as f:
        f.writerow(['team','escort','style','group','hidden','wet','within3_5','observations','lost','beforeCut','lostBy'])
        for idx,c in sorted(exposures.items()):
            f.writerow([*idx,c['frames'],c['lost'],c['sharedFrames'],c['sharedDeaths']])
    by=defaultdict(dict)
    with write(out/(label+'-rounds.csv.gz'))as f:
        f.writerow([*META,'feral','escort','cut',*FIELDS])
        for k,v in sorted(data.items()):
            assert v['alone']+v['near']+v['cluster']==v['lost']==v['seen']<=v['deaths']
            v['incidents']=int(v['lost']>0)
            v['fraction']=v['deaths']/v['size']
            v['sameFraction']=v['sameTime']/v['size']
            f.writerow([*k,cut[part(k)],*(v[s] for s in FIELDS)])
            by[part(k)][v['size']]=v
    with write(out/(label+'-sizes.csv.gz'))as f:
        f.writerow(['escort','conditions','pairs','field','six','twelve','delta','lo','hi'])
        groups=defaultdict(list)
        for k,both in sorted(by.items()):
            for style in ('all',k[3]):groups[int(k[-1]),style].append((both[6],both[12]))
        for (other,style),pairs in sorted(groups.items()):
            intervals={name:[value,lo,hi]for name,value,lo,hi in
                       bootstrap(pairs,'sameFraction fraction alone hidden hidingNear sameTime'.split())} if style=='all'else {}
            for field in FIELDS:
                x=sum(a[field]for a,b in pairs)
                y=sum(b[field]for a,b in pairs)
                if field in ('fraction','sameFraction'):x/=len(pairs);y/=len(pairs)
                f.writerow([other,style,len(pairs),field,x,y,*intervals.get(field,['','',''])])
                if other==12 and style=='all' and field in ('lost','alone','hidden','hidingNear','sameFraction','separated20','fraction'):
                    print(suite,label,field,x,y,*intervals.get(field,[]))

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('--suite',choices=PHASES,nargs='+',default=PHASES)
    p.add_argument('--label',choices=LABELS,nargs='+',default=LABELS)
    args=p.parse_args()
    for suite in args.suite:
        for label in args.label:compute(suite,label)
