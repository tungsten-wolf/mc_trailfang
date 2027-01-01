# 좁은 곳의 싸움과 도망, 동료와의 충돌 검사

굴, 방, 다리를 글자로 그린 지도에서 만들고 실제 Paper에서 여러 판을 나란히 돌립니다. `PAPER_DIR`은 한 번 실행한 적이 있는 Paper 폴더입니다. 원래 폴더의 월드는 바꾸지 않습니다.

```bash
bash tests/paper/cave/run.sh PAPER_DIR releases/TrailFang-3.100.0.jar cave.log TUNNEL,BEND,ROOM
PROBE_OPTS="-Druns=12" bash tests/paper/cave/run.sh PAPER_DIR releases/TrailFang-3.100.0.jar cave.log FIGHT,BRIDGE
```

| 장면 | 보는 것 |
| --- | --- |
| `TUNNEL`, `BEND`, `LOOP`, `PAST`, `ROOM`, `ROOMS`, `CRAWL` | 체력이 10인 늑대가 좀비에게서 살아남는지 |
| `DEADEND`, `WIDE`, `ALCOVE`, `TWO` | 나갈 길이 없을 때 물러나며 무는지 |
| `BOW` | 궁수의 눈에서 벗어나는지 |
| `JAM`, `FLIGHT` | 동료가 길을 막았을 때와 좁은 곳에서 여럿이 물러날 때 |
| `FIGHT`, `FIGHTSOLO`, `FIGHTWIDE`, `FIGHTBEND`, `FIGHTLONG`, `FIGHTROOM`, `PITS` | 건강한 늑대가 주인을 지키며 싸우는 것 |
| `BRIDGE`, `DECK`, `POND`, `LEDGE` | 함께 걸을 때 몸이 겹치거나 떨어지는지 |

- `inside`는 두 늑대의 중심이 0.36블록보다 가까운 틱, `stuck inside 1s`는 1초 넘게 겹친 횟수, `fell`은 떨어진 늑대입니다. 나머지는 한 판의 평균입니다.
- **한 번에 여섯 장면, 50판 안쪽으로 나누어 돌리세요.** 그보다 많으면 늑대들이 한 틱의 탐색 한도(`performance.max-local-scans-per-tick`)를 나누어 써서 결과가 나빠집니다.
- `setTarget`은 이벤트를 내지 않습니다. 몬스터의 표적을 정할 때 `hunt`를 쓰지 않으면 늑대는 처음 맞을 때까지 쫓기는 줄 모릅니다.
- `-Dtrace=true -DtraceRun=N -Devery=5`는 N번째 판의 위치와 체력을 적습니다. N이 -1이면 모든 판을 적습니다. `-Drate`는 초당 틱 수입니다.
