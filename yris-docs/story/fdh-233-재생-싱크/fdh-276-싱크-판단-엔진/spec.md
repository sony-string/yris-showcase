# Spec: 같이보기 재생 싱크 — 싱크 판단 엔진 (sync-engine)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-233-sync-engine |
| 도메인 | FE |
| 목적 | 확장 사이드 패널에서 싱크 상태를 받아 기준 위치를 셈하고, 넷플릭스 탭 명령·방장 보고·싱크 바 화면 모델을 만드는 화면 없는 모듈의 구현 명세 |
| 작성자 | 김영표 (BE / 확장, JIRA FDH-276) |
| 선행 문서 | PRD-FDH-233 (Approved) · ARCH-FDH-233 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-12 |

> 참조
> - `ARCH §n`·`LD-n` =
>   [architecture.md](../architecture.md)
> - `FR-n`·`US-n`·`SC-n` = [prd.md](../prd.md)
> - `SD-n` = [decision.md](../decision.md)
> - 「계약 n-m」 = [같이보기 공통 인터페이스 계약][c].
>   B 소유 6-2·6-3은 ARCH §5.2~§5.4 모양을 따름
> - 「sync-api」·「sync-bar」 = 같은 스토리의
>   SPEC-FDH-233-sync-api(FDH-274),
>   sync-bar(FDH-277)
> - 「ARCH-FDH-234 §n」·「FDH-234 SD-n」 = FDH-234
>   스토리의 ARCH·장부·SPEC
> - FDH-234 슬라이스: 「골격」 ext-shell(FDH-270),
>   「ext-handoff」(FDH-271),
>   「ext-connection」(FDH-278),
>   「ext-player」(FDH-280), 「ext-room」(FDH-281)
> - §4 케이스 표의 `#`는 이 문서 로컬 번호
> - 정본: 방송·REST·보고 모양은 ARCH §5.1~§5.3, 넷플릭스
>   탭 메시지는 ARCH-FDH-234 §5.6, 판단 규칙은 ARCH §5.6.

