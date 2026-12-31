# 습격 막기 확인

`/guard raid`를 실제 Paper에서 처음부터 끝까지 돌려 봅니다. 한 번 구동한 Paper 폴더가 필요합니다. 임시 폴더에 `practice` 평지 월드를 만들고 `127.0.0.1`, 최대 한 명으로 실행한 뒤 스스로 종료합니다.

```text
python tools/duel/compile_lab.py
bash tests/paper/raid/run.sh PAPER_DIR releases/TrailFang-3.82.0.jar build/GuardLab-1.15.0.jar raid.log
JAVA_OPTS="-Drate=400 -Dtimes=10 -Drounds=1:3:stand" KEEP=기록폴더 bash tests/paper/raid/run.sh …
```

- `rounds`는 `습격자:늑대:주인의 행동`입니다. 주인은 가만히 있거나(`stand`), 가까운 습격자를 때리거나(`fight`), 문 하나 있는 벽 안에 있거나(`wall`), 막힌 벽 안에 있거나(`box`), 한 대 맞으면 가까운 습격자에게서 8초 동안 달아나거나(`run`), 깊은 강으로 헤엄쳐 가며 때리거나(`river`), 도중에 끝내거나(`stop`), 접속을 끊습니다(`quit`). 끝에 `:diamond`를 붙이면 다이아 습격자입니다(`2:4:fight:diamond`).
- `-Darena=flat`은 예전 평지 대련장에서 돌립니다. 생략하면 야생 대련장입니다.
- `RaidProbe`의 `-DraidTimeout=7200`은 한 판의 종료를 최대 7,200틱까지 기다립니다. 기본은 2,400틱입니다. 오래 달아나는 주인을 비교할 때 두 버전에 같은 값을 씁니다.
- `rate`는 초당 틱 수, `times`는 반복 횟수입니다. `KEEP`은 관측실에서 볼 기록을 남기고, `OVERLAY`는 서버 폴더에 더할 파일(데이터팩 등)이 든 폴더입니다.
- 습격자가 멀리서 접속 알림과 함께 나타나는지, 사람보다 빠르지 않은지, 끝난 뒤 습격자와 늑대, 저장 파일, `/tf wolves` 목록에 아무것도 남지 않는지 봅니다. 마지막에는 땅을 파고 상자와 용암을 놓은 뒤 다른 대련(`/guard 2`, `owner`, `neutral`, `diamond 4`)과 `/guard arena`를 차례로 실행해, 땅이 모두 되돌아오고 늑대가 땅 위에 서는지 봅니다. 하나라도 틀리면 `PROBE FAIL`과 종료 코드 1입니다.

주인도 네트워크 없이 만든 서버 플레이어(`Fake`)라 밀려나지 않습니다. 이기고 지는 횟수로 전술을 평가하지 마세요. 실제 클라이언트에서 보이는 모습은 확인하지 않습니다.

## 마주 서 있기 확인 (`StandProbe`)

```text
JAVA_OPTS="-Dtimes=4" bash tests/paper/raid/run.sh PAPER_DIR releases/TrailFang-3.82.0.jar build/GuardLab-1.15.0.jar stand.log StandProbe
```

실제 플레이어가 이긴 판에서 늑대가 가만히 서 있거나 맞기만 하던 자리를 야생 대련장에 다시 만듭니다. 상대는 그 자리에 서서 가장 가까운 늑대를 쿨타임마다 칩니다.

- 장면: 흘러내리는 용암(`creep`), 떠서 다시 붓는 용암(`scoop`), 부은 물 건너편의 한 칸 높은 물가(`stream`), 비탈(`slope`, `slope2`, `slope3`), 대련장 유리벽 앞(`wall`), 구덩이 위에서 때리기(`pit`, 한 마리), 골짜기(`valley`), 바위 턱(`ledge`), 바위틈(`nook`), 나무 위(`canopy`), 절벽 아래(`drop`). `-Dscenes=pit,stream`처럼 고릅니다.
- `bites`는 문 횟수, `hits`는 맞은 횟수, `first`는 처음 문 틱, `lava`는 용암에 닿은 틱의 합, `standing`은 늑대가 멈춰 있던 시간의 비율입니다. 늑대는 죽지 않습니다. 한 장면은 600틱(`-Deach`)입니다.
- `stream`은 되풀이할수록 물이 넓게 퍼져 어려워집니다. 버전을 비교할 때는 `times`를 같게 하세요.

