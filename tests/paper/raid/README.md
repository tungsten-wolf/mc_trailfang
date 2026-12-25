# 습격 막기 확인

`/guard raid`를 실제 Paper에서 처음부터 끝까지 돌려 봅니다. 한 번 구동한 Paper 폴더가 필요합니다. 임시 폴더에 `practice` 평지 월드를 만들고 `127.0.0.1`, 최대 한 명으로 실행한 뒤 스스로 종료합니다.

```text
python tools/duel/compile_lab.py
bash tests/paper/raid/run.sh PAPER_DIR releases/TrailFang-3.61.0.jar build/GuardLab-1.13.0.jar raid.log
JAVA_OPTS="-Drate=400 -Dtimes=10 -Drounds=1:3:stand" KEEP=기록폴더 bash tests/paper/raid/run.sh …
```

- `rounds`는 `습격자:늑대:주인의 행동`입니다. 주인은 가만히 있거나(`stand`), 가까운 습격자를 때리거나(`fight`), 문 하나 있는 벽 안에 있거나(`wall`), 막힌 벽 안에 있거나(`box`), 도중에 끝내거나(`stop`), 접속을 끊습니다(`quit`). 끝에 `:diamond`를 붙이면 다이아 습격자입니다(`2:4:fight:diamond`).
- `-Darena=flat`은 예전 평지 대련장에서 돌립니다. 생략하면 야생 대련장입니다.
- `rate`는 초당 틱 수, `times`는 반복 횟수입니다. `KEEP`은 관측실에서 볼 기록을 남기고, `OVERLAY`는 서버 폴더에 더할 파일(데이터팩 등)이 든 폴더입니다.
- 습격자가 멀리서 접속 알림과 함께 나타나는지, 사람보다 빠르지 않은지, 끝난 뒤 습격자와 늑대, 저장 파일, `/tf wolves` 목록에 아무것도 남지 않는지 봅니다. 마지막에는 땅을 파고 상자와 용암을 놓은 뒤 다른 대련(`/guard 2`, `owner`, `neutral`, `diamond 4`)과 `/guard arena`를 차례로 실행해, 땅이 모두 되돌아오고 늑대가 땅 위에 서는지 봅니다. 하나라도 틀리면 `PROBE FAIL`과 종료 코드 1입니다.

주인도 네트워크 없이 만든 서버 플레이어(`Fake`)라 밀려나지 않습니다. 이기고 지는 횟수로 전술을 평가하지 마세요. 실제 클라이언트에서 보이는 모습은 확인하지 않습니다.
