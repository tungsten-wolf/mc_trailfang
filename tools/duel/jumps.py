"""Pair actual Paper jump events with continuous samples from the same wolf."""
import argparse
import json
import math
from pathlib import Path
from pressure import complete


def read(rows):
    pending, events, hits = {}, [], {}
    instrument = ''
    ended = False
    for row in rows:
        tick, actor, kind = int(row['tick']), row['actor'], row['event']
        if kind == 'end':
            ended = True
            break
        if actor == 'P':
            instrument = row.get('instrument') or instrument
            continue
        active = pending.get(actor)
        if kind == 'damage' and float(row['damage'] or 0) > 0:
            hits[actor] = tick
            if active is not None:
                active['damage'] = True
        if kind == 'jump':
            if active is not None:
                active['state'] = 'overlap'
            origin = [float(row[k]) for k in 'xyz']
            pad = [float(row['goal'+k]) for k in 'XYZ'] if row['cause']=='JUMP_WITH_PAD' else None
            active = dict(wolf=actor, tick=tick, origin=origin, pad=pad, state='pending',
                          damage=hits.get(actor)==tick, air=False, last=tick-1, highest=0.)
            pending[actor] = active
            events.append(active)
        if active is None or kind!='sample':
            continue
        if tick != active['last']+1:
            active['state'] = 'gap'
        elif row.get('water') == 'true' or row.get('lava') == 'true':
            active['state'] = 'fluid'
        else:
            at = [float(row[k]) for k in 'xyz']
            rise = at[1] - active['origin'][1]
            active['highest'] = max(active['highest'],round(rise,3))
            if row['ground']=='false':
                active['air'] = True
            elif active['air'] and row['ground']=='true':
                active.update(state='landed', at=at, support=row['support'], rise=round(rise,3), end=tick)
                if active['pad'] is not None:
                    x,y,z = active['pad']
                    active['horizontalError'] = round(math.hypot(at[0]-x,at[2]-z),3)
                    active['heightError'] = round(at[1]-y,3)
            elif tick-active['tick']>=2:
                active['state'] = 'no_air'
        active['last'] = tick
        if active['state']!='pending':
            del pending[actor]
    if ended:
        for event in pending.values():
            event['state'] = 'round_end'
    return instrument, events


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('path', type=Path, nargs='?')
    ap.add_argument('--json', action='store_true')
    args = ap.parse_args()
    folder = Path(__file__).resolve().parent / "runtime/plugins/GuardLab"
    path = args.path or max(folder.glob('round-*.csv'),default=None)
    if not path or not path.is_file():
        ap.error('no GuardLab recording')
    version, events = read(complete(path))
    if args.json:
        print(json.dumps(dict(file=path.name,instrument=version,jumps=events), ensure_ascii=False))
        return
    if not events and version not in ('1.9.6','1.9.7','1.9.8','1.9.9','1.10.0','1.11.0','1.12.0','1.13.0','1.14.0','1.15.0','1.16.0','1.17.0','1.18.0'):
        print('이 기록은 점프 이벤트를 수집하지 않았습니다.')
        return
    for e in events:
        label = '착지점 지정' if e['pad'] else '일반'
        outcome = e['state']
        if outcome=='landed':
            floor = "접지(중심 아래 공기)" if e['support']=="AIR" else e['support']
            outcome = f"{e['end']}틱 {floor} 높이 변화 {e['rise']:+.3f}"
            if e['pad']:
                outcome += f" 목표와 수평 차이 {e['horizontalError']:.3f}, 높이 차이 {e['heightError']:+.3f}"
        if e['damage']:
            outcome += ' 피해 발생'
        print(f"{e['tick']}틱 {e['wolf']} {label}  {outcome}")
    print(f"점프 {len(events)}회, 착지점 지정 {sum(bool(e['pad']) for e in events)}회, "
          f"공중과 착지 모두 확인 {sum(e['state']=='landed' for e in events)}회")


if __name__ == '__main__':
    main()
