# 격리 Paper 검사

TrailFang의 [기본 대련](duel/README.md), [폭발물·붕괴·연속 피격·경비 복귀 검사](duel/PRESSURE.md), [수레 옆 방패와 구석 탈출 검사](duel/CORNERS.md), [조준과 탈출 검사](duel/RECOVERY.md)는 GuardLab 없이 실행할 수 있습니다. 양쪽 버전의 모의 대련에서 실제 피해와 빈틈이 생긴 뒤의 추격을 함께 측정합니다.

TrailFang 자체의 빌드와 오프라인 검사는 저장소 루트에서 `python scripts/test.py`로 실행합니다. 처음에는 [빌드 안내](../../README.md#빌드)를 따라 의존성을 준비하세요. 이 폴더는 실제 Paper의 충돌과 경로, 피해 이벤트를 보는 별도 실험입니다.

## 3.100.0 좁은 곳

[측정값](../../docs/RELEASE-3.100.0.md) · [`cave/`](cave/README.md)는 굴, 방, 다리에서 다친 늑대의 생존, 맞은 횟수와 늑대끼리 겹친 시간을 봅니다.

## 3.94.0 물속에서 주인 지키기

[측정값과 실행 명령](../results/3.94.0/README.md) · `escort`는 늑대가 주인 곁까지 헤엄쳐 온 뒤에 적이 옵니다. 이름 끝이 `Mail`이면 늑대 갑옷만, `Fins`이면 물갈퀴 III이 붙은 늑대 갑옷을 입습니다. `Weed` 뒤에 붙입니다.

```text
python -B tests/paper/duel/water.py PAPER_DIR releases/TrailFang-3.94.0.jar out/fins --kinds escortMail,escortFins --wolves 2,3 --size 12
```

## 3.92.0 물속 싸움과 강둑

[측정값과 실행 명령](../results/3.92.0/README.md) · `duel/water.py`는 실제 체력을 가진 상대와 물에서 끝까지 싸웁니다. 물속의 습격자, 잠수한 상대, 물가에 선 상대, 배, 드라운드와 가디언 장면이 있고, 이름 끝이 `Weed`이면 해초와 켈프가 자란 물입니다. `climb`과 `land`는 높이가 다른 강둑 다섯 가지에 올라오는 시간과 미끄러진 횟수를 잽니다.

```text
python -B tests/paper/duel/water.py PAPER_DIR releases/TrailFang-3.92.0.jar out/water --size 8
python -B tests/paper/duel/water.py PAPER_DIR releases/TrailFang-3.92.0.jar out/climb --kinds climb,land
```

## 3.91.1 물가 위의 돌출부와 청크 대기

[검사별 실행 방법](../results/3.91.1/README.md)에서 `cape`는 물에 접한 절벽, `ford`는 평지·반블록과 다리, `field`는 자연 생성 지형을 비교합니다. `--routes`는 경로 대기 상태를, `--exits`는 선택한 출구 좌표를 기록합니다. `restart --hold`에서는 여러 주인이 동시에 늑대를 부를 때 다른 작업이 청크 한도를 점유한 시간을 바꿉니다. `--preload-arena`는 대련 검사 월드의 시작 영역을 미리 읽는 선택 사항입니다.

## 3.91.0 물가와 절벽, 광물 갑옷, 시련 생성기와 수동 호출

[검사별 실행 방법과 검증 기준](../results/3.91.0/README.md)에 따라 [격리 실행기](checks/run.py)를 사용합니다. 두 버전에서 같은 주인 경로, 무리 크기와 출발 순번을 맞추고 순간이동과 도착 후 추락을 따로 기록합니다. [기존 회귀 검사](checks/regress.py)에는 넓은 길찾기와 험지, 차원 이동, 속도와 장비 확인이 들어 있습니다.

- `climb`은 경사진 외길에서 서로 밀리는 상황을, `perch`는 한쪽 발이 턱에 조금만 걸친 출발을 확인합니다. `post`는 물속에서 복귀하는 경비가 자기 자리 근처에 처음 앉은 시점과 마지막 위치를 따로 기록합니다.
- [야생 무리전 비교](../results/3.91.0/sentries.py)는 앞 버전의 [지형과 상대 늑대](../results/3.90.1/wilderness/README.md)를 사용합니다. 경비 주인이 나간 뒤 상대 장비 유지와 교체, 조준 제한 여부를 나눕니다.

## 3.90.1 야생 무리전과 경비 전술

[실험별 결과와 한계](../results/3.90.1/README.md)에서 먼저 조건을 고르세요. 모든 상대 플레이어는 시험 서버 안에서 입력을 바꾸는 모의 플레이어입니다. 지형과 충돌, 피격, 공격 대기 시간과 체력은 Paper에서 처리합니다. 실제 플레이어의 승률을 나타내는 수치는 아닙니다.

| 확인하고 싶은 내용 | 실행기와 기록 |
|---|---|
| 주인이 반격하는 무리전, 주인 로그아웃, 상대 늑대 0·6·12마리 | [야생 월드 실험](../results/3.90.1/wilderness/README.md) · [첫 배치와 월드 복사](wilderness/run.py) · [상대 호위](wilderness/rivals.py) |
| 물 양동이·마그마·반복 유인·좁은 길, 하나씩 끈 전술 | [통제한 대련](../results/3.90.1/pvp/README.md) · [조건 선택](field/battles.py) · [전술별 대조](../results/3.90.1/pvp/ablate.py) |
| 파괴수·호글린·철 골렘·슬라임·마그마 큐브와 3·6·12마리 | [몸 충돌과 긴 체공](../results/3.90.1/team/README.md) · [480틱 시험](field/packs.py) |
| 바스티온의 움직이는 주인과 피글린·난폭한 피글린·호글린 | [구조물과 증원 조건](../results/3.90.1/bastion/README.md) |
| 반격 허용 대상과 금지 대상, 야성 경비의 피신과 복귀 | [격리 확인](../results/3.90.1/wilderness/safety.py) |

저장소 루트에서 Python 3.11 이상과 JDK 25를 사용합니다. 기존 결과를 다시 읽고 리플레이만 만들 때는 Paper를 시작하지 않습니다. 실전 재현에는 Paper 26.4를 실행해 초기화하고 종료한 **별도 시험 폴더**와 새 결과 경로를 씁니다. 실행기에서 로컬 루프백에만 연결하는 서버를 만들고 필요한 의존성과 시험용 JAR만 복사합니다. 운영 서버의 월드나 플레이어 저장 데이터를 사용하지 마세요.

- 기본 대조군은 3.90.0입니다. 3.90.1에서는 양쪽 진영이 모두 새 코드를 씁니다. 전술을 하나씩 바꾼 개발용 JAR의 결과는 배포본 결과와 분리합니다.
- 한 지점과 입력 조건의 구버전·신버전을 한 쌍으로 비교합니다. 주인이 일찍 쓰러지면 늑대의 누적 피해도 줄어듭니다. 전체 사망과 양쪽 모두 교전 중이던 구간의 사망을 함께 확인하세요.
- `--jobs`를 지원하는 실행기는 여러 서버를 병렬로 실행할 수 있습니다. 실제 경과 시간과 목표 TPS가 다를 수 있습니다. 전투 시간은 서버 틱으로 맞추고, 실행 비용은 다른 전투 서버와 겹치지 않는 조건에서 측정합니다.

## 3.90.0 험지와 불·용암

[실험 방법과 결과](../results/3.90.0/README.md)에서 코스별 성공 횟수, 이동 시간, 피해와 순간이동을 비교할 수 있습니다. `field/terrain.py`는 준비된 Paper 26.4 경로, 플러그인 JAR, 새 결과 폴더를 받습니다. 한 그룹만 재현하려면 `--suites rough`처럼 지정하세요. 산책, 설정 변경, 일반 속도와 실행 비용은 별도 그룹입니다.

| 그룹 | 확인하는 내용 |
|---|---|
| `rough,ground,mixed,reserve` | 블록 모양과 비탈, 열원 점프, 무리, 체력 경계와 낮은 천장 |
| `spread,nether,surprises,falls` | 실제 확산 이벤트, 이동 중 확산, 주인 4.5칸 안으로 재합류, 이후 피해 |
| `sparks,rims,wave` | 용암만 놓은 뒤 실제 2차 발화, 높은 착지대의 모서리, 모양이 다른 비탈 120판 |
| `steps,changes,heat,route,nature,wild` | 기존 계단·틈·착지점 변경과 열원 검사, 숲과 협곡에서 두 출발점 묶음 |
| `stroll,nojump,nowalk,legacy,budget` | 쉬는 늑대의 산책 요청, 기능을 하나씩 끄거나 탐색 횟수를 제한한 조건 |
| `road,hills,chase` | 움직이는 주인을 따라 비탈·절벽길과 장애물 32칸 달리기, 허스크 첫 물기와 교전 시간에 따른 피격 |
| `air,lateair,atlas1,atlas2` | 세 칸 도약 중 착지점 변경, 사다리와 동굴 등 장거리 길찾기 |
| `repeatfire,seam,normal,slowfire,slownether,air20,timing` | 다른 출발 조건으로 불·용암 확산 재시험, 20 TPS 재확인과 별도 실행 비용 측정 |

한 레인의 틱별 이동 경로는 `field/run.py`에서 `--trace --trace-lane 5`처럼 0부터 시작하는 번호로 선택합니다. 같은 번호를 두 버전에 사용하세요. `--chase-window`는 `SLOPECHASE`와 `HOTCHASE`에서만 사용합니다.

## 3.90.0 다리, 현무암 삼각주와 경비

[대형 몹과의 충돌](../results/3.90.0/bodies/README.md)에서 맨몸 밀림과 공격 넉백, 실제 낙하와 제동 중 누적된 낙하 거리를 구분합니다. `BODY_SURVEY`가 수집한 네더 지형에서 24곳을 골라 같은 블록 배열을 복제합니다. `BODY_*` 검사는 주인, 늑대, 상대의 출발 조건과 크기를 확인한 뒤 피해 이벤트와 이동 경로를 기록합니다. 새 시험은 개체끼리 통과하지 않도록 모든 몸 충돌을 유지합니다. [15개 지형의 11,880판](../results/3.90.0/bodies/physical/summary.csv)과 예전 진단 자료를 구분해 읽으세요.

- `--body-cover`는 매 틱 누구를 노렸고 어떤 이동을 선택했는지, 주인이 언제 누구에게 피해를 받았는지 남깁니다. `--body-seed`는 전투 대조군의 출발 시각에 시험 개체별 난수와 엔티티 번호 구간을 맞춥니다. 일반 시험이나 플러그인에는 적용하지 않습니다.
- `--body-seed`를 사용한 자연 현무암 전투에서는 호글린이 처음 주위를 살필 때까지의 시간도 맞춥니다. `OFF`, `FIGHTOFF` 등은 과거 기록에만 있습니다. 현재 실행기는 충돌을 끄는 조건을 받지 않습니다.
- 자연 지형에서 별도로 `--body-control resist`를 넣으면 실험용 늑대의 넉백 저항만 최대로 높여 대조합니다. 준비 직전과 관측 중 매 틱 속성을 검증합니다. 배포용 플러그인은 이 값을 조작하지 않습니다.
- 마지막 발판에서 관성을 재현하는 세 조건(`COAST`, `COOLED`, `INWARD`)에서는 늑대에게 출발 속도를 한 번만 줍니다. 이 세 조건은 몹 없는 대조군입니다.
- `--survey-seed`로 다른 시험 월드를 조사하거나 `--body-crops`로 이미 골라 둔 블록 배열을 복원합니다. `--body-site`는 모든 출발 번호에서 한 곳을 반복합니다. 이때 피해 외에 낙하 거리와 첫 접촉을 비교할 수 있습니다.
- `--body-withdraw 0`은 주인이 T자 다리에서 서 있는 조건입니다. 1 또는 111을 주면 그 틱부터 다리 방향으로 최대 네 칸 걷습니다. 맞거나 밀리면 멈추며, 걷는 데 성공한 틱을 기록합니다.
- `--body-deck long`, `wide`, `both`는 주인 뒤에 있는 다리의 끝 세 칸만 바꿉니다. 같은 방향으로 여섯 칸 늘리거나 양옆으로 세 칸씩 넓히거나 둘 다 적용합니다. 기본 길이와 폭을 유지하려면 이 옵션을 생략합니다.
- `--body-gear bare`와 `--body-gear armor`는 같은 개체 번호와 시험 시드로 맨몸과 새 늑대 갑옷을 비교합니다. 갑옷을 입힐 때는 늑대의 몸 슬롯만 바꿉니다. 실제 체력과 내구도 변화, 용암에 닿은 틱, 아래로 내려간 높이와 주인 피해를 따로 봅니다.
- `--body-contacts both`는 `--body-withdraw 0`과 `--body-gear`를 함께 쓸 때 주인도 관측합니다. 몸 충돌을 유지하고 300틱 동안 주인의 위치와 늑대·몹 각각과의 겹침을 기록합니다.
- `--body-pack solo`, `pack`는 `--nether --trace --body-seed`와 함께 한 칸 다리, 세 칸 다리, 현무암 길을 걸어서 건너는 시험에 씁니다. `pack`은 세 마리가 같은 줄에서 출발합니다. [무리별 기록](../results/3.90.0/bodies/column/summary.csv)과 [검증 코드](../results/3.90.0/bodies/column.py)에서 선두의 통과와 전원의 통과를 구별합니다.
- `--body-rail`은 같은 다리 양옆을 열거나 바닥만 넓히거나 일곱 가지 난간을 놓습니다. [난간 대조](../results/3.90.0/bodies/rails.py)에서는 폭과 높이를 실제 충돌면에서 읽어 확인하고, 통과·늑대가 먼저 표적·주인이 먼저 표적인 판을 따로 셉니다. 다리를 걸어서 건넌 경우는 맞은편 발판에 땅을 디딜 때까지 순간이동하지 않은 판으로 한정합니다.
- `--body-slip`은 현무암 삼각주 14번에서 파괴수와 부딪힌 두 사례의 마지막 발 디딤 직후를 따로 재현합니다. [같은 초기 속도에서 착지점을 비교하는 시험](../results/3.90.0/bodies/lip.py)입니다. 실제 접근부터 관찰한 판과 시작 시점에 발판이 없는 판을 분리합니다.
- `--body-depth eight`와 `--body-depth full`은 시험 지면을 Y 192에 두고 주위 여덟 칸 아래까지 또는 네더에서 조사한 Y 18까지의 블록을 복원합니다. [복제 깊이 비교](../results/3.90.0/bodies/depth.py)에서는 `--body-crops`와 함께 사용하고 두 조건의 위쪽 16층이 같은지 확인합니다. 피해 이벤트와 다음 틱의 착지 좌표를 구분합니다. `--body-endurance`는 `--body-depth full`에 `--body-gear`를 함께 주고 한 마리로 300틱 동안 관찰합니다.

[경비대 추격과 교대](../results/3.90.0/guards/README.md)에서는 출동 인원, 멀어지는 적을 포기한 위치, 남은 경비, 언로드 복귀와 교전 피해를 봅니다. `watch/patrol.py`는 장거리 추격과 귀환을, `battles.py`는 넓은 바닥에서 장비별 대련을 재현합니다.

## 3.84.5 기마병과 첫 12틱

[재현 절차](../results/3.84.5/README.md)는 3.84.4와 비교할 때 같은 지형·장비·주인 입력을 사용합니다. 창을 내린 직후의 진입만 끈 조건은 별도 JAR로 생성합니다. 새 검증 배치는 `flat-fresh`, `up-fresh`, `down-fresh`입니다.

```powershell
python -B tests/results/3.84.5/study.py verify
python -B tests/results/3.84.5/study.py report --output openings-3.84.5.html
python -B tests/results/3.84.5/study.py run --paper PAPER --scratch OUT --only up-fresh-base up-fresh-off up-fresh-full
python -B tests/results/3.84.5/study.py collect --scratch OUT --only up-fresh-base up-fresh-off up-fresh-full
```

## 3.84.4 장시간 창 사용과 단차

[실험 절차](../results/3.84.4/README.md)에서 창을 내린 시점과 실제 물기, 움직임의 반전을 비교할 수 있습니다. 관전과 직접 체험은 별도 [TrailShow 연습장](../../tools/spear-show/README.md)에서만 실행합니다.

```sh
python -B tests/results/3.84.4/verify.py
python -B tests/results/3.84.4/report.py openings.html
python -B tests/results/3.84.4/trials.py PAPER OUT --only up-live-base up-live-off up-live-full
python -B tests/results/3.84.4/collect.py OUT --only up-live-base up-live-off up-live-full
```

필드 인수 `--spear-wide`는 77×77칸, `--spear-slope up`과 `down`은 주인이 적을 바라보는 쪽을 기준으로 4칸마다 반 블록의 높이 변화, `--spear-armor`는 피글린에게 금 갑옷, 기마병에게 철 갑옷을 적용합니다. `--posture`는 위치와 함께 몸·머리 회전, 이동 목표, 갑옷 수치, 창 사용 시간과 무기별 종료 기준을 남깁니다. `PIGRUN` 한 장면과 `--layout`을 사용하면 출발 배치만 고정하고 전투와 주인 반응의 난수는 배치 번호에 따라 바꿀 수 있습니다.

## 3.84.3 퇴로와 창 돌진 대응

**창 전투에서는 모의 주인이 직접 피하는 조건을 기본으로 봅니다.** 주인이 돌진을 알아챈 뒤 옆뒤로 걷는 동안 몸이 실제로 얼마나 움직였는지 봅니다. 주인은 공격하거나 막지 않습니다. 창을 든 피글린, 좀비 기마병과의 대치, 마주 달리기, 세 마리 호위, 주인·동료 쪽으로 향하는 돌진과 허스크가 섞인 전투를 함께 봅니다. 반응이 늦어 맞은 판, 늑대가 먼저 접근해 피할 필요가 없어진 판도 결과에 포함합니다.

```sh
python -B tests/results/3.84.3/suite.py --html replay.html --csv adverse.csv
python -B tests/results/3.84.3/viewer.py owners.html --owners
python -B tests/results/3.84.3/owner_trials.py PAPER OWNER_RUNS
```

첫 두 명령은 저장한 기록으로 결과와 리플레이를 만듭니다. 세 번째 명령은 별도의 Paper 서버들을 시작합니다. 한 배치만 빠르게 확인할 때는 아래처럼 실행합니다.

```sh
python -B tests/paper/field/run.py PAPER releases/TrailFang-3.84.3.jar SMALL PIGSPEAR,RIDERSPEAR --repeat 1 --cycles 1 --entry --decisions --observe 321 --owner-motion --owner-dodge normal
```

검사 전용 `--owner-dodge normal`은 첫걸음까지 보통 4~8틱을 기다립니다. `walk`는 처음부터 걷다 피하고 `late`는 4틱 더 늦게 피합니다. `hold`는 옆걸음을 넣지 않습니다. 어느 조건에서도 넉백, 접촉 피해, 충돌과 마찰은 서버가 계산합니다. 플레이어를 강제로 비키게 하는 서버 설정은 없습니다.

기본 조건 두 버전만 다시 시험할 때는 새 경로를 지정하고 아래처럼 실행합니다. 저장한 기록을 덮어쓰지 않도록 `NEW_DATA`와 `OWNER_RUNS`는 별도 폴더로 정합니다.

```sh
python -B tests/results/3.84.3/owner_trials.py PAPER OWNER_RUNS --only normal-prior normal-full
python -B tests/results/3.84.3/owner_results.py --pair --pack OWNER_RUNS --data NEW_DATA/evasion
python -B tests/results/3.84.3/viewer.py new-owners.html --owners --data NEW_DATA
```

### 기존 비교와 조건별 실험

[실험 구성과 결과](../results/3.84.3/README.md)에서 3.83.0과 3.84.3을 대조합니다. 준비된 Paper 26.4 시험 서버 경로와 빈 결과 폴더를 지정합니다. `aa`는 같은 3.83.0을 한 번 더 실행하는 대조군입니다.

```sh
python -B tests/paper/field/retreat.py PAPER RUNS --version all --list
python -B tests/paper/field/retreat.py PAPER RUNS spears line tip charge closing away flanks drops plunge edge passing calibration pace gravity --version all
python -B tests/results/3.84.3/verify.py
python -B tests/results/3.84.3/stride.py
python -B tests/results/3.84.3/stride.py --field
python -B tests/results/3.84.3/stride.py --recharge
python -B tests/results/3.84.3/stride.py --formation
python -B tests/results/3.84.3/stride.py --descent
python -B tests/results/3.84.3/stride.py --passing
python -B tests/results/3.84.3/neutral.py
```

마지막 여덟 명령은 저장된 측정치를 검사합니다. 실제 전투에서는 좀비가 좀비 말에 탄 상태와 피글린의 변환 여부, 무기 사용, 피해 당시 표적을 확인합니다. `calibration`, `pace`, `gravity`는 거리와 속도를 지정한 별도의 창 판정 시험입니다. 검사에 쓰는 내부 서버 클래스는 배포 플러그인에 포함되지 않습니다.

`flanks`에서는 피글린의 실제 표적 방향과 시선 방향을 각각 기록합니다. `drops`와 `plunge`에는 자연스럽게 떨어뜨린 경우와 처음 한 번 창 사용과 조준을 지정한 경우가 있습니다. `--formation`은 후방에서 측면으로 돌기와 주인 곁에서 유인을 따로 끄고, `--descent`는 낙하 회피와 바닐라 도약 억제를 따로 끕니다. `--recharge`는 반복해서 창에 맞던 같은 배치를 개체와 감지 시점만 바꿔 재검사합니다.

`charge`, `closing`, `away`는 같은 출발 배치에서 주인이 14틱 접근하고 멈추거나, 36틱 마주 달리거나, 24틱 물러납니다. 피격 시 입력은 중단합니다. 클라이언트가 없는 모의 주인은 `--owner-motion`으로 매 틱 실제 위치 차이를 서버에 전달합니다. 명중 시 이 차이와 서버가 사용한 피해자의 속도가 일치하는지 검증합니다. `stride.py --field`는 피글린의 첫 감지 시점도 맞춘 뒤 두 버전을 각각 두 번 실행한 결과와 판단 요소를 하나씩 제외한 결과를 검증합니다.

`edge`는 공중에서 수평으로 움직이면서 떨어지는 경우를 분리합니다. 최초 수평 속도를 초당 3.6~7.8블록으로 지정하고, 창을 겨눈 뒤의 시선과 낙하 속도, 공기 저항, 피해 계산은 게임에 맡깁니다. 늑대 시작 체력은 40 또는 20입니다.

`passing`은 주인이나 다른 늑대를 향한 돌진선 위에 늑대를 놓거나, 허스크가 함께 접근하는 배치에서 시작합니다. `stride.py --passing`은 별도 배치에서 나란히 달리기를 늑대 자신이 표적일 때만 허용한 경우와 아예 끈 경우를 대조합니다. `--formation`은 동료가 평소처럼 접근하는 경우와 이동 입력을 0.78로 낮추거나 최대 5틱 기다리는 경우를 측면과 창 반대편에서 비교합니다. `formation/support.csv`에 첫 물기와 도움까지 걸린 시간 및 피격 대상이 있습니다.

`travel_summary.csv`는 연속된 `RUN_WITH` 입력을 묶고 첫 입력 이후의 실제 늑대 좌표를 비교합니다. 어느 쪽으로 움직이려 했는지와 넉백·회전까지 포함해 실제로 움직인 방향을 분리합니다. `neutral.py`는 표적이 없는 좀비에게 생성 후 장비를 바꿔 주고 한 차례 움직입니다. 주손과 보조 손, 장비 해제, 검, 정지, 저속, 옆으로 통과, 멀어지는 경우를 확인합니다. 이 결과는 자연 전투 집계에 넣지 않습니다.

## 3.83.0 통합 검사

[통합 검사 기록과 재현 방법](../results/3.83.0/README.md)에서 목걸이 팀, 경비 복귀, 갑옷, 이동과 교전을 함께 확인합니다. `field/compare_orders.py`는 현재 빌드한 JAR과 테스트 클래스로 두 기준 기록을 대조합니다.

## 3.82.0 근접 교전과 관측

아래의 비교용 변형 JAR은 소스에서 다시 빌드합니다. 원래 3.82.0 실험을 그대로 재현하려면 [당시 소스](https://github.com/tungsten-wolf/mc_trailfang/tree/d5a3418a990744d7c9e0f1546df769cae8a07dde)를 별도 작업 폴더에 받아 실행하세요. 저장된 결과 자체는 현재 저장소에서도 확인할 수 있습니다.

이전에 구동한 격리 Paper 26.4 환경을 `PAPER`, 새 결과 폴더를 `RUNS`로 지정합니다. 서버와 배치마다 별도 폴더를 사용합니다. 아래는 실행 예시입니다.

```sh
python -B tests/paper/field/entry.py PAPER RUNS --list
python -B tests/paper/field/entry.py PAPER RUNS paired81 paired82
python -B tests/results/3.82.0/measure.py --check
python -B tests/results/3.82.0/viewer.py --check
python -B tests/results/3.82.0/demo.py --check
python -B tests/results/3.82.0/overlap.py
python -B tests/results/3.82.0/motion.py
python -B tests/results/3.82.0/verify.py --history tests/results/3.81.0/trials.csv.gz
python -B tests/results/3.82.0/observe.py
# scripts/test.py로 빌드한 뒤 실행
python -B tests/paper/field/compare_orders.py
```

세 번째 명령부터는 저장소의 검증 자료와 대조합니다. 전체 실험을 다시 실행하려면 [방법과 배치 설명](../results/3.82.0/METHODS.md)을 따르세요. `paired`는 생성 난수를 제한해 좌표와 넉백 저항까지 대조하며, `open`은 일반 생성 뒤 닭에서 내리게 합니다. 생명체가 실제로 피해를 입은 서버 틱과 필드 표본의 틱을 구분합니다. `early`, `space`, `native`, `skip`, `queue`, `prepack`은 동작 일부를 끈 분석 전용 조건입니다. `prepack`은 협동전의 교차 추격 조정을 넣기 전과 비교합니다. `repeatAI`는 같은 전투 코드를 사용한 별도 반복입니다. 시험용 빌드는 임시 폴더에서 만들며 기존 배포 JAR은 그대로 둡니다.

`tests/paper/raid/probe/EntryProbe.java`는 전용 연습 서버에서 주인, 늑대 두 마리와 허스크 두 마리로 관측을 확인합니다. [실행 예시](raid/README.md)와 [GuardLab 설명](../../tools/duel/README.md)을 참고하세요.

## 3.81.0 길찾기

초기화한 Paper 26.4 서버의 복사본을 사용합니다. `PAPER`에는 서버 경로, `RUNS`에는 결과를 저장할 새 디렉터리를 지정하세요. 실행마다 별도의 서버가 만들어집니다.

```sh
python -B tests/paper/field/navigation.py PAPER RUNS --list
python -B tests/paper/field/navigation.py PAPER RUNS --only movie80 movie81
python -B tests/results/3.81.0/measure.py --verify
```

`r80`, `r81`, `roff`는 같은 52개 이동 장면의 두 버전과 새 탐색을 끈 조건입니다. `l80`, `l81`, `loff`는 길을 새로 내는 장면을 포함한 7개 추가 코스입니다. `q81`은 틱당 경로와 주변 검사를 각각 한 번으로 제한합니다. `perf80`과 `perf81`은 다른 서버가 돌지 않을 때 한 번에 하나씩 실행합니다. 전체 재현 방법과 원본 표 해석은 [측정 방법](../results/3.81.0/METHODS.md)에 있습니다.

## 3.80.0 동행과 몬스터 대응

Java 25로 초기화하고 EULA에 동의한 별도 Paper 26.4 폴더를 `PAPER`로 지정합니다. 먼저 `python scripts/test.py`로 새 JAR을 검증하세요. `RUNS`와 `CSV`는 기존 자료가 없는 경로에 둡니다.

```console
python -B tests/paper/field/companions.py PAPER RUNS --dry-run
python -B tests/paper/field/companions.py PAPER RUNS
python -B tests/paper/field/collect_380.py RUNS CSV
python -B tests/results/3.80.0/measure.py CSV
python -B tests/results/3.80.0/dashboard.py CSV
```

`--only direction,normalWay`는 주인의 시선과 실제 걸음을 독립적으로 바꾸고 첫 표적 거리와 첫 물기 시각을 확인합니다. `python -B tests/paper/field/formations.py PAPER FORMS --target CSV`는 세 가지 좀비 배치를 낮과 밤으로 고정해 같은 두 버전을 비교합니다. 엔드 도착 시점과 이후 피해는 `python -B tests/paper/field/arrival_audit.py PAPER AUDIT --target CSV`를 씁니다. 진행 방향을 일반 속도로 추가 반복할 때는 `python -B tests/paper/field/direction_check.py PAPER TRAVEL --target CSV`를 실행합니다. `--scan-check`를 붙이면 격리 서버에서 3.80.0의 지형 검사 한도만 32로 바꾼 비교를 추가합니다. 새 결과 폴더 `FORMS`, `AUDIT`, `TRAVEL`을 쓰고, 먼저 수집한 표의 폴더 `CSV`에 합친 뒤 `measure.py`와 `dashboard.py`를 실행합니다.

`--only journey,rescue,chunks`로 활공과 착지, 실제 청크 언로드, 수레 승차만 볼 수 있습니다. `--only open,bend,gate,pvpdoor`는 평소 통과와 PvP 돌파를 분리합니다. `--only nudge,unblock,mining`은 위험한 밀침과 막다른 길, 실제 채굴을 묶습니다. `--only dimensions,roster,import`는 다른 차원과 서버 재시작, 최초 설치를 확인합니다. `normalNudge,normal,normalWay,normalFight,normalFuse`는 서버를 하나씩 실행해 20 TPS에서 측정합니다. [세부 조건](../results/3.80.0/METHODS.md)과 [요약](../results/3.80.0/README.md)을 참고하세요.

## 3.79.0 이동, 투사체와 구조

`python -B tests/paper/field/compare.py PAPER OUT --only Heat,Park,Change,Broken`으로 이전 배포본과 새 JAR을 같은 조건에서 비교합니다. `PAPER`는 Java 25로 초기화한 Paper 26.4 폴더이고 `OUT`에는 새 하위 폴더가 생깁니다. 서버 프로그램과 라이브러리, EULA 확인 파일만 읽습니다. 운영 중인 서버에는 시험 도구를 설치하지 마세요.

- `Surge,Sudden`은 용암의 실제 전파와 달리는 도중 불·용암을 놓는 시점을 나눠 봅니다. `bucket,bucket-follow`는 경비와 주인 추종 상태에서 상대가 직접 붓는 용암을 검사합니다. `duel/run.py`로 추종 상태를 따로 재현할 때는 `--pressure --bucket-follow --scenes pour,splash,bluff --repeat 24`를 붙입니다.
- `Wings,Glide,More`는 겉날개와 실제 청크 언로드, 경로가 끊겼을 때의 구조와 대조 조건입니다. `Pack,Sound`는 장비별 지원 대상과 주인에게 실제로 도착한 소리 패킷을 기록합니다.
- `Aim`은 시작 위치와 속도를 지정한 투사체입니다. `Live0,Live1,Live2`는 몬스터가 직접 조준하고 쏩니다. `Followup`은 약탈자와 교차 사격을 각각 300판 더 관찰합니다. `Normal`은 20 TPS 반복, `Skirmish`는 20 TPS에서 일반 체력과 실제 피해로 6개 상황을 각각 96번 관찰합니다. `Holdout`은 새 시작 배치와 체력에 갑옷 세 종류를 적용합니다. `Relief`는 다친 동료만 노리는 좀비 두 마리를 고정 배치와 회전 배치에서 다시 시험합니다. `Off`는 기존 설정 세 가지를 끈 추가 대조군입니다. `again-`으로 시작하는 대련은 첫 실험 뒤에 반복한 별도 표본입니다.
- 행동 검사와 별도로 `python -B tests/results/3.79.0/cost.py --run PAPER COST`를 실행하면 두 버전의 기존 틱 진단값을 같은 조건에서 차례로 읽습니다. `COST`에는 새 디렉터리를 지정합니다.
- `python -B tests/paper/field/compare.py PAPER OUT --dry-run`으로 묶음 이름을 모두 볼 수 있습니다. [실험 결과](../results/3.79.0/README.md) · [실행 방법과 열 설명](../results/3.79.0/METHODS.md)

## 3.78.0 방패 해제와 재진입

[판별 기록 및 비교표](../results/3.78.0/README.md)와 [시작 조건 및 검산 방법](../results/3.78.0/METHODS.md)을 참고하세요. `duel/compare_turns.py`가 3.75.0, 3.77.0, 3.78.0을 격리 실행합니다. `--escort --windows`는 고정 시간 검사의 방패 상태, 상대 행동, 주인·늑대 피격과 물기를 틱별로 기록합니다. `--pack-exposure`로 물기 거리와 밀치는 방향도 기록할 수 있습니다.

- `--fresh-pack --server-sword --pack-sizes 3 --scenes shield3,release3,feint3`로 원을 돌며 방패 내리기, 첫 접촉부터 방패로 막기, 두 번 빠졌다 돌아오기를 봅니다.
- `bait3`는 방패를 실제로 놓은 뒤 공격하는 조건입니다. `--swap-resistance`는 지정 경로에서 상대의 밀림 저항을 0%와 40% 사이에서 바꿉니다. 같은 번호를 두 번 실행해 비교합니다.
- `--human --opponent dart`는 TrailSpar의 치고 빠지기만 선택합니다. `--human --pack-sizes 3 --scenes block3`는 주인이 방패를 쓰는 대련입니다. `--opponent`를 생략하면 세 성향이 모두 나올 수 있습니다.
- `compare_turns.py --only split`은 세 마리의 전환 전후를 나눕니다. 이 중 `--until-turn`은 같은 3.78.0 JAR에서 방패를 놓거나 첫 후퇴가 시작될 때 두 반응을 함께 끕니다. `shield3`, `release3`, `bait3`와 `feint3`의 격리 대련용입니다.
- `--no-release`와 `--no-ward-rush`는 각각 방패와 돌진 반응을 끕니다. 둘을 함께 주면 3.77.0의 판단을 비교할 수 있습니다. `--no-pack-ward`는 두 기능과 3.77.0의 협동 호위도 끕니다.

## 3.77.0 협동 호위와 피격 원인

[측정 결과와 재현 순서](../results/3.77.0/README.md)에서 같은 경로와 시작 번호를 맞춘 쌍을 비교합니다. `duel/run.py --pack-check`는 동료의 시야, 실제 물기 거리, 대기 시간, 앉기와 복귀 등을 검사합니다. `--escort --pack-sizes 3 --pack-motion --fresh-pack`은 세 마리만 두고 전투 사이에 이전 무리 기록이 만료될 때까지 기다립니다. `--pack-sizes 1234`로 마릿수를 바꾸거나 `--no-pack-ward`로 3.76.0 호위를 비교할 수 있습니다.

`--escort --server-sword`는 상대의 주인 쪽 공격에 철검을 사용합니다. 서버의 피격 무적 시간을 유지하고 사거리와 방패 판정, 휩쓸기를 별도로 기록합니다. `compare_pack.py`에서 `--only sword`로 이 실험을 재현할 수 있습니다.

`--escort --human`에서는 별도 TrailSpar 빌드가 필요합니다. `--course gate`는 한 칸 통로, `--course grove`는 나무 사이 경로입니다. `--course ridge`, `embers`, `silk`는 길 양옆에 도랑, 마그마 블록, 거미줄을 둡니다. 관련 옵션 `--recorded`와 `--track-profile push-quick`을 함께 쓰면 한 이동 기록에서 상대의 행동 성향과 반응 그룹을 지정할 수 있습니다. `--pack-motion`은 `--pack-audit`을 포함하며 피격, 접근, 물기 대기와 실제 걸음·겹침을 함께 기록합니다. `--bout`은 체력 보충을 중지하고 치명타 직전에 끝내므로 고정 길이 관측과 분리합니다. `--pack-events`는 원인 분석을 위해 만든 일회용 `observe.jar`에만 쓰세요.

추가로 `--pack-exposure`는 상대의 눈에서 늑대 몸까지의 거리, 물기 가능 시점과 다시 붙은 뒤 18틱 안에 물었는지를 기록합니다. 상대가 실제로 휘두른 횟수는 별도입니다. `--course ridge`, `--course embers`, `--course silk`는 폭 3칸 길 양쪽에 구덩이, 마그마 블록, 거미줄을 차례로 둔 별도의 코스입니다. `--ward --scenes step3 --repeat 100`은 같은 시작 조건에서 느린 뒷걸음만 반복합니다.

## 3.76.0 곡선 호위와 주인 의도

[결과와 재현 명령](../results/3.76.0/README.md) · `duel/forecast.py`로 대련 기록의 위치를 재생합니다. `duel/run.py --escort --curves`는 여섯 가지 추가 경로를 측정합니다. `--trajectory current`는 다른 조건을 유지한 채 주인의 현재 위치만 사용합니다. `--legacy-intent`로 의도 변화를 분리하고 `--intent`로 열 가지 행동을 점검합니다. [TrailSpar 빌드](../../tools/sparring/README.md) 후 `--spar-check`로 명령과 피해 제한을, `--escort --human`으로 반응형 봇 대련을 검사할 수 있습니다. `--human`은 자동 실험입니다. 여기에 `--recorded 이동파일.csv`를 붙여 공개 대련의 경로를 재생하거나 `--bout`으로 체력을 강제로 복구하지 않고 쓰러지기 직전까지 실험할 수 있습니다. 기록 재생에 `--motion`을 추가하면 원본 플레이어와 봇의 이동량 및 시선 변화 집계를 함께 남깁니다.

## 3.75.0 이동하는 주인 호위

이 절과 3.76.0~3.78.0 비교의 3.75.0은 [호위 실험판](../../releases/escort/TrailFang-3.75.0.jar)입니다. 최상위 `releases/`의 동명 JAR은 목걸이 팀을 추가한 메인 배포본입니다.

[측정값과 실행 명령](../results/3.75.0/README.md) · `duel/run.py --escort`로 일곱 경로에서 한 마리와 세 마리를 비교합니다. `--offset 100 --repeat 30`은 101~130번을 씁니다. `--no-prediction`은 같은 JAR에서 호위를 유지한 채 이동 예측을 끕니다. `duel/escort.py 이전.csv 이후.csv`는 경로, 마릿수와 시작 번호가 같은 판끼리 비교합니다. `--ward`, `--defense`, `--body`로 기존 호위와 경비 복귀, 물기 거리도 함께 확인합니다.

## 3.72.0 되살아나는 상대, 함정, 문

[측정값과 실행 명령](../results/3.72.0/README.md) · `duel/concert.py`에 장면 `rebirth`(12칸 떨어진 침대에서 계속 돌아옴), `snare`(혼자 있을 때마다 거미줄을 놓거나 두 칸 깊이로 팜), `door`(문이 하나 열린 방)를 더했습니다. `-Dlength=3200`을 `JAVA_TOOL_OPTIONS`에 넣으면 판이 160초까지 길어집니다. `DUELCHECK door` 줄은 장면, 늑대 수, 번호, 첫 늑대가 들어간 틱, 절반과 전부가 들어가는 데 더 걸린 틱, 앞뒤 15틱 안에 다른 늑대 없이 들어간 횟수, 들어간 횟수, 한 마리만 안에 있을 때 맞은 횟수입니다.

## 3.70.0 못 이길 상대 귀찮게 하기

[측정값과 실행 명령](../results/3.70.0/README.md) · `duel/concert.py --mortal best`는 보호 IV 네더라이트 갑옷과 날카로움 V 네더라이트 검입니다. 장면 `work`의 상대는 싸우러 온 것이 아니라 광물을 캐러 왔습니다. 한 개에 3초가 걸리고, 물리거나 앞에 늑대가 서 있을 때만 돌아서서 싸웁니다. 늑대가 다 죽어도 80초까지 계속하고, `DUELCHECK mortal` 줄의 마지막 값이 캔 개수입니다.

## 3.69.0 불리할 때 말려 죽이기

[측정값과 실행 명령](../results/3.69.0/README.md) · `duel/concert.py`에 `--mortal`과 장면 `marsh`(얕은 물), `lake`(깊은 물), `webs`(거미줄), `honey`(꿀)를 더했습니다. `--mortal iron`은 체력 40인 늑대와 철 갑옷을 입은 상대가 한쪽이 다 죽거나 80초가 지날 때까지 싸웁니다. 상대는 배고픔에 따라 회복하고 음식을 먹습니다. 이긴 쪽, 남은 늑대, 상대의 남은 체력을 적습니다.

## 3.67.0 모험과 몬스터

[측정값](../results/3.67.0/README.md) · [`adventure/`](adventure/README.md)는 주인을 따라가는 속도, 순간이동, 서 있는 자리와 몬스터에게서 주인을 지키는 것을 봅니다.

## 3.63.0 대련에서 찾은 문제

[측정값과 실행 명령](../results/3.63.0/README.md) · [`raid/`](raid/README.md)의 `StandProbe`는 실제 플레이어가 이긴 자리(비탈, 부은 물, 흘러오는 용암, 구덩이)를 다시 만듭니다. 습격 장면에는 맞으면 달아나는 주인(`run`)을 더했습니다. 서버 기록의 `body bites`에서 `far`는 이제 플레이어 1.9칸 규칙으로 셉니다.

## 3.62.0 지키는 범위

[측정값과 실행 명령](../results/3.62.0/README.md) · `run.py --range`는 상대가 20, 30, 55칸에 서 있거나 계속 달아나거나 되돌아올 때 어그로가 얼마나 유지되는지(`held`), 자리가 얼마나 비는지(`empty`) 봅니다.

## 3.61.0 참았다가 물기

[측정값과 실행 명령](../results/3.61.0/README.md) · `run.py --ward`와 `--defense`로 물리면 밀리는 상대와 밀리지 않는 상대를 함께 봅니다.

## 3.60.0 물기 거리와 몬스터 넉백

[측정값과 실행 명령](../results/3.60.0/README.md) · `run.py --mobs`는 게임의 AI로 움직이는 좀비 네 마리에게서 주인을 지키는지, 물린 좀비가 어느 쪽으로 밀리는지 봅니다. 서버 기록의 `body bites`는 이제 `far`에 1.65칸 규칙 밖의 물기(0이어야 함)를, `longer than vanilla`에 바닐라라면 닿지 않았을 물기를 적습니다.

## 3.59.0 주인 쪽에 서기, 미끼 알아채기

[측정값과 실행 명령](../results/3.59.0/README.md) · `run.py --ward`는 물리면 실제로 밀리는 상대에게서 주인을 지키는지 봅니다. `--body`에 `decoy`(24칸 밖에서 기다리다 돌아오는 상대)와 자리가 빈 시간(`empty`)을 더했습니다.

## 3.58.0 바닐라 신체

[측정값과 실행 명령](../results/3.58.0/README.md) · `run.py --body`는 달아나는 상대를 얼마나 멀리 쫓는지, 물기 간격, 밀치는 방향, 한 칸 위의 상대를 봅니다. 모든 대련 검사는 서버 기록에 `body bites N far N high N`을 남깁니다. `far`와 `high`는 바닐라라면 닿지 않았을 물기이며 0이어야 합니다.

## 3.57.0 낭떠러지, 휩쓸기, 경비 알림

[측정값과 실행 명령](../results/3.57.0/README.md) · `duel/concert.py`에 `cliff`(옆이 절벽), `isle`(사방이 절벽인 바위), `lava`(양쪽에 용암)를 더했습니다. 이 세 장면의 `falls`는 떨어지거나 용암에 빠진 횟수이고, 그 늑대는 3초 뒤에 다시 세웁니다. `JAVA_TOOL_OPTIONS`의 `-Dknock=1`은 밀치기, `-Dedge=3`은 휩쓸기 날의 단계입니다.

[`watch/`](watch/README.md)는 가짜 주인과 손님으로 경비 알림을, 바닐라 늑대와 나란히 세워 낭떠러지의 밀림을 확인합니다.

## 3.56.0 붙으면 놓치지 않는 늑대

[측정값과 실행 명령](../results/3.56.0/README.md) · `duel/concert.py`에 장면을 더했습니다. `human`과 `dash`는 실제 대련에서 잰 회전 속도와 조준 오차를 쓰는 상대, `rescue`는 구덩이에 빠진 동료, `fort`와 `rim`은 대련에 나온 퇴비통 구석과 좁은 벽 위, `magma`와 `gap`은 위험물 띠와 도랑입니다. `--arms new`로 두 JAR을 따로 재면 같은 번호끼리 짝지을 수 있습니다. `burns`와 `falls`는 덴 횟수와 낙하 피해입니다.

## 3.55.0 함께 덮치는 무리

[측정값과 실행 명령](../results/3.55.0/README.md) · `duel/concert.py`는 `combat.concert`를 끄고 켜서 같은 번호의 상대와 짝지어 맞은 횟수와 문 횟수를 비교합니다. 평지, 물, 함정 장면이 있습니다.

## 3.54.0 갇힌 자리, 벽 위와 물가

[측정값과 실행 명령](../results/3.54.0/README.md) · `--strand`는 틈, 구덩이, 거미줄과 벽 위에서 빠져나오는 시간과 피격, 물가에서 치고 빠지는 상대와의 교환을 잽니다. `over*`, `lift*`, `ridge*`는 퇴비통 같은 블록 한 줄을 넘는지, `pen*`과 `perch*`는 그런 블록으로 막힌 구석에서 나오는지, `tide*`는 깊은 물에서의 직격과 물기를 봅니다. 블록을 직접 바꾸는 장면은 메쉬가 옛 모양을 기억하지 않도록 `HitboxMeshes.forget`을 부릅니다.

## 3.53.0 구역 경비의 무빙

[측정값과 실행 명령](../results/3.53.0/README.md) · `duel/post.py`는 구역에 들어온 상대를 얼마나 멀리 몰아내는지 재고, `duel/gain.py`는 분명히 나아진 움직임만 선택표에 넣습니다.

## 3.51.0과 3.52.0 주인과 경비 지점 방어

[3.52.0 측정값과 실행 명령](../results/3.52.0/README.md) · [3.51.0](../results/3.51.0/README.md) · `--defense`는 주인이 맞기 전에 막았는지와 자리로 돌아온 시간을, `--fins`는 물갈퀴 단계별 수영 속도를 잽니다.

## 3.50.0 이동 속도와 무리 복귀

[검사 결과](../results/3.50.0/README.md) · [별도 서버에서 실험하기](duel/LEARNING.md)

```text
python -B tests/paper/duel/verify350.py
python -B tests/paper/duel/speed.py
```

첫 명령은 학습 결과를 다시 계산하고 JAR과 짝지은 대련, 이동 측정값을 검사합니다. 두 번째 명령은 이동만 확인합니다. 실제 서버를 열지 않습니다. `--pace --legacy`는 구버전 설정을 재현하며 `--swim`은 물살과 피격을 구분합니다. 지형 비교에는 `rally.py`를 씁니다.

## 3.49.8 단독·무리 강화학습과 물가 검사

[학습과 검증 재현](duel/LEARNING.md) · [저장한 비교 결과](../results/3.49.8/README.md)

```text
python -B tests/paper/duel/test_learn.py
python -B tests/paper/duel/release.py
python -B tests/paper/duel/board.py --check
```

별도 Paper에서 시험한 매 판의 두 조건, 한 마리와 2~4마리의 결과, 상대의 학습 효과를 구분합니다. `--shake`는 실제 물과 털기 동작을 관찰하고 `--rim`은 유리 외길의 추락과 길이 열린 뒤의 추격을 측정합니다.

## 준비

- Java 25의 `java`, `javac`와 Python 3.10 이상을 사용합니다. 비교한 서버는 Paper 26.4 빌드 64입니다.
- 이미 이용 약관을 확인하고 한 번 구동한 로컬 Paper 폴더를 지정합니다. `server.jar`, `eula.txt`, `versions/`, `libraries/`, `cache/`가 있어야 합니다.
- `lanes.py`의 대련 장면에는 `plugins/GuardLab.jar`가 필요합니다. [대련 도구](../../tools/duel/README.md)로 처음 한 번 서버를 열고 저장한 `runtime` 폴더를 사용할 수 있습니다. 3.49.5까지의 지형 시험에서 사용한 경로와 GuardLab 1.10.0의 개별 돌진 명령을 구분하세요. `--shapes`와 `duel/run.py`, 오프라인 검사는 GuardLab 없이 실행할 수 있습니다.
- 실행기는 비어 있는 임시 월드에 필요한 실행 파일만 복사합니다. 게임과 관리 포트를 외부에 열지 않으며, 로컬 주소와 임의 포트, 화이트리스트로 실행합니다. 기존 월드와 플레이어 데이터는 사용하지 않습니다. 결과 경로는 실행마다 새 폴더로 지정하세요. 검사 플러그인을 실제 서버에 넣으면 안 됩니다. 검사를 끝낼 때 서버를 종료합니다.

## 3.49.7 돌진 비교

[같은 동작을 반복한 두 버전의 기록](../results/3.49.7/README.md)을 확인합니다. 3.49.6과 3.49.7의 조준 및 이동 26종을 일반 경비와 돌진으로 각각 12회, 기본 서버 속도에서 1회 더 실행했습니다. 버전마다 676판입니다.

```text
python -B tests/paper/duel/compare.py --release 3.49.7
python -B tests/paper/duel/width.py --release 3.49.7
```

새 실험은 아래처럼 두 JAR 각각에 대해 별도 결과 폴더로 실행합니다. 일반 조건 10종에는 위치 기록을 켭니다. 추가 조건 16종은 `--rush-motion`으로 실행합니다.

```text
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.7.jar out/r7 --rush --repeat 12 --trace
python -B tests/paper/duel/width.py --trace out/r7/server.log --out out/r7/width.csv
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.7.jar out/r7-live --rush --repeat 1 --realtime
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.7.jar out/m7 --rush-motion --repeat 12
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.7.jar out/m7-live --rush-motion --repeat 1 --realtime
```

## 3.49.5와 3.49.6 결과 다시 보기

[일반 경비의 탈출과 추격](../results/3.49.5/README.md)은 3.49.4와 3.49.5를 비교합니다. [돌진 실험](../results/3.49.6/README.md)은 3.49.5와 3.49.6을 비교합니다. 버전별로 일반 경비 시험 3,276회와 추가 300회, 돌진 비교 260회를 각각 기록했습니다. 저장된 결과를 확인할 때는 Paper가 필요 없습니다.

```text
python -B tests/paper/duel/compare.py --release 3.49.5
python -B tests/paper/duel/compare.py --release 3.49.5 --repeats
python -B tests/paper/report.py --compare 3.49.5
python -B tests/paper/duel/compare.py --release 3.49.6
python -B tests/paper/duel/width.py --release 3.49.6
```

새로 실행할 때는 `PAPER_DIR`을 준비한 Paper 폴더로 바꾸세요. 아래는 새 장면을 확인하는 예입니다. 각 장면 목록은 [run.py](duel/run.py)의 `CONFINED`, `CHASE`, `COVER`, `RUSH`에 있습니다. 정식 비교에는 각 목록의 전체 장면을 `--repeat 12`로 실행하고 새 폴더에서 `--repeat 1 --realtime`으로 다시 실행합니다. 경비의 이동을 바꾸는 `trailfang.rush` 태그는 `rush`로 시작하는 장면에서만 늑대에게 붙습니다.

```text
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.5.jar out/edge --recovery --scenes bin,binMirror,currentEdge,currentWall --repeat 12
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.5.jar out/water --recovery --scenes poolCorner,poolTrack,rod,rodMirror,paceHop --repeat 12
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.6.jar out/rush --rush --repeat 12 --trace
python -B tests/paper/duel/width.py --trace out/rush/server.log --out out/rush/width.csv
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.6.jar out/rushlive --rush --repeat 1 --realtime
```

`width.py`는 정면에서 3틱 늦게 조준하는 모의 상대의 첫 접근만 읽습니다. 실제 대련은 [GuardLab의 분석 도구](../../tools/duel/README.md)로 확인하세요. 격리 실험의 늑대 체력과 상대의 조준 지연은 비교용 설정입니다.

## 3.49.4 결과 다시 보기

저장소 최상위에서 실행합니다. 기본 2,678회, 추가 300회, 장애물·다리 72회와 충돌 224회는 각각 별도 묶음입니다. [측정 조건과 한계](../results/3.49.4/README.md)를 함께 읽어 주세요.

```text
python -B tests/paper/duel/compare.py --release 3.49.4
python -B tests/paper/duel/compare.py --release 3.49.4 --repeats
python -B tests/paper/report.py --compare 3.49.4
python -B tools/duel/mesh_shapes.py tests/results/3.49.4/3.49.4/lanes/shapes.txt
```

## 3.48.1 대련 비교

[3.48.1의 장면별 결과](../results/3.48.1)와 [해석](../../docs/RELEASE-3.48.1.md)을 함께 보세요. 아래 명령은 저장한 두 버전의 기록을 비교하고 그다음에 새 대련을 만드는 예입니다. 처음 한 줄에는 Paper가 필요 없습니다.

```text
python tests/paper/compare_guard.py
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.48.1.jar out/entry --mesh off --entry --repeat 10 --rate 20
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.48.1.jar out/file --mesh off --long-bridge --repeat 5 --rate 20
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.48.1.jar out/lecterns --mesh off --lecterns --repeat 5 --rate 20
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.48.1.jar out/stairs --mesh off --stairs --repeat 4 --rate 20
```

- `--mesh off`와 `--mesh on`은 해당 JAR에 포함된 설정을 임시 월드에 복사하고 공통 스위치만 바꿉니다. 생략하면 플러그인의 기본 설정을 사용합니다. [경로 탐색과 지형 변경 검사](mesh/README.md)는 GuardLab 없이 별도로 실행할 수 있습니다.
- `--entry`는 `--rim`에서 상대가 유리 턱까지 걸어 나와 버티는 조건만 반복합니다. `--stairs`의 평지 진입, 제자리 회전, 도주와 구분합니다.
- `--long-bridge`는 긴 다리 입구에서 9.5블록 안쪽에 선 상대가 계속 검을 겨누는 경우와 120틱에 등을 돌리는 경우를 한 쌍으로 실행합니다. 늑대 세 마리가 동시에 상대를 목표로 삼은 첫 틱과 총 틱을 `firstPackTarget`과 `packTicks`로 기록합니다. 피해 없이 대기한 경우에도 경비가 활성 상태였는지 확인합니다.
- `--lecterns`는 한 칸 길의 독서대를 네 방향으로 놓고 추격을 반복합니다. 높이 78 아래로 떨어진 늑대 수를 세며, `falls`가 없는 모드의 추락은 미측정입니다.

## 이전 3.44.3 검사 재현

아래의 `PAPER_DIR`을 Paper 폴더 경로로 바꿉니다. 원본과 비교할 때는 JAR 버전과 결과 폴더 이름을 함께 바꿉니다.

```text
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/bridge --rate 20 --repeat 3
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/rim --rate 20 --repeat 3 --rim
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/bolts --rate 20 --repeat 3 --bolts
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/rails --rate 20 --repeat 3 --rails
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/obstacles --rate 20 --repeat 3 --obstacles
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/posts --rate 20 --repeat 3 --posts
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/stairs --rate 20 --repeat 3 --stairs
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/turns --rate 20 --repeat 3 --turns
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/level --rate 20 --repeat 10 --level
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/cross --rate 20 --repeat 10 --cross
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.3.jar out/shapes --shapes
python tests/paper/report.py --compare
```

`report.py --compare`는 [이전 기록](../results/3.44.2)과 [3.44.3 기록](../results/3.44.3)을 읽어 3.44.2와 3.44.3을 비교합니다. 기존 네 모드는 이전 기록에 저장된 3.44.2 결과를 재사용합니다. 새 여섯 모드는 두 버전 모두 다시 실행했습니다. `--level`과 `--cross`는 특정 조건을 집중해서 보는 추가 실험이라 각각 10회, 나머지 대련 모드는 각 조건을 3회씩 반복했습니다. 장면 수와 시작 조건, 첫 피해 시점, 상황이 바뀐 뒤의 물기 시점과 블록 이동 조합을 확인합니다. 저장된 결과만 읽으므로 이 명령에는 서버가 필요 없습니다.

누락된 장면과 모순된 시간 기록, 중복된 블록 검사를 걸러내는지 확인하려면 `python tests/paper/test_report.py`를 실행하세요.

`report.py`를 인수 없이 실행하면 3.44.3 기록에 들어 있는 CSV를 파일별로 요약합니다. 새로 실행한 결과는 `python tests/paper/report.py out/bridge/results.csv`처럼 경로를 넣습니다. 표의 `—`는 그 항목을 측정하지 않았다는 뜻입니다.

## 무엇을 측정했나

`LaneBench`는 서버 내부의 모의 플레이어를 사용합니다. 플레이어 체력은 256으로 두고 가장 가까운 보이는 늑대의 몸을 향하게 합니다. 검은 눈에서 상대 충돌 상자까지의 거리가 실제 상호작용 범위에 들어오면 13틱 간격으로 사용합니다. 투사체는 쇠뇌를 들고 42틱 간격으로 화살을 발사합니다. 실제 비행과 피해 이벤트를 사용하고 장전 입력과 네트워크 지연은 재현하지 않습니다. 늑대의 속도나 물기 성공 여부를 시험 코드로 지정하지 않습니다.

| 모드 | 한 묶음의 구성 |
|---|---|
| 기본 | 3마리와 철검. 입구에서 1.5, 2, 2.25, 2.5, 2.75, 5.5, 9.5칸 안쪽에 서기. 100틱 후 돌아서기 3종 중 하나는 다이아 장비. 늑대 쪽으로 나오기와 평지까지 12장면 |
| `--rim` | 4마리와 네더라이트 검. 계단, 유리, 나뭇잎과 꿀 블록을 놓고 다리 안쪽 4곳에서 버티기, 등 돌리기, 유리 끝까지 걸어 나오기 |
| `--bolts` | 온전한 다리에서 4마리로 3장면, 퇴비통이 4개 이어진 다리에서 2마리로 1장면. 늑대 수가 다르므로 같은 장면끼리 버전을 비교 |
| `--rails` | 4마리. 유리 외길 위 연속 엔드 막대 4장면과 평지의 단일 막대 1장면. 플레이어는 공격하지 않음 |
| `--cross` | `--rails`에서 세로 막대와 가로 막대가 만나는 모서리 2장면만 반복. 두 경우 모두 상대는 같은 위치에 서서 공격하지 않음. 이전 기록과 호환되도록 `depth` 2.63은 네더라이트 검, 2.64는 쇠뇌를 뜻함 |
| `--obstacles` | 경비 늑대 1마리와 철검. 점적석과 독서대 14장면, 세로 엔드 막대 8장면, 세 장애물에서 조건을 바꾼 21장면 |
| `--posts` | 세로 엔드 막대 뒤 늑대가 물러날 한 칸을 비워 놓고, 세 시작 위치에서 정면 경계, 등 돌리기, 다시 겨누기를 조합한 9장면 |
| `--stairs` | 4마리와 네더라이트 검. 유리 턱에서 멈추기, 한 단 내려서기, 평지까지 내려오기, 턱에서 돌아서기, 꿀 다리로 달아나기까지 5장면 |
| `--turns` | 북쪽으로 이어지는 외길에서 1마리와 철검. 점적석 세 위치, 독서대, 세로 엔드 막대 앞에서 다시 겨누기와 등 돌리기를 각각 확인하는 10장면 |
| `--level` | `--stairs`의 다섯 조건 중 평지까지 접근하는 경우만 반복하는 1장면 |
| `--shapes` | 플레이어 없이 블록 16종과 접근 14종을 조합한 224장면. 기본 20 TPS로 한 번 실행 |

`wolfHitsReceived`와 `playerHitsReceived`는 실제로 피해가 들어간 횟수입니다. 휩쓸기로 두 마리가 맞으면 통계에는 두 번으로 잡히며 무리의 경고에는 한 틱에 한 번만 반영됩니다. `firstAfterMove`는 상대의 이동 변경부터 첫 물기 피해까지 걸린 틱이며 `-1`은 관찰 시간 안에 없었다는 뜻입니다. `exposedTicks`는 검 실험에서 사거리에 노출된 틱 수이고, 화살 실험에서는 발사 가능 시점 이후 표적이 보인 틱 수입니다. `falls`는 한 장면에서 Y가 78 아래로 떨어진 늑대의 수입니다. 강제 패배나 실제 사망 횟수를 뜻하지 않습니다.

### 새로 추가한 조건

- `--obstacles`, `--posts`, `--turns`는 최대 110틱 동안 진행합니다. 모든 늑대가 사라지면 일찍 종료됩니다. `depth`는 장애물의 충돌면에서 시작점까지의 거리를 소수 둘째 자리로 표시합니다. 실제 시작 좌표는 [Obstacle.java](Obstacle.java)에 있습니다. `offset`은 다리 폭 방향의 시작 좌표입니다. 중앙은 0.5입니다.
- `CHASE`에서는 상대가 등을 보입니다. 유리 평지와 외길에서 점적석 세 위치와 독서대 네 방향을 봅니다. 엔드 막대는 외길에서 거리와 좌우 위치를 바꾼 일곱 조건과 평지를 봅니다. `ROOF`, `HOLE`, `LAVA`는 각각 천장, 세 칸의 빈 착지면, 용암으로 막은 경우입니다. `REOPEN`은 44틱에 천장을 걷습니다.
- `WATCH`는 검을 겨누고, `TURN_AWAY`는 44틱에 등을 보이고, `TURN_BACK`은 7틱에 다시 겨눕니다. 상대가 보이는 동안 시야를 맞춥니다. `firstAfterMove`는 `REOPEN`과 `TURN_AWAY`에서 44틱 이후부터 측정합니다. `enteredTicks`는 늑대의 중심이 장애물 칸을 0.3칸 이상 넘어간 시간입니다. `jumps`와 `cancelled`는 허용한 점프와 취소한 점프 이벤트를 따로 셉니다.
- `--turns`는 북쪽 방향으로 새로 배치한 블록의 실제 충돌면에서 거리를 잽니다. 같은 점적석도 설치 위치에 따라 충돌면이 달라집니다.
- `--stairs`의 `turn`은 순서대로 `-2`부터 `-6`입니다. 335틱 중 처음 세 조건은 100틱에 늑대 쪽으로 움직이기 시작한 때부터, 뒤의 두 조건은 222틱에 돌아선 때부터 첫 물기까지 잽니다. 실험의 종료 시점은 사용자가 직접 하는 대련에 영향을 주지 않습니다.

`ShapeMotion`은 Paper가 주는 충돌 상자와 실제 보행을 기록합니다. 직접 블록을 바꿨을 때는 일반 설치 이벤트가 발생하지 않으므로 천장 설치, 바닥 제거, 복원은 다른 틱에서 확인합니다. `roof`와 `hole`은 각각 막힌 천장이나 사라진 착지면을 승인한 적이 있는지를 나타냅니다. `goal=-1`은 도착하지 않은 경우입니다. 안전 검사를 통과해도 모든 이동 명령이 성공하는 것은 아닙니다.
