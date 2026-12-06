# Spec: 실시간 채팅과 최근 대화 제공 — 입장 알림 · 메시지 종류 서버 (join-api 슬라이스)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-237-join-api |
| 도메인 | BE |
| 목적 | `yris-cowatch-api`의 메시지 종류 처리 · 입장 알림 저장과 방송 · 채팅 방 설정 API · 체류시간 사건과 Datadog 지표를 구현 수준으로 명세한다 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-237, ARCH-FDH-237 |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-26 |

> - 태스크 키: JIRA FDH-352(FDH-350 하위 작업).
> - 표기: `ARCH LD-n` · `ARCH §n` = ARCH-FDH-237. `FR-n` · `US-n` · `SD-n` · `SC-n` · `NFR-n` = PRD-FDH-237. `계약 n절` = `context/cowatch/interface-contract.html`(같이보기 공통 인터페이스 계약). `chat-api SPEC` = SPEC-FDH-237-chat-api(전송 · 최근 50개의 기존 명세). presence = 방 담당이 방마다 사용자별 실시간 연결 수를 세는 Redis 기록(확장 연결 해시 `users` · 웹 채팅 연결 해시 `web-users`).

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**
  - 전송 핸들러의 메시지 종류(`kind`) 처리 — 안내(`notice`)는 저장 없이 방송
  - 입장 알림 리스너 — `RoomJoined`를 받아 입장 항목 저장 → 방송
  - 최근 50개 조회 · 신고가 입장 항목을 다루는 방식
  - 채팅 방 설정 표 `chat_room_setting`과 `GET`/`PUT /v1/rooms/{roomId}/chat-settings`
  - presence 첫 연결 시각과 체류시간 사건 `cowatch/room_leave`
  - Datadog 분포 지표 · 대시보드 위젯 정의(Datadog 화면에서 손으로 만든다)
- **범위 밖**: 채팅 화면 · 방 만들기 화면(SPEC-FDH-237-join-ui) · 시계 봇의 `kind` 지정(SPEC-FDH-237-bot-notice) · 기존 전송 · 조회의 검증 · 멱등 · 저장 규칙(chat-api SPEC 그대로)
- **도메인**: BE (`yris-cowatch-api` 패키지 `chat` · `presence` · `common/usage`)
- **연결**
  - PRD: FR-8(입장 알림 저장 · 방송) · FR-9(방장 설정, 서버 쪽) · FR-10(메시지 종류 규칙) · FR-11(체류시간 기록 · Datadog) · US-9~US-11 · SC-3 · SC-4 · NFR-4
  - ARCH: §4(`kind` 속성 · `chat_room_setting` · presence 첫 연결 시각) · §5.1~5.8 · §9 입장 알림 시퀀스 · LD-15~LD-20

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 메시지 종류  (→FR-10, US-11, ARCH LD-15 · LD-18)
- WHEN SEND 본문에 `kind`가 없거나 null이면, THE SYSTEM SHALL 일반 채팅으로 처리한다(chat-api SPEC 그대로).
- IF `kind`가 문자열이 아니거나, `notice`가 아닌 값이거나, `notice`인데 보낸 사람이 시스템 계정이 아니면, THEN THE SYSTEM SHALL `chat-invalid-request`로 거부한다. 이 검사는 다른 입력 검증과 같이 Redis 호출 전에 끝낸다.
- WHEN 시스템 계정이 `kind: "notice"`로 보내면, THE SYSTEM SHALL 재전송 확인 · 도배 판정(chat-api SPEC §5.2)을 거친 뒤 DynamoDB에 저장하지 않고 원소에 `t: "notice"`를 붙여 방송한다.
- THE SYSTEM SHALL 안내를 방송할 때 Slack 채팅 알림(`SlackNotifier.messageStored`)과 이용 사건 `chat_send`를 남기지 않는다 — 둘 다 "새 항목 저장"에만 붙는다.

