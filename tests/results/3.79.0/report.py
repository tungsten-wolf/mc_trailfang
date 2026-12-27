"""Make the offline Korean report from the verified CSVs. Only the Python standard library is required."""
import argparse
import csv
import html
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parent
VERSIONS = ("3.78.0", "3.79.0")


def read(name):
    with (ROOT / name).open(encoding="utf8", newline="") as f:
        return list(csv.DictReader(f))


def render():
    all_rows = read("summary.csv")
    records = {(r["version"], r["group"], r["scene"]): r for r in all_rows}

    def totals(groups, column, scenes="", exclude=""):
        return [sum(int(r[column]) for r in all_rows if r["version"] == v and r["group"] in groups.split()
                    and (not scenes or r["scene"] in scenes.split()) and r["scene"] not in exclude.split())
                for v in VERSIONS]

    def value(group, scene, key):
        return [int(float(records[v, group, scene][key] or 0)) for v in VERSIONS]

    def row(label, both, total, unit, note):
        a, b = both
        return (f'<tr><th scope="row">{html.escape(label)}<small>{note}</small></th>'
                f'<td>{a:,}{unit}</td><td><b>{b:,}{unit}</b></td><td>{total}</td></tr>')

    safe = totals("Park", "arrivals", exclude="CLOSED TOOWIDE HIGH")
    hits = totals("Live", "struck")
    guards = value("More", "SIEGED", "ownerHits")
    travel = [
        row("옆으로 번진 용암에 들어간 판", value("Heat","SPLASH","inLava"), "16판", "판", "실제 용암 전파"),
        row("이륙 뒤 위험이 생겨도 직접 통과", totals("Change Broken","arrivals"), "240판", "판", "불·용암·붕괴·벽, 대체 발판 있음"),
        row("이륙 뒤 불이 붙은 판", totals("Change Broken","burnt"), "240판", "판", "같은 시험의 화상 여부"),
        row("넘을 수 있는 턱과 틈 직접 통과", safe, "352판", "판", "22개 코스, 순간이동 전 도착"),
        row("겉날개를 입었을 때 첫 합류",value("Wings","WINGS","meanFirstPort"),"12판","틱","평지에서 뒤처진 조건의 평균"),
        row("겉날개 없이 첫 합류",value("Wings","PLAIN","meanFirstPort"),"12판","틱","같은 조건, 보통 복귀"),
        row("불안정한 착지",totals("Wings","unsafe"),"324판","회","정해 둔 안전 지점 밖의 착지"),
        row("활강 중 언로드된 늑대의 합류",value("Glide","UNLOADED","arrivals"),"10판","판","발판 제공 후 같은 개체 확인"),
        row("벽 너머 좀비전의 주인 피격",guards,"20판","회","좀비가 스스로 공격한 110틱"),
        row("벽 너머 좀비전의 합류",value("More","SIEGED","arrivals"),"20판","판","같은 전투에서 벽 통과"),
        row("주인에게 전달된 알림",totals("Sound","helped","COAT COATIRON PLEA"),"36판","회","32칸 거리에서 갑옷 파손과 울음"),
        row("동료를 먼저 선택",value("Pack","TPLATE","helped"),"16판","판","주인 체력 10/20, 다이아몬드 갑옷"),
        row("주인 호위를 먼저 선택",value("Pack","TBARE","guard"),"16판","판","같은 체력에서 주인 갑옷만 제거"),
    ]
    live = []
    for group, scene, title in [
            ("Live","ARCHER","스켈레톤"), ("Live","RAIDER","약탈자"), ("Live","FIRESTORM","블레이즈"),
            ("Live","HOMING","셜커"), ("Live","CROSSFIRE","스켈레톤 둘"),
            ("Followup","RAIDER","약탈자"), ("Followup","CROSSFIRE","스켈레톤 둘")]:
        cur = {"group":group, "labelKey":scene, "label":title, "n":int(records[VERSIONS[0], group, scene]["n"])}
        for col in ("struck","shots","ownerHits","bites","wolfHits","arrivals"):
            cur[col] = value(group, scene, col)
        live.append(cur)
    heat = {(r["version"], r["scene"], r["placedAt"]): r for r in read("heat-checks.csv")}

    def heat_cells(cases, tick="ALL"):
        cells = []
        for scene, key in cases:
            old, new = (heat[v, scene, tick][key] for v in VERSIONS)
            cells.append(f"<td>{old} → <b>{new}</b></td>")
        return "".join(cells)

    burns = []
    for scene, title in [
        ("DRIFTING", "번지는 쪽으로 걷기"), ("SPILL", "두 칸 옆에서 번짐"), ("SPLASH", "바로 옆에서 번짐"),
        ("TRICKLE", "옆에 얕은 용암 배치"), ("FALLING", "위에서 쏟아짐"), ("FOOTSTEP", "내딛는 곳에 배치"),
        ("UNDERFOOT", "발밑에 직접 배치"), ("RUNFIRE", "달리는 길에 불 배치"), ("RUNFLOW", "달리는 길에 용암 배치")]:
        n = heat[VERSIONS[0], scene, "ALL"]["n"]
        values = heat_cells([(scene, key) for key in ("burnt", "instant", "burntWithoutInstant", "maxLavaTicks")])
        burns.append(f'<tr><th scope="row">{title}<small>각 {n}판</small></th>{values}</tr>')
    timing = []
    for tick in range(3, 10):
        values = heat_cells([(scene, key) for scene in ("RUNFIRE", "RUNFLOW")
                             for key in ("burnt", "burntWithoutInstant")], str(tick))
        timing.append(f'<tr><th scope="row">출발 {tick}틱째</th>{values}</tr>')

    choices = []
    # The values below describe the setup from TriageLane. The decisions
    # themselves must come from the actual runs for each released JAR.
    for scene, title, hp, gear, focus in [
            ("TBARE","주인 맨몸", [10,14,40], ["맨몸","맨몸","맨몸"], [0,1]),
            ("TPLATE","주인 갑옷 착용", [10,14,40], ["다이아몬드 갑옷","맨몸","맨몸"], [0,1]),
            ("TCOAT","동료도 갑옷 착용", [10,14,40], ["다이아몬드 갑옷","온전한 갑옷","맨몸"], [0,1]),
            ("TFRAY","동료 갑옷 내구도 1", [10,14,40], ["다이아몬드 갑옷","내구도 1","맨몸"], [0,1]),
            ("TABSORB","동료 흡수 체력", [10,14,40], ["다이아몬드 갑옷","흡수 체력 +14","맨몸"], [0,1]),
            ("TDANGER","주인 위급", [5,10,40], ["맨몸","맨몸","맨몸"], [0,1]),
            ("TALONE","동료만 피격", [20,10,40], ["맨몸","맨몸","맨몸"], [1]),
            ("TSELF","지원 늑대도 피격", [20,10,18], ["맨몸","맨몸","맨몸"], [1,2]),
            ("TARMED","지원 늑대 갑옷 착용", [20,10,18], ["맨몸","맨몸","온전한 갑옷"], [1,2]),
            ("TLOW","지원 늑대 위급", [20,10,8], ["맨몸","맨몸","맨몸"], [1,2])]:
        decisions = [value("Pack",scene,key) for key in ("guard","helped","self")]
        n = value("Pack",scene,"n")
        if n != [16,16]:
            raise ValueError("Unexpected pack size for "+scene)
        decisions.append([n[i]-sum(col[i] for col in decisions) for i in (0,1)])
        if min(min(col) for col in decisions) < 0:
            raise ValueError("Multiple targets for one wolf")
        choices.append(dict(scene=scene,title=title,hp=hp,gear=gear,focus=focus,counts=decisions))

    buckets = []
    duel = {(r["version"], r["batch"], r["scene"]): r for r in read("regression.csv")}
    for batch, prefix in (("bucket", "경비"), ("bucket-follow", "추종")):
        checks = [("pour", "평지"), ("splash", "물가"), ("bluff", "평지에서 겨누기만 함")]
        if batch == "bucket":
            checks += [("sluice", "외길 한 칸에 반복"), ("drybridge", "외길에서 겨누기만 함"),
                       ("timed", "진입 순간에 설치"), ("shelf", "발판에 겹치게 설치")]
        for scene, label in checks:
            before, after = (duel[v, batch, scene] for v in VERSIONS)
            def show(r, key):
                if key == "meanReturn":
                    return f'{float(r[key]):.1f}' if r[key] else "–"
                return f'{int(r[key]):,}'
            cells = "".join(f'<td>{show(before,key)} → <b>{show(after,key)}</b></td>'
                            for key in ("pours","lava","burning","bites","returned","meanReturn"))
            buckets.append(f'<tr><th scope="row">{label}<small>{prefix} · 각 {before["n"]}판</small></th>{cells}</tr>')

    skirmish = []
    fights = read("skirmish.csv")
    sk = {(r["version"],r["scene"]):r for r in fights if r["batch"] != "Relief"}
    for scene, title in [("SOLO","좀비 넷 · 늑대 하나"),("TRIO","좀비 넷 · 늑대 셋"),("BOWGUARD","주인을 겨눈 스켈레톤"),
                         ("INJURED","동료가 공격받음"),("EXPOSED","동시에 피격 · 맨몸"),("ARMORED","동시에 피격 · 갑옷"),
                         ("MIXBARE","새 배치 · 맨몸"),("MIXIRON","새 배치 · 철"),("MIXPLATE","새 배치 · 다이아몬드")]:
        a, b = (sk[v,scene] for v in VERSIONS)

        def both(key):
            return f'<td>{a[key]} → <b>{b[key]}</b></td>'

        skirmish.append('<tr><th scope="row">'+title+'</th>'+both("ownerHits")+both("ownerDead")
                         +both("meanOwnerHp")+(both("meanMateHp") if a["meanMateHp"] else "<td>–</td>")
                         +both("meanWolfDamage")+"</tr>")
    aid = []
    groups = {(r["version"], r["batch"], r["scene"]): r for r in fights}
    for batch, scene, label in [("Skirmish", "INJURED", "처음 측정"), ("Relief", "INJURED", "새 각도로 반복"),
                                ("Relief", "MIXAID", "거리·체력도 변경")]:
        a, b = (groups[v,batch,scene] for v in VERSIONS)
        cells = "".join(f'<td>{a[k]} → <b>{b[k]}</b></td>' for k in
                        ("assisted", "mateHits", "ownerHits", "meanWolfDamage", "mateDead"))
        aid.append(f'<tr><th scope="row">{label}<small>각 {a["n"]}판</small></th>{cells}</tr>')
    check = []
    for r in read("owner-checks.csv"):
        if r["scene"] != "ALL":
            continue
        names = dict(zombies="좀비 밀어내기",ward="이동 호위",release="방패·재진입",human="사람형 봇")
        check.append(row(names[r["suite"]],[int(r["before"]),int(r["after"])],r["n"]+"판","회",
                         f'판당 차이 {r["deltaPerRun"]} · 근사 범위 {r["approxLow"]} ~ {r["approxHigh"]}'))

    fallback = []
    for title,key in (("늑대 직격","struck"),("주인 피격","ownerHits"),("물기","bites")):
        old, new = totals("Live", key)
        fallback.append(f"{title} {old:,}회 → {new:,}회")

    budget = []
    if (ROOT / "timing-summary.csv").is_file():
        budget_by_scene = {(r["version"],r["scene"]):r for r in read("timing-summary.csv")}
        for scene, title in [("STEP","한 칸 턱"),("UP","건너편이 높은 틈"),("DRIFTING","옆에서 번지는 용암"),
                             ("GLIDE","활강 중 합류"),("NOSPOT","안전한 착지점 없음"),("ARCHER","스켈레톤"),
                             ("TRIO","좀비 넷과 늑대 셋"),("ALL","전체")]:
            a,b = (budget_by_scene[v,scene] for v in VERSIONS)
            cells = "".join(f'<td>{a[k]} → <b>{b[k]}</b></td>' for k in
                            ("aiMedianMs","aiP95Ms","serverP95Ms","serverOver50Ms"))
            budget.append(f'<tr><th scope="row">{title}<small>각 {int(a["n"]):,}틱</small></th>{cells}</tr>')
    timing_table = (TIMING_PANEL.replace("@@MEASURED@@","".join(budget)) if budget else "")

    doc = TEMPLATE
    for key, val in {"COST":timing_table, "BURNS":"".join(burns), "BUCKETS":"".join(buckets), "TIMING":"".join(timing), "TRAVEL":"".join(travel),"LIVE":json.dumps(live, ensure_ascii=False, separators=(",",":")),
                     "CHOICES":json.dumps(choices, ensure_ascii=False, separators=(",",":")),
                     "SKIRMISH":"".join(skirmish),"AID":"".join(aid),"CHECK":"".join(check),"DELTA":f"{100*(1-hits[1]/hits[0]):.1f}",
                     "HITS":f"{hits[0]} → {hits[1]}","WALK":f"{safe[0]} → {safe[1]}",
                     "NOSCRIPT":" · ".join(fallback),"SHORT":str(value("Aim","SHORT","struck")[1]),
                     "TUBE":str(value("Aim","TUBE","struck")[1]),"OWNER":f"{guards[0]} → {guards[1]}","RUNS":f"{sum(int(r['n']) for r in all_rows):,}"}.items():
        doc = doc.replace("@@"+key+"@@", val)
    return doc


