# 수레 옆 방패와 구석 탈출

[기본 검사 준비](README.md) · [두 버전의 측정 결과](../../results/3.49.3/README.md) · [기존 지형·폭발 장면](PRESSURE.md)

Paper 26.4 빌드 64, Java 25에서 사용한 실행 명령입니다. 저장소 루트에서 `PAPER_DIR`을 실제 경로로 바꾸고, 3.49.2도 JAR 이름과 출력 폴더를 바꿔 실행합니다. 임시 서버에 새 월드를 만들며 GuardLab은 필요하지 않습니다.

```text
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.3.jar out/corners --corners --repeat 12
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.3.jar out/cornerlive --corners --repeat 1 --realtime --scenes pot,crate,reverse,hot,wall,quick,water,trench,roof,remove,shut
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.3.jar out/piles --piles --repeat 22
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.3.jar out/shieldrepeat --piles --repeat 22
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.3.jar out/pilelive --piles --repeat 1 --realtime
```

`--realtime`은 정상 속도, 기본값은 틱 가속입니다. `--trace`를 붙이면 이동과 목표 좌표가 임시 실험의 로그에 남습니다. 공개된 자료는 `python -B tests/paper/duel/compare.py`로 다시 집계할 수 있습니다. `shieldrepeat`는 새 월드에서 `piles`를 같은 순서로 한 번 더 측정합니다. 정상 속도 장면은 한 번씩만 실행하므로 일반화하기 어렵습니다.

## 공통 조건

- [측정 도구](DuelChecks.java)가 경비 모드의 성체 늑대와 모의 상대를 배치하고 2틱에 전투를 시작합니다. 앉기 목표는 실험에서만 제거합니다. 갑옷 없는 늑대의 체력은 400입니다. 모의 상대의 체력은 매 틱 구석 장면에서 20, 수레 장면에서 400으로 복구합니다. 무적 시간과 실제 피해 이벤트는 유지합니다.
- `direct`와 `sweep`은 190틱 전 늑대가 맞은 직격과 휩쓸기입니다. `bites`는 그때까지 모의 상대에게 피해가 들어간 물기 횟수입니다. 방패에 막혀 피해가 0인 공격은 제외합니다. 어느 쪽도 체력이나 승률을 뜻하지 않습니다.
- 190틱에 상대가 등을 보이고 310틱까지 관찰합니다. `firstAfterTurn`은 190틱부터 첫 물기까지 걸린 틱 수이며, 성공하지 못하면 -1입니다. `ports`는 늑대 순간이동 이벤트 수입니다.

## 모서리 23종

[CornerChecks.java](CornerChecks.java)에서 늑대 한 마리를 직각 유리벽 안쪽에 둡니다. 상대는 매 틱 늑대의 몸을 조준합니다. 46틱부터 눈앞 3블록의 첫 충돌이 늑대일 때 다이아몬드 검으로 공격하며 다음 공격까지 최소 13틱을 기다립니다. `quick`은 7틱부터 공격합니다. 190틱에 추가한 장애물과 낭떠러지를 정리하고 상대가 비켜섭니다.

| 장면 | 차이 |
|---|---|
| `pot`, `compost`, `stone`, `glass` | 장식된 도자기, 퇴비통, 돌, 유리로 울타리를 좁힙니다. |
| `perch`, `crate`, `reverse` | 도자기나 퇴비통 위쪽에서 공격하거나 도자기 배치를 대칭으로 바꿉니다. |
| `slab`, `shriek`, `poppy` | 아래쪽 반 블록, 스컬크 비명체, 양귀비를 설치합니다. |
| `wall`, `mirror`, `quick`, `offset` | 추가 블록 없이 방향과 공격 시작 시점, 접근 각도를 바꿉니다. |
| `water`, `trench` | 깊이 두 칸인 물에서 먼 물가와 가까운 물가를 비교합니다. |
| `roof`, `embers`, `gap` | 한쪽 출구에 낮은 천장, 마그마 바닥 또는 구덩이를 둡니다. |
| `cliff`, `hot`, `remove`, `shut` | 낭떠러지, 마그마 벽, 23틱에 착지점 제거, 19틱에 두 번째 입구 차단을 시험합니다. |

