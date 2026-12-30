"""First lava contact with a moving owner. Preserve a short, full-rate clip for
each incident to check longer falls and disentangle proximity and direct damage.
"""
from collections import defaultdict,Counter
from pathlib import Path
import argparse,gzip,hashlib,json,math
from verify import HERE,KEY,FIELD,digest,sheet,read,read_frames,audit

BODY='slot tick alive x y z vx vy vz hp ground hot burn target head width height intent'.split()
SUMMARY=('slot first death hit35 hit age push touch teammate ownerOverlap lastFloor airborne '
         'interrupted upward height drop tail laterPort laterPortDelay mix heading').split()
# Include the two location samples before the hit for up to 62 ticks of history.
EARLY=64
LATE=24

def group(r):return tuple(r[k]for k in KEY)

def window(folder):
    result={}
    for r in read(folder,'danger'):
        t=int(r['lava'])
        key=group(r)
        if t>0 and int(r['slot'])!=-1:
            result[key,int(r['slot'])]=r
    return result

def preserve(folder,directories):
    stats={group(r):r for r in read(folder,'matches')}
    incidents=window(folder)
    metadata=json.loads((folder/'origin.json').read_text())
    catalog={}
    here=folder/'splashes'
    here.mkdir(exist_ok=False)
    frames={}
    with sheet(here/'clip.csv.gz',KEY+['case']+BODY)as clips:
        for (k,who),incident in sorted(incidents.items()):
            batch,scene,run=k
            if batch not in catalog:
                found=[p for path in directories for p in path.glob('*'+batch)if (p/'trials.csv').exists()
                       and (p/'jar.sha256').read_text().strip()==metadata['jar']]
                if len(found)!=1:raise ValueError((batch,found))
                root=catalog[batch]=found[0]
                assert metadata['trials'][batch]==digest(root/'trials.csv')
            file=catalog[batch]/f'team-{scene}-{run}.csv.gz'
            frames['/'.join(k)]=digest(file)
            t=int(incident['lava'])
            tapes=read_frames(file,int(stats[k]['n']))
            for a,actor in enumerate(tapes):
                for j in range(max(1,t-EARLY),min(480,t+LATE)+1):
                    v=actor[j-1]
                    assert v[0]==j and v[1]==a-2
                    clips.writerow([*k,who,v[1],v[0],*v[3:15],v[22],v[16],v[23],v[17]])
    info=dict(jar=metadata['jar'],frames=frames,clip=digest(here/'clip.csv.gz'))
    (here/'archive.json').write_text(json.dumps(info,indent=1,sort_keys=True)+'\n',encoding='ascii')

def contact(w,b):
    if not (b['alive'] and w['alive']):return False
    span=w['width']+b['width']
    return (2*abs(w['x']-b['x'])<span and 2*abs(w['z']-b['z'])<span
        and w['y']<b['y']+b['height'] and b['y']<w['y']+w['height'])