[c]:
../../../context/cowatch/interface-contract.html

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-extension` 사이드 패널의 화면 없는
  모듈(ARCH §3 Frontend의 engine 몫)
  - `SyncStore` · `SyncEngine` · `HostReporter`(방장
    보고·첫 보고 맞춤·「다음 화」 열기) ·
    `PlayerBridge`(ARCH-FDH-234 §5.6 메시지 주고받기와 탭
    열기)
  - 받는 기능(포트) `SyncTransport` · `RoomContext` ·
    `PlayerChannel`(§3.4·§6)
  - 화면 모델 `SyncView`와 동작 함수(§3.5). sync-bar는 계산 없이
    그림
- 이 슬라이스가 하지 않는 것(엔진은 포트로 받기만 함)
  - 연결·구독·재접속·「다시 연결」과 메시지 나눠 주기:
    ext-connection(FDH-234 SD-22)
  - 방 상태(방장 접속 칸 포함, SD-31)와 방 닫기, 강퇴 안내·방 종료
    띠·어댑터 떼기(`player/detach`): ext-room(FDH-234
    SD-20·SD-23)
  - 연 방 목록·입장 스냅샷·탭 통로 `playerChannel`: 골격. 탭
    열기(`room/open-tab`): ext-handoff
  - 플레이어 읽기·명령 구현, 넷플릭스 화면 안 회차 바꾸기 막기(FDH-234
    SD-21): ext-player
  - 화면·문구: sync-bar
  - 반영 속도 보고: 후속(LD-8)
- 도메인: FE
- 연결
  - PRD: FR-1~FR-7, FR-10, FR-11, FR-13~FR-15,
    SC-1, SC-4~SC-7
  - ARCH: §3 Frontend, §4.3, §5.1~§5.6, §7, §9,
    §11, LD-3, LD-5~LD-7, LD-10, LD-12~LD-15
  - 장부: SD-3~SD-5, SD-8, SD-13~SD-15, SD-17,
    SD-18, SD-22, SD-24~SD-35, SD-38
  - 계약: 1-4, 4-1, 4-2, 4-4, 6-1, 6-2, 6-3
  - FDH-234: SD-18, SD-20~24, SD-27, ARCH-FDH-234
    §5.3, §5.5, §5.6, §5.8, LD-11, LD-13, LD-14
- 착수 조건: 골격(FDH-270) 위에 만듦.
  ext-connection·ext-player·ext-room 전에는 가짜 포트로 U
  케이스를 돌림(ARCH §11).
- 상태 관리: 엔진은 프레임워크 없는 순수 모듈. 화면에는 Zustand 스토어
  하나로 `SyncView`만 내보냄.

## 2. 동작 명세 (Behavior Spec — EARS)

표기

| 말 | 뜻 |
|---|---|
| `ref(now)` · `my(now)` · `diff` | 기준 위치 · 내 위치(§5) · `my − ref` |
| P | 방 `positionMs` |
| 맞는 영상 | 탭 보고의 `netflixVideoId`가 방 `ott.videoId`와 같음 |
| 연결 중 | 그 방 연결 값(방 상태 `connection`)이 `ready` |
| 지금 방 | 패널에 보이는 방(`getRooms()`에서 `visible`인 줄). 실제 패널에선 그 패널이 연 방 하나이고 다른 탭을 볼 때도 같음(FDH-234 SD-22, SD-34) |
| 패널 숨음 | 패널 문서 `visibilityState`가 `hidden`(§3.4 `PanelVisibility`, 실측 전 추정 신호) |
| 전체 맞춤 | §5 절차 |
| 방 상태 | ext-room `RoomState`(FDH-234 SD-23) |
| 방장 · 참가자 | 방 상태 `amHost` 참 · 거짓 |
| 재생 상태 | 방 `status`(준비중·재생·중지·버퍼링·광고, SD-22·SD-26) |
| 방이 흐름 | 두 상태 모두에 있는 `playing`이 참 |
| 위치 상태 · 전체 상태 | 스냅샷 `sync` 여섯 칸 · 방송 payload와 조회 응답(§3.2, SD-17) |
| 본 바뀜 | 엔진이 이미 반영한 `changeVersion`(§5) |
| 보고 중 | 첫 보고 맞춤을 마친 방장(`host.phase` `reporting`) |
| 도착 | 첫 보고 맞춤 중 맞는 영상 보고가 위치 `ref(now)` ±1,000ms 안이고 재생 여부가 방과 같음(광고 중 보고 제외) |

### 요구사항: 상태 받기 (→FR-1, LD-6, LD-10)
- WHEN `sync.state`
  방송(`onMessage(roomId, 'sync')`)이나
  `GET /v1/rooms/{roomId}/sync` 응답이 오면, THE SYSTEM
  SHALL §3.2 `SyncStateFull`로 검사하고 도착한
  `performance.now()`를 받은 순간으로 그 방 `SyncStore`에
  넘김.
- WHEN `onRoomSnapshot` 이벤트의 `sync`가 오면, THE
  SYSTEM SHALL §3.2 `SyncPosition`으로 검사하고 이벤트의
  `receivedAtMs`를 받은 순간으로 넘김. 재생 상태와 방장 보고 칸은 조회
  응답·방송으로 받음(SD-17).
- IF 검사에 실패하면(`status`가 다섯 값 밖인 것 포함), THEN THE
  SYSTEM SHALL 그 메시지를 통째로 버리고 이전 상태를 둠.
- IF 스냅샷 `sync`가 `SyncPosition` 검사에 실패하면, THEN THE
  SYSTEM SHALL 스냅샷은 버리지 않고 `sync` null로 보고 이유별 조회
  규칙을 따름. `watch`·`resubscribed`·`rejoined`는 조회를 한
  번 부르고(「입장·재연결 맞춤」), `requested`는 아무것도 하지 않음.
- IF `syncVersion`이 가진 값보다 작으면, THEN THE SYSTEM
  SHALL 상태를 버림.
- THE SYSTEM SHALL 출처와 무관하게 큰 `syncVersion`을
  따름(`stub` 프로파일도 같음, §8).
- WHEN 같은 `syncVersion`이 다시 오면, THE SYSTEM SHALL
  기준을 바꾸지 않음. 전체 칸이 비어 있고 전체 상태가 왔으면 그 칸만 채우고,
  채운 상태는 더 큰 버전처럼 「방송 적용」대로 함(케이스 119).
- WHEN 더 큰 `syncVersion`이 오면, THE SYSTEM SHALL 위치가
  뒤로 가거나 회차가 앞 회차로 돌아가도 받아들임.
- WHEN 가진 것보다 큰 `syncVersion`의 위치 상태가 오면, THE
  SYSTEM SHALL 기준을 바꾸고 전체 칸을 비운 뒤 `GET …/sync`를 한
  번 부름. 재연결 스냅샷의 조회는 「입장·재연결 맞춤」 규칙을 따르고, 스냅샷 하나로
  부르는 조회는 많아야 한 번. 전체 칸은 처음 받은 같은 버전 이상의 전체 상태로
  채움(그 사이 §3.5 `room` null). 조회가 실패하면 다시 부르지 않음.
- THE SYSTEM SHALL `ref(now)`를 `basePositionMs`에
  흐른 시간(`playing`이면 `now − baseAtMs`, 아니면 0)을 더해
  셈하고, PC 시계·`referenceAt`·봉투 `at`은 쓰지 않음.

### 요구사항: 판단하는 방 (→FR-1, SD-27, FDH-234 SD-22)
- 지금 방이 아닌 방에 대한 이 문서의 규칙과 케이스는 엔진을
  따로 시험하는 단위 동작
- THE SYSTEM SHALL `getRooms()`의 방마다 엔진 하나를 두고,
  판단·탭 명령·방장 보고는 지금 방에만 함.
- WHILE 방이 연 방 목록에 있지만 지금 방이 아니면, THE SYSTEM SHALL
  상태만 받고 그 방 탭에 명령하지 않으며 방장이어도 보고하지 않음. 다시
  지금 방이 되면 참가자는 「입장·재연결 맞춤」, 방장은 「첫 보고 맞춤」대로 맞춤.

### 요구사항: 입장·재연결 맞춤 (→FR-1, US-3.1, SD-14)
- WHEN 입장·재연결·지금 방이 됨 뒤 상태와 첫 탭 보고가 모두 있으면, THE
  SYSTEM SHALL 버튼 없이 전체 맞춤을 하고 맞는 영상에서 맞춤을 마친 때
  `alignedAtMs`를 남김. 위치 상태만 있어도 맞춤. 방장은 이 맞춤을
  「첫 보고 맞춤」으로 함.
- THE SYSTEM SHALL `alignedAtMs`를 입장·재연결·지금 방이 됨 뒤
  처음으로 §5 전체 맞춤 4단계에 이른 맞춤에만 남김. 그 맞춤이 링크 없음이나
  「다음 화 대기중」으로 끝나면 다음 입장·재연결·지금 방이 됨까지 남기지 않음.
- WHEN `onRoomSnapshot`이 `watch`로 오면, THE SYSTEM
  SHALL `sync`가 null이어도 `GET …/sync`를 한 번 부름. 실패하면
  다시 부르지 않고 다음 방송을 기다림.
- WHEN `onRoomSnapshot`이
  `resubscribed`·`rejoined`로 오면, THE SYSTEM SHALL
  `sync`가 null이어도 `GET …/sync`를 한 번 부름. 그 재연결에서
  5,000ms 상한 조회를 이미 불렀거나 실패했으면 다시 부르지 않음.
- WHILE 연결이 끊긴 뒤 다시 연결 중이 되었지만 재연결 맞춤 상태를 아직 받지
  못했으면, THE SYSTEM SHALL 끊긴 동안과 같이 차이 판정·앞섬 되돌림·방송
  적용·전체 맞춤·방장 보고를 멈춤. 그사이 온 방송과 `requested` 스냅샷은
  상태만 받음(큰 버전 `requested`의 조회 1회는 부름). 재연결 맞춤 상태는
  `sync`가 있는 재연결 스냅샷이고, 스냅샷 `sync`가 null이거나 상한 조회를
  불렀으면 그 뒤 처음 받은 상태(낡은 버전 제외)(SD-14).
- WHEN 재연결 스냅샷에 `sync`가 있으면, THE SYSTEM SHALL 같은
  버전이어도 그 `sync`로 전체 맞춤을 함. 뒤에 온 조회 응답은 같은 버전이면 명령
  없이 전체 칸만 채우고, 새 버전이면 「방송 적용」대로 함.
- WHEN 그 스냅샷의 `sync`가 null이면, THE SYSTEM SHALL 그 뒤
  처음 받은 상태(조회 응답·방송 중 먼저 온 것)로 전체 맞춤을 함.
- WHEN 연결 중이 된 뒤 5,000ms 안에 재연결 스냅샷이 없으면, THE
  SYSTEM SHALL `GET …/sync`를 한 번 부르고 그 뒤 처음 받은
  상태(조회 응답·늦은 재연결 스냅샷·방송 중 먼저 온 것)로 전체 맞춤을 한 번 함.
  뒤에 온 조회 응답·스냅샷은 새 버전일 때만 「방송 적용」대로 하고,
  `alignedAtMs`와 방장 `newhost` 보고를 다시 내지 않으며, 그 스냅샷
  때문에 조회를 다시 부르지 않음.
- IF 재연결 맞춤 상태를 기다리는 중 다시 끊기면, THEN THE SYSTEM
  SHALL 5,000ms를 다음에 연결 중이 된 때부터 다시 셈. 끊긴 동안에는 세지
  않음.
- WHILE 연결 중이 아니면, THE SYSTEM SHALL 차이 판정·앞섬
  되돌림·방송 적용·방장 보고를 멈추고 마지막 화면 값을 둠.

### 요구사항: 방송 적용 (→FR-2, FR-4, SD-13, LD-6)
- WHILE 방장이면, THE SYSTEM SHALL 받은 상태로 기준·화면 값만 고치고
  탭 명령을 내지 않음. 예외는 「첫 보고 맞춤」(LD-14)과 「회차 끝 대기」.
- WHEN 참가자가 더 큰 버전을 받으면, THE SYSTEM SHALL §5
  「적용 표」대로 명령함. 넷플릭스 명령은 `changeVersion`이 본
  바뀜보다 클 때, 방 회차가 바뀔 때, 입장·재연결 맞춤 상태일 때만
  냄(LD-6).
- WHEN 멈춘 위치 규칙이 걸리고 `my(now) > P`이면, THE SYSTEM
  SHALL 폭과 무관하게 `player/pause`와 `player/seek(P)`를
  보냄.
- WHEN 멈춘 위치 규칙이 걸리고 `my(now) ≤ P`이면, THE SYSTEM
  SHALL 플레이어 상태를 바꾸지 않음. P에서 멈추는 것은 「앞섬 되돌림」 셋째 줄.
- WHEN 더 큰 버전을 받거나 비어 있던 전체 칸을 같은 버전으로 채웠는데
  `completed`가 참이면, THE SYSTEM SHALL 참가자 플레이어가 재생
  중이면 `player/pause`를 보내고 그 방 판단과 방장 보고를 멈춤.

### 요구사항: 앞섬 되돌림 (→FR-13, SD-13)
- WHEN 참가자의 맞는 영상 보고에서 `diff > 5000`이면, THE SYSTEM
  SHALL 방이 흐르면 `player/seek(ref(now))`를, 아니면
  `player/pause`와 `player/seek(P)`를 보내고
  `aheadCorrectedAtMs`를 남김. 서버에는 보내지 않음.
- IF `diff ≤ 5000`이면, THEN THE SYSTEM SHALL 되돌리지
  않음.
- WHILE 방이 흐르지 않으면(준비중·중지·버퍼링·광고), THE SYSTEM
  SHALL 참가자 보고가 재생 중이고 위치 ≥ P일 때 `player/pause`와
  `player/seek(P)`를 보냄.

### 요구사항: 차이와 「동기화」 (→FR-5, US-3.2, SD-4)
- WHEN 참가자의 맞는 영상 보고가 오면, THE SYSTEM SHALL
  `diff < −3000`이면 `syncNeeded`를 켜고
  `diff ≥ −3000`이면 끔.
- THE SYSTEM SHALL 버퍼링으로 위치가 멈춘 보고도 판정하고, 안정
  구간(§5)의 보고는 판정하지 않음.
- WHEN 「동기화」(`resync()`)가 불리면, THE SYSTEM SHALL 1초
  안이어도 seek하는 전체 맞춤을 하고 `syncing`을 켬.
- WHEN `syncing` 중 보고의 `|diff| ≤ 1000`이 되거나
  5,000ms가 지나면, THE SYSTEM SHALL `syncing`을 끔.
- THE SYSTEM SHALL 방장에게는 `diffMs` null,
  `syncNeeded`·`syncing` 거짓으로 두고 `resync()`를
  무시함(SD-4).

### 요구사항: 회차 끝 대기 (→FR-7, US-4.3, SD-33)
- 선 = 그 탭 보고의 `durationMs − 1000`
- WHILE 지금 방이고 전체 칸을 받았고 종료 회차가 아니고 맞는
  영상이고 광고 중이 아니고 보고 위치 ≥ 선이면(참가자는
  `diff ≤ 5000`일 때만), THE SYSTEM SHALL 그 탭을
  붙잡힘으로 봄.
- WHILE 붙잡힘이면, THE SYSTEM SHALL 재생 중 보고마다
  `player/pause`를 보내고 `player/play`는 내지 않음. 멈춘
  위치 규칙도 P ≥ 선이면 되감지 않음. 방장이 다시 멈춘 재생
  보고는 보고 묶음에 넣지 않음(케이스 179).
- THE SYSTEM SHALL 참가자 보고를 안정 구간 → 앞섬 되돌림 →
  끝 대기 → 멈춘 방 되돌림(「앞섬 되돌림」 셋째 줄) 순으로 봄.
- WHILE 참가자이고, 붙잡혔거나 맞는 영상 보고에서 `ended`가
  참이고 `ref(now) ≥ durationMs`이면(회차 무관), THE
  SYSTEM SHALL `waitingNext`를 참으로 둠. 남은 시간은
  내지 않고 차이 판정은 하지 않음.
- WHEN 첫 보고 맞춤 중 붙잡힌 멈춤 보고가 기준 ±1,000
  안이거나 기준이 선 이상이면, THE SYSTEM SHALL 방이 흘러도
  도착으로 봄.

### 요구사항: 「다음 화」 (→FR-7, US-4.2, SD-30, SD-38, SD-40)
- WHILE 보고 중이고 종료 회차가 아니고(`finalEpisode` 거짓) 맞는
  영상이고 `durationMs > 0`이고 `my(now) ≥ nextAtMs`(=
  `durationMs × 0.9`)이면, THE SYSTEM SHALL
  `host.canNext`를 참으로 둠. 종료 회차는 `nextAtMs` null.
- WHILE 종료 회차이고 완료 전이고 맞는 영상이고
  `my(now) ≥ durationMs × 0.9`이면, THE SYSTEM SHALL
  방장·참가자 모두 `finalNearEnd`를 참으로 둠(SD-35).
- WHEN `nextEpisode()`가 불리고 `canNext`가 참이면, THE
  SYSTEM SHALL 받은 방 스냅샷의 `anime.cowatchTitleId`로
  `GET /v1/cowatch/titles/{cowatchTitleId}`를 한 번
  부름(계약 6-1 「확장 회차 이동」). 응답 전에 다시 불려도 더 부르지 않고,
  작품 ID를 모르면 아무것도 하지 않음.
- WHEN 탭 메시지 `player/next-pressed`(방장이 누른 넷플릭스 「다음 화」
  버튼, ARCH-FDH-234 §5.6)를 받으면, THE SYSTEM SHALL `canNext`가 참일
  때만 `nextEpisode()`가 불린 것과 같이 함. 거짓이면(참가자 포함)
  명령·보고·화면 모델 변화 없이 버리고 안내도 띄우지 않음(SD-38).
- WHEN 그 응답이 보고 중에 오면, THE SYSTEM SHALL 시즌·화 순서에서
  방 회차 다음이고 `urlStatus`가 `OK`이고
  `netflixVideoId`·`netflixUrl`이 있는 첫 회차를 골라
  `open-tab`(그 `netflixUrl`)을 내고 그 회차를 연 회차로
  10,000ms 기억함. 고를 회차가 없거나 조회가 실패하면 아무것도 하지 않음.
- WHEN 연 회차를 기억하는 동안 탭 보고의 영상이 그 회차
  `netflixVideoId`가 되면, THE SYSTEM SHALL 시작 맞춤에
  들어가고, 그 보고가 광고 중이거나 위치가 1,000 이하이면
  `cause: episode` 보고를 한 번 보냄(§3.3). 그 뒤 방 회차가 그
  회차로 바뀐 방송을 받을 때까지 다른 보고는 내지 않음.
- WHILE 시작 맞춤 중이면(연 회차 영상이 온 뒤 도착 전),
  THE SYSTEM SHALL 광고 아닌 보고의 위치가 1,000을 넘으면
  `player/seek(0)`을 보내고 그 보고를 방장 보고에 쓰지 않음
  (`episode`·바뀜·`tick` 없음, 기대 위치에 넣지 않음).
  재생 상태 명령은 내지 않음(SD-40).
- WHEN 시작 맞춤 중 광고 아닌 보고가 위치 1,000 이하로
  오면(도착), THE SYSTEM SHALL 시작 맞춤을 끝내고 평소대로
  보고함. `episode` 전이면 그 보고 위치로 한 번 보냄.
  광고 중 보고는 도착으로 보지 않음.
- IF `player/seek(0)` 뒤 2,000ms 안에 도착하지 않으면,
  THEN THE SYSTEM SHALL `player/seek(0)`을 다시 보냄.
  광고 중 보고 동안은 세지 않고, 다시 보내기는 5회까지.
  5회 다시 보낸 뒤 2,000ms 안에도 도착하지 않으면 시작
  맞춤을 끝내고 그때 위치로 평소대로 보고함(`episode` 전이면
  `episode`, 케이스 196).
- IF 10,000ms 안에 그 영상이 오지 않거나, `episode` 보고 뒤
  10,000ms 안에 방 회차가 바뀌지 않으면, THEN THE SYSTEM SHALL
  연 회차를 잊음. 그 뒤 탭은 다른 회차로 봄. 영상이 온 뒤
  `episode` 전 시작 맞춤 중에는 잊지 않음.
- WHEN 방 회차가 연 회차로 바뀐 방송을 받으면, THE SYSTEM SHALL 첫
  보고 맞춤 없이 보고를 이어 감. 시작 맞춤 중이면 그대로 이어 감.

### 요구사항: 방장 보고 (→FR-3, FR-4, LD-13, SD-24)
- THE SYSTEM SHALL 아래가 모두 참인 동안만 보고함.
  - 방장이고 지금 방
  - 연결 중이고 재연결 맞춤 상태를 받음
  - `completed`가 아니고 방이 닫히지 않음
  - 맞는 영상(「다음 화」로 연 회차 포함)
  - 첫 보고 맞춤을 마침
- WHEN 첫 보고 맞춤이 끝나면, THE SYSTEM SHALL `seq` 1로
  `cause: newhost` 보고를 보내고 그 뒤 보고마다 `seq`를 1씩 올림.
- WHEN 마지막 보고 뒤 n(`reportIntervalMs`)이 지나면, THE
  SYSTEM SHALL `cause: tick` 보고를 보냄. 다음 `tick`은 어떤
  보고든 보낸 때부터 다시 셈.
- WHEN 탭 보고에 바뀜이 생기면, THE SYSTEM SHALL n을 기다리지 않고
  §5 「방장 보고 판정」의 `cause`로 보고함.
- THE SYSTEM SHALL 보고 사이를 250ms 이상 둠. 그 안에 생긴 바뀜은
  250ms가 찬 때 마지막 탭 값으로 한 번만 보냄. 묶음의 `status` 바뀜은
  보낼 때 직전 보고와 견줘 세므로 되돌아왔으면 세지 않음. 셀 바뀜이 없으면
  보내지 않고 `tick`은 예정대로. 둘 이상이면 `episode`가 있으면
  `episode`, 아니면 `seek`로 보냄(케이스 174).
  보고는 많아야 초당 4로 연결당 수신 상한(초당 [비공개], 계약 1-4) 밑.
- WHEN 새 `reportIntervalMs`를 받으면, THE SYSTEM SHALL
  다음 `tick`을 min(원래 예정, 받은 때 + 새 n)으로 다시 잡음. 받은 값은
  [1,000, 60,000]으로 자르고, 받은 적이 없으면 5,000으로 셈.
- THE SYSTEM SHALL 보고 결과를 기다리지 않음. `send` 결과가
  `sent`가 아니거나 서버가 버리거나 오류를 보내도 화면에 띄우지 않고 다시 보내지
  않음. 다음 보고는 예정대로.
- WHEN 방장이 아니게 되거나 보고 조건이 하나라도 거짓이 되면, THE SYSTEM
  SHALL 예약된 `tick`·묶어 둔 바뀜·맞춤·시작 맞춤을 바로 지우고 그 뒤
  보고를 내지 않음.

### 요구사항: 첫 보고 맞춤 (→FR-15, LD-14, SD-28)
- WHEN 방장에게 아래 중 하나가 생기면, THE SYSTEM SHALL 보고를 멈추고
  첫 보고 맞춤을 시작함(`host.phase` `aligning`). 시작할 때 §5
  전체 맞춤 1~4단계를 한 번 함.
  - 방 상태를 받은 뒤 방장이 됨
  - 처음 받은 방 상태에서 방장(입장, SD-15)
  - 재연결 맞춤 상태를 받음(유예 안에 돌아온 방장 포함)
  - 지금 방이 됨
  - 탭이 다시 뜸(`onReady`). 「다음 화」로 연 회차를 기억하는 동안은 뺌
- WHEN 보고·맞춤 중에 탭 영상이 맞는 영상이 아니게 되면(「다음 화」로
  연 회차 제외), THE SYSTEM SHALL 보고를 멈추고 첫 보고 맞춤으로
  돌아감. 방 회차를 다시 열지 않고 맞는 영상이 오면 전체 맞춤 3단계부터 함.
- WHILE 지금 방이 아니거나 연결 중이 아니거나 재연결 맞춤 상태 전이거나 받은
  상태가 없으면, THE SYSTEM SHALL 맞춤을 미룸.
- WHEN 맞춤을 시작한 뒤 도착 보고가 오면, THE SYSTEM SHALL
  `cause: newhost` 보고를 보내고 보고 중이 됨.
- IF 전체 맞춤 4단계에 이른 뒤(낸 명령이 없어도) 2,000ms 안에
  도착하지 않으면, THEN THE SYSTEM SHALL
  `player/seek(ref(now))`와 재생 상태 명령을 다시 보내고 다시 셈.
  광고 중 보고가 오는 동안은 세지 않고, 맞는 영상이 아닌 동안은 다시
  보내지 않음(케이스 175). 다시 보내기는 맞춤 시작이나 3단계부터 한
  맞춤마다 5회까지, 그 뒤에는 명령 없이 도착을 기다림(케이스 187).
- IF 맞는 영상의 광고 중 보고 뒤 처음 온 광고 아닌 보고가 도착이
  아니면, THEN THE SYSTEM SHALL 2,000ms를 기다리지 않고 4단계를
  바로 다시 하고(이동은 ±1,000ms 밖일 때만) 시간과 횟수를 다시
  셈(케이스 186).

### 요구사항: 넷플릭스 잠금 (→FR-3, SD-15, SD-25)
- THE SYSTEM SHALL `player/lock {on: true}`를 보내지
  않음. `{on: false}`는 방 상태를 처음 받을 때와 탭이 준비될
  때(`onReady`)마다 보내고, 방 상태를 받기 전에는 잠금 명령을 내지
  않음(SD-15).
- THE SYSTEM SHALL `player/blocked`는 받아도 쓰지 않음.
- WHEN 방 상태를 받은 뒤 `amHost`가 참이 되면, THE SYSTEM
  SHALL `becameHostAtMs`를 남김. 처음 받은 방 상태의
  `amHost`는 입장으로 보고 남기지 않음(SD-15).

### 요구사항: 참가자 안내 (→FR-10, FR-14, SD-31)
- THE SYSTEM SHALL 참가자의 `notice`를 아래 첫 맞는 것으로 냄.
  방장이면 null.
  1. `host-away`: 방 상태 `hostOnline`이 거짓
  2. `new-host`: 방장 교체 뒤 첫 보고 전(§5 안내 표시
     `awaitingNewHost`)
  3. `host-silent`: 침묵 마감 뒤 다음 보고 전(§5 안내 표시
     `silenced`)
  4. `host-ad`: 방 `status` `AD`
  5. `host-buffering`: 방 `status` `BUFFERING`
- THE SYSTEM SHALL `host-away`의 남은 시간을
  `hostGraceMs − (now − hostAwaySince)`로 냄.
  `hostAwaySince`·`hostGraceMs`를 모르거나 값이 0 이하면
  null(숫자 없이 「곧」).
- WHILE `new-host`·`host-silent`이면, THE SYSTEM
  SHALL 마지막 상태에서 기준을 이어 셈. 안내로 내는 명령은 없음(앞섬
  되돌림·멈춘 방 판정은 그대로).

### 요구사항: 다른 회차·영상·링크 없음 (→FR-11, SD-34)
- WHILE `me.video`가 `match`가 아니면, THE SYSTEM SHALL
  차이·앞섬 판정을 하지 않고 전체 맞춤이 아닌 방송 적용도 하지 않음. 방장은 보고하지
  않음(「다음 화」로 연 회차 제외).
- WHEN 「방 회차로 이동」·「다시 찾기」(`openRoomEpisode()`)가
  불리면, THE SYSTEM SHALL `open-tab`(방 `ott.url`)을
  냄. 짝지은 탭을 앞으로 가져와 회차를 여는 동작은 FDH-234가
  정함(FDH-234 SD-18, ARCH-FDH-234 LD-11).
- WHILE 패널이 숨어 있으면, THE SYSTEM SHALL 전체 맞춤
  2단계의 `open-tab`만 미루고(누른 열기는 바로), 미루는
  동안 옛 회차 탭에 탭 명령을 내지 않고 `waitingNext`는
  거짓.
- WHEN 미룬 뒤 패널이 다시 보이면, THE SYSTEM SHALL 맞춤을
  한 번 해 그때의 방 회차로 `open-tab`을 한 번 냄. 연 뒤
  10,000ms는 다시 열지 않음.
- THE SYSTEM SHALL 같은 회차 맞춤·완료·지금 방이 아니게
  됨·`me.video` none에서 미룸을 지움. 숨은 동안 방 회차가
  탭 회차로 돌아오면 그 맞춤을 바로 하고 보일 때 열지 않음.
- WHEN 영상이 방 영상으로 돌아오면, THE SYSTEM SHALL 참가자는 전체
  맞춤을, 방장은 첫 보고 맞춤을 함.
- IF 방 회차 링크가 없으면(§3.2), THEN THE SYSTEM SHALL
  `room.link`를 `missing`으로 내고 탭을 열지 않음.

### 요구사항: 방 종료·강퇴 (→FR-1, FDH-234 SD-20)
- WHEN ext-room `onRoomClosed`가 그 방의 강퇴·종료를
  알리면(방마다 한 번), THE SYSTEM SHALL 그 방 판단·탭 명령·방장
  보고를 멈추고 `PlayerChannel` 구독을 풀고 `closed`에 이유를 남김.
- WHEN 방이 연 방 목록에서 빠지면, THE SYSTEM
  SHALL 그 방 엔진을 버리고 `PlayerChannel` 구독을 풂.
- IF 빠진 방이 지금 방이고 다른 보이는 방이 없으면, THEN THE SYSTEM
  SHALL 그 목록 알림과 같은 흐름(다음 마이크로태스크 전) 안의
  `onRoomClosed`를 기다림. 닫혔으면(알림보다 먼저 닫힌 경우 포함) 다른
  방이 보일 때까지 그 방 마지막 화면 모델을 지금 방으로 둠(sync-bar §2).
  닫히지 않았으면 그 흐름 뒤 엔진을 버리고, 같은 흐름에서 그 방이 다시
  들어오면 엔진을 새로 만듦.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 모듈 계약 (TypeScript, 프레임워크 무관)

```ts
type Ms = number;                                   // 단조 ms
interface SyncEngine {                              // 방 하나. 순수, 시계 주입
  applyState(p: SyncStateFull, src: 'broadcast' | 'rest', now: Ms): Cmd[];   // 전체 상태(§3.2)
  onPlayer(m: TabToPanel | { type: 'ready' }, now: Ms): Cmd[];   // ready = PlayerChannel.onReady
  onRoom(f: RoomFacts, now: Ms): Cmd[];             // 포트 값이 바뀔 때
  onSnapshot(e: RoomSnapshotEvent, now: Ms): Cmd[];  // 입장·재연결·요청 스냅샷(§3.4). e.sync는 §3.2 SyncPosition
  onTitle(t: TitleEpisodes | null, now: Ms): Cmd[]; // get-title 응답(§3.2), 실패면 null
  setCurrent(v: boolean, now: Ms): Cmd[];
  setPanelVisible(v: boolean, now: Ms): Cmd[];      // 패널 숨음(§3.4 PanelVisibility). 처음 값은 만들 때 옵션 panelVisible(없으면 참)
  act(a: SyncAction, now: Ms): Cmd[];
  tick(now: Ms): Cmd[];
  view(now: Ms): SyncView;
}
type SyncSource = 'broadcast' | 'rest' | 'snapshot';   // §5 적용 표의 출처. snapshot은 onSnapshot으로만
type RoomFacts = { connection: RoomConnection | null; amHost: boolean; hostDisplay: HostDisplay | null;
  hostVersion: number; hostOnline: boolean; hostAwaySince: Ms | null;
  closed: null | 'kicked' | 'ended' };              // 방 상태 사본과 닫힘 이유(§3.4)
