# Spec: 같이보기 방 생성·입장·권한 — 방장 강퇴 (kick)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-252-kick |
| 도메인 | BE |
| 목적 | room-core 위에 방장의 참여자 강퇴 API, 강퇴 스크립트, 세션 회수 호출, 강퇴 기록·방송을 더하는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-252 (Approved) · ARCH-FDH-252 (Approved) · SPEC-FDH-252-room-core (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-09-29 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`US-n`·`NFR-n`·`SC-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「room-core §n」 = [SPEC-FDH-252-room-core](../fdh-222-공개방-기반-서버/spec.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html). §4 케이스 표의 `#`는 이 문서 로컬 번호다. 이 문서는 room-core가 정한 키·스크립트·예외·기록 경로·대체 구현 위에 더하는 것만 적는다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-api` 한 PR(room-core 머지 뒤)
  - 강퇴 API `POST /v1/rooms/{id}/kick`, 강퇴 스크립트, 응답 전 세션 회수 호출
  - `MemberKicked` 발행, 강퇴 기록(참여 행 `kicked_at`·`kicked_by`), 방 안 방송 `room.member-kicked`
  - 대체 조작 API `/stub/rooms/{id}/kick`과 `/stub/reset`의 강퇴 기록 정리
- 도메인: BE
- 연결: PRD [FR-4, FR-7, FR-8, FR-10(강퇴), FR-11, NFR-1, NFR-4, SC-1, US-6] / Architecture [§2, §3 Backend(`yris-cowatch-api`), §4.1, §4.2, §5.1, §5.2, §6 D-4·D-6·D-8·D-11·D-12, §7, §8, §11] / 장부 [SD-3, SD-9, SD-11]
- 이 슬라이스 밖: 구독 회수·강퇴 안내의 집행(FDH-253 — `SessionControl` 구현) · 강퇴 버튼·안내 화면(B 패널·C 채팅 메뉴·웹 3d) · 강퇴 해제(SD-3 — 없음)

## 2. 동작 명세 (Behavior Spec — EARS)

### 강퇴 (→FR-7, US-6-1·6-3, SD-3, ARCH §6 D-4·D-12)
- WHEN 방장이 참여자 강퇴를 요청하면, THE SYSTEM SHALL `room-kick` 스크립트로 대상을 참여자 set·입장 순서에서 빼고 강퇴 set에 넣은 뒤, `MemberKicked`를 발행하고, `SessionControl.revoke(roomId, 대상)`을 부른 다음 200(빈 바디)으로 응답한다. 대상의 접속 여부는 보지 않는다.
- IF 대상이 요청자 자신이면, THEN THE SYSTEM SHALL 방 상태·방장 여부와 무관하게 Redis를 읽지 않고 422 `cannot-kick-self`로 응답한다.
- IF 요청자가 대상과 다르고 현재 방장이 아니면, THEN THE SYSTEM SHALL 대상 상태와 무관하게 403 `not-host`로 응답한다(비방장이 강퇴 여부를 떠볼 수 없다).
- IF 대상이 참여자도 강퇴자도 아니면, THEN THE SYSTEM SHALL 403 `not-a-member`로 응답한다(대상 기준 — 계약 4-2).
- WHEN 대상이 이미 강퇴돼 있으면, THE SYSTEM SHALL 스크립트 변경·사건 발행 없이 `revoke`만 다시 부르고 200으로 응답한다.
- IF `revoke`가 예외를 던지면, THEN THE SYSTEM SHALL 5xx로 응답한다. 강퇴 표시와 이미 낸 사건은 그대로 두고, 같은 요청을 다시 보내면 회수만 다시 한다.
- WHEN 방 상태가 Redis에 없으면, THE SYSTEM SHALL room-core 끝난 방·복구 규칙을 따른다 — LIVE면 복구 후 한 번 더, 종료 24시간 안 409 `room-ended`, 그 밖 404 `room-not-found`, 방 ID 형식이 틀리면 RDS를 보지 않고 404.

### 강퇴 기록 (→FR-10, NFR-4, US-6-4, ARCH §6 D-6)
- WHEN `MemberKicked`를 받으면, THE SYSTEM SHALL room-core 기록 실행기에서 참여 행에 `kicked_at`·`kicked_by`를 §3.5대로 쓴다. 행이 없으면 `joined_at` = 강퇴 시각으로 넣고, 뒤늦은 입장 기록이 room-core 규칙(더 이른 입장 시각 유지)으로 바로잡는다.
- THE SYSTEM SHALL 첫 강퇴의 시각·실행자를 바꾸지 않는다(같은 기록이 두 번 반영돼도 무해).
- IF 쓰기가 실패하면, THEN THE SYSTEM SHALL room-core와 같이 0.2·1·3초 재시도 뒤 보류 목록에 `type: KICK`으로 넣고, 30초 반영 작업과 종료 드레인이 같은 규칙으로 처리한다.

### 방송 (→FR-7, 계약 3-3·5-1)
- WHEN `MemberKicked`를 받으면, THE SYSTEM SHALL 동기 리스너에서(요청 스레드, 회수 전) `RoomEventBus.publish(roomId, "room", "room.member-kicked", {userId})`를 부른다. 발행은 브로커 확인을 기다리지 않는다(계약 5-1). 리스너 예외는 room-core 규칙대로 격리한다(ERROR 로그, 다른 리스너와 회수는 계속).

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 요청 (계약 4-2)

`POST /v1/rooms/{id}/kick` — 본문 `KickRequest(UUID userId)`, `userId` 필수. 누락·UUID 아님·본문 파싱 실패는 400 `invalid-request`. 응답은 200 빈 바디. 인증은 room-core `@AuthenticatedUser`(401). 레이트리밋은 두지 않는다(방장 전용 쓰기, 상류 요구 없음).

### 3.2 검사 순서

인증(401) → 본문 형식(400) → 방 ID 형식(404, RDS 조회 없음) → 대상 = 요청자(422 `cannot-kick-self`, Redis 조회 없음) → `room-kick` 스크립트.

| 스크립트 반환 | 응답 |
|---|---|
| `MISSING` | room-core 끝난 방·복구 규칙(복구 후 한 번 더) |
| `NOT_HOST` | 403 `not-host` |
| `SELF` | 422 `cannot-kick-self`(방어용 — 앞 검사로 보통 도달하지 않는다) |
| `ALREADY_KICKED` | `revoke`만 다시 → 200 |
| `NOT_MEMBER` | 403 `not-a-member` |
| `KICKED` | `MemberKicked` 발행 → `revoke` → 200 |

사건 발행이 회수보다 먼저인 이유: 기록·방송이 세션 회수(브로커) 상태와 무관하게 남는다. 스크립트 성공 뒤 사건 발행 전에 프로세스가 죽으면 그 강퇴 기록은 남지 않는다 — 재요청은 사건을 다시 내지 않으므로 드문 유실로 수용한다(§8). 스크립트 호출이 예외(Redis 시간 초과 등)로 끝나 결과를 모를 때도 같은 부류다 — 5xx로 응답하고 WARN `room.kick`(`roomId`·`userId`·`targetId`·`result=unknown`)과 지표 `yris.room.kick{result=unknown}`을 남긴다. 실제로는 강퇴가 반영됐을 수 있고 재요청은 `ALREADY_KICKED`로 회수만 한다.

### 3.3 강퇴 스크립트 `room-kick` (ARCH §4.2·§6 D-4)

| 항목 | 값 |
|---|---|
| 키 | `cowatch:room:room:{roomId}:info`·`:members`·`:kicked`·`:join-order` |
| 인자 | 요청자 userId, 대상 userId |
| 판정 순서 | 방 상태 없음 `MISSING` → 요청자 ≠ `info.hostId` `NOT_HOST` → 대상 = `hostId` `SELF` → 강퇴 set에 있음 `ALREADY_KICKED` → 참여자 set에 없음 `NOT_MEMBER` → 그 밖 `KICKED` |
| `KICKED` 동작 | 참여자 set `SREM`, 입장 순서 `ZREM`, 강퇴 set `SADD`를 한 번에 |
| 건드리지 않는 것 | `hostVersion`·로비 요약·필터 집합·작품 집계(시청자 수는 253이 접속 기준으로 고친다) |

권한을 대상 상태보다 먼저 봐서 비방장이 누가 강퇴됐는지 떠볼 수 없게 한다. 입장 스크립트도 강퇴 set을 참여자 set보다 먼저 보므로 두 스크립트가 어떤 순서로 돌아도 참여자·강퇴 set 동시 소속은 없다(room-core 케이스 34). 복구도 입장 순서에 강퇴된 행을 넣지 않는다(room-core 복구 스크립트) — 입장 순서는 253의 위임 후보 순서다.

### 3.4 오류 응답 (계약 3-4 가산)

| type | HTTP | 언제 |
|---|---|---|
| `cannot-kick-self` | 422 | 요청자가 자기 자신을 강퇴 대상으로 보냄 |

ProblemDetail `title`·`detail`은 한국어 고정 문구이고 사용자 ID를 싣지 않는다. 나머지(`not-host`·`not-a-member`·`room-not-found`·`room-ended`·`invalid-request`)는 room-core 카탈로그를 쓴다.

### 3.5 강퇴 기록 SQL (ARCH §4.1)

`INSERT INTO room_participation (room_id, user_uid, joined_at, kicked_at, kicked_by) SELECT id, :target, :at, :at, :kickedBy FROM room WHERE room_uid = :roomUid ON CONFLICT (room_id, user_uid) DO UPDATE SET kicked_at = COALESCE(room_participation.kicked_at, EXCLUDED.kicked_at), kicked_by = COALESCE(room_participation.kicked_by, EXCLUDED.kicked_by)` — `JdbcClient`로 실행한다(room-core 선례). 충돌하면 늘 한 행이 갱신되고 첫 강퇴의 시각·실행자는 그대로 남으므로(두 칸은 제약상 함께 채워진다), 영향 행 0은 방 행이 없다는 뜻이다 — 그때만 ERROR 로그 후 버린다. `:at`은 사건의 `at`(서비스가 주입 `Clock`으로 찍은 강퇴 시각)이다. 보류 목록 항목은 `{type: "KICK", roomId, userId, kickedBy, at}`이다. 이 SQL은 room-core §3.9의 `KICK` 작성기로 등록한다.

### 3.6 세션 회수 포트 (room-core §3.5)

`SessionControl.revoke(String roomId, UUID userId)` — room-core가 정의했고 253 전에는 무동작 기본 빈이다. 이 슬라이스가 253에 넘기는 조건(ARCH-253 입력): 멱등이다(재요청마다 다시 불린다), 발행 실패는 예외로 알린다(삼키면 원격 서버의 강퇴자 구독이 감사 주기까지 남는데 응답은 200이라 방장이 다시 누를 계기가 없다), 강퇴 응답 p95 300ms 안에 끝난다(ARCH §2). 요청을 받은 서버의 그 방 구독은 회수가 곧바로 거두고(연결은 유지), 원격 서버 몫은 253이 제어 발행 확인과 로컬 세션 감사(주기·AMQP 재연결 직후)로 막는다 — 확인은 브로커 수락까지라 재연결 중인 서버가 놓친 명령은 감사가 거둔다(ARCH-253 D-9·D-15).

### 3.7 배치

| 위치 | 내용 |
|---|---|
| `room.controller.external.RoomController` | `kick` 엔드포인트 |
| `room.dto` | `KickRequest` |
| `room.service.KickService` | §3.2 흐름, `revoke` 호출 |
| `room.service.RoomRecordListener` | `MemberKicked` 기록(room-core 기록 실행기·재시도·보류 목록 재사용) |
| `room.service.RoomBroadcastListener` | `MemberKicked` → `room.member-kicked` 방송(동기 `@EventListener`) |
| `room.repository.RoomRedisRepository` | `room-kick` 스크립트 |

### 3.8 관측

- 요청마다 최종 판정이 나는 때 한 줄 `room.kick` — `roomId`·`userId`(요청자)·`targetId`·`result` — 과 지표 `yris.room.kick{result}`를 남긴다. 스크립트 전 판정(`self`, 형식 틀린 ID의 `not_found`), `MISSING` 뒤 RDS 판정(`ended`·`not_found`), 스크립트 판정(나머지)이 모두 해당하고, 복구 뒤 재실행은 최종 결과 한 줄만이다. `KICKED`·`ALREADY_KICKED`는 사건·회수 전에 남긴다. INFO(결과를 모를 때만 WARN), 토큰 값은 싣지 않는다.
- `revoke` 예외는 `KickService`가 잡아 ERROR `room.kick.revoke-failed`(`roomId`·`userId`·`targetId`·예외 종류)와 `yris.room.kick.revoke.failed` +1을 남긴 뒤 다시 던지고, 공통 처리기가 500으로 낸다. 지표에는 사용자 ID가 없으니 아직 회수되지 않은 대상은 이 ERROR 로그로 찾는다.
- 지표 `yris.room.kick`의 태그 `result`: `kicked`·`already_kicked`·`not_host`·`not_member`·`self`·`ended`·`not_found`·`unknown`. 기록 실패는 room-core `yris.room.record.failed`를 같이 쓴다. 사용자 ID는 태그에 싣지 않는다.

### 3.9 대체 구현 (계약 9-1)

`POST /stub/rooms/{id}/kick {userId}` — room-core의 `stub` 조작 컨트롤러(`@Profile("stub")`, `room` 패키지 안)에 메서드로 더한다. 현재 방장은 `RoomAccess.find(roomId)`의 `host.userId`로 읽어 복구 규칙을 탄다 — 기동·reset 직후 Redis가 비어도 복구 뒤 진행하고, 끝난 방은 409 `room-ended`, 없는 방은 404로 실제 API와 같다. 그 방장을 요청자로 `KickService`를 부른다. 대상이 방장이면 422.

`/stub/reset`(room-core)에 가산: 기록 실행기가 빌 때까지 최대 5초 기다리고(넘으면 WARN을 남기고 진행), 보류 목록에서 예시 방(R1~R3) 항목을 지운 뒤 초기화한다. reset이 도는 동안 30초 보류 반영 작업은 건너뛴다(같은 잠금). 늦게 도착한 강퇴 기록이 다시 넣은 참여 행에 강퇴를 찍지 않게 하려는 것이다. 고정 데이터의 R1 U4 강퇴는 room-core 기동 SQL 그대로 되살아난다.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 강퇴 | 방장 U1이 R1의 U2 강퇴 | 200 빈 바디. U2가 참여자 set·입장 순서에서 빠지고 강퇴 set에 들어감, `hostVersion` 불변, `MemberKicked(U2, kickedBy=U1)` 1회, `revoke(R1, U2)` 1회, 참여 행 `kicked_at` = 사건 `at`(고정 `Clock`)·`kicked_by=U1`, `room.member-kicked {userId:U2}` 1회 | FR-7, FR-10, US-6-1 |
| 2 | 순서 | 케이스 1에서 호출 순서 기록 | 스크립트 → `MemberKicked` → `revoke` → 응답 | ARCH §5.2 |
| 3 | 강퇴자 재입장 | 케이스 1 뒤 U2가 R1 입장 | 403 `kicked` | FR-7, US-6-2, SD-3 |
| 4 | 이미 강퇴됨 | U1이 U4(기존 강퇴) 강퇴 | 200, 스크립트 `ALREADY_KICKED`, `revoke(R1, U4)` 1회, `MemberKicked` 0회, 참여 행 `kicked_at`·`kicked_by` 불변 | FR-7, ARCH §5.1 |
| 5 | 비방장 | 요청자 {U2 참여자, U4 강퇴자, U5 비참여자} × 대상 {U3 참여자, U4 강퇴자, U5 비참여자}(자기 지정 제외) | 전부 403 `not-host`, 본문 같음, Redis 변화 없음, `revoke`·`MemberKicked` 0회 | FR-7, US-6-3 |
| 6 | 자기 자신 | 방장 U1이 U1 / 비방장 U2가 U2 / 끝난 R3·없는 방에서 자기 지정 | 모두 422 `cannot-kick-self`, Redis·RDS 조회 0회, `revoke`·`MemberKicked` 0회 | FR-7, US-6-3 |
| 7 | 비참여 대상 | U1이 한 번도 입장하지 않은 U5 강퇴 | 403 `not-a-member`, 강퇴 set 변화 없음, `revoke`·`MemberKicked` 0회 | FR-7, 계약 4-2 |
| 8 | 오프라인 대상 | 접속이 없는 참여자 U3 | 200, `revoke` 1회(대체 무동작) | FR-7, SD-3 |
| 9 | 끝난 방·없는 방 | R3(종료 1시간 뒤) / 종료 25시간 뒤 / 형식 맞는 없는 ID / 형식 틀린 ID | 409 `room-ended` / 404 / 404 / 404(RDS 조회 없음) — 모두 `revoke`·`MemberKicked` 0회 | FR-7, ARCH §6 D-11 |
| 10 | 요청 형식 | 비인증 / `userId` 누락 / UUID 아님 / 잘못된 JSON | 401 / 400 / 400 / 400 `invalid-request` — 모두 `revoke`·`MemberKicked` 0회 | FR-11 |
| 11 | 복구 뒤 강퇴 | Redis 비운 뒤 U1이 U3 강퇴 | 복구 후 200, 복구된 강퇴 set에 U4 유지 + U3, 입장 순서에 U3·U4 없음 | FR-7, ARCH §6 D-8 |
| 12 | 강퇴 뒤 복구 | 케이스 1의 기록 반영 뒤 Redis 비움, U2 입장 | 복구된 강퇴 set에 U2, 입장 순서에 U2·U4 없음, 403 `kicked` | FR-7, ARCH §6 D-8 |
| 13 | 회수 실패 | `revoke` 예외 주입 | 500, 강퇴 set에 U2, `MemberKicked` 1회·기록 남음, `room.kick` `result=kicked` 1줄, ERROR `room.kick.revoke-failed` 1줄, `yris.room.kick.revoke.failed` +1 / 이어 같은 요청 → 200, `revoke` 다시 1회, `MemberKicked` 추가 0회 / 재회수도 실패 → 500, 사건 0회 | FR-7, ARCH §6 D-12 |
| 14 | 강퇴·입장 동시 | 이미 참여자인 U3의 재입장과 U3 강퇴를 동시에 | 강퇴 200, 입장은 200 `EXISTING` 또는 403 `kicked`, 최종 강퇴 set에 U3·참여자 set과 입장 순서에 없음, `RoomJoined` 0회, 참여 행 `kicked_at`·`kicked_by=U1` 채워짐 | NFR-1, ARCH §6 D-4 |
| 15 | 위임과 겹친 옛 방장 | 방장 교체 스크립트 뒤 옛 방장 U1이 강퇴 | 403 `not-host` | NFR-1, ARCH §6 D-4 |
| 16 | 강퇴·종료 경합 | 강퇴 스크립트 뒤 `MemberKicked` 전에 `end` 주입 / `end` 뒤 강퇴 | 200, 방 키 없음(강퇴 set이 되살아나지 않음), 참여 행 `kicked_at` 채워짐, `revoke` 1회 / 409 `room-ended`, `revoke` 0회 | NFR-1 |
| 17 | 강퇴된 대상에 방장 교체 | 강퇴된 U2로 `changeHost` | `not-a-member`(room-core 교체 스크립트 `NOT_MEMBER`) | FR-8 |
| 18 | 기록 먼저 도착 | 입장 기록이 RDS에 없는 상태에서 강퇴 기록 반영, 이어 더 이른 입장 기록 반영 | 행 생성(`joined_at` = 강퇴 시각) → 입장 기록 뒤 `joined_at` = 입장 시각, `kicked_at`·`kicked_by` 불변 | FR-10, ARCH §6 D-6 |
| 19 | 기록 재시도·보류 | 강퇴 기록 쓰기 첫 2회 실패 / 재시도 소진 | 세 번째에 반영 / 보류 목록에 `{type: KICK, roomId, userId, kickedBy, at}` 1건(`at` = 사건 시각), 30초 작업 뒤 행 반영·목록 0. 실행기 거절·종료 드레인 때도 같은 항목으로 보류, 유실 0 | FR-10, NFR-4 |
| 20 | 기록 중복 반영 | 같은 강퇴 기록을 두 번 반영 / 다른 시각의 두 번째 강퇴 기록 | `kicked_at`·`kicked_by`는 첫 값, ERROR 로그 0건 | FR-10 |
| 21 | 방송 리스너 예외 | `room.member-kicked` 발행이 예외 | 강퇴 200, 기록은 반영, `revoke(R1, U2)` 1회, ERROR 로그 | FR-10, 계약 3-3 |
| 22 | 강퇴 뒤 조회 | U2의 `GET /v1/participations` / U2의 R1 단건 | R1 없음 / 비참여자 스냅샷(`me`·`subscribe` null) | FR-7, SD-11 |
| 23 | 강퇴 뒤 권한 | R1에서 U2의 `isMember` / `requireMember` | false / `kicked` | FR-8, 계약 3-1 |
| 24 | 로비 불변 | 케이스 1 전후의 로비 요약·필터 집합·작품 집계 | 변화 없음 | FR-4 |
| 25 | 비번방 강퇴 | U3가 R2에 「482913」으로 입장한 뒤 방장 U2가 U3 강퇴, 이어 U3가 맞는 코드로 입장 | 200 / 403 `kicked`(시도 횟수 불변 — FDH-224 강퇴 선판정) | FR-7, US-6-2 |
| 26 | 대체 프로파일 | `stub`: 기동 직후(Redis 빈 상태) `/stub/rooms/R1/kick {U2}` / `{U1}` / 강퇴 기록 쓰기에 1초 지연을 주입하고 강퇴 직후 `/stub/reset` 뒤 R1 복구 / 기본 프로파일에서 `/stub/rooms/R1/kick` | 복구 뒤 방장 U1이 요청자로 200 / 422 / U2는 참여자·U4 강퇴 유지(늦은 강퇴 기록이 다시 찍히지 않음) / 404, `KickService` 0회 | 계약 9-1 |
| 27 | 로그·지표 | 케이스 1·4·5·6·7·9 | `room.kick` 한 줄(`roomId`·`userId`·`targetId`·`result`), 지표 `result` 태그만, 토큰 값 없음 | SC-1, NFR-4 |
| 28 | 신고 근거 | 케이스 1 뒤 SQL | `room_participation`에서 방·대상·`kicked_by`·`kicked_at` 조회 가능 | FR-10, NFR-4, US-6-4 |
| 29 | 없는 방의 강퇴 기록 | 없는 `room_uid`의 `MemberKicked` 반영 | ERROR 로그 후 버림, 보류 목록 0 | FR-10 |
| 30 | 방장 교체 중 강퇴 | `changeHost(R1, U2)`의 RDS 커밋 뒤 교체 스크립트 전에 U1이 U2 강퇴 주입 | 강퇴 200, 교체는 `not-a-member`, Redis 방장·버전 U1·0 유지, `HostChanged` 0회, 참여 행 `kicked_by=U1` | NFR-1, ARCH §6 D-12 |
| 31 | Redis 장애 | 강퇴 스크립트 실패 주입 | 5xx, `revoke`·`MemberKicked` 0회 | FR-7, ARCH §6 D-4 |
| 32 | 스크립트 응답 유실 | 스크립트 반영 뒤 응답 시간 초과 주입 | 5xx, WARN `result=unknown`, `MemberKicked`·`revoke` 0회 / 이어 같은 요청 → 200 `ALREADY_KICKED`, `revoke` 1회, `MemberKicked` 0회 | FR-7 |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 마이그레이션 없음 — room-core `V1`의 `kicked_at`·`kicked_by`와 `ck_room_participation_kick`(둘 다 NULL이거나 둘 다 NOT NULL)을 쓴다.
- 상태 전이: 참여자 → 강퇴(방 수명 동안 최종). 해제 전이는 없다(SD-3).
- 트랜잭션: 강퇴 API는 RDS를 쓰지 않는다(Redis 스크립트 한 번 + 사건). 기록은 room-core 기록 실행기의 한 행 upsert다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- FDH-222(선행): 예외 카탈로그·`RoomRedisRepository`·강퇴 set 키·입장·복구·교체 스크립트·`RoomRecordListener`·기록 실행기·보류 목록(`type`)과 기록 작성기 등록(room-core §3.9)·`SessionControl`·`RoomEventBus`와 무동작 기본 빈·대체 프로파일. room-core 머지 뒤 CodeGen한다.
- FDH-224: 강퇴자는 비번방에서 코드와 무관하게 선판정으로 403 `kicked`(시도 횟수·대조 없음). 케이스 25는 R2가 필요해 FDH-224 머지 뒤에 돌린다(224가 나중에 머지되면 그 PR이 이 케이스를 더한다).
- FDH-227: 강퇴는 로비 데이터를 바꾸지 않는다. 대조 작업의 복구는 RDS `kicked_at`에서 강퇴 set을 되살린다.
- FDH-261: 웹은 강퇴를 부르지 않는다. 입장 403 `kicked`에 「강퇴된 방」(Figma 3d)을 그린다.
- FDH-253: `SessionControl`을 제어 큐로 구현(§3.6 조건), `RoomEventBus`로 `room.member-kicked`를 방 목적지에 보냄, 강퇴 안내(`you-were-kicked`)와 그 방 구독 거두기 집행, 강퇴자 재구독은 `requireMember` → `kicked`. `MemberKicked`를 회수 계기로 쓰지 않는다. PRD-253 FR-9 「강퇴 사건을 받아」는 이 회수 포트 호출로 읽는다(ARCH §11).
- B(패널)·C(채팅 메뉴): 같은 강퇴 API를 부르고 5xx에는 「다시 시도」를 보인다(재요청은 반영 여부에 따라 강퇴 전체나 회수만 다시 하고, 어느 쪽이든 200). B는 `room.member-kicked`를 받아 목록을 고치되 중복 수신에도 무해해야 하고, 강퇴된 본인은 자기 userId가 담긴 이 방송을 연결 종료 안내보다 먼저 받을 수 있다. C는 이 방송을 소비하지 않는다(계약 7-1).

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `room-kick` 스크립트와 `RoomRedisRepository` 가산  (→FR-7, NFR-1)
- [ ] ✅ 체크포인트: 스크립트 단위 테스트(반환값 6종, 동시 소속 없음), 케이스 14
- [ ] 2. `KickRequest`·`RoomController.kick`·`KickService`(§3.2), `cannot-kick-self`  (→FR-7)
- [ ] 3. `RoomRecordListener`의 `MemberKicked` 기록과 보류 목록 `KICK` 반영  (→FR-10)
- [ ] 4. `RoomBroadcastListener`  (→FR-7)
- [ ] 5. 대체 조작 API `/stub/rooms/{id}/kick`과 `/stub/reset` 가산(§3.9), 관측(§3.8)  (→계약 9-1)
- [ ] ✅ 체크포인트: 케이스 1~32 전부(케이스 25는 FDH-224 머지 뒤 — §6), room-core 케이스 회귀
- [x] 6. (yris-docs) 계약 HTML — 3-4 `cannot-kick-self`(422) 가산 · 0절 강퇴 시퀀스 그림 ③을 「Lua → `MemberKicked`(기록 비동기 제출·방송) → 세션 회수 → 200, 회수 실패 5xx·강퇴 유지」로 · 4-2 강퇴 행 「대상이 요청자 자신이면 방 상태·방장 여부와 무관하게 422 `cannot-kick-self`」·오류에 `cannot-kick-self`·`invalid-request`, 「세션 회수가 실패하면 5xx — 강퇴 표시는 남고 같은 요청을 다시 보내면 200과 함께 회수만 다시 한다」 · 3-3 `MemberKicked` 주석 「처음 강퇴될 때 한 번 발행, 이미 강퇴된 대상의 재요청은 발행하지 않는다」  (→FR-7)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 스크립트 성공 뒤 `MemberKicked` 발행 전 프로세스 사망, 또는 스크립트 응답 유실(시간 초과) → Redis에는 강퇴, 기록·방송은 없고 회수도 불리지 않는다. 강퇴자 연결은 재요청(5xx에 「다시 시도」)의 회수나 253 로컬 세션 감사(주기)가 닫는다. 재요청은 `ALREADY_KICKED`라 사건을 다시 내지 않는다 — 드문 유실로 수용(ARCH §7 「Redis가 비는 순간의 기록 창」과 같은 부류). 이어서 Redis까지 비면 강퇴가 풀린다.
- Redis가 통째로 비는 순간 강퇴 기록이 아직 RDS에 없으면(재시도·보류 목록 대기) 복구된 방에서 강퇴가 풀려 재입장할 수 있다 — 수용, SC-1에서 따로 센다(ARCH §7·§8).
- 방장 교체 중 대상이 강퇴됨 → 교체 스크립트가 `NOT_MEMBER`로 253에 오류(room-core §8).
- 회수 실패 5xx 뒤 방장이 다시 누르지 않아도 강퇴는 Redis에 남는다 — 요청을 받은 서버의 그 방 구독은 회수가 먼저 거두고, 원격 서버 몫은 제어 발행 확인 + 253 로컬 세션 감사(주기·재연결 직후)로 막으며 최악 지연은 감사 주기다(§3.6). 패널(B)·채팅 메뉴(C)는 5xx에 「다시 시도」를 보인다.
- Redis 장애 → 강퇴는 5xx(ARCH §6 D-4).
