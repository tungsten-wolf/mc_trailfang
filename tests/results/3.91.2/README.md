# 3.91.2 비교 기록

[변경 내역](../../../docs/RELEASE-3.91.2.md)의 수치를 만든 판별 기록입니다. 아래 명령으로 다시 집계합니다.

```
python -B tests/results/3.91.2/compare.py
```

- `rims-*.csv.gz`, `climb-*.csv.gz`: 좁은 길과 비탈. 목표 88 TPS로 8회씩, 한 행이 늑대 한 마리입니다. 순간이동, 낙하 피해, 발판 이탈과 사망 없이 도착해야 성공으로 셉니다.
- `flood-*.csv.gz`: 주인과 경비 3마리가 물 양동이를 든 상대를 막는 싸움. 목표 100 TPS로 장면 9개를 8회씩 두 묶음(시작 번호 100, 200) 돌렸습니다. 이름에 `DRY`가 있는 장면에서는 물을 쓰지 않습니다.

`flood`의 시작 번호 100 묶음은 고칠 방법을 고를 때 쓴 판입니다. 200 묶음은 그 뒤에 새로 돌렸습니다. 최종 배포 JAR로 두 묶음을 모두 다시 쟀습니다. 같은 판에 나온 늑대들은 서로 밀치므로 독립된 시행이 아닙니다.

새로 재려면 다음과 같이 실행합니다. 서버 준비는 [격리 Paper 검사](../../paper/README.md)를 보세요.

```
python -B tests/paper/checks/run.py <paper> <jar> <out> rims climb --count 8 --rate 88
python -B tests/paper/field/run.py <paper> <jar> <out> <장면,...> --repeat 8 --rate 100 --offset 200 --cycles 1 --trace
```

경비 6마리에게도 같은 규칙을 적용한 시험판에서는 물이 있는 56판에서 주인 사망이 4판으로 같고 늑대 사망만 72마리에서 145마리로 늘어, 네 마리 이하로 제한했습니다. 이 시험판의 기록은 싣지 않았습니다.
