"""Build an offline Korean comparison from the audited measurements and paired lane recordings."""
import argparse
import csv
import gzip
import json

from measure import GROUPS, HERE, data, direct, med, arrival, port, fell, heat, num, require

LABELS = {
    "FLATROAD":"평지", "SIDEWALK":"한 칸 폭의 꺾인 길", "STONEPASS":"두 벽 사이", "WINDING":"높이가 다른 굽은 길",
    "UNDERPASS":"낮은 출입구", "WALKAROUND":"돌아가는 길", "RIVERBED":"무작위 징검돌", "RIDGES":"높이가 다른 무작위 징검돌",
    "BACKTRACK":"뒤로 돌아 나오는 길", "FORKPAD":"막다른 징검돌", "SIDELIP":"한쪽으로 치우친 발판", "ROOFLIP":"옆으로 열린 처마",
    "DOGLEG":"직각으로 꺾인 발판", "RISER":"반 블록이 있는 오르막", "TURNPIER":"세 번 꺾이는 징검돌", "TRENCH":"옆길 끝의 도랑",
    "LOWGATE":"반대쪽에 난 낮은 문", "TIPTOE":"한 줄짜리 발판 두 개", "ALPINE":"계단식 능선", "QUARRY":"채석장 계단",
    "LAVAARCH":"도랑 속 용암 우회", "FOUNDRY":"불 옆의 징검돌", "SPIRALHILL":"나선형 오르막", "BURIED":"낮아지는 굴길",
    "CLIFFTRAIL":"절벽 옆의 반 블록", "BARRICADE":"용암과 불 사이", "CANOPY":"착지점 위의 천장", "LIPSTAIR":"뜀돌 직전 계단",
    "SPLITRAMP":"갈라진 경사로", "TRAPPIER":"두 번째 점프 아래 용암", "CARPET":"카펫 위의 점프", "TWINLEVEL":"다리 아래에서 위로",
    "RETURNING":"평지에서 돌아오는 주인", "WALKFORK":"계속 걷는 주인", "FORKRETURN":"건너기 전에 돌아오는 주인",
    "AIRRETURN":"점프 중 돌아오는 주인", "CURVEDBANK":"곡선을 그리는 주인", "SWITCHBANK":"한쪽 길이 무너진 순간",
    "MOVEBRIDGE":"가운데 다리 붕괴", "LOSTLIP":"첫 발판 일부 제거", "CRUMBLE":"둘째 발판 일부 제거",
    "LANDSLIDE":"좁아진 통로", "BRANCHCUT":"출발 뒤 깎인 발판", "SHIFTROOF":"갑자기 생긴 천장", "NEWBRIDGE":"뒤늦게 놓인 다리",
    "DOWSE":"불을 끈 뒤의 통로", "UNSEAL":"뒤늦게 열린 벽", "LATEPIER":"뒤늦게 놓인 징검돌", "HOTSWAP":"도중에 생긴 불",
    "PACKPIERS":"세 마리의 직각 점프", "PACKTREK":"세 마리의 징검돌", "FORKCHASE":"징검돌 너머 허스크",
    "HUNTPIER":"굽은 길 너머 허스크", "BLINDEND":"출구 없는 섬", "BURNPIT":"용암이 가득한 틈", "NOBRIDGE":"너무 넓은 틈",
    "LOWARCH":"착지점의 낮은 지붕", "OVERGAP":"정점 위의 천장", "NARROWLAVA":"불과 용암 사이 한 칸",
}
TEXT = {
    "FORKPAD":"가까운 섬에서 다음 발판까지는 너무 멉니다. 출발지 가장자리를 따라가면 한 줄짜리 다리로 건널 수 있습니다.",
    "BACKTRACK":"정면과 옆이 모두 막혀 있습니다. 주인에게서 잠시 멀어져 벽 끝을 돌아 나오는 움직임을 살펴보세요.",
    "DOGLEG":"첫 점프를 마치면 진행 방향을 크게 바꿔야 합니다. 다음 발판에 닿을 수 있는 쪽에서 뜁니다.",
    "TWINLEVEL":"다리 아래를 지난 뒤 오른쪽 계단으로 올라갑니다. 같은 평면 좌표를 다른 높이에서 다시 지나는 장면입니다.",
    "BARRICADE":"지도에서 용암 아래와 불 위에 좁은 길이 남았습니다. 안전한 폭을 확보하려면 두 곳에서 크게 방향을 바꿔야 합니다.",
    "ROOFLIP":"정면으로 뛰면 머리가 천장에 닿습니다. 천장이 끝나는 옆쪽으로 이동하면 건널 수 있습니다.",
    "ALPINE":"오르막과 연속 점프가 섞인 장면입니다. 두 버전이 모두 건널 수 있는 상황에서 동선과 걸린 시간을 비교해 보세요.",
    "TURNPIER":"한 칸짜리 작은 발판에 내려선 뒤 다시 방향을 바꿉니다. 점프 뒤에 설 자리와 다음 점프를 함께 봅니다.",
    "CANOPY":"도착 지점만 지붕으로 덮였습니다. 점프 정점을 지난 다음 몸의 높이가 얼마나 내려가는지 살펴보세요.",
    "SWITCHBANK":"9틱에 징검다리 한쪽이 사라집니다. 반대쪽에 남은 길로 건너야 합니다.",
    "SHIFTROOF":"11틱에 두 번째 틈 위로 천장이 생깁니다. 막힌 궤적을 버리고 옆으로 이동할 공간이 있는지 확인합니다.",
    "NARROWLAVA":"두 위험물 사이에 한 칸만 남았습니다. 위험한 진입을 보류하고 기존 귀환을 기다리는지 보는 시험입니다.",
    "DOWSE":"한 칸 통로에서 불과 용암을 치웁니다. 땅이 안전해진 뒤 늑대가 다시 걷는 시점과 화염 노출을 살펴보세요.",
    "FORKRETURN":"12틱에 주인이 출발지 뒤로 돌아옵니다. 원래 목적지로 계속 뛰지 않고 돌아오는지 확인합니다.",
    "BLINDEND":"앞의 섬까지는 뛸 수 있지만 더 갈 곳이 없습니다. 건너편 도착을 기대하지 않는 대조군입니다.",
    "NEWBRIDGE":"처음에는 건널 수 없는 틈입니다. 다리가 놓인 다음 출발하는 두 늑대의 차이를 비교해 보세요.",
}
GROUP_NAMES = {"walk":"일반 보행", "islands":"무작위 지형", "fixed":"고정 장애물", "owner":"주인 이동",
               "terrain-change":"지형 변화", "pack":"세 마리", "pursuit":"몬스터 추격", "refuse":"진입 보류"}


