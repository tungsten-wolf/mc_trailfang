# 히트박스 메쉬 비교

GuardLab 없이 실제 Paper에서 메쉬 길찾기를 켰을 때와 껐을 때를 비교합니다. 임시 폴더에 서버를 만들고 끝나면 지웁니다. 실제 서버에는 넣지 마세요. Java 25가 필요합니다.

```bash
tests/paper/mesh/run.sh PAPER_DIR releases/TrailFang-3.48.0.jar tests/paper/mesh/plan.txt out/on.log on
tests/paper/mesh/run.sh PAPER_DIR releases/TrailFang-3.48.0.jar tests/paper/mesh/plan.txt out/off.log off
```

계획 파일은 `plan.txt`(따라오기), `plan-edges.txt`(낭떠러지, 용암, 여러 마리), `plan-chase.txt`(플레이어 추격)입니다. 한 줄은 `지형 상황 늑대수 반복수 [첫 번호]` 이고, 번호가 같으면 지형도 같습니다.

- 지형은 `probe/MeshProbe.java` 의 `build` 에 있습니다.
- 상황: `follow` 는 25블록 떨어진 주인에게 가기, `chase` 는 등을 보인 플레이어 쫓기, `walk` 는 오가는 주인을 400틱 동안 따라다니기입니다.
- 결과: `ticks` 는 도착까지의 틱, `way` 는 걸은 거리(`walk` 에서는 주인과의 평균 거리), `still` 은 멈춰 있던 틱, `ports` 는 순간이동, `falls` 는 1.5블록 넘게 떨어져 있던 틱, `meshed` 는 메쉬로 움직인 틱입니다. `PLAN` 줄은 탐색 한 번의 비용입니다. `cold` 는 처음 보는 땅, `warm` 은 이미 만든 땅입니다.
- `PROBE_FLAGS=-Ddump` 를 붙이면 첫 늑대의 위치와 길을 틱마다 기록합니다.
