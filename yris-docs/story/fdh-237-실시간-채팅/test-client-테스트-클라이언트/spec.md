# Spec: 실시간 채팅과 최근 대화 제공 — 테스트 클라이언트 (test-client 슬라이스)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-237-test-client |
| 도메인 | FE (BE 레포 안 정적 웹 페이지) |
| 목적 | 익스텐션 없이 채팅 전송·수신·최근 50개·재접속을 메시지 형식 계약대로 재현하고 중복·누락을 세는 `stub` 전용 웹 페이지를 명세한다 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-237, ARCH-FDH-237 |
| 후행 | CodeGen |
| 상태 | Review |
| 최종 수정일 | 2026-09-28 |

> - 선행 ARCH-FDH-237 미승인(Review, 2026-09-28) — 변경 시 이 문서 연쇄 수정.
> - 태스크 키 미발급 — 발급 시 폴더 개명(`test-client-테스트-클라이언트` → `<태스크 키>-테스트-클라이언트`).
> - 표기: `계약 n절` = `context/cowatch/interface-contract.html`. `LD-n`·`ARCH §n` = ARCH-FDH-237, `FR-n`·`US-n`·`SC-n`·`SD-n` = PRD-FDH-237.

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**: `yris-cowatch-api`가 `stub` 프로파일(방·인증 없이 개발하도록 계약 9-1절이 두는 대체 구현을 켜는 실행 설정)로 뜰 때만 서빙되는 한 장짜리 페이지. 한 화면에 클라이언트 패널을 여러 개 띄워 서로 다른 사용자로 같은 방에 붙인다.
- **쓰는 사람**: 채팅 담당(서버 검증·SC-1 측정), 방·재생 담당(익스텐션 없이 채팅 계약 확인).
- **범위 밖**: 실제 인증·운영 서버 접속 · 화면 완성도(시안은 chat-ui) · 도배 방지·신고·차단·클린챗 표시 · 페이지 자체의 자동화 테스트(이 페이지가 검증 도구다 — 서버 로직은 SPEC-FDH-237-chat-api 통합 테스트가 맡는다).
- **도메인**: FE — 빌드 도구 없는 HTML + JavaScript, `yris-cowatch-api` 정적 리소스
- **연결**
  - PRD: FR-7(전송·수신·최근 50개·재접속을 형식 계약대로 해 보는 테스트 클라이언트) · US-8(대체 구현 위 3개 클라이언트로 통합 검증 시나리오 재현) · SC-1(그 시나리오의 중복 0·누락 0)
  - ARCH: LD-12(`stub` 프로파일 정적 페이지 · 토큰은 계약 9-1절 `POST /stub/tokens`) · §5.1~5.5(전송·실시간 배열·REST·거부·병합 규칙) · LD-10(구독 확인 뒤 조회)

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 서빙  (→FR-7, LD-12)
- WHILE `stub` 프로파일이 켜져 있으면, THE SYSTEM SHALL `/stub/chat-test/`에서 페이지를 서빙한다.
- IF `stub` 프로파일이 꺼져 있으면, THEN THE SYSTEM SHALL `/stub/chat-test/**`에 404를 낸다(Spring 기본 `static/` 위치에 두지 않는다).

### 요구사항: 패널 연결  (→FR-7, US-8)
- WHEN 패널에서 사용자(U1~U4)와 방(R1~R3)을 고르고 「연결」을 누르면, THE SYSTEM SHALL `POST /stub/tokens {user}` → `wss://{같은 호스트}/ws` CONNECT(`Authorization: Bearer …`, `heart-beat:10000,10000`, `x-client:test-client/0.1`) → `/user/queue/errors`·`/user/queue/room` 구독 → `/topic/rooms/{roomId}/room` 구독(방 알림) → 채팅 목적지를 `receipt` 헤더와 함께 구독 → RECEIPT(구독 등록을 마쳤다는 서버 확인 프레임) 수신 → 최근 50개 조회 → 병합 순으로 진행한다(ARCH §5.5 입장).
- IF RECEIPT가 5초 안에 오지 않으면, THEN THE SYSTEM SHALL 패널 로그에 "구독 확인 없음"을 남기고 조회를 진행한다(방 담당 미구현 시 확인용).
- WHEN 연결이 닫히면, THE SYSTEM SHALL 종료 코드를 패널 상태에 표시하고 자동 재접속하지 않는다(재접속은 「다시 연결」 버튼 — 시나리오를 사람이 통제하기 위해).

