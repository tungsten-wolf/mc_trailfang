# 야생 대련장 만들기

대련장으로 쓰는 땅 `tools/duel/guardlab/nature.dat.gz`를 야생 월드에서 잘라 냅니다. 한 번 구동한 Paper 폴더가 필요합니다. 임시 폴더에서 `/guard wild`와 같은 시드(808182)의 월드를 만들고, 자른 뒤 스스로 종료합니다.

```text
bash tests/paper/nature/run.sh PAPER_DIR nature.dat.gz
```

- 자르는 곳은 x 99~159, z -81~-21, y 51~84입니다. 서쪽에 강, 북서쪽에 숲 언덕, 가운데와 동쪽에 풀밭, 작은 연못이 있습니다.
- 블록만 옮기고 생물은 옮기지 않습니다. 맨 아래는 기반암으로 막고, 작은 연못 밑의 물길은 돌로 메우며, 벌집은 뺍니다. 잘린 나무의 잎이 시들지 않게 고정합니다. 나무와 풀의 모양은 만들 때마다 조금 다를 수 있으므로 저장소의 파일을 기준으로 삼습니다.
- 다른 땅으로 바꾸면 파일 첫 줄의 좌표와 크기가 `GuardLabNature`의 상수와 맞아야 합니다. `python tools/duel/compile_lab.py`로 다시 묶고 `tests/paper/raid/run.sh`로 확인하세요.
