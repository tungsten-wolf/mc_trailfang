# 3.95.0 비교 기록

[변경 내역](../../../docs/RELEASE-3.95.0.md)의 수치를 만든 판별 기록입니다.

- `guards.csv`: 이길 수 없는 상대와 경비. 한 행이 한 판(2400틱, `rebirth-best`는 장면의 기본 길이)입니다. `quick`과 `slow`는 상대의 반응 속도입니다. `extra`는 장면마다 다르며 `work`에서는 상대가 캔 광석입니다. `3.95.0-siege-before`는 `Siege`와 `Handoff`를 고치기 전의 3.95.0으로, 다른 장면이 나빠지지 않았는지 보는 대조입니다. 이 대조의 짝은 고치는 도중의 `3.95.0`이고, 네 마리 `work`만 완성된 코드로 다시 쟀습니다.
- `raids.csv`: 야성 무리의 복수. 한 행이 한 판입니다. `compare/`는 방법을 고를 때의 시험판, `final`은 배포본과 같은 코드입니다. `chased`는 상대가 늑대를 쫓은 틱, `hurried`는 소리를 듣고 달려온 틱입니다. `ROUTINE`은 7000틱입니다.
- `hiding.csv`: 숨기와 화해. `dead`는 네 마리 중 죽은 수, `back_at`은 자리로 돌아온 틱(-1은 돌아오지 않음)입니다.

`final`과 3.95.0 기록은 3.92.2를 합치기 직전의 JAR로 쟀습니다. 그 뒤에는 늑대 갑옷에 친수성이 붙지 않는 한 줄만 바뀌었습니다.

다시 재려면 다음과 같이 실행합니다. 서버 준비는 [격리 Paper 검사](../../paper/README.md)를 보세요. Paper 서버를 여러 개 함께 띄울 때는 5초씩 띄워 시작하세요.

```
JAVA_TOOL_OPTIONS=-Dlength=2400 python -B tests/paper/duel/concert.py <paper> <jar> <out> --mortal best --kinds work
JAVA_TOOL_OPTIONS="-Dscenes=ROUTINE,ROUTINE,ROUTINE,ROUTINE -Dlast=7000 -Drate=1000 -Dhide=true -Dchunks=81" bash tests/paper/watch/run.sh <paper> <jar> feud.log FeudProbe
JAVA_TOOL_OPTIONS="-Dscenes=NETHER,NETHER,NETHER,NETHER -Dlast=520 -Dseed=1" bash tests/paper/watch/run.sh <paper> <jar> hide.log HideProbe
```

`-Dchunks=81`은 네 무리가 서버 전체의 청크 한도(기본 25개)를 나눠 쓰지 않게 하려는 것입니다. 그래서 마지막의 `chunks` 줄은 `FAIL`로 나옵니다. 기본 한도로 돌린 나머지 장면에서는 25개를 넘지 않았습니다.
