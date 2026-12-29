# 3.88.0 측정

2026-12-29에 격리한 Paper 26.4에서 3.87.0 JAR과 같은 장면을 돌렸습니다. 서버 네 개를 나란히 켰으므로 `--timing` 값은 두 버전 사이의 비교로만 쓰세요.

```bash
python3 -B tests/paper/field/run.py PAPER_DIR JAR NEW_DIR LADDER,LADDERDOWN,VINES,TOWER,HOUSE,MAZE,BIGMAZE,GAP3,PIERS3,DROPGAP,DIVE,PLAINFAR --repeat 8 --timing
python3 -B tests/paper/field/run.py PAPER_DIR JAR NEW_DIR LIFT,BUBBLE,SWITCHBACKS,RAVINE,CAVE,TRAPDOOR,SHALLOWDIVE,LADDERCUT,LADDERHUNT,CAVEPACK,MINE,SEALED --repeat 8 --timing
```

| 파일 | 내용 |
|---|---|
| `new-courses-*.csv` | 새 `AtlasLane` 24개 장면, 8번씩. `arrived`는 닿은 틱, `firstPort`는 첫 순간이동 틱, `climb`은 매달린 틱 |
| `known-courses-*.csv` | 기존 `RouteLane` 58개 장면, 5번씩 |
| `monsters-*.csv` | `EntryLane`과 `SkirmishLane` 18개 장면, 8번씩 |

- `LADDERCUT`은 오르는 중에 사다리가 끊기고 `SEALED`는 길이 없습니다. 두 장면은 순간이동하는 것이 맞습니다.
- 장면은 이벤트 없이 블록을 놓으므로 `Atlas`의 복사본이 앞 장면의 모양일 수 있습니다. 판정이 이상하면 그 장면만 따로 돌리세요.
- 모험 검사(`tests/paper/adventure`)의 `ROUGH`를 두 번씩 돌린 값은 3.87.0이 초당 5.04칸, 정지 5.1%와 4.8%, 이 버전이 4.92칸과 5.00칸, 정지 4.9%와 4.8%입니다. 처음에는 멈추는 시간이 20%였고, 턱 앞에서 멈췄다 뛰는 것과 내리막 한 칸마다 속도를 줄이는 것이 원인이었습니다.
- `ZOMBIES`(16판)와 `LEDGE`(12판)는 다섯 번씩 돌렸습니다. 주인이 맞은 횟수는 80판에서 3번과 8번, 떨어진 늑대는 60판에서 3번과 7번입니다. `ZOMBIES`에서 새 이동이 켜진 것은 16판 가운데 한 번이라 우연으로 보지만, 판이 적어 확실하지는 않습니다.
