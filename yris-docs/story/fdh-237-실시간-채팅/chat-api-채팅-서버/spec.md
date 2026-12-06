# Spec: 실시간 채팅과 최근 대화 제공 — 채팅 서버 (chat-api 슬라이스)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-237-chat-api |
| 도메인 | BE |
| 목적 | `yris-cowatch-api` `chat` 도메인의 전송 핸들러·최근 50개 조회 API와 `yris-infra` 채팅 테이블을 구현 수준으로 명세한다 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-237, ARCH-FDH-237 |
| 후행 | CodeGen |
| 상태 | Review |
| 최종 수정일 | 2026-10-01 |

> - 선행 ARCH-FDH-237 미승인(Review, 2026-09-28) — 변경 시 이 문서 연쇄 수정.
> - 태스크 키 미발급 — 발급 시 폴더 개명(`chat-api-채팅-서버` → `<태스크 키>-채팅-서버`).
> - 표기: `계약 n절` = `context/cowatch/interface-contract.html`(같이보기 공통 인터페이스 계약). `LD-n`·`§n` 앞에 `ARCH`가 붙으면 ARCH-FDH-237, `FR-n`·`US-n`·`SD-n`·`SC-n`·`NFR-n`은 PRD-FDH-237.

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**
  - STOMP 전송 핸들러 `/app/rooms/{roomId}/chat` — 검증·정규화 → 재전송 중복 확인 → DynamoDB 저장 → 방송
  - REST `GET /v1/rooms/{roomId}/messages` — 최근 50개
  - 오류 슬러그(오류 종류를 가리키는 ProblemDetail `type` 값) 4종(§3.4)
  - `yris-infra` 채팅 메시지 테이블 정의
  - 로컬·테스트 설정(DynamoDB Local·Redis)
- **범위 밖**
  - 방 담당(계약 소유 A) 제공물 — WebSocket 설정, 인증·구독 권한 인터셉터, `RoomEventBus` 브리지와 100ms 배열 송신, `DisplayNameResolver`, `stub` 프로파일 대체 구현. 이 슬라이스는 쓰기만 한다(§6)
  - 도배 판정(FDH-238) · 모더레이션 값(FDH-240) · 채팅 로그(FDH-241)
  - 테스트 클라이언트(SPEC-FDH-237-test-client) · 익스텐션 화면(SPEC-FDH-237-chat-ui)
- **도메인**: BE (`yris-cowatch-api` 패키지 `com.yris.cowatch.chat` + `yris-infra`)
- **연결**
  - PRD: FR-1(전달·저장·재시도 1건) · FR-2(최근 50개, 중복·누락 0) · FR-3(입력 검증·참가자만) · FR-5(메시지 형식 계약) · US-1~US-5 · SC-2(비참가자·강퇴자 메시지 전달 0건) · NFR-1(방 단위 지연) · NFR-2(계정과 분리 저장·IP 없음)
  - ARCH: §3 Backend(패키지·레이어) · §4(테이블·Redis 멱등 키·불변식) · §5.1~5.4·§5.6(전송·실시간 원소·REST·거부) · §9(전송 시퀀스) · LD-2(저장 확인 뒤 방송) · LD-3(Redis 대응 + 조건부 저장) · LD-4(`x-request-id` = 클라이언트 메시지 ID) · LD-6(봉투 없는 한 글자 키 배열) · LD-7(REST camelCase) · LD-8(시각 = messageId 안 서버 수신 시각) · LD-10(방 파티션·온디맨드·강한 일관성 조회)

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 전송 — 저장 확인 뒤 방송  (→FR-1, FR-5)
- WHEN 방 담당 인터셉터를 통과한 SEND가 도착하면, THE SYSTEM SHALL 검증·정규화(§3.2) → 재전송 확인 키 등록(§5.2) → 조건부 저장(같은 키가 없을 때만 쓰기, §5.1) 순으로 처리하고 저장 성공 응답을 받은 뒤에만 방송한다(ARCH §9).
- THE SYSTEM SHALL 본문의 `text` 외 필드(작성자·방·시각·messageId 등)를 무시하고 작성자는 연결의 `Principal`, 방은 목적지의 `{roomId}`로 정한다(US-4 규칙 1행).
- WHILE DynamoDB 저장이 진행 중이면, THE SYSTEM SHALL STOMP 수신 스레드를 즉시 반환하고, 저장이 끝나면 `chatExecutor`(채팅 전용 스레드 풀)에서 작성자 닉네임 조회 → 방송을 차례로 한다(LD-2).
- WHEN 저장이 성공하면, THE SYSTEM SHALL `RoomEventBus.publish(roomId, "chat", "chat.message", 원소)`를 한 번 호출한다. 원소(실시간 배열에 담기는 메시지 한 건)는 §3.3.
- IF 저장이 제한 시간(총 2초, §5.1) 안에 성공하지 못하면, THEN THE SYSTEM SHALL 방송하지 않고 보낸 세션에 `chat-unavailable`을 통지한다.

