"""Build the self-contained Korean trial viewer. Only numeric field positions and spread events are exported."""
import argparse
from collections import defaultdict
import gzip
import json
from pathlib import Path
import re

from compare import HERE, OLD, NEW, SUITES, CONTROLS, POLICY, count, load, n, summary, tables, roads, landings, crossing_fire, policies
from compare import RAISED, other_checks

# Run numbers are explicit. Use the lane selected for the recorded server run.
EXAMPLES = [
    ("spread","FIREPASS",8,"두 줄의 불길","양털 사이의 두 줄에 불을 놓았습니다. 같은 배치에서도 불은 다르게 번집니다."),
    ("spread","LAVAPASS",0,"양쪽 용암 · 오버월드","반 블록과 카펫을 건넌 뒤 가운데 길이 막힙니다. 가장자리로 우회할 수 있습니다."),
    ("nether","LAVAPASS",0,"양쪽 용암 · 네더 17칸","용암이 양쪽 끝까지 퍼집니다. 이 코스의 안전한 선택은 되돌아가거나 기다리는 것입니다."),
    ("nether","LAVAVALLEY",0,"양쪽 용암 · 네더 29칸","같은 위치에 용암을 놓고 양쪽 길을 여섯 칸씩 넓혔습니다."),
    ("nether","LAVARUN",0,"빠른 용암 · 네더","한쪽에서 흐르기 시작한 용암의 바깥을 돕니다."),
    ("falls","LAVARAIN",80,"위에서 떨어지는 용암","위로 세 칸 떨어진 곳에 용암이 생깁니다. 지도의 색은 높이가 다른 칸을 합친 기록입니다."),
    ("falls","LAVADROP",80,"점프와 용암","마그마 블록을 지나는 도중 그 너머에 용암이 생깁니다."),
    ("surprises","FIRESQUEEZE",80,"한 칸 폭의 불길 사이","불길이 마주 보고 있고 그 사이 바닥에는 양털이 깔려 있습니다."),
    ("ground","MIXTRAIL",0,"문과 장애물이 섞인 길","다락문, 열린 문, 마그마 블록, 가로 엔드 막대, 위로 솟은 점적석을 차례로 지납니다."),
    ("rough","CRAGS",0,"비탈의 엔드 막대와 점적석","계단을 따라 올라가면서 발이 걸릴 때 뛰고 정상에서 점적석을 넘습니다."),
    ("rough","TREADS",0,"오르막 계단","계단 네 단에서 발의 높이를 비교해 보세요. 턱을 오르는 곳에서 불필요한 점프가 줄어듭니다."),
    ("rough","PANELS",0,"세운 다락문","같은 길에 방향이 다른 다락문 세 개를 세웠습니다."),
    ("rough","SPIRES",0,"뾰족한 점적석","같은 높이에 위로 솟은 점적석 세 줄을 놓았습니다."),
    ("winter","SNOWPAIR",0,"두 칸 깊이의 가루눈","눈과 맞닿는 양쪽 발판과 그 아래 바닥이 확실할 때만 뛰어넘습니다."),
    ("winter","SNOWDEEP",0,"세 칸 깊이의 가루눈","바닥이 너무 깊어 뛰지 않습니다. 순간이동한 뒤의 위치는 통과로 세지 않습니다."),
    ("winter","ICICLE",0,"천장 점적석 아래의 영혼 모닥불","불과 아래로 뻗은 점적석 사이를 늑대의 몸 전체가 지나갈 수 있어야 합니다."),
    ("winter","LOWICICLE",0,"한 칸 낮춘 점적석","같은 점적석을 한 칸만 내렸습니다. 이 높이에서는 뛰어오르면 머리가 걸립니다."),
    ("ground","HOTPAIR",0,"마그마 두 칸","뒷발을 떼는 순간과 착지 뒤 멈출 공간을 함께 확인합니다."),
    ("ground","LOWEMBER",0,"낮은 천장과 짧은 우회로","천장이 낮아도 옆에 마른 길이 남아 있습니다. 위에서 본 경로로 비교합니다."),
    ("ground","LOWCOAL",0,"낮은 천장과 마그마 두 칸","옆길이 없는 낮은 통로입니다. 체력이 충분한 경우 실제 피해를 감수합니다."),
    ("stroll","RESTIGNITE",0,"산책 도중 불이 붙은 길","산책 경로를 요청하고 세 틱 뒤 양털 옆에 불을 놓았습니다. 이 코스의 목표는 불에 접근하지 않는 것입니다."),
    ("repeatfire","LAVADROP",1000,"마그마 너머로 흐르는 용암","3.89.0에서 실제 용암 피해가 난 판입니다. 원은 서버가 기록한 첫 직접 피해 지점입니다."),
    ("air20","WIDELAVA",2005,"착지점이 바뀐 첫 틱","세 칸 틈을 뛰기 시작한 첫 틱에 건너편에 용암을 놓습니다. 어두운 띠가 틈입니다."),
    ("air20","WIDEPOUR",2005,"늦게 놓은 용암","도약 7틱째에 놓았습니다. 옆으로 피할 시간이 짧을 때의 피해와 추락을 따로 확인하세요."),
    ("seam","LAVASEAM",102,"마그마 옆의 용암","마그마를 뛰어넘는 도중 옆에서 용암이 흘러들 수 있습니다. 원천은 진행 방향에서 두 칸 옆에 있습니다."),
    ("sparks","LAVABRUSH",3100,"용암에서 옮겨붙은 불","양쪽에 용암만 놓았습니다. 용암이 붙인 불과 그 불이 번진 곳을 노란색으로 표시했습니다. 불이 붙은 높이는 위에서 본 위치에 겹쳐 그렸습니다."),
    ("rims","RIMUP",0,"세 칸 틈과 높은 착지대","착지대가 한 칸 높습니다. 도약 속도를 그대로 유지하면서 출발대 앞쪽을 딛고 처음 닿는 가장자리에 발을 올립니다."),
    ("rims","RIMPOUR",0,"높은 착지점에 용암","뛰기 시작한 늑대의 정면 한 칸에만 용암을 놓습니다. 도약하지 않은 쪽은 용암이 생기지 않습니다. 옆면 그림에서는 다른 열도 같은 높이에 보입니다."),
    ("corner","WIDESPARK",16,"출발 직후에 번진 불","골짜기에서 본 상황을 재현했습니다. 첫 공중 표본에서 불을 한 칸 더 놓고 28틱 뒤에 끕니다."),
    ("corner","WIDEDRIP",0,"출발 직후에 나타난 용암","불 옆의 모서리에 용암을 놓았습니다. 뒤로 돌아설 수 있는 시간과 발판이 남았는지 살펴보세요."),
    ("descent","EDGESIDE",0,"옆에 더 높은 착지대가 있을 때","같은 골짜기에서 정면 착지점은 세 칸, 옆길은 두 칸 아래입니다. 높이와 낙하 피해를 비교해 보세요."),
    ("descent","EDGEDEEP",0,"착지할 곳이 세 칸 아래뿐일 때","두 블록 아래의 발판을 치웠습니다. 새 버전은 도약을 보류한 뒤 안전한 곳으로 순간이동합니다."),
    ("midcorner","WIDECINDER",0,"도약 중 뒤쪽 모서리에 생긴 불","첫 공중 틱을 포함해 세 번째 틱에 불을 놓습니다. 높이와 도약 시점에 따라 발밑에 생긴 불을 통과할 여유가 다릅니다."),
    ("takeoff","WIDEIGNITE",8,"도약 직후 몸에 불","몸이 걸쳐 있는 칸에 직접 불을 놓았습니다. 첫 피해를 받은 뒤 추락했는지 살펴보세요."),
    ("takeoff","WIDEBUCKET",8,"도약 직후 몸에 용암","첫 공중 틱에 발이 있는 칸에 용암을 놓았습니다. 빠져나온 뒤 건너편에 닿는지 옆에서 살펴보세요."),
    ("wildheat","FIREGULLY",760,"불붙은 골짜기 건너기","이 판에서 두 늑대 모두 화상 없이 건넜습니다. 같은 골짜기에서도 불이 다른 시점에 번지면 결과가 달라집니다. ‘같은 곳 재시험’에서 비교하세요."),
    ("airbank","FIREGULLY",760,"같은 골짜기에서 다시 출발","바로 앞의 골짜기에서 같은 칸에 다시 불을 놓았습니다. 이번에는 3.89.0에서 36틱째 불이 몸과 겹쳤습니다. 번지는 방향과 시점은 매번 다릅니다."),
    ("wildheat","LAVAGULLY",724,"용암이 흐르는 골짜기","도약대의 가운데에 용암을 놓았습니다. 건너편에 착지한 다음 주인에게 얼마나 가까이 가는지 비교해 보세요."),
    ("lipfire","RUSHGULLY",264,"도약대에 불 한 칸 추가","낙엽이 깔린 가장자리입니다. 첫 불에 이어 32틱째 한 칸 안쪽에 직접 불을 놓았습니다. 불이 번진 시점과 늑대가 도약대에 도착한 시점은 다를 수 있습니다."),
    ("packfire","FIRESQUEEZE",1600,"세 마리와 양쪽 불길","주인이 양털을 피해 돌 바닥으로 달립니다. 늑대 세 마리가 불길 앞에서 어떻게 흩어지고 다시 모이는지 확인하세요."),
    ("packnether","LAVARAIN",1600,"세 마리와 네더의 용암 폭포","용암이 세 칸 위에서 떨어져 양옆으로 흐릅니다. 움직이는 주인은 마른 가장자리로 돌아 반대편에서 기다립니다."),
    ("walkpace9200","LAVAHEAD",9213,"걷는 도중 정면에서 흘러온 용암","세 마리 중 한 마리에게 용암이 놓이기 전 한 번만 경로를 지정했습니다. 주인은 마른 가장자리로 돌아갑니다. 원천에서 앞쪽으로 한 칸 흐르는 순간을 비교하세요."),
    ("walkpace8200","LAVAHEAD",8203,"산책로 옆으로 흘러든 용암","용암 원천 옆을 스쳐 지나가던 길에 첫 용암이 흘러듭니다. 큰 원이 경로를 지정받은 늑대입니다. 아래 막대를 움직여 돌아서기 시작한 위치를 비교하세요."),
    ("road","ROADMIX",0,"32칸 · 다섯 장애물을 두 차례","다락문에서 열린 문으로, 마그마를 건너 가로 막대와 점적석으로 이어집니다. 두 번째 구간에 들어설 때까지 얼마나 나아갔는지 비교하세요."),
    ("road","ROADHATCH",0,"32칸 · 다락문 아홉 개","아래로 닫힌 다락문, 위로 닫힌 다락문, 세운 다락문을 세 번 연달아 배치했습니다."),
    ("road","ROADCOAL",0,"32칸 · 마그마 여섯 줄","한 칸과 두 칸짜리 마그마 띠가 번갈아 나옵니다. 옆으로 돌아갈 길이 없는 코스입니다."),
    ("road","ROADROCK",0,"32칸 · 엔드 막대와 점적석","가로로 놓인 엔드 막대와 위로 솟은 점적석을 세 칸 간격으로 배치했습니다. 착지 직후 다음 장애물을 만납니다."),
    ("hills","ROADHILL",0,"32칸 · 네 단 비탈","일반 블록을 세 칸마다 한 단씩 올렸습니다. 올라갈 때와 내려설 때 늑대의 발이 움직이는 높이를 비교하세요."),
    ("walknormal","LAVAHEAD",13203,"20 TPS · 산책 중 첫 용암 흐름","서버 속도를 20 TPS로 맞춘 재시험입니다. 원천이 생기기 전 한 차례 걷기를 요청했습니다. 두 버전에서 처음으로 옆 칸까지 용암이 흘렀을 때 세 마리의 위치를 비교하세요."),
    ("windbank","FIREGULLY",2438,"골짜기 건너편으로 내려설 때","추가 검증에서 피해를 입었던 2438번과 같은 지형, 같은 열원입니다. 발화 시점과 경로는 실행마다 달라질 수 있습니다."),
    ("woodbank","FIREGULLY",723,"골짜기 입구에서 길을 고를 때","723번의 출발 지점과 불을 고정하고 다시 관측했습니다. 같은 곳에서도 도약대를 향해 걷는 시간과 불이 번지는 방향이 달라집니다."),
    ("gully228","FIREGULLY",228,"점프한 뒤 뒷발에 번진 불","기본 지형 228번에서 3.90.0의 늑대가 38틱에 불에 닿았습니다. 여기서는 그 지형과 처음 불을 놓은 칸만 고정해 다시 관찰했습니다. 불이 번지는 시각과 위치는 달라집니다."),
    ("ditch","LAVAWOOL",3300,"용암 도랑 · 양털","한 칸 낮은 도랑에 용암을 놓았습니다. 양옆으로 불이 옮겨붙을 수 있습니다. 다음 돌길과 늑대가 도랑을 얼마나 바짝 지나가는지 비교해 보세요."),
    ("ditch","LAVASTONE",3300,"용암 도랑 · 돌","같은 도랑의 양옆을 돌로 덮었습니다. 용암이 아래를 따라 흐르지만 이 바닥에는 불이 붙지 않습니다."),
    ("crosswind","CROSSGULLY",2439,"한창 뛰는 중 발아래 번진 불","2438번 골짜기의 재현 시험입니다. 도약대 옆의 불에 더해, 도약 중 네 번째 공중 틱에 골짜기 안쪽에 불을 한 칸 놓았습니다. 각 버전이 뛰기 시작한 시각은 다를 수 있습니다."),
    ("twice","CROSSGULLY",2442,"두 칸에 연달아 불이 붙을 때","도약대 옆에 불이 난 골짜기입니다. 두 번째 공중 틱에 출발대 끝, 일곱 번째 공중 틱에 그 앞 한 칸을 불로 바꿨습니다. 각 버전이 접근한 위치에 따라 첫 불이 몸과 겹칠 수 있습니다."),
    ("approach","FLOORCUT",7,"달려가는데 발판이 무너질 때","늑대가 다가왔을 때 바로 앞의 여섯 칸을 지웠습니다. 검은색 영역은 바닥이 없는 곳입니다. 왼쪽 기록은 추락해 관측이 끝난 시점에서 멈춥니다."),
    ("choices","NATURALGAP",0,"평소 주인을 따라갈 때 고른 길","두 칸의 틈 위쪽에 돌아갈 수 있는 길을 뒀습니다. 주인만 옮겼고 늑대는 평소의 추종 행동으로 움직였습니다."),
    ("lastbank","FIREGULLY",2447,"좁은 숲의 모퉁이에 붙은 불","열원이 생긴 뒤 돌아가는 데 시간이 오래 걸렸던 골짜기입니다. 같은 지형과 최초 발화점을 64번 반복했습니다."),
]
TRACE = re.compile(r"\bTRACE (\w+) (\d+) x(-?[\d.]+) y(-?[\d.]+) z(-?[\d.]+).*?ground=(true|false).*?hp=([\d.]+)")
EVENT = re.compile(r"\bSPREAD (\w+) (\d+) (\d+) (-?\d+) (-?\d+) (-?\d+) (fire|lava)")
SPARK = re.compile(r"\bSPARK (\w+) (\d+) (\d+) (-?\d+) (-?\d+) (-?\d+)")
PACK = re.compile(r"\bPACK_PATH (\w+) (\d+) (\d+) ([012]) ((?:-?[\d.]+ ){4})")


