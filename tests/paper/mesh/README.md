# 히트박스 메쉬 비교

Java 25와 Python 3.10 이상에서 이미 한 번 실행한 Paper 26.4 폴더를 `PAPER_DIR`로 지정합니다. 실행기는 Paper 실행 파일과 라이브러리, 이용 약관 파일만 복사하고 임시 월드를 만듭니다. GuardLab은 필요 없습니다. 시험용 플러그인은 검사를 마치면 서버를 종료하므로 실제 서버에 설치하지 마세요.

```text
python tests/paper/mesh/run.py PAPER_DIR releases/TrailFang-3.48.1.jar out/on --mesh on
python tests/paper/mesh/run.py PAPER_DIR releases/TrailFang-3.48.1.jar out/off --mesh off
python tests/paper/mesh/run.py PAPER_DIR releases/TrailFang-3.48.1.jar out/follow --mesh follow
python tests/paper/mesh/run.py PAPER_DIR releases/TrailFang-3.48.1.jar out/combat --mesh combat
python tests/paper/mesh/run.py PAPER_DIR releases/TrailFang-3.48.1.jar out/pane --mesh on --pane
python tests/paper/mesh/run.py PAPER_DIR releases/TrailFang-3.48.1.jar out/changes --mesh on --plan tests/paper/mesh/plan-changes.txt --realtime
```

같은 경로에 결과를 덮어쓰지 않습니다. 각 폴더의 `results.txt`에는 측정값만 기록합니다. 진단용 `probe.log`에는 로컬 경로와 서버 정보도 들어갈 수 있습니다.

## 이동과 비용

기본으로 `plan-chase.txt`, `plan.txt`, `plan-edges.txt`를 순서대로 실행합니다. 한 행은 `지형 상황 늑대수 반복수 [첫 번호]`입니다. 같은 번호는 같은 지형을 만듭니다. 월드 배치와 늑대의 실제 움직임은 [MeshProbe](probe/MeshProbe.java)에서 확인할 수 있습니다.

- `follow`는 약 25블록 떨어진 주인과 거리가 3.4블록 미만이 되면 도착입니다. `chase`는 등을 보인 상대에게 2블록 미만으로 접근하면 도착입니다. `walk`는 오가는 주인을 400틱 동안 따라갑니다. 왕복은 도착률 계산에서 제외합니다.
- `ticks`는 도착한 늑대들의 평균 시간, `way`는 이동 거리입니다. 왕복에서 `way`는 주인과의 평균 거리입니다. `still`은 정지한 틱, `ports`는 순간이동 횟수, `falls`는 기준 높이보다 1.5블록 넘게 아래에 있던 늑대별 틱의 합입니다.
- `meshed`는 메쉬가 이동을 지시한 때부터 최대 2틱까지를 포함한 늑대별 틱의 합입니다. `followMesh`와 `combatMesh`는 이동을 요청한 목적별로 나눕니다. 추격 장면 중에도 주인에게 복귀하면 따라가기가 동작할 수 있습니다. 구분이 없던 JAR에는 `-1`을 기록합니다.
- `PLAN`의 `cold`는 처음 읽은 지형, `warm`은 한 번 계산해 둔 지형입니다. 각각 12회 중 중앙값을 ms로 기록합니다. `ms/tick`, `p50`, `p95`는 해당 장면에서 관측한 서버 전체 틱 처리 시간의 평균, 중앙값과 95백분위입니다. 다른 작업량이나 틱 가속에 따라 달라집니다.

## 지형 변경

`--pane`은 유리판에 연결된 돌만 모의 플레이어가 파괴합니다. 3틱 뒤 같은 지도에서 판정한 `after`와 새 지도의 `fresh`를 비교합니다. `sameMap true`는 기존 지도에서 인접 블록을 다시 읽었는지 확인할 때 사용합니다.

`--realtime`은 서버 속도를 20 TPS로 둡니다. `plan-changes.txt`는 늑대가 약 4.5블록 앞까지 오면 네 칸을 바꿉니다.

| 조건 | 변화 |
|---|---|
| `cut` | 모의 플레이어가 유리 발판을 직접 파괴 |
| `gravel` | 자갈 아래 받침을 부숴 자갈을 떨어뜨림 |
| `silent` | 일반 파괴 이벤트 없이 발판을 공기로 바꿈 |
| `cactus` | 일반 설치 이벤트 없이 선인장을 배치 |

`CHANGE`의 `tick`과 `blocks`로 변경 시점과 네 칸이 바뀌었는지 확인합니다. `after`에는 변경 후 관측된 메쉬 이동 신호가 모두 포함됩니다. 다시 계산한 경로나 주인에게 돌아가는 동작도 들어가므로 이 수치로 오래된 경로를 그대로 따른 시간을 단정할 수 없습니다. `hurt`로 체력 손실 여부를 함께 봅니다.

## 기존 셸 실행기

```bash
tests/paper/mesh/run.sh PAPER_DIR releases/TrailFang-3.48.1.jar tests/paper/mesh/plan.txt out/on.log on
PROBE_FLAGS=-Drealtime=true tests/paper/mesh/run.sh PAPER_DIR releases/TrailFang-3.48.1.jar tests/paper/mesh/plan-changes.txt out/changes.log on
```

`PROBE_FLAGS=-Ddump`를 붙이면 첫 늑대의 위치와 경로를 틱마다 기록합니다.