### 요구사항: 입장 알림 만들기  (→FR-8, US-9, ARCH LD-16)
- WHEN `RoomJoined`를 받으면, THE SYSTEM SHALL 처리를 `chatExecutor`(채팅 전용 스레드 풀)에 넘기고 즉시 돌아가 입장 응답을 늦추지 않는다.
- IF `RoomJoined.systemAccount()`가 true이면, THEN THE SYSTEM SHALL 아무것도 하지 않는다.
- IF 그 방의 `chat_room_setting.join_notice_enabled`가 false이면, THEN THE SYSTEM SHALL 아무것도 하지 않는다. 행이 없으면 켬으로 본다.
- WHEN 켜져 있으면, THE SYSTEM SHALL 새 messageId로 `{roomId, messageId, userId, kind: "join"}` 항목을 조건부 저장(`attribute_not_exists`)하고, 성공하면 입장한 사람의 닉네임을 조회해 입장 원소(§3.2)를 `RoomEventBus.publish(roomId, "chat", "chat.message", 원소)`로 방송한다.
- IF 저장이 실패하거나 제한 시간(2초 — chat-api SPEC §5.1과 같은 값)을 넘기면, THEN THE SYSTEM SHALL WARN 로그 `chat join notice store failed roomId={} userId={} cause={}`를 남기고 방송하지 않으며 다시 시도하지 않는다.
- THE SYSTEM SHALL 입장 알림 처리에서 전송 핸들러(`ChatSendService`) · 재전송 확인 · 도배 판정 · 욕설 판정 · Slack 채팅 알림 · 이용 사건 `chat_send`를 부르지 않는다.

### 요구사항: 최근 50개 · 신고와 입장 항목  (→FR-2, FR-8, ARCH LD-16 · LD-17)
- WHEN 최근 50개 조회 결과에 `kind = join` 항목이 있으면, THE SYSTEM SHALL `kind: "join"`, `text: null`, `requestId: null`, `moderation: null`과 입장한 사람의 `sender`로 응답에 싣는다.
- IF 항목에 `userId`가 없으면, THEN THE SYSTEM SHALL 그 항목만 빼고 WARN 로그를 남긴다 — 항목 하나 때문에 조회 전체가 실패하지 않는다.
- WHEN 신고 대상 항목이 `kind = join`이면, THE SYSTEM SHALL 대상이 없을 때와 같은 사유 `message-not-found`로 거부한다.

### 요구사항: 채팅 방 설정  (→FR-9, US-10, ARCH LD-19)
- WHEN `GET /v1/rooms/{roomId}/chat-settings`를 받으면, THE SYSTEM SHALL `requireMember`를 통과한 사용자에게 `{ "joinNotice": <값> }`을 돌려주고, 행이 없으면 true를 돌려준다.
- WHEN `PUT /v1/rooms/{roomId}/chat-settings`를 받으면, THE SYSTEM SHALL `requireHost`(계약 3-1절)를 통과한 경우에만 행을 넣거나 고치고(upsert) 저장한 값을 돌려준다. 같은 값을 다시 보내도 200이다.
- IF 방장이 아니면, THEN THE SYSTEM SHALL `not-host`(403)로 거부한다. 참여자가 아니거나 방이 없거나 끝났으면 `requireMember`와 같은 오류(`not-a-member` · `room-not-found` · `room-ended`)로 거부한다.
- IF 본문 `joinNotice`가 없거나 boolean이 아니면, THEN THE SYSTEM SHALL 클린챗 설정 PUT과 같은 검증 오류(400)로 거부한다.
- THE SYSTEM SHALL 설정이 바뀌어도 방송하지 않는다. 바뀐 값은 그 뒤 처리하는 `RoomJoined`부터 적용된다.

### 요구사항: 체류시간  (→FR-11, SC-4, ARCH LD-20)
- WHEN 사용자의 연결 수가 그 방에서 0에서 1이 되면(확장 연결 · 웹 채팅 연결을 합쳐서), THE SYSTEM SHALL presence 첫 연결 시각 해시에 `userId → 지금 시각(밀리초)`을 덮어쓴다.
- WHEN 사용자의 마지막 연결이 정상 해제(확장 · 웹 채팅 둘 다 없어짐)되면, THE SYSTEM SHALL 첫 연결 시각을 꺼내 지우고, 시스템 계정이 아니면 이용 사건 `room_leave`를 `dwell_sec = floor((지금 − 첫 연결 시각) / 1000)`으로 한 줄 남긴다.
- IF 첫 연결 시각이 없으면(배포 전에 연결된 사용자 등), THEN THE SYSTEM SHALL 사건을 남기지 않는다.
- WHEN 방 정리 스크립트가 방의 presence 키를 지우면, THE SYSTEM SHALL 첫 연결 시각 해시도 함께 지운다.
- THE SYSTEM SHALL 서버 장애 뒤 고아 연결 정리(`presence-orphan-conns` · `presence-dead-instance`)에서는 사건을 남기지 않는다. 남은 첫 연결 시각은 다음 첫 연결이 덮어쓴다.