def trace(folder, group, wanted):
    flags=(SUITES | CONTROLS)[group][2].split()
    lane=int(flags[flags.index("--trace-lane")+1]) if "--trace-lane" in flags else 0
    rows = (folder/group/"trials.csv").read_text(encoding="utf-8").splitlines()[1:]
    runs = defaultdict(list)
    for row in rows:
        scene, number, *_ = row.split(",")
        runs[scene].append(int(number))
    phase = defaultdict(lambda:-1)
    samples, spread = defaultdict(list), defaultdict(list)
    packs = defaultdict(lambda:[[],[],[],[]])
    with (folder/group/"server.log").open(encoding="utf-8", errors="replace") as log:
        for line in log:
            m = TRACE.search(line)
            if m and m[1] in wanted:
                scene, tick = m[1],int(m[2])
                if tick == 1:
                    phase[scene]+=1
                if runs[scene][phase[scene]*(SUITES | CONTROLS)[group][0]+lane] == wanted[scene]:
                    if tick != len(samples[scene])+1:
                        raise ValueError(f"Missing tick {group} {scene}")
                    samples[scene].append([float(m[3]),float(m[4]),float(m[5]),int(m[6]=="true"),float(m[7])])
            m = EVENT.search(line)
            if m and wanted.get(m[1])==int(m[2]):
                spread[m[1]].append([int(m[3]),int(m[4]),int(m[5]),int(m[6]),int(m[7]=="lava")])
            m = SPARK.search(line)
            if m and wanted.get(m[1])==int(m[2]):
                spread[m[1]].append([int(m[3]),int(m[4]),int(m[5]),int(m[6]),0])
            if "PACK_PATH " in line and (m := PACK.search(line)) and wanted.get(m[1])==int(m[2]):
                slot = int(m[4])
                tracks = packs[m[1]]
                if len(tracks[slot])+1!=int(m[3]):
                    raise ValueError(f"Missing team member {group} {m[1]} {slot}")
                x,z,ox,oz = map(float,m[5].split())
                tracks[slot].append([x,z])
                if slot==0:
                    tracks[3].append([ox,oz])
                elif tracks[3][-1]!=[ox,oz]:
                    raise ValueError(f"Owner moved between team samples in {group}")
    result = {s:[samples[s],spread[s]] for s in wanted}
    for scene, team in packs.items():
        if team[0]!=[[p[0],p[2]] for p in samples[scene]] or any(len(path)!=190 for path in team):
            raise ValueError(f"Missing team samples in {group} {scene}")
        result[scene].append(team[1:])
    return result


