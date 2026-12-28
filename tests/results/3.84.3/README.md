# TrailFang 3.84.3 호위 실험 기록

[결과와 적용 범위](../../../docs/RELEASE-3.84.3.md) · [모의 주인](../../paper/field/probe/OwnerDodge.java) · [시험 배치](owner_trials.py) · [주인 회피 집계](evasion/summary.csv) · [같은 배치의 네 기록](evasion/repeats.csv) · [기존 필드 비교](cohorts.csv)

**주인이 창을 보고 어느 정도 피하는 상황을 기준으로 삼았습니다.** 주인이 공격하거나 방패로 막지 않도록 해서 늑대와 이동의 효과를 관찰했습니다. 늑대가 적을 먼저 붙들어 돌진이 오지 않은 경우, 반응이 늦었거나 밀려서 움직이지 못한 경우, 피한 뒤 다시 공격받은 경우도 포함했습니다. 실제 플레이어의 반응 시간을 조사한 자료는 없습니다. 아래 지연과 이동량은 시험을 위해 정한 값입니다.

## 저장한 결과 보기

저장소 최상위에서 Python 3.11 이상으로 실행합니다. 이 단계에서는 Paper 서버를 시작하지 않습니다. 검증은 `assert`를 쓰므로 `-O`를 사용하지 마세요.

```sh
python -B tests/results/3.84.3/owner_results.py
python -B tests/results/3.84.3/viewer.py owners.html --owners
python -B tests/results/3.84.3/viewer.py live.html --live
python -B tests/results/3.84.3/suite.py --html replay.html --csv adverse.csv
python -B tests/results/3.84.3/briefing.py report.html
```

`report.html`에서 주인 행동, 비교할 두 버전과 배치를 고르면 피격·피해·사망과 처치 여부를 비교할 수 있습니다. 새 사망과 피격 증가로 표를 좁힐 수 있습니다. 저장된 장면으로 이동하려면 위 세 HTML 파일을 같은 폴더에 둡니다.

- **owners.html**에는 기본 조건 576쌍 전체를 넣습니다. **주인 옆걸음**을 누르면 양쪽 중 다음 회피 입력으로 이동합니다. 흰 점선은 입력 방향, 노란 화살표는 실제 변위입니다. 화살표 키로 한 틱씩 이동합니다.
- **옆걸음 전 창 피격**에는 주인이 피할 틈이 없었던 장면도 담았습니다. **옆걸음 시작 후 창 피격**은 첫 입력을 넣은 틱부터 판이 끝날 때까지 창에 한 번이라도 맞은 경우입니다. 같은 판이 양쪽에 들어갈 수 있습니다. **옆걸음 사용 · 창 무피격**은 옆걸음 입력이 있고 그 판 내내 창에 한 번도 맞지 않은 경우입니다.
- 20 TPS 최종 검증 288개 배치는 두 버전 모두 두 번씩 실행했습니다. [기본 반응](evasion/reserve_repeats.csv)과 [걷다가 회피](evasion/reserve_walk_repeats.csv)의 네 값을 대조할 수 있습니다. **두 번 모두 피격 증가**는 새 버전 두 수치가 구버전 두 수치보다 모두 클 때입니다. 20 TPS 화면에서 이 표시는 최종 검증의 기본 반응에만 적용합니다.
- 요약표에서 재시험(`repeat`)의 증가·감소는 3.83.0 재시험(`again`)과 비교합니다. 나머지는 같은 조건의 3.83.0 첫 실행(`prior`)과 비교합니다. 중간 시험본이나 회피 방법과의 비교는 [조건별 차이](evasion/comparisons.csv)에 있습니다.
- **live.html**에는 20 TPS에서 실행한 720개 배치를 담았습니다. 그중 288개에서는 80 TPS 결과와 중간 시험본 3.84.2도 선택할 수 있습니다. 추가 144개는 기본 회피만, 마지막 검증용 288개는 기본 회피와 걷다 회피를 모두 담았습니다. 피격 증가나 감소의 기본 분류는 주인이 보통 속도로 반응하는 20 TPS 기준입니다. `걷다 회피`나 `80 TPS`를 지정한 필터로 바꿀 수도 있습니다.
- **replay.html**에서는 일부 주인 회피 배치의 왼쪽 조건을 바꿔 볼 수 있습니다. 주인 피격이나 피해량이 늘었거나 생존자가 바뀐 배치, 기존 필드의 대표 사례와 선택한 동료 진입 시험도 담았습니다. 이 목록의 비율을 전체 발생률로 쓰지 마세요. 기본 배치 외의 통제 시험에서는 바뀌는 쪽을 화면의 버전 표시로 확인하세요.
- **adverse.csv**에는 주인 피격·피해량·사망과 늑대 사망이 증가한 배치를 구분해 넣습니다. UTF-8로 열고 분류, 실험, 장면, 배치 번호를 함께 보세요. 실험에 따라 배치 번호가 겹칩니다. 반복이 없는 칸은 비워 둡니다.
- 통합 화면에서 **체력 7과 퇴로**를 누르면 피글린이 멀리까지 추격한 배치가 나옵니다. 주황색 선이 시험 발판 끝입니다. 확대 모드는 늑대와 추격자를 중심으로 잡습니다. **전체 경로 보기**를 누르면 주인도 볼 수 있습니다. #124945와 #151484에서는 3.84.2와 비교할 수 있습니다. **중간 시험본 사망**은 3.84.2에서 늑대가 죽고 3.84.3에서는 생존한 배치입니다.
- HTML 파일은 `DecompressionStream`을 지원하는 브라우저에서 로컬로 열 수 있습니다. 원격 스크립트나 서버 연결이 필요하지 않습니다.

