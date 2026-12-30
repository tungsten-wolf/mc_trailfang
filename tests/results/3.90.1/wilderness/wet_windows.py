"""Compare observed attack geometry up to the same tick in four runs.

Each record represents a pack tick after the opponent's movement, before
the next AI pass. No reach test is counted as an actual hit.
"""
from collections import Counter, defaultdict
from itertools import groupby, product
import json

from windows import HERE, matrix, read, sha

ARMS = tuple(product(('base','candidate'), ('dry','pour')))
GROUPS = 'seen exposed wet slow placed threat reach overlap ready beyond'.split()


def states(table):
    for (area, tick), dogs in groupby(table, lambda r: (r['area'], int(r['tick']))):
        animals = list(dogs)
        assert len({d['slot'] for d in animals}) == len(animals)
        touch = [d for d in animals if d['reach']=='1']
        sword = [d for d in animals if d['sword']=='1']
        pinned = [d for d in sword if d['wet']=='1' and int(d['speed']) < 100]
        assert len({d['grace'] for d in animals}) == len({d['cool'] for d in animals}) == 1
        alone = bool(sword) and not touch
        # A 'placed' flag means water placed in this trial reached the wolf.
        # In a dry trial there can still be natural water.
        row = (1, alone, alone and any(d['wet']=='1' for d in sword),
               alone and bool(pinned), alone and any(d['placed']=='1' for d in pinned),
               alone and bool(pinned) and int(animals[0]['cool']) >= 900, bool(touch),
               len(touch)>=2, animals[0]['grace']=='0' and any(
                   d['target']=='1' and d['wait']=='0' for d in touch),
               alone and all(int(d['xz'])>1900 for d in sword))
        yield area, tick, row


def battles():
    records = defaultdict(dict)
    for label in ('base','candidate'):
        path = HERE/'windows'/label
        meta = json.loads((path/'origin.json').read_text(encoding='ascii'))
        assert meta['layout'] == sha(HERE/'sites/9840117-layout.csv')
        assert set(meta['groups']) == set(dict(matrix()))
        summaries = {(r['area'], int(r['team']), r['coat'], int(r['limited']), r['style']): r
                     for r in read(path/'summary.csv.gz')}
        assert len(summaries) == 240
        for group, (team, gear, aim, style) in matrix():
            file = path/group/'lab-windows.csv.gz'
            assert meta['groups'][group][file.name] == sha(file)
            frame = defaultdict(list)
            for area,tick,row in states(read(file)):
                assert len(frame[area])+1 == tick
                frame[area].append(row)
            assert len(frame) == 15
            for area, rows in frame.items():
                key = area, team, gear, aim
                arm = label, style
                assert arm not in records[key]
                check = summaries[(*key,style)]
                for i, name in enumerate(['observed','unreachable','wetGap','pinnedGap',None,None,
                                          'contact','overlap','ready','flatGap']):
                    if name:
                        assert sum(r[i] for r in rows) == int(check[name]), (key, arm, name)
                records[key][arm] = rows
    assert len(records)==120
    for key, arms in records.items():
        assert set(arms)==set(ARMS)
        cut = min(map(len, arms.values()))
        assert cut > 0
        result = {arm:Counter(dict(zip(GROUPS,map(sum,zip(*rows[:cut]))))) for arm,rows in arms.items()}
        assert all(v['seen']==cut and v['placed']<=v['slow']<=v['wet']<=v['exposed']<=cut
                   and v['ready']<=v['reach'] for v in result.values())
        yield key, result


def report():
    pairs = dict(battles())
    print('pack and arm', *GROUPS)
    for n in (6,12):
        selection = [v for k,v in pairs.items() if k[1]==n]
        assert len(selection)==60
        for arm in ARMS:
            measures = [x[arm] for x in selection]
            print(n, *arm, *(sum(v[f] for v in measures) for f in GROUPS))
        for old,new in ((ARMS[0],ARMS[2]),(ARMS[1],ARMS[3]),(ARMS[2],ARMS[3])):
            for stat in ['slow','ready']:
                d = [x[new][stat]-x[old][stat] for x in selection]
                print(n, old, new, stat, sum(d), 'more', sum(x>0 for x in d), 'less', sum(x<0 for x in d))


if __name__=='__main__':
    if not __debug__:
        raise RuntimeError('Use Python with assertions enabled')
    report()
