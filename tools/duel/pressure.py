"""Read a GuardLab recording without connecting a player or changing a round."""
import argparse
import csv
import json
import math
import re
from collections import defaultdict, deque
from pathlib import Path
from replay import LABELS, NAMES
from contact import Contact, describe, exchange, sight


def complete(path):
    # An incomplete live row may end in the middle of a UTF-8 character.
    with path.open("rb") as src:
        yield from csv.DictReader(b.decode("utf-8-sig") for b in src if b.endswith(b"\n"))


def position(player, wolf):
    """Same four geometric states as exchangePosition() in the viewer."""
    if not player.get("yaw") or not wolf.get("bodyWidth") or not wolf.get("bodyHeight"):
        return None
    x, y, z = [round(float(wolf[k]), 3)-round(float(player[k]), 3) for k in "xyz"]
    angle = math.radians(round(float(player["yaw"]), 2))
    w, h = [round(float(wolf[k]), 2) for k in ("bodyWidth", "bodyHeight")]
    pw = round(float(player.get("bodyWidth") or .6), 2)
    ph = round(float(player.get("bodyHeight") or 1.8), 2)
    eye = .4 if ph < 1 else 1.27 if ph < 1.57 or player.get("sneak") == "true" else 1.62
    rear = math.hypot(x, z) > .12 and z*math.cos(angle) - x*math.sin(angle) < 0
    # GuardLab 1.14.0 records the distance. Before TrailFang 3.63.0 it followed from both bodies.
    longer = [int(n) for n in re.findall(r"\d+", player.get("version") or "")[:2]] >= [3, 63]
    bite = float(wolf.get("biteReach") or (1.9 if longer else min(2.5, max(1.35, 1.05+(w+pw)*.5))))
    if wolf["los"] == "true" and math.hypot(x, y, z) <= bite+.0001:
        return 3 if rear else 2
    distance = math.hypot(max(0, abs(x)-w/2), max(0, abs(z)-w/2), max(0, y-eye, eye-y-h))
    return int(distance <= (4.5 if (player.get("hand") or "").endswith("_SPEAR") else 3))


class Formation:
    """One pass over simultaneous, measured sparring positions."""
    def __init__(self):
        self.tick = None
        self.members = {}
        self.ticks = self.opposite = self.crowded = self.pairs = 0
        self.uncovered = self.supported = 0

    def sample(self, tick, player, wolf, state):
        if tick != self.tick:
            self.finish()
            self.tick = tick
        pos = tuple(float(wolf[k])-float(player[k]) for k in "xyz")
        self.members[wolf["actor"]] = state, pos

    def finish(self):
        if len(self.members) >= 2:
            self.ticks += 1
            states = {s for s, _ in self.members.values()}
            self.opposite += 2 in states and 3 in states
            if 1 in states:
                if max(states) >= 2:
                    self.supported += 1
                else:
                    self.uncovered += 1
            near = [p for _, p in self.members.values() if math.hypot(*p) < 4]
            hits = sum(math.dist(p, q) < 1.05 for i, p in enumerate(near) for q in near[:i])
            self.pairs += hits
            self.crowded += hits > 0
        self.members.clear()

    def summary(self):
        self.finish()
        return dict(ticks=self.ticks, opposite=self.opposite, crowded=self.crowded,
                    pairs=self.pairs, uncovered=self.uncovered, supported=self.supported)


class Shake:
    """Consecutive measured intervals, including motion from impacts."""
    def __init__(self):
        self.last = None
        self.ticks = self.intervals = self.moving = self.pause = self.longest = 0
        self.travel = 0.

    def sample(self, tick, row):
        if row.get("shaking") != "true" or row.get("target") != "true" or row.get("sitting") != "false":
            self.last = None
            self.pause = 0
            return
        self.ticks += 1
        x, z = float(row["x"]), float(row["z"])
        if self.last and self.last[0] == tick-1:
            self.intervals += 1
            length = math.hypot(self.last[1]-x, self.last[2]-z)
            self.travel += length
            if length > .035:
                self.moving += 1
                self.pause = 0
            else:
                self.pause += 1
                self.longest = max(self.longest, self.pause)
        else:
            self.pause = 0
        self.last = tick, x, z

    def summary(self):
        return dict(ticks=self.ticks, intervals=self.intervals, moving=self.moving,
                    travel=round(self.travel, 2), longest=self.longest)


