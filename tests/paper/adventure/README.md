# 모험과 몬스터 전투 검사

주인을 따라다니는 늑대와 몬스터에게서 주인을 지키는 늑대를 실제 Paper에서 잽니다. 장면마다 땅과 가짜 주인, 늑대를 만들고 여러 판을 나란히 돌립니다. `PAPER_DIR`은 한 번 실행한 적이 있는 Paper 폴더입니다. 원래 폴더의 월드는 바꾸지 않습니다.

```bash
bash tests/paper/adventure/run.sh PAPER_DIR releases/TrailFang-3.67.1.jar probe.log PILLAR,SHAFT,IDLE
```

| 장면 | 보는 것 |
| --- | --- |
| `FLAT`, `FLATJUMP`, `BUMPS`, `HILL`, `ROUGH` | 달리는 주인을 따라가는 속도와 멈춘 시간(`stalled`) |
| `PILLAR`, `SHAFT` | 블록을 쌓고 올라가거나 수직으로 파고 내려가는 주인 |
| `NARROW`, `CRAGS` | 좁거나 험한 곳의 주인 옆으로 순간이동하는지 |
| `IDLE`, `RIDGE` | 주인보다 높은 곳에 있는 시간 |
| `CLIFF`, `BRIDGE` | 벼랑길과 한 칸 다리에서 떨어지거나 멈추는지 |
| `MINE`, `QUARRY` | 캐는 주인의 시야 안에 있는 시간 |
| `SKELETON`, `ZOMBIES`, `LEDGE` | 몬스터를 나누어 맡는 것, 주인이 맞은 횟수, 벼랑 끝의 싸움 |
| `CREEPER`, `CREEPERS`, `FUSE` | 뒤에서 오는 크리퍼와 달아나는 속도 |

- 장면을 많이 넣을수록 늑대가 많아져 길찾기 한도를 나누어 씁니다. 한 번에 두세 장면씩 돌리고, 한도를 볼 때만 여러 장면을 함께 넣으세요.
- `PROBE_OPTS="-Dverbose=true"`는 순간이동, 첫 물기, 주인이 맞은 때와 시야에 든 늑대를 적습니다. `-Dtrace=true -DtraceRun=N`은 N번째 판 늑대의 위치와 속도를 틱마다 적습니다.
- 시작할 때 땅을 만드느라 서버가 10초쯤 멈췄다는 기록이 남을 수 있습니다.
