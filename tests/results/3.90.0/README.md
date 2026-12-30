# 험지 추종, 화재 회피와 전투 판단 실험

[3.90.0 변경 내역](../../../docs/RELEASE-3.90.0.md) · [코스별 집계](summary.csv) · [같은 출발 조건의 차이](paired.csv) · [주인이 기다린 위치](waiting.csv) · [판별 기록](trials.csv.gz) · [32칸 달리기](road.csv) · [도약 중 열원 설치](landing.csv) · [양동이](bucket.csv) · [추격](chase.csv) · [서버 실행 비용](cost.csv) · [실험 코드](../../paper/field/terrain.py) · [경비대 추격과 교대](guards/README.md) · [다리와 현무암 삼각주의 밀림](bodies/README.md) · [창 몬스터와 경사](spears/README.md)

3.89.0과 3.90.0에서 같은 순서로 코스를 만들고 주인의 위치, 출발 위치, 방향과 출발 시점을 맞췄습니다. 늑대는 Paper의 실제 충돌, 경로, 피해 판정을 따릅니다. 주인은 시험용 서버 플레이어입니다. 사람의 조작이나 실서버 이용자를 기록하지 않았습니다. 불의 확산 시점과 바닐라 산책 경로는 매번 달라질 수 있습니다.

## 혼합 지형과 눈길

`mixed` 20조건은 성공 기준이 다릅니다. 대각선 다락문·마그마·점적석, 좁은 길, 세 마리 추종 등 12조건은 통과선 도달을 봅니다. 나머지 8조건은 낮은 천장, 바닥 없는 가루눈, 돌담, 영혼 불, 닫히는 문, 쏟아지는 용암, 무너지는 착지대, 체력 7인 늑대입니다. 점프 포기와 구조에 의한 순간이동을 일반 통과와 분리합니다. 세 마리가 함께 통과한 횟수는 `packAll` 열을 확인하세요.

`winter`에서는 가루눈 한 층, 두 층, 지면 높이 한 층과 천장 점적석 아래 영혼 모닥불을 각 32번 건넙니다. 반대로 눈이 세 층이고 바닥을 확인할 수 없거나 점적석을 한 칸 낮춘 경우에는 점프 자체를 시도하는지 봅니다. 비교 화면에서 이 중 네 가지를 같은 시점의 옆모습으로 볼 수 있습니다.

## 추종과 휴식, 전투 판단

[추종과 전투](policy.csv) · [휴식과 원거리 전투 대조](checks.csv) · [고정 전투의 변경 원인](ablation.csv)

- `choices`는 조건당 32판입니다. NATURALGAP은 주인만 멀리 옮기며 ASKAROUND와 FARAROUND는 시작할 때 실제 경로 탐색을 한 번 요청합니다. 옆 통로까지 각각 3칸, 6칸입니다. NEEDGAP에는 우회로가 없습니다. `directGap`은 두 칸 틈의 한가운데를 통과한 판입니다. STOPGAP은 출발 뒤 주인이 도로 가까이 왔을 때, RESTGAP은 처음부터 주인 곁에 있을 때를 봅니다. `restSince`는 휴식 조건이 시작된 시각입니다. `restTicks`는 관찰한 시간의 합계, `restJumps`는 그동안 이륙한 판 수입니다.
- `idle`은 32판씩 한 번의 산책 요청, 한 번의 점프 입력, 턱 너머로 주인이 떠나는 대조군을 비교합니다. `accepted`는 Paper가 산책 경로를 받아들인 판, `vanillaJumps`와 `blockedJump`는 서버의 점프 이벤트가 발생하거나 취소된 판입니다. `nearRest`는 주인이 가까이 있을 때 관측한 틱 수입니다. IDLEQUEUE는 플러그인이 바닐라 입력도 막는지 밝히기 위한 인위적인 입력입니다.
- `lunge`는 느리게 움직이는 허스크와 75틱씩 40판 싸웁니다. `lunges`는 공격을 위해 스스로 뛰어든 판, `jumped`는 지상에서 공중으로 바뀔 때 상승 속도가 0.14보다 큰 판입니다. `hitAir`는 늑대가 피해를 받은 때부터 2틱 뒤까지, `freshAir`는 이외의 시점입니다. 같은 판에 두 동작이 모두 나올 수 있습니다. 평지에서 선택한 도약과 턱을 오르거나 피격으로 뜬 경우를 나눠 봅니다.
- `sweep`은 이동과 자율 행동을 끈 크리퍼의 표적을 75틱 내내 확인합니다. BOMBTURN에서만 11틱째 늑대로 전환합니다. `bit`는 실제 물기가 서버 피해 이벤트로 확인된 판, `targetedBites`는 적중 순간 문 늑대가 크리퍼의 표적이었던 판입니다. `farther`는 첫 물기 4틱 뒤 주인과의 거리가 늘어난 판이고 `medianGain`은 두 위치를 관측한 판에서 얻은 거리 증가의 중앙값입니다.
- `stalk`은 움직이지 않는 주인 앞에서 크리퍼의 첫 표적만 지정한 뒤 서버가 스스로 이동하고 표적을 바꾸게 둡니다. 다섯 배치에서 128판씩 135틱을 봅니다. `fuses`는 소규모 재시험과 짧은 도화선·방패·벽·보호 대상·공격 취소·두 폭발 등 조건당 32판입니다. 고정 조건에서는 크리퍼가 제자리에서 점화합니다. 지형 파괴는 끄고 실제 피해와 넉백을 측정합니다.
- `sticky`는 장기 추격만 따로 만들었습니다. 근거리는 12틱째, 정면과 충전은 19틱째부터 크리퍼가 늑대를 보게 한 뒤 26~86틱 사이 4틱 간격으로 주인에게 돌립니다. `fullLock`은 전환 직전까지 매 틱 지정한 표적을 확인한 판입니다. 실험에서 표적을 유지하는 만큼 자율 행동 결과와 별도로 읽어야 합니다.
- `shields`는 늑대가 26틱째 움직이기 시작하는 10조건 각 32판입니다. `CALM`은 점화 전 공격, `LIT`는 그 시점에 직접 점화한 구조 시험입니다. `equipped`, `activeItem`, `covering`은 이때 방패를 손에 든 상태, 사용 중인 상태, 실제 막기가 성립한 상태입니다. `LITLOWER`와 `LITTURN`은 30틱째 방패를 내리거나 시선을 돌립니다. `fuses`의 방패 세 조건은 첫 틱부터 접근할 수 있어 점화 전 물기도 포함합니다.
- 크리퍼 표에서 `aimedBites`는 자신이 표적일 때 점화 전에 물었던 판, `litCounter`는 자신을 노리는 크리퍼가 이미 점화된 중에 문 판입니다. `leadingHome`은 크리퍼가 쫓는 늑대가 주인 2칸 안을 지난 판입니다. `ownerDamage`는 서버 피해 이벤트 최종값의 합이고 남은 체력보다 클 수도 있습니다. `ownerMajor`는 누적 피해가 8 이상인 판입니다. 취소된 공격은 적중으로 세지 않습니다.
- `defense`는 48판씩 늑대를 노리는 궁수·약탈자·교차 사격을 175틱, 주인을 노리는 궁수와 좀비 네 마리를 180틱 확인합니다. TRIO는 세 마리 중 대표 늑대의 피해와 전체 사망·소실을 집계합니다. `ownerHits`와 `wolfHits`는 횟수의 합이고 `ownerHurt`와 `hurt`는 피해를 입은 판 수입니다.