### 요구사항: 재전송 멱등  (→FR-1, SD-4)
- WHEN 같은 사용자가 같은 방에 같은 `x-request-id`를 멱등 키 TTL(3분) 안에 다시 보내면, THE SYSTEM SHALL 처음 발급한 messageId로 저장을 시도하고 새 항목을 만들지 않는다.
- WHEN 조건부 저장이 실패하고 돌려받은 기존 항목의 `(userId, requestId)`가 요청과 같으면, THE SYSTEM SHALL 저장 성공으로 보고 **기존 항목의 내용**으로 방송한다(먼저 저장된 본문이 정본).
- IF 기존 항목의 `(userId, requestId)`가 요청과 다르면(messageId 충돌), THEN THE SYSTEM SHALL 경고 로그를 남기고 멱등 키를 지운 뒤 `chat-unavailable`을 통지한다(재전송이 새 messageId를 받게 — LD-3).
- IF Redis 호출이 실패하거나 제한 시간(200ms)을 넘기면, THEN THE SYSTEM SHALL 저장하지 않고 `chat-unavailable`을 통지한다(중복 저장보다 실패 — ARCH §7).

### 요구사항: 입력 검증  (→FR-3, US-4)
- IF `x-request-id` 헤더가 없거나 §3.1 형식이 아니면, THEN THE SYSTEM SHALL `chat-invalid-request`로 거부한다.
- IF 본문이 JSON 객체가 아니거나 `text`가 없거나 문자열이 아니면, THEN THE SYSTEM SHALL `chat-invalid-request`로 거부한다.
- IF 정규화한 본문에 보이는 글자가 없으면, THEN THE SYSTEM SHALL `chat-empty`로 거부한다.
- IF 정규화한 본문이 200 코드포인트를 넘으면, THEN THE SYSTEM SHALL `chat-too-long`으로 거부한다.
- THE SYSTEM SHALL 검증을 Redis·DynamoDB 호출 전에 끝내, 거부된 요청은 멱등 키도 저장 항목도 방송도 남기지 않는다.

### 요구사항: 참가자만 전송  (→FR-3, US-5, SC-2)
- THE SYSTEM SHALL 전송 권한을 방 담당 인터셉터의 "이 연결이 그 방을 구독 중" 검사(계약 1-4절)에 맡기고 핸들러에서 다시 확인하지 않는다 — 강퇴는 방 담당 제어 메시지가 로컬 구독 표에서 지워 그 즉시 SEND가 막힌다(계약 3-2절).

### 요구사항: 최근 50개 조회  (→FR-2, US-2·3·5)
- WHEN `GET /v1/rooms/{roomId}/messages`를 받으면, THE SYSTEM SHALL `requireMember(roomId, userId)` → 강한 일관성 역순 Query(`Limit 50`) → 작성자 닉네임 일괄 조회 → 오래된 것부터 응답한다(§3.3).
- IF `requireMember`가 실패하면, THEN THE SYSTEM SHALL 계약 3-4절 슬러그를 그대로 낸다(`not-a-member` 403 · `room-not-found` 404 · `room-ended` 409). 토큰이 없으면 `unauthenticated` 401.
- IF 닉네임 조회가 실패하거나 결과에 그 사용자가 없으면, THEN THE SYSTEM SHALL 해당 `sender.nickname`·`nicknameCode`를 null로 내고 응답은 성공시킨다(계약 2-3절).
- IF DynamoDB 조회가 실패하면, THEN THE SYSTEM SHALL 503 `chat-unavailable`을 낸다.

