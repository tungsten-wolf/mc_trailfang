# 경비 알림과 낭떠러지 확인

실제 Paper에서 배포 JAR의 행동을 처음부터 끝까지 따라가며 확인합니다. 한 번 구동한 Paper 폴더가 필요합니다. 임시 폴더에 평지 월드를 만들고, `127.0.0.1`과 화이트리스트로 실행한 뒤 스스로 종료합니다. 각각 1분 안에 끝납니다.

```text
bash tests/paper/watch/run.sh PAPER_DIR releases/TrailFang-3.57.0.jar watch.log
bash tests/paper/watch/run.sh PAPER_DIR releases/TrailFang-3.57.0.jar edge.log EdgeProbe
bash tests/paper/watch/run.sh PAPER_DIR releases/TrailFang-3.68.0.jar seat.log SeatProbe
```

`PROBE ok`와 `PROBE FAIL`로 결과를 보여 주고, 하나라도 틀리면 종료 코드가 1입니다. 인터넷이 막힌 환경에서 나오는 Mojang과 Paper 접속 오류는 무시해도 됩니다.

- **`WatchProbe`**: 주인이 없는 집에 가짜 손님이 옵니다. 경고하고, 물고, 늑대가 죽습니다. 주인이 접속해 다가오면 놓친 사망 메시지의 순서, 웅크렸을 때의 침묵, 주인과 그 자리를 차례로 보는 시선, 으르렁거림과 낑낑거림의 횟수, `/tf wolves`의 목록을 봅니다. 채팅에 다른 글이 나오지 않는지도 확인합니다.
- **`EdgeProbe`**: 용암, 절벽, 평지에서 야생 늑대와 길들인 늑대를 똑같이 때립니다. 떨어지는 횟수가 같고 공중에 멈추지 않아야 합니다. 3.56.0으로 실행하면 두 항목 모두 실패합니다.
- **`SeatProbe`**: 주인이 앉은 늑대를 때립니다. 넉백 저항, 연속 공격, 웅크린 공격, 턱, 벽, 마그마를 나누어 봅니다. 밀려난 곳에 그대로 앉아 있어야 하고, 주인이 아닌 힘에 밀리면 원래 자리로 돌아가야 합니다.
- **`PushProbe`**: 낯선 사람이 앉은 경비를 밀거나, 자리에 버티고 서거나, 물에 빠뜨립니다. 경비는 제자리로 돌아와야 하고, 여러 번 민 사람의 평판만 떨어져야 합니다. `FOLLOW`와 `RESCUE`는 물에 있는 주인에게 가는 늑대가 뛰어드는지 봅니다. `JAVA_TOOL_OPTIONS="-Drate=200 -Dkinds=RESCUE,RESCUE -Dtrace=true"`처럼 속도와 장면을 고르고 0.25초마다 자리를 적게 할 수 있습니다.
- **`SquadProbe`**: 나란히 앉은 경비가 한 팀으로 움직이는지 봅니다. 벽 뒤의 팀원, 집을 부수는 손님, 길게 늘어앉은 팀, 두 방향의 적, 달아나는 적, 두 팀, 멀리 떨어진 두 마리를 나누어 봅니다. 3.67.1로 실행하면 여섯 장면이 실패합니다. `JAVA_TOOL_OPTIONS="-Dkinds=HOME -Dtrace=true"`로 장면을 고르고 자리를 적습니다.
- **`BoatProbe`**: 빈 보트, 상자 보트, 뗏목을 늑대 위에 놓습니다. 길들인 늑대는 앉아 있고 주인이 가까울 때만 타야 하고, 탄 채로 일으키면 내려야 합니다. 배를 저어 65칸을 가는 주인을 서 있는 늑대가 따라오는지, 태워 간 경비가 내린 곳에 앉아 있는지도 봅니다. 3.68.0으로 실행하면 세 장면이 실패합니다.
- **`WildProbe`**: 야성(`personality.wild`)을 켠 경비의 사냥, 적이 왔을 때 멈추기, 잃은 수만큼의 번식과 자리 잇기, 주인이 죽인 늑대, 다른 누구도 불러 두지 않은 청크에서의 사냥을 봅니다. `JAVA_TOOL_OPTIONS="-Dwild=false"`로 실행하면 아무 일도 일어나지 않아야 합니다. `"-Dkinds=FLEE"`는 이길 수 없는 상대에게서 도망쳐 숨고, 들켜서 옮기고, 수를 늘려 돌아와 싸우는 장면입니다. 새끼의 성장과 번식 대기 시간은 줄였습니다. `-Dgear=netherite`(늑대 갑옷), `-Dfoe=DIAMOND -Dfoe-protection=2`(상대 갑옷), `-Dmost=16`(`max-pack`)으로 필요한 수가 어떻게 바뀌는지 볼 수 있습니다. 기본값이 아닐 때는 돌아오기 전에 끝나 `FAIL`로 나올 수 있습니다.
- **`GearProbe`**: 갑옷 일곱 가지를 입은 늑대를 죽을 때까지 때리고, 실제 횟수를 `Might`가 예상한 횟수와 비교합니다.
- **`TemperamentProbe`**: 집에 머무는 손님, 블록을 부수는 손님, 주인을 때리는 플레이어를 `JAVA_TOOL_OPTIONS="-Dtemper=lenient"`, `normal`, `exclusive`로 비교합니다.

손님과 주인은 네트워크 없이 만든 서버 플레이어(`Fake`)입니다. 실제 클라이언트에서 보이는 모습은 확인하지 않습니다.