고정 전투는 Paper와 별개로 `CombatScenarioTest --dump`를 사용합니다. [변경 원인 비교](ablation.py)는 이전 기준 파일과 양쪽 변경을 뺀 빌드, 공격 도약만 적용한 빌드, 크리퍼만 적용한 빌드, 둘 다 적용한 빌드의 덤프 폴더 네 개를 이 순서로 받습니다. 출력에는 이전과 현재 기준 파일에 대조한 120개 시나리오별 기록 요약과 피격 횟수를 남겼습니다. 시뮬레이션은 체력이 소진되면 늑대와 주인 체력을 다시 채우므로 사망 수를 추정하는 데 쓰지 않습니다.

테스트 의존성을 준비한 뒤 저장소 루트에서 아래 순서로 재현합니다. [네 가지 조합을 만드는 도구](isolate.py)는 임시 폴더에서만 크리퍼 전용 이동 변경을 되돌리고 3.89.0의 해당 클래스와 조합합니다. 각 덤프는 같은 120개 시작 번호를 사용합니다. 설치한 JAR이나 사용자 월드에는 쓰지 않습니다.

```sh
python -B scripts/test.py
python -B tests/results/3.90.0/isolate.py --out ablation-check.csv
```

## 실제로 번지거나 흐른 판만 보기

[확산 조건별 결과](exposure.csv)에서 `dynamic`은 기본 확산 1,392판을 합친 값입니다. `overworld-fire`, `overworld-lava`, `nether-lava`는 시작 열원 기준으로 구분합니다. `all`은 확산이 일어나지 않은 판까지 포함하고 `event`는 실제 확산이 한 번 이상 있었던 판입니다. 나머지 행은 아래의 시점과 거리 조건을 만족하는 판입니다. 같은 판이 여러 행에 포함될 수 있습니다.

`noHeat`는 불·연소·용암 피해를 한 번도 입지 않은 판 수입니다. `noHeatPct`는 이를 해당 행의 판 수로 나눈 백분율입니다. 해당 판이 없으면 비워 둡니다. `cleanHome`은 합류했고 관측 종료까지 피해·추락·순간이동·사망이 전혀 없던 판 수입니다. 여러 마리를 관측한 시험은 [코스별 집계](summary.csv)의 `teamHeat`와 `teamClean`을 따로 확인하세요.

## 판정 기준

