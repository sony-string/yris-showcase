# Spec: 실시간 채팅과 최근 대화 제공 — 입장 알림 화면 (join-ui 슬라이스)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-237-join-ui |
| 도메인 | FE |
| 목적 | 확장 · 웹 채팅 화면의 입장 알림 줄과 「방 설정」 입장 알림 스위치, 웹 방 만들기 화면의 「입장 알림」 칸을 명세한다 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-237, ARCH-FDH-237 |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-26 |

> - 태스크 키: JIRA FDH-353(FDH-350 하위 작업).
> - 표기: `ARCH LD-n` · `ARCH §n` = ARCH-FDH-237. `FR-n` · `US-n` · `SD-n` = PRD-FDH-237. `join-api SPEC` = SPEC-FDH-237-join-api, `chat-ui SPEC` = SPEC-FDH-237-chat-ui.
> - 화면 정본: 시안 캔버스 「입장 알림 시안」의 1(방 만들기) · 2-B(⋮ 메뉴 「방 설정」) · 3(채팅 속 입장 알림 줄). Figma 이전은 구현 뒤 화면 대조로 한다.
> - 웹 채팅 화면은 확장 채팅 코드의 사본이다(`yris-core-web/CLAUDE.md` 「같이보기 채팅 화면은 확장 코드의 사본이다」). 아래 파일 이름은 확장 기준이고 웹은 같은 이름의 사본 파일을 함께 고친다.

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**
  - `ChatCodec` · `ChatStore`가 입장 알림과 안내를 다루는 방식
  - 메시지 목록의 입장 알림 줄(`JoinLine`)
  - 확장 `ChatHeader` ⋮ 메뉴의 「방 설정」과 웹 `RoomMenuSheet`의 같은 스위치 — 방장에게만
  - 웹 방 만들기 화면의 「입장 알림」 칸과 생성 뒤 설정 저장
  - 문구(ko · en)
- **범위 밖**: 서버 동작(join-api SPEC) · 봇(SPEC-FDH-237-bot-notice) · 기존 목록 · 병합 · 메뉴 규칙(chat-ui SPEC 그대로)
- **도메인**: FE (`yris-cowatch-extension` · `yris-core-web`)
- **연결**
  - PRD: FR-8(화면) · FR-9(화면) · US-9 · US-10 · US-11-4 · NFR-4
  - ARCH: §3 Frontend(입장 알림 줄 · 방 설정 메뉴) · §5.2 · §5.3 · §5.5 · §5.7 · LD-17 · LD-19

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 입장 알림 해석과 목록  (→FR-8, US-9, ARCH §5.5)
- WHEN 실시간 원소에 `t: "join"`이 있거나 REST 항목의 `kind`가 `"join"`이면, THE SYSTEM SHALL 본문 없이 `ChatMessage`(`kind: 'join'`, `text: ''`)로 해석한다. `t` · `kind`가 없거나 `"notice"`면 지금처럼 일반 메시지로 해석한다(안내는 일반 메시지 모양 — US-11-1).
- THE SYSTEM SHALL 입장 알림을 일반 메시지와 같은 목록 · 같은 messageId 규칙으로 병합 · 정렬 · 중복 제거하고, 재접속 때 "겹치는 messageId가 있는지" 판단에도 넣는다(chat-ui SPEC 병합 규칙 그대로).
- WHEN 목록이 입장 알림 행을 그릴 때, THE SYSTEM SHALL 일반 메시지 줄 대신 `JoinLine`(§3.2)을 그리고 더보기 · 닉네임 프로필 메뉴와 클린챗 가림을 붙이지 않는다.
- WHILE 입장한 사람이 내 차단 목록에 있으면, THE SYSTEM SHALL 그 입장 알림 행을 그리지 않는다 — 차단 필터(`visibleRows`)가 메시지와 같이 작성자 userId로 뺀다.