## 3. 인터페이스 상세 (Interface Detail)

계약 형태(목적지·경로·원소 키·응답 JSON 모양·거부 부류)는 ARCH §5가 정본이다. 아래는 구현 수준 추가분만.

### 3.1 SEND 요청 검증

| 대상 | 규칙 |
|---|---|
| 헤더 `x-request-id` | 필수. `^[A-Za-z0-9_-]{8,36}$`. 클라이언트는 무작위 8자(영숫자)를 만든다 — 실시간 원소 `c`로 방 전원에게 복제되므로 짧게 |
| 본문 | JSON 객체 `{"text": string}`. 모르는 필드는 무시(Jackson 기본). `text`는 정규화 뒤 §3.2 판정. 변환 실패(`MessageConversionException`)는 `ChatStompController`의 `@MessageExceptionHandler`가 `chat-invalid-request`로 바꾼다 — 핸들러 밖 예외가 STOMP ERROR·연결 종료로 번지지 않게 |
| 전송 프레임 크기 | 채팅 별도 상한을 두지 않는다. 방 담당 WebSocket 설정의 메시지 크기 상한(Spring 기본 64KB)이 곧 상한이고, 200자 판정이 실질 상한이다 |

### 3.2 본문 정규화·판정 순서 (`ChatTextNormalizer`)

순서가 결과를 바꾸므로 이 순서가 정본이다. 익스텐션·테스트 클라이언트의 사전 판정도 같은 순서를 따른다.

1. **금지 문자 제거** — 아래 코드포인트를 지운다(공백으로 바꾸지 않음).
   - 제어 문자: 일반 범주 `Cc` 전체(개행 `\n`·`\r`·탭·NEL 포함) + 줄·문단 구분자 U+2028·U+2029
   - 제로폭 문자: U+200B · U+2060 · U+FEFF · U+180E. **ZWJ(U+200D)·ZWNJ(U+200C)는 보존**한다 — 결합 이모지(👨‍👩‍👧)를 깨지 않기 위해
   - 양방향 제어 문자: U+200E · U+200F · U+061C · U+202A~U+202E · U+2066~U+2069
2. **NFC 정규화** — `java.text.Normalizer` NFC. 분해형 한글(초성+중성+종성)을 한 글자로 합쳐 "한글 1자" 셈을 지킨다.
3. **공백 합치기** — 유니코드 `White_Space` 속성 문자가 하나 이상 이어지면 U+0020 하나로 바꾼다(U+00A0·U+3000 포함).
4. **앞뒤 공백 제거**.
5. **빈 판정** — ZWJ·ZWNJ·U+0020을 뺀 문자가 0개면 `chat-empty`.
6. **길이 판정** — `codePointCount > 200`이면 `chat-too-long`. 저장될 텍스트로 센다(합쳐지는 공백은 세지 않음). 결합 이모지는 구성 코드포인트 수만큼 센다(PRD US-4 "코드포인트로 센다").

결과 문자열을 저장·방송한다. `<`·`&` 같은 글자는 그대로 둔다(이스케이프는 클라이언트 — US-4 저장 형태).

### 3.3 실시간 원소 · REST 응답 구현 규칙

- **실시간 원소**(ARCH §5.2 키 `i`·`u`·`n`·`k`·`b`·`c`·`f`): `service/ChatWireElement` record + `@JsonInclude(NON_NULL)`. 닉네임 조회가 실패하면 `n`·`k`를 생략하고, `f`는 이 슬라이스에서 항상 생략(값은 FDH-240).
- **REST 응답**(ARCH §5.3 모양): 정렬 키 오름차순(= messageId 사전순 = 발급 시각순), 최대 50개. `moderation`은 항상 null. `sender.userId`는 UUID 문자열. 헤더 `Cache-Control: no-store`.
- DTO: `ChatMessagesResponse { messages }` · `ChatMessageResponse { messageId, sender, text, requestId, moderation }` · `ChatSenderResponse { userId, nickname, nicknameCode }`.

### 3.4 오류 슬러그 (채팅 소유 — 계약 7절에 추가할 표)