| 그룹 | 판정 |
|---|---|
| `rough`, `ground`, `mixed`, `reserve` | 140틱 안에 첫 순간이동 전에 x가 12 이상인 땅에 발을 디디면 통과입니다. 출발은 x 0.38~0.59입니다. 주인이 돌아서는 `HOTTURN`은 복귀 시점인 `returned`를 봅니다. |
| `spread`, `nether`, `surprises`, `falls` | 190틱까지 관측합니다. 출발은 10~32틱이고, 출발한 틱부터 센 `arrived`는 통과선, `reunited`는 주인 4.5칸 안에 도착한 시점입니다. 둘 다 땅에 서야 하고 첫 순간이동 이후 도착은 제외합니다. 도착 뒤의 피해와 순간이동도 관측 종료까지 포함합니다. |
| `packfire`, `packnether` | [움직이는 주인과 세 마리](../../paper/field/probe/PackSpreadLane.java)로 따로 확인합니다. 주인이 매 틱 0.26칸 안팎으로 돌 바닥 가장자리를 돌아갑니다. 주인이 멈춘 뒤 190틱째까지 세 마리가 각각 첫 순간이동 전에 땅에 선 채 주인 4.5칸 안에 들어오면 `teamHome`에 포함합니다. 세 마리 모두 190틱 내내 피해·추락·순간이동·사망도 없어야 `teamClean`에 들어갑니다. 한 마리라도 열 피해를 받으면 `teamHeat`로 셉니다. |
| `packhead*` | 세 마리가 움직이는 주인을 쫓는 동안 전방에 용암 원천이 생깁니다. 기본 무리 시험에서 한 마리가 산책하다가 처음 옆으로 번진 용암에 닿아 같은 상황을 320판 반복했습니다. 1,616~1,935번 중 첫 16개 출발 조건은 `packfire`와 겹치는 재시험입니다. |
| `walkpace*`, `walkflow*` | 같은 전방 용암 코스에서 대표 늑대 한 마리에게만 원천이 생기기 전 한 차례 경로를 요청합니다. 시작 시점을 0~9틱 사이로, 목표를 좌우 다섯 곳으로 바꿔 각 400판씩 측정했습니다. 속도 인자는 각각 1.0과 1.55입니다. 이후에는 경로나 이동을 강제하지 않습니다. `accepted`는 요청이 받아들여졌는지, `stride`는 요청 8~9틱 뒤의 실제 수평 이동 거리, `flowX`와 `flowZ`는 처음 용암이 흐른 틱 시작 시 위치입니다. 세 마리의 평가 기준은 `packfire`와 같습니다. |
| `walknormal` | 같은 걷기 조건을 20 TPS로 설정하고 13,200~13,299번에서 따로 시험했습니다. `walkpace*`와 중복되는 출발 번호가 없습니다. |
| `drystep`, `drycrest` | 네더 비탈에서 `LAVASTEP`과 `LAVACREST`를 각 32판씩 다시 만들었습니다. 움직이지 않는 시험용 주인의 X만 17.5에서 21.5로 바꾸고 `waitingX`로 확인합니다. [위치별 기록](waiting.csv)은 주인 피해·사망과 늑대 피해·합류를 별도로 보여 줍니다. |
| `nature`, `wild` | 같은 [야생 지형](../../../tools/duel/guardlab/nature.dat.gz)에서 회전·절단한 숲과 인공 골짜기입니다. 각 120개씩 두 묶음으로 나누고 180틱 안에 주인 4.5칸 안으로 들어오는지 봅니다. 같은 지형에서 뽑았으므로 서로 다른 월드 480개에 해당하지 않습니다. |
| `natureheat`, `wildheat` | 같은 출발 번호와 숲을 사용합니다. [열원 시험](../../paper/field/probe/WildHeatLane.java)은 첫 틱에 불 또는 용암 한 칸을 놓습니다. 숲에서는 x 8 근처, 골짜기에서는 도약대 근처를 고르고, 불은 가연물이 가까운 곳을 우선합니다. 따로 땔감을 추가하지 않았습니다. 180틱 내 첫 순간이동 전 합류를 셉니다. |
| `verifyland`, `verifyheat` | 추가 검증에는 2400~2519번을 사용합니다. 열원 없는 지형 240판, 같은 곳에 불과 용암을 놓은 480판입니다. 앞선 두 묶음과 출발 번호는 겹치지 않지만 같은 숲에서 잘라낸 구역끼리는 일부 겹칠 수 있습니다. |
| `wave` | 불규칙한 비탈 32칸에 한해 5000~5119번을 추가했습니다. 출발 번호마다 봉우리의 배치가 달라집니다. 통과한 판의 저속 틱 합계는 `slowTicks`, 10틱 이상 연속해서 느린 구간이 있었던 판은 실패를 포함해 `delayed`에 담았습니다. |
| `rims` | 건너편이 한 칸 높습니다. 세 칸 틈을 정면·대각선·불 옆에서 뛰는 세 조건, 용암 구덩이·낮은 천장·네 칸 틈처럼 뛰면 위험한 세 조건, 도약 후 착지점이 바뀌는 세 조건을 분리했습니다. `RIMBREAK`, `RIMIGNITE`, `RIMPOUR`는 첫 공중 틱이 관측되어야 각각 바닥 제거, 불, 용암이 발동합니다. `triggered`가 0이라면 착지 변경에 노출되지 않았습니다. |
| `sparks` | [용암에 의한 발화](../../paper/field/probe/IgnitionLane.java)에서 용암만 놓습니다. 두 덤불 사이, 얕은 도랑, 나무 근처에 양털 바닥과 마른 돌길이 있습니다. 양쪽에서 흐르는 덤불은 두 원천, 나머지는 한 원천입니다. `BlockIgniteEvent`의 원인이 `LAVA`이고 다음 표본에 실제 불이 남은 경우를 `sparks`로 셉니다. `sparkWay`는 출발 후 첫 합류 또는 순간이동 전, `sparkNear`는 그중 몸 중심에서 3칸 이내, `sparkBody`는 그중 몸과 겹친 경우입니다. 같은 칸의 발화와 이후 불 확산은 별도 사건입니다. |
| `litter`, `wateredge`, `dryedge`, `airbank`, `sideflow` | 피해가 관측된 다섯 지형을 각 64판 반복했습니다. 불은 낙엽이 있는 253번, 물가의 795번, 낮은 턱이 있는 766번과 도약 중 불이 번졌던 760번 `FIREGULLY`를 골랐습니다. 용암은 발판 옆으로 흘러드는 236번 `LAVAGULLY`입니다. `--fixed-crop`으로 지형과 열원을 고정하되 판 번호는 이벤트를 맞추기 위해 다르게 기록합니다. 난수에 따른 변동을 보는 시험이므로 960판의 숲·골짜기와 별도로 봅니다. |
| `ditch` | 한 칸 아래의 용암이 7칸 길이 도랑으로 흐릅니다. 도랑 양쪽 재료만 양털, 참나무 판자, 돌로 바꿔 각각 120판씩 시험했습니다. `channelGap`은 출발부터 첫 합류나 순간이동 전까지 늑대 충돌 상자와 도랑 전체 사이 수평 거리의 최솟값입니다. `medianRimGap`은 그 중앙값입니다. 새 출발 번호는 3300~3419입니다. |
| `windbank` | 추가 숲 시험 중 착지 직전 불에 닿은 `FIREGULLY` 2438번의 지형과 열원을 고정하고 120번 반복했습니다. 앞의 480판과 별도로 집계합니다. |
| `woodbank` | `FIREGULLY` 723번에서 골짜기 입구로 접근할 때 불이 번졌습니다. 같은 지형과 불의 시작 위치를 고정한 120판으로, 원래의 판은 제외했습니다. |
| `gully228` | `FIREGULLY` 228번에서 도약하는 늑대와 불이 번진 칸이 38틱에 겹친 뒤 첫 피해가 발생했습니다. 지형과 불을 처음 놓은 칸만 고정하고 120번 더 관찰했습니다. |
| `lastbank` | 2447번의 숲과 골짜기에서 각각 최초 발화점과 지형을 고정한 채 64번 반복합니다. 자연 확산의 방향과 시점은 매번 달라질 수 있습니다. |
| `twice` | [연속 발화 기록](twice.csv)입니다. 2438번 지형에서 두 번째 공중 틱에 출발대 끝인 (6, 0, 3)을 불로 바꾸고, 이어서 3~8틱째에 (7, 0, 3)을 불로 바꿉니다. `bankFire`와 `placed`에 실제 설치 시각을 저장합니다. 이륙하지 못해 설치되지 않은 경우도 전체 시도에 포함합니다. |
| `raised234`, `raised257` | [높은 불길 기록](raised.csv)입니다. 234번의 불과 257번의 용암을 각각 (6, 0, 4)와 (6, 0, −4)에 유지합니다. 늑대가 도약한 뒤 공중 3~8틱째에 (6, 1, ±3)에 불을 놓습니다. 각 시점에 16판을 시도합니다. `placed`와 `forcedOverlap`으로 설치 성공과 설치 시 몸 겹침을 구분합니다. |
| `approach` | 출발대가 끝나는 지점에 닿기 전에 바로 앞 바닥 여섯 칸을 제거하거나, 진행 방향에 불 또는 용암 원천을 놓습니다. 위치 기준을 x 4.05~5.10 사이에서 바꿔 64판씩 확인합니다. `editAt`, `editX`, `editZ`는 실제 변경 틱과 그때의 늑대 위치입니다. |
| `crosswind` | [공중 발화 시점별 비교](crosswind.csv)입니다. 2438번과 같은 골짜기에 출발대 옆의 불을 유지하고 점프한 뒤 공중 3~8틱째에 한 칸(7, 0, 3)을 추가로 불로 바꿉니다. 각 시점에 20번 시도합니다. 공중에 있는 동안 실제로 설치한 판만 `placed`에 들어갑니다. `alreadyLit`은 설치 전에 그 자리에 이미 불이 있었고 `forcedOverlap`은 설치 순간 늑대와 겹친 경우입니다. `thermal`은 설치한 판 중 열 피해를 받은 판이며 `firstAtEdit`은 첫 직접 피해를 설치한 칸에서 받은 판입니다. 설치하지 못한 판과 그중 피해를 입은 판은 각각 `notPlaced`, `unexposedHits`입니다. |
| `throat`, `chicane` | 폭 한 칸짜리 길 양옆을 불과 용암으로 막고, 그대로 두거나 26틱째 치웁니다. 지그재그 통로와 불붙은 벼랑 등 네 코스도 반복합니다. 각 코스에서 통과와 순간이동을 따로 봅니다. |
| `lipfire` | 낙엽이 있는 253번 골짜기의 첫 불과 별개로 32틱째 도약대 끝에 불 한 칸을 직접 더한 96판입니다. 추가 위치는 열원에서 한 칸 안쪽입니다. 실제로 늑대 몸이 겹쳐 있으면 `forcedOverlap`, 이미 타고 있던 칸이면 `alreadyLit`에 기록합니다. `maxContact`는 불 또는 용암과 몸이 겹친 최장 연속 틱 수입니다. `longContact`는 이 값이 10틱 이상인 판 수입니다. 발화 직전 위치와 이동 방향은 버전별로 다릅니다. |
| `pawtest` | [서 있는 늑대의 발밑](../../paper/field/probe/PawFireLane.java)에 불을 놓습니다. 평지, 절벽, 절벽 앞 폭 한 칸 통로에서 각각 64번 시도했습니다. 도착 기준은 몸이 불 칸을 완전히 벗어나 순간이동 전에 땅을 밟은 첫 틱입니다. `lastTouch`는 마지막 접촉 틱, `backIn`은 탈출 후 재진입 횟수입니다. 바닥을 벗어난 후의 지속 연소와 구조도 120틱까지 기록합니다. |
| `steps`, `changes`, `heat`, `route` | 기존 [일반 통과·착지 변경·열원 실험](../../paper/field/probe/TrailLane.java)과 [경로 실험](../../paper/field/probe/RouteLane.java)의 기준을 유지합니다. 주변에 열원을 놓는 탈출 실험에서는 출발 중심에서 두 칸을 벗어난 시점을 기록합니다. |
| `stroll` | 한 차례 평범한 보행을 요청합니다. 이 그룹의 `arrived`는 열원 중심에서 2.55칸 안으로 들어온 시점입니다. 위험한 쪽에서는 낮은 진입률이 좋습니다. `RESTDRY`에는 열원이 없으며 같은 좌표를 사용합니다. |
| `normal`, `slowfire`, `slownether`, `air20`, `road20`, `walknormal` | 20 TPS로 일부 코스를 다시 확인합니다. `road20`은 아래 32칸 달리기의 12개 코스에서 6000~6007번 출발을 시험합니다. 나머지 지형 그룹은 80 TPS를 요청합니다. 시간은 서버 틱으로 집계합니다. 요청한 속도와 실제 경과 시간은 다를 수 있습니다. |
| `road`, `hills` | 주인이 x 13.5에서 39.5까지 매 틱 0.24칸씩 움직입니다. 첫 순간이동 전에 x 32 이상의 지면에 도달하면 성공이며 제한은 240틱입니다. 전진 속도는 실제 출발 x부터 통과선까지의 차이를 통과 시간으로 나눠 20틱 기준으로 환산했습니다. 처음 4틱을 제외하고 한 틱의 x 증가량이 0.08칸 미만이면 옆걸음과 후퇴를 포함해 느린 틱으로 집계합니다. `longestSlow`는 실패까지 포함한 최장 연속 저속 구간입니다. |
| `air`, `lateair` | 세 칸 틈 너머에 첫 점프를 관측한 뒤 한 블록만 바꿉니다. `air`는 첫 공중 틱에 바닥 제거·벽·불·용암을 각각 24판씩 시험합니다. `lateair`는 2~9틱 각각 불과 용암을 8판씩 놓습니다. 늑대가 있는 열의 x 8을 바꾸며 플러그인의 예정 착지점은 읽지 않습니다. 170틱 중 x 12 통과, 추락, 열 피해, 통과 뒤 순간이동을 분리합니다. [시간대별 표](landing.csv)는 가속 시험의 열원 176판만 담았습니다. |
| `atlas1`, `atlas2` | 3.89.0의 사다리·긴 도약·동굴·잠수 등 24개 코스를 유지했습니다. 코스마다 목표와 제한 시간이 다릅니다. 모든 코스가 걸어서 도달할 수 있도록 설계되지는 않았습니다. |
| `corner`, `midcorner` | 골짜기 출발대 옆에 불이 있습니다. 첫 점프를 감지하고 공중 1~2틱째 또는 3~6틱째 옆 칸에 불이나 용암을 놓고, 설치 28틱 뒤 열원을 치웁니다. 첫 통과나 순간이동 전까지 공중에서 한 틱 동안 0.0001칸도 움직이지 않은 최장 연속 틱 수를 `hover`에 기록합니다. |
| `takeoff` | 세 칸 틈을 뛰는 첫 공중 틱에 늑대의 몸과 겹치는 칸에 불(`WIDEIGNITE`) 또는 용암(`WIDEBUCKET`)을 직접 놓습니다. 피격 후에도 착지할 수 있는지 검사합니다. 통과 후에 구조된 경우도 순간이동으로 셉니다. 자연 확산 시험과 구분합니다. |
| `descent` | 세 칸의 틈 너머에 착지대를 두 칸 또는 세 칸 낮춰 놓습니다. `EDGESIDE`는 옆에 한 칸 높은 단을 더 놓습니다. `EDGELOW`는 시작 체력이 1 HP입니다. `landAt`, `landingHeight`, `landingSide`는 첫 순간이동 전 건너편 땅에 선 시각과 높이, 옆으로 벗어난 거리입니다. 사망으로 착지 표본이 없을 수 있어 실제 낙하 피해량은 별도로 서버 피해 이벤트에서 `fallDamage`로 집계합니다. |
| `chase` | 비탈 및 마그마 너머의 허스크에게 240틱 동안 접근합니다. `--chase-window`는 `-Dmount=paired`로 시작 좌표가 바뀌는 경우를 막고, 실제 시작 좌표도 확인합니다. 1,300~1,379번을 두 버전에 똑같이 사용합니다. |
| `nojump`, `nowalk`, `legacy`, `budget` | 새 버전만 사용합니다. 틈 점프 끄기, 약한 위험물 보행 끄기, 이전 경로 설정, 틱당 탐색 한도 축소의 네 대조군입니다. |

