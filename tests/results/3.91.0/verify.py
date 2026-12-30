"""Validate real Paper observations and pack only synthetic, ID-free measurements."""
from __future__ import annotations
import argparse
from collections import Counter, defaultdict
import csv
import gzip
import hashlib
import json
from pathlib import Path
import re
import statistics

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
BEFORE, AFTER, OFF = '3.90.1', '3.91.0', 'disabled'
SWIM = ('shore', 'banks', 'shoal', 'cove')
LAND = ('cliff', 'ravine', 'rims', 'climb', 'perch', 'shelf', 'skid', 'crest')
COURSES = (*SWIM, *LAND)
MODES = (*COURSES, 'armor', 'trial', 'recall')
KIT = 'none vanilla turtle leather copper gold chainmail iron diamond netherite iron_prot iron_feather'.split()
EXTRA = set('dragon_breath ender_pearl fall fly_into_wall generic on_fire sonic_boom stalagmite'.split())
HEADERS = {
    'course': 'test,repeat,n,slot,exit,goal,lowest,port,fall,fallHits,wetTicks,again,dry,dead,endGap,endY,wetStart,over',
    'tracks': 'test,repeat,slot,tick,x,y,z,dx,dy,dz,px,py,pz,wet,land,path,follow,retreat,port,fall,trek,air,planned,wetRoute',
    'armor': 'kind,kit,ordinaryBypass,wolfBypass,armor,toughness,raw,healthLoss,wear,event,finalDamage,cancelled',
    'trial': 'test,origin,real,lock,firstLock,held,hit,peak,ports,beyond32,late,passed,hitsAfter',
    'recall': 'test,unloaded,loaded,attempt,arrived,button,here,sitting,sameOwner,gear,recorded,tickets',
}


HEADERS['post'] = HEADERS['course'] + ',homeX,homeY,homeZ,returned,ordered,homeGap,seated'
HEADERS['guard_tracks'] = HEADERS['tracks'] + ',sitting'
TRACKED = (*COURSES, 'post')


def table_name(mode, kind):
    if mode == 'post' and kind == 'tracks':
        return 'guard_tracks'
    return 'course' if kind in COURSES else kind


def sha(file):
    with Path(file).open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def expected(version):
    if version == OFF:
        version = AFTER
    return sha(ROOT / 'releases' / f'TrailFang-{version}.jar')


def sources(version):
    return ('armor',) if version == OFF else MODES[:-1] if version == BEFORE else MODES


def capture(src, data, version, modes, rate, count, offset):
    """Pre-flight checks happen before creating each new bundle. Never copy a log or a world."""
    digest = expected(version)
    for mode in modes or sources(version):
        assert mode in sources(version) or mode == 'post' and version != OFF, (mode, version)
        folder = src / mode
        assert (folder / 'jar.sha256').read_text().strip() == digest
        stamp = json.loads((folder/(mode+'.json')).read_text(encoding='ascii'))
        assert stamp['mode']==mode and stamp['sha256']==digest
        assert stamp['disabled']==(version==OFF) and stamp['rate']==rate
        if mode in TRACKED:
            assert stamp['count']==count and stamp['offset']==offset
        log = (folder / 'server.log').read_text(encoding='utf8', errors='replace')
        if mode!='recall':
            assert 'CHECKS_READY '+mode+' ' in log, (version,mode)
        assert f'CHECKS_OK {mode}' in log and 'ERROR]' not in log and 'CHECKS_FAIL' not in log
        files = [mode, 'tracks'] if mode in TRACKED else [mode]
        out = data / version / mode
        assert not out.exists(), out
        bundle = {}
        for kind in files:
            header = HEADERS[table_name(mode, kind)]
            raw = (folder / ('check-' + kind + '.csv')).read_bytes().replace(b'\r\n', b'\n')
            assert raw.split(b'\n', 1)[0] == header.encode('ascii')
            assert re.fullmatch(rb'[0-9a-zA-Z_,\n-]+', raw)
            assert not re.search(rb'[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-', raw)
            bundle[kind + '.csv.gz'] = gzip.compress(raw, compresslevel=6, mtime=0)
        out.mkdir(parents=True)
        for name, blob in bundle.items():
            (out / name).write_bytes(blob)
        source = dict(sha256=digest, rate=rate, runs=count if mode in TRACKED else 1,
                      first=offset if mode in TRACKED else 0, disabled=version == OFF,
                      files={name: sha(out / name) for name in bundle})
        (out / 'source.json').write_text(json.dumps(source, indent=2, sort_keys=True)+'\n',encoding='ascii')
        print('captured', version, mode, digest[:12])