| type | status | 언제 | 클라이언트 동작 |
|---|---|---|---|
| `chat-invalid-request` | 400 | `x-request-id` 없음·형식 위반, 본문 형식 위반 | 재전송 안 함(클라이언트 결함) |
| `chat-empty` | 400 | 정규화 뒤 보이는 글자 0개 | 재전송 안 함, 사유 표시 |
| `chat-too-long` | 400 | 정규화 뒤 200 코드포인트 초과 | 재전송 안 함, 사유 표시 |
| `chat-unavailable` | 503 | 저장 실패·제한 시간 초과·messageId 충돌·Redis 오류·조회 실패 | 같은 `x-request-id`로 자동 재전송 |
| `chat-rate-limited` | 429 | 도배 판정 거부(FDH-238 — SPEC-FDH-238-flood-api §3.2) | 재전송 안 함, 도배 안내(SPEC-FDH-238-flood-ui) |

- STOMP 거부는 `StompErrors.sendToSession(sessionId, problem)`으로 `/user/queue/errors`에 보낸다. 본문 = 계약 1-3절 ProblemDetail(`type`·`title`·`status`·`detail`·`destination`·`requestId`).
- `detail`에 내부 원인(시간 초과·충돌 등)을 싣지 않는다 — 원인은 로그(§5.3)에만.
- `title`은 개발자용 영문 한 줄. 사용자 문구는 클라이언트가 `type`으로 고른다.

### 3.5 패키지 배치 (backend-module §3 레이어 규칙)

| 위치 | 클래스 |
|---|---|
| `chat.controller.external` | `ChatStompController`(`@MessageMapping`) · `ChatMessageController`(REST) |
| `chat.dto.api.external.request` | `ChatSendRequest` |
| `chat.dto.api.external.response` | §3.3 DTO 3종 |
| `chat.dto.interdomain.command` / `query` / `result` | `SendChatCommand` · `RecentMessagesQuery` · `ChatMessageResult` |
| `chat.service` | `ChatSendService` · `ChatHistoryService` · `ChatTextNormalizer`(순수 클래스) · `ChatWireElement` · `MessageIds`(발급·시각 추출) |
| `common.config` | `ChatDynamoDbConfig`(`DynamoDbAsyncClient`) · `ChatExecutorConfig` · `ChatLocalTableInitializer`(`@Profile("stub")`) |

repository·entity 패키지는 없다(JPA 미사용 — ARCH §3).

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

층: **U** = 단위(순수 클래스) · **I** = 통합(`stub` 프로파일 + Testcontainers Redis·DynamoDB Local, STOMP 클라이언트로 SEND·SUBSCRIBE) · **L** = AWS 부하 실험(`yris-cowatch-api` `spike/loadtest` 하네스 재사용).