## 모의 주인의 행동

피글린은 금 창, 좀비 기마병은 철 창과 좀비 말을 사용합니다. 한 종류마다 일반 호위(`SPEAR`), 마주 달리기(`RUN`), 세 마리 호위(`PACK`), 주인 쪽 돌진선에 선 늑대(`SCREEN`), 동료 쪽 돌진(`MATE`), 허스크가 함께 오는 장면(`BUSY`)을 만듭니다. 기본 시험은 장면마다 12개 동시 배치로 4회씩, 총 576판입니다. 한 판은 321틱이며 목표 속도는 85 TPS입니다. 20 TPS 확인 시험은 새 배치로 장면당 12판씩 281틱을 실행합니다. 가속 시험도 행동 시간은 서버 틱으로 셉니다.

속도 대조용 배치 288개에서 기본 행동과 걷다 피하는 행동을 모두 시험했습니다. 같은 배치와 반응 순서를 80 TPS와 20 TPS에서 비교했습니다. 이 두 속도에서 나온 결과는 서로 독립인 판으로 합산하지 않습니다. 개발 중 이 배치에서 확인한 실패 사례를 수정했으므로, 최종 비교에는 개체와 감지 시점을 다시 뽑은 20 TPS 배치 288개(`reserve`, `reserveWalk`)도 따로 두었습니다. 한 쌍은 같은 장면과 배치 번호로 구분합니다.

20·80·85 TPS는 설정값입니다. [시간 기록](evasion/timing.csv)의 평균 TPS는 첫 묶음과 마지막 묶음의 첫 결과가 출력된 사이의 서버 틱 수를 경과 초로 나눈 값입니다. 묶음 사이 57틱의 준비 과정도 포함합니다. [서버 목록](evasion/servers.csv)에는 경과 초만 남기고 서버 로그는 포함하지 않습니다. 로그 시각의 해상도는 1초입니다. 다른 콘솔 형식으로 인해 시각을 읽을 수 없으면 측정값을 비워 둡니다.

1. 모의 주인은 도보 몹이나 탈것의 수평 이동을 봅니다. 창을 사용하는 적이 보이고 5.8칸 안에서 주인 방향 성분이 틱당 0.04칸 이상이면 반응을 예약합니다. 누구를 노리는지, 무기 준비 시간, 예상 피해와 늑대가 선택한 동작은 읽지 않습니다.
2. 4~8틱을 기다리고 25% 확률로 4틱을 더 기다립니다. 허스크가 함께 있으면 2틱을 추가합니다. 좌우를 정하고 뒤쪽 성분을 0.10~0.55로 잡아 7~11틱 동안 같은 방향으로 걸은 뒤 10~17틱 쉽니다. 적이 중간에 돌아도 예정한 방향을 다시 고르지 않습니다.
3. 기본 `RUN`은 2틱부터 30틱까지 적을 향해 달립니다. 먼저 맞거나 첫 회피 시점이 오면 달리기 입력을 멈춥니다. 다른 장면은 첫 반응까지 기다립니다. `walk`에서는 같은 시작 위치에서 `RUN`의 접근 속도를 걷는 속도로 낮추고, 나머지는 처음에 진행선과 직각으로 14틱까지 걷습니다.
4. `late`는 반응을 4틱 더 늦춥니다. `hold`는 옆걸음을 끕니다. `hold`에서도 `RUN`의 처음 달리기와 첫 피격 시 정지는 유지합니다. 모든 조건에서 공중·넉백·피격 직후에는 이동 입력을 보류하고 다음 발판이 없을 때 제동합니다.
5. 검사 전용 플레이어는 매 서버 틱 직전 기존 수평 속도에 걷기 0.095 또는 달리기 0.121의 입력을 더합니다. 마찰, 충돌, 공중 이동, 피격과 넉백은 게임이 처리합니다. 명중할 때의 직전 두 위치와 게임이 창 피해 계산에 사용한 속도도 맞춰 봅니다. 운영 플러그인은 플레이어를 움직이지 않습니다.