class Rush:
    """The first 45 ticks before contact, in a fixed horizontal frame."""
    def __init__(self):
        self.axis = None
        self.low = self.high = 0.0
        self.near = self.aim = self.measured = 0
        self.approach = True
        self.history = deque(maxlen=5)
        self.paired = {}

    def sample(self, tick, player, wolf, state):
        x, z = float(wolf["x"]), float(wolf["z"])
        dx, dz = x - float(player["x"]), z - float(player["z"])
        if self.approach and self.axis is None:
            radius = math.hypot(dx, dz)
            if radius > .01:
                self.axis = (tick, x, z, dz/radius, -dx/radius)
        if state >= 2:
            self.approach = False
            yaw = math.radians(float(player["yaw"]))
            if state == 3 and math.hypot(dx-.5*math.sin(yaw), dz+.5*math.cos(yaw)) <= .46:
                self.near += 1
        if self.approach and self.axis:
            start, ox, oz, tx, tz = self.axis
            if tick-start < 45:
                lateral = (x-ox)*tx + (z-oz)*tz
                self.low, self.high = min(self.low, lateral), max(self.high, lateral)
        # These positions are counterfactual traces, never client hit claims.
        # All three rays use the same current player and the same sample set.
        if self.history and tick != self.history[-1][0]+1:
            self.history.clear()
        self.history.append((tick, wolf))
        if player.get("pitch"):
            self.measured += 1
            now = int(sight(player, wolf)["aim"])
            self.aim += now
            if len(self.history) == 5:
                self.paired[tick] = (now, int(sight(player, self.history[1][1])["aim"]),
                                     int(sight(player, self.history[0][1])["aim"]))

    def summary(self, direct=()):
        data = dict(span=round(self.high-self.low, 2) if self.axis else None,
                    locked=self.near, aim=self.aim, measured=self.measured)
        if self.paired:
            def compare(samples):
                return dict(ticks=len(samples), current=sum(v[0] for v in samples),
                            earlier3=sum(v[1] for v in samples), earlier4=sum(v[2] for v in samples))
            data["alignment"] = compare(self.paired.values())
            data["onDirect"] = compare([self.paired[t] for t in direct if t in self.paired])
        return data


def sequence(events):
    """Consecutive positive direct hits on this wolf. A bite ends the chain."""
    best, current = [], []
    for tick, what in events:
        if what == "bite":
            current = []
        if what != "direct":
            continue
        if current and tick-current[-1] > 28:
            current = []
        current.append(tick)
        if len(current) > len(best):
            best = current
    return best


def recontacts(states, direct):
    """Track departures soon after a direct hit. Never bridge missing samples."""
    direct = set(direct)
    episodes = []
    last, state, struck, start = -2, None, None, None
    for tick, now in states.items():
        if tick != last+1:
            state = struck = start = None
        if tick in direct:
            struck = tick
        if now >= 2 and start is not None:
            episodes[-1]["back"] = tick
            episodes[-1]["gap"] = tick-start
            start = None
        if now < 2 and state in (2, 3) and struck is not None and tick-struck <= 4:
            start = tick
            episodes.append(dict(hit=struck, lost=tick, back=None, gap=None))
            struck = None
        state, last = now, tick
    return episodes


