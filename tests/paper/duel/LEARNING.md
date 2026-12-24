# 별도 Paper에서 단독·무리 움직임 학습하기

## 3.50.0 속도와 무리 복귀

[대련 결과와 한계](../../results/3.50.0/README.md) · [실험 목록과 선택표](../../results/3.50.0/study.json) · [대련 서버](../../../tools/duel/README.md)

배포본에는 이미 계산한 이동 선택표만 들어 있습니다. 일반 경비와 야생집은 학습한 돌진을 사용하지 않습니다. 학습이 필요한 쪽에만 임시 탐색 코드를 붙이며 상대와 늑대가 한꺼번에 학습하지 않습니다. 개인 대련, 접속 기록과 월드는 학습에 쓰지 않습니다.

### 저장한 결과를 검사하려면

저장소 루트에서 Python 3.11 이상으로 실행합니다. 외부 패키지와 서버가 필요 없습니다. 첫 실행 때도 별도 설치 없이 검사할 수 있습니다.

```text
python -B tests/paper/duel/test_learn.py
python -B tests/paper/duel/verify350.py
python -B tests/paper/duel/display350.py --check
python -B tests/paper/duel/fit.py --matrix tests/results/3.50.0/matrices/recovery.json --minimum 16
```

`verify350.py`는 학습과 평가의 시작 번호 중복, 훈련한 표와 실제 선택한 부분, JAR 안의 표, 지상과 수중 이동 기록, 같은 조건에서 비교한 대련 및 `summary.json`을 검사합니다. `display350.py`를 옵션 없이 실행하면 `tests/results/3.50.0/report.html`을 다시 만듭니다. 이 파일을 브라우저에서 열고 지형, 상대와 마릿수를 선택하세요. 표에 쓰는 집계값이 파일 안에 있어 인터넷 연결이 필요 없습니다.

### 새 대련을 만들려면