def fight_paths(folder, matches, group):
    """Only ticks when the live creeper is still in the world have samples."""
    out = {scene:[] for scene in matches}
    with (folder/group/"server.log").open(encoding="utf8",errors="replace") as log:
        for line in log:
            if "FUSE_TICK " not in line:
                continue
            scene,number,t,x,z,fuse,target,bites,*pack = line.split("FUSE_TICK ",1)[1].split()
            if matches.get(scene)!=int(number):
                continue
            if int(t)!=len(out[scene])+1 or len(pack)!=(6 if scene=="TEAMFUSE" else 2):
                raise ValueError(f"Incomplete creeper or wolf track {scene} {number}")
            out[scene].append([float(x),float(z),int(fuse),target,int(bites),*map(float,pack)])
    if not all(out.values()):
        raise ValueError("Missing live creeper sample")
    return out


def collect(folders, rows):
    groups = defaultdict(dict)
    for group, scene, run, *_ in EXAMPLES:
        groups[group][scene]=run
    results = {v:{group:trace(folder,group,wanted) for group,wanted in groups.items()}
               for v,folder in zip((OLD,NEW),folders)}
    # Show one success and one hard case. The table includes all runs.
    matches = {"TEAMFUSE":5, "CHASEFUSE":int(max(
        (r for r in rows if r["suite"]=="stalk" and r["version"]==NEW and r["scene"]=="CHASEFUSE"),
        key=lambda r:n(r,"ownerDamage"))["run"])}
    switches = {}
    for scene, version in (("TAGCHASE",NEW), ("TAGPOWER",OLD)):
        candidates = (r for r in rows if r["suite"]=="sticky" and r["version"]==version and r["scene"]==scene)
        switches[scene] = int(max(candidates, key=lambda r:n(r,"ownerDamage"))["run"])
    for v,folder in zip((OLD,NEW),folders):
        for group, cases in (("stalk",matches), ("sticky",switches)):
            paths = fight_paths(folder,cases,group)
            results[v][group] = {key:{"run":run,"path":paths[key]} for key,run in cases.items()}
    return results