### 요구사항: 전송  (→FR-7, US-1)
- WHEN 「보내기」를 누르면, THE SYSTEM SHALL 새 `x-request-id`(영숫자 8자, `crypto.getRandomValues`)로 `/app/rooms/{roomId}/chat`에 `{"text": …}`를 SEND하고 그 메시지를 목록 맨 아래에 즉시 보여준다(SD-5 — 흐린 중간 상태 없음).
- WHEN 「같은 ID로 다시 보내기」를 누르면, THE SYSTEM SHALL 그 패널이 마지막으로 보낸 `x-request-id`·본문으로 다시 SEND한다(US-1-3 멱등 확인용).
- WHEN 「연속 전송」(개수 N·간격 ms)을 누르면, THE SYSTEM SHALL `#1`~`#N` 본문을 간격마다 보낸다(US-2-3 입장 경합 재현용).
- THE SYSTEM SHALL 본문을 페이지에서 정규화·판정하지 않는다 — 서버 거부(US-4)를 그대로 보기 위해.

### 요구사항: 수신·병합  (→FR-7, FR-2, US-2·3)
- WHEN 실시간 배열 프레임을 받으면, THE SYSTEM SHALL 원소마다 `i`(messageId)로 목록에 합친다. 같은 messageId는 한 번만 보이고 목록은 messageId 오름차순이다.
- WHEN 에코(`c` = 이 패널이 보낸 `x-request-id`) 또는 조회 응답의 `requestId`가 대기 메시지와 맞으면, THE SYSTEM SHALL 그 대기 메시지를 해당 messageId 행으로 바꾼다.
- WHEN 「다시 연결」 뒤 최근 50개를 받으면, THE SYSTEM SHALL 기존 목록과 겹치는 messageId가 하나라도 있으면 병합하고, 하나도 없으면 목록을 지우고 새 50개로 교체한다(US-3-2).
- WHEN `/user/queue/errors`로 ProblemDetail을 받으면, THE SYSTEM SHALL `requestId`가 맞는 대기 메시지를 목록에서 빼고 `type`·`detail`을 패널 로그에 남긴다.
- WHEN `/topic/rooms/{roomId}/room`의 `room.host-changed`·`room.ended`를 받으면, THE SYSTEM SHALL 목록에 알림 줄을 한 번 넣는다(US-6).
- THE SYSTEM SHALL 본문·닉네임을 텍스트 노드로만 그린다(`textContent` — US-4 저장 형태).

### 요구사항: 중복·누락 세기  (→SC-1)
- THE SYSTEM SHALL 패널마다 "받은 서로 다른 messageId 수"와 "중복 저장 수"(같은 작성자·같은 요청 ID(`u`·`c`, 조회 응답은 `requestId`)가 서로 다른 messageId로 온 경우 — 재전송이 두 건으로 저장된 것)를 보인다. 같은 messageId가 다시 온 재방송은 목록에 한 줄로 합쳐지므로 중복으로 세지 않는다.
- WHEN 「대조」를 누르면, THE SYSTEM SHALL 최근 50개를 새로 조회해 패널 목록의 마지막 50개와 messageId 집합을 비교하고 "누락(조회에만 있음)"·"초과(목록에만 있음)"를 나열한다.
- THE SYSTEM SHALL SC-1을 모든 패널의 중복 저장 수 0과 「대조」 누락 0으로 판정하게 한다.