## 비교할 때 주의할 점

### 새 사망을 확인하는 예

걷다가 피하는 조건을 두 번째로 실행한 `walk-repeat`에서 `PIGSPEAR` 128521번은 주인과 늑대가 둘 다 죽었습니다. 같은 배치의 3.83.0 재시험 `walk-again`에서는 둘 다 살았습니다. 통합 리플레이에서 해당 배치를 열고 95틱 전후를 보세요. 늑대가 주인 가까이에서 이탈한 뒤 96틱에 주인이 맞고, 145틱에 주인이 죽었습니다. 늑대의 마지막 피격은 300틱입니다. 첫 실행과 재시험은 따로 비교합니다.

기본 회피 576개의 배치를 두 차례 비교하면 주인 피격이 줄어든 배치가 두 번 모두 일관된 경우는 38개, 늘어난 경우는 15개였습니다. 나머지에는 변화가 없거나 두 번의 결과가 다른 배치가 들어 있습니다. 판별 기준은 [네 기록](evasion/repeats.csv)의 `ownerHitsDirection`입니다.

- [서버 목록](evasion/servers.csv)에서 JAR과 좌표 로그의 SHA-256, 시작 인수, Paper와 Java 버전을 확인합니다. 두 버전의 개체 번호, 시작 위치, 감지 시점과 배치별 반응 순서를 대조합니다. 공격이 달라지면 돌진을 본 시점과 실제 입력도 달라집니다. 난수 순서와 충돌에 따른 차이가 남을 수 있습니다.
- [판별 기록](evasion/cases.csv)의 `warned`는 회피 기회를 인식한 판, `stepped`는 옆걸음 입력이 있었던 판입니다. `steps`는 입력 틱 수이고 `positive`는 그 방향으로 실제로 0.01칸 넘게 간 틱 수입니다. `unseen`, `waiting`, `blocked`, `early`, `later`는 첫 관측 전, 반응 대기 중, 반응 예정 후 첫 입력 전, 첫 입력부터 4틱, 그 이후의 창 피격 **횟수**입니다. 공중에서 밀리며 움직인 경우에도 좌표가 바뀔 수 있습니다.
- `ownerHits`는 허스크를 포함한 전체 피격, `ownerSpear`는 창 피격입니다. 피해량은 이벤트에 기록된 최종 피해의 합이므로 마지막 일격의 초과분이 포함될 수 있습니다. 사망은 치명적인 피해 이벤트로 확인합니다. 늑대가 여럿일 때 피격과 사망은 모든 늑대를 합칩니다. `cleared`는 탈것을 제외한 모든 적이 늑대의 물기에 죽은 판만 셉니다. 시간 종료나 단순 개체 제거에는 처치 점수를 주지 않습니다.
- [반복 기록](evasion/repeats.csv)의 방향값 1은 새 버전 두 값의 최솟값이 이전 버전 두 값의 최댓값보다 큰 경우입니다. 반대면 −1, 범위가 겹치면 0입니다. 통계적 유의성을 뜻하지 않습니다. 일반 호위 480판과 마주 달리기 96판은 나눠 보세요. 총계와 하위 분류를 합산하면 같은 판을 여러 번 셉니다.
- [걷기 반복](evasion/walk_repeats.csv)도 같은 방식으로 비교합니다. [조건별 비교](evasion/comparisons.csv)의 `before`와 `after`는 같은 배치에서 조건을 바꾼 두 실행입니다. `up`, `down`, `equal`은 각각 해당 값이 커진 판, 작아진 판, 같았던 판입니다. `hold`와 `normal`을 비교할 때도 공격이 오기 전에 늑대가 막아 준 배치를 포함합니다. 피하는 데 성공한 판만 뽑으면 결과가 편향됩니다.
- [같은 배치의 20 TPS와 80 TPS](evasion/rates.csv)에서 이름 끝의 `83`과 `84`는 3.83.0과 3.84.3, `t20`과 `t80`은 목표 틱 속도입니다. `Up`은 버전을 바꾸었을 때 값이 증가한 속도를 표시합니다. 두 속도에서 모두 증가하면 `both`입니다. 서버 부하나 게임 내 난수로 발생한 차이까지 속도 때문이라고 단정할 수는 없습니다.
- `prior`와 `again`은 3.83.0, `full`과 `repeat`는 3.84.3입니다. `preview`, `previous`, `draft`는 각각 중간 시험본 3.84.0, 3.84.1, 3.84.2입니다. [실험용 변형](stride.py)은 별도 폴더에서 만듭니다.
- `selfonly`는 자기 자신이 표적일 때만 나란히 달리고, `norun`은 나란히 달리는 동작만 끕니다. `immediate`는 창을 사용하기 시작한 직후 느린 접근에도 반응합니다. `noarc`는 혼자 추격을 받는 늑대가 옆으로 돌 때 창끝이 주인을 지날지 다시 살피는 판단만 끕니다. 두 방향의 발판과 주인 간격은 똑같이 확인합니다.
- `actions.csv.gz`의 `at`은 회피를 지시한 틱이고 `ownerGap`은 관측 시점의 주인 거리입니다. 멀리 달아난 늑대가 크게 방향을 튼 기록에서 관측 거리가 14칸보다 짧으면, 같은 틱에 같은 늑대가 순간이동한 기록과 직전 틱의 수평 거리(`beforePortGap`)가 모두 있어야 합니다. 직전 거리도 14칸 미만이면 검사를 통과할 수 없습니다.
- [실제로 선택한 회피](evasion/movement.csv)는 같은 늑대가 연달아 `RUN_WITH`를 선택한 구간을 묶습니다. 첫 지시 때 공격자나 말이 향하던 방향으로 3틱 후 0.01칸 넘게 움직이면 `forward3`, 3틱 순변위와의 코사인이 0.7 이상이면 `aligned3`입니다. `oneAlignedStep`은 세 걸음 중 하나라도 그 정도로 맞은 경우입니다. 사망, 순간이동, 표본 부족과 거의 멈춘 상대는 제외 사유를 기록합니다.
- [돌진선에 있었던 모든 첫 만남](evasion/crossings/summary.csv)은 명령 유무와 무관하게 찾습니다. 처음 창을 사용한 뒤 지상에서 공격자의 진행 방향 앞 1.15~3.05칸, 좌우 0.5칸 이내이고 높이 차가 1칸 이내인 첫 순간입니다. 몸의 수평 속도 하한은 피글린 0.09, 좀비 말 0.11입니다. 그때도 창을 사용 중이었다는 보장은 없습니다. [위치와 속도까지 일치한 쌍](evasion/crossings/matched.csv)은 같은 배치, 늑대, 틱, 표적, 피격 보호, 좌표와 속도를 기록 정밀도까지 맞춘 일부입니다.
- [판단 검증](verify.py)은 기록한 명중, 피해량, 물기 거리와 간격, 조기 구조 시 착지 거리, 장면별 장비를 확인합니다. [창 판정 검증](spear_checks.py)은 초근접, 상대속도와 낙하를 따로 봅니다. 배포본에 무기 피해를 바꾸는 코드는 없습니다.

