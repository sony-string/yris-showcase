# Spec: 실시간 채팅과 최근 대화 제공 — 익스텐션 채팅 화면 (chat-ui 슬라이스)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-237-chat-ui |
| 도메인 | FE |
| 목적 | 익스텐션 사이드 패널의 채팅 목록·입력·전송 실패·거부 사유·방 알림·메시지 메뉴 틀과, 최근 50개와 실시간을 합치는 클라이언트 규칙을 명세한다 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-237, ARCH-FDH-237 |
| 후행 | CodeGen |
| 상태 | Review |
| 최종 수정일 | 2026-10-07 |

> - 선행 ARCH-FDH-237 미승인(Review, 2026-09-28) — 변경 시 이 문서 연쇄 수정.
> - 태스크 키 미발급 — 발급 시 폴더 개명(`chat-ui-익스텐션-채팅-화면` → `<태스크 키>-익스텐션-채팅-화면`).
> - **ARCH-FDH-234 승인(2026-10-01)으로 컴포넌트 층을 푼다**: 스택은 확장 골격(SPEC-FDH-234-ext-shell) 그대로 — React 19 · Tailwind 4 + Astryx 토큰 · i18next · Vitest + Testing Library. 자리는 P01 `RoomFrame` 본문. 연결·구독·RECEIPT·재접속은 SPEC-FDH-234-ext-connection(FDH-278), 방장·종료 상태는 SPEC-FDH-234-ext-room(FDH-281)이 준다.
> - **방장 전용 「내보내기」는 이 문서가 채운다** — PRD-FDH-253 US-3 수용기준 2(방장이 채팅 메시지의 닉네임을 골라 강퇴하면 FDH-252 강퇴 API로 이어진다). 진입·확인 창·API 호출·실패 안내가 이 문서 몫이고, 강퇴의 서버 동작과 당한 사람 화면(ext-room P29)은 방 담당(FDH-252·253) 몫이다. 「채팅 금지」는 두지 않는다 — 어느 PRD도 요구하지 않는다(PRD-FDH-238 비목표 POL-13, 4차 스프린트 제외).
> - 표기: `계약 n절` = `context/cowatch/interface-contract.html`. `LD-n`·`ARCH §n` = ARCH-FDH-237, `FR-n`·`US-n`·`SD-n` = PRD-FDH-237.

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**
  - 실시간 배열·REST 응답 해석(`ChatCodec`)과 messageId 안 시각 추출(`MessageTime`)
  - 목록 상태·병합·정렬·전송 대기·자동 재전송(`ChatStore`)
  - 채팅 패널 화면: 목록 · 입력창 · 「전송 실패」 표시 · 거부 사유 · 방장 변경·방 종료 알림 줄
  - 입력창 복사·붙여넣기 차단
  - 메시지 메뉴 틀 — 더보기 「•••」 메뉴·닉네임 프로필 메뉴의 여닫기·위치·닉네임 누름 표시와 항목 자리(PRD-FDH-239 §7 — 두 메뉴는 채팅 UI 요소이고 239·243은 항목만 더함)
  - 프로필 메뉴의 「프로필」(자리표시 — 빌드 스위치 `VITE_PROFILE_MENU_ENABLED`가 켜졌을 때만 보임)과 방장 전용 「내보내기」(확인 창 · 강퇴 API 호출 · 실패 안내)
- **범위 밖**
  - STOMP 연결 수명(CONNECT·구독·RECEIPT·재접속·종료 코드 처리) — ext-connection이 패널 연결 하나로 연 방마다 room·sync·chat 세 목적지를 구독한다. 채팅은 방 연결 값과 `onMessage`·`onError`·`send`만 쓴다
  - 도배 안내(FDH-238) · 「신고」·「차단」 항목과 그 동작(FDH-239·243) · 클린챗 가림(FDH-240)
  - 강퇴의 서버 동작·당한 사람 화면(방 담당 FDH-252·253, ext-room P29) · 「채팅 금지」(요구 없음 — 머리말) · 「프로필」의 동작(요구 없음)
- **도메인**: FE (`yris-cowatch-extension` 사이드 패널의 방 화면, 화면 번호 P01)
- **연결**
  - PRD: FR-4(방장 변경·방 종료 알림 한 번, 저장 안 함) · FR-6(닉네임·서버 시각 시:분·목록·입력·실패·거부 사유·텍스트로만 그림·입력창 복사 차단) · FR-1·FR-2의 클라이언트 몫(에코·재전송·병합) · US-3 · US-6 · US-7 · SD-5(보낸 기기는 즉시 또렷하게) · SD-6(시간순, 참가자 간 일치 보장 안 함) · SD-11(입력창 복사·붙여넣기 차단) · SD-12(서버 수신 시각, 기기 시간대 24시간제)
  - 다른 스토리: PRD-FDH-239 US-2-1(더보기 메뉴·닉네임 프로필 메뉴, 닉네임 커서 표시) · §7(두 메뉴의 소유) · PRD-FDH-253 US-3-2(방장이 채팅 메시지 닉네임을 골라 강퇴 — 진입·확인 창·요청은 이 문서)
  - ARCH: §3 Frontend(모듈 4개) · §4 상태 전이(내 메시지) · §5.2(실시간 원소 키) · §5.3(REST) · §5.4(거부 두 부류) · §5.5(입장·재접속·정렬·중복 규칙) · LD-8(시각 = messageId 앞 48비트) · LD-9(내 메시지는 보낸 자리 고정) · LD-10(구독 확인 뒤 조회) · LD-11(알림은 `/room` 이벤트로 그림)

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 입장·재접속 병합  (→FR-2, US-2-3, US-3)
- WHEN 방 연결 값이 `ready`가 되면(재연결 포함 — ext-connection이 세 목적지의 RECEIPT를 받았거나 그 상한이 지났다는 뜻, LD-10), THE SYSTEM SHALL 최근 50개를 조회해 `ready` 전부터 받아 둔 실시간 메시지와 messageId로 합친다.
- IF 조회가 네트워크 오류·5xx로 실패하면, THEN THE SYSTEM SHALL `ready`인 동안 3초마다 다시 조회한다. 4xx면 멈춘다(끝난 방·내보내짐은 ext-room이 그린다).
- WHEN 재조회 결과와 기존 확정 메시지 사이에 겹치는 messageId가 하나라도 있으면, THE SYSTEM SHALL 병합한다. 하나도 없으면 확정 메시지·알림 줄을 지우고 새 50개를 messageId 순으로 다시 그리되, 아직 확정되지 않은 내 메시지(전송 중·실패)는 목록 끝에 남긴다.
- THE SYSTEM SHALL 같은 messageId를 한 번만 보여준다.