def analyse(path, lo=0, hi=None, detail=False, port=18765):
    recent, timeline = defaultdict(Contact), defaultdict(list)
    positions = defaultdict(dict)
    events = defaultdict(list)
    rush = defaultdict(Rush)
    shake = defaultdict(Shake)
    learned = set()
    formation = Formation()
    thorns = defaultdict(int)
    outs = {}
    result = dict(round=path.stem.removeprefix("round-"), version="", mode="", result="",
                  start=None, end=None, wolves={})
    player = final_damage = None
    for r in complete(path):
        tick, actor, event = int(r["tick"]), r["actor"], r["event"]
        if event == "end":
            result["result"] = r["cause"]
            if (r["cause"] == "패배" and final_damage and final_damage["tick"] == tick and
                    lo <= tick and (hi is None or tick <= hi)):
                result["finalDamage"] = final_damage
            continue
        if tick < lo or hi is not None and tick > hi:
            continue
        if event == "sample":
            if actor == "P":
                player = r
                result.update(version=r.get("version") or "", mode=r.get("mode") or "", end=tick)
                if result["start"] is None:
                    result["start"] = tick
            elif player and player["tick"] == r["tick"] and actor in NAMES:
                if result["mode"] in ("NEUTRAL", "OWNER") or (result["mode"]=="WILD" and r.get("target")!="true"):
                    continue
                if detail:
                    recent[actor].add(tick, player, r)
                shake[actor].sample(tick, r)
                state = position(player, r)
                if state is not None:
                    positions[actor][tick] = state
                    if result["mode"] == "DUEL":
                        formation.sample(tick, player, r, state)
                    if (r.get("loadout") or "").startswith("rush_"):
                        rush[actor].sample(tick, player, r, state)
                        if r["loadout"].startswith("rush_learn_"):
                            learned.add(actor)
        elif event == "ringout":
            outs[actor] = tick
        elif event == "damage" and float(r["damage"]) > 0:
            cause, _, source = r["cause"].rpartition("-")
            if actor == "P":
                final_damage = dict(tick=tick, kind=cause or r["cause"], source=source if cause else "",
                                    amount=float(r["damage"]))
            if source == "P" and actor in NAMES[1:] and cause in ("ENTITY_ATTACK","ENTITY_SWEEP_ATTACK"):
                events[actor].append((tick, "direct" if cause == "ENTITY_ATTACK" else "sweep"))
                if detail and cause == "ENTITY_ATTACK":
                    timeline[actor].append(recent[actor].event(tick, "direct"))
            elif actor == "P" and source in NAMES[1:] and cause == "ENTITY_ATTACK":
                events[source].append((tick, "bite"))
                if detail:
                    timeline[source].append(recent[source].event(tick, "bite"))
            elif actor == "P" and source in NAMES[1:] and cause == "THORNS":
                thorns[source] += 1
    for i, name in enumerate(NAMES[1:], 1):
        if name not in positions and name not in events and name not in outs and name not in thorns:
            continue
        states, hits = positions[name], events[name]
        groups = {key:[tick for tick, what in hits if key == what] for key in ("direct", "sweep", "bite")}
        counts = [0]*4
        for k in states.values():
            counts[k] += 1
        streak = sequence(hits)
        entry = dict(measured=sum(counts), outside=counts[0], exposed=counts[1],
                     contact=counts[2]+counts[3], rear=counts[3], direct=len(groups["direct"]),
                     sweeps=len(groups["sweep"]), bites=len(groups["bite"]), thorns=thorns[name], ringout=outs.get(name),
                     longest=streak, recovery=recontacts(states, groups["direct"]))
        longest, last = exchange(hits)
        entry.update(unanswered=longest, trailing=last)
        if shake[name].ticks:
            entry["shake"] = shake[name].summary()
        if name in rush:
            entry["rush"] = rush[name].summary(groups["direct"])
            if name in learned:
                entry["rush"]["learned"] = True
        if detail:
            entry["timeline"] = timeline[name]
        if streak and re.fullmatch(r"\d{13}", result["round"]):
            entry["link"] = (f'http://127.0.0.1:{port}/?pov=1&round={result["round"]}'
                             f'&tick={streak[-1]}&wolf={i}&zoom=4')
        result["wolves"][name] = entry
    group = formation.summary()
    if group["ticks"]:
        result["formation"] = group
    return result