def info(data, version, mode):
    folder = data / version / mode
    meta = json.loads((folder / 'source.json').read_text(encoding='ascii'))
    assert meta['sha256'] == expected(version) and meta['disabled'] == (version == OFF)
    assert 20 <= meta['rate'] <= 150 and 0 <= meta['first'] <= 48 and 1 <= meta['runs'] <= 24
    assert set(meta['files']) == ({mode+'.csv.gz', 'tracks.csv.gz'} if mode in TRACKED else {mode+'.csv.gz'})
    for name, digest in meta['files'].items():
        assert sha(folder / name) == digest
    return meta


def read(data, version, mode, tracks=False):
    kind = 'tracks' if tracks else mode
    name = table_name(mode, kind)
    with gzip.open(data / version / mode / (kind + '.csv.gz'), 'rt', encoding='ascii', newline='') as f:
        rows = csv.DictReader(f)
        assert rows.fieldnames == HEADERS[name].split(',')
        for row in rows:
            assert None not in row and None not in row.values()
            yield row


def unique(items, key):
    out = {}
    for item in items:
        k = key(item)
        assert k not in out, k
        out[k] = item
    return out


def armor(data):
    src = [unique(read(data, v, 'armor'), lambda r: (r['kind'], r['kit'])) for v in (BEFORE, AFTER, OFF)]
    a, b, off = src
    types = {k for k, item in a}
    assert len(types) == 51 and set(a) == set(b) == set(off) == {(k, item) for k in types for item in KIT}
    improved = set()
    for (k, item), r in b.items():
        old, empty = a[k, item], off[k, item]
        for key in ('kind', 'kit', 'raw', 'ordinaryBypass', 'wolfBypass', 'event', 'cancelled'):
            assert r[key] == old[key] == empty[key], (k, item, key)
        assert int(r['raw']) == 10000
        if item in ('none', 'vanilla'):
            assert old == r == empty, (k, item)
            assert int(r['armor'])==(11000 if item=='vanilla' else 0), (k,item)
            continue
        assert int(empty['armor']) == int(empty['toughness']) == int(empty['wear']) == 0
        assert empty['healthLoss'] == off[k, 'none']['healthLoss']
        assert (old['armor'], old['toughness']) == (r['armor'], r['toughness'])
        if item!='turtle':assert int(r['armor'])>0,(k,item)
        if r['ordinaryBypass'] != '1' or r['wolfBypass'] != '0':
            assert r == old, (k, item, old, r)
            continue
        improved.add(k)
        assert int(r['healthLoss']) <= int(old['healthLoss'])
        if item == 'turtle':
            assert int(r['healthLoss']) == 3700 and int(r['wear']) == 7
            corrected = k in ('dragon_breath','ender_pearl','generic','sonic_boom','stalagmite')
            assert int(old['healthLoss']) == (4283 if corrected else 3700)
            assert int(old['wear']) == (8 if corrected else 7)
        elif item in KIT[3:10]:
            ar, hard = int(r['armor'])/1000, int(r['toughness'])/1000
            reduction = min(20, max(ar/5, ar-10/(2+hard/4)))
            assert abs(int(r['healthLoss']) - 10000*(1-reduction/25)) < 1
            assert int(old['healthLoss']) == 10000 and int(b[k,'vanilla']['healthLoss']) == 0
        else:
            assert int(r['healthLoss']) < int(old['healthLoss'])
    assert improved == EXTRA
    assert int(b['fall','iron_feather']['healthLoss']) == 3120
    assert int(b['fall','iron_prot']['healthLoss']) == 5040
    print('armor', len(types), 'damage types ×', len(KIT), 'kits × 3 runs,', len(improved), 'extensions')


