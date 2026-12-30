"""Generate a portable Korean report with all trajectories, not selected examples."""
from __future__ import annotations
import argparse
import base64
from collections import defaultdict, Counter
import gzip
import json
from pathlib import Path
import statistics
import charts
import archive_check
import events
import posts
import wild_charts
from verify import (HERE, BEFORE, AFTER, OFF, MODES, SWIM, COURSES, HEADERS, KIT, EXTRA, check, sha,
                    read, key, unique, metrics, paired, audit_tracks, info, arrive, expected, natural_exit)

V = (BEFORE, AFTER)
LABELS = {
    'cove':'벽 옆의 대각선 턱', 'shore': '물가와 추종', 'banks':'장애물이 있는 물가', 'shoal':'6·12마리 수영',
    'cliff':'절벽의 굽은 길', 'ravine':'협곡과 틈', 'rims':'좁은 길과 합류 뒤', 'climb':'무리가 오르는 절벽', 'perch':'턱 앞의 좁은 발판', 'shelf':'계단 옆으로 미끄러질 때',
    'crest':'고갯마루의 무리', 'skid':'착지 직후의 미끄러짐',
}
TITLES = {
    'cove': {a+b:depth+'_'+way for a,depth in [('shoal','한_칸_깊이'),('pool','네_칸_깊이')]
             for b,way in zip('eastnorth eastsouth westnorth westsouth northeast northwest southeast southwest'.split(),
                              '동쪽_뒤_북쪽 동쪽_뒤_남쪽 서쪽_뒤_북쪽 서쪽_뒤_남쪽 북쪽_뒤_동쪽 북쪽_뒤_서쪽 남쪽_뒤_동쪽 남쪽_뒤_서쪽'.split())},
    'shore': dict(zip('near shallow deep below slab step notch overhang right current moving crowd pool island stairs fence'.split(),
        '가까운_강변 얕은_물 깊은_물 수중_출발 반블록 높은_턱 왼쪽_출구 돌출부 오른쪽_출구 역류 걷는_주인 세_마리 주인도_물속 섬 계단 울타리'.split())),
    'banks': dict(zip('lip high lateral crowded rim shelves under low mouth alcove quay jetty posts eddy against skew'.split(),
        '바로_앞_턱 높은_벽 측면_경사 붐비는_경사 얕은_턱 잠긴_반블록 지붕_아래 낮은_천장 벽_옆_출구 오목한_수로 높은_부두 부두_아래 울타리_끝 물살과_울타리 맞물살 옆_물살'.split())),
    'cliff': dict(zip('flat corner switch reverse ledge zigzag rise drop brake posts bend run slabs brush close dogleg'.split(),
        '넓은_길 직각_회전 되돌아가기 느린_반전 벽_옆 굽이 오르막 내리막 급정지 울타리 넓은_굽이 전력_질주 반블록 풀숲 무리_통행 두_번_회전'.split())),
    'ravine': dict(zip('stairs plunge brink inside snake crescent diagonal carpet turnstep jump dropbend stepgap trench slivers wet slick'.split(),
        '계단 급경사 바깥쪽_발판 안쪽_발판 연속_굽이 단차와_굽이 대각선 양탄자 회전_오르막 두_번의_점프 회전_내리막 턱과_틈 두_칸_틈 반블록_구간 물웅덩이 푸른얼음'.split())),
    'skid': {a+b:str(n)+'칸_아래_'+shift for n,a in enumerate(('two','three','four','five'),2)
              for b,shift in [('light','발끝_걸침'),('slow','느리게'),('fast','빠르게'),('wide','바깥으로')]},
    'crest': {a+b+c:grade+'_'+turn+'_'+width for a,grade in [('lip','3칸_턱'),('deep','4칸_턱')]
              for b,turn in [('in','안쪽'),('out','바깥쪽')]
              for c,width in [('close','좁은_길'),('mid','보통'),('open','넓은_길'),('file','줄지어_출발')]},
    'shelf': {a+b:str(n)+'칸_아래_'+shift for n,a in enumerate(('one','two','three','four'),1)
              for b,shift in [('grip','정면_착지'),('slide','바깥쪽_착지'),('lean','옆으로_기울기'),('in','안쪽_착지')]},
    'perch': {a+b:purpose+'_'+width for a,purpose in [('wait','정지'),('move','전진'),('turn','굽이'),('pad','아래_받침')]
              for b,width in [('toe','5mm'),('thin','7cm'),('broad','18cm'),('in','전부_지지')]},
    'climb': dict(zip('climb stacked back crest switchback winding edge landings icy glacier rough cut pinch fence arch saddle'.split(),
        '한_칸_오르막 가파른_오르막 회군 정상_정지 회전하고_회군 두_번_돌기 넓은_굽이 중간_쉼터 빙판_회군 빙판_굽이 울퉁불퉁한_길 급회군 좁은_병목 울타리_굽이 돌문_아래 고갯길'.split())),
    'rims': dict(zip('open thin rimice packturn springturn displaced spring lower liprail drip turnback panic flood ramps beam wire'.split(),
        '열린_다락문 낮은_막대 빙판_모서리 무리_회군 점프_뒤_회전 낮은_다락문 달리며_점프 계단_옆_다락문 양옆_다락문 계단_옆_엔드_막대 빙판_회군 급회군 잠긴_다리 턱_넘기 가로_엔드_막대 이어진_철창'.split()))
}
TITLES['shoal']=TITLES['banks']