## 3. 인터페이스 상세 (Interface Detail)

계약은 ARCH §5가 정본이다. 아래는 구현 수준 보충이다.

### 3.1 SEND 본문

`{"text": string, "kind"?: "notice" | null}`. 본문은 지금처럼 `JsonNode`로 받고(`ChatStompController`), `kind`를 `SendChatCommand`의 새 필드(`MessageKind` — `CHAT` · `NOTICE`)로 넘긴다. 종류 규칙 표는 `MessageKind` enum 하나에 둔다 — 값마다 "보낼 수 있는 쪽(`ANYONE` · `SYSTEM_ACCOUNT` · `SERVER`)" · "저장 여부" · "실시간 키 값"을 갖는다. `JOIN`은 `SERVER` 전용이라 SEND로는 만들 수 없다.

### 3.2 실시간 원소

`ChatWireElement`에 `@JsonProperty("t") String kind`를 더한다(`@JsonInclude(NON_NULL)` — 일반 채팅은 생략).

| 종류 | 싣는 키 |
|---|---|
| 일반 채팅 | `i u n k b c f`(지금 그대로) |
| 안내 | 일반 채팅 + `t: "notice"` |
| 입장 알림 | `i u n k t: "join"` — `b` · `c` · `f` 없음 |

### 3.3 최근 50개 응답

`ChatMessageResponse`에 `String kind`(일반 채팅 null · 입장 `"join"`)를 더한다. 입장 항목은 `text` · `requestId` · `moderation`이 null이다.

### 3.4 채팅 방 설정 REST

| | 요청 | 응답 200 | 오류 |
|---|---|---|---|
| GET `/v1/rooms/{roomId}/chat-settings` | — | `{"joinNotice": true}` | `not-a-member` 403 · `room-not-found` 404 · `room-ended` 409 |
| PUT 같은 경로 | `{"joinNotice": false}` | 저장한 값 | 위 셋 + `not-host` 403 · 검증 400 |

응답에 `Cache-Control: no-store`(클린챗 설정과 같게). 컨트롤러는 `chat/controller/external/ChatRoomSettingController`.

### 3.5 이용 사건 `room_leave`

`UsageEventRecorder.roomLeft(UsageContext usage, long dwellSec)` — 공통 칸 + `dwell_sec`(정수). `usage`는 끊긴 연결의 기록 문맥(`ConnectionInfo.usage(세션 속성)`)이다. 시스템 계정이면 부르지 않는다. `yris.usage-events.enabled`가 false면 남기지 않는다(다른 사건과 같음).

### 3.6 Datadog (화면에서 손으로 만든다)