- 통과 시간의 중앙값과 95백분위는 통과한 판만 집계합니다. 표본 수가 달라질 수 있어 반드시 통과 횟수와 함께 봅니다. 95백분위는 정렬한 값에서 0.95 × 표본 수를 올림한 순위입니다.
- [출발 조건별 비교](paired.csv)는 그룹, 코스, 출발 번호를 맞춥니다. `oldOnly`와 `newOnly`는 한 버전에서만 기준에 도달한 판 수입니다. 두 버전 모두 도달한 쌍에서 3.90.0 소요 틱에서 3.89.0 소요 틱을 뺀 값의 중앙값이 `medianDeltaTicks`입니다. `HOTTURN`은 돌아선 뒤 걸린 시간, 산책은 시험 지점에 접근한 시간입니다. 산책에서 빠른 접근은 위험할 수 있습니다. `newOnlyHurt` 등은 새 버전만 해당 사건을 겪은 판 수입니다. `Heat`와 `Home`은 해당 값을 기록한 그룹에서만 해석합니다. 동료의 피해, 추락과 순간이동도 해당 열에 합칩니다. 조건을 바꾼 대조군은 제외합니다. 같은 출발이라도 불길의 확산과 바닐라 행동의 난수까지 같지는 않습니다.
- `ports`는 늑대가 순간이동한 횟수입니다. `lost`는 시험 종료 직전 죽었거나 사라진 늑대 수입니다. `packPassed`는 동료 두 마리 중 순간이동 없이 통과한 수입니다. 대표 늑대와 동료 둘 모두 통과해야 무리 성공으로 셉니다.
- `hazardHits`는 지형 피해 이벤트 수입니다. `wolfDamage`에는 몬스터에게 맞은 피해도 포함합니다. `SLOPECHASE`와 `HOTCHASE`에서는 주인을 노리는 고정된 허스크가 공격합니다. `allyDamage`는 동료가 받은 피해입니다.
- `edits`와 `shots`는 시험별 의미가 다릅니다. 마그마 위에서 착지점이 바뀌는 네 코스는 `edits`, 기존 틈 도약 중 변경은 `shots`로 실제 변경 여부를 확인합니다. 점프하지 않아 변경이 일어나지 않은 판은 변경에 대처한 사례에 넣지 않습니다.
- [추격 비교표](chase.csv)의 `hits140`과 `wolfHits`는 같은 시작 번호 전체를 140틱과 240틱까지 집계합니다. `hits60`과 `hits90`은 양쪽 모두 첫 물기와 이후 59틱 또는 89틱까지 기록이 있는 쌍을 비교합니다. 물기 전 피격도 남겨 두었습니다. `excluded`는 누락된 쌍 수, `hurt`는 피격된 판 수, `hits`는 실제 피격 횟수입니다. 주인이나 늑대가 먼저 맞은 경우를 놓치지 않도록 최초 피격 시점도 별도로 저장합니다. 허스크의 이동 속도는 0이지만 공격과 피격으로 인한 밀림은 남아 있습니다.