def build():
    rows = data("trials.csv.gz")
    movie = json.loads(gzip.decompress((HERE / "replay.json.gz").read_bytes()))
    require(set(TEXT) == set(movie), "missing replay description")
    table = []
    for group, names in GROUPS.items():
        for scene in names.split():
            line = {"id": scene, "name": LABELS[scene], "group": GROUP_NAMES[group]}
            for ver in ("80", "81", "off"):
                selected = [r for r in rows if r["batch"] in ("r"+ver, "l"+ver) and r["scene"] == scene]
                require(len(selected) == 24, "incomplete measurements for "+scene)
                good = [r for r in selected if direct(r)]
                line[ver] = dict(ok=len(good), tick=med([arrival(r) for r in good]), ports=sum(map(port, selected)),
                                 heat=sum(map(heat, selected)), fall=sum(map(fell, selected)),
                                 jumps=sum(num(r, "jumps") > 0 for r in selected))
            table.append(line)
    with (HERE / "summary.csv").open(encoding="utf-8") as f:
        summary = {r["group"]+"-"+r["variant"]: r for r in csv.DictReader(f)}
    with (HERE / "cost.csv").open(encoding="utf-8") as f:
        perf = [r for r in csv.DictReader(f) if r["group"].endswith("/warm")]
    with (HERE / "paired.csv").open(encoding="utf-8") as f:
        pairs = {r["group"]: r for r in csv.DictReader(f) if r["variant"] == "81"
                 and r["group"] in ("passable", "GULLY")}
    content = dict(movies=movie, labels=LABELS, text=TEXT, table=table, summary=summary, perf=perf, pairs=pairs)
    template = (HERE / "viewer.template.html").read_text(encoding="utf-8")
    return template.replace("@@PAYLOAD@@", json.dumps(content, ensure_ascii=False, separators=(",", ":"))
                            .replace("</", "<\\/"))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify", action="store_true")
    options = parser.parse_args()
    target = HERE / "index.html"
    html = build()
    if options.verify:
        require(html == target.read_text(encoding="utf-8"), "stale HTML")
    else:
        target.write_text(html, encoding="utf-8", newline="\n")
    print("Verified" if options.verify else "Created", target.name, len(html.encode("utf-8")), "bytes")