def examples(rows, traces):
    lookup = {(r["version"],r["suite"],r["scene"],int(r["run"])):r for r in rows}
    result=[]
    for group, scene, run, label, note in EXAMPLES:
        entries = []
        for v in (OLD,NEW):
            r = lookup[v,group,scene,run]
            path, events, *team = traces[v][group][scene]
            # The initial forest lanes counted events without logging their coordinates.
            gully = scene.endswith("GULLY")
            legacy = group=="wildheat" and v==OLD and not events
            if not legacy and len(events)!=n(r,"spread")+n(r,"flow")+n(r,"sparks"):
                raise ValueError(f"Spread log does not match CSV ({group} {scene} {v})")
            pack = group.startswith(("pack","walk"))
            lost = group=="approach" and n(r,"lost") and 1<len(path)<170 and path[-1][1]<-5
            if not lost and len(path)!=(240 if scene.startswith("ROAD") else
                           170 if group=="approach" else 145 if group=="choices" else
                           190 if pack or group in ("spread","surprises","nether","falls","repeatfire","seam","sparks","ditch") else
                           180 if gully else 110 if group=="stroll" else 170 if group in ("air20","corner","midcorner","descent","takeoff","rims") else 140):
                raise ValueError(f"Unexpected trace length for {group} {scene}")
            entry={k:n(r,k) for k in ("release","arrived","reunited","firstPort","wolfDamage","requested","ports",
                                      "heatTick","heatX","heatY","heatZ","changedZ","airTicks","landAt","landingHeight",
                                      "seedX","seedZ","lip","spread","flow","hotBox","maxContact","slow","longest",
                                      "fireAge","placed","firstAir","bankFire","bankOverlap","contactX","contactY","contactZ",
                                      "editAt","editX","editZ","lost","directGap","jumps")}
            entry.update(path=path,events=events)
            if pack:
                if (not team or len(team[0])!=3 or any(len(p)!=190 for p in team[0])
                        or any(n(r,k) for k in ("packPorts","lost"))
                        or bool(n(r,"ports"))!=(n(r,"firstPort")>0)):
                    raise ValueError(f"Need uninterrupted pack trajectories in {group} {scene}")
                entry.update(team=team[0],packHome=n(r,"packHome"),lastHome=n(r,"lastHome"),
                             allyDamage=n(r,"allyDamage"),startWalk=n(r,"startWalk"),firstSpread=n(r,"firstSpread"))
            entries.append(entry)
        result.append(dict(group=group,scene=scene,run=run,label=label,note=note,tracks=entries))
    return result