설치 장면에서는 18틱과 32틱(`shut`은 18틱과 19틱)에 블록을 놓습니다. 모의 플레이어의 눈에서 4.5블록 안에 실제로 닿는 지지면을 찾으면 `attempts`를 올립니다. 블록의 충돌 상자와 양쪽 몸이 겹치지 않고 설치 이벤트가 승인된 횟수가 `placed`입니다. 이동한 늑대가 설치를 막을 수 있습니다. 정해진 위치의 블록과 이벤트를 사용하므로 클라이언트에서 직접 설치할 때의 모든 규칙을 검사하지는 않습니다.

- `exposed`는 검을 든 동안 시야가 통하고 눈에서 늑대의 몸까지 3블록 이내지만 늑대에게는 아직 거리가 멀거나 물기 대기 중인 틱입니다. 검이 실제로 맞은 사건은 별도로 셉니다. `chain`은 늑대가 피해를 주지 못한 채 연달아 맞은 최대 횟수입니다.
- 모서리에서 벗어난 정도는 배치 방향에 맞춰 X와 Z의 부호를 통일한 뒤 큰 값으로 봅니다. 출발값은 0.5입니다. 18틱(`quick`은 7틱)부터 190틱 직전까지 `before`는 두 번째 설치 시점까지 1.3, `side`는 46틱 전에 1.4, `escaped`는 관찰 중 2.1을 넘었는지 기록합니다. `outside`는 4.2를 넘고 처음 바닥 높이 이상에서 발이 땅에 닿았는지 봅니다. 물속 탈출과 실제 검 사거리 이탈은 각각 추격 재개와 노출도 같이 봐야 합니다.
- `pinned`는 검을 든 뒤 위 값이 1.05 미만인 틱, `entered`는 원래 바닥보다 0.78블록 넘게 높은 곳에 착지해 있는 틱, `water`는 물에 있는 틱입니다. `hot`은 뜨거운 바닥 피해 횟수입니다. `falls`는 원래 바닥보다 2.5블록 넘게 내려간 개체 수입니다.

## 방패와 수레 7종

[PressureChecks.java](PressureChecks.java)에서 1틱에 미점화 TNT 수레 여섯 대를 한곳에 둡니다. 상대는 3틱에 방패를 들고 수레를 봅니다. 22틱에 방패가 실제로 올라왔는지 확인합니다. 기본은 늑대 네 마리입니다.

| 장면 | 수레와 상대의 수평 간격 | 달라지는 조건 |
|---|---:|---|
| `facing`, `solo` | 2.5블록 | 방패 고정, 네 마리와 한 마리 |
| `close`, `alone` | 1.4블록 | 방패 고정, 네 마리와 한 마리 |
| `watching` | 2.5블록 | 105틱부터 가장 가까운 늑대를 봅니다. |
| `late`, `ignited` | 2.5와 1.4블록 | 네 마리가 접근하는 동안 첫 수레에 불을 붙입니다. |

- `fuseAt`은 점화 시점입니다. 22회 실행 시 82틱부터 166틱까지 4틱 간격이며, 정상 속도 한 번은 82틱입니다. 첫 수레가 유효하고 실제 점화됐는지 확인합니다. 남은 도화선 시간은 12틱입니다. 점화한 장면에서는 184틱에 남은 수레를 치웁니다. 미점화 장면은 수레를 남기며 `fuseAt`은 -1입니다. 190틱부터 방패를 내리고 물러납니다.
- `beforeFuse`는 점화 직전까지의 물기입니다. 미점화 장면에서는 `bites`와 같습니다. `earlyTrials`는 집계 시 이 값이 1 이상인 시행 수입니다. `near`는 5틱부터 점화 또는 190틱 전까지 첫 수레 중심에서 2블록 미만인 늑대 수를 매 틱 합친 값입니다.
- `blastHits`는 늑대가 실제 폭발 피해를 받은 이벤트 수이며, `blastLoss`는 각 시행의 최종 피해 합에 10을 곱해 반올림한 값입니다. 한 번의 연쇄 폭발이 여러 피해 이벤트를 낼 수 있습니다. 블록 파괴는 막았습니다. 검을 휘두르지 않는 장면이므로 여기서 `exposed`가 0인 것은 안전을 뜻하지 않습니다. 다른 열은 [기존 위험 검사](PRESSURE.md)와 같습니다.
