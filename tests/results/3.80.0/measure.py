"""Recompute the 3.80.0 tables using Python's standard library, without starting a server."""
import argparse
from collections import Counter, defaultdict
import csv
import gzip
import io
import math
from pathlib import Path
import statistics as stats

HERE = Path(__file__).resolve().parent
VERSIONS = ('3.79.0', '3.80.0')


def read(path):
    op = gzip.open if path.suffix == '.gz' else open
    with op(path, 'rt', encoding='utf-8-sig', newline='') as src:
        return list(csv.DictReader(src))


def save(path, rows, verify):
    buf = io.StringIO(newline='')
    w = csv.DictWriter(buf, fieldnames=rows[0].keys(), lineterminator='\n')
    w.writeheader()
    w.writerows(rows)
    raw = buf.getvalue().encode()
    if verify:
        if path.read_bytes().replace(b'\r\n', b'\n') != raw:
            raise ValueError(f'Unexpected table {path.name}')
    else:
        path.write_bytes(raw)


def n(row, key):
    return float(row[key])


def valid(r, key):
    return bool(r.get(key)) and n(r, key) >= 0


def p95(values):
    return sorted(values)[math.ceil(.95 * len(values))-1]


def fixed(value):
    return round(value, 6) if value is not None else ''


def formations(folder, sessions, verify):
    """Verify a separate fixed-light sample, when present. Never pool it with the main comparison."""
    if not (folder / 'formations.csv.gz').exists():
        return []
    data = read(folder / 'formations.csv.gz')
    receipts = read(folder / 'formation-servers.csv')
    expected = {(v, k, moment) for v in VERSIONS for k in ('group','ring','stagger')
                for moment in ('6000','18000')}
    def spec(row):
        return row['version'], row['formation'], row['dayTime']
    if Counter(map(spec,receipts)) != Counter(expected) or len(data)!=120*len(expected):
        raise ValueError('Incomplete formation coverage')
    rows = []
    for record in receipts:
        v, k, moment = spec(record)
        if not any(a['sha256']==record['sha256'] and a['paper']==record['paper']
                   and a['version']==v for a in sessions):
            raise ValueError('Unexpected JAR or server build in formation trials')
        group = [r for r in data if spec(r) == spec(record)]
        planned = Counter((s,30*i+n) for i,s in enumerate(('zombie1','zombie3','mortal1','mortal3'))
                          for n in range(1,31))
        if int(record['rows'])!=120 or Counter((x['scene'],int(x['run'])) for x in group)!=planned:
            raise ValueError(f'Invalid trials for {spec(record)}')
        for size in (1,3):
            sub = [r for r in group if r['scene'].endswith(str(size))]
            rows.append(dict(version=v, formation=k, dayTime=moment, wolves=size, runs=len(sub),
                             untouched=sum(int(r['ownerHits'])==0 for r in sub),
                             **{f:sum(int(r[f]) for r in sub) for f in ('ownerHits','wolfHits','bites','ports')}))
    save(folder / 'formation-summary.csv', rows, verify)
    return [dict(r,batch=r['formation']+r['dayTime']) for r in data]


def arrivals(folder, sessions, verify):
    """Inspect the record at first arrival separately from later changes to equipment."""
    if not (folder / 'arrival-tests.csv').exists():
        return []
    source = read(folder / 'arrival-tests.csv')
    logs = read(folder / 'arrival-events.csv')
    meta = read(folder / 'arrival-servers.csv')
    counts = {(v,b):cnt for v in VERSIONS for b,cnt in (('central',30),('paired',48))}
    if {(r['version'],r['batch']):int(r['rows']) for r in meta}!=counts or len(meta)!=len(counts):
        raise ValueError('Incomplete End audit')
    if Counter((r['version'],r['batch']) for r in source)!=counts:
        raise ValueError('Missing End trials')
    def key(row):
        return row['version'],row['batch'],row['scene'],row['run']
    by_id = defaultdict(list)
    for event in logs:
        by_id[key(event)].append(event)
    if not set(by_id).issubset({key(r) for r in source}) or len(set(map(key,source)))!=len(source):
        raise ValueError('Invalid event reference')
    for r in meta:
        if not any(a['version']==r['version'] and a['sha256']==r['sha256'] and a['paper']==r['paper'] for a in sessions):
            raise ValueError('Unexpected build in arrival check')
        if int(r['events'])!=sum(key(x)[:2]==(r['version'],r['batch']) for x in logs):
            raise ValueError('Missing arrival events')
    output = []
    for r in source:
        events = by_id[key(r)]
        seen = [e for e in events if e['event']=='arrival']
        if len(seen)!=int(int(r['arrived'])>0) or seen and seen[0]['tick']!=r['arrived']:
            raise ValueError('Arrival or timestamp mismatch')
        state = int(bool(seen) and all(seen[0][k]=='true' for k in ('tamed','ownerMatches','tagMatches'))
                    and seen[0]['collar']=='PURPLE' and seen[0]['armor']=='WOLF_ARMOR' and seen[0]['wear']=='0')
        output.append(dict(r, intact=state, laterChange=int(any(e['event']=='first-change' for e in events)),
                           damaged=int(any(e['event'].startswith('hurt-') for e in events))))
    save(folder/'arrival-check.csv',output,verify)
    return output