def aggregate(rows):
    by = defaultdict(list)
    for r in rows:
        by[r["suite"]].append(r)

    def select(group,names):
        return [r for r in by[group] if r["scene"] in names.split()]
    dynamic = by["spread"]+by["nether"]+by["surprises"]+by["falls"]
    actual = [r for r in dynamic if n(r,"flow")+n(r,"spread")>0]
    live = [r for r in dynamic if n(r,"propagating")>0]
    stats = {
        "main":[r for r in rows if r["suite"] in SUITES],
        "rough":[r for r in by["rough"] if r["scene"]!="LOCKEDLEAF"],
        "pack":select("mixed","PACKCOAL PACKCRAGS PACKHATCH"),
        "mixedOpen":select("mixed","ANGLEDPAIR ANGLEDHATCH ANGLEDPEAK SKIRT MOVETRAIL "
                                  "PACKCOAL PACKCRAGS PACKHATCH SOULFLAME TIGHTROD RODGATE DANGLING"),
        "mixedRisk":select("mixed","LOWSOUL FROSTED SHORTPOST SOULPIT DOORSLAM SPILLPAD COLLAPSEPAD COLDPAWS"),
        "snow":select("winter","SNOWPAD SNOWLEVEL SNOWPAIR"),
        "icicle":select("winter","ICICLE"),
        "winterRisk":select("winter","SNOWDEEP LOWICICLE"),
        "clear":select("ground","COALS HOTPAIR EMBER CAMP BRAMBLE")+select("mixed","SOULFLAME"),
        "tunnel":select("ground","LOWCOAL HOTROOF"),
        "wild":by["nature"]+by["wild"],
        "fire":[r for r in dynamic if not r["scene"].startswith("LAVA")],
        "lava":[r for r in dynamic if r["scene"].startswith("LAVA") and r["suite"] in ("spread","surprises")],
        "fast":by["nether"]+by["falls"],
        "dynamic":dynamic, "actual":actual, "live":live,
        "advancing":[r for r in dynamic if n(r,"advancing")>0],
        "close":[r for r in dynamic if n(r,"within3")>0],
        "overlap":[r for r in dynamic if n(r,"occupied")>0],
        "blocked":select("nether","LAVAPASS"),
        "valley":select("nether","LAVAVALLEY"),
        "waiting":select("nether","LAVASTEP")+select("falls","LAVACREST"),
        "dryPost":by["drystep"]+by["drycrest"],
        "spreadWay":[r for r in dynamic if not (r["suite"]=="nether" and r["scene"]=="LAVAPASS")],
        "forced":select("heat","RUNFIRE RUNFLOW FOOTSTEP UNDERFOOT"),
        "spill":select("heat","SPILL TRICKLE FALLING SPLASH DRIFTING"),
        "static":select("heat","FIRE SOURCE FLOW BANK PIT CURTAIN FLAME DIKE"),
        "stroll":[r for r in by["stroll"] if r["scene"]!="RESTDRY"],
        "changes":by["changes"],
        "road":by["road"]+by["hills"], "seam":by["seam"], "air":by["air"], "lateair":by["lateair"], "air20":by["air20"],
        "road20":by["road20"],
        "normal":by["normal"], "normalHeat":by["slowfire"]+by["slownether"],
        "sparks":by["sparks"], "ignited":[r for r in by["sparks"] if n(r,"sparks")>0],
        "windbank":by["windbank"], "woodbank":by["woodbank"], "gully228":by["gully228"],
        "uphill":select("rims","RIMUP RIMSHIFT RIMFIRE"),
        "reject":select("rims","RIMLAVA RIMROOF RIMWIDE"), "adjust":select("rims","RIMBREAK RIMPOUR RIMIGNITE"),
        "repeatfire":by["repeatfire"], "corner":by["corner"],
        "packfire":by["packfire"], "packnether":by["packnether"],
        "packhead":[r for r in rows if r["suite"].startswith("packhead")],
        "walkflow":[r for r in rows if r["suite"].startswith("walkflow")],
        "walkpace":[r for r in rows if r["suite"].startswith("walkpace")],
        "walknormal":by["walknormal"],
        "groveheat":by["wildheat"]+by["natureheat"],
        "verifyland":by["verifyland"], "verifyheat":by["verifyheat"],
        "litter":by["litter"], "sideflow":by["sideflow"], "airbank":by["airbank"],
        "wateredge":by["wateredge"], "dryedge":by["dryedge"], "takeoff":by["takeoff"],
        "lipfire":by["lipfire"], "pawtest":by["pawtest"],
        "narrow":select("throat","NARROWLAVA"), "dowse":select("throat","DOWSE"),
        "chicane":select("chicane","BARRICADE"),
    }
    for k in ("FIREGROVE","LAVAGROVE","FIREGULLY","LAVAGULLY"):
        stats[k]=[r for r in stats["groveheat"] if r["scene"]==k]
        stats["verify"+k]=select("verifyheat",k)
    for k in ("LAVABRUSH","LAVACUT","LAVAWOODS"):
        stats[k]=select("sparks",k)
    for k in ("LAVAWOOL","LAVAPLANKS","LAVASTONE"):
        stats[k]=select("ditch",k)
    for k in ("EDGESIDE","EDGESHORT","EDGEDEEP","EDGELOW"):
        stats[k]=select("descent",k)
    for k in ("WIDEIGNITE","WIDEBUCKET"):
        stats[k]=select("takeoff",k)
    for tick in range(1,7):
        stats[f"edge{tick}"]=[r for r in by["corner"]+by["midcorner"] if n(r,"airTicks")==tick]
    out = {key:summary(part) for key,part in stats.items()}
    out["clear"]["over"]=count(stats["clear"],"over")
    out["forced"]["overlap"]=count(stats["forced"],"hazard")
    out["dynamic"]["clean"]=sum(n(r,"reunited")>0 and n(r,"thermalDamage")==0 and not n(r,"lost") for r in dynamic)
    return out


