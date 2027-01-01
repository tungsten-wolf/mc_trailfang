"""Follow local GuardLab CSV files. No network or client capture."""
import argparse
import csv
import math
import time
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parent / "runtime/plugins/GuardLab"
PACK_RULES = {
    "PACK_BITE": "교대 진입",
    "PACK_COVER": "다음 진입 대기",
    "PACK_SWAP": "동료 쪽으로 이탈",
    "PET_SCREEN": "주인을 문 늑대 막기",
    "STREAM_BITE": "얕은 물 돌파",
    "STREAM_EDGE": "물가 자리 잡기",
    "BANK_RESCUE": "물가 턱 내려가기",
    "BANK_HOLD": "벼랑 끝 피하기",
    "HOT_LINE": "마그마 왕복 경계",
}


def fluid(row):
    data = (row.get("fluid") or "").split("|")
    if len(data) != 7:
        return ""
    try:
        name, level, y, height, dx, dz, dy = data
        surface = int(y) + int(height)/1000
        flow = (int(dx)/1000, int(dy)/1000, int(dz)/1000)
    except ValueError:
        return ""
    label = "용암" if name == "LAVA" else "물"
    return f"{label} 레벨 {level} · 표면 Y {surface:.2f} · 흐름 XYZ " + "/".join(f"{n:+.2f}" for n in flow)


def decision(w):
    """Report the wolf's actual target separately from distance to the recorder."""
    rule = w.get("rule")
    label = PACK_RULES.get(rule)
    if label:
        age = w.get("ruleTicks")
        label += f" ({rule})" + (f" · {age}틱 경과" if age and age != "0" else "")
    if not w.get("combatState"):
        return label or ""
    phases = {"PAUSED":"일시 정지","TRANSFER":"이동 중","SITTING":"앉음","HELD":"이동 제한",
              "ESCAPE":"위험 회피","RETREAT":"후퇴","INTERCEPT":"크리퍼 저지","DODGE":"투사체 회피",
              "REFLEX":"회피 기동","DIVE":"잠수","RETURN":"복귀","KITE":"거리 벌리기","ASSIST":"동료 지원",
              "RESTRICTED":"교전 제한","POST":"자리 지킴","COUNTER":"반격","URGENT":"긴급 호위",
              "ENGAGE":"교전","GUARD":"호위 대기","FOLLOW":"따라가기","IDLE":"대기"}
    routes = {"AIR":"공중 이동","SEARCH":"탐색 중","SHARED":"공유 경로","ROUTE":"우회 경로","PATH":"일반 경로"}
    moves = {"START":"첫걸음","PENDING":"경로 대기 중 접근","WALK":"걸어서 접근","BRAKE":"보폭 줄이기","SPACE":"간격 유지",
             "ANGLE":"옆으로 접근","EVADE":"비켜서기","LEAP":"도약","CONTACT":"접촉"}
    bites = {"ATTEMPT":"물기 시도","PASS":"공격권 양보","TAKE":"공격권 인수","WAIT":"물기 대기","IMMUNE":"피격 보호 대기"}
    defense = {"SIDE":"옆으로 피하기","PASS_OWNER":"주인 곁으로 빠져나가기","AXIS":"공격 범위 벗어나기",
               "RESTART":"재접근 경계","RETURNING":"이전 상대 경계","HOLD":"추격자 거리 유지",
               "EXIT":"막다른 길에서 탈출","STAND":"구석에서 맞서기","RESCUE":"추격 중 긴급 구조",
               "SPEAR":"창날 옆으로 피하기","INSIDE":"창끝 안쪽 유지","PULL":"창 돌진 유도",
               "FLANK":"창 옆으로 접근","PRESS":"물러나는 피글린에 붙기",
               "RUN_WITH":"창과 나란히 달리기","DROP":"낙하하는 창 피하기",
               "OPENING":"창을 내린 틈에 옆으로 붙기"}
    notes = [phases.get(w["combatState"], w["combatState"]), routes.get(w.get("routeState"))]
    for field, age, table in (("entryMove","entryAge",moves),("biteAction","biteAge",bites),
                              ("defenseMove","defenseAge",defense)):
        if w.get(field) in table:
            before = w.get(age)
            notes.append(table[w[field]] + (f"({before}틱 전)" if before and before != "0" else ""))
    if rule:
        notes.append(label or rule)
    if w.get("quarry"):
        notes.append("표적 " + w["quarry"])
    if w.get("targetGap"):
        notes.append(f'거리 {float(w["targetGap"]):.2f} / {float(w["biteReach"]):.2f}칸'
                     if w.get("biteReach") else "거리 " + w["targetGap"])
    if w.get("targetSight") in ("false", "true"):
        notes.append("표적 보임" if w["targetSight"] == "true" else "표적 시야 막힘")
    if w.get("closingSpeed"):
        notes.append(f'접근 속도 {float(w["closingSpeed"]):+.2f}칸/틱')
    if w.get("chargeAim"):
        aim = {"OWNER":"주인", "SELF":"자신", "PACK":"동료", "OTHER":"다른 개체", "NONE":"없음"}
        notes.append("돌진 표적 " + aim.get(w["chargeAim"], "?"))
        if w.get("chargeFocus") == "OTHER":
            notes.append("다른 상대와 교전 중")
    if w.get("spearSpeed") and w.get("spearBonus"):
        notes.append(f'창 방향 상대속도 약 {float(w["spearSpeed"]):.1f}칸/초 · 명중 시 예상 추가 피해 {float(w["spearBonus"]):.0f}')
        if w.get("defenseMove") == "INSIDE" and w.get("spearRoom") and float(w["spearRoom"]) > 0:
            notes.append(f'창 최소 사거리 안쪽 약 {float(w["spearRoom"]):.2f}칸')
    if w.get("targetHp"):
        notes.append(f'표적 HP {float(w["targetHp"]):.1f}')
    return " · ".join(filter(None, notes))