def trial(data):
    a, b = [unique(read(data, v, 'trial'), lambda r:r['test']) for v in (BEFORE, AFTER)]
    assert a.keys() == b.keys() and len(b) == 20
    for k, r in b.items():
        expected_origin = 'CUSTOM' if k == 'ordinary' else 'SPAWNER' if k.startswith('ordinary') or k == 'regular' else 'TRIAL_SPAWNER'
        assert r['origin'] == a[k]['origin'] == expected_origin
        assert r['real'] == a[k]['real'] == ('1' if k == 'live' else '0')
        assert r['ports'] == a[k]['ports'] == '0', (k, r)
    for k in ('ordinary','regular','wall','pet','named','start40'):
        assert all(int(m[k]['lock']) == int(m[k]['hit']) == 0 for m in (a,b)), k
    for k in ('live','day','other','breeze','skeleton','start31'):
        assert int(b[k]['hit']) > 0 and int(b[k]['lock']) > 0, k
    for k in ('ordinary28','ordinary42','trial28','trial42','trial48','trial49'):
        for m in (a,b):
            assert m[k]['passed'] == '1' and int(m[k]['hit']) > int(m[k]['hitsAfter']), k
    for k in ('flee','trial42','trial48'):
        assert int(b[k]['hitsAfter']) > 0 and int(b[k]['beyond32']) > 0 and int(a[k]['hitsAfter']) == 0, k
    for k in ('trial49','beyond','ordinary42'):
        assert b[k]['hitsAfter'] == '0' and int(b[k]['late']) == 0, (k,b[k])
    print('trial', len(a), 'paired, live blocks', a['live']['hit'], b['live']['hit'])


def recall(data):
    a = unique(read(data, AFTER, 'recall'), lambda r:r['test'])
    arrived = {'SINGLE','NETHER','GROUP','SECOND'}
    assert a.keys() == arrived | {'LOCAL','OTHER','CANCEL','NOGROUND','CHANGED','VETO','QUIT','INACTIVE'}
    for k, r in a.items():
        assert int(r['tickets']) == 0 and int(r['button']) == int(k not in ('LOCAL','OTHER'))
        assert (int(r['unloaded']) > 0) == (k != 'LOCAL')
        assert int(r['arrived']) == int(k in arrived) and int(r['attempt']) == int(k in arrived or k == 'VETO')
        assert (r['here'] == 'true') == (k in arrived or k == 'LOCAL')
        if k in arrived:
            assert int(r['loaded']) > 0 and r['sameOwner'] == r['gear'] == r['recorded'] == 'true'
            assert r['sitting'] == 'false'
        if k in ('CHANGED','NOGROUND','INACTIVE','VETO'):
            assert int(r['loaded']) > 0
    print('recall', len(a), 'cases, four arrived at most once, no tickets left')

def key(r):
    return r['test'], int(r['repeat']), int(r['slot'])


def arrive(r):
    return all(int(r[k]) == 0 for k in ('port','over','fall','dead')) and int(r['goal']) > 0


def natural_exit(r):
    return int(r['exit']) > 0 and not any(int(r[k]) for k in ('port','over','fall','dead'))


def by_course(rows, span):
    # Paper advances all four lanes on the same tick. Hold an incomplete
    # batch only, even for a dozen colliding wolves in every lane.
    batch = defaultdict(lambda: defaultdict(list))
    last = 0
    for row in rows:
        tick = int(row['tick'])
        if tick < last:
            assert tick == 1 and last == span and len(batch) == 4
            yield from batch.values()
            batch.clear()
        k = key(row)
        batch[k[:2]][k].append(row)
        last = tick
    assert len(batch) == 4 and last == span
    yield from batch.values()


