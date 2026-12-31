# TrailFang 3.96.1 · /wolves로 목록 열기

[설치용 JAR](../releases/TrailFang-3.96.1.jar) · [SHA-256](../releases/TrailFang-3.96.1.jar.sha256)

## 바뀐 점

- **`/wolves`만 입력해도 됩니다.** `/tf wolves`와 똑같이 목록과 **[부르기]** 버튼이 나옵니다. `/wolves detail`과 `/wolves call <번호|all|cancel>`도 됩니다.
- **`/tf wolves`는 그대로 씁니다.** 다른 플러그인이 이미 `/wolves`를 쓰는 서버에서는 `/tf wolves`나 `/trailfang:wolves`를 입력하세요.

설정과 저장 형식, 늑대의 행동은 바뀌지 않았습니다.

## 확인

- 전체 오프라인 검사 21종이 통과했습니다. `/wolves`의 목록과 자동 완성이 `/tf wolves`와 같은지 보는 검사를 더했습니다.
- 실제 Paper 26.4에서 `tests/paper/checks`의 `recall`을 통과했습니다. 운영자가 아닌 가짜 플레이어가 `/wolves`로 목록을 열고 `/wolves call`로 늑대를 불렀습니다.
- 실제 클라이언트로 입력해 보지는 않았습니다.
