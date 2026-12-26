# 갑옷 설정 확인

`equipment` 의 세 설정을 실제 Paper에서 켜고 끄며 확인합니다. 임시 폴더에 서버를 만들고 끝나면 지웁니다. 실제 서버에는 넣지 마세요. Java 25가 필요합니다.

```bash
tests/paper/armor-switches/run.sh PAPER_DIR releases/TrailFang-3.71.0.jar out/
```

- 1~2단계: 전용 인챈트가 붙은 갑옷을 상자와 늑대에 저장하고, `custom-enchantments-enabled: false` 로 재시작한 뒤에도 남아 있는지 봅니다.
- 3단계: 설정을 하나씩 끄고 켜며 방어력, 받는 피해, 내구도, 제작법, 마법부여대, 모루와 우클릭 장착을 확인합니다. 마법부여대는 실제 블록과 책장을 놓고 씨앗을 바꿔 가며 버튼을 눌러, 보인 것과 받은 것이 같은지 봅니다.
