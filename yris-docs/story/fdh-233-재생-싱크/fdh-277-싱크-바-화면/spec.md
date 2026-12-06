# Spec: 같이보기 재생 싱크 — 싱크 바 화면 (sync-bar)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-233-sync-bar |
| 도메인 | FE |
| 목적 | 확장 사이드 패널의 싱크 바(상태 문구·안내 카드·방장 「다음 화로」·연결 상태·접기)를 sync-engine 화면 모델 위에 그리는 규칙 |
| 작성자 | 김영표 (BE / 확장, JIRA FDH-277) |
| 선행 문서 | PRD-FDH-233 (Approved) · ARCH-FDH-233 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-08 |

> 참조
> - `ARCH §n`·`LD-n` =
>   [architecture.md](../architecture.md) ·
>   `FR-n`·`US-n` = [prd.md](../prd.md) · `SD-n` =
>   [decision.md](../decision.md)
> - 「계약 n-m」 = [같이보기 공통 인터페이스 계약][c]
> - 「sync-engine」·「sync-api」 = 같은 스토리의
>   SPEC-FDH-233-sync-engine(FDH-276),
>   sync-api(FDH-274)
> - FDH-234 슬라이스: 「골격」 ext-shell(FDH-270),
>   「ext-connection」(FDH-278), 「ext-room」
>   (FDH-281). 「FDH-234 SD-n」은 그 스토리 장부
> - 「chat-ui」 = SPEC-FDH-237-chat-ui ·
>   「cleanbot-ui」 = SPEC-FDH-240-cleanbot-ui
> - 「Figma」 = 파일 `<redacted>` 페이지
>   `3544:2`. 화면(배치·색·아이콘·다크 모드)의 정본
>   (PRD §7). 변형 이름(`State=…`)과 화면 번호
>   (P·H·E)로 참조
> - 문구(ko/en)의 정본은 같은 폴더의 [texts.md](texts.md)
> - §4 케이스 표의 `#`는 이 문서 로컬 번호

