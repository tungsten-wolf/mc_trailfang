"""Check how many packmates reach the same narrow footing.

Close coordinates do not imply collision was disabled. NaturalCheck
separately asserts ordinary collision and no exemptions on every live tick.
"""
from collections import Counter,defaultdict

def at_positions(entries):
    # Entries: (slot, X, Y, Z) milliblocks, each entry grounded and dry.
    tight,near=set(),set()
    for i,(w,x,y,z) in enumerate(entries):
        for j in range(i):
            other,a,b,c=entries[j]
            if abs(x-a) < 600 and abs(z-c)<600 and abs(b-y)<850:
                near.update((w,other))
                if max(abs(x-a),abs(z-c),abs(y-b))<100:
                    tight.update((w,other))
    return tight,near


def position(table):
    by_pack=defaultdict(dict)
    for (case,n,w),r in table.items():
        assert w not in by_pack[case,n]
        by_pack[case,n][w]=r
    groups={}
    for (case,n),pack in by_pack.items():
        assert set(pack)==set(range(n))
        span=len(pack[0]['line'])
        ticks=Counter(n=n)
        chains=Counter()
        lengths=Counter()
        hit=set()
        for t in range(span):
            positions=[]
            for w,r in pack.items():
                v=r['line'][t]
                assert v[0]==t+1
                if not v[7] and v[8] and t<r['bodyChecks'] and not v[9]:
                    positions.append((w,*v[1:4]))
            tight,near=at_positions(positions)
            for w in pack:
                chains[w]=chains[w]+1 if w in tight else 0
                lengths[w]=max(lengths[w],chains[w])
            ticks['dry']+=len(positions)
            ticks['tight']+=len(tight)
            ticks['near']+=len(near)
            ticks['peak']=max(ticks['peak'],len(tight))
            if t>=span-40:
                ticks['tail']+=len(tight)
                hit.update(tight)
            if t==span-1:
                ticks['end']=len(tight)
                ticks['closeEnd']=len(near)
        ticks['held20']=sum(v>=20 for v in lengths.values())
        ticks['held80']=sum(v>=80 for v in lengths.values())
        ticks['last40']=len(hit)
        ticks['maxTicks']=max(lengths.values(),default=0)
        groups[case,n]=ticks
    return groups


def totals(rows):
    o=Counter()
    for item in rows.values():
        o.update(item)
    for f in ('maxTicks','peak'):o[f]=max([s[f] for s in rows.values()],default=0)
    return o


def compare(tables,label,verbose=False):
    groups=[position(t) for t in tables]
    assert all(g.keys()==groups[0].keys() for g in groups)
    def describe(parts):
        return ' '.join(f'{field}='+'->'.join(str(v[field])for v in parts)
                     for field in ('n','held20','held80','end','closeEnd','tight','tail','peak','maxTicks'))
    print(label,describe([totals(group) for group in groups]))
    if verbose:
        for k in sorted(groups[0]):
            vals=[g[k]for g in groups]
            if any(q['end'] or q['held80'] for q in vals):
                print(*k,describe(vals))
    return groups