def report(rows,traces):
    stats = {v:aggregate([r for r in rows if r["version"]==v]) for v in (OLD,NEW)}
    paired = defaultdict(dict)
    fields = ("trials","passed","medianTicks","p95Ticks","ported","hurt","thermal","inLava","reunited",
              "onWay","withEvent","burned","lost","returned","packAll","terrainHits","contact","medianHome",
              "medianReturn","p95Return","mateDamage","teamHeat","teamHome","teamPorted","teamClean",
              "hung","falls","fallHurt","landed","usedShelf")
    for row in tables(rows):
        if row["suite"] in POLICY:
            continue
        if row["suite"] in SUITES or row["suite"].startswith(("pack","walk")) or row["suite"] in (
                                                      "stroll","normal","slowfire","slownether","repeatfire",
                                                      "road","hills","road20","wave","seam","sparks","rims","air","lateair","air20","atlas1","atlas2","chase",
                                                      "wildheat","natureheat","corner","throat","chicane","descent",
                                                      "litter","sideflow","midcorner","wateredge","dryedge","takeoff","verifyland","verifyheat",
                                                      "lipfire","pawtest","airbank","drystep","drycrest","ditch","windbank","woodbank","gully228","crosswind","twice",
                                                      "approach","lastbank",*RAISED):
            paired[row["suite"]+"/"+row["scene"]][row["version"]] = {k:row[k] for k in fields}
    fights = {}
    for scene in ("TEAMFUSE","CHASEFUSE","TAGCHASE","TAGPOWER"):
        group = "sticky" if scene.startswith("TAG") else "stalk"
        pair = []
        for v in (OLD,NEW):
            tr = traces[v][group][scene]
            row = next(r for r in rows if r["version"]==v and r["suite"]==group
                       and r["scene"]==scene and int(r["run"])==tr["run"])
            pair.append({**tr, **{k:n(row,k) for k in ("ownerDamage","ownerDied","firstBite","bites","exploded","blastGap","switchAt")}})
        if pair[0]["run"]!=pair[1]["run"]:
            raise ValueError(f"Different starting layouts for {scene}")
        fights[scene] = pair
    return {"examples":examples(rows,traces),"old":stats[OLD],"now":stats[NEW],
            "fights":fights,"policy":list(policies(rows)) + list(other_checks(rows)),
            "roads":list(roads(rows)), "landings":list(landings(rows)), "crossfire":list(crossing_fire(rows)),
            "twoFires":list(crossing_fire(rows,"twice")),
            "raised":{k:list(crossing_fire(rows,k)) for k in RAISED},
            "table":[[key,*[r[v] for v in (OLD,NEW)]] for key,r in paired.items()]}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--collect",nargs=2,type=Path,metavar=("OLD","NEW"))
    p.add_argument("--data",type=Path,default=HERE)
    p.add_argument("--output",type=Path,default=HERE/"terrain.html")
    args=p.parse_args()
    path=args.data/"paths.json.gz"
    rows=load(args.data/"trials.csv.gz")
    if args.collect:
        paths=collect(args.collect,rows)
        examples(rows,paths)
        path.write_bytes(gzip.compress(json.dumps(paths,separators=(",",":")).encode(),mtime=0))
    payload=report(rows,json.loads(gzip.decompress(path.read_bytes())))
    template=(HERE/"view.template.html").read_text(encoding="utf-8")
    raw=json.dumps(payload,ensure_ascii=False,separators=(",",":")).replace("<","\\u003c")
    args.output.write_text(template.replace("__REPORT_DATA__",raw),encoding="utf-8",newline="\n")
    print(len(payload["examples"]), "paired routes,",len(payload["table"]),"scenes",args.output)


if __name__=="__main__":
    main()