def pilots(folder, field, duels, sessions, verify):
    """Retain the failed build and the no-direction comparison as separate observations."""
    if not (folder / 'pilot-servers.csv').exists():
        return
    labels = ['3.79.0','first','before-direction','3.80.0']
    checks = read(folder / 'pilot-servers.csv')
    hashes = {v: next(r['sha256'] for r in sessions if r['version']==v) for v in VERSIONS}
    for record in checks:
        if record['paper']!=sessions[0]['paper'] or record['build'] not in labels[1:3]:
            raise ValueError('Unexpected pilot')
        key=record['build']
        if hashes.setdefault(key,record['sha256'])!=record['sha256']:
            raise ValueError('Mixed pilot JARs')
    if len(set(hashes.values()))!=4:
        raise ValueError('Expected four distinct builds')
    out = []
    for test, main in (('direction',field),('mobs',duels)):
        sample = read(folder / ('pilot-'+test+'.csv.gz'))
        batches = {'direction'} if test=='direction' else {'mobs','extraMobs1','extraMobs2','extraMobs3'}
        baseline = Counter((r['batch'],r['scene'],r['run']) for r in main
                           if r['version']==VERSIONS[0] and r['batch'] in batches)
        for label in labels:
            if label=='first' and test=='direction':
                continue
            if label in VERSIONS:
                group = [r for r in main if r['version']==label and r['batch'] in batches]
            else:
                group = [r for r in sample if r['build']==label]
                receipts = {x['batch']:int(x['rows']) for x in checks if x['build']==label and x['batch'] in batches}
                if dict(Counter(r['batch'] for r in group))!=receipts:
                    raise ValueError('Pilot counts do not match')
            if Counter((r['batch'],r['scene'],r['run']) for r in group)!=baseline:
                raise ValueError('Pilot inputs differ from the comparison set')
            if test=='mobs':
                for batch in ('mobs','extraMobs1','extraMobs2','extraMobs3','all'):
                    for size in (1,3):
                        rows = [r for r in group if (batch=='all' or r['batch']==batch)
                                and r['scene'].endswith(str(size))]
                        out.append(dict(test=test, build=label, batch=batch, wolves=size, runs=len(rows),
                                        ownerHits=sum(int(r['ownerHits']) for r in rows),
                                        untouched=sum(int(r['ownerHits'])==0 for r in rows),
                                        wolfHits=sum(int(r['wolfHits']) for r in rows), sha256=hashes[label]))
                continue
            for cohort, names in (
                    ('ahead','WALKWAY SPRINTWAY LOOKBACKWAY STRAFEWAY TURNWAY CURVEWAY'),
                    ('behind','REARWAY TURNBACKWAY'), ('two','BOTHWAY'),
                    ('threat','HUNTREARWAY PACKREARWAY HITREARWAY'), ('live','LIVEWAY')):
                rows = [r for r in group if r['scene'] in names.split()]
                def mean(key, start=0):
                    values = [n(r,key)-start for r in rows if valid(r,key)]
                    return fixed(stats.fmean(values)) if values else ''
                out.append(dict(test=test, build=label, batch=cohort, wolves=1, runs=len(rows),
                                ownerHits=sum(int(r['ownerHits']) for r in rows),
                                untouched=sum(int(r['ownerHits'])==0 for r in rows),
                                wolfHits=sum(int(r['wolfHits']) for r in rows), sha256=hashes[label],
                                assigned=sum(valid(r,'firstTarget') for r in rows),
                                frontFirst=sum(r['firstChoice']=='1' for r in rows) if cohort=='two' else '',
                                targetGap=mean('firstTargetGap'), targetDelay=mean('firstTarget',10),
                                contact=sum(valid(r,'firstBite') for r in rows), biteDelay=mean('firstBite',10)))
    save(folder / 'diagnostics.csv', out, verify)


def travel_check(folder, sessions, verify):
    """Additional 20 TPS check after observing a change of sign in the small sprint sample."""
    if not (folder / 'travel-servers.csv').exists():
        return []
    runs = read(folder / 'travel.csv.gz')
    timings = read(folder / 'travel-timing.csv.gz')
    records = read(folder / 'travel-servers.csv')
    builds = [r['build'] for r in records]
    profile = builds[:-1] if builds[-1:]==['scans-32'] else builds
    if profile not in (list(VERSIONS), [VERSIONS[0], 'before-direction', VERSIONS[1]]):
        raise ValueError('Unexpected travel builds')
    scenes = 'WALKWAY,SPRINTWAY,LOOKBACKWAY,STRAFEWAY,TURNWAY,CURVEWAY,BOTHWAY,LIVEWAY'.split(',')
    if Counter((r['build'],r['scene'],int(r['run'])) for r in runs) != Counter(
            (b,s,i) for b in builds for s in scenes for i in range(48,112)):
        raise ValueError('Missing or duplicate travel trial')
    if Counter((r['build'],r['scene'],int(r['cycle']),int(r['tick'])) for r in timings) != Counter(
            (b,s,c,i) for b in builds for s in scenes for c in range(2) for i in range(1,170)):
        raise ValueError('Mismatched travel timing')
    stored = {r['version']:r['sha256'] for r in sessions}
    stored['scans-32'] = stored[VERSIONS[1]]
    if 'before-direction' in builds:
        stored['before-direction'] = next(r['sha256'] for r in read(folder / 'pilot-servers.csv')
                                           if r['build']=='before-direction' and r['batch']=='direction')
    summary = []
    for meta in records:
        label = meta['build']
        if int(meta['scanLimit']) != (32 if label=='scans-32' else 24):
            raise ValueError('Mismatched travel scan limit')
        if meta['paper'] != sessions[0]['paper'] or meta['sha256'] != stored[label]:
            raise ValueError('Travel version mismatch')
        trials = [r for r in runs if r['build']==label]
        times = [r for r in timings if r['build']==label]
        if len(trials)!=int(meta['rows']) or len(times)!=int(meta['ticks']):
            raise ValueError('Travel count mismatch')
        cohorts = [(s,[s]) for s in scenes] + [('front6',scenes[:6]),('front5',[s for s in scenes[:6] if s!='STRAFEWAY'])]
        for key,names in cohorts:
            subset = [r for r in trials if r['scene'] in names]
            window = [r for r in times if r['scene'] in names and int(r['tick'])>10]
            def mean(name, start=0):
                values = [n(r,name)-start for r in subset if valid(r,name)]
                return fixed(stats.fmean(values)) if values else ''
            summary.append(dict(build=label, scene=key, trials=len(subset),
                                assigned=sum(valid(r,'firstTarget') for r in subset),
                                frontFirst=sum(int(r['firstChoice'])==1 for r in subset) if key=='BOTHWAY' else '',
                                beyondTen=sum(n(r,'firstTargetGap')>10 for r in subset),
                                gap=mean('firstTargetGap'), delay=mean('firstTarget',10),
                                contact=sum(valid(r,'firstBite') for r in subset), biteDelay=mean('firstBite',10),
                                ownerHits=sum(int(r['ownerHits']) for r in subset),
                                wolfHits=sum(int(r['wolfHits']) for r in subset), ticks=len(window),
                                aiP95Ms=fixed(p95([n(r,'aiNanos')/1e6 for r in window])),
                                serverP95Ms=fixed(p95([n(r,'serverNanos')/1e6 for r in window])),
                                slowTicks=sum(n(r,'serverNanos')>50000000 for r in window)))
    save(folder / 'travel-summary.csv',summary,verify)
    return [dict(version=r['build'],batch='travel20',**r) for r in runs if r['build'] in VERSIONS]