고정 데이터(계약 8-1절 대체 구현): U1 민우(R1 방장) · U2 영표 · U3 의현(R1에 연결 2개) · U4 방문자(R1에서 강퇴됨) / R1 공개·진행 중(U1·U2·U3 참가) · R2 비번방(U2만 참가) · R3 종료된 방.

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | U 공백·개행만 | `"  \n \t "` | `chat-empty` | (→FR-3, US-4-1) |
| 2 | U 한글 200자 | 한글 200자 | 통과, 200자 그대로 | (→FR-3, US-4) |
| 3 | U 한글 201자 | 한글 201자 | `chat-too-long` | (→FR-3, US-4-2) |
| 4 | U 제로폭 공백·꺾쇠 | `a`+U+200B+`b<b>` | `ab<b>` | (→FR-3, US-4-3) |
| 5 | U 개행·연속 공백 | `안녕`+`\n`+`반가워`+공백 4개+`요` | `안녕반가워 요` | (→FR-3, US-4-5) |
| 6 | U 분해형 한글 | U+1112 U+1161 U+11AB(한) | U+D55C 1자 | (→FR-3, US-4) |
| 7 | U 결합 이모지 보존 | 👨+ZWJ+👩+ZWJ+👧 | 그대로(ZWJ 유지), 길이 5 | (→FR-3, US-4) |
| 8 | U ZWJ만 | ZWJ 3개 | `chat-empty` | (→FR-3, US-4) |
| 9 | U 양방향 제어 제거 | `abc`+U+202E+`def` | `abcdef` | (→FR-3, US-4) |
| 10 | U 넓은 공백 합치기 | `a`+U+3000+U+00A0+`b` | `a b` | (→FR-3, US-4) |
| 11 | U 길이는 저장 텍스트로 | 190자 + 공백 20개 연속 + `x` | 통과(192자) | (→FR-3, US-4) |
| 12 | U messageId 형식·시각 | 발급 1건 | `^m_[0-9a-f]{32}$`, 버전 니블 7, 앞 48비트 = 발급 시각(ms) | (→FR-5, LD-8) |
| 13 | I 정상 전송·수신 | R1에서 U1이 `x-request-id=abcd1234`, `안녕` | U1·U2 연결이 원소 1개 수신: `i` 형식 일치, `u`=U1, `n`=`민우`, `k`=`#KR1233`, `b`=`안녕`, `c`=`abcd1234`, `f` 없음. 테이블에 항목 1개 | (→FR-1, FR-5, US-1-1) |
| 14 | I 여러 기기 | U3 연결 2개 구독, U3가 한 연결에서 전송 | 두 연결 모두 같은 `i` 수신(보낸 연결도 에코 수신) | (→FR-1, US-1-2) |
| 15 | I 본문 사칭 무시 | 본문 `{"text":"hi","userId":"U2","messageId":"m_…"}` | 저장·원소의 작성자 = U1, messageId는 서버 발급 | (→FR-3, US-4-4) |
| 16 | I 재전송 멱등 | 같은 `x-request-id`로 3회 SEND | 항목 1개, 방송 원소의 `i` 모두 같음 | (→FR-1, US-1-3, SD-4) |
| 17 | I 재전송 본문 다름 | 같은 ID, 두 번째는 `text`가 다름 | 항목 1개, 두 방송 모두 첫 본문 | (→FR-1, SD-4) |
| 18 | I TTL 밖 재전송 | 멱등 키 강제 삭제 후 같은 ID SEND | 항목 2개 — ARCH §4 불변식의 보장 범위 밖임을 고정하는 회귀 기준 | (→FR-1, ARCH §4) |
| 19 | I messageId 충돌 | 발급기를 고정값으로 대체, 다른 사용자가 먼저 같은 messageId 저장 | `chat-unavailable`, 방송 없음, 경고 로그, 멱등 키 삭제됨 | (→FR-1, LD-3) |
| 20 | I 저장 제한 시간 초과 | DynamoDB 응답 3초 지연 주입 | 2초 안에 `chat-unavailable`, 방송 없음 | (→FR-1, LD-2) |
| 21 | I 저장 중 수신 스레드 비점유 | DynamoDB 응답 2초 지연, 인바운드 스레드 수보다 많은 SEND 50개를 동시에 | 모든 핸들러 호출이 저장 완료 전에 반환(반환 시각 기록) | (→NFR-1, LD-2) |
| 22 | I Redis 장애 | Redis 컨테이너 일시 정지 | `chat-unavailable`, 항목 0개, 방송 없음 | (→FR-1, ARCH §7) |
| 23 | I `x-request-id` 없음 | 헤더 없이 SEND | `chat-invalid-request`(`requestId` null), 멱등 키·항목·방송 없음 | (→FR-3) |
| 24 | I `x-request-id` 형식 위반 | `ab` · `가나다라마바사아` · 37자 | 각각 `chat-invalid-request` | (→FR-3) |
| 25 | I 본문 형식 위반 | `hello`(JSON 아님) · `{"text":1}` · `{}` | 각각 `chat-invalid-request` | (→FR-3) |
| 26 | I 빈 메시지·초과 거부 경로 | 케이스 1·3 입력을 SEND | `chat-empty`·`chat-too-long`, `requestId` = 보낸 값, 저장·방송 없음 | (→FR-3, US-4-1·2) |
| 27 | I 비참가자 전송 | R2 비참가자 U1이 R2 chat 목적지 SEND | 방 담당 인터셉터가 버림 — 핸들러 미도달, 저장·방송 0 | (→FR-3, US-5-1, SC-2) |
| 28 | I 강퇴 뒤 전송 | R1 U2 구독 중 `POST /stub/rooms/R1/kick {U2}` 후 SEND | 저장·방송 0, 연결 4403 | (→FR-3, US-5-2, SC-2) |
| 29 | I 최근 50개 — 120개 | R1에 120개 저장 후 GET | 71~120번째 50개, 오름차순 | (→FR-2, US-2-1) |
| 30 | I 최근 50개 — 12개·0개 | 12개 / 빈 방 | 12개 / `{"messages":[]}` | (→FR-2, US-2-1) |
| 31 | I 회차 무관 | 회차 전환 전 40개·후 30개 | 최근 50개(회차 구분 없음) | (→FR-2, US-2-2, SD-7) |
| 32 | I 조회 권한 | R2에 U1 GET · R3(종료) GET · 없는 방 GET · 토큰 없음 | 403 `not-a-member` · 409 `room-ended` · 404 `room-not-found` · 401 `unauthenticated` | (→FR-3, US-5-1) |
| 33 | I 조회 응답 형식 | 1건 저장 후 GET | `messageId`·`sender{userId,nickname,nicknameCode}`·`text`·`requestId`·`moderation:null` 전부 존재, 헤더 `Cache-Control: no-store` | (→FR-5, LD-7) |
| 34 | I 닉네임 조회 실패 | `FixedDisplayNameResolver`가 모르는 사용자 | 원소 `n`·`k` 없음 / REST `nickname`·`nicknameCode` null, 응답 200 | (→FR-5, 계약 2-3절) |
| 35 | I 강한 일관성 | Query 요청 캡처 | `ConsistentRead=true`, `ScanIndexForward=false`, `Limit=50` | (→FR-2, LD-10) |
| 36 | I 조회 실패 | DynamoDB 컨테이너 정지 | 503 `chat-unavailable` | (→FR-2) |
| 37 | I IP 미저장 | 전송 후 항목 속성 목록 | `roomId`·`messageId`·`userId`·`text`·`requestId`만 | (→NFR-2) |
| 38 | L 평상시 방 | 500명·초당 50개·3분, 실제 브리지(RabbitMQ)·ALB | 전달 지연 95% ≤ 500ms, 누락 0 | (→NFR-1) |
| 39 | L 최대 부하 방 | 1,000명·초당 100개·3분 | 95% ≤ 1초 · 99% ≤ 2초, 누락 0 | (→NFR-1) |

