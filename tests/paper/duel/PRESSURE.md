# 위험을 피한 뒤 다시 물 수 있는가

[기본 검사](README.md)와 같은 Paper 26.4 빌드 64, Java 25에서 실행합니다. 운영 서버는 실행기로 지정한 파일을 복사할 때만 읽습니다. 원본 월드, 개인 설정과 GuardLab을 가져오지 않습니다. [비교 결과](../../results/3.49.4/README.md)에서는 각 버전의 새 월드에 동일한 장면을 같은 순서로 만들었습니다.

```text
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/pressure --pressure --repeat 12
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/repeat --pressure --repeat 24 --scenes flat,rim,trail,skirmish,shooter,pour,splash,sluice,icepath,scatter,fan,twin,stack
python -B tests/paper/duel/run.py PAPER_DIR releases/TrailFang-3.49.4.jar out/active --pressure --repeat 1 --realtime --scenes piston4,detour,snare,sand,edge,trail,shooter,skirmish,stack,twin,cache,drift,rose,blockade,pour,timed,shelf,brittle,icepath,cracking,iceguard
```

3.49.3에서도 JAR 이름과 출력 폴더를 바꿔 실행합니다. 기본은 틱 가속이고 `--realtime`은 정상 속도입니다. `--trace`로 늑대의 위치와 이동 목표를 더 볼 수 있습니다. 공개 비교 파일을 검사할 때는 저장소 루트에서 `python -B tests/paper/duel/compare.py --release 3.49.4`를 실행합니다.

## 재현 조건

- [PressureChecks.java](PressureChecks.java)는 [DuelChecks.java](DuelChecks.java)의 모의 플레이어와 공격 판정을 사용합니다. `--pressure`는 경비 모드로 동작합니다. 전투 장면에서는 상대에게 적대하도록 설정하고 오프라인 주인의 앉기 목표를 빼서 전투 이동을 봅니다. 위더 장미와 경비 복귀 6종에는 실제 앉기 목표를 남겼습니다.
- 늑대는 성체이며 갑옷 없이 체력 400으로 시작합니다. 모의 상대는 매 틱 체력을 20으로 복구하고 폭발 장면에서만 400을 사용합니다. 피해 판정과 무적 시간은 유지합니다. 수레의 폭발은 엔티티에 피해를 주며, 반복 비교를 위해 폭발에 따른 블록 파괴는 막았습니다.
- 190틱에 상대가 등을 보이거나 물에서 나오고, 끊은 길을 잇거나 위험물을 걷습니다. 310틱까지 공격을 확인합니다. 위더 장미와 경비 복귀 장면은 다시 앉는지 봅니다. 틱 0에서 310까지의 이동과 피해를 세므로 사망 여부나 승률을 추정할 수 없습니다.
- 검을 쓰는 장면에서는 눈에서 3블록 이내의 첫 충돌을 검사하고 한 번 휘두르면 최소 13틱을 기다립니다. 추격자 위치는 스크립트로 고정하거나 갱신합니다. 실제 사람의 반응 속도나 밀림을 재현하지 않습니다.

## 장면 45종