def report(rows):
    samples = [r for r in rows if r["event"] == "sample"]
    if not samples:
        return "첫 표본 대기 중"
    tick = int(samples[-1]["tick"])
    now = {r["actor"]:r for r in samples if int(r["tick"]) == tick}
    if "P" not in now:
        return "표본 수신 중"
    p = now.pop("P")
    damage = [r for r in rows if r["event"] == "damage" and float(r["damage"]) > 0]
    strikes = sum(r["actor"] != "P" and r["cause"] in
                  ("ENTITY_ATTACK-P","ENTITY_SWEEP_ATTACK-P") for r in damage)
    bites = sum(r["actor"] == "P" and r["cause"] in
                ("ENTITY_ATTACK-RED","ENTITY_ATTACK-BLUE","ENTITY_ATTACK-YELLOW","ENTITY_ATTACK-GREEN")
                for r in damage)
    role={"WILD":"야생집","OWNER":"주인 관찰","NEUTRAL":"중립 관찰","DUEL":"경비 대련","RAID":"습격 막기"}.get(p.get("mode"))
    status = [p.get("version") or "", role, "물속" if p.get("water")=="true" else "",
              "방어 중" if p.get("blocking")=="true" else "",
              p.get("active") if p.get("active")!="-" else "", p.get("hand") or "", fluid(p)]
    out = [r["actor"] for r in rows if r["event"]=="ringout"]
    if out:
        status.append("링아웃 "+", ".join(out))
        for actor in out:now.pop(actor,None)
    if p.get("reputation"):
        status.append("평판 "+p["reputation"]+" "+(p.get("response") or ""))
    if p.get("crystals"):
        status.append(f'엔드 수정 {len(p["crystals"].split("~"))}개')
    if p.get("hook"):
        status.append("낚싯바늘 "+(p.get("hooked") or "던짐"))
    lines = [f'{tick}틱   체력 {float(p["hp"]):.1f}   물림 {bites}   타격 {strikes}   '+
             ' · '.join(filter(None,status))]
    for name, w in now.items():
        distance = math.sqrt(sum((float(p[k])-float(w[k]))**2 for k in "xyz"))
        flags = [label for key,label in (("target","표적 유지"),("water","물속"),("sitting","앉음"),
                  ("retreat","후퇴"),("returning","복귀"),("path","경로 있음"),("evading","회피"),
                  ("escape","탈출 목표"),("submerged","잠수"),("lava","용암")) if w.get(key)=="true"]
        if w.get("seatOrder") in ("true","false"):
            flags.append("앉기 지시 켜짐" if w["seatOrder"]=="true" else "앉기 지시 꺼짐")
            if w["sitting"]!="true":flags.append("일어선 자세")
        if w["target"]=="false" and not w.get("quarry"):
            flags.append("표적 해제")
        if w.get("ground")=="false" and w["water"]!="true":
            flags.append("미접지")
        if float(w.get("fireTicks") or w.get("fire") or 0)>0:
            flags.append("발화")
        for k,label in (("biteWait","물기 대기"),("rest","회복 대기")):
            if int(w.get(k) or 0)>0:
                flags.append(f"{label} {w[k]}틱")
        if w["los"]=="false":
            flags.append("나와 시야 단절" if w.get("combatState") else "시야 단절")
        if w["post"]=="false":
            flags.append("경비 위치 없음")
        observed={"SPACE":"가두기 회피","AIR":"숨 쉴 곳으로 이동","BANK":"물에서 발판으로 이동","BEND":"수면 우회",
                  "HEAT":"용암 옆 이탈","GAP":"좁은 틈 통과","EDGE":"턱 안쪽 복귀","SHELF":"얕은 물 탈출"}
        if w.get("observed")=="SPACE" and w.get("sitting")=="true":
            flags.append("가두기 회피 종료")
        elif w.get("observed") in observed:
            flags.append(observed[w["observed"]])
            if w.get("bankExit"):
                flags.append("발판 "+" / ".join(f"{float(v):.2f}" for v in w["bankExit"].split("|")))
            elif w.get("observedAt"):
                flags.append("목표 "+" / ".join(f"{float(v):.2f}" for v in w["observedAt"].split("|")))
        if water:=fluid(w):
            flags.append(water)
        if w.get("blast") and w.get("blastEnemy") and w.get("blastSelf"):
            policy="접근 허용" if w["blast"]=="PASS" else "회피 유지"
            flags.append(f'폭발 {policy} (나 {float(w["blastEnemy"]):.1f} / 늑대 {float(w["blastSelf"]):.1f})')
        if w.get("armor"):
            flags.append("갑옷 "+w["armor"])
        if w.get("feet") and w["feet"]!="AIR":
            flags.append("발 위치 "+w["feet"])
        if w.get("escapePos") and w.get("path")=="false":
            flags.append("경로 없음")
        height=float(p["y"])-float(w["y"])
        lines.append(f'{name:7}  {distance:5.1f}m   ΔY {height:+4.1f}   HP {float(w["hp"]):4.1f}   {" · ".join(flags)}')
        note = decision(w)
        if note:
            lines.append("         " + note)
    attacks = [r for r in rows if r["event"] == "mobBite" and float(r["damage"]) > 0]
    if attacks:
        last = attacks[-1]
        lines.append(f'몹 물기 {len(attacks)}회 · 최근 {last["tick"]}틱 {last["actor"]} → {last["cause"]} · 피해 {float(last["damage"]):.2f}')
    impacts = [r for r in rows if r["event"] in ("mobBite", "damage") and r.get("targetGap")]
    if impacts:
        impact = impacts[-1]
        name = impact["actor"] if impact["event"] == "mobBite" else impact["cause"].rsplit("-",1)[-1]
        distance = f'{float(impact["targetGap"]):.3f}'
        if impact.get("biteReach"):
            distance += f' / {float(impact["biteReach"]):.2f}'
        lines.append(f'최근 적중 순간 {impact["tick"]}틱 · {name} → {impact["quarry"]} · 거리 {distance}칸')
    if damage:
        lines.append("최근 피해   "+" / ".join(f'{r["tick"]} {r["actor"]} {r["cause"]} {float(r["damage"]):.2f}' for r in damage[-3:]))
    if rows[-1]["event"]=="end":
        lines.append(rows[-1]["cause"]+" · 종료 직전 표본")
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--folder", type=Path, default=ROOT)
    parser.add_argument("--once", action="store_true")
    args = parser.parse_args()
    folder = args.folder
    previous = None
    while True:
        latest = max(folder.glob("round-*.csv"), default=None)
        message = "대련 시작 대기 중"
        if latest:
            with latest.open(encoding="utf8",errors="replace") as f:
                rows = [r for r in csv.DictReader(line for line in f if line.endswith("\n")) if None not in r.values()]
            message = latest.name+"\n"+report(rows)
            if time.time()-latest.stat().st_mtime > 3 and (not rows or rows[-1]["event"]!="end"):
                message += "\n기록 갱신 중단 또는 경기 종료"
        if message != previous:
            if sys.stdout.isatty():
                print("\033[2J\033[H", end="")
            print(message,flush=True)
            previous = message
        if args.once:
            break
        time.sleep(1)


if __name__ == "__main__":
    main()
