# 3.95.0 비교 기록

[변경 내역](../../../docs/RELEASE-3.95.0.md)의 수치를 만든 판별 기록입니다.

- `guards.csv`: 이길 수 없는 상대와 경비. 한 행이 한 판(2400틱)입니다. `quick`과 `slow`는 상대의 반응 속도입니다. `extra`는 장면마다 다르며 `work`에서는 상대가 캔 광석입니다. `dev-before`와 `dev-after`는 `Siege`와 `Handoff`를 고치기 전과 후의 개발판으로, 다른 장면이 나빠지지 않았는지 보는 대조입니다.
- `raids.csv`: 야성 무리의 복수. 한 행이 한 판입니다. `compare/`는 방법을 고를 때의 시험판, `before-merge`는 3.94.0을 합치기 전의 같은 코드, `3.95.0`은 배포본입니다. `chased`는 상대가 늑대를 쫓은 틱, `hurried`는 소리를 듣고 달려온 틱입니다. `ROUTINE`은 7000틱, 나머지는 6000틱 안팎입니다.
- `hiding.csv`: 숨기와 화해. `dead`는 네 마리 중 죽은 수, `back_at`은 자리로 돌아온 틱(-1은 돌아오지 않음)입니다. `NETHER`는 520틱입니다.

견준 이전 판은 3.92.1입니다. 그 뒤 3.92.2는 갑옷에 붙는 마법만, 3.94.0은 물속 싸움만 바꿨으므로 여기의 마른 땅 장면과는 겹치지 않습니다.

다시 재려면 다음과 같이 실행합니다. 서버 준비는 [격리 Paper 검사](../../paper/README.md)를 보세요. Paper 서버를 여러 개 함께 띄울 때는 5초씩 띄워 시작하세요.

```
JAVA_TOOL_OPTIONS=-Dlength=2400 python -B tests/paper/duel/concert.py <paper> <jar> <out> --mortal best --kinds work
JAVA_TOOL_OPTIONS="-Dscenes=ROUTINE,ROUTINE,ROUTINE,ROUTINE -Dlast=7000 -Drate=1000 -Dhide=true -Dchunks=81" bash tests/paper/watch/run.sh <paper> <jar> feud.log FeudProbe
JAVA_TOOL_OPTIONS="-Dscenes=NETHER,NETHER,NETHER,NETHER -Dlast=520 -Dseed=1" bash tests/paper/watch/run.sh <paper> <jar> hide.log HideProbe
```

`-Dchunks=81`은 네 무리가 서버 전체의 청크 한도(기본 25개)를 나눠 쓰지 않게 하려는 것입니다. 그래서 마지막의 `chunks` 줄은 `FAIL`로 나옵니다. 기본 한도로 돌린 나머지 장면에서는 25개를 넘지 않았습니다.
