# 털과 울음소리 확인

솔과 소리 블록 우클릭을 실제 Paper에서 확인합니다. 임시 폴더에 서버를 만들고 끝나면 지웁니다. 실제 서버에는 넣지 마세요. Java 25가 필요합니다.

```bash
tests/paper/looks/run.sh PAPER_DIR releases/TrailFang-3.47.0.jar looks.log
```

가짜 플레이어가 받은 소리 패킷으로 새 울음소리가 한 번만 나는지, 그동안 다른 늑대가 조용한지 봅니다. 길게 누르기, 새끼, 남의 늑대, 설정 끄기와 `voice-mode: quiet` 도 확인합니다.
