# 기존 대련과 경비 동작 재검사

[검사 도구](check.py)는 3.90.0과 3.90.1의 시험 항목, 역할, 반복 번호를 대조합니다. 각 버전의 점검 범위는 다음과 같습니다.

| 묶음 | 수 | 확인 항목 |
|---|---:|---|
| [대련 코스](../../../paper/duel/run.py) | 2,398행 | 물, 문, 거미줄, 꿀 블록, 추격과 회복, 엄호, 낙차, 경비, 주인 의도와 방패 전환 등을 50개 묶음으로 나눕니다. 가시성·전환·제한 검사도 포함합니다. |
| [6·12마리 협동](../../../paper/duel/concert.py) | 284행 | 물길, 마그마, 문, 근접전 등에서 일반·치명 전투를 구분하고 공격, 피격, 휩쓸기와 남은 마릿수를 비교합니다. |
| [경비 출동](../../../paper/watch/revenge.py) | 32행 | 일반·야성 각각 16종입니다. 출동, 복귀, 적대 기억, 은폐, 재접근, 강한 장비와 원거리 추격을 검사합니다. |

## 해석

- 파일에서 `base`는 3.90.0, `candidate`는 3.90.1입니다. 협동 시험의 `new`와 `off`는 **각 버전 안의 협동 설정**입니다. 모든 장비 조합에 두 설정이 있는 것은 아닙니다. `long`에는 처치 승패가 없습니다. 체력으로 승부를 가리는 다른 묶음은 늑대 승리, 상대 승리와 미결을 구분합니다.
- `pairs.csv`의 `base`와 `candidate`는 각 수치의 합입니다. `up`과 `down`은 수치가 증가하거나 줄어든 쌍입니다. 같은 지형과 역할에서 반복한 결과이며 행마다 독립된 야생 지형을 뜻하지 않습니다.
- `evidence`에 서버 로그와 원본 표의 SHA-256, 각 묶음의 행 수를 보관했습니다. 대련의 물기 거리 검사에서 `far`는 허용 거리를 넘긴 횟수이고 `beyond`는 비교 기준인 바닐라 사거리와의 차이입니다. 벽 너머 물기와 18틱 미만 재타격은 별도 코스로 검사합니다.
- 경비 출동 항목의 통과 여부는 [검사 조건](../../../paper/watch/checks.py)과 시나리오의 기대 범위에 따릅니다. 실제 상대의 시야, 장비와 교전 이력에 따라 출동 마릿수는 달라질 수 있습니다.

## 확인과 재실행

저장소 루트에서 `python -B tests/results/3.90.1/checks/check.py`를 실행하면 저장된 압축 기록을 읽어 표를 만듭니다. 새 전투는 [시험 서버 준비](../../../paper/README.md)를 마치고 비어 있는 실험 전용 경로에서 돌리세요. 임시 경로와 기존 기록은 분리합니다.

```powershell
$check = 'tests/results/3.90.1/checks/check.py'
$paper = 'C:/paper-test'
$tmp = 'C:/trailfang-trial/checks'
foreach ($label in 'base','candidate') {
    $v = if ($label -eq 'base') { '3.90.0' } else { '3.90.1' }
    python -Bu $check --label $label --paper $paper --jar "releases/TrailFang-$v.jar" --run "$tmp/$label" --out "$tmp/saved" --jobs 1
}
python -B $check --out "$tmp/saved"
```