[c]:
../../../context/cowatch/interface-contract.html

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-extension` 사이드 패널
  `src/sync/bar/`
  - 순수 모듈: `pickBar`(변형 고르기)·`format`(시각·차이·초 문구)
  - 컴포넌트: `SyncBar`·`TopLine`(윗줄)·`SyncCard`
    (카드)·`SyncToggle`
  - 연결 상태 화면: 불러오는 중·다시 연결 중·연결 끊김(ARCH §3,
    FDH-234 SD-23. 방 연결 값과의 짝은 ext-connection
    §3.6)
- 하지 않는 것
  - 판단(sync-engine §2 전부): sync-engine. 이 문서는 그
    결과를 그림
  - 방장 보고와 그 실패 처리: sync-engine. 싱크 바는 보고 결과를 그리지
    않음(SD-25)
  - 연결·재접속과 「다시 연결」 함수: ext-connection. 싱크 바는
    sync-engine `reconnect()`로 부름
  - 강퇴 안내(패널 전체)·방 종료 띠: ext-room(FDH-234 SD-20)
  - 「다시 찾기」·「N화로 이동」·「다음 화로」의 탭 동작: sync-engine과
    FDH-234(FDH-234 SD-18). 싱크 바는 부르기만 함
  - 채팅 머리(`ChatHeader`)·목록·입력창과 채팅 쪽 알림 줄·입력창 잠김
    문구: chat-ui·cleanbot-ui
  - P01 자리·다국어 인스턴스: 골격
- 도메인: FE
- 연결
  - PRD: FR-1, FR-2, FR-3, FR-5, FR-6, FR-7,
    FR-10, FR-11, FR-13, FR-14, FR-15, US-1~US-6
  - ARCH: §3 Frontend, §5.2, §5.3, §5.6, §7, §11,
    LD-14
  - 장부: SD-2, SD-4, SD-5, SD-8, SD-13, SD-17,
    SD-21, SD-25~SD-28, SD-30~SD-36, SD-38, SD-39
  - FDH-234: SD-16, SD-18, SD-20, SD-22, SD-23 ·
    계약: 1-4
- 착수 조건: sync-engine 스토어·동작 함수, 골격 P01 자리 위에 만듦.
  U·C 케이스는 가짜 `SyncView`로 엔진·연결 없이 돎.
- 시험 층: **U** = 순수 모듈(React 없음) · **C** =
  컴포넌트(Vitest + Testing Library + jsdom,
  `useSyncViewStore.setState`로 값, 동작 함수는 주입한 가짜) ·
  **B** = Playwright(빌드한 확장 패널). 화면과 동작 함수 호출만
  확인함.

## 2. 동작 명세 (Behavior Spec — EARS)

표기: `v` = 지금 방(그 패널이 연 방, FDH-234 SD-22)의
`SyncView`(sync-engine §3.5), `now` = `v.nowMs`.
「변형」 = Figma `FDH233/SyncBar`의 `State=…`.

### 요구사항: 읽는 값과 부르는 함수 (→ARCH §3, ARCH §11)
- THE SYSTEM SHALL 판단 결과·연결 상태·방장 이름·닫힘을 모두
  `v`에서만 읽고 §1 「하지 않는 것」의 판단을 다시 셈하지 않음.
- THE SYSTEM SHALL 동작을 `syncActions(roomId)`로만 하고
  SEND·탭 명령·FDH-234 함수를 직접 부르지 않음.
- THE SYSTEM SHALL 표시 시간을 `now`로 재고 따로 타이머를 두지 않음.

### 요구사항: 변형 고르기 (→ARCH §3, FR-2)
- THE SYSTEM SHALL §3.2 표에서 처음 맞는 변형 하나를 그림. 카드는
  많아야 한 장.
- IF `v`나 `v.room`이 null이면, THEN THE SYSTEM SHALL
  §3.2 표의 앞 줄에 걸리지 않는 한 Loading을 그림.

### 요구사항: 윗줄 (→FR-2)
- THE SYSTEM SHALL 회차와 상태 문구는 줄이지 않고 방장 이름만 한 줄
  말줄임.

### 요구사항: 연결 상태와 닫힌 방 (→ARCH §3, FR-1)
- WHEN 「다시 연결」을 누르면, THE SYSTEM SHALL
  `reconnect()`를 한 번 부름(ext-connection의 「다시 연결」로
  이어짐, sync-engine §6, FDH-234 SD-23).
- WHILE `v.closed`가 `kicked`이면, THE SYSTEM SHALL
  아무것도 그리지 않음. 패널 전체는 ext-room의 강퇴
  안내(FDH-234 SD-20).
- WHILE `v.closed`가 `ended`이고 `room.completed`가
  아니면, THE SYSTEM SHALL 윗줄만 「방 종료」로 그리고 카드·토글을 그리지
  않음. 종료 안내는 ext-room의 띠.

### 요구사항: 카드 버튼 (→FR-5, FR-11, US-3.2, US-5.1)
- WHEN 「동기화」를 누르면, THE SYSTEM SHALL `resync()`를 한
  번 부름.
- WHEN 「N화로 이동」·「다시 찾기」를 누르면, THE SYSTEM SHALL
  `openRoomEpisode()`를 한 번 부름. 탭을 앞으로 가져오거나 새로 여는
  동작은 FDH-234 SD-18.
- IF `v.room.link`가 `missing`이면, THEN THE SYSTEM
  SHALL 이 두 버튼을 그리지 않고 링크 없음 본문을 보임.
- WHILE 카드 버튼을 키보드(Enter·Space)로 누르고 있으면, THE
  SYSTEM SHALL 되풀이 입력(`event.repeat` 참)을 무시해 누름 한
  번에 동작 함수를 한 번만 부름. 접기 버튼(`SyncToggle`)은 이 규칙 밖.
  연결 하나의 수신 상한(초당 [비공개], 계약 1-4)에 닿지 않게 함.

### 요구사항: 방장 「다음 화로」 (→FR-7, US-4.1, SD-30, SD-38)
- WHILE 방장이고 `host.canNext`가 참이면, THE SYSTEM SHALL
  HostNearEnd 카드에 「다음 화로」를 그림. 참가자에게는 그리지 않음.
- WHEN 「다음 화로」를 누르면, THE SYSTEM SHALL 확인 창 없이
  `nextEpisode()`를 한 번 부름.
- THE SYSTEM SHALL 버튼 표시를 `canNext`로만 정함. 종료 회차는
  `canNext`가 늘 거짓이라 잠긴 모양으로도 그리지 않음(sync-engine §2
  「다음 화」). 방장이 시청을 끝내는 버튼은 없음(SD-21).
- THE SYSTEM SHALL 방장이 넷플릭스 「다음 화」 버튼을 눌렀을 때 따로
  그리는 것이 없음. 「다음 화로」를 누를 수 있으면 sync-engine이 같은
  동작을 하고(화면은 「다음 화로」를 누른 때와 같음), 없으면 버려 안내도
  없음(sync-engine §2 「다음 화」, SD-38).
- WHILE 방장 탭이 끝 1초 전에 멈췄으면(sync-engine §2
  「회차 끝 대기」, SD-33), THE SYSTEM SHALL `canNext`가
  참이라 HostPausedPlay가 아닌 HostNearEnd를 그림(윗줄
  「중지 · 24:44」).

### 요구사항: 방장 상태 (→FR-3, FR-15, SD-25, SD-28)
- THE SYSTEM SHALL 방장 싱크 바에 재생·멈춤·이동 버튼과 진행 막대를 두지
  않음. 방장 버튼은 카드의 「다시 찾기」·「N화로 이동」·「다음 화로」뿐.
- THE SYSTEM SHALL 방장 보고의 실패·거절을 그리지 않음. 「다시 시도」
  카드도 없음(SD-25).
- WHILE `host.phase`가 `aligning`이면, THE SYSTEM
  SHALL HostAligning을 그림. 내 영상이 없거나 다른 회차면 그 안내가
  먼저(§3.2).
- WHILE 방이 BUFFERING·AD이면, THE SYSTEM SHALL 방장에게
  HostRoomPaused를 그림. 방장 화면의 버퍼링·광고는 넷플릭스가 보여 줌.

### 요구사항: 방장 카드 (→FR-3, US-2.6, SD-15, SD-39)
- WHILE 방장이고 방이 PLAYING이며 §3.2 방장 표의 #8~#15에 걸리지
  않으면, THE SYSTEM SHALL Host에 「내가 방장이에요」 카드를 시간
  제한 없이 그림. 방을 만든 사람·다시 들어온 방장·넘겨받은 방장이
  모두 같음.
- WHILE 방장이 된 지 10,000ms 안이면, THE SYSTEM
  SHALL 같은 카드를 HostIntro로 그림. HostIntro는 #13 자리라
  멈춤·마지막 회차 카드보다 먼저이고 저절로 펼침. 처음 받은 방
  상태의 방장은 `becameHostAtMs`가 없어 HostIntro가
  아님(SD-15).
- THE SYSTEM SHALL Host를 저절로 펼침 목록에 넣지 않음. 사용자가
  접어 두면 다른 변형에서 Host로 돌아와도 접힌 채.

### 요구사항: 멈춤·마지막 회차 (→FR-3, FR-7, SD-35, SD-36)
- WHILE 방이 PAUSED이면, THE SYSTEM SHALL 방장
  HostPausedPlay·참가자 HostPaused를 카드와 함께 그림.
  준비중·BUFFERING·AD·회차 끝 대기는 이 카드가 아님(§3.2).
- WHILE `v.finalNearEnd`가 참이면, THE SYSTEM SHALL 방장
  HostFinalNearEnd·참가자 FinalNearEnd 카드를 그림. 판정은
  sync-engine §2 「다음 화」.
- THE SYSTEM SHALL 네 카드 모두 버튼 없이 그림.

### 요구사항: 참가자 안내 (→FR-2, FR-10, FR-14, SD-31)
- WHILE `v.notice`가 있으면, THE SYSTEM SHALL §3.3 표대로
  그림. 내 영상이 없거나 다른 회차면 그 안내가 먼저(§3.2).
- WHILE HostGone이면, THE SYSTEM SHALL 남은 초를 그 틱의
  `notice.remainingMs`로 셈해 초마다 줄여 그림. 위임 순서·후보는
  말하지 않음(SD-31).
- WHEN `remainingMs`가 null이 되면(0초 지남·유예 중 입장), THE
  SYSTEM SHALL 숫자 없는 HostGoneSoon을 그림.
- WHILE 방이 준비중이고 방장 첫 보고 전이면, THE SYSTEM SHALL
  보고가 없어도 HostSilent가 아닌 WaitingStart를 그림.
  sync-engine은 첫 보고 전에 `host-silent`를 내지 않음
  (sync-engine §5 「안내 표시」). 끊김·새 방장 안내는 그대로
  §3.3.

### 요구사항: 방장이 바뀐 옛 방장 (→FR-4, US-2.5)
- WHEN 지금 방 안에서 `role`이 host에서 participant로 바뀌면,
  THE SYSTEM SHALL 그때부터 10,000ms 동안 HostRevoked를
  그림. 지금 방이 바뀐 뒤 처음 그린 `v`는 바뀜으로 세지 않음.

### 요구사항: 짧은 안내 (→US-3.1, FR-13)
- THE SYSTEM SHALL Snapped·AheadSnapped의 시각을 그 안내를
  처음 그린 순간의 `room.referenceMs`로 고정함.

### 요구사항: 접기·펼치기 (→ARCH §3)
- WHEN `SyncToggle`을 누르면, THE SYSTEM SHALL 접힘을 바꿈.
  접히면 윗줄만 그리고 카드를 그리지 않음.
- WHEN 지금 방 안에서 고른 변형이 바뀌고 새 변형이 §5 「저절로 펼침」 목록에
  있으면, THE SYSTEM SHALL 펼침. 지금 방이 바뀐 뒤 처음 고른 변형으로는
  펼치지 않음. 그리지 않음(`pickBar` null)과 Loading은 바뀌기 전
  변형으로 세지 않음.
- THE SYSTEM SHALL 카드가 없는 변형에는 `SyncToggle`을 그리지
  않음.

### 요구사항: 언어 (→ARCH §3)
- THE SYSTEM SHALL 모든 문구를 react-i18next 키(§3.6)로
  그리고, 패널 언어가 바뀌면 다시 마운트하지 않고 바로 바꿈(FDH-234
  SD-16).

### 요구사항: 접근성 (→ARCH §3)
- WHEN 고른 변형이 바뀌면, THE SYSTEM SHALL 숨은
  `aria-live="polite"` 영역에 새 카드 제목(카드가 없으면 상태 문구)을
  그 순간 값으로 한 번 넣음. 직전에 넣은 문구와 같으면 카드 본문을
  넣음(HostGone → HostGoneSoon). 카드가 없으면 같은 상태 문구를
  다시 넣음(InSync → Snapped). 매초 바뀌는 숫자는 읽히지 않게
  둠. 패널 언어가 바뀌어도 이미 넣은 문구는 다시 넣지 않음.
- THE SYSTEM SHALL ConnectionLost 카드만
  `role="alert"`로 그리고 polite 영역에는 넣지 않음.
- THE SYSTEM SHALL 새 카드가 떠도 포커스를 옮기지 않음.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 읽는 값·부르는 함수

| 무엇 | 출처 |
|---|---|
| 화면 모델 `v` | sync-engine `useSyncViewStore` `{ view: SyncView \| null }`(sync-engine §3.5 칸 그대로. 연결 `connection`·방장 이름 `hostDisplay`·닫힘 `closed`·안내 `notice`·방장 `host` 포함) |
| 동작 | sync-engine `syncActions(roomId)`: `resync`·`openRoomEpisode`·`reconnect`·`nextEpisode` |
| `roomId`·언어 | 골격 P01 자리의 지금 방, 다국어 인스턴스 |

- `v.room`과 `host-away`를 뺀 `notice` 네 종류는 B
  본문(`sync.state` 방송·`GET /v1/rooms/{roomId}/sync`
  응답, ARCH §5.2·§5.3)으로만 생김. 방 스냅샷 `sync`(공유 타입
  `SyncState` 여섯 칸)에는 없어 sync-engine이 조회를 한 번
  부름(SD-17). 싱크 바는 값의 출처를 가리지 않고 `v`만 그림.
  `v.room`이 null인 동안은 Loading(§3.2 #6).

```ts
type BarLocal = { collapsed: boolean; noticeTimeMs: number | null; revokedSinceMs: number | null };
type BarText = { key: string; values?: Record<string, BarArg> };   // 문구 키(앞 `cowatch.sync.` 생략)와 보간 값
type BarArg = string | BarText
  | { fmt: 'clock' | 'target' | 'gap'; ms: number };   // 언어별 형식은 그릴 때 그 순간 언어로 푼다(§3.5)