## 실제로 번지고 흐른 경우

네더 비탈에서는 늑대가 도착한 뒤에도 주인이 용암에 닿을 수 있습니다. `ownerHits`는 주인이 받은 피해 이벤트 수입니다. 기본 확산 네 그룹과 대기 위치를 바꾼 두 그룹, `heat`에서는 Paper 서버가 출력한 시험용 주인의 화재·용암 사망 메시지도 대조합니다. `ownerDeathTick`은 사망 메시지 직전의 위치 표본 번호이며 `ownerHeatDeaths`는 메시지를 확인한 판 수입니다. 기록 대상이 아닌 그룹에서는 집계 칸을 비웁니다. `reunitedAfterDeath`는 사망 이후에 합류가 처음 기록된 경우를 가려냅니다. 주인은 생존 모드이고, 실험 중 스스로 용암을 피하지 않습니다.

[SpreadLane](../../paper/field/probe/SpreadLane.java)은 양털, 나뭇잎, 네더랙, 경사와 수로를 만들고 시작 열원만 놓습니다. 그다음 불길이나 용암 칸은 서버가 정합니다. 오버월드에서는 높이 120, 네더에서는 높이 144에 독립된 시험대를 만들었습니다.

- `spread`는 취소되지 않은 불의 `BlockSpreadEvent`, `flow`는 용암의 `BlockFromToEvent` 횟수입니다. 발생한 이벤트 수이므로 고유한 블록 수와 다를 수 있습니다. 용암이 카펫에 불을 붙이면 한 판에 두 종류가 모두 있을 수 있습니다.
- `propagating`은 출발부터 통과 또는 첫 순간이동 전까지, `advancing`은 주인 합류 또는 첫 순간이동 전까지의 이벤트 수입니다. 끝까지 도착하지 못하면 관측 종료까지 셉니다. 이동 중 확산으로 집계해도 늑대 발 바로 옆까지 닿았다는 뜻은 아닙니다.
- `within3`은 첫 순간이동과 통과 전에 늑대의 몸 중심에서 3칸 이내에 발생한 이벤트 수입니다. 대기 구간도 포함합니다. `occupied`는 같은 구간에 확산된 블록과 늑대의 몸이 겹친 횟수입니다. `hotBox`는 매 틱 표본에서 불·영혼 불·용암 칸과 몸이 겹친 틱 수입니다. 틱 중간 접촉은 놓칠 수 있습니다.
- `thermalDamage`는 실제 불, 연소, 용암 피해량입니다. `burnTicks`는 불이 붙은 틱 수, `lavaTicks`는 용암 안에 있었던 틱 수입니다. 접촉·연소·피해는 서로 다른 측정값입니다.
- 숲과 골짜기는 별도 출발 대기가 없어 열원을 놓은 첫 틱부터 합류나 첫 순간이동 직전까지 `propagating`과 `advancing`을 같은 값으로 기록합니다. 두 버전에 사용한 지형 좌표와 방향, 높이, 개울과 발판 위치, 열원의 위치까지 대조합니다. 숲을 잘라낸 범위 밖으로 나가는 확산은 막았습니다.
- `directFire`와 `directLava`는 서버가 직접 보고한 불·용암 피해 이벤트 수입니다. 지속 연소는 제외했습니다. 최초 직접 피해의 종류와 시점은 `heatType`, `heatTick`, 좌표는 `heatX`, `heatY`, `heatZ`에 있습니다. 좌표는 시험대 높이와 각 레인의 중심선을 기준으로 합니다. 틱 도중 접촉했다면 틱 끝 위치와 다를 수 있습니다.
- `ditch`, `windbank`, `woodbank`, `gully228`, `crosswind`에서는 Paper가 첫 피해를 준 블록을 알려준 경우에 한해 `contactType`, `contactX`, `contactY`, `contactZ`에도 해당 블록의 종류와 정수 좌표를 저장했습니다. 늑대 위치는 실수 좌표이고 중심선과 시험대 바닥을 기준으로 삼습니다. 블록 좌표는 중심선이 지나는 칸을 z 0, 바닥 바로 위 칸을 y 0으로 셉니다.
- 열 피해 합계인 `thermalDamage`는 확산·야생 열원·공중 변경처럼 별도로 기록한 코스에만 있습니다. 집계의 `thermal`은 이 값이 양수이거나 직접 피해 이벤트가 확인된 판 수입니다. `heat`와 `stroll`은 후자로 확인했고, 모든 피해 판에 직접 피해 기록이 있는지 대조했습니다. 추적도 열 피해도 기록하지 않은 일반 이동 시험에서 열 피해 판 수를 해석하지 마세요.
- `repeatfire`는 12개 오버월드 코스를 1,000~1,079번 출발 조건으로 다시 측정합니다. `seam`은 마그마 옆, 진행 방향에서 한두 칸 옆, 정면에 놓인 용암까지 네 코스에서 80~159번을 측정합니다. `slowfire`와 `slownether`는 20 TPS로 따로 실행합니다. 추가 측정은 기본 확산 1,392판에 합산하지 않습니다.
- 일반 폭은 17칸입니다. 네더에서 양쪽 용암이 가로막는 `LAVAPASS`와 마른 가장자리가 남는 29칸 폭의 `LAVAVALLEY`를 따로 봅니다. `LAVARAIN`은 머리 위 세 칸에서 시작하며, `LAVACREST`와 `LAVADROP`은 출발하고 7~13틱 뒤 비탈 또는 마그마 너머에 용암이 생깁니다.
- `heat`의 `RUNFIRE`, `RUNFLOW`, `FOOTSTEP`, `UNDERFOOT`은 몸 안이나 이동 중인 발 앞에 직접 설치합니다. 이때 `hazard`는 설치 순간 몸과 블록의 겹침, `struck`은 설치한 틱에 발생한 직접 화염·용암 피해입니다. 자연 확산 결과에 섞지 않습니다.