def title(mode, test):
    return TITLES[mode][test].replace('_',' ')


def js(v):
    return json.dumps(v, ensure_ascii=False, separators=(',',':')).replace('</','<\\/')


def compact(v):
    return base64.b64encode(gzip.compress(js(v).encode(), compresslevel=5,mtime=0)).decode('ascii')


def strip(row):
    return {k:int(v) for k,v in row.items() if k not in ('test','repeat','slot','n')}


def trajectory(row):
    flags = sum(int(row[k]) << i for i,k in enumerate(
        ('wet','land','path','follow','retreat','wetRoute','air','planned')))
    flags |= int(row.get('sitting',0)) << 8
    return [*(int(row[k]) for k in ('x','y','z','dx','dy','dz')),flags,
            int(row['port']),int(row['fall']),row['trek']]


def identity(v):
    return [int(v[t]) for t in ('px','py','pz')]


def course(data, maps, mode):
    points = defaultdict(lambda:[{},{}])
    def collect(k, r, track):
        test, rep, slot = k
        group = points[test,rep][side]
        if slot == 0:group['p'] = [identity(v) for v in track]
        group[slot] = [trajectory(v) for v in track]
    frames = 0
    tables = []
    for side, v in enumerate(V):
        if mode == 'post':
            _, summary = posts.observed(data, v, collect)
            for obs in summary.values():
                obs.pop('start')
                obs['goal'] = obs['returned']
            frames += 260 * len(summary)
        else:
            summary = unique(read(data,v,mode), key)
            frames += audit_tracks(data,v,mode,summary,collect)
        tables.append(summary)
    assert tables[0].keys() == tables[1].keys()
    rates = [info(data,v,mode)['rate'] for v in V]
    assert rates[0] == rates[1]
    trials = []
    aligned = 0
    by = {}
    layout_mode = 'banks' if mode == 'post' else mode
    kind = 'water' if layout_mode in SWIM else 'land'
    for (test, rep), group in points.items():
        n = len(group[0])-1
        traces = [[s['p'],*[s[i] for i in range(n)]] for s in group]
        identical = group[0]['p']==group[1]['p']
        aligned += int(identical)
        stats = []
        for slot in range(n):
            k = test,rep,slot
            pair = [r[k] for r in tables]
            assert all(int(p['n'])==n for p in pair)
            stats.append([strip(p) for p in pair])
        layout = charts.label(layout_mode,test,rep)
        assert layout in maps
        trials.append(dict(m=mode,s=test,r=rep,n=n,h=kind,t=title(layout_mode,test),g=layout,same=identical,
                          stats=stats,tr=compact(traces)))
    for test in TITLES[layout_mode]:
        pair = [{k:r for k,r in t.items() if k[0]==test} for t in tables]
        by[test] = dict(title=title(layout_mode,test),**paired(*pair))
    brief = paired(*[{k:r for k,r in t.items() if k[0]!='pool'} for t in tables])
    if mode == 'post':
        for side, t in enumerate(tables):
            brief['goals'][side].update(posts.summarize(t.values()))
            brief['goals'][side]['wet'] = sum(x['wetTicks'] for x in t.values())
            assert brief['goals'][side]['reached']==brief['goals'][side]['reachedOnFoot']
    brief.update(title='경비 자리 복귀' if mode=='post' else LABELS[mode], detail=by, frames=frames, aligned=aligned, count=len(points), rate=rates[0])
    return trials, brief