type BarModel = {
  state: SyncBarState;                  // Figma State=… 이름 그대로(§3.2·§3.3 표의 값). 접힘은 toggle로만
  top: { episode: BarText | null;       // null = 자리표시(Loading)
    host: BarText | null;               // `top.host`, 참가자 화면과 HostRevoked만
    status: string; detail: BarArg | null; tone: 'live' | 'warn' | 'idle' };   // tone = 상태 점 색
  card: { title: string; body: string; values: Record<string, BarArg>; alert: boolean;
    button: null | 'resync' | 'openRoomEpisode' | 'reconnect' | 'nextEpisode';
    buttonLabel: BarText | null } | null;
  toggle: 'open' | 'closed' | null;
};
function pickBar(v: SyncView | null, local: BarLocal): BarModel | null;   // 순수, 같은 입력 → 같은 출력. null = 그리지 않음
```

### 3.2 변형 고르기 (위에서부터 처음 맞는 것)

공통(역할 무관):

| # | 조건 | 변형 |
|---|---|---|
| 1 | `v.closed` = kicked | 그리지 않음(`pickBar` null) |
| 2 | `room.completed` | Completed |
| 3 | `v.closed` = ended | Collapsed(윗줄만), 상태 문구 `status.ended`, 토글 없음 |
| 4 | `v.connection` = stopped·failed | ConnectionLost |
| 5 | `v.connection` = reconnecting | Reconnecting |
| 6 | `v`·`v.room` 중 하나가 null, 또는 `v.connection` = subscribing·null | Loading |
| 7 | `now − revokedSinceMs < 10,000` | HostRevoked |

- `v.connection`의 `ready`·`closed`는 연결 화면이 없음. 닫힌
  방은 #1·#3이 `v.closed`로 고름.

참가자(`role` = participant):

| # | 조건 | 변형 |
|---|---|---|
| 8 | `me.video` = none | NoVideo |
| 9 | `me.video` = other-episode | OtherEpisode |
| 10 | `notice` 있음 | §3.3 표 |
| 11 | `me.waitingNext` | NextWaiting |
| 12 | `room.status` = PREPARING | WaitingStart |
| 13 | `me.syncing` | Syncing |
| 14 | `me.syncNeeded` | PLAYING이면 Drift, PAUSED면 PausedDrift |
| 15 | `now − aheadCorrectedAtMs < 3,000` | AheadSnapped |
| 16 | PLAYING, `now − alignedAtMs < 3,000` | Snapped |
| 17 | PAUSED | HostPaused(카드) |
| 18 | `v.finalNearEnd` | FinalNearEnd |
| 19 | PLAYING | InSync |

방장(`role` = host):

| # | 조건 | 변형 |
|---|---|---|
| 8 | `me.video` = none | PREPARING이면 HostNoVideoReady, 아니면 HostNoVideo |
| 9 | `me.video` = other-episode | HostOtherEpisode |
| 10 | `host.phase` = aligning | HostAligning |
| 11 | `host.canNext` | HostNearEnd |
| 12 | PREPARING | HostReady |
| 13 | `now − becameHostAtMs < 10,000` | HostIntro |
| 14 | PAUSED | HostPausedPlay |
| 15 | `v.finalNearEnd` | HostFinalNearEnd |
| 16 | PLAYING / 그 밖(BUFFERING·AD) | Host(카드, SD-39) / HostRoomPaused |

- 방장인데 `v.host`가 null이면 `phase` idle·`canNext`
  거짓·`becameHostAtMs` null로 보고 고름
- 접힘이면 같은 변형을 윗줄만 그림(Figma
  Collapsed·HostCollapsed).

### 3.3 참가자 안내 (`notice` → 변형)

| `notice.kind` | 변형 | 윗줄 상태 문구 | 카드 |
|---|---|---|---|
| host-away, `remainingMs` 있음 | HostGone | `status.hostAway` | `card.hostAway.title` / `.body`(`seconds` = `countdown(remainingMs)`) |
| host-away, `remainingMs` null | HostGoneSoon | `status.hostAway` | `card.hostAway.title` / `.bodySoon` |
| new-host | NewHostConnecting | `status.newHost`(방장 이름 `top.host` 함께) | 없음 |
| host-silent | HostSilent | `status.hostSilent` | `card.hostSilent.*` |
| host-ad | HostAd | `status.hostAd` | `card.hostAd.*` |
| host-buffering | HostBuffering | `status.hostBuffering` | 없음 |

- 순서(끊김 > 새 방장 연결 중 > 신호 없음 > 광고 > 버퍼링)는
  sync-engine이 `notice` 하나로 정함(sync-engine §2
  「참가자 안내」). 싱크 바는 다시 가리지 않음.
- 안내 카드에는 버튼이 없음.

### 3.4 윗줄·카드 문구

| 변형 | 윗줄 상태 · 세부 | 카드 제목 / 본문 | 버튼 → 동작 |
|---|---|---|---|
| Completed | `status.completed` | `card.completed.*` | 없음 |
| 방 종료(§3.2 #3) | `status.ended` | 없음 | 없음 |
| ConnectionLost | `status.stopped` | `card.connectionLost.*` | `button.reconnect` → `reconnect()` |
| Reconnecting | `status.stopped` | `card.reconnecting.*` | 없음 |
| Loading | `status.loading` | 없음 | 없음 |
| HostRevoked | `status.revoked`(방장 이름 `top.host` 함께) | `card.hostRevoked.*` | 없음 |
| NoVideo | `status.stopped` | `card.noVideo.*` | `button.findVideo` → `openRoomEpisode()` |
| OtherEpisode | 방 · `detail.otherEpisode` | `card.otherEpisode.*` | `button.goToEpisode` → `openRoomEpisode()` |
| §3.3 안내 | §3.3 | §3.3 | 없음 |
| NextWaiting | `status.waitingNext` | `card.nextWaiting.title`(종료 회차는 `.titleFinal`) / `.body` | 없음 |
| WaitingStart | 방 | `card.waitingStart.*` | 없음 |
| Syncing | `status.syncing` | 없음 | 없음 |
| Drift · PausedDrift | 방 · `detail.behind` | `card.drift.*` · `card.pausedDrift.*` | `button.resync` → `resync()` |
| AheadSnapped · Snapped | 방 · `detail.aheadSnapped` · `detail.snapped` | 없음 | 없음 |
| HostPaused | 방 · 시각 | `card.pausedByHost.*` | 없음 |
| FinalNearEnd · HostFinalNearEnd | 방 · 시각 | `card.finalNearEnd.*` | 없음 |
| InSync | 방 · 시각 | 없음 | 없음 |
| HostNoVideoReady | 방 · 시각 | `card.hostNoVideo.title` / `.bodyReady` | `button.findVideo` → `openRoomEpisode()` |
| HostNoVideo | `status.hostNoVideo` | `card.hostNoVideo.title` / `.body` | `button.findVideo` → `openRoomEpisode()` |
| HostOtherEpisode | `status.hostOtherEpisode` | `card.otherEpisode.title` / `card.hostOtherEpisode.body` | `button.goToEpisode` → `openRoomEpisode()` |
| HostAligning | `status.aligning` | 없음 | 없음 |
| HostNearEnd | 방 · 시각 | `card.hostNearEnd.*` | `button.next` → `nextEpisode()` |
| HostReady · HostIntro · Host | 방 · 시각 | `card.hostReady.*` · `card.hostIntro.*` · `card.hostIntro.*` | 없음 |
| HostPausedPlay | 방 · 시각 | `card.hostPausedPlay.*` | 없음 |
| HostRoomPaused | 방 · 시각 | 없음 | 없음 |

- 「방」 = 방 상태 문구 `status.preparing`·
  `.playing`·`.paused`(BUFFERING·AD는 `.paused`)
- 「시각」 = 세부 `clock(room.referenceMs)`. PLAYING이면
  쓰지 않음
- `room.link` = missing이면 `button.findVideo`·
  `button.goToEpisode`를 빼고 본문을
  `card.linkMissing.body`로 바꿈

### 3.5 형식 규칙 (`format`, 언어를 인자로 받음)

| 함수 | 규칙 | 예 |
|---|---|---|
| `clock(ms)` | 초 내림. 1시간 미만 `m:ss`, 이상 `h:mm:ss` | 724,999 → `12:04` · 4,330,000 → `1:12:10` |
| `target(ms)` | ko는 `clock` + 「으로」(끝 숫자 0·3·6) 또는 「로」, en은 `clock` 그대로 | 870,000 → `14:30으로` · 724,000 → `12:04로` |
| `gap(diffMs)` | s = `ceil(\|d\| / 1000)`. s < 60 → s초 / `{s}s`, 그 밖 m = `floor(s / 60)`, m < 60 → m분 / `{m}m`, 그 밖 h = `floor(m / 60)` → h시간 / `{h}h` | −3,001 → 4초 · −72,000 → 1분 |
| `countdown(ms)` | `max(1, ceil(ms / 1000))` | 9,001 → 10 · 0 → 1 |
| `episodeLabel(e)` | season·episode 둘 다 있으면 `top.episode`, episode만 `top.episodeOnly`, episode null `top.episodeUnknown` | (1, 5) → 시즌 1 · 5화 |

- 윗줄 오른쪽 = 상태 문구, 세부가 있으면 ` · ` + 세부. 시각
  세부(「중지 · 14:52」)는 `clock` 값 그대로.
- 방 회차 `episode`가 null이면(지원 목록에서 빠진 작품, 계약 4-1)
  버튼은 `button.goToRoomEpisode`, 그 밖 문구의
  `{{episode}}`는 `?`로 채움.
- 방장 이름은 `v.hostDisplay.nickname`이고, 그것이나
  `hostDisplay`가 null이면 `top.unknownName`.

### 3.6 문구 (키 앞 `cowatch.sync.` 생략)

- 키별 ko·en 문구는 [texts.md](texts.md)(확장 i18n 번들의
  원본). 이 문서는 키로 가리키고, 케이스는 ko 문구로 확인함.
- 복수형 키(`_one`·`_other`)를 두지 않음. ko·en 키 집합과 보간
  이름이 같아야 함.
- 이전·다음 회차 번호는 문구에 넣지 않음. `sync.state`는 지금 회차만
  담아(ARCH §5.2) 문구의 번호는 방 회차 `{{episode}}` 하나.

### 3.7 화면 정본 (Figma)

- 컴포넌트: `FDH233/SyncBar` `3544:254`(§3.2·§3.3 표의
  변형 중 36종, 나머지는 §8) · `FDH233/SyncToggle`
  `3948:6158`(Open·Closed)
- 화면: 섹션 P `3546:103`(P0~P7·P9·P12~P19) · H
  `3546:709`(H0~H2·H4·H5·H10·H11·H20~H24) · E
  `3546:1148`(E1~E5·E8), 흐름 `3556:2228`, README
  `3548:2228`. 라이트·다크 한 벌씩
- 값(색·간격·크기)은 Figma, 이름은 Astryx 시맨틱 토큰. 상태 점
  색·아이콘·카드 유무는 변형마다 Figma 그대로. Host 카드만 Figma와
  다름(SD-39, §8)
  - 왕관(Figma `3544:118`): 윗줄 14px, 카드 18px. 왕관이
    붙는 방장 변형(Host·HostIntro·HostRoomPaused·
    HostPausedPlay·HostNearEnd·HostFinalNearEnd)의
    윗줄 상태 문구는 `text-primary`. 두 크기는 Astryx 아이콘
    눈금(12·16·20·24) 밖이라 크기만 따로 줌(SD-39)
  - 카드 버튼은 검은 버튼(`primary`, 「N화로 이동」 포함).
    「다시 찾기」만 흰 버튼(`secondary`)
  - 윗줄 상태 문구 앞 시계 아이콘: NextWaiting·HostAd·
    HostBuffering. HostOtherEpisode 윗줄은 아이콘 없음
- 문구는 texts.md가 정본(§3.6). Figma와 다른 곳은 §8 역반영 목록
- 패널 세로 배치(위에서부터): P01 `RoomFrame`의 `header`
  자리에 채팅 머리(`ChatHeader`, cleanbot-ui §2 「헤더
  바」) → `banner` 자리에 방 종료
  띠(ext-room) → `syncBar` 자리에 싱크 바(높이 = 내용, 줄지 않음,
  안쪽 스크롤 없음) → 본문 자리에 채팅 목록(남은 높이) → 입력창

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

고정값: 방 시즌 1 5화(`cowatchEpisodeId` 525), 12화 532(종료
회차). 내 영상 길이 1,485,000(24:45), `nextAtMs`
1,336,500. 12:04 = 724,000 · 14:30 = 870,000 ·
14:52 = 892,000. 방장 미나(U1), 준호(U2). 기본 `v`: 참가자,
`connection` ready, `closed`·`notice` null,
`hostDisplay` 미나, PLAYING, `referenceMs` 724,000,
`link` ok, `me.video` match,
`syncNeeded`·`syncing`·`waitingNext` 거짓, `now`
100,000. 방장 기본은 `role` host, `host.phase`
reporting, `canNext` 거짓, `becameHostAtMs` null.
「버튼 X」 = `getByRole('button', {name: X})`. 지운 케이스는
번호를 남기고 「없음」으로 둠(번호는 다시 쓰지 않음).

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | U WaitingStart | PREPARING, `referenceMs` 0 | WaitingStart, 윗줄 「준비중」, 본문 「방장이 넷플릭스에서 재생하면 5화 처음부터…」, 버튼 없음 | (→FR-6, US-1.1, US-1.2, SD-5) |
| 2 | 없음(SD-30) | — | — | (→SD-30) |
| 3 | 없음(SD-30) | — | — | (→SD-30) |
| 4 | 없음(SD-30) | — | — | (→SD-30) |
| 5 | U InSync | 기본, `diffMs` −2,000 | InSync 「재생 중」, 카드·토글 없음 | (→FR-5, US-3.2) |
| 6 | U Snapped | `alignedAtMs` 99,000 / 97,000 | 「재생 중 · 12:04로 맞춤」 / InSync | (→FR-1, US-3.1) |
| 7 | U Snapped 시각 고정 | 6에서 `now` 101,000·`referenceMs` 726,000 | 여전히 「12:04로 맞춤」 | (→FR-1, US-3.1) |
| 8 | U AheadSnapped | `aheadCorrectedAtMs` 99,500 | 「재생 중 · 12:04로 맞췄어요」, 카드 없음 | (→FR-13, US-3.6, SD-13) |
| 9 | U Drift | `syncNeeded`, `diffMs` −12,000 | 「재생 중 · 12초 뒤」, 카드 「방 기준보다 12초 뒤예요」, 버튼 동기화 | (→FR-5, US-3.2, SD-4) |
| 10 | U Syncing | `syncing`·`syncNeeded` 참 | Syncing 「방 기준으로 맞추는 중…」, 버튼 없음 | (→FR-5, US-3.3) |
| 11 | U HostPaused | PAUSED 892,000 | 「중지 · 14:52」, 「방장이 멈췄어요」 / 「방장이 재생하면 함께 이어져요」, 버튼 없음 | (→FR-2, US-2.1, SD-36) |
| 12 | U PausedDrift | PAUSED 892,000, `syncNeeded`, `diffMs` −60,000 | 「중지 · 1분 뒤」, 「방은 14:52에서 중지됐어요」 / 「14:52까지 재생한 뒤 멈춰요. 동기화하면 바로 14:52로 가요」 | (→FR-5, US-3.4, SD-13) |
| 13 | U OtherEpisode | `me.video` other-episode | 「재생 중 · 다른 회차」, 버튼 「5화로 이동」 | (→FR-11, US-3.5) |
| 14 | U NextWaiting | `waitingNext` 참 | NextWaiting, 윗줄 「다음 화 대기중」, 「방장이 넘기면 다음 화로 가요」, 버튼 없음 | (→FR-7, US-4.3, SD-30) |
| 15 | U NextWaiting 종료 회차 | 14에서 `finalEpisode` 참 | 제목 「방장 화면이 끝나면 시청이 끝나요」 | (→FR-7, US-4.4, SD-32) |
| 16 | U Completed | 12화 `completed` 참 + `closed` ended | Completed 「시청 완료」, 「…마지막 회차(12화)가 끝났어요」, 버튼 없음 | (→FR-7, US-4.4) |
| 17 | U NoVideo | `me.video` none | 「싱크 멈춤」, 「영상이 보이지 않습니다」, 버튼 다시 찾기 | (→FR-11, US-5.1) |
| 18 | U Reconnecting | `connection` reconnecting | Reconnecting, 버튼 없음 | (→FR-1, ARCH §3) |
| 19 | U Loading | `v` null / `room` null / `connection` subscribing | 셋 다 Loading 「싱크 불러오는 중…」, 토글 없음 | (→FR-1, ARCH §3) |
| 20 | U 강퇴 | `closed` kicked, `connection` stopped | `pickBar` null, 아무것도 그리지 않음(ConnectionLost·Loading 아님) | (→FR-1, FDH-234 SD-20) |
| 21 | U 방 종료 | `closed` ended, `completed` 거짓, 방장 PLAYING | 윗줄만 「시즌 1 · 5화」·「방 종료」, 카드·토글 없음 | (→FR-1, FDH-234 SD-20) |
| 22 | U ConnectionLost | `connection` stopped / failed | 둘 다 ConnectionLost, 버튼 다시 연결 | (→FR-1, ARCH §3, FDH-234 SD-23) |
| 23 | C Collapsed | 9 상태 + 접힘 | 윗줄 「재생 중 · 12초 뒤」 + 버튼 「싱크 바 펼치기」(`aria-expanded` false), 카드 없음 | (→FR-5, ARCH §3) |
| 24 | U HostReady | 방장, PREPARING, `referenceMs` 0 | HostReady 「준비중 · 0:00」, 「방을 만들었어요 · 내가 방장」 / 「넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 시작해요」, 버튼 없음 | (→FR-6, US-1.2, SD-5, SD-25, SD-36) |
| 25 | 없음(SD-25) | — | — | (→SD-25) |
| 26 | U HostNoVideoReady | 방장 PREPARING 0, `me.video` none | HostNoVideoReady 「준비중 · 0:00」, 「넷플릭스 재생 화면을 열면 시작할 수 있어요」, 버튼 다시 찾기 | (→FR-6, FR-11, US-5.1, SD-8) |
| 27 | U Host | 방장 PLAYING | Host 「재생 중」, 「내가 방장이에요」 / 「넷플릭스에서 조작하면 모두에게 적용돼요」, 토글 있음, 버튼 없음 | (→FR-3, US-2.6, SD-25, SD-39) |
| 28 | U HostIntro | `becameHostAtMs` 98,000 / 90,000 / PREPARING에서 98,000 | HostIntro 「넷플릭스에서 조작하면 모두에게 적용돼요」 / Host(같은 카드) / HostReady | (→FR-3, SD-25, SD-39) |
| 29 | U 방장 PAUSED | 방장 PAUSED 892,000 | HostPausedPlay 「중지 · 14:52」, 「방이 멈춰 있어요」 / 「넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 이어서 봐요」, 버튼 없음 | (→FR-2, FR-3, US-2.1, SD-36) |
| 30 | 없음(SD-4) | — | — | (→SD-4) |
| 31 | 없음(SD-4) | — | — | (→SD-4) |
| 32 | U HostNoVideo | 방장 PLAYING none / PAUSED 892,000 none | 둘 다 「내 화면 영상 없음」, 「넷플릭스 재생 화면을 열면 방 위치에 바로 맞춰요」, 버튼 다시 찾기 | (→FR-11, FR-15, US-5.3, SD-8, SD-28) |
| 33 | U HostOtherEpisode | 방장 `me.video` other-episode, `host.phase` aligning | 「내 화면 다른 회차」, 「다른 회차를 보고 있어요」 / 「방은 5화를 보고 있어요. 5화로 가면 방 위치에 맞춰요」, 버튼 「5화로 이동」 | (→FR-11, US-3.5, SD-8) |
| 34 | 없음(SD-25) | — | — | (→SD-25) |
| 35 | 없음(SD-25) | — | — | (→SD-25) |
| 36 | 없음(SD-25) | — | — | (→SD-25) |
| 37 | 없음(SD-25) | — | — | (→SD-25) |
| 38 | 없음(SD-25) | — | — | (→SD-25) |
| 39 | 없음(SD-25) | — | — | (→SD-25) |
| 40 | U HostNearEnd | 방장 `canNext` 참, `referenceMs` 1,340,000 | HostNearEnd 「재생 중」, 「5화가 곧 끝나요」 / 「「다음 화로」를 누르면 모두 다음 화로 넘어가요」, 버튼 다음 화로 | (→FR-7, US-4.1, SD-30) |
| 41 | 없음(SD-30) | — | — | (→SD-30) |
| 42 | 없음(SD-25) | — | — | (→SD-25) |
| 43 | 없음(SD-30) | — | — | (→SD-30) |
| 44 | 없음(SD-21) | — | — | (→SD-21) |
| 45 | 없음(SD-21) | — | — | (→SD-21) |
| 46 | 없음(SD-30) | — | — | (→SD-30) |
| 47 | 없음(SD-30) | — | — | (→SD-30) |
| 48 | 없음(SD-30) | — | — | (→SD-30) |
| 49 | 없음(SD-30) | — | — | (→SD-30) |
| 50 | U HostRevoked | `role` participant, `revokedSinceMs` 99,000, `hostDisplay` 준호 | 윗줄 「방장 준호」·「참가자로 바뀜」, 「방장이 준호 님으로 바뀌었어요」 / 「이제 준호 님을 따라 봐요」, 버튼 없음 | (→FR-4, US-2.5) |
| 51 | C HostRevoked 시작과 끝 | 방장 기본 → `role` participant(`hostDisplay` 준호), 이어 `now` +9,999 / +10,000 / 방 A 방장인 채 지금 방이 B(참가자)로 바뀜 | HostRevoked / InSync / B는 InSync(HostRevoked 없음) | (→FR-4, US-2.5) |
| 52 | C HostCollapsed | 28 HostIntro + 접힘 | 윗줄 「재생 중」 + 펼치기 버튼, 카드 없음 | (→FR-3, ARCH §3) |
| 53 | U 우선: 끝남 | `completed` 참 + `connection` stopped + `syncNeeded` | Completed | (→FR-7, US-4.4) |
| 54 | U 우선: 내 영상 | 참가자 none + `syncNeeded` + `notice` host-ad | NoVideo | (→FR-11, US-5.1) |
| 55 | 없음(SD-25) | — | — | (→SD-25) |
| 56 | 없음(SD-25) | — | — | (→SD-25) |
| 57 | 없음(SD-30) | — | — | (→SD-30) |
| 58 | U 링크 없음 | 참가자 none + `link` missing / 방장 PREPARING none + missing / 방장 other-episode + missing | 버튼 없음, 본문 「이 회차는 넷플릭스 링크가 없어 열 수 없어요」(셋 다) | (→FR-11, ARCH §7) |
| 59 | U 시각 | 0 · 724,999 · 3,599,000 · 3,600,000 · 4,330,000 | `0:00` · `12:04` · `59:59` · `1:00:00` · `1:12:10` | (→FR-2) |
| 60 | U 차이 | −3,001 · −12,000 · −59,500 · −72,000 · −3,600,000 | ko 4초·12초·1분·1분·1시간 / en 4s·12s·1m·1m·1h | (→FR-5, US-3.2) |
| 61 | 없음(SD-30) | — | — | (→SD-30) |
| 62 | U 카운트다운 | 10,000 · 9,001 · 9,000 · 1 · 0 | 10 · 10 · 9 · 1 · 1 | (→FR-14, SD-31) |
| 63 | U 「으로」·「로」 | 870,000 · 724,000 · 0 · 723,000 · 726,000 · 721,000 | 14:30으로 · 12:04로 · 0:00으로 · 12:03으로 · 12:06으로 · 12:01로. en은 시각만 | (→FR-1, US-3.1) |
| 64 | U 회차·이름 | (1,5) / (null,5) / (null,null) · 닉네임 null | 「시즌 1 · 5화」·「S1 · E5」 / 「5화」 / 「회차 정보 없음」, 버튼 「방 회차로 이동」 · 「방장 알 수 없음」 | (→FR-11) |
| 65 | 없음(SD-25) | — | — | (→SD-25) |
| 66 | 없음(SD-25) | — | — | (→SD-25) |
| 67 | 없음(SD-25) | — | — | (→SD-25) |
| 68 | 없음(SD-25) | — | — | (→SD-25) |
| 69 | 없음(SD-25) | — | — | (→SD-25) |
| 70 | 없음(SD-25) | — | — | (→SD-25) |
| 71 | 없음(SD-25) | — | — | (→SD-25) |
| 72 | 없음(SD-25) | — | — | (→SD-25) |
| 73 | 없음(SD-25) | — | — | (→SD-25) |
| 74 | 없음(SD-25) | — | — | (→SD-25) |
| 75 | 없음(SD-25) | — | — | (→SD-25) |
| 76 | 없음(SD-25) | — | — | (→SD-25) |
| 77 | 없음(SD-25) | — | — | (→SD-25) |
| 78 | 없음(SD-25) | — | — | (→SD-25) |
| 79 | 없음(SD-25) | — | — | (→SD-25) |
| 80 | 없음(SD-21) | — | — | (→SD-21) |
| 81 | 없음(SD-21) | — | — | (→SD-21) |
| 82 | 없음(SD-21) | — | — | (→SD-21) |
| 83 | 없음(SD-21) | — | — | (→SD-21) |
| 84 | C 다음 화로 | 40에서 버튼 다음 화로 | `nextEpisode` 곧바로 1회, 창 없음 | (→FR-7, US-4.2, SD-30) |
| 85 | 없음(SD-30) | — | — | (→SD-30) |
| 86 | C 참가자 버튼 | 9 동기화 / 13 5화로 이동 / 17 다시 찾기 / 22 다시 연결 | `resync` / `openRoomEpisode` / `openRoomEpisode` / `reconnect` 각 1회 | (→FR-5, FR-11, ARCH §3) |
| 87 | C 접기 | 28 HostIntro에서 버튼 싱크 바 접기 | 카드 사라짐, 버튼 이름 「싱크 바 펼치기」, `aria-expanded` false. 다시 누르면 돌아옴 | (→FR-2, ARCH §3) |
| 88 | C 저절로 펼침 | 접힘 → 9(Drift) → 111(HostGone) | Drift는 접힌 채, HostGone에서 펼쳐짐 | (→FR-14, ARCH §3) |
| 89 | C 펼침 목록 | 접힘에서 각각 HostGone·HostGoneSoon·HostSilent·HostAd·HostRevoked·ConnectionLost·Reconnecting·Completed·HostIntro·HostNearEnd·NextWaiting·HostPausedPlay·HostFinalNearEnd·HostPaused·FinalNearEnd / OtherEpisode·NoVideo·HostNoVideo·HostOtherEpisode·Drift·Host | 앞 묶음은 펼쳐짐 / 뒤 묶음은 접힌 채 | (→FR-2, ARCH §3, SD-35, SD-36, SD-39) |
| 90 | C 접은 채 같은 카드 | HostGone에서 사용자가 접음, 초가 바뀜 | 접힌 채 | (→FR-14, ARCH §3) |
| 91 | C 방 바꿔도 유지 | 접힘 → 지금 방이 B로 바뀌고 B의 첫 변형이 HostGone(그 사이 Loading을 지나도 같음), 이어 B 안에서 HostSilent / 패널 다시 열기 | 첫 변형에는 접힌 채, HostSilent에서 펼쳐짐 / 펼쳐짐 | (→FR-2, ARCH §3) |
| 92 | C 언어 바꿈 | 9 상태에서 ko → en | 「Playing · 12s behind」, 「You're 12s behind the room」, 버튼 Sync now. 다시 마운트 없음 | (→FR-5, ARCH §3) |
| 93 | U 문구 묶음 | ko·en 번들 | 키 집합 같음, 키마다 보간 이름 같음, `_one`·`_other` 없음 | (→FR-2, ARCH §3) |
| 94 | C 읽어 주기 | InSync → Drift, 이어 차이 12 → 13초 | polite 영역에 「방 기준보다 12초 뒤예요」 1회, 13초에는 새로 넣지 않음 | (→FR-5, SC-4) |
| 95 | C 끊김 읽기 | HostGone 42 → 41 → … → HostGoneSoon | polite에 시작 때 「방장 연결이 끊겼어요」 1회, 초에는 넣지 않음, HostGoneSoon에서 「곧 새 방장이 정해져요」 1회 | (→FR-14, SD-31) |
| 96 | C 경고 카드 | ConnectionLost / HostGone·HostRevoked | 카드 `role="alert"`, polite 영역 변화 없음 / `role="alert"` 없음, polite 1회 | (→FR-1, ARCH §3) |
| 97 | 없음(SD-25) | — | — | (→SD-25) |
| 98 | C 포커스 순서 | 40에서 Tab | 접기 → 다음 화로 | (→FR-7) |
| 99 | C 포커스 안 옮김 | 채팅 입력창에 포커스, Drift·HostGone·ConnectionLost가 뜸 | 포커스 입력창 그대로 | (→FR-5, FR-14) |
| 100 | C 참가자는 「다음 화로」 없음 | 참가자 기본, `referenceMs` 1,340,000(`host` null) | InSync, 「다음 화로」 없음 | (→FR-7, SD-30) |
| 101 | B 패널 배치 | 확장 패널 380×560, 9 상태 → 접음 | 위에서부터 채팅 머리 → 싱크 바 → 목록 → 입력창. 접힌 싱크 바 높이 45px±2, 목록이 남은 높이를 가짐 | (→FR-2, ARCH §3) |
| 102 | B 긴 이름 | 방장 닉네임 30자, 패널 폭 320px | 방장 이름만 말줄임, 회차·상태 문구 온전, 가로 스크롤 없음 | (→FR-2, ARCH §3) |
| 103 | 없음(SD-32) | — | — | (→SD-32) |
| 104 | 없음(SD-32) | — | — | (→SD-32) |
| 105 | U 종료 회차 90% | 방장 12화 PLAYING `finalEpisode` 참, `v.finalNearEnd` 참, `referenceMs` 1,340,000, `canNext` 거짓, `nextAtMs` null | HostFinalNearEnd(#123), 「다음 화로」 없음 | (→FR-7, US-4.4, SD-21, SD-30, SD-35) |
| 106 | 없음(SD-32) | — | — | (→SD-32) |
| 107 | 없음(SD-25) | — | — | (→SD-25) |
| 108 | 없음(SD-25) | — | — | (→SD-25) |
| 109 | B 종료 띠 자리 | 확장 패널 380×560, 방장 PLAYING에서 `closed` ended | 위에서부터 채팅 머리 → 종료 띠 → 싱크 바 윗줄 「방 종료」 → 목록 → 입력창. 싱크 바에 버튼 없음 | (→FR-2, FDH-234 SD-20) |
| 110 | C 카드 버튼 키 누르고 있기 | 9 동기화에 Enter·Space를 각각 누른 채 되풀이 입력 4번 뒤 뗌 / 40 다음 화로에 Enter 되풀이 4번 | `resync` 누름마다 1회(합계 2회) / `nextEpisode` 1회 | (→FR-5, FR-7, 계약 1-4) |
| 111 | U HostGone | `notice` host-away, `remainingMs` 42,000 | HostGone, 윗줄 「방장 연결 끊김」, 「방장 연결이 끊겼어요」 / 「42초 뒤 새 방장이 정해져요」, 버튼 없음 | (→FR-14, US-6.1, SD-31) |
| 112 | U 끊김 초 | 111에서 `remainingMs` 41,001 / 41,000 / 1 | 「42초 뒤…」 / 「41초 뒤…」 / 「1초 뒤…」 | (→FR-14, US-6.1, SD-31) |
| 113 | U HostGoneSoon | `notice` host-away, `remainingMs` null | HostGoneSoon, 윗줄 「방장 연결 끊김」, 본문 「곧 새 방장이 정해져요」, 숫자 없음 | (→FR-14, US-6.2, SD-31) |
| 114 | U NewHostConnecting | `notice` new-host, `hostDisplay` 준호 | 윗줄 「방장 준호」·「새 방장 연결 중…」, 카드·토글 없음 | (→FR-15, US-6.4, SD-28) |
| 115 | U HostSilent | `notice` host-silent | 「방장 신호 없음」, 「방장 신호가 없어요」 / 「마지막 신호대로 이어 가요. 신호가 오면 바로 맞춰요」, 버튼 없음 | (→FR-10, US-5.2, SD-27) |
| 116 | U HostAd | 방 AD, `notice` host-ad | 「방장 광고 대기」, 「방장이 광고를 보고 있어요」 / 「광고가 끝나면 함께 이어 봐요」, 버튼 없음 | (→FR-2, US-2.4, SD-26) |
| 117 | U HostBuffering | 방 BUFFERING, `notice` host-buffering | HostBuffering 「방장 버퍼링 대기」, 카드·토글 없음 | (→FR-2, US-2.3, SD-26) |
| 118 | U 안내 우선 | host-away + `syncNeeded` + `waitingNext` / host-silent + PREPARING / host-away + `me.video` other-episode | HostGone / HostSilent / OtherEpisode | (→FR-10, FR-11, FR-14) |
| 119 | U HostAligning | 방장 `host.phase` aligning, `me.video` match / finding | 둘 다 HostAligning 「방 위치에 맞추는 중…」, 카드·토글 없음 | (→FR-15, US-1.3, US-6.4, SD-28) |
| 120 | U 방장 우선 | aligning + `me.video` none / aligning + other-episode / aligning + `becameHostAtMs` 98,000 / `canNext` + `becameHostAtMs` 98,000 | HostNoVideo / HostOtherEpisode / HostAligning / HostNearEnd | (→FR-7, FR-11, FR-15, SD-28) |
| 121 | U 방장 버퍼링·광고 | 방장, 방 BUFFERING / AD, `referenceMs` 892,000 | 둘 다 HostRoomPaused 「중지 · 14:52」, 카드 없음 | (→FR-2, SD-26) |
| 122 | U 방장 버튼 | §3.2 방장 표의 변형 전부와 공통 #4 | 버튼은 「다시 찾기」·「5화로 이동」·「다음 화로」·「다시 연결」뿐, 「다시 시도」·재생·멈춤·탐색 바 없음 | (→FR-3, SD-25) |
| 123 | U HostFinalNearEnd | 방장 12화 PLAYING `finalEpisode` 참, `v.finalNearEnd` 참, `referenceMs` 1,340,000 | HostFinalNearEnd 「재생 중」, 「마지막 회차예요」 / 「12화가 끝나면 같이보기가 끝나요」, 버튼 없음, 토글 있음 | (→FR-7, US-4.4, SD-35) |
| 124 | U FinalNearEnd | 참가자 12화 PLAYING `finalEpisode` 참, `v.finalNearEnd` 참 / 거짓 | FinalNearEnd, 윗줄 「방장 미나」·「재생 중」, 「마지막 회차예요」 / 「12화가 끝나면 같이보기가 끝나요」, 버튼 없음 / InSync | (→FR-7, US-4.4, SD-35) |
| 125 | U HostPausedPlay | 방장 PAUSED 892,000 / BUFFERING·AD 892,000 / PAUSED 1,484,000 + `canNext` 참(회차 끝 대기) | HostPausedPlay 「중지 · 14:52」, 「방이 멈춰 있어요」 / 「넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 이어서 봐요」, 버튼 없음 / 둘 다 카드 없는 HostRoomPaused / HostNearEnd 「중지 · 24:44」 | (→FR-3, US-2.1, SD-33, SD-36) |
| 126 | U 참가자 HostPaused 카드 | 참가자 PAUSED 892,000 / 같은 방 + `syncNeeded`·`diffMs` −60,000 / PREPARING 0 / BUFFERING + `notice` host-buffering | HostPaused 「중지 · 14:52」, 「방장이 멈췄어요」 / 「방장이 재생하면 함께 이어져요」, 버튼 없음, 「재생 버튼」 문구 없음 / PausedDrift / WaitingStart(본문 그대로) / HostBuffering(카드 없음) | (→FR-2, US-2.1, SD-36) |
| 127 | U HostReady 본문 | 방장 PREPARING 0 / 참가자 PREPARING 0 | 본문 「넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 시작해요」 / WaitingStart 본문 「방장이 넷플릭스에서 재생하면 5화 처음부터…」 그대로 | (→FR-6, US-1.2, SD-36) |
| 128 | U 멈춤·마지막 회차 우선 | `v.finalNearEnd` 참에 더해 방장 `canNext` / PREPARING / `becameHostAtMs` 98,000 / PAUSED / 없음 / BUFFERING · 참가자 `waitingNext` / `syncNeeded` / PAUSED + `syncNeeded` / `aheadCorrectedAtMs` 99,500 / `alignedAtMs` 99,000 / PAUSED / 없음 | HostNearEnd / HostReady / HostIntro / HostPausedPlay / HostFinalNearEnd / HostFinalNearEnd · NextWaiting / Drift / PausedDrift / AheadSnapped / Snapped / HostPaused / FinalNearEnd | (→FR-3, FR-7, SD-35, SD-36) |
| 129 | U Host 카드는 늘 | 방장 PLAYING, `becameHostAtMs` null(방을 만든 사람·다시 들어온 방장) / 90,000(넘겨받은 지 10초 지남) / 98,000 + `now` 108,000·200,000 / 방 BUFFERING / `host.phase` aligning | 셋 다 Host 「내가 방장이에요」, 토글 있음 / HostRoomPaused 카드 없음 / HostAligning 카드 없음 | (→FR-3, US-2.6, SD-15, SD-39) |
| 130 | C Host 접은 채 | 27 Host에서 싱크 바 접기 → 방 BUFFERING(HostRoomPaused) → 다시 PLAYING(Host) / 28 HostIntro에서 싱크 바 접기 → `now` +10,000(Host) | 계속 접힌 채, 윗줄 「재생 중」, 카드 없음 / 접힌 채, 카드 없음 | (→FR-3, ARCH §3, SD-39) |
| 131 | C 왕관 값 | 27 Host / 참가자 기본(InSync) | 윗줄 왕관 14px, 「재생 중」 `text-primary`, 카드 왕관 18px / 왕관 없음, 「재생 중」은 `text-primary` 아님 | (→FR-3, SD-39) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 로컬 상태(영속 저장 없음)
  - `collapsed`: 패널 하나에 하나(Zustand
    `useSyncBarUiStore`). 지금 방이 바뀌어도 그대로, 패널을 다시
    열면 펼침
  - `SyncBar` 컴포넌트 상태: 지금 방 `roomId`를 키로 다시 만들고,
    방이 바뀌면 모두 지움
    - `noticeTimeMs`·`revokedSinceMs`: 그 변형이 끝나면
      지움. `revokedSinceMs`는 그린 HostRevoked가 더 위
      변형에 가려질 때와 10초 안에 다시 방장이 될 때도 지움
    - 직전 변형·직전 `role`·마지막으로 넣은 polite 문구
  - 저절로 펼침의 직전 변형에는 그리지 않음·Loading을 넣지 않음(§2
    「접기·펼치기」)
- 저절로 펼침 목록. 그 밖(자주 바뀌는 차이·다른 회차·영상 없음·한 줄 변형·
  방장 Host 카드)은 접힘을 두고 윗줄로만 알림
  - 참가자·공통: NextWaiting · Completed · HostPaused ·
    FinalNearEnd
  - 연결: Reconnecting · ConnectionLost
  - 참가자 안내: HostGone · HostGoneSoon · HostSilent ·
    HostAd
  - 방장: HostIntro · HostRevoked · HostNearEnd ·
    HostPausedPlay · HostFinalNearEnd
- 화면은 sync-engine이 250ms마다 `view`를 고칠 때 다시 그림. 표시
  시간(끊김 초 포함) 오차는 최대 250ms

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **sync-engine 제공**: `useSyncViewStore`·
  `syncActions(roomId)`·`SyncView`(sync-engine
  §3.5,
  읽는 값은 §3.1). `notice`를 고르는 순서는 sync-engine §2
  「참가자 안내」이고 이 문서는 변형만 고름
- **FDH-234(sync-engine 포트 경유)**: 「다시 연결」
  (`reconnect`)은 ext-connection의 함수로, 「다시 찾기」·
  「N화로 이동」(`openRoomEpisode`)과 「다음 화로」
  (`nextEpisode`)는 `room/open-tab`(FDH-234
  SD-18)으로
  이어짐. 방장 끊김 초는 ext-room 방 상태의 방장 접속 칸(SD-31).
  강퇴 안내·종료 띠는 ext-room 화면
- **골격(FDH-234)**
  - P01 자리와 지금 방 `roomId`
  - 다국어 인스턴스와 언어 값(FDH-234 SD-16)
  - Astryx `Button`·`VisuallyHidden`
- **chat-ui(FDH-237)·cleanbot-ui(FDH-240)**: 채팅
  머리(`ChatHeader`)는 P01 `RoomFrame`의 `header`
  자리(cleanbot-ui §2 「헤더 바」), 채팅 목록·입력창은 본문 자리. 싱크
  바는 `syncBar` 자리라 채팅 머리·방 종료 띠 아래, 채팅 목록 위(§3.7)
  - 연결 끊김 화면(「다시 연결」)은 싱크 바가 그림(chat-ui §8). 강퇴
    안내·방 종료 띠는 ext-room이 그림(FDH-234 SD-20). 채팅은 자기
    목록·입력창 상태만 그림
  - 방장 바뀜은 채팅 알림 줄(「방장이 {nickname} 님으로 바뀌었어요」,
    chat-ui §3.2)과 싱크 바 HostRevoked(옛 방장)·
    NewHostConnecting(참가자)이 함께 뜰 수 있음

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `format`(§3.5)·문구 묶음 ko/en(texts.md) +
  케이스 59, 60, 62~64, 93  (→FR-5, FR-14)
- [ ] 2. `pickBar`(§3.2~§3.4) + U 케이스 1, 5~22, 24,
  26~29, 32, 33, 40, 50, 53, 54, 58, 105, 111~129
  (→FR-2, FR-7, FR-10, FR-11, FR-14, FR-15)
- [ ] ✅ 체크포인트: U 케이스 전부 통과(엔진·골격 없이)
- [ ] 3. `SyncBar`·`SyncToggle`·접기·안내 시간·
  HostRevoked 시작과 끝·왕관 값 + 케이스 23, 51, 52, 87~91,
  130, 131
  (→ARCH §3)
- [ ] 4. 카드 버튼·「다음 화로」·키 누르고 있기, 방장 조작부
  (`HostControls`·`pickControls`)와 그 시험 지움 +
  케이스 84, 86, 98, 100, 110  (→FR-5, FR-7, FR-11)
- [ ] 5. 언어·읽어 주기·포커스 + 케이스 92, 94~96, 99
  (→ARCH §3)
- [ ] ✅ 체크포인트: C 케이스 전부 통과
- [ ] 6. 골격 P01·sync-engine 스토어 결선 + B 케이스 101,
  102, 109  (→ARCH §11)
- [ ] ✅ 체크포인트: 실제 엔진 위에서 H22→H0→H1,
  P2→P16→P15→P1, P2→P18→P2 흐름을 수동으로 한 번씩 확인

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 지금 방이 바뀌는 중에 `v`가 잠깐 null → Loading.
- HostRevoked·NewHostConnecting 윗줄의 방장 이름은
  `v.hostDisplay`를 그대로 씀. FDH-234의 방장 갱신이 늦으면 잠깐 옛
  이름이 보임(수용).
- 끊김 초는 서버 발행이 0~2초 늦을 수 있고, 서버가 죽으면 실제와
  25~30초 어긋남(SD-31). 0초가 지나도 방장이 정해지지 않으면
  「곧」이 남음(수용).
- 입장 조회 응답 전(`room` null)에는 방장 끊김이어도
  Loading(sync-engine §8 수용한 차이).
- 전체화면이나 다른 탭을 보는 동안 패널이 숨어 싱크 바가
  보이지 않음(SD-2 감수, SD-34). 돌아오면 그때의 `v`를
  그림. 숨은 동안 미룬 회차 열기는 sync-engine이 돌아온 때
  함(sync-engine §2 「다른 회차·영상·링크 없음」).
- 패널 높이가 낮으면 카드 있는 싱크 바가 채팅 목록을 줄임. 사용자가 접어서
  풂.
- 역반영 필요: Figma `3544:2`(아래 5곳만 이 문서와 어긋남)

| 곳 | 노드 | 지금 | 맞출 것 |
|---|---|---|---|
| 방 종료 윗줄 | §3.2 #3 | 없음 | Collapsed 모양, 「방 종료」, 토글 없음 |
| 패널 세로 배치 | 화면 프레임 전부 | — | 채팅 머리 → 방 종료 띠 → 싱크 바 → 채팅 목록 → 입력창(§3.7) |
| 없는 상태 | — | 없음 | 링크 없음 본문 · 종료 회차 NextWaiting(「방장 화면이 끝나면 시청이 끝나요」) |
| README 남은 질문 | `3548:2228` | 시작 전 신호 없음(P0·P14) 미정 | 첫 보고 전은 P0(§2 「참가자 안내」) |
| 방장 재생 카드(SD-39) | SyncBar State=Host `3544:108` | 카드 없음(45) | HostIntro `3544:118` 카드를 붙임(121). 화면 H1·D2는 이미 이 모양 |