- 로그 기반 지표: 이름 `yris.cowatch.dwell_sec`, 종류 distribution, 검색 `@action:cowatch @category:room_leave`, 값 `@dwell_sec`, 묶는 태그 없음.
- 대시보드 「같이보기 활동」 그룹에 시계열 위젯 하나: `p50:yris.cowatch.dwell_sec{*}` · `p75:yris.cowatch.dwell_sec{*}`, 하루 단위 집계. 제목 「같이보기 체류시간(초)」.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 종류 없음 | 사람이 `{"text":"안녕"}` | chat-api SPEC과 같이 저장 · 방송, 원소에 `t` 없음 | (→FR-10) |
| 2 | 사람의 안내 | 사람이 `kind:"notice"` | `chat-invalid-request`, Redis · DynamoDB 호출 0 | (→FR-10, US-11-2) |
| 3 | 입장 종류 지정 | 누구든 `kind:"join"` | `chat-invalid-request` | (→FR-10, US-11-2) |
| 4 | 모르는 종류 · 타입 오류 | `kind:"x"` · `kind:1` | `chat-invalid-request` | (→FR-10) |
| 5 | 봇 안내 | 시스템 계정이 `kind:"notice"` | 방송 원소 `t:"notice"`, PutItem 0, `messageStored` · `chatSent` 호출 0, 뒤이은 최근 50개에 없음 | (→FR-10, US-11-1, SC-3) |
| 6 | 봇 일반 채팅 | 시스템 계정이 종류 없이 | 사람 메시지처럼 저장 · 최근 50개 포함 | (→FR-10, US-11-3) |
| 7 | 입장 알림 켬 | 설정 행 없음, 사람 `RoomJoined` | `kind=join` 항목 1개, 원소 `i u n k t`(b · c 없음) 방송 | (→FR-8, US-9-1) |
| 8 | 입장 알림 끔 | `join_notice_enabled=false` | 항목 · 방송 0 | (→FR-9, US-10-1 · 2, SC-3) |
| 9 | 시스템 계정 입장 | `systemAccount=true` | 항목 · 방송 0 | (→FR-8, US-9-3) |
| 10 | 다시 들어오기 | 같은 사용자 재입장(`JoinOutcome`이 NEW 아님) | `RoomJoined` 없음 → 항목 0 | (→FR-8, US-9-3, SC-3) |
| 11 | 저장 실패 | DynamoDB 오류 주입 | WARN 1줄, 방송 0, 재시도 0 | (→FR-8) |
| 12 | 다른 경로 오염 없음 | 7번 상황 | `messageStored` · `chatSent` · 도배 스크립트 · 욕설 판정 호출 0 | (→FR-8) |
| 13 | 입장 응답 지연 없음 | 리스너가 3초 걸리게 주입 | `POST /join` 응답은 리스너를 기다리지 않음 | (→FR-8) |
| 14 | 최근 50개에 입장 항목 | 메시지 3 + 입장 1 | 4개 시간순, 입장 항목 `kind:"join"` · `text:null` | (→FR-2, US-9-2) |
| 15 | userId 없는 항목 | 테이블에 손상 항목 1 | 그 항목만 빠지고 200 | (→FR-2) |
| 16 | 입장 항목 신고 | 입장 항목 messageId로 신고 | `rejected:message-not-found` | (→FR-8) |
| 17 | 설정 조회 | 행 없음 / 행 false | `true` / `false` | (→FR-9, US-10-4) |
| 18 | 방장 설정 변경 | 방장 PUT false → 같은 값 다시 | 둘 다 200, 행 하나 | (→FR-9, US-10-2) |
| 19 | 방장 아님 | 참가자 PUT | `not-host` 403, 행 그대로 | (→FR-9, US-10-3) |
| 20 | 방장 위임 뒤 | 위임받은 새 방장 PUT | 200 | (→FR-9, US-10-4) |
| 21 | 체류 한 번 | 확장 연결 → 60초 뒤 해제 | `room_leave` `dwell_sec=60` 1줄 | (→FR-11) |
| 22 | 기기 둘 | 확장 연결 + 웹 채팅 연결, 확장만 해제 | 사건 0 · 첫 연결 시각 유지 → 웹까지 해제 시 1줄 | (→FR-11, SD-16) |
| 23 | 시스템 계정 체류 | 봇 연결 · 해제 | 사건 0, 첫 연결 시각은 지워짐 | (→FR-11) |
| 24 | 첫 연결 시각 없음 | 해시에 값 없이 해제 | 사건 0 | (→FR-11) |
| 25 | 방 정리 | 방 정리 스크립트 실행 | 첫 연결 시각 해시 삭제 | (→FR-11) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- **DynamoDB 채팅 테이블**: 속성 `kind`(S)를 더한다 — 입장 항목에만 `"join"`. 테이블 정의(`yris-infra`) 변경 없음(키 외 속성은 스키마가 없다). 태스크 역할 권한은 이미 있는 PutItem · Query · GetItem으로 충분하다.
- **RDS 마이그레이션 `V16__create_chat_room_setting.sql`**: `chat_room_setting(room_id varchar PRIMARY KEY, join_notice_enabled boolean NOT NULL, updated_at timestamptz NOT NULL)`. 엔티티 `chat/entity/ChatRoomSetting`은 `ChatUserSetting`과 같은 모양. `room_id`에 외래 키를 걸지 않는다(`chat_user_setting`과 같게). 테스트 `DatabaseCleaner`의 정리 대상에 넣는다.
- **Redis**: `PresenceRedisKeys.since(roomId)` = `cowatch:presence:room:{roomId}:since`(해시, `userId → 밀리초`). `presence-add.lua` · `presence-web-add.lua`는 상대 쪽 사용자 해시(`users` ↔ `web-users`)를 KEYS로 더 받아, 이 쪽 연결 수가 1이 되고 상대 쪽에 사용자가 없을 때 `HSET`한다. `presence-remove.lua` · `presence-web-remove.lua`는 `last == 1`이고 상대 쪽에도 없을 때 `HGET` → `HDEL`하고 그 값을 결과 끝에 더해 돌려준다(없으면 0). `presence-purge-room.lua`는 이 키도 `DEL`한다.
- **트랜잭션 경계**: 설정 PUT은 upsert 한 번. 입장 알림은 설정 조회와 PutItem 사이에 트랜잭션을 두지 않는다 — 그 사이 설정이 바뀌면 바뀌기 전 값으로 한 건이 만들어지거나 빠질 수 있고, 이것은 허용한다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **방 담당(김민우) 리뷰가 필요한 코드**: presence 스크립트 5개(add · web-add · remove · web-remove · purge-room)와 `PresenceService`의 해제 결과 처리. `RoomJoined`는 이미 있는 이벤트를 듣기만 한다.
- **문서**: 계약 7-1절 채팅 행에 `kind` · `t` · 입장 원소 · chat-settings API를 더한다(채팅 담당 소유 절). ARCH-FDH-308 §5.1 사건 표에 `cowatch` · `room_leave` · `dwell_sec` 행을 더한다.
- **배포 순서**: 이 슬라이스가 먼저 나간다(ARCH §11).
- **Datadog**: 배포 뒤 `room_leave` 사건이 Datadog에 들어오는 것을 확인하고 §3.6을 만든다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `MessageKind` enum · `SendChatCommand.kind` · 컨트롤러 파싱 · 검증(§2 메시지 종류)  (→FR-10)
- [ ] 2. `ChatSendService` — `NOTICE`면 저장을 건너뛰고 방송, 원소 `t`  (→FR-10)
- [ ] ✅ 체크포인트: 케이스 1~6
- [ ] 3. `V16` 마이그레이션 · `ChatRoomSetting` 엔티티 · 저장소 · 서비스 · `ChatRoomSettingController`  (→FR-9)
- [ ] 4. 입장 알림 리스너(`chat/service/JoinNoticeListener`) — `chatExecutor` · 설정 조회 · PutItem · 방송  (→FR-8)
- [ ] 5. `ChatHistoryService` 입장 항목 · `userId` 없는 항목 처리, `ChatReportService` 입장 항목 거부  (→FR-2, FR-8)
- [ ] ✅ 체크포인트: 케이스 7~20
- [ ] 6. presence 스크립트 5개 · `PresenceRedisKeys.since` · `PresenceService` 해제 결과 → `UsageEventRecorder.roomLeft`  (→FR-11)
- [ ] ✅ 체크포인트: 케이스 21~25 · 기존 presence 통합 테스트 전부 통과
- [ ] 7. 계약 7-1절 · ARCH-FDH-308 §5.1 문서 갱신  (→FR-10, FR-11)
- [ ] 8. 배포 뒤 Datadog 지표 · 위젯(§3.6)  (→FR-11, SC-4)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 봇이 같은 안내를 다시 보냄(같은 `x-request-id`) → 재전송 확인이 같은 messageId를 돌려주고 다시 방송한다. 화면은 같은 messageId를 한 번만 보인다(ARCH §5.5).
- 입장 직후 방이 끝남 → 입장 항목이 끝난 방에 남아도 아무도 조회하지 못해 무해하다.
- 입장한 사람 닉네임 조회 실패 → 원소에서 `n` · `k`를 빼고 방송한다(일반 메시지와 같음).
- 설정 PUT과 입장이 거의 동시 → §5 트랜잭션 경계대로 한 건의 차이를 허용한다.
- presence 스크립트가 Redis 오류로 실패 → 지금처럼 연결 처리 오류로 다룬다. 체류 사건만 빠진다.
