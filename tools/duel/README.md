# TrailFang 3.50.0 경비 대련 서버와 분석 도구

혼자 연습할 수 있는 Paper 26.4 서버에 경비 대련장과 야생집을 만듭니다. 서버가 기록한 시선, 늑대의 몸 크기와 지형을 바탕으로 실시간 관측실과 다시 보기를 제공합니다. 화면 녹화나 클라이언트 모드는 필요 없습니다.

[대련용 ZIP](https://github.com/tungsten-wolf/mc_trailfang/releases/download/v3.50.0/TrailFang-3.50.0-duel.zip) · [파일 검증값](https://github.com/tungsten-wolf/mc_trailfang/releases/download/v3.50.0/TrailFang-3.50.0-duel.zip.sha256) · [소스](https://github.com/tungsten-wolf/mc_trailfang/tree/v3.50.0/tools/duel)

## 시작하기

1. [Paper 실행 환경](https://docs.papermc.io/paper/getting-started/)에 맞게 Java 25와 Python 3.11 이상을 준비합니다. 터미널에서 `java -version`, `python --version`으로 확인합니다. Python은 표준 라이브러리만 사용합니다.
2. ZIP을 새 폴더에 풀어 Windows의 `start.cmd`를 실행합니다. 다른 환경에서는 같은 폴더에서 `python duel.py start`를 실행합니다. 저장소 전체를 받은 경우 `tools/duel`에서 실행하면 됩니다.
3. [Minecraft EULA](https://www.minecraft.net/en-us/eula)를 읽고 동의하는 경우에만 `YES`를 입력합니다. 별도 설치를 먼저 했다면 `runtime/eula.txt`를 직접 편집해도 됩니다. 처음에는 서버 파일, 라이브러리 다운로드와 월드 생성에 시간이 걸립니다.
4. 서버 창에 `Done`이 표시되면 Minecraft Java Edition 26.4에서 `127.0.0.1:25565`로 접속합니다. 야생집은 `Wild ready`까지 기다립니다. 대련을 시작하려면 채팅에 `/guard 1`을 입력하세요.
5. 같은 PC에서 [조준선 보기](http://127.0.0.1:18765/?pov=1) 또는 [지도 보기](http://127.0.0.1:18765/)를 엽니다. `/guard stop`은 기록을 끝냅니다. 서버를 닫을 때는 서버 창에 `stop`을 입력하거나 `stop.cmd`를 실행하고 저장이 끝날 때까지 기다립니다.

**기존 월드에 넣지 마세요.** GuardLab은 전용 평지 월드 `practice`의 대련장을 재구성합니다. 처음 설치할 때 빈 공간에만 대련장을 만들고, 재시작할 때는 그대로 둡니다. 일반 서버에는 TrailFang JAR만 설치하세요.

## 명령과 초기화 범위

| 명령 | 동작 |
|---|---|
| `/guard 1` … `/guard 4` | 잔디, 물가, 계단, 유리벽이 있는 대련장에서 한 마리부터 네 마리까지 상대합니다. 인원 생략 시 네 마리입니다. |
| `/guard diamond` | 다이아 갑옷 한 마리와 싸웁니다. 전용 인챈트 한 종류를 무작위로 고릅니다. 호흡 III과 물갈퀴 III이 있고 가시는 없습니다. |
| `/guard diamond 2 sprint` | 두 마리 모두 질주를 선택합니다. 수와 `random`, `bite`, `sprint`, `resistance`를 조합할 수 있습니다. |
| `/guard rush` 또는 `/guard rush 2` | 실험용 돌진을 켭니다. 기본 한 마리이고 1~4마리를 선택할 수 있습니다. |
| `/guard learn` 또는 `/guard learn 2` | 별도 서버에서 훈련한 돌진을 씁니다. 한 마리로 시작하며 2~4마리는 동료와 함께 움직일 자리를 고릅니다. |
| `/guard learn diamond 2 sprint` | 학습한 두 마리에게 풀인챈트 질주 다이아 갑옷을 입힙니다. 수와 전용 인챈트는 생략할 수 있습니다. |
| `/guard rush diamond 1 sprint` | 돌진과 다이아 갑옷을 함께 시험합니다. 수와 전용 인챈트는 생략할 수 있습니다. |
| `/guard raid` 또는 `/guard raid 2 4` | 역할을 바꿉니다. 내가 늑대의 주인이고 봇 플레이어가 나를 공격하러 옵니다. 습격자 1~3명, 내 늑대 1~4마리이며 생략하면 한 명과 세 마리입니다. |
| `/guard neutral`, `/guard owner` | 중립 늑대 또는 주인이 직접 명령할 수 있는 늑대를 관찰합니다. |
| `/guard wild` | 기존 상태를 백업하고 집과 주변 동서남북 36칸 범위, 다른 주인의 경비 네 마리와 방문자 평판을 복원합니다. 집 안 보관함은 비우고 야외 보관함과 내용물은 유지합니다. |
| `/guard watch` | 집과 평판, 경비의 현 상태에서 관찰을 시작합니다. |
| `/guard arena`, `/guard stop` | 대련장으로 돌아가거나 현재 관찰을 마칩니다. |

**돌진 시험**은 GuardLab 1.11.0이 이번 대련에 생성한 경비에게만 적용됩니다. 상대를 볼 수 있고 안전하게 디딜 땅이 있으면 좌우로 크게 꺾거나 짧게 속이면서 파고듭니다. 검의 사거리 안에서도 대각선으로 파고들다가 가까워지면 어깨 쪽으로 꺾습니다. 붙은 뒤에는 플레이어가 돌아보는 방향에 맞춰 등 뒤 0.5칸을 계속 노립니다. 서로 미는 힘과 넉백 때문에 그 위치를 항상 유지할 수는 없습니다. 물이나 위험한 발판에서는 기존 판단에 맡깁니다. 몸이 드러난 채 검 사거리로 진입할 수 있어 조준이 빠른 상대에게는 취약합니다. 기본 전술과 비교하려면 같은 수와 갑옷을 골라 `/guard 1`과 `/guard rush 1`을 번갈아 실행하세요.

일반 대련은 시작할 때 경기장을 다시 만들고 생존 모드, 체력과 허기를 준비합니다. 소지품은 초기화하지 않습니다. 아이템 소모와 장비의 내구도 변화는 남습니다. 제한 시간은 없고 대련장 바닥 아래로 떨어진 경비는 링아웃 처리됩니다. 집에서의 경고와 적대 판정은 TrailFang이 맡습니다.

**습격 막기**는 `/guard raid`로 시작합니다. 갑옷 입은 늑대가 곁에 서고, 3~9초 뒤 16칸 넘게 떨어진 곳에 `Raider`가 접속해 나를 노리고 달려옵니다. 접속과 사망 알림은 다른 플레이어와 똑같습니다. 늑대에게 맡기고 지켜봐도 되고, 직접 싸우거나 늑대를 앉혀 자리를 지키게 해도 됩니다. 습격자가 모두 쓰러지면 끝나고, 내가 쓰러지면 패배입니다. 끝나면 내가 맞은 횟수, 늑대의 물기와 습격자의 방식이 채팅에 나옵니다.

습격자는 철 검, 철 도끼와 철 갑옷을 든 서버 플레이어입니다. 걷기, 달리기, 점프와 밀려남은 바닐라 그대로이고 사거리는 3칸입니다. 시야는 좌우 50도쯤이며, 고개를 돌리는 속도와 뒤에서 물렸을 때 알아채는 시간은 실제 대련 기록에서 가져왔습니다. 방식은 매번 셋 가운데 하나입니다. 늑대를 무시하고 주인만 노리거나, 다가온 늑대부터 떼어 내거나, 한 번 때리고 물러났다가 다시 옵니다. 방패를 들고 버티면 도끼로 바꿔 듭니다. 벽은 돌아서 오고 한 칸은 뛰어오르지만, 블록을 부수거나 놓지 않고 활도 쏘지 않습니다. 완전히 막힌 곳에 있으면 앞에서 기다립니다.

서버 창에서는 `list`, `save-all flush`, `op 닉네임`, `deop 닉네임`도 사용할 수 있습니다. 기본 OP는 없습니다. `guard test`는 대련장을 다시 만들고 네 마리의 경비 등록을 확인하므로 빈 시험 서버에서만 실행하세요.

**학습 돌진**은 `/guard learn`으로 시작한 대련에서만 사용합니다. 적에게 접근하는 각도, 좌우 이동과 연속 피격 대응을 훈련했습니다. 무리는 앞선 동료와 상대의 방향을 함께 봅니다. 같은 주인과 같은 상대를 둔 늑대만 고려하며 각자 물기 대기 시간과 밀려난 상태를 유지합니다. 한 마리만 남으면 단독 대응을 사용할 수 있습니다.

장비 없는 성체의 기본 지상 이동은 바닐라와 같습니다. 잔잔한 물에서는 초당 약 2칸을 헤엄칩니다. 같은 마릿수와 장비로 비교하세요. 질주와 물갈퀴, 주인 따라잡기는 실제 속도에 영향을 줍니다.

`/guard learn 4`에서는 한 마리가 얕은 홈에서 빠져나올 때 다리 입구와 착지 공간을 관찰해 보세요. 동료와 거리를 좁히고, 상대가 등을 보이면 다시 물 기회를 노립니다. `/guard 4`와 야생집은 이 실험에 참여하지 않습니다.

연습하려면 `/guard rush 2`와 `/guard learn 2`를 번갈아 써 보세요. 두 명령 모두 플레이어 인벤토리를 유지합니다. 배포한 선택표는 고정되어 있습니다. 훈련용 상대와 탐색 코드는 이 대련 서버에 올라가지 않으며 플레이어 기록을 훈련 서버로 보내지 않습니다. [평가 조건과 한계](https://github.com/tungsten-wolf/mc_trailfang/blob/v3.50.0/tests/results/3.50.0/README.md)를 참고하세요.

## 설치와 접속 설정

- 기본값은 계정 인증 켜짐, 한 명, 이 PC 전용입니다. 화이트리스트, RCON, 쿼리와 관리 서버는 꺼져 있습니다. 관측실도 `127.0.0.1`에서만 열리며 서버 명령을 받지 않습니다.
- [PaperMC 공식 배포 서비스](https://docs.papermc.io/misc/downloads-service/)에서 [26.4 빌드 64](https://fill.papermc.io/v3/projects/paper/versions/26.4/builds/64)를 받아 검증합니다. 서버 본체와 Mojang 파일은 ZIP에 들어 있지 않습니다. 이미 받은 Paper 파일이 있어도 첫 구동에 추가 다운로드가 필요할 수 있습니다.
- Paper SHA-256은 `0836f9303b8a4e5b251c6029965f81447105d6123247a9e53ed9c212a47a6bea`입니다. TrailFang과 GuardLab도 실행 전마다 설치본의 해시를 확인합니다.
- `--home`은 새로 만들 전용 폴더입니다. 이후에도 같은 경로를 지정하세요. 이미 있는 폴더에는 설치하지 않습니다. `--port`, `--paper`, `--offline`은 처음 설치할 때만 지정합니다. 관측실 포트는 실행 때 바꿀 수 있습니다.

```text
python duel.py setup --home practice-two --port 25566 --paper paper-26.4-64.jar
python duel.py check --home practice-two
python duel.py start --home practice-two --viewer-port 18766
python duel.py stop --home practice-two
```

계정 인증이 불가능할 때만 빈 경로에 `python duel.py setup --home private-test --offline`으로 설치하고 `python duel.py start --home private-test`로 실행합니다. **이 모드에서는 같은 PC의 다른 프로그램도 임의의 닉네임으로 접속할 수 있습니다.** 공유 PC나 포트 전달 환경에서는 사용하지 마세요.

## TrailFang 버전 바꾸기

`update`는 이 폴더에 들어 있는 GuardLab이 서버의 것과 다르면 함께 바꿉니다. 이전 파일은 `runtime/backups/GuardLab-해시.jar`에 남습니다.

서버를 끈 뒤 `update.cmd`를 실행하면 저장소의 최신 TrailFang을 받아 바꿉니다. `rollback.cmd`는 바로 전 버전으로 되돌립니다. 월드와 대련 기록은 그대로입니다. 3.50.0 ZIP에는 이 명령이 없으므로 저장소의 `tools/duel`에서 실행하고, 다른 곳에 설치한 서버는 `--home`으로 폴더를 알려 주세요.

```text
python duel.py update                                 저장소의 최신 버전
python duel.py update 3.56.0                          버전 지정
python duel.py update C:\받은파일\TrailFang-3.57.0.jar   내려받아 둔 파일
python duel.py rollback
```

- 받은 파일의 SHA-256과 파일 안의 버전을 확인한 뒤에 바꿉니다. 맞지 않거나 도중에 실패하면 원래 파일을 그대로 둡니다.
- 서버가 켜져 있거나 `plugins`에 TrailFang이 두 개 있으면 바꾸지 않습니다.
- 이전 JAR과 그때의 `plugins/TrailFang` 폴더(설정, 늑대 목록, 평판)는 `runtime/backups/버전`에 남습니다. `rollback`은 JAR만 되돌리고 지금 설정과 기록은 건드리지 않습니다. 예전 설정이 필요하면 이 폴더에서 직접 옮기세요.
- 백업은 자동으로 지우지 않습니다.

## 대련 분석

`watch.cmd`는 최근 회차의 실시간 요약을, `analyze.cmd`는 직격, 물기, 연속 피격과 마지막 교전의 상세 정보를 보여 줍니다. 웹 관측실에서 늑대를 고르고 재생 위치를 옮기면 해당 틱의 조준선, 지형과 늑대 히트박스를 볼 수 있습니다. 분석 링크는 관측실이 실행 중일 때 열립니다.

패배한 틱에 플레이어가 받은 마지막 피해가 기록됐으면 낙하와 늑대별 물기를 구분해 표시합니다. 종료 시점에 같은 틱의 피해 기록이 없으면 원인을 추측하지 않습니다.

돌진 기록에는 다음 값도 나옵니다.

- 초반 좌우 폭은 시작할 때 두 몸을 이은 선에 수직으로 잰 늑대 위치의 최댓값과 최솟값 차이입니다. 선택한 구간에서 첫 접촉 전까지 최대 45틱을 사용합니다. 상대를 따라 옆으로 이동한 거리도 포함합니다.
- 후방 목표 근처는 물 수 있는 거리와 시야를 갖추고 등 뒤 0.5칸 목표에서 수평 오차가 0.46칸 이내였던 틱 수입니다.
- 조준선 교차는 기록된 시선이 늑대의 히트박스를 통과한 틱 수와 관측한 틱 수입니다. 블록 가림과 실제 타격 시점은 별도로 확인해야 합니다.
- 다섯 틱이 연속 관측되면 같은 시선으로 현재와 3틱 전, 4틱 전의 늑대 몸을 각각 대조합니다. 전체 비교와 실제 직격이 기록된 시점을 따로 표시합니다. 이 값은 화면 지연을 재거나 적중 여부를 판정하는 데 쓸 수 없습니다. 분석 구간 밖의 행이나 빠진 틱을 건너뛰어 연결하지 않습니다.

```text
python watch.py --once
python pressure.py --detail --tail 12
python pressure.py --round 1 --from-tick 10 --to-tick 180 --detail --json
python combos.py --round 1 --detail
python knockback.py --round 1
python jumps.py
```

- `--round 1`은 파일 이름순 첫 경기입니다. `pressure.py`는 13자리 기록 번호도 받습니다. `--folder`로 다른 기록 폴더를 읽습니다. `--viewer-port`로 상세 링크의 포트를 맞춥니다. `jumps.py`는 CSV 경로 하나를 받으며 생략하면 기본 경로의 최신 회차를 읽습니다.
- 피해량이 양수인 직격과 휩쓸기, 물기와 가시를 따로 셉니다. **최장 연속 직격**은 같은 늑대의 반격이 없고 직전 직격과 28틱 이하인 구간입니다. **물기로 끊지 못한 직격**은 시간 간격과 관계없이 다음 물기까지 셉니다.
- 조준선은 피해 직전 틱의 시선과 몸통 상자가 교차하는지 추정합니다. 눈높이와 사거리는 자세와 손에 든 무기 기준입니다. 블록 가림과 클라이언트 지연을 완전히 재현할 수 없습니다. 실제 공격 성공은 피해 기록으로 확인합니다.
- 거리 변화는 피해 6틱 전과 직전의 중심 거리 차이입니다. 양쪽이 움직인 순서를 바꿔 두 번 계산해 평균합니다. 양수는 좁힘, 음수는 벌림입니다. 표본이 끊기면 추정하지 않습니다.
- `python viewer.py --folder 기록폴더 --port 18766`은 Paper 없이 기존 기록을 재생합니다. `python replay.py 경기.csv 보기.html`은 독립 재생 파일을 생성합니다. 같은 이름의 `.terrain`을 CSV와 함께 보관하세요. HTML에도 이동과 지형 정보가 포함됩니다.

- `/guard raid`의 습격자는 CSV에 `raider` 행(`R1`~`R3`)으로 남습니다. 관측실은 지도와 1인칭 시점에 보라색으로 그리고, 위쪽의 타격과 물림은 습격자에게 준 피해를 셉니다. `pressure.py`와 `combos.py`는 경비 대련용이라 습격자의 피해를 세지 않습니다.
- 일반 대련에서 한 틱에 두 마리 이상 관측되면 `pressure.py`가 무리의 움직임을 함께 요약합니다. 플레이어의 앞과 뒤에서 동시에 물기 거리까지 붙은 시간, 플레이어와 4칸 미만인 두 마리가 서로 1.05칸 미만으로 모인 시간을 셉니다. 여러 쌍이 모여도 한 틱으로 셉니다. 플레이어만 닿는 늑대가 있을 때 다른 늑대가 물기 거리까지 왔는지도 구분합니다. 접촉은 거리와 시야로 추정하며 실제 물기는 피해 기록으로 셉니다. 한 마리만 남은 구간은 무리 통계에서 빠집니다.
- GuardLab 1.11.0부터 `coatWet`과 `shaking`으로 젖은 상태와 실제 털기 동작을 구분합니다. `pressure.py`는 전투 중 털기 표본에서 측정한 수평 이동과 정지 구간을 보여 줍니다. 넉백도 몸의 이동으로 잡힙니다. 예전 기록이나 관찰할 수 없는 항목은 미확인으로 남습니다.

## 지형 연구와 재현

```text
python ground_study.py runtime/plugins/GuardLab study.csv
python ground_report.py study.csv --compact summary.csv.gz
python ground_poses.py runtime/plugins/GuardLab study.csv poses.txt
python mesh_probe.py
python mesh_probe.py 경기.csv --tick 10 --wolf RED --goal -1 0.5 --out mesh.json
python check_kit.py
```

`ground_study.py`는 일반 대련 시작점이 확인된 경기의 측면 이동 공간과 점프 전후를 추출합니다. `mesh_probe.py`는 마른 대련장 바닥에서 같은 높이의 충돌면을 합쳐 경로를 찾는 실험입니다. 기록된 위치 가까이에서 목적지 X, Z를 골라야 합니다. 실제 늑대의 목적지를 바꾸지 않습니다. `mesh_shapes.py`는 격리 검사 `--shapes`의 `paper.log` 또는 추출한 도형 자료를 읽습니다.

`check_kit.py`는 내려받기나 약관 동의 없이 합성 기록, 접속 제한, 설치 파일, 피해 집계와 충돌면을 검사합니다. GuardLab 소스는 `guardlab/`에 있습니다. [전체 저장소](https://github.com/tungsten-wolf/mc_trailfang/tree/v3.50.0)에서 컴파일 의존성을 받은 후 `python tools/duel/compile_lab.py`로 재빌드합니다. 습격자의 행동은 실제 Paper에서 `tests/paper/raid/run.sh`로 확인합니다. 배포용 묶음은 저장소 루트에서 `python scripts/package_duel.py TrailFang-3.50.0-duel.zip`으로 생성합니다.

## 데이터 보관

월드, 콘솔 기록, 계정 정보와 자동 백업은 전용 서버 폴더에만 생성됩니다. 게임 기록은 기본적으로 `runtime/plugins/GuardLab/`에 있습니다. 백업과 대련 파일은 자동으로 업로드하거나 삭제하지 않습니다. 오래 사용하면 디스크 여유 공간을 확인하세요. 서버를 바꾸기 전에 종료하고 전용 폴더 전체를 따로 보관하세요. 공개 배포 묶음은 지정된 코드, 템플릿, 시험용 지형과 두 플러그인만 수집합니다.