def investigate(tag,incident,frames,events):
    k,idx=tag
    end=int(incident['lava'])
    start=max(1,end-EARLY)
    victim=frames[idx]
    assert victim[end]['alive'] and victim[end]['hot']
    assert not any(victim[t]['hot'] for t in range(start,end))
    hit=[t for t,a,s,kind,d in events if a==idx and s==-1 and t<=end and d>0 and kind not in ('VELOCITY','PUSH','PORT')]
    push=[t for t,a,s,kind,d in events if a==idx and kind=='PUSH'and t<=end]
    ports=[t for t,a,s,kind,d in events if a==idx and kind=='PORT']
    last=max(hit,default=0)
    age=end-last if last else -1
    recent=last if 0<=age<=35 else 0
    assert recent==int(incident['hit']),(k,idx,recent,incident['hit'])
    floor=max((t for t in range(start,end)if victim[t]['ground']),default=0)
    # Only require a continuous airborne sequence from two ticks after
    # the last hit. The knockback impulse can arrive after a frame sample.
    known=last>=start and end-last>=3
    flight=int(known and floor<=last+1)
    moved=int(bool(last) and any(last<=p<=end for p in ports))
    high=max(victim[t]['y'] for t in range(max(start,last),end+1))
    rise=max(victim[t]['vy'] for t in range(max(start,last),end+1))
    drop=high-victim[end]['y']
    vs={'touch':0,'teammate':0,'ownerOverlap':0}
    for t in range(max(start,end-35),end+1):
        for i,actor in frames.items():
            if i==idx or not contact(victim[t],actor[t]):continue
            vs[{-2:'ownerOverlap',-1:'touch'}.get(i,'teammate')]=t
    assert vs['touch']==int(incident['touch']) and vs['teammate']==int(incident['otherWolf'])
    head=''
    if start<=last<=end:
        w=victim[last]
        enemy=frames[-1][last]
        bearing=math.radians(enemy['head']/1000)
        x=w['x']-enemy['x']
        z=w['z']-enemy['z']
        cos=(z*math.cos(bearing)-x*math.sin(bearing))/max(1,math.hypot(x,z))
        head=round(math.degrees(math.acos(max(-1,min(1,cos)))),1)
        if recent:assert head==float(incident['headAngle'])
    next_port=min((t for t in ports if t>end),default=0)
    mix='direct'if recent else 'air'if flight and not moved else 'distant'if last else 'none'
    trail=end-floor if floor else end-start+1
    return [idx,end,int(incident['death']),recent,last,age,max(push,default=0),
        vs['touch'],vs['teammate'],vs['ownerOverlap'],floor,flight,moved,rise,high,drop,
        trail,next_port,next_port-end if next_port else -1,mix,head]

def examine(folder,runner):
    info=json.loads((folder/'origin.json').read_text())
    base=folder/'splashes'
    manifest=json.loads((base/'archive.json').read_text())
    assert info['jar']==manifest['jar'] and digest(base/'clip.csv.gz')==manifest['clip']
    result=audit(folder,runner)
    incidents=window(folder)
    assert {'/'.join(key)for key,who in incidents}==set(manifest['frames'])
    assert len(incidents)==sum(r['ownerLava']+r['wolfLava']for r in result.values())
    events=defaultdict(list)
    for r in read(folder,'events'):
        events[group(r)].append((int(r['tick']),int(r['who']),int(r['source']),r['type'],float(r['d1'])))
    seen=set()
    stats=defaultdict(Counter)
    import itertools
    def get(r):return group(r),int(r['case'])
    with sheet(base/'summary.csv.gz',KEY+SUMMARY)as out:
        for tag,chunk in itertools.groupby(read(base,'clip'),get):
            assert tag not in seen
            seen.add(tag)
            frames=defaultdict(dict)
            for r in chunk:
                entry={x:int(r[x])for x in BODY}
                actor=frames[entry['slot']]
                assert entry['tick']not in actor
                actor[entry['tick']]=entry
            k,idx=tag
            t=int(incidents[tag]['lava'])
            assert set(frames)==set(range(-2,result[k]['n']))
            assert all(set(m)==set(range(max(1,t-EARLY),min(480,t+LATE)+1))for m in frames.values())
            summary=investigate(tag,incidents[tag],frames,events[k])
            out.writerow([*k,*summary])
            entry=dict(zip(SUMMARY,summary))
            who='owner'if idx==-2 else k[1].split('_')[2]
            for name in [who,'owners' if idx==-2 else 'all']:
                c=stats[name]
                c['total']+=1
                c[entry['mix']]+=1
                c['death']+=bool(entry['death'])
                c['noRecentTouch']+=not entry['hit35']and bool(entry['touch'])
                c['neighbor']+=not entry['hit'] and bool(entry['teammate'])
    assert seen==incidents.keys()
    print('actor total direct35 longerFlight oldHit noHit otherWolfIfNoHit dead')
    for name,c in sorted(stats.items()):
        print(name,*[c[k]for k in 'total direct air distant none neighbor death'.split()])

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--root',type=Path,default=HERE,help='Folder containing base and/or candidate')
    p.add_argument('--capture',nargs='+',type=Path)
    p.add_argument('--label',choices=['base','candidate'])
    p.add_argument('--runner',type=Path,default=FIELD/'packs.py')
    a=p.parse_args()
    if a.capture:assert a.label
    for label in ([a.label] if a.label else ['base','candidate']):
        folder=a.root/label
        if a.capture:preserve(folder,a.capture)
        examine(folder,a.runner)
