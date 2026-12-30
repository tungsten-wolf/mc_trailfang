"""Prepare a small offline viewer. The full traces used for verification stay in examples.json.gz."""
from collections import Counter
import gzip
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent


def fragments(path=HERE / "deltas.csv.gz"):
    with gzip.open(path, "rt", encoding="ascii") as f:
        palette = [entry.split(":")[1].split("[")[0] for entry in f.readline().strip().split(";")]
        fields = []
        for row in f:
            *header, voxels = row.strip().split(",")
            _, seed, x, y, z, _, _, _, _, level, _, _ = map(int, header)
            # Show the highest floor in the vicinity of the original foot level.
            # Each tile is [top relative to origin, 0=stone 1=lava 2=magma 3=pit].
            tiles = []
            for k in range(-6, 7):
                for i in range(-7, 8):
                    for h in range(3, -8, -1):
                        block = palette[ord(voxels[(7 + h)*625 + (12+k)*25 + i+12]) - 65]
                        if block in ("air", "soul_fire", "fire", "weeping_vines", "weeping_vines_plant",
                                     "crimson_roots", "brown_mushroom", "red_mushroom"):
                            continue
                        tiles.append([h, 1 if block == "lava" else 2 if block == "magma_block" else 0])
                        break
                    else:
                        tiles.append([-8, 3])
            fields.append(dict(x=x, y=y, z=z, seed=seed, heat=level >= 4, tiles=tiles))
        return fields