[준비 안내](../README.md#준비)에 따라 한 번 구동한 Paper 26.4, Java 25와 빌드용 `deps/`를 준비하세요. 다음은 PowerShell 예시입니다. `PAPER_DIR`을 그 Paper 폴더로 설정하고 아직 없는 출력 경로를 지정합니다. 서버에서 필요한 라이브러리와 실행 파일만 임시 폴더에 복사해 독립 월드를 엽니다. `--realtime`을 붙이면 20 TPS로 확인합니다. 일반 실험은 서버 틱을 빠르게 진행합니다. 어떤 경우에도 `isolated-training-only.jar`와 검사 플러그인을 운영 서버에 복사하지 마세요.

```powershell
$paper = $env:PAPER_DIR
$duel = "tests/paper/duel"
$jar = "releases/TrailFang-3.50.0.jar"
$study = Get-Content -Raw -Encoding UTF8 tests/results/3.50.0/study.json | ConvertFrom-Json
$hunter = $study.models.hunter
$previous = $study.models.legacy
$off = "0" * 48
python -B "$duel/run.py" $paper $jar out/grass --pace --legacy --repeat 4
python -B "$duel/run.py" $paper $jar out/noarmor --pace --legacy --bare --repeat 4
python -B "$duel/run.py" $paper $jar out/water --swim --repeat 4
python -B "$duel/rally.py" $paper $jar out/without --begin 700128 --size 144 --wolves 3 --table $off
python -B "$duel/rally.py" $paper $jar out/with --begin 700128 --size 144 --wolves 3
python -B "$duel/learn.py" $paper $jar out/ground --begin 720000 --size 504 --wolves 2 --rival $hunter
python -B "$duel/learn.py" $paper $jar out/before --begin 720000 --size 504 --wolves 2 --rival $hunter --candidate --squad $previous
python -B "$duel/learn.py" $paper $jar out/opponent --begin 730008 --size 504 --wolves 4 --rival $hunter --control random
python -B "$duel/support.py" out/ground.csv --from-run out/ground
```

- `--pace --legacy`는 구형 설정에서 보행 입력, 실제 이동, 주인 추종에서 전투로의 전환을 검사합니다. 기본 경비 장비는 인챈트가 없는 늑대 갑옷입니다. `--bare`를 붙이면 갑옷까지 벗깁니다. `--swim`은 같은 입력으로 물살, 정지, 가속, 방향 전환, 물가와 피격을 검사합니다. `speed.py --folder out/tracks --export OLD_PACE OLD_SWIM NEW_PACE NEW_SWIM`에 두 버전을 실행한 폴더 4개를 순서대로 지정하면 고정 열의 수치와 상태만 추립니다.
- `rally.py`는 24판씩 6개 지형을 순환합니다. 짧게 확인할 때는 `--stride 24 --size 6`을 사용합니다. `--table`을 모두 0으로 지정하면 탈출·재합류 방향 선택만 기존 전술에 맡깁니다. 동료가 막고 있는 좁은 입구를 비켜주는 규칙, 지형 안전 검사와 속도는 양쪽에 공통입니다. `--raw`는 별도 돌진 대조군입니다.
- `learn.py`는 기본적으로 돌진과 학습 돌진을 같은 조건에서 모두 실행합니다. `--candidate --squad`는 특정한 협동 표만 지정해 한쪽만 측정합니다. `--control random`은 같은 학습 늑대를 상대로 상대가 학습한 경우와 무작위인 경우를 비교합니다.
- 별도 계단 검사에는 `run.py`의 `--guard --scenes archer,archer4,archerslow,archerslow4,archermid,archermid4 --repeat 30 --trace`를 사용합니다. `archer_floor.py out/archer out/archer.csv`로 높이 기준과 아래 바닥 착지 표본을 함께 집계합니다.

### 새 선택표 학습

```powershell
python -B "$duel/learn.py" $paper $jar out/hunter --begin 740016 --size 504 --wolves 3 --opponent learned
python -B "$duel/fit.py" --role hunter --matrix out/hunter.json out/hunter/steps.csv
python -B "$duel/learn.py" $paper $jar out/pack --begin 750024 --size 504 --wolves 3 --train --rival $hunter
python -B "$duel/fit.py" --role squad --matrix out/pack.json out/pack/steps.csv
python -B "$duel/rally.py" $paper $jar out/return --begin 760032 --size 576 --wolves 3 --train --rival $hunter
python -B "$duel/fit.py" --role rally --minimum 16 --prior 32 --matrix out/return.json out/return/steps.csv
```

위 명령은 작은 독립 실험입니다. 여기서 `$hunter`는 배포 실험에서 학습한 고정 상대입니다. 다른 상대를 쓰려면 먼저 얻은 32자 선택표를 전달합니다. 여러 마릿수와 상대를 합칠 때는 서로 겹치지 않는 번호로 실험한 여러 `steps.csv`를 같은 `fit.py` 명령에 넘깁니다. 새로 훈련한 복귀 표를 검증할 때는 학습과 개발에 쓰지 않은 번호로 `rally.py --table`을 사용합니다. 결과를 설치된 서버에 자동 적용하는 절차는 없습니다.

`study.json`의 `training`에는 실행별 시작 번호, 마릿수, 역할, 상대와 실험 빌드 검증값을 기록했습니다. `formation`은 무리가 함께 탐색합니다. `partners`는 앞서 학습한 동료들 옆에서 한 마리씩 움직임을 바꿉니다. `cover`는 동료의 지원 없이 혼자 노출되는 시간에 추가 감점을 넣은 후보입니다. `recovery`는 [지형 실험](RallyChecks.java)에서 수집합니다. 실험 중에 만든 중간 JAR은 배포하지 않습니다. 저장한 전이 집계에서 같은 표를 다시 만들 수 있지만 최종 JAR로 새로 시뮬레이션하면 중간 빌드, 월드와 개체 난수 때문에 결과가 달라질 수 있습니다.

복귀에는 홈, 흐르는 물, 잔잔한 물, 고립, 재합류, 동료 지원의 6개 상황이 있습니다. 직전 피격, 동료와의 거리, 상대 시선에 따라 48개 상태로 나누고 기존 움직임, 바깥쪽, 양옆, 동료 방향과 대각선 중 하나를 고릅니다. 시야가 닿는 같은 주인의 동료만 참고합니다. 명령, 폭발·화재 대응과 구조가 우선이며 안전한 발판과 제동 거리가 사라지면 즉시 기존 전술로 돌아갑니다. 판단할 때는 실험 번호, 상대가 돌아설 시점, 실험 점수와 지형 이름을 알 수 없습니다.

학습 시 실제 물기와 피해, 첫 안전 탈출, 첫 재합류, 재합류 뒤 직접 물기, 퇴로와 고립 시간을 반영합니다. 같은 거리를 헤엄치며 반복해서 점수를 얻지 못하도록 물길에서의 진전은 최고 기록만 사용합니다. 한 행동부터 다음 판단까지의 보상을 틱당 0.951로 할인합니다. 복귀는 16회, 나머지는 24회 이상 관측된 행동끼리 비교하고 각 상태 평균을 관측 32개만큼 더해 드문 선택의 과대평가를 줄입니다. 관측이 부족한 상태에서는 기존 전술을 유지합니다.

---

# 3.49.8 당시의 실험 절차

아래 내용은 3.49.8의 기준과 실행 예시입니다. 저장한 결과는 지금도 검사할 수 있습니다. 이전 JAR로 탐색을 다시 실행하려면 소스와 실험 도구도 해당 태그에서 사용하세요.

## 저장된 결과 확인

저장소 루트에서 Python 3.11 이상으로 실행합니다. 아래 명령은 서버를 열지 않습니다. `board.py`를 옵션 없이 실행하면 `tests/results/3.49.8/report.html`을 다시 생성합니다. 파일을 브라우저로 열면 마릿수, 비교 대상과 조준 반응 속도를 바꿔 볼 수 있습니다.

```text
python -B tests/paper/duel/test_learn.py
python -B tests/paper/duel/release.py
python -B tests/paper/duel/board.py --check
python -B tests/paper/duel/fit.py --matrix tests/results/3.49.8/matrices/wolf.json
```

`study.json`은 실제 배포 파일의 검증값, 정책별 선택표, 학습에 사용한 시작 번호와 상대의 종류, 평가에 사용한 시작 번호와 상대를 담습니다. 같은 일대일 기록을 다시 쓰는 첫 물기용 표는 한 번만 세며 학습과 평가에 같은 번호가 있으면 검사에서 실패합니다. `release.py`는 집계된 전이로부터 표를 다시 계산해 Java 소스와 배포 JAR에 맞춰 보고, 저장한 대련을 다시 짝지어 검사합니다. 파일만으로 결과를 다시 집계할 수 있습니다. 월드와 개체의 내부 난수 때문에 Paper를 새로 실행한 결과에는 차이가 생깁니다.

## 학습 범위

`/guard learn`은 대련장 전용입니다. 기본 AI의 평판, 주인 명령, 공격 목표, 구조, 장비와 물기 처리는 유지합니다. 이동 선택은 기존 발판, 위험, 경로와 제동 검사에 통과해야 합니다. 움직일 수 없는 경우 기존 전술에 맡깁니다. 좌표나 넉백 값, 공격 사거리, 물기 판정을 학습으로 조작할 수 없습니다.

| 주체 | 관찰 | 선택 |
|---|---|---|
| 한 마리 | 접근 단계, 상대 시선과의 좌우 차이, 상대의 전후·가로 이동, 최근 직격 | 64개 상태에서 10가지 진입 각도와 방향 중 선택. 첫 물기를 시도할 때 상대가 옆으로 움직이거나 물러나면 별도 32칸을 사용 |
| 연속 피격 | 거리, 조준선에서 벗어난 정도, 상대가 좁히는 속도, 연속 밀림 | 24개 상태에서 8가지 짧은 대응 중 선택. 착지 중에는 실제 검격으로 밀렸고 아래와 앞으로 미끄러질 땅이 안전한지 검사 |
| 무리 | 같은 주인과 상대를 둔 늑대의 수, 접근 단계, 시선 방향, 옆자리 점유, 앞선 동료 | 120개 상태에서 8가지 보행 중 선택. 두세 걸음 안에서 빈 쪽을 향하고 뒤가 차 있으면 인접한 자리를 잠시 사용 |
| 훈련 상대 | 지연시킨 늑대 위치와 가로 이동, 최근 적중과 검을 휘두른 시점 | 32개 상태에서 이동과 공격 간격 14가지. 여러 마리가 있으면 표적 유지와 변경을 합쳐 28가지 |

발판과 실제 이동은 서버가 처리합니다. 늑대마다 관찰과 선택 시점이 다릅니다. 무리의 위치 정보에 동료의 공격 대기 시간은 들어가지 않습니다. 무리 안에서도 각자 첫 진입과 연속 피격 대응을 유지합니다. 다른 늑대가 탈락해 한 마리만 남으면 무리의 자리 선택이 해제됩니다.

## 학습 과정

1. 새 평지에서 일대일 또는 한 플레이어 대 2~4마리의 대련을 엽니다. 한 장면은 190틱까지 진행합니다. 체력을 넉넉히 부여해 같은 시간 동안 실제 물기와 공격 피해를 셉니다. 승률을 측정하는 실험은 아닙니다.
2. 탐색할 한쪽을 고르고 상대의 정책을 고정합니다. 탐색자는 해당 상태에서 균등하게 행동을 골라 실제 Paper 결과를 수집합니다. 무리는 처음에 각자 탐색합니다. 후속 학습에서는 동료들이 앞서 배운 표대로 싸우는 동안 한 마리씩 돌아가며 새 행동을 시험합니다.
3. 늑대는 자신의 물기에 +5, 동료의 물기에 +2.5를 받습니다. 직격은 −5, 연속 피격에는 −1.4가 추가되고 휩쓸기는 −2.4입니다. 동료 피격에도 작은 감점이 있습니다. 상대 뒤에 자리 잡기, 양방향 압박, 서로 겹친 시간, 검만 닿는 거리와 조준선 노출도 반영합니다. 상대에게는 명중과 물기 피해를 반대 방향으로 보상합니다. 실제 가중치와 중간 보상은 [PolicyChecks.java](PolicyChecks.java)에 있습니다.
4. 다음 선택까지의 틱당 보상을 0.951로 할인해 합산합니다. 마지막 선택도 종료 시점까지 셉니다. 상태와 행동별 횟수, 보상 합계, 다음 상태별 할인 가중치 합계를 저장합니다. `fit.py`는 이 자료로 각 행동의 미래 가치를 반복 계산합니다. 24회 미만인 행동은 제외하고 상태 평균에 해당하는 관측 32개를 더해 드문 행동의 과대평가를 줄입니다. 표본이 모두 부족하면 기존 행동 0을 씁니다.
5. 첫 물기용 `--opening`은 동일한 일대일 기록에서 첫 물기를 포함한 선택까지만 사용합니다. 그 선택에 할인한 추가 보상 12를 주고, 접촉까지 틱당 0.088을 뺍니다. 각 선택의 원래 구간 보상은 유지합니다. 첫 물기 이후로는 미래 가치를 이어 계산하지 않습니다.
6. 학습 서버를 닫은 뒤 평가용 상대와 늑대 표를 고정하고 새로운 시작 번호를 배정합니다. 운영 서버의 플레이어 기록, 월드, 실명, 접속 정보는 학습 파일에 들어가지 않습니다. 실제 대련에서 관찰한 접근 속도와 공격 간격은 모의 조건의 범위를 정하는 데 참고했습니다.

## 새 실험 실행

[빌드](../../../README.md#빌드)를 먼저 마친 뒤, 별도의 Paper 26.4 실행 폴더를 `PAPER_DIR`에 지정합니다. 해당 폴더에는 `server.jar`, `cache`, `libraries`, `versions`와 약관에 동의한 `eula.txt`가 있어야 합니다. 각 실험은 새 폴더에서 `127.0.0.1`의 임시 포트, 화이트리스트, 새 평지와 합성 플레이어를 사용합니다. 원본의 월드나 프로필, 서버 설정은 복사하지 않습니다. `--train`은 탐색을 위한 임시 JAR을 생성합니다. 이 파일은 실험 폴더에서만 사용하세요.

다음은 PowerShell 예시입니다. 출력 폴더와 행렬 파일은 매번 새 이름으로 지정하세요. 빠르게 실험을 확인하려면 학습용 `--size`를 줄일 수 있습니다. 정식 비교에는 400쌍 이상이 필요합니다.

```powershell
$jar = "releases/TrailFang-3.49.8.jar"
$learn = "tests/paper/duel/learn.py"
$fit = "tests/paper/duel/fit.py"
$paper = "PAPER_DIR"

# 기존 돌진 세 마리를 상대하는 학습 상대
python -B $learn $paper $jar out/hunter --begin 300000 --size 960 --wolves 3 --opponent rush
python -B $fit --role hunter --matrix out/hunter.json out/hunter/steps.csv
$hunter = (python -B $fit --matrix out/hunter.json)[-1]

# 고정한 상대와 싸울 때 늑대들의 접근과 자리 선택
python -B $learn $paper $jar out/team --begin 302000 --size 960 --wolves 3 --train --rival $hunter
python -B $fit --role squad --matrix out/team.json out/team/steps.csv
$team = (python -B $fit --matrix out/team.json)[-1]
python -B $learn $paper $jar out/partners --begin 304000 --size 960 --wolves 3 --train --partners $team --rival $hunter

# 배포된 무리와 기존 돌진을 같은 상대에게 시험
python -B $learn $paper $jar out/pairs --begin 306000 --size 480 --wolves 3 --rival $hunter
python -B tests/paper/duel/paired.py out/pairs/results.csv --split lag
```

- `--wolves`는 1~4이며 생략하면 1입니다. 여러 마릿수의 학습 자료를 `fit.py`에 함께 넘길 수 있습니다. 무리의 기록 번호는 장면 번호의 네 배에 개체 순번을 더한 값입니다. 각 개체의 전이가 섞이지 않도록 구분합니다.
- `--opponent learned`는 배포된 학습 늑대를 상대로 훈련합니다. 한 마리를 상대할 때 행렬의 역할은 `rival`, 무리는 `hunter`입니다. 같은 쪽만 계속 개선하는 대신 상대와 늑대를 번갈아 학습시킵니다.
- `--train`의 역할은 한 마리일 때 `wolf`, `--train --counter`는 `counter`, 2~4마리는 `squad`입니다. `--opening`은 `fit.py`에서 `steps.csv`와 같은 폴더의 `results.csv`도 읽습니다.
- `--squad`나 `--wolf`로 새 후보 표를 격리 실험에만 적용합니다. `--wolf`는 첫 진입에도 지정한 표를 사용합니다. 두 옵션을 빼면 실제 전달한 JAR을 그대로 평가합니다.
- `--solo`는 여러 마리가 각자 단독 정책을 쓸 때와 무리 정책을 쓸 때를 비교합니다. `--rival`에 고정한 상대를 넘기고 `--control random`을 추가하면 같은 늑대에게 무작위 상대와 학습 상대가 각각 도전합니다.
- `--combo`는 짧게 따라붙는 움직임과 11~13틱의 기본 공격 간격을 사용합니다. 상대가 고르는 두 공격 시점에 따라 실제 간격은 더 길어질 수 있습니다. `--trace`는 틱별 기록, `--realtime`은 기본 서버 속도를 사용합니다.

## 비교에서 주의할 점

같은 시작 번호는 생성 위치, 좌우 방향, 관찰 지연과 회전 한도, 조준 오차와 공격 간격을 공유합니다. 두 조건의 실행 순서는 번갈아 바꿉니다. 지연된 몸체에 조준선이 맞고 현재 몸까지의 거리가 사거리 이내이며 시야가 확보돼야만 훈련 상대가 공격합니다. 시선은 틱당 최대 10~31도씩 움직입니다. 훈련 상대는 좌표와 시선을 제어하는 모의 플레이어입니다. 실제 사람의 반응, 네트워크, 방어구, 지형 조작까지 재현하지는 않습니다.

한 판의 점수는 물기 횟수에서 직격 횟수와 휩쓸기 피해 횟수의 절반을 뺀 값입니다. 상대 검증에서는 부호를 바꿉니다. 늑대 수와 무관하게 시작 번호 하나가 관측 한 개입니다. `paired.py`는 같은 시작 번호의 차이를 평균 내고, 그 차이의 표본 표준편차를 사용한 근사 95% 구간을 출력합니다. 첫 물기가 없으면 190틱으로 셉니다. 실제 피해량이나 승률과 구별해 해석하세요.

출시 비교는 동일 조건 400쌍 이상, 추락과 순간이동 0, 점수 차이 0.25 이상, 구간 하한 양수, 첫 물기 평균 지연 3틱 이내를 요구합니다. 물기 성공 판수와 총 물기는 각각 기존의 97% 이상이어야 합니다. 한 마리는 직격과 노출이 각각 3% 넘게 늘지 않고 좌우 폭과 후방 시간이 각각 90%, 95% 이상이어야 합니다. 무리는 직격과 노출 증가가 각각 5% 이내이고, 겹침이 3% 이상 줄거나 휩쓸기가 줄어야 합니다. 상대는 무작위보다 점수 차이의 하한이 높아야 합니다. 협동만 따로 끄는 비교는 보조 지표입니다.

## 무리에서 혼자 노출된 구간 확인

`--wolves 2` 이상으로 비교를 실행한 뒤, 같은 시점에 동료가 물기 거리에 있었는지 나눠 확인합니다. 각자 움직이는 조건과 협동을 켠 조건을 비교하려면 위 대련 명령에 `--solo`를 추가하세요. 두 조건은 마릿수와 상대가 같습니다.

```powershell
python -B tests/paper/duel/support.py out/coverage.csv --from-run out/pairs
python -B tests/paper/duel/support.py tests/results/3.49.8/support/4.csv
```

`covered`와 `uncovered`의 합은 원래 관측한 `exposed`와 일치해야 합니다. 예를 들어 네 마리가 동시에 검의 사거리 안에 있고 그중 한 마리만 물기 거리에 있으면 `covered`는 3, `coveredTicks`는 1 증가합니다. 한 마리도 물기 거리에 없다면 `uncovered`는 4, `uncoveredTicks`는 1 증가합니다. `longestOpen`은 후자의 상황이 이어진 최장 시간입니다. 거리에 따른 구분이며 동료가 실제로 물었는지 별도로 확인해야 합니다.

## 실제 물과 외길, 명령 확인

```powershell
$run = "tests/paper/duel/run.py"
python -B $run $paper $jar out/water --shake --repeat 10
python -B $run $paper $jar out/edge --rim --repeat 8
python -B $run $paper $jar out/empty --rim --scenes rushempty,aiwkempty,baseempty,rushempty,aiwkempty,baseempty --repeat 20 --trace
python -B $run $paper $jar out/commands --kit tools/duel/plugins/GuardLab-1.11.0.jar
```

`base`, `rush`, `aiwk`는 각각 일반 경비, 기존 돌진, 학습 돌진입니다. 비교할 이전 JAR에는 `--scenes`로 `base`와 `rush` 장면만 지정합니다. `--kit`은 격리된 대련장에서 실제 명령과 장비를 확인한 뒤 임시 늑대 세 마리를 차례로 경기장 아래로 옮겨 링아웃을 유도합니다. 그때마다 TrailFang에 남은 실제 개체와 수를 검사하고, 마지막 한 마리가 이전 대형을 계속 쓰지 않는지 확인합니다. 이 검사는 추락을 측정하는 전투 비교와 별개입니다.

`clash`는 몸을 터는 동안 실제 검격이 적중한 뒤 11틱을 제외하고 지면에 닿은 구간을 관찰합니다. `rim`은 외길을 막은 동안과 190틱에 길을 열고 상대가 돌아선 뒤를 나누어 기록합니다. `empty`는 장애물 없는 유리 외길을 사용합니다. 같은 목록을 두 번 넣고 20회씩 실행해 유형마다 40판을 확인합니다.