## 기본 조건만 새로 실행하기

최상위 [빌드 안내](../../../README.md#빌드)와 [격리 Paper 검사](../../paper/README.md)에 따라 Java 25와 빌드 의존성을 준비합니다. `PAPER`에는 Paper 26.4 빌드 64를 기동해 준비한 별도 폴더를 지정합니다. 서버 JAR, 동의한 EULA 파일, `libraries`, `versions`, `cache`를 사용합니다. 운영 월드와 계정 자료는 쓰지 않습니다. 대문자로 표시한 나머지 경로에는 새 작업 폴더를 사용합니다. 비교용 JAR은 `releases`에서 읽습니다.

```sh
python -B tests/results/3.84.3/owner_trials.py PAPER OWNER_RUNS --only normal-prior normal-full
python -B tests/results/3.84.3/owner_results.py --pair --pack OWNER_RUNS --data NEW_DATA/evasion
python -B tests/results/3.84.3/owner_results.py --pair --data NEW_DATA/evasion
python -B tests/results/3.84.3/viewer.py new-owners.html --owners --data NEW_DATA
```

이 절차는 기본 두 버전만으로 동작합니다. 네 번의 실행을 비교하는 필터와 다른 조건의 리플레이는 전체 실험에서 사용할 수 있습니다.

## 모든 실험을 새로 실행하기

아래 명령은 앞 절의 출력과 분리한 새 경로에서 실행합니다. 각 명령의 `--pack`은 앞서 기록한 로그에서 결과를 만듭니다. 저장소 안의 원본 결과 폴더에 새 측정값을 섞지 마세요.

```sh
python -B tests/paper/field/retreat.py PAPER RUNS --version all
python -B tests/results/3.84.3/collect.py RUNS DATA
python -B tests/results/3.84.3/verify.py DATA --write
python -B tests/results/3.84.3/crossings.py --pack RUNS --data DATA
python -B tests/results/3.84.3/stride.py --passing --run PAPER PASS
python -B tests/results/3.84.3/stride.py --passing --pack PASS --output DATA/passing
python -B tests/results/3.84.3/variants.py passing --pack PASS --data DATA
python -B tests/results/3.84.3/owner_trials.py PAPER OWNERS
python -B tests/results/3.84.3/owner_results.py --pack OWNERS --data DATA/evasion
python -B tests/results/3.84.3/variants.py evasion --pack OWNERS --data DATA
python -B tests/results/3.84.3/stride.py --formation --run PAPER FORM
python -B tests/results/3.84.3/stride.py --formation --pack FORM --output DATA/formation
python -B tests/results/3.84.3/variants.py formation --pack FORM --data DATA
python -B tests/results/3.84.3/stride.py --run PAPER CLOSE
python -B tests/results/3.84.3/stride.py --pack CLOSE --output DATA/stride
python -B tests/results/3.84.3/stride.py --field --run PAPER FIELD
python -B tests/results/3.84.3/stride.py --field --pack FIELD --output DATA/stride_field
python -B tests/results/3.84.3/stride.py --descent --run PAPER SKY
python -B tests/results/3.84.3/stride.py --descent --pack SKY --output DATA/descent
python -B tests/results/3.84.3/stride.py --recharge --run PAPER AGAIN
python -B tests/results/3.84.3/stride.py --recharge --pack AGAIN --output DATA/recharge
python -B tests/results/3.84.3/neutral.py --run PAPER ZERO
python -B tests/results/3.84.3/neutral.py --pack ZERO --output DATA/neutral
python -B tests/results/3.84.3/distance.py --run PAPER RANGE
python -B tests/results/3.84.3/distance.py --pack RANGE --data DATA/distance
python -B tests/results/3.84.3/suite.py --data DATA --html new-replay.html --csv new-adverse.csv
```

| 자료 | 확인할 내용 |
|---|---|
| [evasion](evasion/summary.csv) | 회피, 걷기, 반응 지연, 입력 끄기, 20 TPS, 동일 배치 반복과 늑대 판단 변경 |
| [passing](passing/summary.csv) | 주인이나 동료가 표적일 때와 허스크 혼전. 자기만 회피, 전부 회피, 회피 끄기 대조 |
| [formation](formation/support.csv) | 측면·후방·대기·접근 속도에 따른 동료의 첫 물기와 도움 |
| [stride](stride/summary.csv) · [stride_field](stride_field/summary.csv) | 두 시험 모두 상대속도에서 늑대의 움직임을 제외한 경우와 초근접 판단을 끈 경우를 대조 |
| [descent](descent/summary.csv) · [recharge](recharge/summary.csv) | 낙하와 재돌진. 위험했던 배치를 다시 쓰면서 개체와 감지 시점 변경 |
| [neutral](neutral/summary.csv) | 표적 없는 좀비의 손, 장비 교체와 이동 방향. 움직임만 시험 |
| [distance](distance/summary.csv) | 체력 7로 멀리 쫓기던 기존 892판과 새 배치 384판. 추가 600판은 3.83.0, 3.84.2와 비교하며 복귀는 별도 96판에서 확인 |
| [cohorts.csv](cohorts.csv) · [changes.csv](changes.csv) | 기존 근접전과 창 전투의 묶음과 개별 변화. `matched`는 시작 조건을 통제한 근접전이고 `variable`은 자연 변동을 허용한 비교 |
| [servers.csv](servers.csv) · [regression_changes.csv](regression_changes.csv) | 필드와 보조 대련의 서버 설정, 기록, 검사 범위와 이상 사례 |

[동료 진입 방식](opposite.py)은 복사본에만 적용합니다. 실험용 변형 JAR은 설치용으로 배포하지 않습니다. 원시 로그에는 가상 참가자의 사건과 좌표만 사용합니다. 개별 대련장이나 서버 로그 전체는 포함하지 않습니다.