def render(path, table, rows, examples, clock, protection, edge, basin, first_hits, cube_totals, drifts, repeated, extra):
    def key(r):
        return f'{r["job"]}/{r["scene"]}/{r["run"]}'

    # Always use the same run number on the two sides. A dramatic example
    # illustrates a mechanism; percentages come from the complete scoreboard.
    def find(job, mob, mode, run=None):
        return [r for r in available.get((job, mob, mode), []) if (run is None or run == r["run"]) and (not job.endswith("-drop") or r["floor"] == "DROP8")]

    available = {}
    for r in rows:
        if key(r) in examples:
            available.setdefault((r["job"], r["mob"], r["mode"]), []).append(r)

    def frame(r):
        fields = ("version floor mode series mob run width height ticks lost ports firstPort thermal ownerHits fatal "
                  "fallDamage direct touch overlaps directDamage knockBefore firstDanger").split()
        info = {k: r[k] for k in fields}
        if r["series"] == "basin":
            info["ownerFirst"], info["ownerCause"] = first_hits[tuple(r[k] for k in ("version", "floor", "mode", "mob", "run"))]
        return dict(info=info, **examples[key(r)])

    views = []

    def compare(title, a, b, mob, mode, alt=None, prefer="thermal", note=""):
        pairs = [(r, other) for r in find(a, mob, mode) for other in find(b, mob, alt or mode, r["run"])]
        if pairs:
            first, second = max(pairs, key=lambda p: (float(p[0][prefer]), int(p[0]["overlaps"]), -int(p[0]["run"])))
            views.append(dict(name=title, left=frame(first), right=frame(second), note=note))

    compare("파괴수로 재현한 낙하 사고 · 3.89.0과 비교", "3.89.0-site", "3.90.0-site", "RAVAGER", "PASS",
            prefer="fallDamage", note="두 버전에서 파괴수의 시작점과 접근 속도는 같습니다. 몹의 판단에는 무작위성이 있습니다.")
    compare("제동 중 쌓인 낙하 거리", "before-site", "3.90.0-site", "RAVAGER", "PASS",
            prefer="fallDamage", note="몸의 실제 높이와 서버의 누적 낙하 거리를 함께 보세요. 이 지점은 32번 반복했습니다.")
    compare("절벽 옆에서 어깨가 닿은 순간", "before-ridge", "3.90.0-ridge", "RAVAGER", "PASS",
            prefer="fallDamage", note="23번 지점입니다. 파괴수가 한 칸 높은 곳에 있는 동안에도 두 몸이 실제로 겹칩니다.")
    compare("아래쪽 파괴수와 만난 늑대", "brakeOnly-NATURAL", "brakeOnly-NATURAL", "RAVAGER", "PASS", "OFF",
            note="발판 보완 전입니다. 공격을 막고 충돌 여부만 바꿨습니다. 늑대가 스스로 움직여서 모든 사고를 밀림 탓으로 돌릴 수는 없습니다.")
    compare("마지막 발이 바닥을 떠날 때", "3.89.0-ledge", "3.90.0-ledge", "RAVAGER", "PASS",
            prefer="fallDamage", note="14번 지점에서 파괴수와 스친 경우입니다. 발밑에 높이 차가 크더라도 몸의 일부가 땅에 닿는 동안은 서 있을 수 있습니다.")
    compare("끝선에서 0.125칸", "brakeOnly-margin", "3.90.0-margin", "RAVAGER", "PASS",
            prefer="fallDamage", note="일반 출발점보다 절벽에 가까이 선 14번 지점의 반복 시험입니다. 공격 없이 파괴수만 접근합니다.")
    for mob, label in [("MAGMA", "마그마 큐브"), ("SLIME", "슬라임"), ("IRON", "철 골렘"),
                       ("RAVAGER", "파괴수"), ("HOGLIN", "호글린")]:
        compare(f"현무암에서 스친 {label}", "paper-NATURAL", "3.90.0-NATURAL", mob, "PASS",
                note="같은 자연 지형에서 공격 없이 지나갑니다. Paper 단독과 플러그인 설치 후의 움직임입니다.")
    compare("파괴수전 중 직격과 낙하", "3.90.0-NATURAL", "3.90.0-NATURAL", "RAVAGER", "FIGHT", "FIGHTOFF",
            prefer="fallDamage", note="양쪽 모두 파괴수가 먼저 늑대를 노립니다. 몸 충돌을 꺼도 직접 공격은 가능합니다.")
    compare("호글린에게 맞은 뒤 착지", "3.90.0-NATURAL", "3.90.0-NATURAL", "HOGLIN", "FIGHT", "FIGHTOFF",
            prefer="fallDamage", note="지면이 여러 층입니다. 첫 넉백 이후 내려간 높이와 주변 발판을 보세요.")
    compare("철 골렘의 공격과 지형", "3.90.0-NATURAL", "3.90.0-NATURAL", "IRON", "FIGHT", "FIGHTOFF",
            prefer="fallDamage", note="왼쪽에서 낙하 피해가 큰 출발점을 골랐습니다. 지형 피해와 직접 공격 피해를 구분해 보세요.")
    compare("다리 끝의 몸싸움", "paper-RIM", "3.90.0-RIM", "MAGMA", "PASS",
            note="늑대는 다리 끝에 가깝고, 다리 아래 여섯 블록 지점에 용암이 있습니다.")
    compare("파괴수의 공격 넉백", "3.90.0-TEE", "3.90.0-TEE", "RAVAGER", "FIGHT", "FIGHTOFF",
            note="충돌을 꺼도 직접 공격과 그로 인한 넉백은 유지됩니다.")
    compare("전투 중 가장자리 제동", "3.90.0-RIM", "brake-RIM", "RAVAGER", "FIGHT",
            note="오른쪽은 combat.edge-knockback을 꺼서 공격으로 밀린 직후에도 가장자리 제동을 허용한 대조군입니다.")
    compare("평지에서도 생기는 낙하 피해", "3.90.0-FLAT", "3.90.0-HIGH", "HOGLIN", "FIGHT",
            prefer="fallDamage", note="왼쪽은 단차가 없는 돌바닥, 오른쪽은 세 칸 높이 난간입니다. 호글린이 늑대를 띄우면 같은 높이로 내려와도 낙하 피해가 날 수 있습니다.")
    for mob, label, site in [("HOGLIN", "호글린", 22), ("RAVAGER", "파괴수", 4)]:
        candidates = [r for r in find("3.90.0-FIGHT-78540", mob, "FIGHT") if int(r["run"]) % 24 == site]
        first = max(candidates, key=lambda r: (float(r["fallDamage"]) + float(r["thermal"]), -int(r["run"])))
        for job, mode, title, note in [
            ("3.90.0-FIGHTOFF-78540", "FIGHTOFF", "늑대와의 몸 충돌만 끄면",
             "오른쪽은 늑대와 몹의 몸 충돌만 끕니다. 주인 충돌과 공격 넉백은 두 조건에서 모두 허용됩니다."),
            ("resist-FIGHT-78540", "FIGHT", "넉백 저항만 높이면",
             "오른쪽은 실험용 늑대의 넉백 저항 속성만 1로 바꾼 조건입니다. 몹이 입히는 직접 공격 피해는 유지됩니다.")]:
            second, = find(job, mob, mode, first["run"])
            views.append(dict(name=f"{label} {site}번 · {title}", left=frame(first), right=frame(second),
                              note=f"{note} 난수 시드 78540에서 왼쪽의 지형 피해가 가장 컸던 판입니다."))
    for mob, label in (("HOGLIN", "호글린"), ("IRON", "철 골렘")):
        compare(f"{label}과 높은 난간", "3.90.0-TALL", "3.90.0-HIGH", mob, "FIGHT",
                note="폭 세 칸 다리에서 양옆 난간의 높이를 두 칸과 세 칸으로 바꿨습니다. 발이 올라간 높이와 착지 후 체력을 함께 보세요.")
    compare("여덟 블록 자유 낙하", "before-drop", "3.90.0-drop", "EMPTY", "CLEAR",
            note="몹 없이 바닥을 제거했습니다. 실제로 떨어진 높이는 피해에 반영됩니다.")
    for floor, label in [("COAST", "용암 옆 착지 후 밀림"), ("INWARD", "발판 쪽으로 착지"), ("COOLED", "용암을 뺀 한 칸 턱")]:
        def landing(version):
            return frame(next(r for r in find(version+"-coast", "EMPTY", "CLEAR", "0") if r["floor"] == floor))
        views.append(dict(name=label, left=landing("beforeCoast"), right=landing("3.90.0"),
                          note="초기 속도를 한 번만 설정했습니다. 1~8틱에서 발 위치를 살펴보세요. 발판 폭은 한 칸이고 왼쪽은 관성 제동을 추가하기 전입니다."))
    compare("20 TPS에서 다시 본 1번 지점", "3.89.0-site20", "3.90.0-site20", "RAVAGER", "PASS",
            prefer="fallDamage", note="파괴수가 다가오는 동안 두 버전 모두 20 TPS로 설정했습니다. 아래 표에서 묶음별 실제 속도와 전체 결과를 볼 수 있습니다.")
    compare("15초 뒤의 T자 다리 · 파괴수", "3.89.0-BASINRIM", "3.90.0-BASINRIM", "RAVAGER", "HUNT",
            note="주인은 달리지 않습니다. 파괴수가 늑대에서 주인으로 표적을 바꾸거나 몸으로 밀 수 있습니다. 늑대가 죽어도 주인의 첫 피격까지 300틱 동안 기록합니다.")
    compare("15초 뒤의 T자 다리 · 철 골렘", "onBank-BASINTEE", "3.90.0-BASINTEE", "IRON", "FIGHT",
            note="왼쪽은 발판 보완까지 적용한 중간판입니다. 110틱을 지나서도 늑대가 살아남는지 확인하세요.")
    if "site" in extra:
        extra["site"]["field"] = fragments(HERE / "holdout/28657-deltas.csv.gz")[16]
        views.extend(extra["site"].pop("samples"))
    if "shoulder" in extra:
        views.extend(extra["shoulder"].pop("samples"))
    if "columnMovies" in extra:
        views.extend(extra.pop("columnMovies"))
    if "lipMovies" in extra:
        views.extend(extra.pop("lipMovies"))
    if not views:
        raise ValueError("Missing samples")
    # Keep all sites selectable. Compress positions to the thousandth of a
    # block already recorded by BodyLane. Speeds remain in examples.json.gz.
    sites = {}
    for r in rows:
        if (r["floor"] != "NATURAL" or r["series"] not in ("main", "hunt")
                or r["version"] in ("before", "beforeCoast") or r["mob"] == "EMPTY"):
            continue
        it = frame(r)
        # A removed mob is a single "-" in the trace, not three coordinates.
        it["path"] = [[None if k >= len(p) or p[k] is None else round(p[k] * 1000) for k in (1, 2, 3, 7, 9, 10, 11)]
                      for p in it.pop("p")]
        sites["/".join(r[k] for k in ("version", "mob", "mode", "run"))] = it
    if len(sites) != 24 * 5 * (4 + 4 + 4 + 4 + 3 + 2):
        raise ValueError("Incomplete natural terrain browser")
    payload = dict(board=table, views=views, terrain=fragments(), rounds=len(rows), paths=sites, repeated=repeated, extra=extra,
                   pace=[float(r['tps']) for r in clock],
                   sizes=Counter(r["series"] for r in rows), protection=protection, edge=edge, basin=basin, cubes=cube_totals, drifts=drifts)
    content = json.dumps(payload, ensure_ascii=False, allow_nan=False, separators=(",", ":"))
    template = (HERE / "view.template.html").read_text(encoding="utf8")
    diagram = ""
    if "lip" in extra:
        import ledge
        diagram = ledge.chart(views, extra["lip"])
    template = template.replace("__LEDGE__", diagram)
    if template.count("__PAYLOAD__") != 1:
        raise ValueError("Incorrect template marker")
    path.parent.mkdir(exist_ok=True, parents=True)
    path.write_text(template.replace("__PAYLOAD__", content.replace("</", "<\\/")), encoding="utf8")