### 요구사항: 표시 순서  (→FR-1, SD-6, LD-9)
- WHEN 다른 사람 메시지가 오면, THE SYSTEM SHALL messageId 오름차순 자리에 끼워 넣되 이 기기가 마지막으로 보낸 메시지보다 위에는 놓지 않는다.
- WHEN 이 기기에서 보내면, THE SYSTEM SHALL 그 순간 목록 맨 끝에 놓고 이후 에코·조회로 확정돼도 옮기지 않는다.

### 요구사항: 전송·확정  (→FR-1, FR-6, SD-5, US-1-2)
- WHEN 사용자가 전송하면(Enter 또는 전송 버튼), THE SYSTEM SHALL 본문을 SPEC-FDH-237-chat-api §3.2 규칙으로 사전 판정하고, 통과하면 영숫자 8자 `x-request-id`를 만들어 SEND하고 확정 메시지와 같은 모습으로 즉시 표시하며 입력창을 비운다.
- IF 사전 판정이 빈 메시지 또는 200자 초과면, THEN THE SYSTEM SHALL 보내지 않고 입력창 아래에 사유를 표시하며 입력 내용을 유지한다.
- WHEN 에코(서버가 보낸 사람에게도 돌려주는 자기 메시지 — `c`가 대기 중 `x-request-id`와 같음) 또는 조회 응답 `requestId`가 맞으면, THE SYSTEM SHALL 그 메시지를 확정하고 messageId를 붙인다 — 자리는 그대로, 표시 시각은 서버 시각으로 바꾼다(SD-12).

### 요구사항: 자동 재전송  (→FR-1, US-7-3)
- IF 보낸 뒤 3초 안에 확정되지 않거나 `chat-unavailable`을 받으면, THEN THE SYSTEM SHALL 「전송 실패」 표시을 붙인다.
- WHILE 확정되지 않고 처음 보낸 지 60초가 안 지났으면, THE SYSTEM SHALL 처음 보낸 시각 기준 3초·9초·21초·45초에 같은 `x-request-id`·본문으로 다시 SEND한다(대기 3→6→12→24초 지수 백오프).
- WHILE 연결이 끊겨 있으면, THE SYSTEM SHALL 예정된 재전송을 미루고 재구독·재조회를 마친 뒤 아직 확정되지 않은 것만 한 번 보낸다.
- WHEN 확정되면, THE SYSTEM SHALL 「전송 실패」 표시을 지우고 남은 재전송을 취소한다.
- IF 60초가 지나도 확정되지 않으면, THEN THE SYSTEM SHALL 재전송을 멈추고 「전송 실패」를 고정한다. 그 뒤 확정 신호가 오면 확정으로 바꾼다.

### 요구사항: 거부  (→FR-6, US-7-2)
- WHEN 검증 거부 `chat-empty`·`chat-too-long`·`chat-invalid-request`나 권한 거부 `room-ended`·`room-not-found`·`not-a-member`·`kicked`(방 담당 슬러그 — ARCH §5.4)를 받으면(`requestId`로 짝지음), THE SYSTEM SHALL 그 메시지를 목록에서 빼고 재전송을 멈추고 입력창 아래에 사유를 표시한다(US-7-2 「보낸 사람에게만 사유가 보이고 목록에 정상 메시지로 남지 않는다」). 사유 문구는 §3.2. `chat-unavailable`은 거부가 아니라 일시 실패다(「자동 재전송」).
- THE SYSTEM SHALL 사유를 보낸 사람 화면에만 보인다(서버가 개인 큐로만 보냄).

### 요구사항: 방 알림  (→FR-4, US-6, LD-11)
- WHEN `/topic/rooms/{roomId}/room`에서 `room.host-changed`·`room.ended`를 받으면, THE SYSTEM SHALL 목록 끝에 알림 줄을 한 번 넣는다. 같은 `eventId`는 무시한다(계약 4-4절).
- WHEN `room.ended`를 받으면, THE SYSTEM SHALL 입력창을 잠그고, 확정되지 않은 내 메시지의 재전송을 멈추고 「전송 실패」로 고정한다.
- THE SYSTEM SHALL 알림 줄을 저장하지 않는다 — 재접속 교체 때 사라지고 최근 50개에 없다(US-6-2).