## 3. 인터페이스 상세 (Interface Detail)

**(BE)** 서빙 설정:
- 파일: `src/main/resources/stub-static/chat-test/index.html` · `app.js` · `vendor/stomp.umd.min.js`(`@stomp/stompjs` 7.x, 버전 고정·라이선스 머리말 유지 — 외부 CDN 없이 레포에 포함).
- `common.config.ChatTestClientConfig`(`@Profile("stub")`, `WebMvcConfigurer`): `/stub/chat-test/**` → `classpath:/stub-static/chat-test/`.
- CORS·Origin: 같은 출처라 추가 설정 없음(계약 9-1절 `stub`은 Origin 전부 허용).

**(FE)** 화면 구성:
- 상단: 「패널 추가」 · 서버 주소(같은 출처, 표시만).
- 패널(가로로 나란히, 기본 3개): 사용자 선택(U1 민우 · U2 영표 · U3 의현 · U4 방문자) · 방 선택(R1 · R2 · R3) · 상태(연결 안 됨/연결 중/구독 확인 대기/연결됨/닫힘 코드) · 「연결」「끊기」「다시 연결」 · 목록 · 입력창 · 「보내기」「같은 ID로 다시 보내기」「연속 전송」 · 카운터 2종 · 「대조」 · 로그(오류·RECEIPT·종료 코드, 원시 프레임 토글).
- 목록 행: `시:분`(messageId 앞 48비트 밀리초 → 기기 시간대 24시간제, LD-8) · 닉네임(없으면 `userId` 앞 8자) · 본문 · 대기 중이면 「대기」 표시.
- 실시간 원소 해석: ARCH §5.2 키. 모르는 키는 무시.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

전부 **수동**(로컬 `stub` 실행 + 이 페이지). 서버 판정의 자동 검증은 SPEC-FDH-237-chat-api §4.