케이스 38·39는 방 담당 실제 구현(브리지·인터셉터)이 붙어야 돈다 — 그 전 통과는 "단독 검증 완료"(대체 구현으로만 확인한 상태 — 계약 9-1절)로만 센다.

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

### 5.1 DynamoDB 저장 (`ChatSendService`)

- 항목 속성은 ARCH §4 표 그대로(`roomId`·`messageId`·`userId`·`text`·`requestId`). `moderation`은 쓰지 않는다.
- `PutItem` + `ConditionExpression: attribute_not_exists(messageId)` + `ReturnValuesOnConditionCheckFailure: ALL_OLD`(조건이 실패하면 기존 항목을 돌려받는다).
- 클라이언트 설정: 시도당 제한 800ms · 호출 전체 2초 · 최대 3회(표준 재시도 모드). 전체 2초는 클라이언트 에코 대기 첫 3초(SPEC-FDH-237-chat-ui)보다 짧게 둬, 서버 실패가 클라이언트 재전송보다 먼저 `chat-unavailable`로 도착하게 한다.
- 완료 콜백은 `thenAcceptAsync(…, chatExecutor)`로 넘긴다 — SDK 스레드에서 닉네임 조회·방송을 하지 않는다.
- 트랜잭션 경계는 없다 — 쓰기는 항목 하나이고, Redis와 DynamoDB 사이의 원자성은 조건부 저장과 재전송으로 메운다(LD-3).

### 5.2 재전송 확인 키 (Redis 멱등 키)

- 키 `cowatch:chat:room:{roomId}:req:{userId}:{requestId}` → 값 messageId. TTL 3분(계약 3-3절 키 규약 `cowatch:{domain}:room:{roomId}:*`).
- "없으면 새 messageId를 쓰고 있으면 기존 값을 돌려주는" 한 번의 원자 호출(Lua `GET` → 없으면 `SET … PX 180000`). 명령 제한 시간 200ms.
- TTL 3분 = 클라이언트 자동 재전송 창 1분 + 여유. 창 밖 재전송은 새 항목이 된다(ARCH §4 불변식 — TTL 안에서만 1건).