### 요구사항: 표시  (→FR-6, US-7-1·5, SD-2, SD-12)
- THE SYSTEM SHALL 행마다 시:분 · 닉네임 · 본문을 보인다. 시각은 messageId 앞 48비트(밀리초)를 기기 시간대 24시간제 `HH:mm`으로 바꾼 값이다.
- WHEN 이 기기에서 보내면, THE SYSTEM SHALL 확정 전까지 그 행의 시각을 보낸 순간의 기기 시각으로 보이고, 에코·조회로 확정되면 서버 시각(messageId)으로 바꾼다(SD-12 — 기준은 서버 수신 시각 하나). 자리는 바뀌지 않는다(LD-9).
- IF 닉네임이 없으면(`n` 생략·`nickname` null), THEN THE SYSTEM SHALL "알 수 없음"을 보인다.
- WHILE 이 기기에서 보낸 행이 확정 전이면, THE SYSTEM SHALL 닉네임 자리에 내 닉네임을 보인다 — 방 스냅샷 참여자 목록의 내 줄, 없으면 방장 정보(내가 방장일 때), 없으면 목록의 내 확정 메시지 순으로 찾는다. 확정되면 서버 값을 쓴다.
- THE SYSTEM SHALL 본문·닉네임을 텍스트로만 그린다(HTML 해석 금지 — US-4 저장 형태).
- WHILE 목록 행이 500개를 넘으면, THE SYSTEM SHALL 가장 오래된 행부터 지운다.
- WHEN 새 행이 붙을 때 스크롤이 맨 아래에서 40px 이내면, THE SYSTEM SHALL 자동 스크롤한다. 위를 읽는 중이면 스크롤을 움직이지 않는다.

### 요구사항: 메시지 메뉴  (→PRD-FDH-239 US-2-1·§7, PRD-FDH-253 US-3-2)
- WHILE 마우스가 다른 사람 메시지 행 위에 있으면, THE SYSTEM SHALL 그 행에 더보기 「•••」를 보인다. 보일 항목이 하나도 없는 행(내 메시지·알림 줄)에는 그리지 않는다.
- WHEN 사용자가 다른 사람 메시지 행의 닉네임을 누르면, THE SYSTEM SHALL 닉네임·식별 코드를 머리에 둔 프로필 메뉴를 연다. 그 닉네임에 마우스를 올리면 누를 수 있다는 표시(포인터 커서·밑줄)를 보인다. 내 메시지의 닉네임은 누를 수 없고 표시도 없으며, 알림 줄에는 메뉴가 없다.
- THE SYSTEM SHALL 메뉴를 누른 요소 아래에 열고, 아래 공간이 모자라면 위로 연다.
- WHEN 메뉴 밖을 누르거나 Esc를 누르거나 항목을 고르거나 그 행이 목록에서 사라지면(상한 삭제·재접속 교체·차단 숨김), THE SYSTEM SHALL 메뉴를 닫는다.
- THE SYSTEM SHALL 항목을 「프로필」(프로필 메뉴만, 스위치가 켜졌을 때) · 「신고」 · 「차단」 · 「내보내기」(프로필 메뉴만, 방장) 순으로 두고, 「신고」·「차단」이 보이는 조건과 동작은 SPEC-FDH-239-report-ui·SPEC-FDH-243-block-ui를 따른다.
- WHILE 내가 방장이고 방이 끝나지 않았으면, THE SYSTEM SHALL 프로필 메뉴 끝에 구분선과 「방장」 라벨을 두고 그 아래 「내보내기」를 보인다. 방장이 아닌 사람의 화면에는 두지 않는다. 더보기 메뉴에는 두지 않는다. 방장 여부는 입장 스냅샷 `host.userId`로 시작하고 `room.host-changed`가 바꾼다(§6).
- WHILE 빌드 환경 변수 `VITE_PROFILE_MENU_ENABLED`가 `true`가 아니면, THE SYSTEM SHALL 「프로필」 항목을 그리지 않는다. 값은 `.env.development`·`.env.production`이 주고 빌드에 상수로 굳으므로, 켜려면 값을 `true`로 바꿔 다시 빌드·배포한다. 프로필 화면이 생길 때까지 두 파일 모두 `false`다(§6).
- WHEN 「프로필」을 고르면, THE SYSTEM SHALL 메뉴만 닫고 요청·화면 변화를 만들지 않는다(자리표시). 「내보내기」를 고르면 메뉴를 닫고 확인 창을 연다(아래 「내보내기」).

### 요구사항: 내보내기  (→PRD-FDH-253 US-3-2)
- WHEN 「내보내기」를 고르면, THE SYSTEM SHALL 확인 창을 연다 — 제목 「{닉네임}#{코드}님을 내보낼까요?」, 본문 「이 방이 끝날 때까지 다시 들어올 수 없어요.」, 버튼 「취소」·「내보내기」, 첫 포커스는 「취소」. 「취소」·Esc·딤은 요청 없이 닫는다.
- WHEN 확인 창의 「내보내기」를 누르면, THE SYSTEM SHALL `POST /v1/rooms/{id}/kick` 본문 `{userId}`(계약 4-2절)를 보내고 200이면 창을 닫는다. 이미 나간 사람도 참여가 남아 있어 200이다(PRD-FDH-253 US-3-2 「채팅으로 고른 상대가 이미 나갔어도 강퇴된다」).
- IF 응답이 `not-host`·`not-a-member`·`room-ended`·`room-not-found`이거나 로그인이 아니면, THEN THE SYSTEM SHALL 문구 없이 창을 닫는다(ext-room FDH-281과 같은 나눔).
- IF 그 밖의 응답·네트워크 실패·10초 무응답이면, THEN THE SYSTEM SHALL 창을 연 채 경고 줄 「내보내지 못했어요. 다시 시도해 주세요」를 보이고 다시 누를 수 있게 둔다.
- WHILE 요청을 보내는 중이면, THE SYSTEM SHALL 두 버튼을 잠그고 Esc·딤으로 닫지 않는다.