type Cmd =
  | { to: 'tab'; msg: PanelToTab }
  | { to: 'server'; body: ReportBody }               // §3.3. x-request-id는 결선이 붙임
  | { to: 'rest'; op: 'get-sync' }
  | { to: 'rest'; op: 'get-title'; cowatchTitleId: number }
  | { to: 'open-tab'; url: string }
  | { to: 'link'; op: 'reconnect' };
type SyncAction =                                  // syncActions(roomId)의 함수와 같은 이름
  | { a: 'resync' } | { a: 'openRoomEpisode' } | { a: 'reconnect' } | { a: 'nextEpisode' };
```

- `SyncController`(결선)
  - 시작할 때 `getRooms()`로 한 번, 그 뒤 `subscribeRooms`가
    알릴 때마다 연 방 목록대로 엔진을 만들고 버림. 지금 방이 빠질 때는 §2
    「방 종료·강퇴」 셋째 줄대로 함.
  - 엔진을 만들 때 그 방의 `onMessage(_, 'sync')`,
    `onRoomSnapshot`, `subscribeRoomState`,
    `onRoomClosed`와 `PlayerChannel.onMessage`,
    `onReady`를 걸고, 지금 방(`visible`)이 바뀌면
    `setCurrent`를 부름. 탭 통로는 엔진을 만든 같은 동기 흐름에서 구독함.
    늦게 구독해도 못 찾음이면 마이크로태스크 뒤 `player/lost`
    1회(ext-shell §2).
  - `onRoomSnapshot`은 지난 이벤트를 다시 주지
    않으므로(ext-connection §3.2, FDH-234 SD-26) 패널
    시작 효과의 맨 앞(ext-room 시작보다 먼저)에서 검.
    `subscribeRooms`는 구독
    프레임을 보내기 전에 알림.
  - 방 상태가 아직 없으면(`getRoomState`가 null) 방 상태 칸을 비운
    `RoomFacts`(`connection`·`hostDisplay` null,
    `amHost` 거짓, `hostVersion` 0, `hostOnline` 참,
    `hostAwaySince` null)로 엔진을 만듦. 엔진은
    `connection`·`hostDisplay` 중 하나라도 값이 있거나
    `amHost`가 참이면 방 상태를 받은 것으로 봄(SD-15).
  - `Cmd` 실행: `get-sync`·`get-title`은 골격
    `apiFetch`, `open-tab`은
    `PlayerChannel.openTab`, `reconnect`는
    `SyncTransport.reconnect`. `get-sync` 응답이 200이
    아니거나 실패하면 엔진에 넘기지 않고 다시 부르지 않음. `get-title`이
    200이 아니거나 실패하거나 §3.2 검사에 맞지 않으면
    `onTitle(null)`.
  - `server`는 `SyncTransport.send`에 방 ID,
    `'sync'`, 본문, `newRequestId()` 값을 넘겨 보냄. 결과는
    엔진에 넘기지 않음. `send`가 형식·크기 위반으로 던지면 경고만 남김.
    `/user/queue/errors`의 싱크 오류는 받지 않음.
  - 250ms 간격 타이머 하나로 모든 엔진의 `tick`을 부름.
  - `PanelVisibility`가 바뀌면 모든 엔진의
    `setPanelVisible`을 부르고, 엔진을 만들 때
    `isVisible()`을 `panelVisible`로 넘김. 포트가 없으면
    늘 보임.
  - 지금 방(닫혀 목록에서 빠졌지만 남겨 둔 방 포함)의 `view`를 Zustand
    `useSyncViewStore`에 씀. 모양은 `{ view }`이고 지금 방이
    없으면 `view` null. `syncActions(roomId)`는 `act`를
    부르는 함수 묶음.

### 3.2 받는 상태 검사 (Zod)

모양은 ARCH §5.2·§5.3, 계약 4-1·6-1·6-2(SD-17).

```ts
const Episode = z.object({ cowatchEpisodeId: z.number().int(),
  season: z.number().int().nullable(), episode: z.number().int().nullable() });
const Ott = z.object({ provider: z.string(), videoId: z.string().nullable(),
  url: z.string().nullable(), urlStatus: z.string() });
const SyncPosition = z.object({                   // 위치 상태: 스냅샷 sync(공유 타입 SyncState 여섯 칸)
  episode: Episode, playing: z.boolean(),
  positionMs: z.number().int().nonnegative(), referenceAt: z.string(),
  syncVersion: z.number().int(), ott: Ott.nullable(),
});
const SyncStateFull = SyncPosition.extend({       // 전체 상태: sync.state payload·GET …/sync 응답
  status: z.enum(['PREPARING', 'PLAYING', 'PAUSED', 'BUFFERING', 'AD']),
  completed: z.boolean(), finalEpisode: z.boolean(),
  changeVersion: z.number().int().nullable(), reportSeq: z.number().int().nullable(),
  reportIntervalMs: z.number().int().positive(), hostReporting: z.boolean(),
  hostGraceMs: z.number().int().nonnegative(), cause: z.string().nullable(),
});
const SnapshotTitle = z.looseObject({             // 방 스냅샷(계약 4-1)에서 작품 ID만
  anime: z.looseObject({ cowatchTitleId: z.number().int() }) });
const TitleEpisodes = z.looseObject({             // GET /v1/cowatch/titles/{id}(계약 6-1)에서 쓰는 칸만
  seasons: z.array(z.looseObject({ number: z.number().int(),
    episodes: z.array(z.looseObject({ cowatchEpisodeId: z.number().int(), number: z.number().int(),
      netflixVideoId: z.string().nullable(), netflixUrl: z.string().nullable(),
      urlStatus: z.string() })) })) });
```

- 모르는 칸은 버림(`z.object` 기본). 한 릴리스 동안 중립값으로 오는
  `autoPlayInMs`, `autoPlayArmed`, `runtimeMs`,
  `requestId`(LD-15)는 선언하지 않아 있든 없든 받고 쓰지 않음.
- `cause`·`urlStatus`는 문자열로 받고 아는 값만 나눔.
  `changeVersion`·`reportSeq`의 null은 바뀜 없음으로 봄.
- 스냅샷 본문이 `SnapshotTitle`에 맞지 않으면 작품 ID를 모르는 것으로
  두고 「다음 화」만 쓰지 못함.
- 칸별 모양·null 규약의 정본은 계약 6-2와 sync-api §3. 엔진은 그 밖의
  값도 방어로 받음: 링크 없음 = `urlStatus`가 `"OK"`가 아니거나
  `videoId`·`url`이 null(`ott` null 포함).
- 봉투 `eventId`로 중복을 거르지 않음.

### 3.3 보내는 본문 (ARCH §5.1)

목적지 `SEND /app/rooms/{roomId}/sync`.

```ts
type ReportBody = {
  type: 'report'; seq: number; hostVersion: number; cowatchEpisodeId: number;
  netflixVideoId: string; positionMs: number;
  status: 'PLAYING' | 'PAUSED' | 'BUFFERING' | 'AD' | 'ENDED';
  cause: 'tick' | 'play' | 'pause' | 'seek' | 'buffer' | 'ad' | 'episode' | 'newhost';
};
```

- `seq`: 정수. 매기는 법은 §2 「방장 보고」.
- `hostVersion`: 방 상태 `hostVersion`(`RoomFacts`).
- `cowatchEpisodeId`: 가진 방 회차. `episode`도 옮기기 전 방
  회차.
- `netflixVideoId`: 마지막 탭 보고의 영상. `episode`면 연 회차
  영상.
- `positionMs`: `Math.round(my(now))`, 0 이상. 광고
  중이면 그 영상의 광고 전 마지막 보고 위치(외삽 없음, 없으면 0).
- `status`·`cause`: §5 「방장 보고 판정」.
- 서버 답은 없음. `reportSeq`는 반영 확인에 쓰지 않음(안내 판정에만
  씀, §5). 요청 ID와 오류 본문은 §3.1 결선이 다룸.

### 3.4 받는 기능(포트)

```ts
type Off = () => void;
type RoomConnection = 'subscribing' | 'ready' | 'reconnecting' | 'stopped' | 'failed' | 'closed';  // ext-connection §3.6
type HostDisplay = { nickname: string | null; nicknameCode: string | null };
type RoomEntry = { roomId: string; visible: boolean };            // visible = 패널에 보이는 방(목록 맨 앞)
type RoomSnapshotEvent = { reason: 'watch' | 'resubscribed' | 'rejoined' | 'requested';
  snapshot: unknown | null; sync: unknown | null; receivedAtMs: Ms };   // ext-connection §3.2. sync = 계약 4-1 스냅샷 sync(여섯 칸)
interface SyncTransport {                           // ext-connection RealtimeConnection 중 싱크가 쓰는 것 + newRequestId
  getRooms(): RoomEntry[];                                            // 이 패널이 연 방(실제로는 하나, FDH-234 SD-22)
  subscribeRooms(cb: (rooms: RoomEntry[]) => void): Off;
  onMessage(roomId: string, domain: 'sync', cb: (body: unknown) => void): Off;   // /topic/rooms/{id}/sync 봉투(계약 4-4)
  onRoomSnapshot(roomId: string, cb: (e: RoomSnapshotEvent) => void): Off;  // 입장 watch · 재연결 resubscribed·rejoined · 요청 requested
  send(roomId: string, domain: 'sync', body: ReportBody, requestId: string): 'sent' | 'not-connected' | 'room-not-ready';
  reconnect(): void;                                                  // 「다시 연결」
  newRequestId(): string;                                             // 연결 모듈의 요청 ID 형식
}
type RoomState = { roomId: string; hostUserId: string | null; hostVersion: number;
  hostDisplay: HostDisplay | null; amHost: boolean; ended: boolean; kicked: boolean;
  startEpisodeId: number | null; connection: RoomConnection | null;
  hostOnline: boolean; hostAwaySince: number | null };   // ext-room §3.3 그대로
interface RoomContext {                             // ext-room 중 싱크가 쓰는 것(읽기만)
  getRoomState(roomId: string): RoomState | null;
  subscribeRoomState(roomId: string, cb: (s: RoomState) => void): Off;
  onRoomClosed(roomId: string, cb: (reason: 'kicked' | 'ended') => void): Off;   // 방마다 한 번
}
interface PanelVisibility {                         // 이 슬라이스 결선: document.visibilityState !== 'hidden' + visibilitychange
  isVisible(): boolean;
  subscribe(cb: (visible: boolean) => void): Off;                     // 바뀔 때마다. 구독 순간 값은 주지 않음
}
interface PlayerChannel {                           // 골격 playerChannel(ext-shell §3.3), 방마다 그 방 짝 탭 하나
  send(roomId: string, msg: PanelToTab): void;
  onMessage(roomId: string, cb: (msg: unknown) => void): Off;         // Zod로 TabToPanel 검사
  onReady(roomId: string, cb: () => void): Off;                       // 탭 준비(player/ready는 여기로만 옴)
  openTab(roomId: string, url: string): void;                         // 백그라운드 room/open-tab
}
type TabToPanel =                                   // ARCH-FDH-234 §5.6, ext-player §3.2 이름·칸 그대로
  | { type: 'player/state'; netflixVideoId: string; positionMs: number; durationMs: number;
      paused: boolean; ended: boolean; seeking: boolean; buffering: boolean; adPlaying?: boolean }
  | { type: 'player/lost' }
  | { type: 'player/blocked'; input: 'pointer' | 'key' }
  | { type: 'player/next-pressed' };                  // 막은 넷플릭스 「다음 화」 버튼 누름(SD-38)
type PanelToTab =                                   // player/detach는 ext-room만 보냄
  | { type: 'player/play' } | { type: 'player/pause' }
  | { type: 'player/seek'; positionMs: number } | { type: 'player/lock'; on: boolean };
```

- 함수·칸 이름은 FDH-234 SPEC(위 주석의 절) 그대로. 묶음 이름
  `SyncTransport`·`RoomContext`·`PanelVisibility`만
  이 문서가 붙이고, `SyncController`가 실제 모듈에서
  골라 넘김(제공 슬라이스는 §6 표).
- 엔진은 방장 접속 칸(`hostOnline`·`hostAwaySince`)을
  읽기만 하고 `room` 도메인 알림을 직접 구독하지 않음(SD-31).
- 탭 메시지 소비 규칙
  - Zod로 받고 모양이 맞지 않으면 버림. 모르는 칸은 버림(칸은 더하기만 함,
    ARCH-FDH-234 §5.6)
  - `netflixVideoId`는 `^[0-9]{1,20}$`,
    `positionMs`는 0 이상 정수, `durationMs`는 양의 정수.
    `adPlaying`은 없으면 거짓. 맞지 않는 보고는 버림
  - `seeking`·`buffering`·`adPlaying`은 방장 보고 판정에만
    씀. 참가자는 버퍼링도 원인과 관계없이 위치로 판정하고(SD-4), 엔진이 시킨
    이동은 안정 구간(§5)으로 다룸
  - `player/lost`는 탭 없음·재생 화면 아님·영상 못 찾음을 하나로
    받음(FDH-234 SD-18). 플레이어가 뜨는 동안의 유예는
    ext-player가 둠
  - 엔진은 못 찾음을 스스로 기억하고(§5 `me.video`),
    `player/lost`에 탭 명령으로 답하지 않음
  - `player/next-pressed`는 본문이 없고 §2 「다음 화」로만 씀.
    탭이 이미 막은 누름이라 탭에 답하지 않음(SD-38)

### 3.5 화면 모델 `SyncView` (sync-bar가 그림)

```ts
type SyncView = {
  nowMs: Ms;
  role: 'host' | 'participant';   // 방 상태 amHost 사본. host 칸과 같은 틱 값
  hostDisplay: HostDisplay | null;                  // 방 상태 사본(지금 방장 이름)
  connection: RoomConnection | null;                // 방 상태 connection 사본(ext-connection §3.6 값)
  closed: null | 'kicked' | 'ended';                // onRoomClosed 이유. 닫힌 뒤 다른 칸은 마지막 값
  notice: SyncNotice;                               // 참가자 안내(§2 「참가자 안내」 순서). 방장은 늘 null
  finalNearEnd: boolean;                            // 종료 회차 90% 안내(§2 「다음 화」, SD-35). 방장·참가자. 위치·길이는 canNext와 같은 값. room null이면 거짓
  room: null | {                                    // null = 전체 칸이 비어 있음(§2 「상태 받기」, §5)
    episode: { cowatchEpisodeId: number; season: number | null; episode: number | null };
    status: 'PREPARING' | 'PLAYING' | 'PAUSED' | 'BUFFERING' | 'AD';
    referenceMs: number; completed: boolean; finalEpisode: boolean; link: 'ok' | 'missing';
  };
  me: {
    video: 'finding' | 'match' | 'other-episode' | 'none';
    positionMs: number | null; durationMs: number | null;
    diffMs: number | null;                          // 참가자이고 match이고 판정할 때만
    syncNeeded: boolean; syncing: boolean;          // 방장은 늘 거짓
    waitingNext: boolean;                           // 참가자만
    alignedAtMs: Ms | null; aheadCorrectedAtMs: Ms | null;
  };
  host: null | {                                    // role이 host일 때만
    phase: 'idle' | 'aligning' | 'reporting';       // idle = 지금 방 아님·연결 중 아님·재연결 맞춤 상태 전·완료·닫힘. aligning = 첫 보고 맞춤 중(맞는 영상을 기다리는 동안 포함)
    nextAtMs: number | null;                        // 내 durationMs × 0.9. 종료 회차·길이 모름이면 null
    canNext: boolean;                               // 「다음 화」 누를 수 있음(§2 「다음 화」)
    becameHostAtMs: Ms | null;
  };
};
type SyncNotice = null
  | { kind: 'host-away'; remainingMs: number | null }     // null = 숫자 없이 「곧」
  | { kind: 'new-host' } | { kind: 'host-silent' } | { kind: 'host-ad' } | { kind: 'host-buffering' };
