# 외길 추격 측정

GuardLab 없이 실제 Paper에서 늑대의 추격을 재는 도구입니다. 임시 폴더에 서버를 만들고 끝나면 지웁니다. 실제 서버에는 넣지 마세요. Java 25가 필요합니다.

```bash
tests/paper/pursuit/run.sh PAPER_DIR releases/TrailFang-3.44.4.jar tests/paper/pursuit/chase.txt out/chase.log
```

계획 파일의 한 줄은 `지형 상황 늑대수 반복수` 입니다.

- 지형: `mouth` 는 다리 입구, `mouthhall` 은 복도 입구, `rod` 와 `lectern` 은 유리 외길 위의 엔드 막대와 독서대입니다. 뒤에 `hole`, `lava`, `roof` 를 붙이면 너머를 막습니다. `bridge`, `hall`, `causeway`, `open` 도 있습니다.
- 상황: `hold` 는 입구를 지키기, `walkout` 은 지키다 걸어 나오기, `leave` 는 지키다 달아나기, `kite` 와 `kitesprint` 는 달아나다 돌아서서 때리기, `away` 는 등을 보이고 서 있기, `watch` 는 계속 겨누기, `back` 은 60틱에 돌아서기입니다.
- 결과의 `bites` 는 문 횟수, `hits` 는 맞은 횟수, `falls` 는 떨어진 늑대 수, `first` 는 처음 문 틱입니다.