### 요구사항: 입력창 복사·붙여넣기 차단  (→FR-6, US-7-4, SD-11)
- WHILE 커서가 입력창에 있으면, THE SYSTEM SHALL 붙여넣기·복사·잘라내기·드래그 앤 드롭(`paste`·`copy`·`cut`·`drop` 이벤트, `beforeinput`의 `insertFromPaste`·`insertFromDrop`·`deleteByCut`)를 막는다. 단축키·우클릭 메뉴 모두 이 이벤트를 거친다.
- THE SYSTEM SHALL 메시지 목록의 선택·복사는 막지 않고, 한글 조합 입력(IME)도 막지 않는다.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 모듈 계약 (TypeScript, 프레임워크 무관)

```ts
type ChatMessage = {
  messageId: string; userId: string;
  nickname: string | null; nicknameCode: string | null;
  text: string; requestId: string | null;
  moderation: string;               // 'clean' · 'profanity' · 후속 값. f 없음·null → 'clean'(SPEC-FDH-240-cleanbot-ui §3.1)
  serverTimeMs: number;             // MessageTime.ms(messageId)
};
ChatCodec.fromWire(el: Record<string, unknown>): ChatMessage | null   // 키 i·u·n·k·b·c·f, 모르는 키 무시, 모양이 틀리면 null(버림)
ChatCodec.fromRest(item: RestItem): ChatMessage | null                // ARCH §5.3 모양
MessageTime.ms(messageId: string): number                      // parseInt(messageId.slice(2, 14), 16)
MessageTime.hhmm(ms: number, locale: string): string           // Intl.DateTimeFormat, hourCycle 'h23'

type Row =
  | { kind: 'message'; key: string; state: 'sending' | 'confirmed' | 'failed' | 'failed-final';
      message: ChatMessage | PendingMessage; mine: boolean;
      timeMs: number }                // 표시 시각 — 확정 전 내 행은 sentAtMs, 그 외 serverTimeMs
  | { kind: 'notice'; key: string;
      notice: { type: 'host-changed'; nickname: string | null } | { type: 'ended' } };  // 문구는 그릴 때(§3.2)

type Rejection =                     // 보낸 사람에게 보일 거부 사유(§2 「거부」)
  | 'chat-empty' | 'chat-too-long' | 'chat-invalid-request'        // 검증 거부
  | 'room-ended' | 'room-not-found' | 'not-a-member' | 'kicked';   // 권한 거부

interface ChatStore {                 // 순수 상태 기계 — 시계는 주입(nowMs)
  beginSubscribe(): void;             // 재연결 포함, 이후 도착 실시간은 버퍼
  applyRecent(items: ChatMessage[]): void;          // 병합 또는 교체
  applyRealtime(batch: ChatMessage[]): void;
  send(text: string, nowMs: number): { requestId: string } | { rejected: 'chat-empty' | 'chat-too-long' };
  applyError(problem: { type: string; requestId: string | null }): Rejection | null;  // chat-unavailable·모르는 사유는 null
  applyRoomEvent(ev: { eventId: string; type: string; payload: unknown }): void;
  setConnected(connected: boolean): void;
  setHost(userId: string | null): void;   // 방장 초기값 — 입장 스냅샷 host.userId(§6 STUB). 이후 room.host-changed가 바꾼다
  due(nowMs: number): { resend: { requestId: string; text: string }[] };  // 재전송할 목록
  rows(): Row[];
  subscribe(listener: () => void): () => void;
  snapshot(): { rows; ended; host; reported; cleanbot; revealed };  // useSyncExternalStore용 — 바뀔 때만 새 객체
  // 다른 SPEC이 더하는 것: applyRateLimited(flood-ui) · markReported · isReported(report-ui) · setCleanbot · reveal(cleanbot-ui)
}
```

- `PendingMessage` = `{ requestId, text, sentAtMs, attempts }` — 확정되면 `ChatMessage`로 바뀐다.
- 사전 판정은 SPEC-FDH-237-chat-api §3.2의 1~6단계를 그대로 옮긴다: 금지 문자 제거 정규식 → `normalize('NFC')` → `/\p{White_Space}+/gu` → `' '` → `trim()` → 빈 판정(ZWJ·ZWNJ·공백 제외) → `[...text].length > 200`.
- 전송 본문은 사전 판정 전 원문이다 — 정규화는 서버가 정본이다.

### 3.2 문구 (ko / en)