## 재현 방법

Java 25와 Python 3.12, 초기화와 사용 약관 확인을 마친 Paper 26.4 빌드 64 환경을 사용했습니다. [격리 실행기](../../paper/field/run.py)는 라이브러리, 버전, 캐시, 서버 JAR과 약관 파일을 임시 폴더에 복사합니다. 실제 월드 및 플레이어 데이터는 쓰지 않습니다. 결과 폴더는 이전 실행과 겹치지 않게 지정하세요.

저장소 루트에서 다음 명령으로 저장된 결과의 판 수와 집계를 검산합니다.

```sh
python -B tests/results/3.90.0/compare.py
python -B tests/results/3.90.0/view.py --output terrain.html
```

## 같은 크리퍼가 다시 돌아오면

[87번](tag87.csv)과 [28번](tag28.csv)은 개발 중 피해가 크게 나온 근거리 배치입니다. 적이 늑대를 쫓는 동안 매 틱 표적을 고정하고 각각 70틱과 82틱에 주인에게 돌립니다. 처음 간격은 각각 5.255칸과 5.31칸입니다. 매번 128판을 관찰했습니다. 위험한 배치를 골랐으므로 일반적인 피해 확률로 해석할 수 없습니다.

| 배치 | 버전 | 주인 피해 | 8 이상 | 주인 사망 | 가장 큰 누적 피해 | 늑대 피해 |
|---|---|---:|---:|---:|---:|---:|
| 87 | 3.89.0 | 128 | 107 | 107 | 32.589 | 0 |
| 87 | 3.90.0 | 30 | 2 | 0 | 19.245 | 0 |
| 28 | 3.89.0 | 96 | 90 | 0 | 12.525 | 0 |
| 28 | 3.90.0 | 6 | 2 | 0 | 18.647 | 0 |