def repeated_jumps(frames):
    """Longest run of dry, nearly stationary take-offs, and its first tick.

    Count only a vanilla-sized upward step from ground. Any water,
    movement outside a radius of .20 from the first launch, or a gap
    over 24 ticks resets the run. This is a symptom, not a cause.
    """
    peak = at = start = run = previous = floor = 0
    px = py = pz = ax = az = 0
    for tick, x, y, z, wet, ground in frames:
        if wet or tick-previous > 24 or run and (x-ax)**2 + (z-az)**2 > 200**2:
            run = 0
        if floor and not wet and 410 <= y-py <= 425 and (x-px)**2 + (z-pz)**2 <= 200**2:
            if not run:
                ax, az, start = px, pz, tick
            run += 1
            previous = tick
            if run > peak:
                peak, at = run, start
        floor = ground and not wet
        px, py, pz = x, y, z
    return peak, at if peak >= 3 else 0


def edge_observation(k, line, track):
    name, rep, slot = k
    if slot != 0:
        return
    # Every group's first animal starts on the lip. Verify the actual
    # millimetres of remaining support on either side of the course.
    margin = next(v for suffix,v in (('toe',5),('thin',70),('broad',180),('in',610))
                  if name.endswith(suffix))
    sign = 1 if rep % 8 < 4 else -1
    start = track[0]
    side = lambda r:(int(r['z'])-500)*sign
    assert (int(start['x']),int(start['y']),side(start)) == (695,70000,800-margin), k
    if not name.startswith('wait'):
        return
    # Merely being within the owner's six blocks is true even at spawn.
    # Require the centre of the body over actual ground, still on the
    # original lane without a transfer or an injury. Report the first
    # supported step as well as fixed snapshots. A wolf can step back
    # safely and already be climbing the next rise at tick 20.
    def supported(at):
        x,z = int(at['x']),side(at)
        h = int(at['y'])
        inside = (-7000 < x < 1000 and h == 70000 or 1000 < x < 19000 and h == 71000) and -2500 < z < 500
        return inside and int(at['land']) and not (int(at['fall']) or int(at['port']))

    line['firstCentre'] = next((i for i,r in enumerate(track,1) if supported(r)),0)
    for tick in (20,40,260):
        line['centre'+str(tick)] = int(supported(track[tick-1]))


def audit_tracks(data, version, mode, summary, sample=None):
    return verify_tracks(read(data, version, mode, True), version, mode, summary, sample)


