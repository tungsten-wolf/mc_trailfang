# 격리 Paper 검사

TrailFang 자체의 빌드와 오프라인 검사는 저장소 루트에서 `python scripts/test.py`로 실행합니다. 처음에는 [빌드 안내](../../README.md#빌드)를 따라 의존성을 준비하세요. 이 폴더는 실제 Paper의 충돌과 경로, 피해 이벤트를 보는 별도 실험입니다.

## 준비

- Java 25의 `java`, `javac`와 Python 3을 사용했습니다. 비교한 서버는 Paper 26.4 빌드 64입니다.
- 이미 이용 약관을 확인하고 한 번 구동한 로컬 Paper 폴더를 지정합니다. `server.jar`, `eula.txt`, `versions/`, `libraries/`, `cache/`가 있어야 합니다.
- 모의 플레이어 대련은 별도 실험용 플러그인 `plugins/GuardLab.jar` 1.9.8에 의존합니다. 이 저장소는 그 플러그인과 개인 서버 데이터를 배포하지 않습니다. `--shapes`와 오프라인 검사는 GuardLab 없이도 실행할 수 있습니다.
- 실행기는 비어 있는 임시 월드에 필요한 실행 파일만 복사합니다. 게임과 관리 포트를 외부에 열지 않으며, 로컬 주소와 임의 포트, 화이트리스트로 실행합니다. 기존 월드와 플레이어 데이터는 사용하지 않습니다. 결과 경로는 실행마다 새 폴더로 지정하세요. 검사 플러그인을 실제 서버에 넣으면 안 됩니다. 검사를 끝낼 때 서버를 종료합니다.

## 실행

아래의 `PAPER_DIR`을 Paper 폴더 경로로 바꿉니다. 원본과 비교할 때는 JAR 버전과 결과 폴더 이름을 함께 바꿉니다.

```text
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.2.jar out/bridge --rate 20 --repeat 3
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.2.jar out/rim --rate 20 --repeat 3 --rim
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.2.jar out/bolts --rate 20 --repeat 3 --bolts
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.2.jar out/rails --rate 20 --repeat 3 --rails
python tests/paper/lanes.py PAPER_DIR releases/TrailFang-3.44.2.jar out/shapes --shapes
python tests/paper/report.py
```

`report.py`는 저장소에 포함한 [측정값](../results/3.44.2)을 요약합니다. 한 파일을 보려면 명령 뒤에 `out/bridge/results.csv`와 같이 경로를 넣습니다.

## 무엇을 측정했나

`LaneBench`는 서버 내부의 모의 플레이어를 사용합니다. 플레이어 체력은 256으로 두고 가장 가까운 보이는 늑대의 몸을 향하게 합니다. 검은 눈에서 상대 충돌 상자까지의 거리가 실제 상호작용 범위에 들어오면 13틱 간격으로 사용합니다. 투사체는 쇠뇌를 들고 42틱 간격으로 화살을 발사합니다. 실제 비행과 피해 이벤트를 사용하고 장전 입력과 네트워크 지연은 재현하지 않습니다. 늑대의 속도나 물기 성공 여부를 시험 코드로 지정하지 않습니다.

| 모드 | 한 묶음의 구성 |
|---|---|
| 기본 | 3마리와 철검. 입구에서 1.5, 2, 2.25, 2.5, 2.75, 5.5, 9.5칸 안쪽에 서기. 100틱 후 돌아서기 3종 중 하나는 다이아 장비. 늑대 쪽으로 나오기와 평지까지 12장면 |
| `--rim` | 4마리와 네더라이트 검. 계단, 유리, 나뭇잎과 꿀 블록을 놓고 다리 안쪽 4곳에서 버티기, 등 돌리기, 유리 끝까지 걸어 나오기 |
| `--bolts` | 온전한 다리에서 4마리로 3장면, 퇴비통이 4개 이어진 다리에서 2마리로 1장면. 늑대 수가 다르므로 같은 장면끼리 버전을 비교 |
| `--rails` | 4마리. 유리 외길 위 연속 엔드 막대 4장면과 평지의 단일 막대 1장면. 플레이어는 공격하지 않음 |
| `--shapes` | 플레이어 없이 블록 16종과 접근 14종을 조합한 224장면. 기본 20 TPS로 한 번 실행 |

`wolfHitsReceived`와 `playerHitsReceived`는 실제로 피해가 들어간 횟수입니다. 휩쓸기로 두 마리가 맞으면 통계에는 두 번으로 잡히며 무리의 경고에는 한 틱에 한 번만 반영됩니다. `firstAfterMove`는 상대의 이동 변경부터 첫 물기 피해까지 걸린 틱이며 `-1`은 관찰 시간 안에 없었다는 뜻입니다. `exposedTicks`는 검 실험에서 사거리에 노출된 틱 수이고, 화살 실험에서는 발사 가능 시점 이후 표적이 보인 틱 수입니다. `falls`는 한 장면에서 Y가 78 아래로 떨어진 늑대의 수입니다. 강제 패배나 실제 사망 횟수를 뜻하지 않습니다.

`ShapeMotion`은 Paper가 주는 충돌 상자와 실제 보행을 기록합니다. 직접 블록을 바꿨을 때는 일반 설치 이벤트가 발생하지 않으므로 천장 설치, 바닥 제거, 복원은 다른 틱에서 확인합니다. `roof`와 `hole`은 각각 막힌 천장이나 사라진 착지면을 승인한 적이 있는지를 나타냅니다. `goal=-1`은 도착하지 않은 경우입니다. 안전 검사를 통과해도 모든 이동 명령이 성공하는 것은 아닙니다.