### 요구사항: 방 설정 — 입장 알림 스위치  (→FR-9, US-10, ARCH LD-19)
- WHILE 내가 방장이면, THE SYSTEM SHALL 확장 ⋮ 메뉴의 「설정」과 「시청자 목록」 사이에 「방 설정」을 보인다. 웹은 ⋯ 방 메뉴 시트에 「입장 알림」 스위치 줄을 클린챗 줄 위에 둔다. 방장 여부는 「내보내기」(chat-ui SPEC)가 쓰는 같은 방장 정보로 정한다.
- WHEN 방장이 「방 설정」을 열면(웹은 시트를 열면), THE SYSTEM SHALL `GET /v1/rooms/{roomId}/chat-settings`를 부르고, 응답 전에는 스위치를 비활성으로 그린다.
- WHEN 방장이 스위치를 누르면, THE SYSTEM SHALL 바로 새 값으로 그리고 `PUT`을 보내며, 응답 전에는 스위치를 비활성으로 둔다.
- IF 조회나 저장이 실패하면, THEN THE SYSTEM SHALL 스위치를 마지막으로 서버가 확인한 값(조회 실패면 켬)으로 되돌리고 그 아래 「설정을 저장하지 못했어요. 다시 시도해 주세요」(클린챗과 같은 문구 · 같은 자리)를 보인다.
- WHEN 방장이 다른 사람으로 바뀌어 내가 방장이 아니게 되면, THE SYSTEM SHALL 「방 설정」을 감추고 열려 있으면 닫는다. 방이 끝나면 「방 설정」을 보이지 않는다.

### 요구사항: 방 만들기 「입장 알림」 칸  (→FR-9, US-10-1)
- THE SYSTEM SHALL 웹 방 만들기 화면에 「방 종류」 아래 「입장 알림」 칸을 켬으로 두고, 방장 종료 안내 문장 위에 놓는다(시안 1).
- WHEN 꺼 둔 채 방 생성이 성공하면, THE SYSTEM SHALL 만든 방의 roomId로 `PUT /v1/rooms/{roomId}/chat-settings {"joinNotice": false}`를 한 번 보내고, 결과를 기다리지 않고 완료 화면으로 넘어간다.
- IF 그 PUT이 실패하면, THEN THE SYSTEM SHALL 사용자에게 알리지 않는다 — 방은 켠 채로 남고 방장이 방 안에서 끈다(ARCH LD-19).
- THE SYSTEM SHALL 켠 채로 만들면 PUT을 보내지 않는다. 방 만들기 임시 저장(`clearCreateDraft`가 지우는 초안)에 이 칸 값을 함께 둔다.

### 요구사항: 이전 버전 호환  (→NFR-4, US-11-4, ARCH LD-17)
- THE SYSTEM SHALL 모르는 `t` · `kind` 값을 일반 메시지로 다룬다 — 서버에 종류가 더 생겨도 이 버전 화면이 깨지지 않게.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 해석기 · 목록 상태

- `ChatMessage`에 `kind: 'chat' | 'join'`을 더한다. 안내 · 모르는 값은 `'chat'`이다.
- `ChatCodec.fromWire`: `el.t === 'join'`이면 `b`가 없어도 받아들이고 `text: ''` · `requestId: null`. 그 밖에는 지금 규칙 그대로(본문이 문자열이 아니면 버림).
- `ChatCodec.fromRest`: `item.kind === 'join'`이면 `text`가 null이어도 받아들인다.
- `Row`는 바꾸지 않는다 — 입장 알림도 `kind: 'message'` 행이고, 그리는 쪽이 `message.kind`로 가른다. 그래서 병합 · 정렬 · 차단 필터가 손대지 않고 따라온다.

### 3.2 `JoinLine`

