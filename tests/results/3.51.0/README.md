# TrailFang 3.51.0 방어 측정

실제 Paper 26.4 빌드 64의 임시 월드에서 같은 JAR의 `movement.combat-speed-bonus`만 0과 0.08로 바꾸어 장면마다 5판씩 실행했습니다. 모의 상대는 물리면 14틱 동안 그 늑대를 상대하고, 넉백은 받지 않습니다. 실제 플레이어와의 승률이 아닙니다.

| 장면 (5판) | 주인이 먼저 맞은 판 | 주인이 맞은 평균 횟수 | 첫 물기(틱, 중앙값) |
| --- | ---: | ---: | ---: |
| 걸어서 접근, 1마리 | 5 → 0 | 9.6 → 9.0 | 84 → 67 |
| 걸어서 접근, 3마리 | 2 → 0 | 7.2 → 6.4 | 71 → 69 |
| 달려서 접근, 1마리 | 5 → 5 | 10.0 → 10.0 | 70 → 59 |
| 달려서 접근, 3마리 | 5 → 5 | 9.0 → 6.6 | 68 → 63 |
| 달아나는 주인을 추격, 1마리 | 5 → 5 | 19.0 → 18.0 | 208 → 203 |
| 달아나는 주인을 추격, 3마리 | 5 → 5 | 18.6 → 17.2 | 208 → 202 |

| 경비 (5판) | 늑대가 맞은 평균 횟수 | 상대가 사라진 뒤 다시 앉기까지(평균 틱) |
| --- | ---: | ---: |
| 1마리 | 3.0 → 3.0 | 48 → 57 |
| 3마리 | 6.8 → 6.2 | 74 → 79 |

왼쪽이 1.0, 오른쪽이 1.08입니다. 접근 장면에서 늑대는 주인 뒤쪽 10칸에서 출발하고 상대는 앞쪽 18칸에서 옵니다. 경비 장면에서 한 마리는 두 배율 모두 상대를 물지 않고 거리를 두었습니다. 추격 장면의 첫 물기는 주인이 멈춘 뒤에 나왔습니다.

[1.00](defense-1.00.csv) · [1.08](defense-1.08.csv) · [장면 코드](../../paper/duel/DefenseChecks.java)

```text
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.51.0.jar OUT --defense --repeat 5 --bonus 0
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.51.0.jar OUT2 --defense --repeat 5 --bonus 0.08
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.51.0.jar OUT3 --fins --repeat 2
```