고정 데이터(계약 8-1절 대체 구현): U1 민우(R1 방장) · U2 영표 · U3 의현(R1에 연결 2개) · U4 방문자(R1에서 강퇴됨) / R1 공개·진행 중(U1·U2·U3 참가) · R2 비번방(U2만 참가) · R3 종료된 방.

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 프로파일 밖 서빙 금지 | `stub` 없이 기동 후 `/stub/chat-test/` | 404 | (→FR-7, LD-12) |
| 2 | 통합 검증 시나리오 | 패널 U1·U2가 R1 연결 → 서로 30개씩 전송 → 패널 U3가 R1 연결 | U3 목록 = 최근 50개 오름차순, 세 패널 중복 저장 0, U3 「대조」 누락·초과 0 | (→FR-7, US-8-1, SC-1) |
| 3 | 입장 경합 | U1 「연속 전송」 100개·50ms 진행 중 U3 연결 | 전송 종료 후 U3 「대조」 누락·초과 0, 중복 저장 0 | (→FR-2, US-2-3, SC-1) |
| 4 | 재전송 멱등 | U1 전송 후 「같은 ID로 다시 보내기」 2회 | 모든 패널에서 그 메시지 1행, 서로 다른 messageId 수 +1 | (→FR-1, US-1-3) |
| 5 | 여러 기기 | 패널 2개 모두 U3·R1, 한쪽에서 전송 | 두 패널 모두 같은 messageId 1행 | (→FR-1, US-1-2) |
| 6 | 재접속 병합 | U2 「끊기」 → U1 30개 전송 → U2 「다시 연결」 | U2 「대조」 누락 0, 중복 저장 0 | (→FR-2, US-3-1) |
| 7 | 재접속 교체 | U2 「끊기」 → U1 80개 전송 → U2 「다시 연결」 | U2 목록이 새 50개로 교체, 옛 행 없음 | (→FR-2, US-3-2) |
| 8 | 거부 사유 | 공백만 · 201자 전송 | 대기 행이 빠지고 로그에 `chat-empty` · `chat-too-long`, `requestId` 일치 | (→FR-3, US-4-1·2) |
| 9 | 본문은 글자 그대로 | `<b>굵게</b>` 전송 | 모든 패널에 꺾쇠 포함 글자 그대로 | (→FR-7, US-4-3) |
| 10 | 비참가자 | U1으로 R2 연결 | 채팅 구독 거부(오류 로그 `not-a-member`, 종료 4403), 조회 403 | (→FR-3, US-5-1, SC-2) |
| 11 | 강퇴 | U2가 R1 연결 중 `POST /stub/rooms/R1/kick {U2}` | U2 종료 4403, 이후 U1 메시지가 U2에 안 옴 | (→FR-3, US-5-2, SC-2) |
| 12 | 방장 변경·방 종료 알림 | `POST /stub/rooms/R1/host {U2}` → `/end` | 세 패널에 알림 줄 각 1회, 이어 종료 4000. 다시 연결 시 알림 줄이 조회 결과에 없음 | (→FR-4, US-6-1·2) |
| 13 | 시각 표시 | 아무 메시지 | 행 시각 = 서버 수신 시각의 기기 시간대 `HH:mm` | (→FR-7, LD-8) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- **패널 상태**: `연결 안 됨` → 「연결」 → `연결 중` → CONNECTED → `구독 확인 대기` → RECEIPT(또는 5초) → 조회 → `연결됨` / 어느 단계든 닫힘 → `닫힘(코드)`.
- **패널 데이터**: `messages: Map<messageId, 행>` + 정렬 배열 · `pending: Map<requestId, 행>` · `lastSent: {requestId, text}` · 카운터 2종.
- 영속 저장 없음 — 새로고침하면 사라진다(`localStorage` 안 씀).

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **SPEC-FDH-237-chat-api**: 전송·조회·슬러그. 이 페이지는 그 계약의 첫 소비자다.
- **방 담당 `stub`(계약 9-1절)**: `POST /stub/tokens` · `POST /stub/rooms/{id}/host|kick|end` · `POST /stub/reset`(전역 — 진행 중인 방마다 `RESET`으로 끝낸 뒤 처음 상태로) · 고정 데이터(계약 8-1절 U1~U4·R1~R3) · `LocalRoomEventBus` · 채팅 목적지 RECEIPT(LD-10 요청). 방 담당 구현 전엔 페이지가 연결되지 않는다.
- **`@stomp/stompjs`**: 레포 포함 벤더 파일. 브라우저 WebSocket 압축(permessage-deflate)은 브라우저가 자동 협상한다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `ChatTestClientConfig`·정적 파일 위치 + 케이스 1  (→FR-7)
- [ ] 2. 패널 연결 흐름(토큰 → CONNECT → 구독 → RECEIPT → 조회)  (→FR-7)
- [ ] 3. 전송 3종 · 수신 병합 · 교체 · 거부 처리 · 알림 줄  (→FR-7, FR-2)
- [ ] ✅ 체크포인트: 케이스 2·4·5·8·9 통과
- [ ] 4. 카운터 2종 · 「대조」  (→SC-1)
- [ ] ✅ 체크포인트: 케이스 3·6·7·10~13 통과

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 같은 messageId가 실시간과 조회에서 모두 옴 → 한 행. 카운터는 오르지 않는다.
- 에코가 끝내 안 옴 → 행은 「대기」로 남는다(자동 재전송 없음 — 익스텐션 정책은 chat-ui). 「같은 ID로 다시 보내기」로 확인한다.
- 조회 실패(503) → 로그에 남기고 목록은 실시간만으로 유지.
- 닉네임 없음(`n` 생략·`nickname` null) → `userId` 앞 8자.
- 브라우저 탭이 백그라운드로 가 하트비트가 밀려 서버가 연결을 닫음 → 상태에 닫힘 코드 표시, 사람이 「다시 연결」.