## 야생집에서 당하기 (`HouseProbe`)

```text
JAVA_OPTS="-Drate=400 -Dtimes=4" bash tests/paper/raid/run.sh PAPER_DIR releases/TrailFang-3.82.0.jar build/GuardLab-1.15.0.jar house.log HouseProbe
```

실제 판에서 플레이어가 야생집의 경비 네 마리에게 한 일을 되풀이합니다. `-Dscenes`로 고릅니다.

- `pool`: 물을 부은 방을 걸어 다니며 가장 가까운 늑대를 칩니다. `-Ddry=true`는 물을 붓지 않습니다. 판마다 많이 흔들리니 8판 이상 돌리세요.
- `lava`, `gravel`: 때리지 않고 경비를 벽으로 가둔 뒤 용암이나 자갈을 붓습니다. `dead`는 죽은 늑대, `walled`는 한꺼번에 갇힌 늑대의 최대 수입니다.
- `guest`: 방 안을 걷고 벽을 쌓기만 합니다. `bites`가 0이어야 합니다. 앞 장면의 평판이 남으므로 이 장면만 따로 돌리세요.
- `merged`는 두 마리가 겹친 틱, `astray`는 뛰는 쪽을 보지 않고 난 틱, `scared`는 불이 꺼졌는데 빠르게 달린 틱, `near`는 플레이어의 세 칸 안에 있던 틱입니다. 한 판의 값은 흔들리므로 이전 JAR과 함께 여러 번 돌려 비교하세요.
- `-Dpillar=true`는 `bow`에서 플레이어를 3칸 기둥 위에 세웁니다.
- `-Dtrace=true`는 1초마다 늑대의 자리와 체력을 적습니다.

## 허스크 관측

```sh
python -B tools/duel/compile_lab.py
bash tests/paper/raid/run.sh PAPER_DIR releases/TrailFang-3.82.0.jar build/GuardLab-1.15.0.jar entry.log EntryProbe
```

가상 주인이 평지에서 `/guard owner`를 시작합니다. 늑대 두 마리를 일으키고, 간격을 두어 허스크 두 마리를 등장시킵니다. 명령 수신, 이동 판단과 물기 시도, 양수 피해, 적중 순간의 시야와 사거리, 모든 행의 열 수를 검사합니다. 다시 보려면 `KEEP`에 비어 있는 새 관측 기록 폴더를 지정하세요. `/tf wolves detail`도 호출하며 화면 문구까지 자동 판정하지는 않습니다.

## 직접 해 볼 시나리오 (`SceneProbe`)

```sh
JAVA_OPTS="-Drate=200 -Dscenes=push,fire,meal" bash tests/paper/raid/run.sh PAPER_DIR releases/TrailFang-3.97.0.jar build/GuardLab-1.17.0.jar scene.log SceneProbe
```

`/guard try`의 장면을 차례로 시작해 안내대로 대강 움직이고 끝냅니다. 모든 장면에서 늑대가 땅에 서는지, 끝난 뒤 늑대와 습격자, 떨어진 물건, 붙잡은 청크가 남지 않는지, 빌린 물건과 갑옷, 부활 지점, 야성 설정이 되돌아오는지 검사합니다. `result` 줄은 그동안 일어난 일이며 좋고 나쁨을 판정하지 않습니다.

- `-Dscenes`를 생략하면 14가지를 모두 돌립니다. 네 묶음으로 나누어 함께 돌리면 1분쯤 걸립니다. 서버는 5초 넘게 띄워 켜세요.
- `-Dtrace=true`는 늑대의 자리, 피해, 클릭과 순간이동을 적습니다.
- `KEEP`에 새 폴더를 지정하면 관측 기록과 `notes.tsv`가 남습니다.