def other(data):
    kits = {}
    for index, v in enumerate((*V,OFF)):
        for r in read(data,v,'armor'):
            key = r['kind']
            if key not in kits:kits[key] = dict(event=r['event'],extra=key in EXTRA,table={})
            rec = kits[key]['table'].setdefault(r['kit'],[])
            assert len(rec)==index
            rec.append([int(r['healthLoss']),int(r['wear'])])
    trials = defaultdict(list)
    for v in V:
        for r in read(data,v,'trial'):
            trials[r.pop('test')].append(r)
    seats = list(read(data,AFTER,'recall'))
    return dict(kits=kits,kitOrder=KIT, trial=trials, recall=seats)


def field_events():
    pair=events.read()
    impact={name:{k:[int(p['impact'][name,k]['loss']) for p in pair]for k in KIT}
            for name in events.IMPACTS}
    source={name:[int(p['origin'][name]['hit']) for p in pair]for name in ('normal','ominous','ordinary')}
    return dict(impact=impact,source=source)


def build(data, out, chart_folder=charts.FOLDER, archive=archive_check.DEFAULT, *,
          field=wild_charts.natural.DATA, seeds=wild_charts.natural.SEEDS, actual=True, guards=posts.DEFAULT,
          repeats=wild_charts.revisit.ROOT):
    check(data,MODES,False)
    cases = []
    sums = {}
    maps = charts.load(chart_folder)
    for mode in COURSES:
        trials, summary = course(data,maps,mode)
        print(mode,summary['frames'], 'frames', summary['aligned'], '/',len(trials),'identical owner tracks', flush=True)
        sums[mode] = summary
        cases.extend(trials)
    assert {r['g'] for r in cases} == maps.keys()
    if guards is not None:
        trials,summary = course(guards,maps,'post')
        cases.extend(trials)
        sums['post'] = summary
        print('post',summary['frames'],'frames',summary['count'],'pairs',flush=True)
    if field is not None:wild_charts.add(field,compact,maps,cases,sums,seeds)
    if repeats is not None:wild_charts.repeats(compact,maps,cases,sums,repeats)
    doc = dict(archive=archive_check.load(archive),releases=V,digest=[expected(v) for v in V], modes=sums, cases=cases,
               actual=field_events() if actual else None,
               maps={k:compact(v) for k,v in maps.items()}, **other(data))
    src = (HERE/'checks.html').read_text(encoding='utf8')
    assert src.count('/*PAPER_MEASUREMENTS*/') == 1
    out.parent.mkdir(parents=True,exist_ok=True)
    out.write_text(src.replace('/*PAPER_MEASUREMENTS*/',js(doc)),encoding='utf8',newline='\n')
    print(out.name, out.stat().st_size,'bytes,', len(cases),'pairs, sha256',sha(out))


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('html',type=Path)
    p.add_argument('--data',type=Path,default=HERE/'paper')
    p.add_argument('--maps',type=Path,default=charts.FOLDER)
    p.add_argument('--archive',type=Path,default=archive_check.DEFAULT)
    a=p.parse_args()
    build(a.data,a.html,a.maps,a.archive)