```

- `room` null 동안(§2 「상태 받기」)도 위치 상태로 맞춤·판정·앞섬
  되돌림·첫 보고 맞춤은 하고 `me`는 채움(SD-17).
- `notice`의 `host-away`는 방 상태로 셈하므로 `room`이
  null이어도 나옴. 나머지 넷은 전체 상태가 있어야 나옴.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

층: **U** = 순수 모듈(가짜 단조 시계·가짜 포트, FDH-234 없이) ·
**I** = 패널 결선(`SyncController`·`PlayerBridge`, 가짜
포트 셋·MSW. 137·138은 포트 대신 ext-connection·ext-room
실물에 가짜 소켓). 컴포넌트·브라우저 층은 sync-bar 몫. 지운 케이스는 번호를
남기고 「없음」으로 둠.

고정값: 방 5화 `cowatchEpisodeId` 525 `ott.videoId`
"81234567"(시작 회차), 6화 526 "81234568", 4화
"81234566", 7화 527 "81234569". 작품 `cowatchTitleId`
77(방 스냅샷 `anime`). 방장 버전 3. 내 `durationMs`
1,485,000(24:45). 12:04 = 724,000 · 14:30 =
870,000 · 14:52 = 892,000. v = 1,790,769,600,123.
「보고 p」 = 맞는 영상, 위치 p, 재생 중,
`ended`·`seeking`·`buffering`·`adPlaying` 거짓.
「N화 주소」 = 그 회차 `ott.url`(작품 조회에서는 `netflixUrl`).
t = 단조 ms. 따로 적지 않으면 나는 참가자이고, 방송의
`changeVersion`은 바뀜 cause(`play`, `pause`, `seek`,
`buffer`, `ad`, `episode`, `newhost`)면 그 방송의
`syncVersion`, 그 밖이면 가진 값 그대로. `reportIntervalMs`
5,000 · `hostGraceMs` 60,000 · `hostReporting` 참.

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | U 큰 버전 채택 | v PLAYING 724,000 → v+1 PAUSED 724,500 | 상태 v+1, `ref` 724,500 고정 | (→FR-1, LD-10, SC-5) |
| 2 | U 낡은 버전 무시 | v+1 적용 뒤 v(`seek` 870,000)가 늦게 옴 | 상태 그대로, 명령 0 | (→FR-1, SC-5, LD-10) |
| 3 | U 같은 버전은 기준 그대로 | t=0 v PLAYING 724,000 → t=5,000 같은 v 729,400 → t=6,000 같은 v 729,900 | t=5,000 기준 729,000, t=6,000 기준 730,000(처음 받은 기준대로 흐름). 명령 0 | (→FR-1, LD-6, ARCH §5.6) |
| 4 | U PC 시계 안 씀 | 받은 뒤 `Date.now`만 +180,000 | `ref` 변화 없음 | (→FR-5, LD-6) |
| 5 | U 새 버전은 뒤로도 감 | v 추정 725,000 → v+1 PAUSED 724,000 | `ref` 724,000, 흐르지 않음 | (→FR-1, LD-10, SD-13) |
| 6 | U 회차가 앞으로 돌아감 | 6화 v, 나 6화 → v+1 1화 0 PREPARING, `changeVersion` 그대로(Redis 유실 뒤 다시 만든 상태) | 채택, 전체 맞춤(`open-tab` 1화 주소) | (→FR-1, LD-1, LD-10) |
| 7 | 없음(SD-30) | — | — | (→SD-30) |
| 8 | U 모르는 status | v+1 `status` "ENDED"(방송 값 밖) | 메시지 버림, 상태 v | (→FR-1, ARCH §5.2) |
| 9 | U 형식 오류 | `positionMs` "724000"(문자열) / `syncVersion` 없음 | 버림, 명령 0 | (→FR-1, ARCH §5.2) |
| 10 | U 모르는 칸 | payload에 `foo: 1` | 정상 채택 | (→FR-1, ARCH §5.2) |
| 11 | U 입장은 늘 조회 | `onSnapshot`(`watch`) `sync` null / `sync` 여섯 칸(v `playing` 참 724,000) | 둘 다 `{to:'rest', op:'get-sync'}` 1회, 응답 전 `view.room` null | (→FR-1, SD-17, ARCH §5.3) |
| 12 | U REST와 방송 같은 버전 | t=0 REST v PLAYING 724,000 → t=300 방송 같은 v 724,400 | 기준 724,300(처음 받은 기준), 명령 0 | (→FR-1, LD-6, ARCH §5.3) |
| 13 | I 조회 실패 | 입장 스냅샷 `sync` null / 여섯 칸 v → MSW `GET …/sync` 500 | 둘 다 다시 안 부름. null이면 다음 방송(`tick` v+1)으로 채택·전체 맞춤 / 여섯 칸이면 스냅샷으로 전체 맞춤, `room` null 유지 → `tick` 방송 v+1(`changeVersion` v 이하)에 `room` 채움·명령 0 | (→LD-5, FR-1, SD-17) |
| 14 | U 입장 맞춤 | t=0 `watch` 스냅샷 `playing` 참 724,000, t=3,000 첫 보고 0 멈춤(조회 응답 없음) / 같은 스냅샷이 `receivedAtMs` 0으로 t=2,000에 도착 | 둘 다 스냅샷에 `get-sync` 1회, 첫 보고에 `player/seek` 727,000(725,000 아님) → `player/play`, `alignedAtMs` 3,000 | (→FR-1, US-3.1, SD-4, LD-6, SD-17) |
| 15 | U 1초 안이면 seek 없음 | 14에서 첫 보고 726,400 재생 중 | 명령 0(위치 1초 안, 이미 재생) | (→FR-1, SC-3) |
| 16 | U 재연결은 일부러 뒤도 맞춤 | 나 664,000 재생(1분 뒤), 끊김 → `onRoomSnapshot`(`resubscribed`) `sync` `playing` 참 724,000 | `get-sync` 1회, `player/seek` 724,000, 버튼 없음. 같은 버전 응답에 명령 0 | (→FR-1, SD-4, SD-17) |
| 17 | U 끊긴 동안 멈춤 | 연결 `reconnecting`, 보고 +8,000 / −10,000 / 보고 중 방장이 넷플릭스에서 멈춤 | 명령 0, `syncNeeded` 직전 값 / SEND 0(`tick` 포함) | (→FR-1, FR-4, ARCH §5.6) |
| 18 | 없음(SD-25) | — | — | (→SD-25) |
| 19 | 없음(SD-25) | — | — | (→SD-25) |
| 20 | 없음(SD-25) | — | — | (→SD-25) |
| 21 | U 탐색 방송 | PLAYING, 보고 724,000 → `seek` 방송 870,000 | `player/seek` 870,000, 재생 유지 | (→FR-2, US-2.2, ARCH §5.6) |
| 22 | U 재생 방송, 뒤에 있던 사람 | 방 PAUSED 724,000, 나 664,000 멈춤 → `play` 방송 | `player/play`만(seek 없음), `syncNeeded` 참(diff −60,000) | (→FR-2, SD-13, US-3.4) |
| 23 | U 멈춤 방송, 1분 뒤 재생 중 | 나 664,000 재생 → `pause` P 724,000 | 받을 때 명령 0. 보고 723,900 명령 0 → 보고 724,150 `player/pause`·`player/seek` 724,000 | (→SD-13, US-3.4, FR-2) |
| 24 | U 멈춤 방송, 앞에 있음 | 나 724,300(지연 동안 재생) → `pause` P 724,000 | 곧바로 `player/pause` · `player/seek` 724,000 | (→FR-2, SD-13) |
| 25 | U 멈춤 방송, 혼자 멈춘 뒤처진 사람 | 나 664,000 멈춤 → `pause` P 724,000 → 넷플릭스에서 재생 | 받을 때 명령 0. 보고 724,100 재생 중 → `player/pause`·`player/seek` 724,000 | (→FR-13, SD-13) |
| 26 | U 회차 바뀜 `episode` | 5화 PLAYING → `episode` 방송 6화 0 PAUSED | `open-tab` 6화 주소, `me.video` finding. 6화 보고 1,200 재생 중 → `player/pause`·`player/seek` 0 | (→FR-7, SD-30, SD-13) |
| 27 | 없음(SD-30) | — | — | (→SD-30) |
| 28 | U 상태만 바뀌는 cause | `interval`·`host-changed`·`silence` 방송 v+1, `changeVersion` 그대로 | 탭 명령 0, 기준만 v+1로 | (→FR-2, LD-6, ARCH §5.6) |
| 29 | U `tick`은 기준만 | t=0 v PLAYING 724,000, 나 721,000 재생(일부러 3초 뒤) → t=5,000 `tick` v+1 729,000 | 명령 0, 기준 729,000 | (→FR-4, LD-6, ARCH §5.6) |
| 30 | U 놓친 바뀜 되찾기 | v PLAYING 724,000, `seek` 방송 v+1 875,000이 버려짐, t=5,000 `tick` v+2 880,000·`changeVersion` v+1, 보고 729,000 | 전체 맞춤 `player/seek` 880,000 | (→FR-4, LD-6, ARCH §5.6) |
| 31 | U 모르는 cause | `cause` "rewind" v+1, `changeVersion` v+1 / `changeVersion` 그대로 | 전체 맞춤 / 명령 0 | (→FR-2, ARCH §5.2) |
| 32 | U 다른 회차 참가자도 회차 바뀜엔 따라감 | 나 4화, `episode` 방송 6화 | `open-tab` 6화 주소 | (→FR-2, SD-3, ARCH §5.6) |
| 33 | U 완료 | 종료 회차 12화(532) PLAYING → 방송 `completed` 참 PAUSED(`cause` `pause`) | 참가자 재생 중이면 `player/pause`, 이후 보고에 명령 0 / 보고 중 방장이면 탭 명령 0, 이후 SEND 0 | (→FR-7, US-4.4, SD-32) |
| 34 | U 4초 뒤 | 기준 724,000, 보고 720,000 | `syncNeeded` 참, `diffMs` −4,000 | (→FR-5, US-3.2, SC-4) |
| 35 | U 2초 뒤 | 보고 722,000 | 거짓 | (→FR-5, US-3.2) |
| 36 | U 경계 하나 | diff −3,000 → −3,001 → −2,999 | 거짓 → 참 → 거짓 | (→FR-5, SC-4) |
| 37 | U 버퍼링 | 보고가 재생 중(`paused` 거짓, `buffering` 참)인데 위치 724,000에 멈춤, 기준은 흐름 | 3,000ms 보고 거짓, 3,250ms 보고(−3,250) 참 | (→FR-5, US-3.2, SC-4) |
| 38 | U 10초 되감음 | 보고 714,000(바뀐 즉시 보고) | 그 보고에서 참 | (→FR-5, US-3.2) |
| 39 | U 「동기화」 재생 중 | 34에서 `resync` | `player/seek` 기준, `syncing` 참 → 보고 diff −400 → `syncing`·`syncNeeded` 거짓 | (→FR-5, US-3.3, SC-3) |
| 40 | U 「동기화」 멈춘 방 | 방 PAUSED 892,000, 나 832,000 멈춤 → `resync` | `player/seek` 892,000, 멈춤 유지 | (→US-3.4, FR-5) |
| 41 | U 「동기화」 착지 늦음 | `resync` 뒤 5,000ms 동안 보고 diff −3,500 | 5,000ms에 `syncing` 거짓, `syncNeeded` 참 | (→FR-5) |
| 42 | U 방장은 판정 안 함 | 보고 중 방장, 탭 보고가 기준보다 4,000 뒤 / 6,000 앞 / `resync()` | `diffMs` null, `syncNeeded` 거짓, 탭 명령 0 | (→FR-5, SD-4, SD-13, SD-25) |
| 43 | U 안정 구간(도착) | 엔진 `player/seek` 870,000 → 옛 위치 보고 720,000 → 보고 870,100 | 720,000은 판정 안 함, 870,100부터 판정 | (→FR-5, ARCH §5.6) |
| 44 | U 안정 구간(상한) | 엔진 `player/seek` 870,000 뒤 보고가 계속 720,000 | 2,000ms까지 판정 안 함, 그 뒤 보고에서 `syncNeeded` 참 | (→FR-5) |
| 45 | U 6초 앞 | 기준 724,000, 보고 730,000 재생 중 | `player/seek` 기준, 재생 유지, `aheadCorrectedAtMs` 기록 | (→FR-13, SD-13) |
| 46 | U 4초 앞 | 보고 728,000 | 명령 0 | (→FR-13, SD-13) |
| 47 | U 경계 | diff 5,000 / 5,001 | 명령 0 / `player/seek` | (→FR-13) |
| 48 | U 넷플릭스에서 15:00 | 방 12:04 PLAYING, 보고 900,000 | `player/seek` 기준(약 724,000) | (→US-3.6, FR-13) |
| 49 | U 방장 넷플릭스 이동 | 보고 중 방장, 넷플릭스에서 +10,000 이동(탭 보고 734,000) | 탭 명령 0, SEND `report` `cause` `seek` 1회 | (→FR-3, US-2.2, SD-25) |
| 50 | U 멈춘 방에서 재생 | 방 PAUSED 892,000, 나 892,000 멈춤 → 넷플릭스 재생, 보고 892,250 재생 중 | `player/pause`·`player/seek` 892,000 | (→FR-13, SD-13) |
| 51 | U 멈춘 방에서 멈춘 채 앞으로 | 방 PAUSED 892,000, 보고 900,000 멈춤 / 895,000 멈춤 | `player/seek` 892,000(멈춤 유지) / 명령 0 | (→SD-13, FR-13) |
| 52 | U 준비중 이어보기 | PREPARING 0, 넷플릭스가 600,000부터 재생 | `player/pause`·`player/seek` 0 | (→FR-13, SD-13, SD-5) |
| 53 | U 다른 회차면 되돌림 없음 | `me.video` other-episode, 위치 900,000 | 명령 0 | (→FR-11) |
| 54 | U 중립 칸 | PREPARING 0에 `autoPlayInMs` 10,000·`autoPlayArmed` 참·`runtimeMs` 1,560,000·`requestId` "r1" / 네 칸 없음 | 둘 다 채택, `room.status` PREPARING, 화면 모델에 네 칸 없음 | (→FR-6, LD-15, SD-5) |
| 55 | 없음(SD-30) | — | — | (→SD-30) |
| 56 | 없음(SD-30) | — | — | (→SD-30) |
| 57 | 없음(SD-30) | — | — | (→SD-30) |
| 58 | 없음(SD-30) | — | — | (→SD-30) |
| 59 | U 「다음 화」 90% 경계 | 보고 중 방장, 내 위치 1,336,499 / 1,336,500 | `nextAtMs` 1,336,500, `canNext` 거짓 / 참 | (→FR-7, US-4.1, SD-30) |
| 60 | U 참가자에겐 없음 | 참가자, 기준 1,400,000 | `host` null | (→FR-7, SD-30, US-4.1) |
| 61 | U 종료 회차엔 「다음 화」 없음 | 보고 중 방장, 12화(532) `finalEpisode` 참, 위치 1,400,000 → `nextEpisode()` | `canNext` 거짓, `nextAtMs` null, Cmd 0 | (→FR-7, US-4.4, SD-30) |
| 62 | U 길이 모름 | 방장, 첫 탭 보고 전(`me.video` finding) | `canNext` 거짓, `nextAtMs` null | (→FR-7) |
| 63 | U 다음 화 대기중 | 방 PLAYING, 보고 1,484,000 멈춤(붙잡힘) → 기준 1,490,000 / 보고 1,485,000 `ended` 참(늦게 멈춤) | 둘 다 `waitingNext` 참, `syncNeeded` 거짓(diff −6,000), 명령 0 | (→FR-7, US-4.3, SD-33) |
| 64 | 없음(SD-30) | — | — | (→SD-30) |
| 65 | U 참가자는 자기 길이 | `durationMs` 1,480,000, 방 PLAYING 기준 1,478,000, 보고 1,478,999 / 1,479,000 재생 중 | 명령 0·`waitingNext` 거짓 / `player/pause` 1회·`waitingNext` 참(방장 길이가 아닌 내 길이 기준) | (→FR-7, SD-33) |
| 66 | 없음(SD-25) | — | — | (→SD-25) |
| 67 | U `tick` 주기 | 보고 중 방장(t=0 `newhost`), 250ms마다 같은 재생 보고 | t=5,000·10,000에 `tick` 1회씩(`seq` 2·3), 그 사이 SEND 0 | (→FR-4, LD-13, SD-29) |
| 68 | U 영상 사라짐 | 보고 중 방장, `player/lost` | SEND 0(`tick` 포함), `host.phase` aligning, `me.video` none, 탭 명령 0. 맞는 영상 보고가 오면 맞춤 뒤 `newhost` | (→FR-10, SD-27, SC-6) |
| 69 | U 다시 맞추는 때 | 보고 중 방장에게 재연결 맞춤 상태 / 지금 방이 됨(아니었다가) / 탭 다시 뜸(`onReady`), 각각 뒤 기준 ±1,000 안 재생 중 탭 보고(방 PLAYING) | 각각 `host.phase` aligning → 그 보고에 `newhost` 1회(`seq` 1) | (→FR-15, SD-28, LD-14) |
| 70 | 없음(SD-30) | — | — | (→SD-30) |
| 71 | U 참가자는 안 보냄 | 참가자 영상 바뀜·재생·이동 | SEND 0 | (→FR-4, SD-24) |
| 72 | U 보고는 요청이 아님 | 보고 중 방장, `send` 결과 `not-connected` / 보낸 뒤 5,000ms 방송 없음 | 화면 변화 0(실패 표시 없음), 다시 보내지 않음, 다음 `tick`은 예정대로 | (→FR-4, ARCH §5.1) |
| 73 | U 끊긴 동안 | 보고 중 방장, 끊김 중 넷플릭스 멈춤 → 재연결 맞춤 상태(방 PLAYING) | 끊김 중 SEND 0. 재연결 뒤 `player/seek`(기준)·`player/play` → 도착 보고에 `newhost` 1회 | (→FR-15, SD-14, SD-28) |
| 74 | U 지금 방이 아니게 됨 | 방장인 방 A(보고 중)가 지금 방이 아니게 됨(연 방 목록엔 남음) → A 탭 영상 바뀜 → 다시 지금 방 | 그동안 A SEND 0(`tick` 포함)·탭 명령 0 → 지금 방이 되면 맞춤 뒤 `newhost` | (→FR-10, SD-27, FDH-234 SD-22) |
| 75 | 없음(SD-25) | — | — | (→SD-25) |
| 76 | 없음(SD-25) | — | — | (→SD-25) |
| 77 | U 방장 다른 회차 | 보고 중 방장, 「다음 화」 없이 탭 보고 "81234569" | SEND 0(`episode` 아님), `open-tab` 0, `me.video` other-episode, `host.phase` aligning | (→FR-11, US-3.5, SD-8, SD-30) |
| 78 | U 영상 돌아옴 | 77 뒤 탭 보고 "81234567" 700,000(기준 724,000) | `player/seek` 724,000 → 도착 보고에 `newhost` 1회 | (→FR-15, US-5.3, SD-28) |
| 79 | U 잠금은 늘 끔 | 방장·참가자, 방 상태를 가진 채 엔진이 생김 / `onReady` | 매번 `player/lock {on:false}` 1회, `{on:true}` 0 | (→FR-3, SD-25) |
| 80 | U 도중에 방장이 됨 | 방 PLAYING, 방 상태를 받은 뒤 `amHost` 거짓 → 참, 탭은 기준 ±1,000 안 재생 중 | `role` host, `becameHostAtMs` 기록, 탭 명령 0, 다음 탭 보고에 `newhost` 1회, `player/lock {on:true}` 0 | (→FR-15, SD-15, SD-28) |
| 81 | U 방장이 아니게 됨 | 보고 중 방장(바뀜 보고 묶어 둠·`tick` 예약) → `amHost` 거짓 / 맞춤 중 → `amHost` 거짓 | 둘 다 그 뒤 SEND 0·맞춤 명령 0, `host` null, 실패 표시 없음 | (→FR-4, US-2.5, SD-28) |
| 82 | 없음(SD-25) | — | — | (→SD-25) |
| 83 | 없음(SD-25) | — | — | (→SD-25) |
| 84 | 없음(SD-25) | — | — | (→SD-25) |
| 85 | 없음(SD-25) | — | — | (→SD-25) |
| 86 | 없음(SD-25) | — | — | (→SD-25) |
| 87 | 없음(SD-25) | — | — | (→SD-25) |
| 88 | 없음(SD-25) | — | — | (→SD-25) |
| 89 | 없음(SD-25) | — | — | (→SD-25) |
| 90 | 없음(SD-25) | — | — | (→SD-25) |
| 91 | 없음(SD-25) | — | — | (→SD-25) |
| 92 | 없음(SD-25) | — | — | (→SD-25) |
| 93 | 없음(SD-25) | — | — | (→SD-25) |
| 94 | 없음(SD-25) | — | — | (→SD-25) |
| 95 | 없음(SD-25) | — | — | (→SD-25) |
| 96 | 없음(SD-25) | — | — | (→SD-25) |
| 97 | 없음(SD-25) | — | — | (→SD-25) |
| 98 | 없음(SD-25) | — | — | (→SD-25) |
| 99 | 없음(SD-25) | — | — | (→SD-25) |
| 100 | 없음(SD-25) | — | — | (→SD-25) |
| 101 | 없음(SD-25) | — | — | (→SD-25) |
| 102 | U 다른 회차 | 보고 "81234566" | other-episode, `diffMs` null, 명령 0 | (→FR-11, US-3.5) |
| 103 | U 방 회차로 이동 | 102에서 `openRoomEpisode()` | `open-tab` 5화 주소 → 방 영상 보고 → 전체 맞춤 | (→FR-11, US-3.5) |
| 104 | U 탭 없음 | `player/lost` → `openRoomEpisode()` | `me.video` none, `open-tab` 5화 주소(103과 같은 길, FDH-234 SD-18) | (→FR-11, US-5.1) |
| 105 | U 영상 없는 동안 | `me.video` none | 판정·적용 명령 0 | (→FR-11, US-5.1) |
| 106 | U 링크 없는 회차 | `ott` `{videoId:null, urlStatus:"MISSING"}` / `ott` null | `room.link` missing, 전체 맞춤·`openRoomEpisode()` 명령 0 | (→FR-11, ARCH §7, ARCH §4.3) |
| 107 | U 전환 중 깜빡임 없음 | `open-tab` 6화 주소 뒤 9,000ms 동안 5화 보고 | `me.video` finding. 10,000ms 넘으면 other-episode | (→FR-11, SD-3) |
| 108 | U 지금 방이 아닌 방 | 연 방 목록의 B(지금 방 아님)에 `seek` 방송 | B 상태 갱신, 명령 0 | (→FR-1, FDH-234 SD-22) |
| 109 | U 지금 방이 됨 | B가 지금 방이 됨 → 탭 보고 | 참가자면 전체 맞춤 / 방장이면 맞춤 뒤 `newhost` | (→FR-1, FR-15, FDH-234 SD-22) |
| 110 | U 방 종료 | 보고 중 방장(`tick` 예약) / 참가자, `onRoomClosed` `ended` | 탭 명령 0, SEND 0, `closed` ended, `PlayerChannel` 구독 풂, 이후 명령·보고 0 | (→FR-1, FDH-234 SD-20) |
| 111 | U 강퇴 | `onRoomClosed` `kicked`(보이지 않는 방이어도) | 110과 같음, `closed` kicked | (→FR-1, FDH-234 SD-20) |
| 112 | I 탭 통로 결선 | 방장, 가짜 `PlayerChannel`이 그 방 `player/state`(기준 ±1,000 안) 전달 | 그 방 엔진 `onPlayer`, 가짜 `send(roomId, 'sync', {type:'report', cause:'newhost', …}, 요청 ID)` 1회 | (→FR-4, ARCH §5.5) |
| 113 | I 탭 다시 뜸 | 112 뒤 가짜 `PlayerChannel.onReady`(탭 새로 고침) → 탭 보고 | `player/lock {on:false}` 1회, 맞춤 뒤 `newhost` 1회 | (→FR-15, ARCH §5.5) |
| 114 | I 탭 열기 결선 | `openRoomEpisode()` | 가짜 `PlayerChannel.openTab(roomId, 5화 주소)` 1회 | (→FR-11, ARCH §5.5) |
| 115 | I 탭 메시지 형식 오류 | `player/state` `positionMs` "abc" / `durationMs` 0·null / `adPlaying` "yes" | 버림 | (→FR-5, ARCH §5.5) |
| 116 | I 재연결 결선 | 입장 조회 500으로 `room` null, 보고 664,000 재생 중 → 끊김 → `ready` → 가짜 `onRoomSnapshot`(`resubscribed`, `sync` 여섯 칸 `playing` 참 724,000) → MSW `GET …/sync` 같은 버전 | 스냅샷에 `player/seek` 724,000, 조회 1회, 응답에 명령 0·`room` 채움 | (→FR-1, ARCH §5.3, SD-17) |
| 117 | I 화면 모델 | 방송·보고마다, 250ms 틱, 포트 값 바뀜 | `useSyncViewStore` 갱신, `referenceMs`가 틱마다 늘어남, `connection`·`hostDisplay`가 포트 값을 따름 | (→FR-5, ARCH §11) |
| 118 | I 싱크 오류 무시 | 보고 중 방장, 연결 모듈에 `/app/rooms/{id}/sync` 오류(`not-host`·`frame-rate-exceeded`) 도착 | 엔진 입력 0, 화면 변화 0, 다음 `tick` 예정대로 | (→FR-4, ARCH §5.1) |
| 119 | U 다시 받은 스냅샷 | `onRoomSnapshot`(`requested`) 같은 버전 / 새 버전 v+1(위치 875,000) → 그 버전 조회 응답 `changeVersion` v+1 / 같은 조회 응답이 `changeVersion` 그대로(하한에 걸려 저장만 한 `tick`) | `get-sync` 0, 명령 0, `room` 그대로 / 스냅샷에 기준 875,000·`room` null·`get-sync` 1회·명령 0 → 응답에 전체 맞춤 `player/seek` 875,000 / 응답에 `room` 채움·명령 0 | (→FR-1, FR-4, LD-5, LD-6, SD-17) |
| 120 | I 방이 빠짐 | B가 연 방 목록에서 빠짐(상한을 넘는 방에 밀려남) | B 엔진 버림, B `PlayerChannel` 구독 풂, 이후 명령 0 | (→FR-1, FDH-234 SD-22) |
| 121 | 없음(SD-30) | — | — | (→SD-30) |
| 122 | 없음(SD-25) | — | — | (→SD-25) |
| 123 | I 방 목록 결선 | 가짜 `subscribeRooms` [A 보임] → [B 보임, A] → [A 보임, B] | 둘째에서 B 엔진이 생기고 B `onRoomSnapshot`(`watch`)을 받음, A `setCurrent(false)`(방장이면 보고 멈춤), 셋째에서 B도 같음 | (→FR-1, SD-27, FDH-234 SD-22) |
| 124 | U 재연결 스냅샷 전 멈춤 | 끊김 → t=3,000 `ready` → 보고 760,000 재생 중 · 방송 v+1 `seek` 870,000 → t=3,300 `resubscribed`(v+1 870,000, `receivedAtMs` 3,100) | 스냅샷 전 명령 0(`aheadCorrectedAtMs` null), 스냅샷에 `player/seek` 870,200 한 번·`get-sync` 1회 | (→FR-1, SD-14) |
| 125 | U 재연결 스냅샷 `sync` null | 끊김 → `ready` → `resubscribed` `sync` null, 상태 가짐 → (a) 응답 v+1 PAUSED 725,100 / (b) 응답 같은 버전 | (a) `get-sync` 1회, 응답에 `player/seek` 725,100·`player/pause`, `alignedAtMs` 응답 시각 / (b) `get-sync` 1회, 스냅샷에 명령 0, 응답에 전체 맞춤 | (→FR-1, SD-14) |
| 126 | U 상한 경계 | 끊김 → t=3,000 `ready`, 재연결 스냅샷 없음, 보고 계속 | t=7,999(4,999ms)까지 명령 0, t=8,000(5,000ms) `get-sync` 1회 → 응답 v+1 732,000에 `player/seek` 732,000·`alignedAtMs` 응답 시각 → 그 뒤 `seek` 방송 v+2 적용 | (→FR-1, SD-14) |
| 127 | U 상한 전 스냅샷 | `ready` 뒤 4,900ms에 `resubscribed` v+1 730,000 | 스냅샷에 `player/seek` 730,000·`get-sync` 1회, 5,000ms 뒤 틱에 `get-sync` 더 없음 | (→FR-1, SD-14) |
| 128 | U 늦은 스냅샷(응답 뒤) | 방장, 상한 `get-sync` → 응답 v+1 732,000 → 첫 탭 보고 → 같은 상태의 `resubscribed` | 응답으로 한 번 맞춤, 도착 보고에 `newhost` 1회, 늦은 스냅샷과 그 뒤 보고에 명령 0(`get-sync` 포함)·`newhost` 더 없음, `alignedAtMs` 응답 시각 그대로 | (→FR-1, FR-15, SD-14) |
| 129 | U 늦은 스냅샷(응답 전) | 상한 `get-sync` → `resubscribed` v+1 `playing` 거짓 725,100 → 응답 같은 상태 PAUSED | 스냅샷에 `player/seek` 725,100·`player/pause` 한 번, `get-sync` 더 없음, 응답에 명령 0, `alignedAtMs` 스냅샷 시각 | (→FR-1, SD-14) |
| 130 | U 기다리는 중 다시 끊김 | t=1,000 끊김(6,000~8,000 틱) → 8,000 `ready` / 1,000 끊김 → 3,000 `ready` → 6,000 끊김 → 10,000 `ready` → 15,000 조회 → 15,100 끊김 → 15,200 응답 → 16,000 `ready` → `resubscribed` | 끊긴 동안 조회 0, 13,000에 `get-sync` 1회 / 14,999까지 0, 15,000 `get-sync` 1회, 끊긴 동안 받은 응답과 `ready`에 명령 0, 스냅샷에 전체 맞춤 한 번·`get-sync` 1회(새 재연결) | (→FR-1, SD-14) |
| 131 | U 방장 입장 | 방 상태 없이 생긴 엔진 → `onReady` → 방 상태 `amHost` 참(`subscribing`) → `ready` → 입장 스냅샷(`playing` 참 / 거짓) → 첫 탭 보고 | 방 상태 전 잠금 명령 0, `player/lock {on:false}` 1회, `get-sync` 1회, 맞춤 뒤 `newhost` 1회, `role` host, `becameHostAtMs` null | (→FR-15, SD-15, SD-28) |
| 132 | I 닫힌 보이는 방 | 가짜 포트, A 보임·방장: (a) `onRoomClosed` ended → 목록 [] → [B 보임] / (b) 목록 [] → 같은 흐름에서 `onRoomClosed` kicked / (c) 목록 []만, 닫힘 없음 / (d) 목록 [] → 같은 흐름에서 [A 보임] | (a) [] 동안 `view.closed` ended·방 5화 유지, [B]에서 A 버림·B 화면 / (b) `closed` kicked 유지, A `PlayerChannel` 구독 풂 / (c) 그 흐름 뒤 A 버림·`view` null·구독 모두 풂 / (d) A 엔진 새로 만듦·탭 통로 다시 구독 | (→FR-1, FDH-234 SD-20, sync-bar §2) |
| 133 | U 입장 조회가 전체 칸을 채움 | t=0 `watch` 여섯 칸 v `playing` 참 724,000 → t=200 첫 보고 724,100 → t=400 응답 v PLAYING 724,400 / 응답 v+1 PAUSED 725,000·`changeVersion` v+1 | 스냅샷에 `get-sync` 1회·`room` null, 첫 보고에 명령 0(1초 안)·`alignedAtMs` 200. 같은 버전 응답에 명령 0, `room` PLAYING·`referenceMs` 724,400 / 새 버전 응답에 `player/pause`만(1초 안), `room` PAUSED | (→FR-1, SD-17, LD-6) |
| 134 | U 종료 회차 끝 보고 | 보고 중 방장, 12화(532) `finalEpisode` 참, 탭 보고 1,485,000 멈춤 `ended` 참 | SEND `report` `status` ENDED·`cause` `pause` 1회, `canNext` 거짓 | (→FR-7, US-4.4, SD-32) |
| 135 | U 스냅샷과 조회가 다름(`stub`) | `watch` 여섯 칸 `syncVersion` 1, 5화 734,120 `playing` 거짓 → 첫 보고 5화 0 멈춤 → 응답 v 5화 0 PREPARING·`changeVersion` v(새로 만든 상태, 그 사이 보고 없음) / 응답 `syncVersion` 0 | 첫 보고에 `player/seek` 734,120, 응답(큰 버전)에 `player/seek` 0, `room` PREPARING / 응답 버림, `room` null 유지 | (→FR-1, SD-18, LD-10) |
| 136 | U 새 버전 스냅샷의 조회 | `requested` 새 버전 v+1(위치 875,000), 조회 응답 없음 → t=5,000 `tick` 방송 v+2 / 재연결 상한 조회 응답 v+1 뒤 `resubscribed` v+2 → 같은 버전 `seek` 방송 v+2 | `get-sync` 1회, 다시 부르지 않음, `room` null → `tick`에 `room` 채움·명령 0 / 스냅샷에 전체 맞춤·`room` null·`get-sync` 0 → 방송에 `room` 채움·명령 0 | (→FR-1, LD-5, SD-14, SD-17) |
| 137 | I 실제 연결 재구독 순서 | 참가자 입장(5화 PLAYING 724,000, 입장 조회 같은 상태), 보고 724,000. 놓친 상태 v+1 PAUSED 860,000. (a) sync 목적지만 `internal-error`로 다시 구독 → 3,000ms 뒤 `ready` / (b) ext-room 스냅샷 요청의 첫 `GET /v1/rooms/{id}`가 503이라 5,000ms 뒤 다시 부르기를 기다리는 사이 (a)처럼 `ready` | (a) 연결 모듈 GET 1회 뒤 `resubscribed` 하나, 그 스냅샷에 `player/seek` 860,000·`player/pause` 한 번, `GET …/sync` 1회(응답 같은 버전에 명령 0), 상한 조회 0 / (b) 스냅샷 이유 `requested` → `resubscribed`, 큰 버전 `requested`에 `GET …/sync` 1회·명령 0, `resubscribed`에 `GET …/sync` 1회·위와 같은 맞춤 한 번(`ready` 뒤 5,000ms 전), 상한 조회 0. 둘 다 뒤이은 `seek` 방송 v+2 870,000에 `player/seek` 870,000·`player/play` | (→FR-1, SD-14, SD-17, FDH-234 SD-27) |
| 138 | I 실제 연결 늦은 재연결 스냅샷 | 137 (a)에서 연결 모듈 GET이 늦어 (a) `resubscribed`가 `ready` 뒤 4,999ms에 옴 / (b) 5,000ms 상한 조회 뒤에 옴, 상한 조회 응답이 먼저 / (c) (b)에서 늦은 스냅샷이 먼저 | (a) 스냅샷 전 명령 0, 스냅샷에 맞춤 한 번, `GET …/sync` 1회, 상한 조회 0 / (b)·(c) `ready` 뒤 5,000ms에 상한 `GET …/sync` 1회, 먼저 받은 상태로 맞춤 한 번, 늦게 온 쪽에 명령 0, 늦은 스냅샷에 `GET …/sync` 0 | (→FR-1, SD-14) |
| 139 | U 방장 버퍼링 방송 | 나 728,000 재생 → `buffer` 방송 v+1 BUFFERING 725,000 | 받을 때 `player/pause`·`player/seek` 725,000, 기준 725,000 고정, `notice` host-buffering | (→FR-2, US-2.3, SD-26, LD-6) |
| 140 | U 버퍼링 끝 방송 | 139 뒤 `play` 방송 v+2 PLAYING 725,000 / 나 720,000 멈춤(뒤)인 채 같은 방송 | `player/play`만, `notice` null / `player/play`만(자기 위치에서) | (→FR-2, SD-26, SD-13) |
| 141 | U 광고 방송 | 나 720,000 재생 → `ad` 방송 v+1 AD 724,000 → 보고 724,100 → `ad` 방송 v+2 PLAYING 724,000 | 받을 때 명령 0·`notice` host-ad → 724,100에 `player/pause`·`player/seek` 724,000 → `player/play`, `notice` null | (→FR-2, US-2.4, SD-26) |
| 142 | U 방장은 방송을 따르지 않음 | 보고 중 방장, 자기 `pause` 보고의 메아리 v+1 / `seek` 방송 v+2 870,000 | 둘 다 탭 명령 0, 기준만 고침 | (→FR-3, LD-14, SC-1) |
| 143 | U 바뀌면 바로 | 보고 중 방장 t=1,000 재생 → t=2,000 탭 멈춤 / 다시 재생 / 위치 +60,000(`seeking` 거짓) / PREPARING 방에서 첫 재생 | 각각 그 보고에 SEND `pause` PAUSED / `play` PLAYING / `seek` / `play` PLAYING 1회, n을 기다리지 않음, 탭 명령 0 | (→FR-3, FR-4, US-1.2, US-2.1, US-2.2, SD-24, SC-1) |
| 144 | U 버퍼링 1초 경계 | 보고 중 방장 재생, `buffering` 참 t=0~900 뒤 거짓 / t=0부터 계속 참 → t=2,500 거짓 | SEND 0 / t=1,000 보고에 0, t=1,250 보고에 `buffer` BUFFERING 1회, t=2,500에 `play` PLAYING 1회 | (→FR-2, US-2.3, SD-26) |
| 145 | U 이동 중 버퍼링 | 보고 중 방장, `seeking` 참·`buffering` 참 2,000ms → `seeking` 거짓·위치 +60,000·`buffering` 거짓 | `buffer` 0, `seek` 1회 | (→FR-4, SD-26) |
| 146 | U 광고 보고 | 보고 중 방장 724,000 재생 → `adPlaying` 참(위치 0) 40,000ms → 거짓·위치 724,000 재생 | `ad` AD `positionMs` 724,000 1회, 광고 중 나가는 보고의 `positionMs` 724,000, 끝에 `ad` PLAYING 1회(`seek` 아님) | (→FR-2, US-2.4, SD-26) |
| 147 | U 바뀜 묶기 | 보고 중 방장 t=0 `pause` 보냄 → t=100 재생 → t=200 위치 +30,000 / 1초 동안 탐색 바 끌기로 위치 점프 20번 | t=250에 `seek` 1회(마지막 탭 값) / SEND 4회 이하, 보고 간격 250ms 이상 | (→FR-4, ARCH §5.1) |
| 148 | U 바뀜 뒤 `tick` 다시 잡기 | 보고 중 방장 t=0 `newhost`, t=3,000 `pause` | 다음 `tick` t=8,000(5,000 아님) | (→FR-4, LD-13) |
| 149 | U 새 n | 보고 중 방장 t=0 보고(n 30,000) → t=1,000 방송 `reportIntervalMs` 2,000 / t=0 보고(n 2,000) → t=1,000 방송 30,000 | 다음 `tick` t=3,000 / t=2,000(원래 예정), 그 뒤 30,000마다 | (→FR-4, LD-13, SD-29) |
| 150 | U n 범위 | `reportIntervalMs` 100 / 600,000 / 받은 적 없음 | 1,000 / 60,000 / 5,000으로 셈 | (→FR-4, LD-13) |
| 151 | U 순번과 방장 버전 | 방장 버전 3에서 `newhost`·`tick`·`pause` → 방장이 바뀌었다 다시 방장(버전 5) | `seq` 1·2·3, `hostVersion` 3 → 맞춤 뒤 `newhost` `seq` 1·`hostVersion` 5 | (→FR-4, FR-15, LD-12) |
| 152 | U 새 방장 맞춤 | `room.host-changed`로 `amHost` 참, 탭 3화 "81234566" 600,000 재생, 방 5화 PLAYING 기준 724,000 | `open-tab` 5화 주소 → 5화 보고 600,000(이어보기) → `player/seek` 기준 → 기준 ±1,000 안 보고에 `newhost` 1회(`seq` 1), 그 전 SEND 0 | (→FR-15, US-6.4, SD-28, SC-7) |
| 153 | U 유예 안에 돌아온 방장 | 보고 중 방장 끊김 → 40초 뒤 `ready`·`resubscribed`(`amHost` 참, `hostVersion` 그대로), 탭 690,000 재생, 기준 764,000 | `player/seek` 764,000 → 도착 보고에 `newhost` 1회(`seq` 1, `hostVersion` 3) | (→FR-15, US-6.3, SD-28, LD-14) |
| 154 | U 방 만든 방장 | 방장 입장, 방 5화 0 PREPARING, 탭 720,000(이어보기) 재생 | `player/seek` 0·`player/pause` → 0 근처 멈춤 보고에 `newhost` PAUSED 1회 | (→FR-6, FR-15, US-1.3, SD-5, SD-28) |
| 155 | U 맞춤 도착 상한 | 152에서 seek 뒤 탭 보고가 2,000ms 동안 600,000 / 그동안 `adPlaying` 참 보고 | 2,000ms에 `player/seek` 다시 1회, SEND 0 / 광고 동안 세지 않고 다시 보내지 않음, 광고 끝 뒤 도착 보고에 `newhost` | (→FR-15, SC-7) |
| 156 | U 영상 없는 새 방장 | `amHost` 참, `me.video` none | SEND 0, 탭 명령 0, `host.phase` aligning. 탭 보고가 오면 맞춤부터 | (→FR-15, SD-28, SC-6) |
| 157 | U 지금 방이 아닌 방의 새 방장 | 연 방 목록의 B(지금 방 아님)에서 `amHost` 참 → B가 지금 방이 됨 | 그동안 B SEND 0·탭 명령 0 → 지금 방이 되면 맞춤 뒤 `newhost` | (→FR-15, SD-27, SD-28, FDH-234 SD-22) |
| 158 | U 「다음 화」 열기 | 보고 중 방장 `canNext` 참 → `nextEpisode()` → `onTitle`(6화 526 OK) → 탭 보고 "81234568" 0 재생 → `episode` 방송 6화 | `get-title` 77 → `open-tab` 6화 `netflixUrl` → SEND `episode`(`cowatchEpisodeId` 525·`netflixVideoId` "81234568") 1회 → 방송 뒤 맞춤·`newhost` 없이 `tick` 이어 감 | (→FR-7, US-4.2, SD-30) |
| 159 | U 링크 없는 회차 건너뜀 | 158에서 6화 `urlStatus` MISSING | `open-tab` 7화 `netflixUrl` | (→FR-7, ARCH §4.3) |
| 160 | U 「다음 화」 실패 | `onTitle(null)` / 연 탭이 10,000ms 안에 그 영상 아님 / `episode` 보고 뒤 10,000ms 방송 없음 | Cmd 0·`canNext` 그대로 / `episode` 0 / 연 회차 잊음, `me.video` other-episode, SEND 0 | (→FR-7, SD-30) |
| 161 | U 「다음 화」 중 다른 영상 | 158에서 `open-tab` 뒤 탭 보고 "81234569" | `episode` 0, SEND 0 | (→FR-7, SD-30) |
| 162 | U 보고 본문 | 보고 중 방장(t=0 `newhost`), 방장 버전 3, 방 5화, t=4,900 탭 보고 724,000 재생 → t=5,000 `tick` | 본문 `{type:'report', seq, hostVersion:3, cowatchEpisodeId:525, netflixVideoId:"81234567", positionMs:724100, status:'PLAYING', cause:'tick'}`, 그 밖 칸 없음 | (→FR-4, ARCH §5.1) |
| 163 | U 같은 방장 패널 둘 | 같은 방 같은 방장의 엔진 둘(브라우저 둘), 하나는 `seq` 412까지 보냄 → 다른 하나가 생김 | 새 엔진은 맞춤 뒤 `newhost` `seq` 1부터 따로 셈, 두 엔진 사이 조율 없음 | (→FR-4, LD-12, ARCH §7) |
| 164 | U 방장 끊김 카운트다운 | 방 상태 `hostOnline` 거짓·`hostAwaySince` 10,000 → t=11,000 / t=70,000 / `hostOnline` 참 | `notice` host-away 59,000 / host-away null(「곧」) / null | (→FR-14, US-6.1, US-6.3, SD-31) |
| 165 | U 유예 중 입장 | 입장, 방 상태 `hostOnline` 거짓·`hostAwaySince` null / `room` null(전체 칸 없음)·`hostAwaySince` 있음 | 둘 다 `notice` host-away null | (→FR-14, US-6.2, SD-31) |
| 166 | U 새 방장 연결 중 | PLAYING 724,000 → `host-changed` 방송 v+1(`hostReporting` 거짓) → `silence` 방송 v+2 → `newhost` 방송 v+3(참) | `new-host`, 기준 계속 흐름, 명령 0 → `new-host` 그대로 → `notice` null·전체 맞춤 | (→FR-15, US-6.4, SD-28) |
| 167 | U 방장 신호 없음 | PLAYING → `silence` 방송 v+1(`hostReporting` 거짓) → `tick` v+2(참) | `host-silent`, 기준 계속 흐름, 명령 0 → `notice` null, 명령 0 | (→FR-10, US-5.2, SD-27, SC-6) |
| 168 | U 첫 보고 전 새 방 | 입장 조회 응답 PREPARING `hostReporting` 거짓·`reportSeq` null·`cause` null | `notice` null | (→FR-10, SD-5) |
| 169 | U 안내 우선순위 | `hostOnline` 거짓 + `silence` 뒤 + AD / `host-changed` 뒤 + `silence` 뒤 / `silence` 뒤 + AD / AD / BUFFERING | host-away / new-host / host-silent / host-ad / host-buffering | (→FR-10, FR-14, SD-26, SD-31) |
| 170 | U 방장에게는 안내 없음 | 보고 중 방장, `hostOnline` 거짓 / `silence` 방송 / AD 방송 | `notice` null | (→FR-10, SD-27) |
| 171 | U 스키마 새 값·새 칸 | `status` BUFFERING·AD / `hostGraceMs` 없음 / `reportIntervalMs` 0 / `changeVersion`·`reportSeq` null | 채택 / 버림 / 버림 / 채택(바뀜 없음으로 봄) | (→FR-1, LD-15, ARCH §5.2) |
| 172 | I 보고 결선 | 가짜 포트, 보고 중 방장 탭 멈춤 | 가짜 `send(roomId, 'sync', 본문, newRequestId())` 1회, `PlayerChannel.send`로 나간 보고 0 | (→FR-4, LD-7) |
| 173 | U 늦게 들어온 사람의 안내 | 입장 조회 응답 `hostReporting` 거짓·`reportSeq` 10·`cause` `play` / `reportSeq` null·`cause` `play` / 앞의 것 뒤 `silence` 방송(`reportSeq` null) | `host-silent` / `new-host` / `new-host` 그대로 | (→FR-10, FR-15, SD-27, SD-28) |
| 174 | U 묶음 안 되돌아온 바뀜 | 보고 중 방장(t=0 `newhost` 724,000 재생) → t=100 멈춤 724,100 → t=200 재생 / t=1,000 `pause` 보냄 → 1,100 재생 → 1,200 멈춤 / t=100 멈춤 724,100 → t=200 재생 754,100 / t=100 멈춤 724,100 → t=200 `adPlaying` 참 | SEND 0, 다음 `tick` t=5,000 / SEND 0, 다음 `tick` t=6,000 / t=250에 `seek` PLAYING 1회 / t=250에 `ad` AD `positionMs` 724,100 1회(`seek` 아님) | (→FR-4, ARCH §5.1) |
| 175 | U 맞춤 중 다른 회차 | 152에서 `player/seek` 뒤 탭 보고 "81234569"가 2,000ms 넘게 옴 → 방 영상 "81234567" 600,000 → 기준 ±1,000 안 보고 | 그동안 `player/seek`·재생 명령·`open-tab`·SEND 0, `me.video` other-episode, `host.phase` aligning → 돌아온 보고에 `player/seek` 기준(3단계부터) → 도착 보고에 `newhost` 1회(`seq` 1) | (→FR-11, FR-15, SD-28) |
| 176 | U 참가자 끝 1초 전 멈춤 | 방 PLAYING 기준 1,482,000(방장 영상이 더 김), 보고 1,484,000 재생 중 → 다음 보고 1,484,000 멈춤 | `player/pause` 1회, `waitingNext` 참, `syncNeeded` 거짓 → 명령 0 | (→FR-7, US-4.3, SD-33) |
| 177 | U 붙잡힌 참가자가 재생 | 176 뒤 넷플릭스에서 재생, 보고 1,484,250 재생 중 / 176 뒤 방 `play` 방송 | `player/pause` 다시 1회, `player/play`·`player/seek` 0 / `player/play` 0 | (→FR-7, US-4.3, SD-33) |
| 178 | U 붙잡힌 동안 뒤로 가기 | 방 PAUSED 1,484,500(방장 붙잡힘), 나 1,484,000 멈춤(붙잡힘) → 넷플릭스에서 1,400,000으로 감(멈춤) → 재생해 보고 1,484,000 재생 중 | 뒤로 감에 명령 0·`waitingNext` 거짓 → 1,484,000에 `player/pause` 1회(`player/seek` 0), `waitingNext` 참 | (→FR-7, SD-33, SD-13) |
| 179 | U 방장 끝 1초 전 멈춤 | 보고 중 방장, 방 5화 PLAYING, 탭 보고 1,484,000 재생 중 → 1,484,000 멈춤 → 넷플릭스에서 다시 재생 | `player/pause` 1회 → SEND `report` `status` PAUSED·`cause` `pause` 1회, `canNext` 참 그대로 → `player/pause` 다시 1회, `play` 보고 0, 다음 `tick`은 PAUSED | (→FR-7, US-4.3, SD-33, SD-30) |
| 180 | U 종료 회차는 멈추지 않음 | 12화(532) `finalEpisode` 참: 참가자 보고 1,484,000 재생 중 / 보고 중 방장 같은 보고 → 1,485,000 `ended` 참 | 둘 다 `player/pause` 0. 방장은 끝에 SEND `status` ENDED·`cause` `pause` 1회(케이스 134) | (→FR-7, US-4.4, SD-32, SD-33) |
| 181 | U 다음 화로 열면 풀림 | 179 뒤 `nextEpisode()` → 6화 열림, 탭 보고 "81234568"(6화 길이 1,440,000) 0 재생 → `episode` 방송 6화 → 6화 보고 1,300,000 재생 중 / 참가자 176 뒤 같은 `episode` 방송 → 6화 보고 0 재생 | 6화에서 `player/pause` 0, `canNext`는 6화 길이로 셈(1,296,000부터 참) / `open-tab` 6화 주소, `player/pause` 0, `waitingNext` 거짓 | (→FR-7, US-4.2, SD-33, SD-30) |
| 182 | U 멈추지 않는 때 | `player/state` `durationMs` 0(버림) / 첫 탭 보고 전 / 보고 1,484,500 재생 중·`adPlaying` 참 / 지금 방이 아닌 B 탭 보고 1,484,000 재생 중 | 넷 다 `player/pause` 0, `waitingNext` 거짓 | (→FR-7, SD-33, FDH-234 SD-22) |
| 183 | U 숨은 패널의 회차 바뀜 | `setPanelVisible(false)` → `episode` 방송 6화 0 PAUSED → 5화 보고·`tick`(12,000ms까지) → `setPanelVisible(true)` → 6화 보고 1,200 재생 / 방장이 됨(탭 5화, 숨은 동안 6화 방송) → 보임 → 6화 멈춤 보고 / I 결선: `PanelVisibility` 숨음 알림·숨은 채 만든 엔진(`panelVisible` 거짓) | 숨은 동안 Cmd 0·`me.video` other-episode → 보이면 `open-tab` 6화 주소 1회(`finding`) → `player/seek` 0·`player/pause` / `open-tab`·SEND 0·`host.phase` aligning → `open-tab` 6화 → 그 보고에 `newhost` / 가짜 `openTab` 0 → 보이면 1회 | (→FR-1, FR-7, FR-15, SD-34) |
| 184 | U 숨은 동안 회차가 두 번 바뀜 | 숨은 동안 `episode` 6화 → 7화 → 보임 → `tick`·5화 보고·11,000ms 뒤 `tick` / 숨은 동안 6화 → 5화 PAUSED 726,000(탭이 보던 회차) → 보임 | `open-tab` 7화 주소 1회, 그 뒤 Cmd 0 / 5화 방송에 `player/pause`(그 자리 맞춤), 보일 때 Cmd 0 | (→FR-1, FR-7, SD-34) |
| 185 | U 미루는 동안 옛 탭 명령 0 | 176처럼 5화 끝에 붙잡힌 참가자 → 숨음 → `episode` 6화 0 PLAYING → `seek` 6화 30,000(t=7,000) → 5화 멈춤 보고 → t=20,000 보임 → t=22,000 6화 멈춤 보고 0 | 숨은 동안 탭 명령 0·`waitingNext` 거짓 → 보이면 `open-tab` 6화만 → `player/seek` 45,000·`player/play` | (→FR-1, FR-7, SD-33, SD-34) |
| 186 | U 프리롤 뒤 첫 맞춤 | 방장 입장, 방 5화 0 PREPARING, 첫 탭 보고 광고(`adPlaying` 참, 0, 재생) → 광고 동안 보고 → 광고 끝 보고 500 재생 → 다음 보고 520 멈춤 | 첫 보고에 `player/pause`(이동 없음) → 광고 동안 명령 0 → 광고 끝 보고에 바로 `player/pause`(이동 없음, 2,000ms 기다리지 않음) → 멈춤 보고에 `newhost` PAUSED 1회(`seq` 1) | (→FR-15, SD-26, SD-28) |
| 187 | U 맞춤 다시 내기 상한 | 152처럼 새 방장, 방 PLAYING, `player/seek` 기준 뒤 탭 보고가 계속 600,000 재생(도착 안 함) | 2,000ms마다 `player/seek` 기준만 다시 5회 → 그 뒤 명령 0, SEND 0 → 기준 ±1,000 안 보고에 `newhost` 1회 | (→FR-15, SD-28, SC-7) |
| 188 | U 종료 회차 90% 안내 | 방 12화(532) PLAYING `finalEpisode` 참(기준 = 보고 위치), 보고 중 방장·참가자 각각: 보고 1,321,650(89%) / 1,336,500(90%) / 방 5화(종료 회차 아님) 보고 1,400,000 / 12화 1,400,000 뒤 `completed` 참 방송 / 12화 방에 탭 보고 "81234569"(다른 영상) 1,400,000 | `finalNearEnd` 거짓 / 참 / 거짓(방장 `canNext` 참) / 거짓 / 거짓(`me.video` other-episode). 방장 `canNext`는 12화에서 늘 거짓 | (→FR-7, US-4.4, SD-35) |
| 189 | U 넷플릭스 「다음 화」 누름 | 보고 중 방장 `canNext` 참(5화 보고 1,400,000) → 탭 `player/next-pressed` → `onTitle`(6화 526 OK) → 탭 보고 "81234568" 0 재생 | `get-title` 77 1회 → `open-tab` 6화 `netflixUrl` → SEND `episode`(`cowatchEpisodeId` 525·`netflixVideoId` "81234568") 1회. 케이스 158과 같음 | (→FR-7, US-4.2, SD-38) |
| 190 | U 누를 수 없을 때의 넷플릭스 「다음 화」 | 탭 `player/next-pressed`를 각각: 보고 중 방장 보고 1,336,499(90% 전) / 12화(532) `finalEpisode` 참 보고 1,400,000 / 참가자 기준·보고 1,400,000 / 첫 보고 맞춤 중 방장(`host.phase` aligning) / 189에서 `get-title` 응답 전에 한 번 더 / 189에서 `open-tab` 뒤 한 번 더 | 앞 넷은 Cmd 0, 화면 모델(`canNext`·`notice`·`host.phase`) 그대로 / 뒤 둘은 `get-title`·`open-tab` 1회씩 그대로, 더 낸 Cmd 0 | (→FR-7, SD-38) |
| 191 | I 넷플릭스 「다음 화」 결선 | 방장 A 보고 중, 탭 보고 1,400,000 → 가짜 `PlayerChannel`이 A로 `{type: 'player/next-pressed'}` / 같은 방 참가자 | 작품 조회 GET 1회 → `openTab`(A, 6화 주소) 1회 / GET 0·`openTab` 0 | (→FR-7, SD-38, ARCH-FDH-234 §5.6) |
| 192 | U 「다음 화」 이어보기 위치 | 158 흐름, 탭 보고 "81234568" 740,000 재생 → 다음 보고 300 재생 | 첫 보고에 `player/seek` 0 1회, SEND 0, `player/play`·`player/pause` 0 → 300 보고에 SEND `episode`(`positionMs` 300, PLAYING) 1회 | (→FR-7, US-4.2, SD-30, SD-40) |
| 193 | U 시작 위치 경계 | 158 흐름, 연 회차 첫 보고 1,000 재생 / 1,001 재생 | `episode`(1,000) 바로, `player/seek` 없음 / `player/seek` 0 1회, SEND 없음 | (→FR-7, SD-40) |
| 194 | U 멈춘 채 이어보기 | 158 흐름, 연 회차 첫 보고 740,000 멈춤 → 0 멈춤 | `player/seek` 0만(재생 상태 명령 0) → `episode`(0, PAUSED) 1회 | (→FR-7, SD-30, SD-40) |
| 195 | U 프리롤 뒤 이어보기 | 158 흐름, 연 회차 첫 보고 광고(`adPlaying` 참, 0) → 6화 방송 → 광고 끝 보고 740,000 재생 → n이 지나도록 740,000대 → 보고 200 재생 | 첫 보고에 `episode`(0, AD) 1회 → 광고 끝 보고에 `player/seek` 0, 도착 전 SEND 0(`tick` 포함) → 200 보고부터 평소 보고, 740,000대를 실은 보고 0 | (→FR-7, SD-26, SD-40) |
| 196 | U 0으로 못 옮김 | 158 흐름, 연 회차 첫 보고 740,000 재생, 뒤 보고도 계속 740,000대 | 2,000ms마다 `player/seek` 0 다시, 다시 내기 5회(합 6회) → 그 뒤 2,000ms에 그때 위치로 `episode` 1회 | (→FR-7, SD-40) |
| 197 | I 「다음 화」 이어보기 결선 | `SyncController`·가짜 `PlayerChannel`·가짜 서버, 방장 「다음 화」 → `openTab` 6화 주소 → 탭 6화 740,000 재생 → 탭 300 재생 | 탭으로 `player/seek` 0 → 서버로 `episode`(300) 1회 | (→FR-7, SD-40) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 방마다 엔진 상태. 영속 저장 없음
  - store 위치 칸: 회차, `playing`, `ott`, `version`,
    `basePositionMs`, `baseAtMs`
  - store 전체 칸(비면 null): `status`, `completed`,
    `finalEpisode`, `changeVersion`, `reportSeq`,
    `reportIntervalMs`, `hostReporting`,
    `hostGraceMs`, `cause`
  - player: 마지막 `player/state`와 `reportAtMs`,
    `player/lost`를 처음 받은 시각, 탭 메시지(탭 준비 포함)를 받았는지
  - 판단: 본 바뀜 `seenChangeVersion`, 미뤄 둔 전체
    맞춤(`align`·`resync`), 패널 보임과 미룬 회차 열기,
    맞춤 안내를 남길지,
    `syncNeeded`, `syncing{sinceMs}`,
    `settle{targetMs, untilMs}`,
    `opening{netflixVideoId, untilMs}`, 안내 표시
    `awaitingNewHost`·`silenced`
  - 재연결 대기: `reconnectWait`(대기 없음 `none`, 재연결 스냅샷
    전 `snapshot`, 조회를 부른 뒤 첫 상태 전 `state`), 다시 연결
    중이 된 시각 `readyAgainAtMs`, 이번 재연결에서 상한 조회를
    냈는지(`snapshotOverdue`, 뒤이은 재연결 스냅샷을 받으면 지움).
    연결 중에서 벗어나면 `snapshot`으로 두고 시각과
    `snapshotOverdue`를 지움
  - 방장 보고기: `phase`, `seq`, `lastSentAtMs`,
    `nextTickAtMs`, 묶어 둔 바뀜 `{causes, dueAtMs}`,
    마지막으로 보낸 `status`, `bufferingSinceMs`, 광고 전
    위치, 맞춤 `{seekAtMs}`와 다시 보낸 횟수, 연 회차
    `{netflixVideoId, untilMs, reported}`, 시작 맞춤
    `{seekAtMs}`와 다시 보낸 횟수(SD-40), 작품 ID,
    `becameHostAtMs`, 방 상태를 받았는지(`roleKnown`)
  - 포트 사본: `RoomFacts`
- 본 바뀜: 적용 표를 거친 전체 상태의 `changeVersion`이 크면 그 값으로
  올림. 전체 맞춤이 4단계에 이르면 가진 상태의
  `syncVersion`까지 올림(위치 상태 포함). null은 올리지 않음. 처음
  값은 없음(어떤 `changeVersion`보다 작음).
- 안내 표시: 더 큰 버전이거나 빈 칸을 채운 전체 상태가
  `hostReporting` 참이면 둘 다 끄고, 거짓이면 아래로 켬(켠 것은
  다음 참까지 둠). 조회 응답의 `cause`는 마지막 바뀜 원인이라
  `reportSeq`로도 가림(ARCH §4.3 교체 때 순번 비움)
  - `awaitingNewHost`: `cause`가 `host-changed`, 또는
    `reportSeq` null이고 `cause`가 null·`silence`가 아님
  - `silenced`: `cause`가 `silence`, 또는
    `reportSeq`가 있음
  - `reportSeq`·`cause`가 둘 다 null이면(첫 보고 전 새 방) 켜지
    않음
- 전체 칸이 빈 동안(§3.5 `room` null): `canNext` 거짓,
  회차 끝 대기 없음, `completed`·`finalEpisode` 거짓으로 봄,
  n은 마지막 값(없으면 5,000)
- `my(now)` = 보고 `positionMs` + (보고가 재생 중이면
  `now − reportAtMs`), 보고 `durationMs`를 넘지 않음. 외삽은
  화면 값과 방장 보고 `positionMs`에만 씀.
- `me.video`: 첫 보고 전·`opening`(10,000ms) 동안은
  `finding`. 보고 영상 ID가 방과 같으면 `match`, 다르면
  `other-episode`(받은 상태가 없으면 `finding`).
  `player/lost`를 받거나 엔진이 생긴 뒤 10,000ms 안에 탭 메시지가
  없으면 `none`.
  - 「다음 화」로 연 회차를 기억하는 동안은 다른 영상 보고와
    `player/lost`도 `finding`
  - 못 찾음은 엔진이 기억함. 거듭 온 `player/lost`는 처음 받은 시각을
    둠. 탭의 `player/ready`(`onReady`)나
    `player/state`로 풀고, 통로가 다시 이어지기만 해서는 풀지 않음.
    `player/ready`로 푼 뒤 첫 보고 전은 `finding`
  - `opening`은 열던 회차의 보고가 오거나 더 큰 버전에서 방 회차가 또 바뀌면
    지움
- 전체 맞춤
  1. 링크 없음이면 끝
  2. `me.video`가 `finding`이면 첫 보고를 기다림.
     `other-episode`이면 `open-tab`(방 `ott.url`)을 내고
     `opening`을 10,000ms로 둠(패널이 숨었으면 미룸, §2).
     `none`이면 열지 않고
     「다시 찾기」를 기다림. 방 영상 보고가 오면 3으로
  3. 붙잡지 않는 회차에서 참가자 「다음 화 대기중」이면 명령
     없이 끝. 붙잡힌 참가자는 4로
  4. `|diff| > 1000`이면(「동기화」는 늘)
     `player/seek(ref(now))`. 그다음 방이 흐르면
     `player/play`, 아니면 `player/pause`. 붙잡는 회차에서는
     기준이 선 이상이면 폭과 무관하게 선으로 seek(이미 선
     안이면 없음)하고, 자리가 선 안이면 `player/pause`이고
     `alignedAtMs` 없음
- 플레이어 상태 명령(`player/play`·`player/pause`)은 보고와 다를
  때만 보냄.
- 안정 구간: 엔진이 `player/seek`을 보낸 뒤 보고 위치가 목표
  ±1,000ms 안에 들어올 때까지, 최대 2,000ms 판정을 쉼. 그동안 전체
  맞춤은 `my(now)`를 그 목표로 셈함(케이스 135).
- 적용 표(참가자, 더 큰 버전이나 빈 칸을 채운 상태, 지금 방, 연결 중.
  위에서부터 첫 맞는 줄)

| 조건 | 명령 |
|---|---|
| `completed` 참(원인 무관) | `player/pause`, 판단 멈춤 |
| 방 회차가 가진 회차와 다름 | 전체 맞춤 |
| 입장·재연결 맞춤 상태(§2 「입장·재연결 맞춤」) | 전체 맞춤 |
| 상한 조회 응답 뒤에 온 재연결 스냅샷 | 전체 맞춤 |
| 출처 `snapshot`, 또는 `changeVersion`이 본 바뀜 이하·null | 없음. 기준만 고침 |
| 출처 `rest` | 전체 맞춤 |
| `play`, 또는 `playing` 참인 `buffer`·`ad` | `player/play`만. 뒤에 있던 사람은 자기 위치에서. 붙잡힘이면 없음(§2 「회차 끝 대기」) |
| `pause`, 또는 `playing` 거짓인 `buffer`·`ad` | 멈춘 위치 규칙(§2 「방송 적용」 셋째·넷째 줄). 붙잡힘이고 P ≥ 선이면 없음 |
| 그 밖(`seek`·`episode`·`newhost`·`tick`·`interval`·`host-changed`·`silence`·모르는 값·null) | 전체 맞춤 |

- 방장 보고 판정: 탭 보고의 `status`는 아래 첫 맞는 것

| 탭 값 | `status` |
|---|---|
| `adPlaying` 참 | `AD` |
| `ended` 참 | `ENDED` |
| `paused` 참 | `PAUSED` |
| `buffering` 참이고 `seeking` 거짓인 상태가 1,000ms를 넘게 이어짐 | `BUFFERING` |
| 그 밖 | `PLAYING` |

- 방장 보고의 `cause`: 직전 보고 대비. `status` 바뀜은 아래 표 앞 네
  줄 중 첫 맞는 한 줄로 세고, 위치 점프와 「다음 화」 영상은 따로 셈.
  바뀜이 둘 이상이면 §2 「방장 보고」 묶기 규칙

| 바뀜 | `cause` |
|---|---|
| `status`가 `AD`가 되거나 `AD`에서 바뀜 | `ad` |
| `status`가 `PAUSED`·`ENDED`가 됨 | `pause` |
| `status`가 `PLAYING`이 됨 | `play` |
| `status`가 `BUFFERING`이 됨 | `buffer` |
| `seeking` 거짓 보고의 위치가 기대 위치와 1,500ms 넘게 다름(광고 중 보고, 광고가 끝난 첫 보고, 기대 위치를 셈한 보고와 영상이 다른 보고 제외) | `seek` |
| 「다음 화」로 연 회차 영상이 옴(광고 중이거나 위치 1,000 이하. 아니면 시작 맞춤이 끝날 때) | `episode` |

- 기대 위치 = 이동·광고가 아닌 마지막 탭 보고의 위치 + (그 보고가
  재생 중이고 버퍼링이 아니면 지금 − 그 보고 시각). 시작 맞춤이
  쓰지 않은 보고는 넣지 않음.
- `seeking`이 참인 동안의 `buffering`은 버퍼링 시간에 넣지 않음.
  이동이 끝난 보고부터 다시 셈.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **포트 ↔ FDH-234 제공**: 이름은 FDH-234 SPEC이 정본.

| 포트 | FDH-234가 주는 것 | 슬라이스 |
|---|---|---|
| `SyncTransport` | `RealtimeConnection`의 `getRooms`·`subscribeRooms`·`onMessage`·`onRoomSnapshot`·`send`·`reconnect`와 `newRequestId()`(ext-connection §3.2). 그 패널이 연 방 구독(FDH-234 SD-22), 보이는 방은 `visible`, 재연결 뒤 방 정보 다시 받기와 받은 시각 `receivedAtMs` | ext-connection(FDH-278) |
| `RoomContext` | `getRoomState`·`subscribeRoomState`·`onRoomClosed`(ext-room §3.3). 방장·내가 방장인지·방장 접속(`hostOnline`·`hostAwaySince`)·시작 회차·방 연결 값을 한 곳에서 듦(FDH-234 SD-23, SD-31) | ext-room(FDH-281) |
| `PlayerChannel.send`·`onMessage`·`onReady` | 골격 `playerChannel`. 방마다 그 방 짝 탭과 잇고, 끊기면 `player/lost`를 넣고, `player/ready`는 `onReady`로만 전함. 메시지는 ext-player(ARCH-FDH-234 §5.6) | 골격(FDH-270)·ext-player(FDH-280) |
| `PlayerChannel.openTab` | 백그라운드 `room/open-tab`(ARCH-FDH-234 §5.5·LD-11). 「방 회차로 이동」·「다시 찾기」·회차 바뀜 열기·첫 보고 맞춤의 방 회차 열기·「다음 화」 열기가 모두 이 한 길 | ext-handoff(FDH-271) |
| `PanelVisibility` | FDH-234가 주지 않음. 이 슬라이스 결선(`panel-sync`)이 패널 문서 `document.visibilityState !== 'hidden'`과 `visibilitychange`로 만듦(SD-34) | sync-engine(FDH-276) |

- **골격 `apiFetch('cowatch', 경로)`**
  - `/v1/rooms/{id}/sync`(ARCH-FDH-234 §5.3)
  - `/v1/cowatch/titles/{cowatchTitleId}`(계약 6-1
    「확장 회차 이동」)
- **sync-api(FDH-274)·A**
  - 방 스냅샷 `sync`는 여섯 칸뿐(계약 4-1, SD-17). `stub`은 §8
  - REST 응답·방송 payload는 B 본문(계약 6-2, ARCH §5.2)
  - `report`에 답하지 않고 거절은 오류 없이 버림(ARCH §5.1).
    `newhost`는 순번과 관계없이 받음(LD-12)
  - n과 `interval`·`silence`·`host-changed` 방송,
    `hostGraceMs`
  - 확장과 서버는 함께 배포(LD-15)
- **sync-bar(FDH-277)**: §3.5 화면 모델과
  `syncActions`만 씀. 「다시 연결」은 `reconnect()`, 방장
  「다음 화」는 `nextEpisode()`.
- **FDH-234가 받아 정한 것**: ARCH §5.5 「싱크 요청을 받아
  FDH-234가 정한 것」.
- **FDH-234에 요청한 것**: ext-room `RoomState`의 방장 접속
  칸(SD-31, ext-room §3.3). 그 밖의 어긋남은 ARCH §7 역반영
  표.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. Zod 스키마 §3.2(위치 상태·전체 상태·작품 조회·입장 스냅샷 작품
  ID)·§3.3·§3.4 + 케이스 8~10, 54, 115, 171  (→FR-1)
- [ ] 2. `SyncStore`(버전·같은 버전·위치 칸과 전체 칸·본 바뀜) +
  케이스 1~6, 11·12, 133, 135, 136  (→FR-1, SC-5)
- [ ] 3. `SyncEngine` 참가자 판단: 전체 맞춤·적용 표·차이·앞섬·멈춘
  위치·안정 구간·입장과 재연결 조회 + 케이스 14~17, 21~26, 28~32,
  34~53, 124~130, 139~141, 183~185  (→FR-1, FR-2,
  FR-5, FR-13)
- [ ] 4. 회차 끝 대기·「다음 화」·완료 + 케이스 33, 59~63, 65,
  134, 158~161, 176~182, 188~190  (→FR-7)
- [ ] 5. `HostReporter` 보고 판정·묶기·`tick`·n·순번,
  `host-commander.ts`와 요청 경로 삭제 + 케이스 67, 71~74,
  77, 81, 142~151, 162, 163, 174  (→FR-3, FR-4,
  FR-10)
- [ ] 6. 첫 보고 맞춤·잠금 끔 + 케이스 68, 69, 78~80, 131,
  152~157, 175, 186, 187  (→FR-15)
- [ ] 7. 참가자 안내 + 케이스 164~170, 173  (→FR-10,
  FR-14)
- [ ] 8. 다른 회차·영상 없음·링크 없음·방 여러 개·종료 + 케이스
  102~111, 119  (→FR-11)
- [ ] ✅ 체크포인트: U 케이스 전부 통과(가짜 포트로, FDH-234 없이)
- [ ] 9. `PlayerBridge`(`PlayerChannel` 결선·탭 열기) +
  케이스 112~114  (→FR-3, FR-11)
- [ ] 10. `SyncController`·`useSyncViewStore`·포트
  어댑터·`apiFetch` 결선 + 케이스 13, 116~118, 120, 123,
  132, 137, 138, 172, 183(결선), 191  (→FR-1, FR-4, FR-7)
- [ ] 11. 「다음 화」 시작 맞춤 + 케이스 192~196,
  197(결선)  (→FR-7, SD-40)
- [ ] ✅ 체크포인트: I 케이스 통과. ext-player가 나오면 실제 넷플릭스에서
  탐색 착지 오차·보고 주기·광고 표시를 재고 5초·안정 구간·1,500ms 이동 판정을
  다시 봄

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- `GET …/sync`가 `room-ended`, `room-not-found`,
  `not-a-member`, `kicked`로 오면 엔진은 상태를 바꾸지 않음. 닫힘은
  ext-room `onRoomClosed`가 맡음.
- 늦게 온 `pause`·`buffer`·`ad` 방송은 지연 동안 재생한 만큼(약
  0.1~0.35초) `seek(P)`로 되감김.
- 끝 1초 전 멈춤은 탭 보고(0.25초마다)로 판정해 끝 약 0.75초
  전에야 멈출 수 있음.
- `requested` 조회 중 그 방만 다시 구독되면 `requested`
  뒤에 `resubscribed`가 옴(FDH-234 SD-27). 엔진은
  `requested`로는 맞추지 않고(큰 버전이면 조회 1회) 뒤이은
  `resubscribed`로 한 번 맞춤(케이스 137).
- 패널이 숨으면(전체화면 SD-2·다른 탭 SD-34) 250ms
  타이머가 늦어 `tick`이 늦고, 3n이 지나면 참가자에게 거짓
  「방장 신호 없음」이 뜰 수 있음(ARCH §7 숨은 패널). 바뀜
  보고는 탭 메시지마다 돎.
- 방장 탭 탐색이 계속 도착하지 않으면 첫 보고를 내지 않음. 참가자는
  「새 방장 연결 중」 또는 「방장 신호 없음」으로 마지막 보고에서 이어 셈.
- `stub` 프로파일: 스냅샷 `sync`(A
  `FixedSyncStateProvider`의 고정 상태, 버전 1)와 조회
  응답(Redis)이 달라 입장 때 스냅샷 회차·위치로 한 번 맞춘 뒤 조회 응답으로
  다시 맞춤(SD-18, 케이스 135).
- **수용한 차이**
  - 입장 뒤와 더 큰 버전의 스냅샷을 받은 뒤 조회 응답 전에는 `room`이
    null이라 재생 상태, `new-host`·`host-silent`·광고·버퍼링
    안내, 회차 끝 대기가 응답만큼 늦음. 조회가 실패하면 다음
    방장 보고 방송(최대 n, 멈춘 방이면 30초)까지 늦음.
  - 재연결에서 상한 조회를 부른 뒤 온 스냅샷이 그 응답보다 새 버전이면 조회를 다시
    부르지 않음. `room`은 같은 버전 이상의 방송까지 null(케이스 136).
  - 놓친 바뀜을 다음 방송의 `changeVersion`으로 알아채
    맞추면 일부러 뒤에 있던 사람도 기준으로 감.
  - 넷플릭스 화면 안에서 회차가 넘어갔다 FDH-234가 되돌리면(FDH-234
    LD-13) 방장 탭이 잠깐 다른 영상을 보고해 보고가 멈추고, 돌아오면 첫 보고
    맞춤 뒤 `newhost`.
  - 주소창 이동 등으로 고른 다른 영상은 되돌리지 않음(FDH-234
    SD-21). 다른 회차·영상 없음으로 안내하고 방장 보고를 멈춤.
  - 광고 감지는 실측 전 `adPlaying` 이름표에 기댐(ARCH §7).
  - 「다음 화」 시작 맞춤 동안(보통 1초 안, 다시 내기를 다 쓰면 약
    12초) 방은 옛 회차에 머물고 참가자는 「다음 화 대기중」. 0으로
    옮기지 못하면 그때 위치에서 시작함(케이스 196).
  - 넷플릭스가 연 회차를 0 근처로 먼저 보고한 뒤 이어보기 위치로
    옮기면 시작 맞춤이 이미 끝나 그 이동이 `seek`로 보고됨. 실측 전.
  - 바뀜 보고는 묶기로 최대 250ms 늦음. 1초 안에 끝나는 방장 버퍼링은 보고하지
    않아 그동안 참가자가 최대 약 1초 앞섬(되돌림 폭 5초 안).
  - SC-2·SC-3은 FDH-244 부하 시험 몫.
  - 숨음 신호와 그 위험은 ARCH §7 「회차 열기 미룸」.
