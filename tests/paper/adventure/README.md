# 모험과 몬스터 전투 검사

주인을 따라다니는 늑대와 몬스터에게서 주인을 지키는 늑대를 실제 Paper에서 잽니다. 장면마다 땅과 가짜 주인, 늑대를 만들고 여러 판을 나란히 돌립니다. `PAPER_DIR`은 한 번 실행한 적이 있는 Paper 폴더입니다. 원래 폴더의 월드는 바꾸지 않습니다.

```bash
bash tests/paper/adventure/run.sh PAPER_DIR releases/TrailFang-3.68.0.jar probe.log PILLAR,SHAFT,IDLE
```

| 장면 | 보는 것 |
| --- | --- |
| `FLAT`, `FLATJUMP`, `BUMPS`, `HILL`, `ROUGH` | 달리는 주인을 따라가는 속도와 멈춘 시간(`stalled`) |
| `PILLAR`, `SHAFT` | 블록을 쌓고 올라가거나 수직으로 파고 내려가는 주인 |
| `NARROW`, `CRAGS` | 좁거나 험한 곳의 주인 옆으로 순간이동하는지 |
| `IDLE`, `RIDGE` | 주인보다 높은 곳에 있는 시간 |
| `CLIFF`, `BRIDGE` | 벼랑길과 한 칸 다리에서 떨어지거나 멈추는지 |
| `MINE`, `QUARRY` | 캐는 주인의 시야 안에 있는 시간 |
| `BURROW`, `DESCENT`, `CAVERN` | 한 칸 굴, 계단 굴, 동굴로 이어지는 굴을 파는 주인. 늑대가 굴 안과 입구 앞에 있던 시간 |
| `AMBUSH` | 굴 안에서 뒤로 다가오는 좀비. 밖에서 기다리던 늑대가 제때 들어오는지 |
| `DROP4`, `DROP6`, `FEATHER6`, `FEATHER8` | 벼랑 아래의 주인. 순간이동할 자리가 있어 뛰어내리면 안 됨 |
| `LEAN4`, `LEAN7`, `LEAN44` | 순간이동할 자리가 없는 벼랑. 한 번만 뛰는지, 두 번째는 1분을 기다리는지 |
| `STEPS4`, `RAMP`, `LEDGES`, `MOUNTAIN` | 벼랑이 이어진 길, 돌아갈 비탈, 세 칸 턱, 가파른 산 |
| `SKELETON`, `ZOMBIES`, `LEDGE` | 몬스터를 나누어 맡는 것, 주인이 맞은 횟수, 벼랑 끝의 싸움 |
| `CREEPER`, `CREEPERS`, `FUSE` | 뒤에서 오는 크리퍼와 달아나는 속도 |

- 장면을 많이 넣을수록 늑대가 많아져 길찾기 한도를 나누어 씁니다. 한 번에 두세 장면씩 돌리고, 한도를 볼 때만 여러 장면을 함께 넣으세요.
- `PROBE_OPTS="-Dverbose=true"`는 순간이동, 첫 물기, 주인이 맞은 때와 시야에 든 늑대를 적습니다. `-Dtrace=true -DtraceRun=N`은 N번째 판 늑대의 위치와 속도를 틱마다 적습니다.
- 시작할 때 땅을 만드느라 서버가 10초쯤 멈췄다는 기록이 남을 수 있습니다.