- 모양: 왼쪽 정렬 한 줄(왼쪽 여백 20px — 채팅 줄과 같다) · 입장 아이콘(13px, 선 아이콘) · 12px · 줄 높이 18px · `text-secondary`, 닉네임만 `text-primary` · font-weight 500, 양옆 선 없음, 위아래 여백 6px(시안 3). 방장 변경 · 방 종료 알림 줄(양옆 선)과 구분된다.
- 문구: `panel.chat.joined` — ko 「<nick/> 님이 들어왔어요」 · en 「<nick/> joined」. `<nick/>` 자리에 굵은 닉네임을 `Trans`로 넣는다(차단 확인 창과 같은 방식). 닉네임이 없으면 `panel.chat.unknown`.
- 접근성: `role="log"` 목록 안의 일반 텍스트 줄이다. 버튼 · 메뉴가 없다.

### 3.3 방 설정

- 확장: `ChatHeader`의 `open` 상태에 `'room-settings'`를 더한다. 메뉴 항목 아이콘은 `crown.svg`(이미 있음). 패널 머리는 「설정」 패널과 같은 뒤로 버튼 + `panel.chat.roomSettings.title` 「방 설정」 · 「Room settings」. 스위치 줄은 클린챗 줄과 같은 모양 — 이름 `panel.chat.joinNotice.name` 「입장 알림」 · 「Join notices」, 설명 `panel.chat.joinNotice.description` 「들어온 사람을 채팅에 알려요」 · 「Show who joins in the chat」, 줄 아래 `panel.chat.roomSettings.scope` 「방에 있는 모두에게 똑같이 적용돼요」 · 「Applies to everyone in this room」.
- 웹: `RoomMenuSheet`에 Astryx `Switch` 줄 하나(같은 이름 · 설명 문구), 실패 줄은 클린챗과 같은 모양.
- 상태 훅: `lib/chat/room-setting.ts`의 `createJoinNoticeSetting(request, roomId)` — 클린챗 `createCleanbotSetting`과 같은 모양(`value` · `busy` · `failed` · `load()` · `toggle()` · `dismissFailure()`). 다만 기기 저장이 없고 열 때마다 조회한다.

### 3.4 방 만들기 칸 (웹)

