# 경비와 추격을 같은 조건에서 다시 보기

[저장된 측정값과 비교표](../../results/3.49.4/README.md) · [변경 내역](../../../docs/RELEASE-3.49.4.md)

저장된 두 버전을 다시 집계하려면 저장소 최상위에서 다음 명령을 실행합니다. Python 표준 라이브러리만 필요합니다.

```text
python -B tests/paper/duel/compare.py
```

장면 순서, 반복 수, 열 형식, 실제 채굴 시도, 두 번째 반전, 시야 차단과 설정 전환이 있었는지 확인합니다. 각 장면의 피격과 물기를 나란히 출력합니다. 숫자는 실행마다 달라질 수 있으므로 이 명령은 특정한 승률을 요구하지 않습니다.

[45가지 지형·위험 장면](PRESSURE.md), [수레 옆 방패와 구석 탈출 30종](CORNERS.md), [조준 추적과 탈출 47종](RECOVERY.md)을 함께 비교합니다. 3.49.2와 3.49.3의 비교에는 `--release 3.49.3`을 붙입니다. 3.49.1과 3.49.2를 비교하려면 `--release 3.49.2`를 붙입니다. 3.49.0과 3.49.1의 이전 비교는 `python -B tests/paper/duel/compare.py --release 3.49.1`로 확인할 수 있습니다.

## 새로 측정하기

Java 25의 `java`와 `javac`, Python 3.12, EULA에 동의하고 한 번 실행한 Paper 26.4 폴더가 필요합니다. 아래 예시의 `PAPER_DIR`을 그 폴더로 바꾸세요. 경로에 공백이 있으면 따옴표로 감쌉니다. 결과 폴더는 매번 새 경로를 지정합니다. 3.49.3을 측정할 때는 JAR 이름과 출력 폴더를 함께 바꿉니다.

```text
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/guard --guard --repeat 12
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/archers --guard --repeat 30 --scenes archer,archer4,bankwall
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/solo1 --guard --repeat 30 --scenes archer --trace
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/solo2 --guard --repeat 30 --scenes archer --trace
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/follow --repeat 10 --scenes blind,cut,cut4,abort,bank,bank4,bankturn,corner
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/strict --plan strict
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/visibility --plan visibility --realtime
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/switch --plan switch
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/realtime --guard --repeat 1 --realtime --scenes bank4,bankturn,corner,cart,carttrigger,crystal,crystallow,cut4,archer,archer4
```

- 실행기는 `server.jar`, `eula.txt`, `cache`, `libraries`, `versions`와 지정한 TrailFang JAR을 임시 폴더로 복사합니다. 새 평지 월드에서 로컬 주소와 임의 포트를 사용합니다. 개인 월드, 플레이어 정보, 설정과 GuardLab은 가져오지 않습니다.
- 측정 도구가 블록을 바꾸고 모의 플레이어와 늑대를 배치한 뒤 서버를 종료합니다. 운영 서버에 측정 도구를 설치하지 마세요. 임시 폴더 밖에는 `server.log`와 `results.csv`가 남습니다. 공개할 때는 CSV만 확인해 사용합니다.
- 기본값은 Paper의 틱 가속입니다. `--realtime`은 정상 속도로 실행합니다. `--trace`는 기본 장면에서 두 틱마다 좌표, 자세와 목적지를 더 기록합니다. `--plan`은 [기존 추격 도구](../pursuit/README.md)의 별도 측정 모드를 켜며 미리 정한 순서로 실행합니다.

## 기본 장면

`--guard`는 집을 지키는 늑대를 모사합니다. 오프라인 주인을 지정하고 경비 위치와 적대 대상을 설정합니다. 일반 동행 장면은 주인 피격으로 시작합니다. 크리스털 장면에서는 항상 경비 늑대를 사용합니다. 상대의 체력은 매 틱 복구합니다. 피해 사건을 오래 세기 위해 갑옷 없는 늑대의 체력을 400으로 두고, `crystallow`에서만 8로 낮춥니다. 생존율과 승률은 측정하지 않습니다.

| 장면 | 관찰할 행동 |
|---|---|
| `bank`, `bank4`, `bankwall` | 한 마리 또는 네 마리가 물가에서 검을 피하고 뭉치지 않는지 봅니다. 마지막 장면에는 뒤쪽에 유리벽이 있습니다. 190틱에 상대를 뭍으로 옮깁니다. |
| `bankturn` | 상대가 계속 물속에 있으면서 등을 보이고 1.35블록 더 헤엄친 뒤 멈춥니다. 다시 물 수 있는지 확인합니다. |
| `cut`, `cut4`, `abort` | 실제 전투 중인 첫 늑대 발밑의 나뭇잎에 채굴 신호를 보냅니다. 4틱 후 파괴하거나 중단합니다. 조준 또는 발판 조건이 맞지 않은 시도는 `missedCut`으로 구분합니다. |
| `corner` | 한 칸 폭으로 꺾인 유리 다리에서 네 마리가 검을 겨눈 상대를 기다렸다가 등이 보이면 따라갑니다. |
| `blind` | 돌벽 뒤 상대를 세 마리 모두 볼 수 없을 때 뒷걸음 예측이 남는지 봅니다. |
| `cart`, `carttrigger` | 멈춘 TNT 수레를 99틱 보고 점화 후 10틱을 더 봅니다. 별도 장면에서 일반 화살과 불화살을 충돌 직전에 치우고 수레를 움직입니다. |
| `crystal`, `crystallow` | 가까운 크리스털과 상대 옆 크리스털을 차례로 놓고 가까운 것부터 없앱니다. 매 틱 위험 비교와 실제 회피 상태를 대조합니다. |
| `archer`, `archer4` | 유리 외길에서 나뭇잎과 꿀 블록 쪽으로 꺾어 쇠뇌 사수에게 접근합니다. 14틱부터 32틱 간격으로 시야가 트이면 가장 가까운 늑대에게 화살을 발사합니다. |

검은 가장 가까운 늑대를 조준하고 눈에서 3블록 이내의 첫 충돌을 확인합니다. 16틱부터 공격하며 한 번 휘두르면 13틱을 기다립니다. 190틱부터 공격을 멈추고 돌아섭니다. 짧은 장면은 그 전에 끝납니다. 폭발물 장면은 감지와 회피 전환을 검사합니다. 수레와 크리스털을 실제로 폭발시키지 않습니다.

## 추격 계획

- [strict](strict.txt)는 한 칸 다리, 복도, 평지와 엄폐물 사이에서 반복해서 돌아보기, 뒷걸음질, 달아나기 등을 비교합니다. `trap`은 두 번째 반전부터 최대 120틱 동안 계속 조준합니다. 시야와 눈에서 대상 몸까지의 광선이 모두 맞을 때 공격하고 피격 후 무적 시간을 유지합니다.
- [visibility](visibility.txt)는 18틱에 벽을 세운 뒤 움직이는 상대와 정지한 상대를 각각 다섯 번 봅니다. 31틱부터 80틱 직전까지 연속 8틱 이상 아무도 상대를 볼 수 없는 구간을 셉니다.
- [switch](switch.txt)는 짧은 뒤돌기 예측이 켜진 뒤 임시 서버에서 `combat.foresight`를 끕니다. 설정 다시 읽기 직후부터 예측이나 매복 신호가 남는지 확인합니다.

두 측정 방식에서 거리 노출과 추락을 세는 기준이 다릅니다. [기본 장면의 열 정의와 비교 범위](../../results/3.49.1/README.md)를 함께 확인하세요.