def tables(folder, verify):
    field = read(folder / 'trials.csv.gz')
    duels = read(folder / 'duels.csv.gz')
    doors = read(folder / 'door.csv')
    times = read(folder / 'timing.csv.gz')
    sessions = read(folder / 'servers.csv')
    adventure = read(folder / 'adventure.csv')
    reach = read(folder / 'reach.csv')
    if len(set(r['paper'] for r in sessions)) != 1:
        raise ValueError('Paper build mismatch')
    for v in VERSIONS:
        receipts = [r for r in sessions if r['version'] == v]
        if Counter(r['suite'] for r in receipts) != {'field':34, 'duel':14, 'adventure':8}:
            raise ValueError(f'Incomplete server list in {v}')
        if len(set(r['sha256'] for r in receipts)) != 1:
            raise ValueError(f'Multiple JARs in {v}')
        if len(receipts) != len(set(r['batch'] for r in receipts)):
            raise ValueError(f'Duplicate batch in {v}')
        for rows, kind in ((field, 'field'), (duels, 'duel')):
            counts = Counter(r['batch'] for r in rows if r['version'] == v)
            if dict(counts) != {r['batch']: int(r['rows']) for r in receipts if r['suite'] == kind}:
                raise ValueError(f'Missing rows in {v} {kind}')
        # Each scenario contributes its own set of observed metrics.
        if len({r['scene'] for r in adventure if r['version'] == v}) != 21:
            raise ValueError(f'Missing adventure scene in {v}')
        if sum(r['version'] == v for r in doors) != 24:
            raise ValueError(f'Missing three-wolf door data for {v}')
        print(v, len(receipts), 'batches,', sum(r['version'] == v for r in field),
              'field trials,', sum(r['version'] == v for r in duels), 'duel rows')
    before,after = [{(r['batch'],r['scene']) for r in adventure if r['version']==v} for v in VERSIONS]
    if before!=after:
        raise ValueError('Unmatched adventure scenes')
    if len({(r['version'],r['batch'],r['scene'],r['metric']) for r in adventure})!=len(adventure):
        raise ValueError('Duplicate adventure metric')
    for rows in (field, duels, doors):
        a, b = [Counter((r['batch'], r['scene']) for r in rows if r['version'] == v) for v in VERSIONS]
        if a != b:
            raise ValueError('Unmatched scene sizes')
    if len({(r['version'], r['batch'], r['scene'], r['run']) for r in field}) != len(field):
        raise ValueError('Duplicate field trial')
    expected_field = {(r['batch'], scene, str(i))
                      for r in read(folder / 'batches.csv') for scene in r['scenes'].split(',')
                      for i in range(int(r['repeat']) * int(r['cycles']))}
    expected_timing = {(k,sc) for k,sc,_ in expected_field if k.startswith('normal')}
    if {r['version'] for r in sessions} != set(VERSIONS):
        raise ValueError('Unexpected version')
    previous = None
    for v in VERSIONS:
        if not expected_field.issubset({(r['batch'],r['scene'],r['run']) for r in field if r['version']==v}):
            raise ValueError(f'Incomplete test matrix in {v}')
        if Counter(r['batch'] for r in reach if r['version']==v) != Counter(
                r['batch'] for r in sessions if r['version']==v and r['suite']=='duel'):
            raise ValueError(f'Missing reach logs in {v}')
        samples = defaultdict(list)
        for r in times:
            if r['version']==v:
                if min(int(r[k]) for k in ('aiNanos','serverNanos')) < 0 or r['cycle']!='0':
                    raise ValueError('Invalid timing sample')
                samples[r['batch'],r['scene']].append(int(r['tick']))
        if set(samples) != expected_timing or any(
                len(t)<=10 or t!=list(range(1,len(t)+1)) for t in samples.values()):
            raise ValueError(f'Missing or duplicate timing samples in {v}')
        if previous is not None and previous!=samples:
            raise ValueError('Unmatched timing windows')
        previous = samples
    audit = arrivals(folder,sessions,verify)
    surround = formations(folder,sessions,verify)
    travel = travel_check(folder,sessions,verify)
    pilots(folder,field,duels,sessions,verify)
    index = defaultdict(list)
    for src, rows in (('travel',travel),('audit',audit),('formation',surround),('field',field),('duel',duels),('door',doors),('timing',times),('reach',reach)):
        for r in rows:
            index[src, r['batch'], r['version']].append(r)
    summary = []

    def metric(key, group, label, unit, batches, names, expr, pool='mean', direction='lower',
               source='field', include=None):
        subset = set(names.split()) if names else None
        def values(v):
            for batch in batches.split():
                for row in index[source,batch,v]:
                    if subset is not None and row['scene'] not in subset:
                        continue
                    if include and not include(row):
                        continue
                    yield float(expr(row) if callable(expr) else row[expr])
        a,b = [list(values(v)) for v in VERSIONS]
        def calc(x):
            if not x:
                return None
            return {'mean': stats.fmean, 'median': stats.median, 'p95': p95, 'total': sum,
                    'rate': lambda s: 100*stats.fmean(s)}[pool](x)
        old, new = calc(a), calc(b)
        if (not a or not b) and not include:
            raise ValueError(f'No data for {key}')
        summary.append(dict(key=key, group=group, label=label, unit=unit, stat=pool, better=direction,
            old_n=len(a), new_n=len(b), old=fixed(old), new=fixed(new),
            delta=fixed(new-old) if None not in (old,new) else '',
            old_yes=int(sum(a)) if pool=='rate' else '', new_yes=int(sum(b)) if pool=='rate' else '',
            batch=batches, scenes=names or '*', source=source))

    def rate(key, group, label, batch, scenes, pred, direction='higher', **kwargs):
        metric(key,group,label,'%',batch,scenes,pred,'rate',direction,**kwargs)

    flights = 'AIRTRIP LOWTRIP SKIPTRIP CLIFFTRIP HITTRIP WALKTRIP SWOOPTRIP PACKTRIP HOVERTRIP'
    rate('air_port','동행','착지 전 추종 순간이동','journey',flights,lambda r:n(r,'airPorts')>0,'lower')
    rate('air_chase','동행','활공 중 5블록 초과 추격','journey',flights,lambda r:n(r,'detached')>0,'lower')
    metric('air_forward','동행','활공 중 대표 늑대의 최대 전진 거리','블록','journey',flights,'airTravel')
    rate('rejoin','동행','착지 후 전원 5블록 이내 합류','journey',flights,lambda r:n(r,'arrived')>=n(r,'landTick'))
    metric('after_land','동행','전원 합류까지 걸린 시간','틱','journey',flights,
           lambda r:n(r,'arrived')-n(r,'landTick'),'median','context',include=lambda r:n(r,'arrived')>=n(r,'landTick'))
    rate('remote','동행','비행 중 먼 공격자에게 추격 경로 생성','rescue','DANGERTRIP LOCALTRIP',lambda r:n(r,'flightPath')>0,'lower')
    rate('local','동행','비행 중 바로 옆 몬스터 대응','rescue','GUARDTRIP',lambda r:n(r,'flyingTarget')>0)
    rate('fire_rescue','동행','비행 중 늑대 화재 구조 발동','rescue','EMBERTRIP',lambda r:n(r,'airPorts')>0)
    rate('fire_arrival','동행','화재 구조 뒤 355틱 내 5블록 이내 도착','rescue','EMBERTRIP',lambda r:n(r,'arrived')>=0)
    rate('asleep','동행','활공 중 원래 청크를 다시 읽은 경우','chunks','TOUCHDOWN UNLOADED',lambda r:n(r,'leaks')>0,'lower')
    rate('touchdown','동행','언로드 뒤 착지 전까지 대기하고 합류','chunks','TOUCHDOWN',lambda r:n(r,'arrived')>=310 and not n(r,'unsafe'))

    def arrived(r):
        return (n(r,'arrived')>=n(r,'groundReady')>0 and
                not any(n(r,k) for k in ('badState','original','unsafe')))
    for key,label,batch,names in (
            ('across','차원 간 첫 합류 및 상태 유지','dimensions','NETHERHOME ENDHOME TOHELLHOME TOENDHOME'),
            ('mix','네더와 엔드에 나뉜 세 마리 전원 합류','dimensions','MIXHOME'),
            ('cross_wing','차원 간 착지 후 안전 합류','dimensions','WINGHOME'),
            ('cross_late','발판이 생긴 뒤 안전 합류','dimensions','LATEHOME'),
            ('retry','두 번째 언로드 뒤 재합류','dimensions','RETRYHOME'),
            ('restart','재시작 후 저장 목록으로 합류','roster','ARCHIVEHOME'),
            ('import','플러그인 설치 전부터 있던 늑대 합류','import','DISCOVERHOME')):
        rate(key,'차원 이동',label,batch,names,arrived)
        metric(key+'_wait','차원 이동',label+' 대기 시간','틱',batch,names,lambda r:n(r,'arrived')-n(r,'groundReady'),
               include=arrived)
    eligible = 'NETHERHOME ENDHOME TOHELLHOME TOENDHOME MIXHOME WINGHOME LATEHOME RETRYHOME'
    rate('initial_dim','차원 이동','원래 개체가 주인 차원에 실제 도착','dimensions',eligible,lambda r:n(r,'arrived')>0)
    rate('safe_dim','차원 이동','발판 준비 뒤 도착하고 관찰 종료까지 상태 유지','dimensions',eligible,arrived)
    if audit:
        for dir_tag,label,probe,scene in (
                ('central','엔드 중앙 반복','central','TOENDHOME'),
                ('central_two','엔드 중앙 교차 실험','paired','TOENDHOME'),
                ('far','중앙에서 640블록 떨어진 엔드 발판','paired','TOFARHOME')):
            rate('end_'+dir_tag,'합류 확인',label+' 원래 모습으로 도착',probe,scene,
                 lambda r:n(r,'intact')==1,source='audit')
            rate('end_'+dir_tag+'_later','합류 확인',label+' 도착 뒤 변화',probe,scene,
                 lambda r:n(r,'laterChange')==1,'lower',source='audit',include=lambda r:n(r,'arrived')>0)
            rate('end_'+dir_tag+'_hurt','합류 확인',label+' 피해 발생',probe,scene,
                 lambda r:n(r,'damaged')==1,'context',source='audit',include=lambda r:n(r,'arrived')>0)
    rate('stay','차원 이동','앉기·AI 비활성 상태 유지','dimensions','SITHOME NOAIHOME',
         lambda r:n(r,'arrived')==0 and n(r,'original')==1)
    rate('wing_load','차원 이동','활공 중 다른 차원의 청크가 일찍 열림','dimensions','WINGHOME',
         lambda r:n(r,'earlyLoad')>0,'lower')
    related = 'NETHERHOME ENDHOME TOHELLHOME TOENDHOME MIXHOME LATEHOME WINGHOME RETRYHOME ARCHIVEHOME DISCOVERHOME'
    rate('original_copy','차원 이동','합류 뒤 원래 위치에 남은 복제본','dimensions roster import',related,
         lambda r:n(r,'original')>0,'lower',include=lambda r:n(r,'arrived')>0)
    rate('identity','차원 이동','관찰 중 소유권·장비·표식 등 변화','dimensions roster import',related,
         lambda r:n(r,'badState')>0,'lower',include=lambda r:n(r,'arrived')>0)
    metric('tickets','차원 이동','검사 종료 때 남은 원본 청크 티켓','개','dimensions roster import',None,'tickets','total')

    rate('cart','일상','서 있는 늑대의 광산 수레 탑승','journey','CART CARTROLL',lambda r:n(r,'entered')>0,'lower')
    rate('cart_sit','일상','앉힌 늑대의 광산 수레 탑승','journey','CARTSIT',lambda r:n(r,'entered')>0)
    rate('cart_out','일상','일으킨 다음 틱까지 수레에서 내림','journey','CARTSTAND',lambda r:19<=n(r,'exitTick')<=20)
    places = 'PASS THREEPASS NEARPASS REOPEN TURNPASS GATEPASS WALKPASS BENDPASS SHORTPASS RUSHDOORPASS MONSTERPASS'
    def walked(r):
        return n(r,'crossed')==(1 if r['scene']=='PASS' else 3) and n(r,'passagePorts')==0 and n(r,'earlyCross')==0
    for key,label,batch,subset in (
            ('open','열린 문·울타리 문 전원 걸어서 통과','open',places),
            ('stop','문 통과 직후 주인이 멈추는 조건','open','NEARPASS SHORTPASS'),
            ('rush','주인이 뛰어 들어가는 조건','open','RUSHDOORPASS'),
            ('turn','주인이 문 너머에서 꺾는 조건','open','BENDPASS'),
            ('turn_again','같은 회전 조건 추가 반복','bend','BENDPASS'),
            ('monster','몬스터가 주변에 있는 문 통과','open','MONSTERPASS'),
            ('real_door','20 TPS 열린 문 통과','normal',None)):
        rate(key,'출입',label,batch,subset,walked)
    for end in (110,160,220):
        rate('longbend'+str(end),'출입',f'회전 추가 관찰 중 {end}틱까지 전원 보행','longbend','BENDPASS',
             lambda r:walked(r) and n(r,'arrived')+n(r,'doorSpan')<=end)
    rate('closed','출입','닫힌 문을 먼저 건넌 경우','open','SHUTDOOR',lambda r:n(r,'crossed')>0,'lower')
    metric('reclosed','출입','도중에 닫힌 뒤 일반 합류 순간이동','마리','open','CLOSEPASS','passagePorts',direction='context')
    metric('door_span','출입','세 마리가 직진할 때 첫 통과부터 마지막까지','틱','open','THREEPASS','doorSpan',include=walked)
    metric('pvp_span','출입','PvP 첫 통과부터 세 마리 전원 통과까지','틱','pvpdoor',None,'untilAll',source='door')
    metric('pvp_solo','출입','PvP 혼자 통과한 횟수','회','pvpdoor',None,'singleCrossings',source='door')
    danger = 'CORNERPUSH POCKETPUSH BOXPUSH EDGEPUSH LAVAPUSH FIREPUSH MAGMAPUSH SNOWPUSH TRAPPEDPUSH SNEAKPUSH'
    seated = 'SEATEDGEPUSH SEATCORNERPUSH SEATLAVAPUSH'
    for key,label,subset in (('nudge','서 있는 늑대',danger),
                             ('sit_nudge','앉힌 늑대',seated)):
        rate(key+'_push','비켜 주기',label+'가 위험 지형에서 넉백을 받음','nudge',subset,lambda r:n(r,'ownerPush')>0,'lower')
        rate(key+'_clear','비켜 주기',label+'가 위험 지형에서 넉백 없이 비킴','nudge',subset,
             lambda r:valid(r,'firstCellExit') and not any(n(r,k) for k in ('ownerPush','fallTicks','burnTicks','lavaTicks','lost','ports')))
    rate('sit_back','비켜 주기','위험 회피 후 앉기 상태','nudge',seated,lambda r:n(r,'seated')==1)
    rate('blocked','비켜 주기','출구가 없을 때 밀림 없이 제자리 유지','nudge','CAGEDPUSH',
         lambda r:not n(r,'ownerPush') and not valid(r,'firstCellExit'))
    rate('unblock','비켜 주기','주인이 통로를 비운 뒤 이동','unblock','OPENBOXPUSH TWICEBOXPUSH',
         lambda r:n(r,'firstCellExit')>=18 and not any(n(r,k) for k in ('ownerPush','fallTicks','burnTicks','lavaTicks','lost','ports')))
    rate('offset','비켜 주기','통로의 서로 다른 위치에서 비켜 주기','unblock','OFFSETBOXPUSH',
         lambda r:valid(r,'firstCellExit') and not n(r,'ownerPush'))
    rate('nudge_harm','비켜 주기','피격 뒤 추락·연소·용암 접촉','nudge',danger+' '+seated,
         lambda r:any(n(r,k)>0 for k in ('fallTicks','burnTicks','lavaTicks')),'lower')
    rate('safe_push','비켜 주기','평지에서 기존 주인 넉백 유지','nudge','PUSH WALLPUSH TUNNELPUSH FARFIREPUSH SIDELAVAPUSH',lambda r:n(r,'ownerPush')>0)
    rate('enemy_push','비켜 주기','다른 플레이어 넉백 유지','nudge','FOEPUSH',lambda r:n(r,'ownerPush')>0)
    metric('sneak_damage','비켜 주기','웅크려 때린 실제 피해','체력','nudge','SNEAKPUSH','damageTaken',direction='context')
    rate('side','비켜 주기','평지·벽 앞에서 밀린 뒤 옆길로 비킴','shift','PUSH WALLPUSH',lambda r:valid(r,'firstClear'))
    rate('boxed','비켜 주기','막다른 한 칸 통로에서 원래 칸 비움','shift','BOXPUSH',lambda r:valid(r,'firstClear'))
    rate('real_nudge','비켜 주기','20 TPS 위험한 주인 넉백과 피해 회피','normalNudge',
         'CORNERPUSH EDGEPUSH LAVAPUSH SEATLAVAPUSH SEATCORNERPUSH',
         lambda r:valid(r,'firstCellExit') and not any(n(r,k) for k in ('ownerPush','fallTicks','burnTicks','lavaTicks','lost')))
    mines = 'REALDIG OTHERDIG FASTMINEDIG REALSLABDIG LAVADIG'
    def dug(r):
        return n(r,'dug')==1 and not n(r,'overWhenBroken') and 0<n(r,'firstClear')<=n(r,'brokenAt')
    rate('real_mining','비켜 주기','20 TPS 추가 시험에서 블록 파괴 전 발판 이탈','normalNudge',
         'REALDIG OTHERDIG LAVADIG',dug)
    rate('mine','비켜 주기','블록 파괴 전 네 발이 모두 벗어남','mining',mines,dug)
    rate('mine_lava','비켜 주기','용암 옆 발판 파괴 전 이탈','mining','LAVADIG',dug)
    rate('mine_other','비켜 주기','다른 사람이 캔 블록에서 이탈','mining','OTHERDIG',dug)
    rate('mine_harm','비켜 주기','채굴 중 추락·연소·용암 접촉','mining',mines,
         lambda r:any(n(r,k)>0 for k in ('fallTicks','burnTicks','lavaTicks')),'lower')
    metric('alcove','일상','휴식 중 구석에 머문 시간','틱','rest','ALCOVE','cornerTicks')
    metric('still','일상','앉힌 늑대가 구석에 머문 시간','틱','rest','SITALCOVE','cornerTicks',direction='context')
    metric('flat','일상','평지 산책의 최대 이동 거리','블록','rest','ROAM','move',direction='context')
    rate('hill','일상','산책 중 주인보다 높은 칸에 올라섬','rest','HILL',lambda r:n(r,'highTicks')>0,'lower')
    rate('hill_path','일상','오르막이 있는 산책 경로를 강제로 준 뒤 올라섬','rest','HILLPATH',lambda r:n(r,'highTicks')>0,'lower')
    rate('flat_path','일상','평평한 산책 경로를 끝까지 따라감','rest','FLATPATH',lambda r:valid(r,'arrived'))
    for key, scene, label in (('room','BAYROOM','좁은 방'), ('chase','BAYROOMCHASE','적이 추격하는 방')):
        metric(key+'_corner','탈출',label+' 구석 근처 체류','틱','escape',scene,'nearCorner')
        metric(key+'_hit','탈출',label+' 늑대가 받은 피해','체력','escape',scene,'damageTaken')

    pair = 'PAIRBITE ANGLEBITE LIVEBITE PACKBITE'
    front = 'WALKWAY LOOKBACKWAY STRAFEWAY SPRINTWAY TURNWAY CURVEWAY'
    rear = 'REARWAY TURNBACKWAY'
    threats = 'HUNTREARWAY HITREARWAY PACKREARWAY CLOSEREARWAY'
    neutral = 'SIDEWAY STILLWAY STOPWAY JOLTWAY HOLEWAY WALLWAY SNEAKWAY FARWAY'
    for key,names,label in (
            ('forward',front,'진행 방향 6종'), ('walkway','WALKWAY','걷기'),
            ('sprintway','SPRINTWAY','달리기'), ('backlook','LOOKBACKWAY','뒤를 보며 걷기'),
            ('strafe','STRAFEWAY','옆을 보며 걷기'), ('curvedway','CURVEWAY','곡선 이동'),
            ('turnway','TURNWAY','직각 회전'), ('caveway','CAVEWAY','어두운 길'),
            ('visionway','VISIONWAY','야간 투시가 있는 어두운 길'),
            ('huntway','HUNTWAY HUNTRUNWAY','주인을 노리는 앞쪽 적'), ('liveway','LIVEWAY','달려오는 적')):
        metric(key+'_gap','진행 방향',label+' 첫 표적 지정 거리','블록','direction',names,'firstTargetGap',
               direction='context',include=lambda r:valid(r,'firstTargetGap'))
        metric(key+'_tick','진행 방향',label+' 출현 후 첫 표적 지정','틱','direction',names,
               lambda r:n(r,'firstTarget')-10,include=lambda r:valid(r,'firstTarget'))
        rate(key+'_contact','진행 방향',label+' 관찰 중 한 번 이상 물기','direction',names,
             lambda r:valid(r,'firstBite'))
        metric(key+'_bite','진행 방향',label+' 출현 후 첫 물기까지','틱','direction',names,
               lambda r:n(r,'firstBite')-10,include=lambda r:valid(r,'firstBite'))
    rate('way_both','진행 방향','앞뒤 동시 출현 시 전방 우선','direction','BOTHWAY',lambda r:n(r,'firstChoice')==1)
    rate('way_back','진행 방향','뒤에 남은 먼 적을 새로 추격','direction',rear,lambda r:valid(r,'firstTarget'),'lower')
    rate('way_defend','진행 방향','뒤의 실제 위협·근거리 대응','direction',threats,lambda r:valid(r,'firstTarget'))
    rate('way_no','진행 방향','정지·옆·막힌 길 등에서 과잉 반응','direction',neutral,
         lambda r:valid(r,'firstTarget'),'lower')
    metric('way_accidental','진행 방향','비교용 정지 몬스터가 먼저 주인을 노린 시간','틱','direction',
           front+' '+rear+' '+neutral+' BOTHWAY CAVEWAY VISIONWAY CLOSEREARWAY','incidental','total')
    metric('way_harm','진행 방향','달려오는 적에게 주인이 맞은 횟수','회','direction','LIVEWAY','ownerHits')
    ahead = 'WALKWAY SPRINTWAY LOOKBACKWAY TURNWAY CURVEWAY'
    metric('real_front','진행 방향','20 TPS 전방 첫 표적 지정 거리','블록','normalWay',
           ahead,'firstTargetGap',direction='context',include=lambda r:valid(r,'firstTargetGap'))
    metric('real_latency','진행 방향','20 TPS 전방 첫 표적 지정까지','틱','normalWay',
           ahead,lambda r:n(r,'firstTarget')-10,include=lambda r:valid(r,'firstTarget'))
    rate('real_contact','진행 방향','20 TPS 전방에서 한 번 이상 물기','normalWay',ahead,
         lambda r:valid(r,'firstBite'))
    rate('real_stopped','진행 방향','20 TPS 정지한 뒤 먼 적 추격','normalWay','STOPWAY',
         lambda r:valid(r,'firstTarget'),'lower')
    rate('real_live','진행 방향','20 TPS 달려오는 적에게 한 번 이상 물기','normalWay','LIVEWAY',
         lambda r:valid(r,'firstBite'))
    metric('real_harm','진행 방향','20 TPS 달려오는 적에게 주인이 맞은 횟수','회','normalWay',
           'LIVEWAY','ownerHits','total')
    rate('real_rear','진행 방향','20 TPS 뒤에 남은 먼 적 추격','normalWay','REARWAY',
         lambda r:valid(r,'firstTarget'),'lower')
    rate('real_either','진행 방향','20 TPS 앞뒤에서 전방 우선','normalWay','BOTHWAY',
         lambda r:n(r,'firstChoice')==1)
    rate('real_threat','진행 방향','20 TPS 뒤에서 오는 위협 대응','normalWay','HUNTREARWAY',
         lambda r:valid(r,'firstTarget'))

    if travel:
        domains = 'WALKWAY SPRINTWAY LOOKBACKWAY STRAFEWAY TURNWAY CURVEWAY'
        metric('again_gap','진행 방향','20 TPS 추가 시험 전방 6종 첫 표적 거리','블록','travel20',domains,
               'firstTargetGap',direction='context',source='travel',include=lambda r:valid(r,'firstTargetGap'))
        metric('again_latency','진행 방향','20 TPS 추가 시험 전방 6종 표적 지정까지','틱','travel20',domains,
               lambda r:n(r,'firstTarget')-10,source='travel',include=lambda r:valid(r,'firstTarget'))
        for key,sub,label in (('all',domains,'전방 6종'),('walk','WALKWAY','걷기'),('sprint','SPRINTWAY','달리기'),
                              ('turn','TURNWAY','직각 회전'),('curve','CURVEWAY','곡선'),
                              ('look','LOOKBACKWAY','뒤를 보며 걷기'),('side','STRAFEWAY','옆을 보며 걷기'),
                              ('live','LIVEWAY','달려오는 적')):
            rate('again_'+key,'진행 방향','20 TPS 추가 시험 '+label+' 물기','travel20',sub,
                 lambda r:valid(r,'firstBite'),source='travel')
        rate('again_both','진행 방향','20 TPS 추가 시험 앞뒤에서 전방 우선','travel20','BOTHWAY',
             lambda r:n(r,'firstChoice')==1,source='travel')
        metric('again_harm','진행 방향','20 TPS 추가 시험 달려오는 적에게 주인 피격','회','travel20',
               'LIVEWAY','ownerHits','total',source='travel')

    def outward(r):
        return valid(r,'firstBite') and n(r,'attackDot')>.4
    rate('outward','협동','주인 반대쪽으로 미는 첫 공격','strikes',pair,outward)
    rate('duo','협동','두 마리 배치에서 주인 반대쪽으로 미는 첫 공격','strikes','PAIRBITE',outward)
    rate('trio','협동','세 마리 배치에서 바깥 방향 첫 공격','strikes','PACKBITE',outward)
    rate('live','협동','움직이는 적에게 바깥 방향 첫 공격','strikes','LIVEBITE',outward)
    rate('real_pair','협동','20 TPS 바깥 방향 첫 공격','normalFight','PAIRBITE LIVEBITE PACKBITE',outward)
    metric('extra','협동','첫 공격 후 9틱 내 바깥쪽 최대 이동','블록','strikes',pair,'extraGap',direction='higher')
    metric('vector','협동','첫 이동의 바깥 방향 성분','내적','strikes',pair,'pushDot',direction='higher',include=lambda r:n(r,'pushDot')>=-1)
    metric('speed','협동','첫 물기까지 걸린 시간','틱','strikes',pair,'firstBite',include=lambda r:valid(r,'firstBite'))
    rate('lone','협동','적절한 동료가 없어도 직접 공격','strikes','LONEBITE BADPAIR DOWNBITE SEATBITE',lambda r:n(r,'bites')>0)
    rate('kill','협동','한 번에 끝낼 수 있는 적을 한 번에 처리','strikes','FINISHBITE',lambda r:n(r,'bites')==1)

    for key, scenes, label, pref in (
            ('dark','CAVE','어두운 동굴', 'higher'), ('night','NIGHT','야외 밤', 'higher'),
            ('vision','VISION','야간 투시 상태', 'lower'), ('lit','LIT','밝은 동굴','lower'),
            ('hidden','HIDDENCAVE UNREACHABLE','벽에 가려진 적','lower'),
            ('sneak','SNEAKCAVE','주인이 웅크린 상태','lower'), ('neutral','NEUTRAL','중립 몹','lower')):
        rate(key,'경계',label+' 표적 선택','dark',scenes,lambda r:valid(r,'firstTarget'),pref)
    for key, scene, label in (('hunt','HUNTDARK','어두운 곳'),('see','HUNTVISION','야간 투시 상태'),('light','HUNTLIT','밝은 곳')):
        rate(key,'경계',label+'에서 주인을 겨눈 적에게 실제 물기','dark',scene,lambda r:n(r,'bites')>0,'higher' if key=='hunt' else 'context')
    cases = 'CURING TREAT CUREHIT PATIENT RECOVER'
    rate('cure_rate','경계','치료 중 좀비 주민을 한 번이라도 공격','cured',cases,lambda r:n(r,'treatmentBites')>0,'lower')
    metric('cure_hits','경계','치료 도중 물기 총합','회','cured',cases,'treatmentBites','total')
    metric('switched','경계','싸우다 치료가 시작된 뒤 물기','회','cured','TREAT','treatmentBites')
    rate('untreated','경계','치료 전 또는 치료 취소 뒤 정상 방어','cured','UNTREATED RECOVER',
         lambda r:n(r,'bites')>n(r,'treatmentBites'))
    metric('real_cure','경계','20 TPS 치료 중 물기 총합','회','normalFight','CURING TREAT','treatmentBites','total')
    for key, batch, scene, label in (
            ('near','blast','NEARFUSE','일반 1.6블록'), ('close','blast','CLOSEFUSE','일반 2.6블록'),
            ('edge','blast','EDGEFUSE','일반 4.1블록'), ('lethal','blast','LETHALFUSE','주인의 체력이 5일 때'),
            ('charge','blast','POWERFUSE','충전 5.8블록'), ('run','blast','RUNFUSE','충전 5.8블록에서 늑대가 달려들 때'),
            ('quick','blast','QUICKFUSE','짧은 점화'), ('block','blast','BACKSTOP','바로 뒤에 벽이 있을 때'),
            ('two','blast','TWOFUSES','동시 점화 두 마리'), ('tight','blast','TIGHTFUSE','충전 2.2블록'),
            ('late','blast','LATEFUSE','이미 늦은 충전 크리퍼'),
            ('front','approach','FRONTFUSE','정면 접근'), ('rear','approach','REARFUSE','후방 접근'),
            ('team','approach','TEAMFUSE','세 마리 호위와 정면 접근'),
            ('strong','approach','CHARGEFRONT','충전 크리퍼 정면 접근'),
            ('shield','shields','HOLDFUSE','방패를 계속 듦'), ('lower','shields','DROPFUSE','점화 후 방패를 내림'),
            ('turn_shield','shields','SHIELDFUSE','방패 방향을 돌림'),
            ('normal_close','normalFuse','CLOSEFUSE','20 TPS 일반 2.6블록'),
            ('normal_power','normalFuse','POWERFUSE','20 TPS 충전 5.8블록'),
            ('normal_run','normalFuse','RUNFUSE','20 TPS 늑대가 달려들 때')):
        metric(key+'_damage','크리퍼',label+' 주인 피해','체력',batch,scene,'ownerDamage')
        rate(key+'_death','크리퍼',label+' 주인 사망',batch,scene,lambda r:n(r,'ownerDied')>0,'lower')
        metric(key+'_wolf','크리퍼',label+' 늑대 피해','체력',batch,scene,'wolfDamage')
    rate('one_bite','크리퍼','주된 여섯 조건에서 점화 중 정확히 한 번 밀침','blast',
        'NEARFUSE CLOSEFUSE EDGEFUSE LETHALFUSE POWERFUSE RUNFUSE',lambda r:n(r,'fuseBites')==1)
    rate('cancel_bite','크리퍼','취소된 첫 공격 뒤 동료의 한 번의 물기','shields','CANCELFUSE',
        lambda r:n(r,'refused')==1 and n(r,'fuseBites')==1)
    rate('no_rush','크리퍼','엄폐·갑옷·방패·이름표·앉기·부상 조건에서 돌진 자제','shields',
        'HOLDFUSE TANKFUSE WALLFUSE NAMEFUSE SITFUSE WEAKFUSE', lambda r:n(r,'bites')==0)
    for key, batch, names, label in (
            ('gate1','gate','gate1','PvP 문 전투 한 마리'), ('gate3','gate','gate3','PvP 문 전투 세 마리'),
            ('mob1','mobs','zombie1 mortal1','좀비전 늑대 한 마리'), ('mob3','mobs','zombie3 mortal3','좀비전 늑대 세 마리'),
            ('ward','ward',None,'호위 대련'), ('defense','defense',None,'수비 대련'),
            ('release','release','release3','방패를 내린 직후 세 마리'),
            ('bait','release','bait3','치고 빠지는 상대 세 마리'),
            ('bot1','human','orbit1 switchback1 recover1','이동 봇 한 마리 호위'),
            ('bot3','human','orbit3 switchback3 recover3','이동 봇 세 마리 호위')):
        metric(key+'_hits','회귀 시험',label+' 주인 피격','회',batch,names,'ownerHits',source='duel')
    for size in (1,3):
        for suffix, label, gates, mobs in (
                ('extra','추가','extraGate1 extraGate2','extraMobs1 extraMobs2 extraMobs3'),
                ('all','전체','gate extraGate1 extraGate2','mobs extraMobs1 extraMobs2 extraMobs3')):
            for game, batch, names, title in (
                    ('gate',gates,f'gate{size}','PvP 문 전투'),
                    ('mob',mobs,f'zombie{size} mortal{size}','좀비전')):
                key = f'{game}{size}_{suffix}'
                metric(key+'_hits','회귀 시험',f'{title} {size}마리 {label} 표본의 주인 피격','회',batch,names,
                       'ownerHits',source='duel')
                rate(key+'_safe','회귀 시험',f'{title} {size}마리 {label} 표본의 주인 무피격',batch,names,
                     lambda r:n(r,'ownerHits')==0,source='duel')
    if surround:
        for size in (1,3):
            for course,name in (('group','한쪽 무리'),('stagger','거리가 다른 무리'),('ring','사방 포위')):
                title = f'{name} · 늑대 {size}마리'
                subset = f'{course}6000 {course}18000'
                names = f'zombie{size} mortal{size}'
                key = f'{course}{size}'
                for target,actor in (('owner','주인'),('wolf','늑대')):
                    metric(key+'_'+target,'다중 위협',title+' '+actor+' 피격','회',subset,names,
                           target+'Hits',source='formation')
                rate(key+'_safe','다중 위협',title+' 주인 무피격',subset,names,
                     lambda r:n(r,'ownerHits')==0,source='formation')
    metric('reach','회귀 시험','기존 허용 거리 밖 물기','회',
           'gate body mobs ward defense release human corners pvpdoor extraMobs1 extraMobs2 extraMobs3 extraGate1 extraGate2',None,'far','total',source='reach')
    rate('heat','회귀 시험','고정 불·용암에서 연소 또는 용암 접촉','Heat',None,
         lambda r:n(r,'lavaTicks')>0 or n(r,'burnTicks')>0,'lower')
    rate('park','회귀 시험','턱·짧은 점프 통과','Park',
         'STEP DOUBLE LOW STAIR JUMP TWO UP DOWN HALF TWICE OFFSET ZIG SLABLIP SLABRISE TOPSLAB STAIRWAY SNOWSTEP BEND',
         lambda r:n(r,'arrived')>=0 and not n(r,'ports'))
    rate('changing_floor','회귀 시험','이륙 후 발판·벽이 바뀌어도 추락 없이 통과','Broken',None,
         lambda r:n(r,'shots')>0 and valid(r,'arrived') and not any(n(r,k) for k in ('fallTicks','lost','ports')))
    rate('priority_alone','회귀 시험','혼자 쫓기는 동료의 공격자를 선택','Pack','TALONE TLIVE',
         lambda r:n(r,'helped')==1)
    rate('priority_call','회귀 시험','직접 지정하거나 위급한 주인을 먼저 호위','Pack','TORDER TDANGER',
         lambda r:n(r,'guard')==1)
    rate('priority_armor','회귀 시험','갑옷을 입은 늑대가 동료 지원, 다른 늑대는 주인 호위','Pack','TFIT TSWAP',
         lambda r:(n(r,'helped') and n(r,'blocked')) if r['scene']=='TFIT' else (n(r,'hazard') and n(r,'guard')))
    rate('priority_self','회귀 시험','자신도 쫓기고 갑옷이 없으면 자기 방어','Pack','TSELF',lambda r:n(r,'self')==1)
    rate('priority_protected','회귀 시험','자신도 쫓기고 갑옷이 온전하면 동료 지원','Pack','TARMED',
         lambda r:n(r,'helped')==1)
    rate('live_aid','회귀 시험','동료에게 달려오는 적을 한 번 이상 물기','Pack','TLIVE',lambda r:n(r,'shots')>0)
    metric('live_defense','회귀 시험','동료를 쫓아오는 적에게 지원 늑대가 가한 물기','회','Pack','TLIVE',
           'shots','total',direction='context')
    metric('live_ally','회귀 시험','쫓기던 동료가 맞은 횟수','회','Pack','TLIVE','allyHits','total')
    rate('coat_sound','회귀 시험','갑옷 파손음이 주인에게 전달됨','Sound','COAT COATIRON COATNEAR COATIRONNEAR',
         lambda r:n(r,'breakSounds')>0)
    rate('whine_sound','회귀 시험','낑낑거리는 소리가 주인에게 전달됨','Sound','PLEA PLEANEAR PLEAPACK PLEABURST',
         lambda r:n(r,'whines')>0)
    rate('other_sound','회귀 시험','별도 관찰자에게 파손음이나 낑낑거림이 전달됨','Sound',None,
         lambda r:n(r,'leaks')>0,'lower')
    rate('aim','회귀 시험','지정한 투사체 직접 명중','Aim','ARROW ANGLE BOLT SHORT SPEAR BLAZE',
         lambda r:n(r,'struck')>0,'lower')
    for key,label in (('normal','문 통과'),('normalNudge','비켜 주기'),('normalFight','몬스터 전투'),('normalWay','진행 방향'),('normalFuse','크리퍼')):
        for fn,desc in (('median','중앙값'),('p95','95백분위')):
            metric(key+'_'+fn,'부하',label+' AI 시간 '+desc,'ms',key,None,
                   lambda r:n(r,'aiNanos')/1e6,fn,source='timing',include=lambda r:n(r,'tick')>10)
        metric(key+'_server','부하',label+' 서버 틱 전체 95백분위','ms',key,None,
               lambda r:n(r,'serverNanos')/1e6,'p95',source='timing',include=lambda r:n(r,'tick')>10)
    if len(set(row['key'] for row in summary)) != len(summary):
        raise ValueError('Duplicate metric key')
    pairs = []
    for amount in (1, 3):
        scene = f'gate{amount}'
        for label, start, stop in (('gate',1,24), ('extraGate1',25,108), ('extraGate2',109,192),
                                   ('extra',25,192), ('all',1,192)):
            samples = []
            for version in VERSIONS:
                group = [r for r in duels if r['version']==version and r['scene']==scene
                         and r['batch'] in ('gate','extraGate1','extraGate2')
                         and start<=int(r['run'])<=stop]
                values = {int(r['run']):int(r['ownerHits']) for r in group}
                if len(values)!=len(group) or sorted(values)!=list(range(start,stop+1)):
                    raise ValueError(f'Missing or duplicate gate pattern in {scene} {label} {version}')
                samples.append(values)
            a,b = samples
            gaps = [b[j]-a[j] for j in sorted(a)]
            pairs.append(dict(scene=scene, subset=label, first=start, last=stop, n=len(gaps),
                oldHits=sum(a.values()), newHits=sum(b.values()), oldMean=fixed(stats.fmean(a.values())),
                newMean=fixed(stats.fmean(b.values())), fewer=sum(y<0 for y in gaps),
                same=sum(y==0 for y in gaps), more=sum(y>0 for y in gaps)))
    save(folder / 'gate-pairs.csv',pairs,verify)
    save(folder / 'summary.csv', summary, verify)
    details = []
    for src, rows in (('field',field),('duel',duels),('door',doors)):
        grouped = defaultdict(list)
        for r in rows:
            grouped[r['batch'],r['scene'],r['version']].append(r)
        for batch, scene in sorted({(b,s) for b,s,v in grouped}):
            for fieldname in rows[0]:
                if fieldname in ('version','batch','scene','run','row','seed','kind','ownerHp','mateHp'):
                    continue
                def sample(v):
                    for r in grouped[batch,scene,v]:
                        if r[fieldname]=='':
                            continue
                        value = n(r,fieldname)
                        if fieldname in {'attackDot','pushDot'}:
                            if value < -1:
                                continue
                        elif value < 0 and fieldname in {
                                'arrived','firstTarget','lastTarget','firstBite','firstPort','firstGap','firstTargetGap','biteGap',
                                'firstOwnerHit','firstClear','openTick','firstCellExit','brokenAt','conversionTick',
                                'firstFuse','remaining','portDistance','separation','blastGap','firstAfterTurn'}:
                            continue
                        if scene.endswith('HOME') and fieldname in ('arrived','seen') and value==0:
                            continue
                        yield value
                samples = [list(sample(v)) for v in VERSIONS]
                if not any(samples):
                    continue
                a,b = [stats.fmean(x) if x else None for x in samples]
                details.append(dict(source=src,batch=batch,scene=scene,metric=fieldname,
                    old_n=len(samples[0]),new_n=len(samples[1]),old=fixed(a),new=fixed(b),
                    delta=fixed(b-a) if None not in (a,b) else ''))
    save(folder / 'scenes.csv', details, verify)
    for row in summary:
        if row['key'] in ('open','air_port','rejoin','mix','restart','import','nudge_clear','outward',
                          'close_damage','charge_damage','mine','cart','cure_hits','reach'):
            print(row['key'], row['old'], '->', row['new'], row['unit'], row['new_n'])
    print('Verified' if verify else 'Wrote',len(summary),'summary metrics and',len(details),'per-scene means')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('folder', nargs='?', type=Path, default=HERE)
    parser.add_argument('--check', action='store_true', help='Verify the bundled tables without changing files')
    options = parser.parse_args()
    tables(options.folder, options.check)