| 장면 | 차이를 만드는 조건 |
|---|---|
| `piston`, `piston4`, `wide`, `idle`, `detour` | 한 마리와 네 마리, 외길과 넓은 길, 전원 없는 피스톤, 별도 우회로를 비교합니다. 작동할 때는 옆에서 30번 밀고 180틱에 멈춥니다. |
| `snare`, `plate`, `hall` | 네 문이 닫히는 감압판, 감압판 단독, 한쪽에만 문이 있는 통로입니다. |
| `sand`, `dune` | 현수막 위의 모래 지지대를 30틱에 치우는 경우와 사암 위의 모래를 비교합니다. |
| `neck`, `edge`, `cancel` | 외길 발판 두 개 또는 한 개를 끊고 복구합니다. 취소 장면에서는 같은 채굴 신호를 보낸 뒤 중단합니다. |
| `flat`, `rim`, `trail` | 매 틱 최대 0.28블록씩 1.94블록 거리까지 따라붙습니다. 평지, 뒤쪽 공간이 짧은 평지, 위치와 조준을 3틱 늦게 갱신하는 상대를 비교합니다. |
| `shore`, `skirmish`, `shooter` | 물속에서 앞뒤 또는 좌우로 오가는 검과 나뭇잎 근처의 쇠뇌 사수를 비교합니다. 사수는 6틱 전에 겨눈 곳으로 6발을 쏩니다. |
| `scatter`, `fan`, `twin` | 서로 다른 무리 배치에서 수레 한 대를 12틱 또는 9틱 뒤 폭발시키거나 두 대를 동시에 6틱 뒤 폭발시킵니다. |
| `stack`, `cache`, `drift` | 같은 위치에 수레 여섯 대를 놓고 38틱에 하나를 점화하거나 그대로 둡니다. 미점화 장면에서도 수레가 부딪혀 폭발할 수 있습니다. 단일 수레는 움직인 뒤 31틱에 세웁니다. |
| `rose`, `brush`, `thorn` | 앉은 자리 한가운데, 몸 가장자리, 여러 칸에 위더 장미를 놓고 190틱에 치웁니다. |
| `post`, `blockade`, `nearpost` | 경비 자리에서 밀려난 뒤 멀리 돌아가는 길, 나뭇잎 벽이 가로막은 길, 가까운 비전투 복귀를 봅니다. |
| `pour`, `splash`, `bluff` | 평지에서 3틱 전 위치에 용암을 붓거나 뒤쪽에 얕은 물을 둡니다. 양동이를 겨누기만 하는 경우도 봅니다. |
| `sluice`, `timed`, `drybridge`, `shelf` | 유리 외길의 같은 칸에 일정 주기로 붓거나 늑대가 접근할 때만 붓습니다. 양동이만 든 경우, 나뭇잎 발판 두 칸에 한 번 붓는 경우도 봅니다. |
| `brittle`, `sheet`, `cold`, `packed`, `icepath`, `cracking`, `iceguard` | 깨지기 쉬운 얼음 외길과 넓은 판, 일반 얼음, 돌이 바로 받치는 깨지기 쉬운 얼음, 우회로, 이미 올라선 상태, 끝에서 검을 겨누는 상대입니다. `packed`는 아래가 돌로 받쳐진 조건을 뜻합니다. |

## 열 읽기

- `direct`, `sweep`, `bites`는 190틱 전의 직접 타격, 휩쓸기와 물기 피해 사건입니다. `exposed`는 검을 측정하는 구간에서 시야가 트이고 눈에서 몸까지 3블록 이내지만 물기 거리 또는 재사용 대기가 맞지 않는 늑대 수를 틱마다 더한 값입니다. `chain`은 무리가 한 번도 물지 못하는 동안 받은 직접 타격의 장면별 최댓값입니다.
- `firstAfterTurn`은 190틱 이후 처음 물기까지 걸린 틱이며 -1이면 관찰 종료까지 물지 못했습니다. `falls`는 기준 바닥보다 3블록 이상 내려간 서로 다른 늑대 수, `ports`는 순간이동 이벤트 수입니다. `still`은 상대가 보일 때 기준점에서 0.3블록 이내로 관찰한 횟수의 최댓값입니다. 시야가 끊긴 동안은 더하지 않습니다.
- `cycles`, `cut`, `missedCut`은 피스톤이 뻗은 횟수, 부순 발판 수, 성립하지 않은 채굴 시도입니다. `isolated`는 23틱에 끊긴 쪽에 남은 경우입니다. `passed`는 반대쪽까지 건넌 개체, `triggered`는 감압판, 모래 또는 얼음 구역을 밟은 개체 수입니다. `caught`는 닫힌 문 안, 모래 구덩이 아래 또는 위더 장미와 겹친 시간을 늑대별로 합한 값입니다.
- `shots`, `arrows`는 발사 수와 명중 피해 사건입니다. `blastHits`는 폭발 피격, `blastLoss`는 장면별 실제 최종 폭발 피해 합계에 10을 곱해 반올림한 값입니다. `escaped`, `crowd`는 각각 하나 이상, 셋 이상이 회피 중인 틱입니다. `shared`는 앞서 확인한 동료의 회피 목적지와 0.8블록 미만으로 겹친 개체 수를 매 틱 더합니다.
- `panic`은 단일 수레를 멈춘 뒤 32틱부터의 회피 누계, `coast`는 33~40틱에 실제 미점화와 정지를 확인했을 때의 회피 누계입니다. `near`는 수레 더미 점화 전 2블록 안쪽 또는 용암 외길의 지정 경계 안쪽에 머문 늑대별 틱 합계입니다.
- `pours`는 실제로 용암이 놓인 횟수입니다. `lava`, `burn`, `wither`는 각각 용암, 화상, 시듦 피해 사건입니다. `burning`은 불이 붙은 상태의 누적 틱입니다. `home`은 경비 자리 부근에 앉았는지 나타냅니다. 위더 장미 장면에서는 310틱의 상태를 봅니다.