### 5.3 닉네임 조회·실행기·로그

- 전송: 저장 성공 뒤 `chatExecutor`에서 `DisplayNameResolver.resolve({userId})` → 방송. 조회가 실패하면 `n`·`k` 없이 방송한다. 캐시 미스 때의 core 호출은 수신 스레드가 아니라 이 풀의 스레드만 기다리게 하고, 그 호출의 제한 시간(300ms)은 `DisplayNameResolver` 구현이 건다(방 담당 요청 — §6).
- 조회: 50개의 작성자를 한 번에 조회한다(계약 2-3절 배치 100 이내).
- `chatExecutor`: 고정 크기 스레드 풀(크기는 설정값, 초기 8). 가득 차 거부되면 그 메시지는 방송이 빠지고, 클라이언트 자동 재전송이 멱등 경로로 방송한다.
- 로그: 실패마다 `roomId`·`userId`·`requestId`·`messageId`·원인. **본문은 남기지 않는다**(C-4 최소 수집 — 채팅 로그는 FDH-241 몫).

### 5.4 messageId 발급 (`MessageIds`)

`m_` + UUID v7 소문자 16진수 32자(계약 1-1절)를 `MessageIds`에서 만든다 — 앞 48비트 = 밀리초 시각, 버전 7, 나머지 `SecureRandom`. 같은 밀리초 안의 단조 증가는 보장하지 않는다(SD-6 허용).

### 5.5 테이블 정의 (`yris-infra`)

- 이름: prod `yris-chat-messages`, 그 외 환경 `yris-chat-messages-<env>`(기존 `modules/dynamodb` 이름 규칙).
- 키 `roomId`(S, 파티션) · `messageId`(S, 정렬) · `PAY_PER_REQUEST` · TTL 없음 · 저장 암호화는 기본값(추가 설정 없음 — ARCH LD-10).
- prod만 시점 복구(PITR)·삭제 보호·`prevent_destroy`(기존 모듈과 같은 환경 분기).
- 출력 `chat_table_name`·`chat_table_arn`. cowatch 태스크 역할에 이 ARN의 `dynamodb:PutItem`·`dynamodb:Query`·`dynamodb:GetItem`만 붙인다. 채팅 자신은 PutItem·Query만 쓰고, GetItem은 신고의 메시지 존재·작성자 확인용이다(SPEC-FDH-239-report-api §5.3 — 키로 한 건, 강한 일관성). 고치거나 지우는 권한은 없다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **방 담당(FDH-252·253) 제공물 — 아직 코드 없음**(`yris-cowatch-api` main = 템플릿 초기 커밋, 2026-09-28): WebSocket 설정 · AUTH/ACCESS 인터셉터 · `StompErrors` · `RoomAccess.requireMember` · `DisplayNameResolver` · `RoomEventBus` · `stub` 프로파일(`POST /stub/tokens`, `/stub/rooms/{id}/kick` 등, 고정 데이터 U1~U4·R1~R3). 이 인터페이스들이 들어오기 전엔 컴파일되지 않는다.
- **방 담당에 요청(합의 필요)**:
  - 채팅 도메인 이벤트를 이벤트 봉투(envelope — 계약 4-4절이 모든 실시간 이벤트에 씌우는 공통 겉포장) 없는 100ms 배열로 송출(LD-6 — 불발 시 ARCH §7대로 봉투 + 압축, 이 슬라이스 코드는 그대로)
  - 채팅 목적지 SUBSCRIBE에 대한 RECEIPT 프레임(구독 등록을 마쳤다는 서버 확인 — LD-10. 이 슬라이스는 쓰지 않고 클라이언트가 쓴다)
  - `DisplayNameResolver`의 core 내부 API 호출 제한 시간 300ms — 캐시 미스 때 `chatExecutor` 스레드가 오래 묶이지 않게(§5.3)