| 키 | ko | en |
|---|---|---|
| `chat-empty` | 내용을 입력해 주세요 | Type a message |
| `chat-too-long` | 200자까지만 보낼 수 있어요 | Messages can be up to 200 characters |
| `chat-invalid-request` | 보내지 못했어요. 다시 보내 주세요 | Couldn't send. Please try again |
| `room-ended` | 방이 끝나서 보내지 못했어요 | This room has ended, so your message wasn't sent |
| `room-not-found` | 방을 찾을 수 없어 보내지 못했어요 | Couldn't find this room, so your message wasn't sent |
| `not-a-member` | 방에 입장하지 못했어요 | Couldn't join this room |
| `kicked` | 방장이 이 방에서 내보냈어요 | The host removed you from this room |
| 실패 표시 | 전송 실패 | Not sent |
| 방장 변경 | 방장이 {nickname} 님으로 바뀌었어요 | {nickname} is now the host |
| 방 종료 알림 | 방이 종료됐어요 | This room has ended |
| 입력창 잠김 | 종료된 방이에요 | This room has ended |
| 닉네임 없음 | 알 수 없음 | Unknown |
| 메뉴 — 프로필 | 프로필 | Profile |
| 메뉴 — 방장 라벨 | 방장 | Host |
| 메뉴 — 내보내기 | 내보내기 | Remove from room |
| 확인 창 제목 | {name}님을 내보낼까요? | Remove {name}? |
| 확인 창 본문 | 이 방이 끝날 때까지 다시 들어올 수 없어요. | They can't rejoin until this room ends. |
| 확인 창 버튼 | 취소 · 내보내기 | Cancel · Remove |
| 내보내기 실패 | 내보내지 못했어요. 다시 시도해 주세요 | Couldn't remove them. Please try again |

방장 변경 알림의 `{nickname}`은 `payload.host.nickname`(계약 4-4절), null이면 "닉네임 없음" 문구를 쓴다. 이 문구는 Figma `FDH237/SystemLine`·FDH-240 프레임을 따른다. 확인 창의 `{name}`은 `닉네임#코드`(코드가 없으면 닉네임만, 닉네임이 없으면 "닉네임 없음" 문구)다.

### 3.3 화면 정본

시각 요소(행 구성·색·간격·다크 모드·실패 표시·알림 줄·입력창 상태)는 Yris Figma 파일 페이지 「같이보기 채팅」(3309:2)의 `FDH237/MessageRow`(Other·Me·Fail) · `FDH237/SystemLine` · `FDH237/Composer`(Default·Focus·Error·Off)가 정본이다. 메뉴 틀은 같은 페이지의 `FDH239/MoreMenu`(3415:19) · `FDH239/ProfileMenu`(3415:20)와 프레임 「닉네임 클릭 → 프로필 메뉴」(3418:115)가 정본이다. 「방장」 묶음·「내보내기」 항목과 확인 창은 같은 페이지의 `FDH253/ProfileMenuHost`(4021:3253) · `FDH253/KickConfirm`(4021:3348 — Confirm · Failed)과 섹션 「PRD 대조 반영」 프레임 K1~K3(4024:3261 · 4024:3345 · 4024:3453)이 정본이다(2026-10-03 시안 C8KdyaC4bfrhznGiQ8FbZ6 승인 뒤 반영). 확인 창 생김새는 FDH-234 Figma P28 「내보내기 확인」·P28e(실패)를 따르고, 실패 줄은 채팅 모달의 경고 줄(`FDH243/WarnLine`)로 그린다. 「다시 보내기」 버튼은 두지 않는다(재전송은 자동).

### 3.4 컴포넌트 층

채팅 다섯 스토리(237·238·239·243·240)가 만나는 자리다.

- `ChatRoom`이 방 하나의 채팅 상태를 React context로 내린다 — 목록 · 입력창 · 머리줄 · 신고·차단·내보내기 모달이 읽는다. `ChatRoom`이 `RoomFrame`을 감싸고, `ChatPanel`은 목록(`MessageList`)과 입력창(`Composer`)만 그린다. `PanelBody`는 패널 단위 신고 기록(`reportedLog` — FDH-239)을 `ChatRoom`에 넘긴다.
- `RoomFrame.header`는 `(frame) => ReactNode` 함수라 보이는 방 제목(`title`)과 `onViewerCountClick`을 채팅 머리줄(`ChatHeader`)에 넘긴다 — 머리줄을 바꿔도 골격처럼 방 제목을 보이고(FDH-234 SD-15 — 골격 머리줄은 방 제목 · 참여 인원 수 · ⋮ 메뉴 자리) 인원 수를 누르면 참여자 목록이 열린다(PRD-FDH-234 US-12-1).
- 서버 거부는 `useChatRoom`의 `onProblem` 통지로 입력창에 간다 — 검증·권한 거부는 `{kind: 'rejected', reason}`, 도배 거부는 `{kind: 'rate-limited', restoreText}`(flood-ui). 거부 사유는 입력창 상태이고, 고쳐 쓰면 지운다.
- 프로필 메뉴는 남의 확정 메시지면 늘 열리고(항목이 「프로필」뿐이거나 스위치가 꺼져 머리만 남아도), 「•••」는 더보기에 띄울 항목이 있을 때만 그린다.
- `KickConfirmModal`은 P28 모양의 확인 창으로, 모달 틀 `ChatDialog`(네이티브 `<dialog>`)의 `narrow`(좌우 30px · 폭 320 · 세로 가운데)를 쓴다. 요청과 결과 나눔(`kicked`·`closed`·`failed`)은 `createKickClient`(`src/lib/chat/kick.ts`)가 맡는다.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