같은 출발 번호로 짝지었을 때 87번에서 주인 피해량이 늘어난 경우는 5판, 줄어든 경우는 123판이었습니다. 28번에서는 4판에서 늘고 94판에서 줄었습니다. 28번 중 이전에 피해가 전혀 없던 두 판에서도 이번에는 피해가 있었습니다. 피해 빈도가 줄어도 근거리 폭발 한 번은 여전히 위험합니다.

## 원거리 전투에서 맞은 횟수

[원거리 720판](arrows.csv)을 버전마다 별도로 실행했습니다. 8~11칸, 12~15칸, 16~19칸에서 같은 출발 번호·개체 초기 상태를 짝지어 175틱씩 측정했습니다. 늑대 사망은 양쪽 모두 없었습니다. 전체 발사 수와 주인을 노린 횟수가 달라질 수 있습니다.

| 상대 | 버전별 판 수 | 주인 피격 3.89.0 → 3.90.0 | 늑대 피격 | 발사 |
|---|---:|---:|---:|---:|
| 해골 궁수 | 240 | 14 → 20 | 38 → 33 | 240 → 253 |
| 교차 사격 | 240 | 93 → 86 | 47 → 40 | 837 → 837 |
| 약탈자 | 240 | 0 → 0 | 147 → 151 | 469 → 459 |
| 전체 | 720 | 107 → 106 | 232 → 224 | 1,546 → 1,549 |

주인 피격이 늘어난 출발 번호는 54개, 줄어든 번호는 55개였습니다. 48판에서 새로 주인이 맞았고 이전에 맞았던 다른 48판에서는 피했습니다. 늑대 피격은 124판에서 늘고 132판에서 줄었습니다. 늑대의 누적 피해는 920→905, 주인은 399→397이었습니다.

기본 방어 240판에는 다른 상대와 주인을 겨눈 공격도 있습니다. 그쪽에서는 주인 피격 37→34회, 늑대 피격 94→101회였습니다. 어느 한쪽의 경향이 다른 조건에서도 유지된다고 보기 어렵습니다.

```powershell
python -B tests/results/3.90.0/recheck.py
python -B tests/results/3.90.0/recheck.py --run PAPER --scratch measurements/check --version 3.89.0
python -B tests/results/3.90.0/recheck.py --run PAPER --scratch measurements/check --version 3.90.0
python -B tests/results/3.90.0/recheck.py --collect measurements/check --out measurements/checked
```

두 번째 명령은 [비교 화면](view.template.html)에 [틱별 경로와 확산 좌표](paths.json.gz)를 넣어 브라우저로 열 수 있는 파일을 만듭니다. 59쌍의 이동 경로를 첫 순간이동이나 관측 종료 직전까지만 그립니다. 크리퍼 추격 네 쌍은 별도의 시간 조절기로 확인할 수 있습니다. 열원은 최초 설치와 그때까지 관측한 확산을 누적해 그리므로 이미 꺼진 불이 남아 있을 수 있습니다. 지형 그림은 배치를 요약한 것입니다. 3.89.0의 `wildheat`에서는 확산 횟수와 몸 겹침만 기록해 직접 놓은 열원과 첫 피해 지점만 표시했습니다. 같은 골짜기 재시험에서는 확산 좌표도 기록했습니다. 매 틱 이동 전의 위치와 그 틱 도중 피해 이벤트가 발생한 위치는 조금 다를 수 있습니다.

아래 명령에서 `PAPER`에는 위 런타임 경로를 넣습니다. 기본 비교는 버전별로 7,696판이며 추가 공통 조건과 시간 측정을 합치면 각 18,388판입니다. 새 버전의 설정 대조군 464판을 더해 총 37,240판입니다. 시간 측정은 다른 시험 서버가 끝난 뒤 하나씩 실행하세요.