- 컴포넌트 `components/cowatch/JoinNoticeField.tsx` — 칸 이름 「입장 알림」 · 「Join notices」, 카드 안 제목 「누가 들어오면 채팅에 알려요」 · 「Announce new people in the chat」, 설명 「사람이 많아지면 방 안 설정에서 끌 수 있어요」 · 「You can turn this off later in room settings」, 오른쪽 Astryx `Switch`(40×24). 문구 키는 `cowatch.create.joinNotice.*`.
- `useCreateRoomForm`에 `joinNotice: boolean`(기본 true). `useCreateRoomFlow`는 생성 성공 직후 false일 때만 `updateChatSettings(roomId, false)`(`api/cowatch-chat-settings.ts`)를 부르고 실패를 삼킨다.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 실시간 입장 원소 | `{i,u,n,k,t:"join"}` | `kind:'join'` 메시지, 목록 끝에 「나 님이 들어왔어요」 | (→FR-8, US-9-1) |
| 2 | REST 입장 항목 | `kind:"join", text:null` | 1과 같은 줄, 시간순 자리 | (→FR-8, US-9-2) |
| 3 | 메뉴 없음 | 입장 줄 | 더보기 · 닉네임 누름 없음, 클린챗 가림 없음 | (→FR-8, US-9-1) |
| 4 | 차단한 사람 | 차단 목록의 userId 입장 줄 | 그리지 않음 | (→FR-8, US-9-4) |
| 5 | 재접속 겹침 | 기존 목록의 마지막이 입장 줄 하나뿐이고 새 50개에 그 줄이 있음 | 교체가 아니라 병합 | (→FR-8) |
| 6 | 안내 | `t:"notice"` 원소 | 봇 닉네임의 일반 메시지 | (→US-11-1) |
| 7 | 모르는 종류 | `t:"x"`에 `b` 있음 | 일반 메시지 | (→NFR-4) |
| 8 | 방장 메뉴 | 내가 방장 / 아님 | 「방 설정」 보임 / 없음 | (→FR-9, US-10-3) |
| 9 | 설정 열기 | GET `{joinNotice:false}` | 응답 전 비활성, 뒤 꺼짐 | (→FR-9) |
| 10 | 스위치 끄기 | 켬에서 누름, PUT 200 | 바로 꺼짐, 응답 전 비활성 | (→FR-9, US-10-2) |
| 11 | 저장 실패 | PUT 500 | 켬으로 되돌림 + 실패 문구 | (→FR-9) |
| 12 | 방장 넘어감 | 열린 채 `host-changed`로 내가 방장 아님 | 패널 닫힘 · 메뉴 항목 사라짐 | (→FR-9, US-10-4) |
| 13 | 웹 시트 | 방장이 웹 채팅 ⋯ 시트 | 입장 알림 스위치 줄, 동작은 9~11과 같음 | (→FR-9) |
| 14 | 방 만들기 기본 | 칸 건드리지 않고 생성 | PUT 0 | (→FR-9, US-10-1) |
| 15 | 끄고 만들기 | 끄고 생성 성공 | PUT `{joinNotice:false}` 1번, 완료 화면 지연 없음 | (→FR-9, US-10-1) |
| 16 | 끄고 만들기 실패 | 15에서 PUT 실패 | 안내 없음, 완료 화면 정상 | (→FR-9) |
| 17 | 문구 | ko · en | §3 문구 그대로, 닉네임 없음은 「알 수 없음」 | (→FR-8) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 확장 · 웹 공통 `ChatMessage.kind`가 유일한 새 상태다. 목록 행 구조는 그대로다(§3.1).
- 방 설정 값은 화면 메모리에만 둔다 — 패널을 열 때마다 조회하고 기기에 저장하지 않는다.
- 방 만들기 칸 값은 방 만들기 초안과 같은 수명이다.
- 상태 전이(스위치): `불러오는 중` → `확정(켬|끔)` → 누름 → `저장 중` → `확정` / 실패 → `확정(되돌림) + 실패 문구`.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- 서버: join-api SPEC의 원소 `t` · REST `kind` · chat-settings API. 배포 순서는 서버 먼저(ARCH §11).
- 확장 스토어 심사 기간 동안 확장 사용자는 입장 줄 · 방 설정을 못 본다 — 웹 채팅은 배포 즉시 보인다(ARCH §7).
- 화면 대조: 구현 뒤 시안 캔버스와 화면 캡처를 맞춰 보고 Figma 「같이보기 채팅」 페이지로 옮긴다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `ChatCodec` · `ChatMessage.kind`(확장 · 웹 사본)  (→FR-8, NFR-4)
- [ ] 2. `JoinLine` · `MessageList` 분기 · 문구(ko · en)  (→FR-8)
- [ ] ✅ 체크포인트: 케이스 1~7 · 기존 chat-ui 테스트 통과
- [ ] 3. `createJoinNoticeSetting` · `ChatHeader` 「방 설정」 · 웹 `RoomMenuSheet` 줄  (→FR-9)
- [ ] ✅ 체크포인트: 케이스 8~13
- [ ] 4. 웹 `JoinNoticeField` · `useCreateRoomForm` · `useCreateRoomFlow` · `api/cowatch-chat-settings.ts`  (→FR-9)
- [ ] ✅ 체크포인트: 케이스 14~16
- [ ] 5. 화면 캡처 대조 · Figma 이전  (→FR-8, FR-9)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 입장한 본인 화면에도 자기 입장 줄이 보인다 — 따로 막지 않는다.
- 같은 입장 원소가 다시 와도 messageId가 같아 한 번만 보인다.
- 방 설정 조회 중 패널을 닫았다 다시 열면 → 새로 조회하고 앞 응답은 버린다.
- 방이 끝난 뒤 생성 직후 PUT이 `room-ended`로 실패 → §2대로 삼킨다.
