# 검을 든 상대가 물러날 때와 늑대가 빠져나와야 할 때

[측정값](../../results/3.49.4/README.md) · [실행 준비](README.md) · [다른 구석과 수레](CORNERS.md)

Paper 26.4 빌드 64와 Java 25에서 다음 명령을 실행했습니다. 3.49.3도 JAR과 출력 폴더를 바꿔 반복합니다. `PAPER_DIR`은 약관 동의 후 한 번 실행한 로컬 Paper 폴더입니다. 시험 서버가 임시 월드를 사용합니다.

```text
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/tracking --tracking --repeat 12
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/trackinglive --tracking --repeat 1 --realtime
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/recovery --recovery --repeat 12
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/recoverylive --recovery --repeat 1 --realtime --scenes pit,nook,slot,soul,pane,lip,hinge,push,driven,coast,scaffold,flow,brook,petals,thorn,weight,low,unsafe
```

기본은 가속 검사이고 `--realtime`은 정상 속도입니다. `--trace`를 붙이면 임시 서버 로그에서 위치와 목표의 차이를 추적할 수 있습니다. 모의 플레이어가 바라보는 방향, 발판, 공격 시점이 고정되어 있습니다. 늑대의 체력은 관측 도중 사망하지 않도록 400으로 늘렸습니다. 이 값은 실험용 플러그인에만 있습니다.

## 조준과 뒷걸음 11종

- `aim`, `right`, `left`, `walk`, `wide`는 5.2칸 거리에서 출발합니다. 시선을 0°, ±18° 또는 32° 틀고 뒤로 걷다가 중심 거리 2.35칸 안에서 공격 기회가 오면 늑대를 바로 겨눕니다. `circle`과 `clockwise`는 반지름 7칸의 원을 양방향으로 돕니다.
- `pause`는 65~109틱에 멈춥니다. `watch`는 제자리를 지킵니다. `turn`은 90틱부터, `back`은 처음부터 등을 보입니다. 190틱이 되면 모든 장면에서 등을 보이고 이후 120틱까지 첫 물기를 기다립니다.
- `entries`는 상대가 정면을 유지할 때 늑대 자신이 거리를 0.02칸보다 많이 좁히며 검 사거리 안으로 들어간 횟수입니다. `ready`는 정면에서 물기 거리와 대기 시간을 모두 만족한 틱, `late`는 전반에 이미 돌아선 상대로 첫 물기를 기다린 틱입니다.

## 탈출과 재공격 36종

| 장면 | 확인할 행동 |
|---|---|
| `pit pocket reversepit nook slot low sealed scorch void` | 한 칸 턱, 좌우 반전, 막다른 길, 천장이나 위험한 착지점이 있는 구석에서 나갈 수 있는가 |
| `soul postage lip hinge rail pane gate unsafe` | 영혼 모래, 모루, 열린 다락문, 유리판과 울타리 문에서 지지면을 구별하고 낭떠러지를 피하는가 |
| `tide shallows push driven coast` | 물가에서 두 번째 벽에 밀리기 전에 빠지고 상대가 돌아서면 다시 쫓는가 |
| `flow wash brook stream` | 얕은 물살에 맞서 양방향으로 실제 이동하는가 |
| `shadow scaffold slit spur` | 머리 위 블록 또는 비계가 있는 구석에서 공격 주기와 출구 판단이 맞물리는가 |
| `sting petals thorn terrace weight open` | 가시덤불과 시든 장미, 아래층으로 이어진 길, 떨어지는 모루와 빈 평지에서 개입할 때를 구별하는가 |

기본은 8틱부터, 지형을 바꾸거나 식물에서 벗어날 시간을 두는 장면은 86틱부터 공격합니다. 공격이 성립하면 11틱 뒤 다시 시도합니다. `spur brook stream`은 13틱 간격입니다. 190틱부터 등을 보입니다. 수영장 5종은 지형을 유지하고 620틱까지, 나머지는 중심 주변을 열고 310틱까지 측정합니다. 후반 물기는 막힌 원래 지형을 혼자 돌파했다는 뜻으로 해석할 수 없습니다.

- `cleared`는 전반에 시작점에서 수평으로 1.5칸 넘게 벗어나 접지한 적이 있는지 나타냅니다. 수영장에서는 물속 이동도 인정합니다. `arrived`는 첫 도달 틱입니다. 밀려난 이동도 포함됩니다.
- `idle`은 기준점에서 수평 0.2칸 안에 머문 최장 연속 틱입니다. 기다림과 실제 고착을 구별하려면 피격과 지형을 함께 봅니다. `hops`에는 피격으로 튀어 오른 경우도 포함됩니다.
- `boxed`와 `cornerHits`는 수영장 두 벽에서 1.5칸 이내에 머문 틱과 그 안의 피격입니다. `crush`, `wither`, `burn`은 각각 압착, 시듦과 화상 계열의 피해 사건입니다.

## 공통 지표와 추가 반복

`direct`, `sweep`, `bites`는 전반의 직격, 휩쓸기, 물기입니다. `chain`은 물기로 끊지 못한 최대 피격 횟수입니다. `exposed`는 시야가 있고 플레이어의 눈에서 늑대 몸까지 3칸 이내이면서 물기 거리가 부족하거나 대기 중인 틱입니다. `firstAfterTurn`은 190틱부터 첫 물기까지 걸린 시간이며 -1이면 끝까지 확인하지 못한 경우입니다.

편차가 큰 장면은 기본 집계와 분리했습니다. 아래 첫 명령은 출력 폴더 이름을 `bow1`부터 `bow4`까지 바꿔 네 번, 둘째 명령은 `ice1`과 `ice2`로 두 번 실행합니다.

```text
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/bow1 --guard --repeat 30 --scenes archer --trace
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/ice1 --pressure --repeat 30 --scenes icepath,flat,skirmish --trace
python -B tests/paper/duel/compare.py --release 3.49.4 --repeats
```