def verify_tracks(frames, version, mode, summary, sample=None):
    # Frames from a single course are interleaved by slot. Verify every
    # tick before cutting out any short examples for the browser.
    span = 345 if mode in ('rims','climb') else 260
    seen = set()
    for dogs in by_course(frames, span):
        reference = None
        for k, track in dogs.items():
            assert k not in seen and k in summary
            seen.add(k)
            line = summary[k]
            assert len(track) == span and int(line['dead']) == 0, (k,len(track))
            wet = start = streak = exit_at = over = again = 0
            out = False
            minimum = 10**7
            owner = []
            for i, v in enumerate(track,1):
                assert i == int(v['tick'])
                assert v['wet'] in ('0','1') and v['land'] in ('0','1')
                owner.append((v['px'],v['py'],v['pz']))
                y = int(v['y'])
                minimum = min(minimum, y)
                over += int(y < 65000)
                if int(v['wet']):
                    wet += 1
                    start += int(i <= 10)
                    again += int(out)
                    streak = 0
                elif int(v['land']):
                    streak += 1
                    if not exit_at and streak >= 8:
                        exit_at = i-7
                else:
                    streak = 0
                out = not int(v['wet']) and exit_at > 0
            if reference is None:reference = owner
            assert reference == owner
            for field, measured in dict(wetTicks=wet,wetStart=start,again=again,dry=streak,exit=exit_at,lowest=minimum).items():
                assert int(line[field]) == measured, (mode, version, k, field, line[field], measured)
            # Position is rounded to a milliblock; the in-game condition uses doubles.
            assert 0 <= int(line['over'])-over <= sum(v['y']=='65000' for v in track)
            assert int(line['endY']) == int(track[-1]['y'])
            final_gap = sum((int(track[-1][q])-int(track[-1]['p'+q]))**2 for q in 'xyz') ** .5
            assert abs(final_gap-int(line['endGap'])) < 2.5, k
            assert int(line['fall']) == int(track[-1]['fall']) and int(line['port']) == int(track[-1]['port'])
            if int(line['goal']):
                point = track[int(line['goal'])-1]
                assert point['land']=='1' and point['wet']=='0'
                assert sum((int(point[q])-int(point['p'+q]))**2 for q in 'xyz') <= 6002**2
            line['still'], line['hopTick'] = repeated_jumps(
                (i,int(v['x']),int(v['y']),int(v['z']),int(v['wet']),int(v['land']))
                for i,v in enumerate(track,1))
            line['endWet'] = int(track[-1]['wet'])
            if mode=='perch':edge_observation(k,line,track)
            if mode == 'cove':
                # Count a swim and a real climb separately. In these
                # coves the only top bank is at y=72. A warp goes in
                # the ordinary 'port' count and never earns a climb.
                for mark, level in [('dryLip', '70000'), ('dryDiagonal', '71000'), ('dryTop', '72000')]:
                    line[mark] = next((int(t['tick']) for t in track if t['y'] == level
                                      and t['land']=='1' and t['wet']=='0' and t['port']=='0'), 0)
                assert not arrive(line) or 0 < line['dryTop'] <= int(line['goal']), (k, line)
                if line['dryTop']:
                    assert 0 < line['dryLip'] < line['dryDiagonal'] < line['dryTop'], (k, line)
            if mode=='skid' and not k[2]:
                # The first recorded frame is AFTER landing. Either the
                # original horizontal stride or the shorter braked one
                # must still finish on the same physical Y in both builds.
                side = 1 if k[1]%8<4 else -1
                before,after=next((p,q) for ending,p,q in
                    [('light',710,779),('slow',770,839),('fast',710,838),('wide',654,835)]
                    if k[0].endswith(ending))
                top=tuple(int(track[0][f]) for f in 'xyz')
                assert top in ((604,70000,500+side*before),(611,70000,500+side*after)), (k,top)
                assert track[0]['land']=='1' and track[0]['wet']=='0'
            if mode=='shelf' and not k[2]:
                # Position after the initial descent and before navigating.
                shift = next(z for ending,z in [('grip',691),('slide',691),('lean',589),('in',369)]
                             if k[0].endswith(ending))
                side = 1 if k[1]%8<4 else -1
                top = tuple(int(track[0][f]) for f in 'xyz')
                assert top == (679,70000,500+side*shift), (k,top)
                assert track[0]['land']=='1' and track[0]['wet']=='0'
            if sample:sample(k, line, track)
    assert seen == summary.keys()
    return span * len(seen)


def layout(mode, summary, meta):
    groups = Counter((name,rep) for name,rep,slot in summary)
    assert len(groups) == 16*meta['runs'] and len({x[0] for x in groups}) == 16
    for (name,rep), n in groups.items():
        assert meta['first'] <= rep < meta['first']+meta['runs']
        expected_n = ((1,3,6,12)[rep%4] if mode in ('rims','climb','perch','shelf','skid','crest','cove') else (6,12)[rep%2] if mode=='shoal'
                      else 3 if rep%2 or name in ('crowd','close') else 1)
        assert n == expected_n
        for i in range(n):
            r = summary[name,rep,i]
            assert int(r['n']) == n
            assert 0 <= int(r['fallHits']) <= int(r['fall']) and int(r['port']) >= 0
            if mode in SWIM:
                assert int(r['wetStart']) > 0, (mode,name,rep,i)
            if name == 'pool':
                assert not int(r['exit']) and not int(r['port']), r