TIMING_PANEL = """
<section id="performance"><h2>서버 한 틱에 걸린 시간</h2>
<p>20 TPS로 설정한 서버에서 8곳을 동시에 시험했습니다. 각 장소에 주인 한 명과 늑대 한 마리, 좀비전에는 늑대 세 마리가 있습니다. 앞의 행동 비교와 별도로 한 번에 한 서버만 실행했습니다.</p>
<div class="wrap" tabindex="0" role="region" aria-label="시나리오별 서버 틱 시간 비교"><table><thead><tr><th>장면</th><th>AI 중앙값</th><th>AI 95백분위</th><th>서버 95백분위</th><th>서버 50ms 초과</th></tr></thead><tbody>@@MEASURED@@</tbody></table></div>
<p class="fine">시간 단위는 밀리초(ms)이며 마지막 열은 50ms를 넘긴 틱 수입니다. 95백분위는 약 95%의 틱이 이 시간 안에 끝났다는 뜻입니다. AI 시간은 TrailFang이 직접 측정한 부분입니다. 서버 시간은 게임 자체의 연산과 시험용 봇까지 포함합니다. 다른 서버의 성능은 달라질 수 있습니다.</p></section>
"""

TEMPLATE = r"""<!doctype html>
<html lang="ko">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light">
<title>TrailFang 3.79.0 · 늑대 행동 비교</title>
<style>
*{box-sizing:border-box}body{margin:0;color:#18332e;background:#f5f5ed;font:16px/1.65 "Malgun Gothic","Apple SD Gothic Neo",sans-serif;word-break:keep-all}main,header{width:min(1040px,92%);margin:auto}header{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:22px 0;font-size:.9rem}header strong{font-size:1.15rem;letter-spacing:.02em}header span{color:#51635e}h1,h2,p{margin:0 0 14px}h1{font-size:clamp(1.85rem,5vw,3rem);line-height:1.22;letter-spacing:-.048em}h2{font-size:clamp(1.3rem,3vw,1.7rem);letter-spacing:-.035em}p{max-width:780px}.hero{padding:clamp(22px,4vw,46px);border-radius:10px;background:#113f37;color:white}.tag{color:#b9efd3;font-size:.87rem;font-weight:bold;margin-bottom:16px}.hero p{color:#ebf7ee}.stat{display:grid;grid-template-columns:repeat(3,1fr);gap:18px;border-top:1px solid #497267;padding-top:22px;margin-top:28px}.stat strong{font-size:clamp(1.35rem,3.5vw,2rem);display:block;line-height:1.4;color:#c2f4ba}.stat span{font-size:.85rem}section{margin:38px 0;padding:0 4px}.ctrl,.legend{display:flex;flex-wrap:wrap;align-items:center;gap:10px 18px}.ctrl{padding-bottom:15px}.ctrl label{display:flex;gap:9px;align-items:center;font-size:.92rem;font-weight:bold}select{font:inherit;max-width:100%;background:white;border:1px solid #8fa49b;border-radius:6px;padding:8px 24px 8px 10px;color:inherit}select:focus{outline:3px solid #de8f39;outline-offset:2px}.chart,.wrap{background:#fff;border:1px solid #d4ded4;border-radius:9px}.chart{padding:22px}.legend,small,footer,.fine{color:#51655d;font-size:.86rem}.legend span:before{display:inline-block;width:12px;height:12px;background:#a07b58;border-radius:2px;content:"";margin-right:6px}.legend span+span:before{background:#137765}.line{display:grid;grid-template-columns:138px 1fr 55px;align-items:center;gap:4px 14px;margin:20px 0;font-variant-numeric:tabular-nums}.line strong{grid-row:span 2}.line i{height:13px;display:block;border-radius:0 3px 3px 0}.line i.old{background:#a07b58}.line i.new{background:#137765}.line span{text-align:right;font-size:.9rem;line-height:1.15}.note{margin:18px 0 0;background:#eef5e9;padding:12px 16px;border-radius:5px;font-size:.93rem}.wrap{overflow:auto}table{width:100%;border-collapse:collapse;white-space:nowrap;text-align:right;font-variant-numeric:tabular-nums}th,td{padding:11px 16px;border-bottom:1px solid #e0e6df}tr:last-child>*{border-bottom:0}thead{background:#e3ece1;font-size:.9rem}tbody th,th:first-child{text-align:left}tbody th{font-weight:500}b{color:#006755}small{display:block;font-weight:400}tbody tr:hover{background:#f1f7ef}footer{padding:25px 0 36px;border-top:1px solid #c1d0c7}.fine{margin:12px 0 0}.range{display:flex;align-items:center;gap:8px}header svg{height:29px;width:29px}
@media(max-width:590px){.stat{grid-template-columns:1fr;gap:12px}.stat div{display:flex;align-items:center;justify-content:space-between;gap:8px;flex-direction:row-reverse}.stat span{max-width:53%}.hero{padding:22px}header span{font-size:.75rem}.ctrl label{width:100%;justify-content:space-between}td,th{padding:10px;font-size:.85rem}.chart{padding:14px}.line{grid-template-columns:1fr 48px;gap:4px;margin:18px 0}.line strong{grid-column:span 2;grid-row:auto;font-size:.92rem}.wrap{border-radius:5px}.note{font-size:.88rem}.stat strong{white-space:nowrap}}
@media print{body{background:white;font-size:11pt}header,main{width:100%}.hero,.chart,table{break-inside:avoid}*{print-color-adjust:exact}.wrap{overflow:visible}th,td{padding:6px 5px;font-size:9pt}.ctrl{display:none}}
details{margin-top:1rem}summary{cursor:pointer;font-weight:700;color:#11664f}details[open] summary{margin-bottom:.75rem}
.actors{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:10px;margin:10px 0 20px}
.actor{border:1px solid #dae2d8;background:#f1f6ef;padding:14px;border-radius:8px}
.actor.hit{border-color:#e2d3bc;background:#fcf6ed}
.actor b,.actor strong,.actor span{display:block}
.actor strong{margin:8px 0 5px;font-size:1.15rem;font-variant-numeric:tabular-nums}
.actor i{display:block;background:#e1dfd3;border-radius:2px;height:.46rem}
.actor i i{background:#137765}.actor.hit i i{background:#b55e32}
.actor span{font-size:.9rem;margin-top:8px}
@media(max-width:590px){.actors{grid-template-columns:1fr;gap:6px}.actor{display:grid;grid-template-columns:1fr auto;gap:1px 8px;padding:11px}.actor strong,.actor span{margin:0}.actor strong{grid-column:2;grid-row:1;text-align:right;font-size:1rem}.actor span{text-align:right}.actor i{grid-row:3;grid-column:1/-1;margin-top:5px}.actor small{grid-column:1;grid-row:2}#case{max-width:80%}}
</style>
<header><strong class="range"><svg viewBox="0 0 24 24" aria-hidden="true" fill="#137765"><path d="M1 2h5v3h3v2h6V5h3V2h5v10h-2v6h-4v3H7v-3H3v-6H1z"/><path fill="#f5f5ed" d="M5 10h4v3H5zm10 0h4v3h-4zM8 16h8v4H8z"/><path fill="#113f37" d="M10 15h4v3h-4z"/></svg>TrailFang</strong><span>3.78.0 → 3.79.0 · Paper 26.4</span></header>
<main>
<div class="hero">
<div class="tag">늑대 AI 비교 실험</div>
<h1>몬스터 투사체에 직접 맞은 횟수가<br>@@DELTA@@% 줄었어요.</h1>
<p>몬스터가 스스로 조준한 5개 장면을 버전마다 450판씩 비교했습니다. 아래 수치는 왼쪽이 3.78.0, 오른쪽이 3.79.0입니다.</p>
<div class="stat"><div><strong>@@HITS@@</strong><span>늑대 직격 횟수 · 450판</span></div><div><strong>@@WALK@@</strong><span>도보·점프 통과 · 352판</span></div><div><strong>@@OWNER@@</strong><span>벽 너머 주인 피격 · 20판</span></div></div>
</div>
<section>
<h2>어떤 상대에게 달라졌을까?</h2>
<div class="ctrl">
<label>실험<select id="group"><option value="Live">기본 · 장면당 90판</option><option value="Followup">추가 · 장면당 300판</option></select></label>
<label>지표<select id="metric"><option value="struck">늑대 투사체 직격</option><option value="rate">발사 대비 직격률</option><option value="shots">몬스터 발사</option><option value="wolfHits">늑대 전체 피격</option><option value="ownerHits">주인 전체 피격</option><option value="bites">늑대 물기</option><option value="arrivals">사수 전원 처치</option></select></label>
</div>
<div class="chart">
<div class="legend"><span>3.78.0</span><span>3.79.0</span></div>
<div id="bars"></div><div id="result" aria-live="polite" class="note"></div>
<noscript>450판 합계 · @@NOSCRIPT@@</noscript>
</div>
<p class="fine">직격률은 전투 중 몬스터가 쏜 모든 투사체 중 늑대를 맞힌 비율입니다. 주인을 향해 쏜 발사체도 포함합니다. 전체 피격에는 화상과 근접 피해도 포함됩니다. 별도로 발사 위치를 고정한 시험에서 7.5칸 근접 사격은 24발 중 @@SHORT@@발, 한 칸 외길은 24발 중 @@TUBE@@발이 맞았습니다.</p>
</section>
<section><h2>이동과 구조, 지원과 소리</h2>
<p>위험이 생긴 뒤에도 건널 수 있는지, 위험한 착지를 피했는지, 장비에 따라 누구에게 붙었는지 살폈습니다.</p>
<div class="wrap" tabindex="0" role="region" aria-label="상황별 두 버전 비교"><table><thead><tr><th>측정 항목</th><th>3.78.0</th><th>3.79.0</th><th>각 버전</th></tr></thead><tbody>@@TRAVEL@@</tbody></table></div>
<p class="fine">소리는 주인에게 전달된 패킷으로 확인했습니다. 사용자 음량과 실제 청감은 포함하지 않습니다. 강제 넉백이나 대체 발판이 없는 상황에서는 추락할 수 있습니다.</p></section>
<section><h2>피할 시간이 있었을까?</h2>
<p>불이나 용암을 놓자마자 피해를 입은 판까지 모두 포함했습니다. ‘즉시 피격’은 배치한 틱에 받은 피해입니다. ‘뒤늦은 발화’는 그 틱에 피해가 없었지만 나중에 불이 붙은 판입니다. 마지막 열은 용암 안에서 관찰된 틱 수의 최댓값입니다.</p>
<div class="wrap" tabindex="0" role="region" aria-label="불과 용암 배치 시험"><table><thead><tr><th>장면</th><th>전체 발화</th><th>즉시 피격</th><th>뒤늦은 발화</th><th>용암 안 최대 틱</th></tr></thead><tbody>@@BURNS@@</tbody></table></div>
<details><summary>달리던 길에 불과 용암을 놓은 시점별 결과</summary>
<p class="fine">1틱에 네 칸 전방으로 걷게 하고 두 칸 앞에 위험을 만들었습니다. 시점별로 각 28판입니다. 위 표의 마지막 두 줄을 나눠서 본 결과입니다.</p>
<div class="wrap" tabindex="0" role="region" aria-label="불과 용암 배치 시점 비교"><table><thead><tr><th>놓은 시점</th><th>불 · 전체</th><th>불 · 뒤늦게</th><th>용암 · 전체</th><th>용암 · 뒤늦게</th></tr></thead><tbody>@@TIMING@@</tbody></table></div></details>
<details id="bucket"><summary>상대가 직접 용암을 부을 때의 피해와 반격</summary>
<p class="fine">처음부터 발밑에 용암이 생기면 피하지 못할 수 있습니다. 반복 공격에 노출되도록 이 시험에서는 늑대의 체력을 400으로 높였습니다. 평지와 물가는 네 마리, 그 외는 한 마리입니다. 시험 결과로 일반 체력에서의 생존율을 추정할 수 없습니다.</p>
<p class="fine">용암 피해는 피해 횟수이고 연소는 불이 붙어 있던 시간을 모든 늑대에 걸쳐 더한 값입니다. 물기는 190틱 전까지입니다. 재공격은 상대가 돌아선 뒤 실제로 문 판수와 그 판에서 다시 물 때까지의 평균 시간입니다.</p>
<div class="wrap" tabindex="0" role="region" aria-label="양동이 공격과 재공격 비교"><table><thead><tr><th>장면</th><th>설치 횟수</th><th>용암 피해</th><th>연소 틱</th><th>물기</th><th>재공격 판수</th><th>평균 틱</th></tr></thead><tbody>@@BUCKETS@@</tbody></table></div>
</details></section>
<section id="priorities"><h2>누구를 먼저 지켰을까?</h2>
<p>체력과 장비를 바꿔 가며 지원할 늑대 한 마리가 5틱째 누구의 공격자를 선택했는지 확인했습니다. 조건마다 두 버전으로 16판씩 관찰했습니다.</p>
<div class="chart">
<div class="ctrl"><label>조건<select id="case"></select></label></div>
<div class="actors" id="subjects"></div>
<div class="legend"><span>3.78.0</span><span>3.79.0</span></div>
<div id="decisions"></div><div id="observation" aria-live="polite" class="note"></div>
<noscript>주인 체력 10/20, 동료 체력 14/40일 때 주인만 다이아몬드 갑옷을 입히면 동료 우선 지원이 0판에서 16판으로 바뀌었습니다.</noscript>
</div>
<p class="fine">표시한 체력은 각 시험의 시작 조건입니다. 최초 표적을 고른 뒤에는 공격과 피해, 거리 변화에 따라 판단이 달라질 수 있습니다.</p></section>
<section><h2>기본 체력으로 싸운 결과</h2>
<p>장면당 96판, 20 TPS 설정에서 180틱을 관찰했습니다. 아래 체력은 종료 시점 평균이며 사망은 0으로 계산합니다. 기본 배치의 다친 동료는 16/40, 동시 피격 시험의 주인은 10/20으로 시작합니다. 마지막 세 줄은 공격 방향과 거리를 바꾸고 주인 9~11, 동료 14~18로 시작한 추가 시험입니다. 늑대 피해는 첫 번째 늑대 한 마리가 받은 누적 피해의 판당 평균입니다.</p>
<div class="wrap" tabindex="0" role="region" aria-label="일반 체력 생존 관찰"><table><thead><tr><th>장면</th><th>주인 피격</th><th>주인 사망</th><th>주인 체력</th><th>동료 체력</th><th>늑대 피해</th></tr></thead><tbody>@@SKIRMISH@@</tbody></table></div></section>
<section><h2>동료를 돕고 나면 주인은 안전할까?</h2>
<p>좀비 두 마리가 다친 동료만 노리고 시작했습니다. 지원은 다른 늑대가 추격자를 실제로 한 번 이상 문 판입니다. 첫 줄은 위 표의 동료 장면을 다시 살펴본 값입니다. 나머지는 별도 시험입니다. 피격은 합계, 지원 늑대의 피해량은 판당 평균입니다.</p>
<div class="wrap" tabindex="0" role="region" aria-label="다친 동료 지원과 주인 피격"><table><thead><tr><th>조건</th><th>지원 성공</th><th>동료 피격</th><th>주인 피격</th><th>지원 늑대 피해</th><th>동료 사망</th></tr></thead><tbody id="aid">@@AID@@</tbody></table></div></section>
<section><h2>기존 호위와 대련에서 주인이 맞은 횟수</h2>
<p>첫 측정에서 차이가 난 조건을 별도로 반복했습니다. 피해량을 제한한 장기 대련이 포함돼 있습니다. 아래 범위는 회차별 차이의 근사 95% 구간입니다.</p>
<div class="wrap" tabindex="0" role="region" aria-label="대련에서 주인 피격 비교"><table><thead><tr><th>추가 대련</th><th>3.78.0</th><th>3.79.0</th><th>각 버전</th></tr></thead><tbody>@@CHECK@@</tbody></table></div>
<p class="fine">동일한 시작 번호를 맞췄지만 몬스터 판단과 서버 틱 내 순서는 달라질 수 있습니다. 판당 차이가 양수면 새 버전에서 주인이 더 맞았습니다. 모든 전투에서 개선된 것은 아닙니다.</p></section>
@@COST@@<footer>TrailFang 3.79.0 · 격리 Paper 실험 기록 @@RUNS@@건과 별도 대련. 표본과 조건은 측정 자료의 METHODS.md에 있습니다. 그래프는 인터넷 연결 없이 동작합니다.</footer>
</main>
<script>
const data=@@LIVE@@;
const metric=document.getElementById("metric"),group=document.getElementById("group");
function draw(){
 const rows=data.filter(row=>row.group===group.value),key=metric.value;
 const relative=key==="rate";
 const values=r=>relative ? r.struck.map((v,i)=>r.shots[i]?100*v/r.shots[i]:0) : r[key];
 const top=relative?100:Math.max(1,...rows.flatMap(values));
 const bars=document.getElementById("bars");bars.replaceChildren();
 const sum=[0,0];
 for(const r of rows){
   const line=document.createElement("div");line.className="line";
   const name=document.createElement("strong");name.textContent=r.label;line.append(name);
   values(r).forEach((v,i)=>{
     sum[i]+=v;
     const bar=document.createElement("i");bar.className=i?"new":"old";bar.style.width=(v/top*100)+"%";
     const n=document.createElement("span");n.textContent=relative?v.toFixed(1)+"%":v.toLocaleString("ko-KR");
     n.setAttribute("aria-label",(i?"3.79.0 ":"3.78.0 ")+n.textContent);
     line.append(bar,n);
   });
   bars.append(line);
 }
 if(relative){
   const total=[0,1].map(i=>{
     const shots=rows.reduce((s,r)=>s+r.shots[i],0),hits=rows.reduce((s,r)=>s+r.struck[i],0);
     return shots?(100*hits/shots).toFixed(1)+"%":"–";
   });
   document.getElementById("result").textContent="전체 발사 수 대비 늑대 직격률   "+total.join(" → ");
   return;
 }
 const u=key==="arrivals"?"판":"회";
 document.getElementById("result").textContent=rows.reduce((n,r)=>n+r.n,0)+"판의 "+metric.selectedOptions[0].text+" 합계   "+sum.map(x=>x.toLocaleString("ko-KR")+u).join(" → ");
}
group.addEventListener("change",draw);metric.addEventListener("change",draw);draw();
const tests=@@CHOICES@@,pick=document.getElementById("case");
for(const t of tests){
 const option=document.createElement("option");option.value=t.scene;option.textContent=t.title;pick.append(option);
}
function updateChoice(){
 const test=tests[pick.selectedIndex], labels=["주인","동료","지원 늑대"];
 const animals=document.getElementById("subjects");animals.replaceChildren();
 labels.forEach((name,i)=>{
   const card=document.createElement("div");card.className=test.focus.includes(i)?"actor hit":"actor";
   const subject=document.createElement("b");subject.textContent=name;
   const situation=document.createElement("small");situation.textContent=test.focus.includes(i)?"공격받는 중":"공격받지 않음";
   const health=document.createElement("strong");const max=i?40:20;
   health.textContent=test.hp[i]+" / "+max;
   const track=document.createElement("i"),fill=document.createElement("i");
   fill.style.width=(100*test.hp[i]/max)+"%";track.append(fill);
   const armor=document.createElement("span");armor.textContent=test.gear[i];
   card.append(subject,situation,health,track,armor);animals.append(card);
 });
 const panel=document.getElementById("decisions");panel.replaceChildren();
 ["주인 보호","동료 지원","자기 방어","표적 없음·기타"].forEach((name,i)=>{
   const line=document.createElement("div");line.className="line";
   const title=document.createElement("strong");title.textContent=name;line.append(title);
   test.counts[i].forEach((n,j)=>{
     const b=document.createElement("i");b.className=j?"new":"old";b.style.width=(100*n/16)+"%";
     const val=document.createElement("span");val.textContent=n+"판";
     val.setAttribute("aria-label",(j?"3.79.0 ":"3.78.0 ")+n+"판");line.append(b,val);
   });
   panel.append(line);
 });
 const descriptions=["주인을 공격한 적","동료를 공격한 적","자신을 공격한 적","세 공격자 외의 표적 또는 표적 없음"];
 const selected=test.counts.findIndex(x=>x[1]===16);
 const label=selected<0 ? "표에 각 선택을 한 판수를 표시했습니다." :
   selected===3 ? "3.79.0은 16판 모두 세 공격자를 표적으로 삼지 않았어요." :
   "3.79.0은 16판 모두 "+descriptions[selected]+"을 먼저 골랐어요.";
 document.getElementById("observation").textContent=label;
}
pick.value="TPLATE";pick.addEventListener("change",updateChoice);updateChoice();
</script>
</html>
"""


if __name__ == "__main__":
    options = argparse.ArgumentParser(description=__doc__)
    options.add_argument("--check", action="store_true")
    args = options.parse_args()
    path = ROOT / "report.html"
    result = render().encode("utf-8")
    if args.check:
        if path.read_bytes() != result:
            sys.exit("The HTML report is out of date")
        print("OK", path.name)
    else:
        path.write_bytes(result)