```sh
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.89.0.jar measurements/old
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.90.0.jar measurements/new
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.89.0.jar measurements/old --suites stroll,normal,repeatfire,seam,packfire,packnether,slowfire,slownether,chase,road,hills,air,lateair,air20,atlas1,atlas2
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.90.0.jar measurements/new --suites stroll,normal,repeatfire,seam,packfire,packnether,slowfire,slownether,chase,road,hills,air,lateair,air20,atlas1,atlas2,nojump,nowalk,legacy,budget
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.89.0.jar measurements/old --suites throat,chicane,wildheat,natureheat,corner,midcorner,descent,litter,sideflow,wateredge,dryedge,takeoff
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.90.0.jar measurements/new --suites throat,chicane,wildheat,natureheat,corner,midcorner,descent,litter,sideflow,wateredge,dryedge,takeoff
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.89.0.jar measurements/old --suites verifyland,verifyheat,wave,rims,sparks,lipfire,pawtest,airbank
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.90.0.jar measurements/new --suites verifyland,verifyheat,wave,rims,sparks,lipfire,pawtest,airbank
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.89.0.jar measurements/old --suites packhead1616,packhead1696,packhead1776,packhead1856,walkflow,walkflow10200,walkflow11200,walkflow9200,walkpace10200,walkpace11200,walkpace8200,walkpace9200
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.90.0.jar measurements/new --suites packhead1616,packhead1696,packhead1776,packhead1856,walkflow,walkflow10200,walkflow11200,walkflow9200,walkpace10200,walkpace11200,walkpace8200,walkpace9200
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.89.0.jar measurements/old --suites ditch,windbank,woodbank,gully228,crosswind,twice,approach,lastbank,idle,defense,sticky,raised234,raised257,shields
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.90.0.jar measurements/new --suites ditch,windbank,woodbank,gully228,crosswind,twice,approach,lastbank,idle,defense,sticky,raised234,raised257,shields
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.89.0.jar measurements/old --suites drystep,drycrest,walknormal,road20,timing
python -B tests/paper/field/terrain.py PAPER releases/TrailFang-3.90.0.jar measurements/new --suites drystep,drycrest,walknormal,road20,timing
python -B tests/results/3.90.0/compare.py --collect measurements/old measurements/new --controls --out measurements/report
python -B tests/results/3.90.0/view.py --collect measurements/old measurements/new --data measurements/report --output measurements/report/terrain.html
```

`summary.csv`에서 피해·접촉·사망·순간이동 등은 해당 현상이 한 번 이상 있었던 판 수입니다. `damage`는 대표 늑대의 피해 합계, `events`는 확산 이벤트 합계입니다. `stroll`에서 `passed`는 접근한 판을 뜻합니다. 전체 집계에서 비교군과 설정을 바꾼 대조군은 구분해야 합니다.

`timing.csv.gz`는 같은 코스를 8개 레인에서 동시에 진행한 틱 단위 측정입니다. 무리 코스에서는 늑대가 총 24마리입니다. [관측기](../../paper/field/probe/TickCost.java)는 다음 틱 시작 때 방금 완료된 틱을 읽습니다. 140번째에 코스를 닫으므로 코스당 1~139틱을 측정합니다. 버전별로 10개 코스 × 4주기 × 139틱이며, `cost.csv`는 첫 주기를 제외한 4,170틱씩을 비교합니다. AI 시간은 플러그인의 관측 범위에 해당하며, 서버 틱에는 전체 게임과 시험 코드도 포함됩니다. 가속 환경의 단일 PC 측정이므로 다른 서버의 TPS를 보장하지 않습니다.

별도 [장거리 추종 기록](adventure.csv)은 각 버전에서 아래 세 명령을 세 번씩 실행합니다. `JAR`과 `OUT`은 위의 각 버전 JAR과 결과 폴더로, 끝의 `1`은 실행 차수 1~3으로 바꿉니다. 위 `compare.py --collect` 명령에 `--adventure`를 추가하면 함께 수집합니다.

```sh
python -B tests/paper/field/run.py PAPER JAR OUT/run-ROUGH-1 ROUGH --adventure --trace
python -B tests/paper/field/run.py PAPER JAR OUT/run-BUMPS-1 BUMPS,HILL --adventure --trace
python -B tests/paper/field/run.py PAPER JAR OUT/run-FLAT-1 FLAT --adventure --trace
```

[장거리 관측](../../paper/adventure/probe/AdventureProbe.java)은 40틱을 넘기고 주인과 6칸 넘게 떨어져 있으며 x가 110보다 작은 동안의 수평 변위를 측정합니다. 옆걸음과 순간이동이 섞일 수 있으므로 전진 속도는 [32칸 시험](road.csv)에서 확인하세요.

## 양동이로 직접 겨눈 경우

[전투 시험](../../paper/duel/PressureChecks.java)에서 상대가 가장 가까운 늑대의 위치를 조준하고 3틱 뒤 실제로 바닥에 닿는 시선과 설치 이벤트를 확인해 용암을 놓습니다. 23틱 주기로 시도하고 8틱 뒤 걷어 갑니다. 190틱부터는 양동이 공격을 멈추고 310틱까지 관측합니다. `pour`는 평지, `splash`는 뒤쪽에 얕은 물이 있는 지형, `bluff`는 겨누기만 한 대조군입니다. 네 마리가 전투에 참여합니다.

[판별 기록](bucket.csv)에서 `pours`는 실제 설치 횟수, `lava`와 `burn`은 네 마리의 용암과 지속 연소 피해 이벤트 합계입니다. `burning`은 5~189틱 사이에 불붙은 늑대 수를 매 틱 더한 값입니다. `bites`는 물기 횟수입니다. 조준이 빗나가면 설치하지 않으므로 판마다 노출 횟수가 다릅니다. 자연 확산 시험과 별도로 실행합니다. 아래 명령을 실행하고 `compare.py --collect`에 `--buckets measurements/bucket-old measurements/bucket-new`를 추가합니다.

```sh
python -B tests/paper/duel/run.py PAPER releases/TrailFang-3.89.0.jar measurements/bucket-old --pressure --repeat 12 --scenes pour,splash,bluff --bucket-follow
python -B tests/paper/duel/run.py PAPER releases/TrailFang-3.90.0.jar measurements/bucket-new --pressure --repeat 12 --scenes pour,splash,bluff --bucket-follow
```