- **FDH-238 도배 방지**: 인터셉터가 아니라 §5.2 재전송 확인 Lua 호출 안에 도배 판정이 더해진다(ARCH-FDH-238 LD-1 · §5.1). 이 슬라이스는 그 호출을 검증 뒤 한 번만 부르는 한 곳으로 둔다.
- **전체 규모(동시 접속 평상시 2만·피크 10만)**: 남은 조건은 ARCH LD-14 🔴(태스크당 연결 상한 = PRD-FDH-253 SD-11 · ALB 대량 끊김 원인 — FDH-244 재현)이고, 압축의 연결당 메모리(ARCH §7)도 그 상한 산정에 들어간다. 모두 방 담당·FDH-244 몫이며 이 슬라이스는 방 단위 지연(케이스 38·39)만 확인한다.
- **인프라**: cowatch용 Redis(방 담당 구성 공유) · 채팅 테이블(§5.5) · cowatch ECS 서비스와 태스크 역할(아직 `yris-infra`에 없음 — 서비스가 생길 때 §5.5 권한을 붙인다).
- **로컬·테스트**: `compose.yaml`에 `amazon/dynamodb-local`·`redis`. `stub` 프로파일에서 `ChatLocalTableInitializer`가 테이블이 없으면 만든다(엔드포인트 `yris.chat.dynamodb.endpoint`). 통합 테스트는 Testcontainers로 같은 두 컨테이너를 띄운다.
- **역반영 필요(C 소유 계약 7절 — 계약 수정 PR에서)**: §3.4 슬러그 4종 추가 · 7-1절의 "발급 → publish → 저장"·`clientMessageId`·`sentAt`·`afterMessageId` 문장은 ARCH 머리말 "개정 대상 계약 절"대로.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `ChatTextNormalizer` + 단위 케이스 1~11  (→FR-3)
- [ ] 2. `MessageIds` 발급·시각 추출 + 케이스 12  (→FR-5, LD-8)
- [ ] ✅ 체크포인트: 단위 케이스 1~12 통과
- [ ] 3. `compose.yaml`·Testcontainers 설정·`ChatDynamoDbConfig`·`ChatLocalTableInitializer`  (→FR-1·2)
- [ ] 4. `ChatSendService` — 재전송 확인 키(§5.2) · 조건부 저장(§5.1) · 닉네임 조회 · 방송(§5.3)  (→FR-1, FR-5)
- [ ] 5. `ChatStompController` + 슬러그 4종 통지  (→FR-3)
- [ ] ✅ 체크포인트: 통합 케이스 13~28 통과(`stub`)
- [ ] 6. `ChatHistoryService` + `ChatMessageController`  (→FR-2)
- [ ] ✅ 체크포인트: 통합 케이스 29~37 통과
- [ ] 7. 실패 로그(§5.3)  (→FR-1)
- [ ] 8. `yris-infra` 채팅 테이블(§5.5) — `terraform plan` 확인. `modules/dynamodb` 머리 주석의 "채팅 기록 테이블은 KMS(SSE) 필수"를 기본 암호화로 고친다  (→NFR-2)
- [ ] 9. 방 담당 실제 구현 연동 후 부하 케이스 38·39  (→NFR-1)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 재전송이 첫 요청의 저장과 겹침(같은 messageId로 두 PutItem 동시 진행) → 하나는 성공, 하나는 조건 실패 + 같은 요청 → 둘 다 방송. 클라이언트가 messageId로 한 번만 보여준다(ARCH §5.5).
- 저장 성공 뒤 방송 전에 서버가 죽음 → 클라이언트 에코 대기 초과 → 같은 ID 재전송 → 조건 실패 + 같은 요청 → 방송으로 메워진다.
- 방송(`publish`) 실패·브리지 폐기 → 저장은 남고 실시간에서만 빠진다. 수용하고 재입장·재접속 때 최근 50개로 메운다(ARCH §7, 계약 5-1절).
- 닉네임 조회 실패·제한 시간 초과 → 닉네임 없이 방송. 최근 50개로 다시 받으면 그때 조회한 닉네임으로 보인다.
- 종료된 방에 남은 연결의 SEND → 처리 결과를 정의하지 않는다(PRD 비목표) — 방 담당이 종료 때 연결을 4000으로 닫는다.
- 같은 사용자가 두 방에서 같은 `x-request-id`를 씀 → 키에 `roomId`가 있어 서로 다른 메시지다.
