# 갑옷 설정 확인

`equipment` 의 세 설정을 실제 Paper에서 켜고 끄며 확인합니다. 임시 폴더에 서버를 만들고 끝나면 지웁니다. 실제 서버에는 넣지 마세요. Java 25가 필요합니다.

한 번 구동하고 EULA에 동의한 시험용 Paper 26.4 폴더와 새 출력 경로를 지정합니다. Windows에서도 아래 Python 명령으로 세 단계를 순서대로 실행합니다. 출력에는 `stage1.log`부터 `stage3.log`까지의 관찰 기록과 검사한 JAR의 `jar.sha256`이 남습니다.

```text
python -B tests/paper/armor-switches/checks.py PAPER_DIR releases/TrailFang-3.90.0.jar armor90
```

Python 실행기는 1단계 1건, 2단계 7건, 3단계 73건으로 총 81건을 확인합니다. 재료별 친화도와 거북 인갑 갑옷이 들어간 버전을 사용하세요.

Bash 환경에서는 `bash tests/paper/armor-switches/run.sh PAPER_DIR releases/TrailFang-3.90.0.jar out/`으로도 실행할 수 있습니다.

- 1~2단계: 전용 인챈트가 붙은 갑옷을 상자와 늑대에 저장하고, `custom-enchantments-enabled: false` 로 재시작한 뒤에도 남아 있는지 봅니다.
- 3단계: 아이템 설명에 색이 나오지 않는지, 예전 갑옷의 색 줄이 사라지는지 봅니다. 설정을 하나씩 끄고 켜며 방어력, 받는 피해, 내구도, 제작법, 마법부여대, 모루와 우클릭 장착을 확인합니다. 마법부여대는 실제 블록과 책장을 놓고 씨앗을 바꿔 가며 버튼을 눌러, 보인 것과 받은 것이 같은지, 재질의 친화도에 따라 개수가 달라지는지, 갑옷과 청금석을 어느 순서로 놓아도 버튼이 다시 보내지는지 봅니다.