def metrics(rows):
    rows = list(rows)
    return dict(n=len(rows),reached=sum(map(arrive, rows)),exited=sum(map(natural_exit, rows)),
        fall=sum(int(r['fall'])>0 for r in rows), hp=sum(int(r['fall']) for r in rows)/1000,
        lost=sum(int(r['over'])>0 for r in rows), port=sum(int(r['port'])>0 for r in rows),
        wet=sum(int(r['wetTicks']) for r in rows), reentered=sum(int(r['again'])>0 for r in rows),
        hopping=sum(int(r['still'])>=3 for r in rows) if all('still'in r for r in rows) else None,
        endDry=sum(int(r['dry'])>=8 for r in rows), dead=sum(int(r['dead']) for r in rows))


def paired(a, b):
    assert set(a)==set(b)
    ok = [k for k in a if arrive(a[k]) and arrive(b[k])]
    def both(field):
        return [round(statistics.mean(int(t[k][field]) for k in ok),3) for t in (a,b)] if ok else []
    return dict(paired=len(ok), arrivalTicks=both('goal'),
        gained=sum(not arrive(a[k]) and arrive(b[k]) for k in a),
        missed=sum(arrive(a[k]) and not arrive(b[k]) for k in a),
        newFalls=sum(not int(a[k]['fall']) and int(b[k]['fall'])>0 for k in a),
        goals=[metrics(t.values()) for t in (a,b)])


def check(data, modes, tracks=True):
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    for mode in modes:
        pair = []
        length = 0
        for v in (BEFORE, AFTER, OFF):
            if mode not in sources(v):continue
            meta = info(data, v, mode)
            if mode not in COURSES:continue
            if pair:
                assert all(previous[k] == meta[k] for k in ('runs','rate','first'))
            previous = meta
            table = unique(read(data, v, mode), key)
            layout(mode,table,meta)
            if tracks:length += audit_tracks(data,v,mode,table)
            pair.append({k:r for k,r in table.items() if k[0]!='pool'})
        if mode in COURSES:
            print(mode, length, 'frames', paired(*pair))
            if tracks and mode == 'cove':
                for v, table in zip((BEFORE, AFTER), pair):
                    for n in (1, 3, 6, 12):
                        rows = [r for r in table.values() if int(r['n']) == n]
                        print(v, 'water corner', n, len(rows),
                              *[sum(bool(r[k]) for r in rows) for k in ('dryLip','dryDiagonal','dryTop')],
                              'arrived',sum(map(arrive, rows)))
            if tracks and mode=='perch':
                for name in ('waittoe','waitthin','waitbroad','waitin'):
                    for version,t in zip((BEFORE, AFTER), pair):
                        rows = [row for (s,rep,i),row in t.items() if s==name and i==0]
                        seq = [r['firstCentre'] for r in rows]
                        print(name,version,'grounded by 20',sum(0<x<=20 for x in seq),'of',len(seq),
                              'first',seq,'ticks 20 / 40 / 260',*(sum(r['centre'+str(i)] for r in rows) for i in (20,40,260)))
        else:
            {'armor':armor,'recall':recall,'trial':trial}[mode](data)


if __name__ == '__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--data', type=Path, default=HERE/'paper')
    p.add_argument('--capture', type=Path)
    p.add_argument('--version', choices=(BEFORE,AFTER,OFF))
    p.add_argument('--rate', type=int)
    p.add_argument('--count', type=int)
    p.add_argument('--offset', type=int, default=0)
    p.add_argument('--summaries', action='store_true')
    p.add_argument('--modes', nargs='+', choices=MODES)
    o = p.parse_args()
    if o.capture:
        if not o.version or o.rate is None or o.count is None:p.error('--capture needs version, rate and count')
        capture(o.capture,o.data,o.version,o.modes,o.rate,o.count,o.offset)
    else:
        check(o.data,o.modes or MODES,not o.summaries)