층: **U** = 순수 모듈 단위(가짜 시계) · **C** = 컴포넌트(Vitest + Testing Library, jsdom — P01(`PanelBody`)을 가짜 연결과 경로별 `apiFetch` 대역(`src/test/chat-panel.tsx`)으로 띄운다. 클립보드·IME는 이벤트로 흉내 낸다).

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | U 실시간 원소 해석 | `{i,u,n,k,b,c}` | 필드 매핑 일치, `moderation` `'clean'`(`f` 없음) | (→FR-6, ARCH §5.2) |
| 2 | U 없는 키·모르는 키 | `n`·`k` 없음 + 키 `z` | 닉네임 null, `z` 무시, 오류 없음 | (→FR-6) |
| 3 | U REST 항목 해석 | ARCH §5.3 항목 1개 | 실시간 해석과 같은 `ChatMessage` | (→FR-2, LD-7) |
| 4 | U 시각 추출 | 앞 48비트가 2026-09-28 12:05:00Z인 messageId, 시간대 Asia/Seoul | `21:05` | (→FR-6, US-7-5, LD-8) |
| 5 | U 자정 24시간제 | 15:03Z, Asia/Seoul | `00:03` | (→FR-6, SD-12) |
| 6 | U 입장 경합 | 실시간 121·122번째가 조회(71~120번째)보다 먼저 옴 | 71~122번째 각 1행, 오름차순 | (→FR-2, US-2-3) |
| 7 | U 같은 messageId 두 번 | 실시간과 조회에 같은 항목 | 1행 | (→FR-2) |
| 8 | U 재접속 병합 | 기존 ~100번째, 조회 81~130번째 | 101~130번째만 추가, 중복 0 | (→FR-2, US-3-1) |
| 9 | U 재접속 교체 | 기존 ~100번째, 조회 131~180번째, 알림 줄 1·실패 중 내 메시지 1 | 확정 행·알림 줄 지워지고 131~180번째 + 끝에 내 메시지 | (→FR-2, US-3-2) |
| 10 | U 내 메시지 자리 고정 | 내가 보낸 뒤, 내 messageId보다 작은 messageId의 남의 메시지가 옴 | 남의 메시지가 내 메시지 아래 | (→FR-1, LD-9) |
| 11 | U 에코로 확정 | 전송 후 에코(`c` 일치) | 상태 확정, 자리 그대로, `timeMs` = 서버 시각(보낸 순간 기기 시각에서 바뀜) | (→FR-1, SD-5, SD-12, US-1-2) |
| 12 | U 조회로 확정 | 전송 대기 중 재조회에 `requestId` 일치 항목 | 확정, 재전송 없음, 중복 행 없음 | (→FR-1, FR-2) |
| 13 | U 즉시 표시 | 전송 직후 `rows()` | 확정과 같은 모습의 행 1개(흐림 상태 없음) | (→FR-6, SD-5) |
| 14 | U 재전송 일정 | 확정 없음, 가짜 시계 0→60초 | 3초에 실패 표시, `due()`가 3·9·21·45초에 같은 `requestId` 반환, 60초에 `failed-final` | (→FR-1, US-7-3) |
| 15 | U 재전송 중 확정 | 10초에 에코 | 표시 제거, 21·45초 재전송 없음 | (→FR-1) |
| 16 | U 일시 실패 응답 | 1초에 `chat-unavailable` | 1초에 실패 표시, 다음 재전송은 3초 | (→FR-1, ARCH §5.4) |
| 17 | U 끊김 중 재전송 | 8~30초 끊김 | 9·21초 재전송 보류, 재연결·조회 뒤 한 번 | (→FR-1, US-7-3) |
| 18 | U 창 밖 늦은 확정 | 60초 뒤 조회에 `requestId` 일치 | `failed-final` → 확정 | (→FR-1) |
| 19 | U 거부 응답 | `chat-too-long`(`requestId` 일치) | 행 제거, 사유 `chat-too-long` | (→FR-6, US-7-2) |
| 20 | U 사전 판정 — 초과 | 한글 201자 | SEND 없음, `rejected: chat-too-long` | (→FR-6, US-4-2) |
| 21 | U 사전 판정 — 빈 메시지 | 공백·개행 / ZWJ만 | SEND 없음, `rejected: chat-empty` | (→FR-6, US-4-1) |
| 22 | U 방장 변경 알림 | `room.host-changed` 같은 `eventId` 2번 | 알림 줄 1개, 닉네임 포함 | (→FR-4, US-6-1) |
| 23 | U 방 종료 | 대기 중 내 메시지 1 + `room.ended` | 알림 줄 1개, 대기 메시지 `failed-final`, 이후 `due()` 빈 목록 | (→FR-4, US-6-1) |
| 24 | U 목록 상한 | 501번째 행 | 가장 오래된 행 제거, 500행 | (→FR-6) |
| 25 | U 내 메시지 시각 | 기기 시계 +3분, 전송 → 에코 → 재접속 교체(조회에 그 메시지 포함) | 확정 전 `timeMs` = 기기 시각, 에코 뒤·교체 뒤 = 서버 시각 | (→FR-6, SD-12) |
| 26 | C 텍스트로만 그림 | 본문 `<b>굵게</b>` | 꺾쇠 포함 글자 그대로 | (→FR-6, US-4-3) |
| 27 | C 붙여넣기 차단 | 입력창에서 Ctrl/Cmd+V · 우클릭 붙여넣기 | 입력창 변화 없음 | (→FR-6, US-7-4) |
| 28 | C 드래그 앤 드롭 차단 | 텍스트를 입력창에 드래그 앤 드롭 | 변화 없음 | (→FR-6, US-7-4) |
| 29 | C 복사·잘라내기 차단 | 입력창 글 선택 후 복사·잘라내기 | 클립보드 변화 없음, 입력창 글 그대로 | (→FR-6, US-7-4) |
| 30 | C 목록 복사 허용 | 목록 행 선택 후 복사 | 클립보드에 그 글 | (→FR-6, US-7-4) |
| 31 | C 한글 조합 입력 | IME로 `안녕` 입력 후 Enter | 조합 완료 뒤 1회 전송(조합 중 Enter로 반쪽 전송 없음) | (→FR-6) |
| 32 | C 자동 스크롤 | 맨 아래 / 위로 올려 읽는 중 새 행 | 자동 스크롤 / 스크롤 그대로 | (→FR-6, US-7-1) |
| 33 | C 입력창 잠김 | `room.ended` | 입력창 잠김 문구, 전송 불가 | (→FR-4) |
| 34 | C 사유 표시 위치 | 거부·사전 판정 실패 | 입력창 아래 한 줄, 보낸 사람 화면에만 | (→FR-6, US-7-2) |
| 35 | U 방장 추적 | `setHost(U1)` → `room.host-changed`(host U2) | `snapshot().host` U1 → U2 | (→PRD-FDH-253 US-3-2) |
| 36 | C 더보기·닉네임 표시 | 남의 행 / 내 행 / 알림 줄에 마우스, 내 닉네임 누름 | 「•••」 있음 / 없음 / 없음, 메뉴 안 열림 | (→PRD-FDH-239 US-2-1) |
| 37 | C 프로필 메뉴 열고 닫기 | 닉네임 누름 → 바깥 누름, 다시 열고 Esc, 맨 아래 행에서 열기 | 머리 닉네임·코드, 두 번 다 닫힘, 맨 아래는 위로 열림 | (→PRD-FDH-239 US-2-1) |
| 38 | C 방장 항목 | 방장 U1이 U2 닉네임 / 일반 사용자가 U2 닉네임 / 방장이 U2로 바뀐 뒤, 다시 U1로 바뀐 뒤 / 방장 U1, `room.ended` 뒤 | 프로필 메뉴 끝에 「방장」 묶음·「내보내기」 있음 / 없음 / 없음, 있음 / 없음 | (→PRD-FDH-253 US-3-2) |
| 39 | C 「프로필」 자리표시 | `VITE_PROFILE_MENU_ENABLED` 끔(기본) · 켬에서 프로필 메뉴 열기, 켬에서 「프로필」 누름 | 끔: 「프로필」 항목 없음 · 켬: 항목이 있고 누르면 메뉴 닫힘, 보낸 요청 0건, 모달 없음 | (→PRD-FDH-239 US-2-1) |
| 40 | C 내보내기 확인 창·성공 | 방장이 준호(코드 000173) 프로필 메뉴 → 「내보내기」 → 확인 창 「내보내기」, 200 | 제목 「준호#000173님을 내보낼까요?」·본문, 「취소」에 포커스 → `POST /v1/rooms/R/kick` 본문 `{userId: U2}` 1건, 창 닫힘 | (→PRD-FDH-253 US-3-2) |
| 41 | C 내보내기 취소 | 확인 창 「취소」 | 창 닫힘, 강퇴 요청 0건 | (→PRD-FDH-253 US-3-2) |
| 42 | C 보내는 중 잠금 | 확인 뒤 응답 대기 중 Esc | 두 버튼 잠김, 창 그대로 → 200이 오면 닫힘 | (→PRD-FDH-253 US-3-2) |
| 43 | C 실패 뒤 다시 | 503 → 다시 「내보내기」, 200 | 창 연 채 경고 줄 「내보내지 못했어요. 다시 시도해 주세요」 → 두 번째 요청 뒤 닫힘(요청 2건) | (→PRD-FDH-253 US-3-2) |
| 44 | C 내보내기 어긋남 | 응답 `not-host`·`not-a-member`·`room-ended`·`room-not-found` 각각 | 문구 없이 창 닫힘 | (→PRD-FDH-253 US-3-2) |
| 45 | C 권한 거부 | 보낸 뒤 개인 오류 큐에 `room-ended`·`room-not-found`·`not-a-member`·`kicked` 각각(`requestId` 일치) | 보낸 줄 빠짐, 입력창 아래 사유(§3.2), 10초 지나도 재전송 없음 | (→FR-6, US-7-2) |

