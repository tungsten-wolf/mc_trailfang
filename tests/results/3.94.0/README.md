# 3.94.0 비교 기록

[변경 내역](../../../docs/RELEASE-3.94.0.md)의 수치를 만든 판별 기록입니다. 아래 명령으로 다시 집계합니다.

```
python -B tests/results/3.94.0/compare.py
```

- `water-*.csv.gz`: 늑대 1마리와 3마리의 물 장면 30가지를 8판씩, 버전마다 480판입니다. 세 버전을 같은 장면 코드로 새로 쟀습니다. 열의 뜻은 [3.92.0 기록](../3.92.0/README.md)과 같습니다. `escort`는 늑대가 주인 곁까지 헤엄쳐 온 뒤에 적이 오는 새 장면입니다. `raid`와 `chase`는 물가의 늑대가 싸움이 시작된 뒤에 헤엄쳐 갑니다. `chase`에는 뒤로 밀린 주인이 설 땅을 더해서 3.92.0 때의 수치와 바로 비교할 수 없습니다.
- `fins-3.94.0.csv.gz`: 늑대 갑옷만 입은 늑대(`Mail`)와 물갈퀴 III을 붙인 늑대(`Fins`)입니다. `set`은 측정한 차례입니다. 첫 번째(`M5`)는 버전 번호를 올리고 3.92.1과 합치기 전의 같은 물속 코드로 쟀습니다.

```
python -B tests/paper/duel/water.py <paper> <jar> <out> --size 8
python -B tests/paper/duel/water.py <paper> <jar> <out> --size 12 --wolves 2,3 --kinds escortMail,escortFins,chaseMail,chaseFins
```

8판 또는 16판의 차이는 우연으로도 두세 판씩 달라집니다. 상대는 정해진 규칙으로 움직이는 가짜 플레이어이고, 주인은 맞아도 달아나거나 반격하지 않습니다.

`combat-golden.txt`는 3.91.2의 파일로 되돌렸습니다. 3.92.0에서 늘어난 줄은 수영 속도 보정을 붙이고 떼는 기록뿐이었고, 이제 다시 3.91.2와 똑같이 재현됩니다.
