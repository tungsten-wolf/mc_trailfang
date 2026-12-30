# 3.91.1 물가와 절벽 추종 비교

[후보 변경 내역](../../../docs/RELEASE-3.91.1.md) · [미해결 문제와 재현 조건](../../../docs/OPEN-ISSUES-3.91.1.md)

20 TPS 목표로 진행한 돌출된 둑에서 순간이동 없이 탈출한 수는 3.91.0의 72/704에서 704/704로 늘었습니다. 강을 건넌 뒤 주인을 따라가는 코스는 두 버전 모두 528/528이었습니다. 자연 물가 37곳에서 주인과 높이 차까지 2블록 이내로 좁힌 수는 712/814에서 814/814로 늘었지만 재입수한 늑대는 8마리에서 12마리로 늘었습니다.

저장소 루트에서 PowerShell로 완료된 측정값을 확인할 수 있습니다. 같은 무리의 늑대는 서로 밀리므로 독립된 시행으로 보지 않습니다.

```powershell
$r = 'tests/results/3.91.1'
$env:PYTHONPATH = (Resolve-Path tests/results/3.91.0).Path
python -B "$r/banks.py"
python -B "$r/redips.py"
python -B "$r/cape.py" --rate 20
python -B "$r/ford.py" --rate 20
python -B "$r/repeat.py" paper --modes armor trial recall rims climb
foreach ($arm in 'retire','repeat','look','split','pair','wide','both','low') {
    python -B "$r/exits.py" --arm $arm --details
}
```

`retire`와 `repeat`는 설치 후보의 반복 측정입니다. 다른 출구 선택 실험은 설치 후보에 포함하지 않았습니다. 전체 검증과 통합 재생기는 아직 수집되지 않은 조건까지 요구합니다. 중단된 실험의 빈 기록은 실패나 성공으로 집계하지 않았습니다.