코드 시험 자리: 35 = `chat-store.test.ts` · 38·40~44 = `KickConfirmModal.test.tsx`(요청 모양·결과 나눔·10초 무응답은 `kick.test.ts`가 단위로도 본다) · 45 = `ChatPanel.test.tsx` + `chat-store.test.ts` 「권한 거부」.

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- **내 메시지 상태**(ARCH §4 상태 전이의 구현): `sending` —3초 무확정·`chat-unavailable`→ `failed`(재전송 중) —확정→ `confirmed` / `failed` —60초→ `failed-final` —늦은 확정→ `confirmed` / 검증·권한 거부 → 행 제거. `sending`·`confirmed`는 같은 모습으로 그린다(SD-5).
- **저장 구조**: `byId: Map<messageId, Row>` · `pending: Map<requestId, Row>` · 표시 배열 `rows` · `anchor`(이 기기가 마지막으로 보낸 행의 위치 — 남의 메시지 삽입 하한) · `seenEventIds: Set`(최근 100개) · 구독 중 버퍼(조회 도착 전 실시간).
- **삽입 위치**: 남의 메시지는 `max(messageId 이진 탐색 위치, anchor + 1)`. 교체 시 `anchor` 초기화.
- **타이머**: 패널에 1초 간격 타이머 하나가 `due(now)`를 불러 재전송을 보낸다 — 메시지마다 타이머를 두지 않는다.
- 영속 저장 없음 — 패널을 닫으면 사라지고, 다시 열면 입장과 같은 절차로 50개를 받는다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **확장 골격(FDH-234)**: ext-shell — P01 `RoomFrame` 본문 자리 · 다국어 · 빌드·테스트 스택 · 계정 `uid`(내 메시지 판정). ext-connection — 방 연결 값(`useRoomConnection` — `ready`가 아니면 끊김으로 본다) · `onMessage(roomId, 'chat'|'room')` · `onError(roomId, 'chat')` · `send(roomId, 'chat', body, requestId)` · `newRequestId()` · `apiFetch('cowatch', …)`. ext-room — 방장 여부. STUB(FDH-281): 지금은 입장 스냅샷 `host.userId`를 `setHost` 초기값으로 읽고, ext-room 머지 뒤 `useRoomState(roomId).amHost`로 바꾼다.
- **SPEC-FDH-237-chat-api**: 슬러그 4종(§3.4 — 클라이언트 동작 포함) · 정규화 규칙(§3.2) · 서버 저장 제한 2초(에코 대기 3초보다 짧음) · 멱등 TTL 3분(재전송 창 60초보다 김).
- **방 담당**: 채팅 목적지 RECEIPT(LD-10 요청) · `/room` 이벤트 봉투(계약 4-4절) · 봉투 없는 채팅 배열(LD-6 합의 — 불발 시 `ChatCodec`만 봉투 해제로 바뀜, ARCH §7).
- **빌드 스위치**: `VITE_PROFILE_MENU_ENABLED` — 「프로필」 항목을 보일지(`true`일 때만 보임, 지금은 개발·운영 모두 `false`). 읽는 곳은 `yris-cowatch-extension/src/lib/env.ts`의 `profileMenuEnabled` 하나이고, 값을 두는 곳과 켜는 절차는 그 레포 `README.md` 「로컬 실행」의 환경 변수 표다.
- **FDH-238**: 입력창 아래 안내 줄 자리를 도배 안내와 함께 쓴다(문구·지우는 시점은 238 SPEC).
- **FDH-239·243**: 이 문서의 메뉴 틀에 「신고」·「차단」 항목을 더한다 — 두 SPEC의 `[미정 — 메뉴 틀 소유]`는 이 문서로 풀린다.
- **방 담당(FDH-252·253)**: 「내보내기」 확인 창이 강퇴 API(계약 4-2절 `POST /v1/rooms/{id}/kick`)를 부른다. 결과 나눔은 ext-room(FDH-281)과 같고, 당한 사람 화면(P29)은 ext-room이 그린다. 확인 창 생김새는 FDH-234 Figma P28·P28e.
- **FDH-243·240**: 차단 숨김·클린챗 가림은 `userId`·`moderation` 필드를 쓰는 후속 — 이 슬라이스는 필드를 `ChatMessage`에 싣기만 한다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `ChatCodec`·`MessageTime` + 케이스 1~5  (→FR-6)
- [ ] 2. `ChatStore` 병합·정렬·교체 + 케이스 6~10  (→FR-2, FR-1)
- [ ] 3. `ChatStore` 전송·확정·재전송·거부(권한 거부 포함)·알림·상한·방장 추적 + 케이스 11~25·35  (→FR-1, FR-4, FR-6, PRD-FDH-253 US-3-2)
- [ ] ✅ 체크포인트: U 케이스 전부 통과(골격 없이 가능)
- [ ] 4. 패널 컴포넌트 — Figma 정본대로 목록·행·알림 줄·입력창  (→FR-6)
- [ ] 5. 입력창 차단·IME·자동 스크롤·거부 사유 + 케이스 26~34·45  (→FR-6)
- [ ] 5a. 메시지 메뉴 틀·「프로필」 자리표시·방장 「내보내기」(확인 창·강퇴 API) + 케이스 36~44  (→PRD-FDH-239 US-2-1, PRD-FDH-253 US-3-2)
- [ ] 6. ext-connection 방 연결 값·`onMessage`·`onError`·`send` 연결, `stub` 서버로 테스트 클라이언트와 교차 확인  (→FR-1, FR-2)
- [ ] ✅ 체크포인트: C 케이스 전부 통과 + 테스트 클라이언트와 같은 방에서 중복 0·누락 0

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 에코와 조회가 모두 같은 내 메시지를 확정 → 먼저 온 쪽이 확정, 뒤는 중복으로 무시.
- 재전송 창 밖(60초 뒤) 수동 재전송 수단은 없다 — 서버 멱등 TTL 3분 안이라도 새로 보내면 새 메시지다.
- 교체 뒤 남은 내 실패 메시지는 끝에 머물다 60초 규칙으로 확정 또는 고정 실패.
- 강퇴는 ext-room P29가 패널 본문을 바꿔 채팅 화면이 사라진다. 연결 끊김 표시는 FDH-233 싱크 바 몫 — 채팅 모듈은 방 연결 값이 `ready`가 아니면 재전송만 보류한다.
- **수용한 차이**: 자리 고정(LD-9)은 그 행이 이 기기 목록에 있는 동안만이다 — 재접속 교체·패널 재열기·다른 내 기기에서는 내 메시지도 messageId 자리로 보인다. 기기 시계가 틀리면 확정 전인 내 행만 다른 참가자 화면과 시:분이 다르다.
- 목록 상한으로 지워진 오래된 행에 늦은 확정이 오면 무시한다.
- 프로필 메뉴가 열린 채 방장이 바뀌거나 방이 끝나면 → 「내보내기」가 바로 빠진다. 확인 창이 열린 채면 그대로 두고 서버 판정(`not-host`·`room-ended` → 문구 없이 닫힘)을 따른다.