def show(record, tail=8):
    if record["end"] is None:
        return "선택한 구간에 완성된 표본이 없습니다."
    lines = [f'{record["version"]}  {record["mode"]}  {record["start"]}~{record["end"]}틱  '
             f'{record["result"] or "진행 중"}']
    last = record.get("finalDamage")
    if last:
        reason = "낙하" if last["kind"] == "FALL" else last["kind"]
        if last["kind"] == "ENTITY_ATTACK" and last["source"] in NAMES[1:]:
            reason = LABELS[NAMES.index(last["source"])]+" 물기"
        lines.append(f'플레이어 마지막 피해 · {last["tick"]}틱 {reason} {last["amount"]:.2f}')
    if "formation" in record:
        f = record["formation"]
        lines.append(f'무리 동시 관측 {f["ticks"]}틱 · 앞뒤 동시 접촉 {f["opposite"]}틱 · '
                     f'근처에서 1.05칸 미만으로 모인 시간 {f["crowded"]}틱')
        lines.append(f'플레이어만 닿는 늑대가 있을 때 동료 접촉 {f["supported"]}틱 · '
                     f'아무도 못 닿은 시간 {f["uncovered"]}틱')
    for name, data in record["wolves"].items():
        label = LABELS[NAMES.index(name)]
        gap = [s["gap"] for s in data["recovery"] if s["gap"] is not None]
        pending = len(data["recovery"])-len(gap)
        line = (f'{label}  접촉 {data["contact"]}틱 중 후방 {data["rear"]}틱, '
                f'내 사거리만 {data["exposed"]}틱, 물기 {data["bites"]}회, '
                f'직격 {data["direct"]}회, 휩쓸기 {data["sweeps"]}회, '
                f'최장 연속 직격 {len(data["longest"])}회')
        if data.get("thorns"):
            line += f'  가시 반사 {data["thorns"]}회'
        if data["ringout"] is not None:
            line += f'  링아웃 {data["ringout"]}틱'
        lines.append(line)
        if "shake" in data:
            coat = data["shake"]
            lines.append(f'  전투 중 물 털기 {coat["ticks"]}틱 · 수평 이동 {coat["moving"]}/{coat["intervals"]}구간 '
                         f'{coat["travel"]}칸(밀림 포함) · 최장 정지 {coat["longest"]}틱')
        if "rush" in data:
            test = data["rush"]
            span = str(test["span"])+"칸" if test["span"] is not None else "미측정"
            mode = "학습 돌진" if test.get("learned") else "돌진"
            lines.append(f'  {mode} · 초반 좌우 폭 {span}, 후방 목표 근처 {test["locked"]}틱, '
                         f'조준선 교차 {test["aim"]}/{test["measured"]}틱')
            if "alignment" in test:
                for key, label in (("alignment", "연속 관측"), ("onDirect", "직격 시점")):
                    check = test[key]
                    if check["ticks"]:
                        lines.append(f'    {label} {check["ticks"]}건 · 조준선과 교차한 위치 '
                                     f'현재 {check["current"]}, 3틱 전 {check["earlier3"]}, '
                                     f'4틱 전 {check["earlier4"]}')
        if "timeline" in data:
            lines.append(f'  물기로 끊지 못한 직격 · 최장 {len(data["unanswered"])}회, 마지막 {len(data["trailing"])}회')
            lines.extend(describe(data["timeline"][-tail:]))
        if data["recovery"]:
            lines.append(f'  직격 직후 이탈 {len(data["recovery"])}회, 재접촉까지 최근 8건 {gap[-8:]}틱, '
                         f'재접촉 미확인 {pending}회')
        if data.get("link"):
            lines.append("  "+data["link"])
    lines.append("접촉은 거리와 늑대 시야 기준이며 직격과 물기는 피해가 기록된 경우만 셉니다.")
    if any("rush" in v for v in record["wolves"].values()):
        lines.append("좌우 폭은 구간 시작 방향 기준 첫 접촉 전 최대 45틱, 후방은 접촉 중 등 뒤 0.5칸 목표에서 수평 오차 0.46칸 이내입니다. 조준선 교차는 블록 가림을 제외한 추정입니다.")
    if any("alignment" in v.get("rush", {}) for v in record["wolves"].values()):
        lines.append("시선은 현재에 고정하고 늑대 위치만 바꿔 비교합니다. 이 값으로 화면 지연이나 명중 여부를 판정할 수 없습니다.")
    if any("timeline" in v for v in record["wolves"].values()):
        lines.append("직전 1틱의 조준선은 블록 가림을 제외한 추정입니다. 이동은 6틱 전부터 직전까지 줄인 중심 거리입니다.")
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--folder", type=Path, default=Path(__file__).resolve().parent / "runtime/plugins/GuardLab")
    parser.add_argument("--round", help="13-digit recording ID or 1-based round number (default latest)")
    parser.add_argument("--from-tick", type=int, default=0)
    parser.add_argument("--to-tick", type=int)
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--detail", action="store_true", help="include aim, terrain and approach at damage events")
    parser.add_argument("--tail", type=int, default=8, help="number of detail events per wolf in text output")
    parser.add_argument("--viewer-port", type=int, default=18765)
    args = parser.parse_args()
    if args.tail < 1 or not 1 <= args.viewer_port <= 65535:
        parser.error("invalid tail or viewer port")
    files = sorted(x for x in args.folder.glob("round-*.csv") if re.fullmatch(r"round-\d{13}\.csv", x.name))
    if not files:
        parser.error("no GuardLab rounds in the selected folder")
    if args.from_tick < 0 or args.to_tick is not None and args.to_tick < args.from_tick:
        parser.error("invalid tick interval")
    path = files[-1]
    if args.round:
        if not re.fullmatch(r"\d{1,13}", args.round):
            parser.error("invalid round")
        if len(args.round) == 13:
            path = args.folder / f"round-{args.round}.csv"
            if path not in files:
                parser.error("recording ID not found")
        elif 1 <= int(args.round) <= len(files):
            path = files[int(args.round)-1]
        else:
            parser.error("round number out of range")
    result = analyse(path, args.from_tick, args.to_tick, args.detail, args.viewer_port)
    print(json.dumps(result, ensure_ascii=False) if args.json else show(result, args.tail))


if __name__ == "__main__":
    main()
