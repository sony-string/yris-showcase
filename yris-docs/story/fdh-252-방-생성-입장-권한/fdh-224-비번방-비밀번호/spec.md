# Spec: 같이보기 방 생성·입장·권한 — 비번방 비밀번호 (private-room)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-252-private-room |
| 도메인 | BE |
| 목적 | room-core 위에 비번방 생성·입장 코드 검사·시도 횟수 제한·비참여자 단건 가림을 더하는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-252 (Approved) · ARCH-FDH-252 (Approved) · SPEC-FDH-252-room-core (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-07 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`US-n`·`NFR-n`·`SC-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「room-core §n」 = [SPEC-FDH-252-room-core](../fdh-222-공개방-기반-서버/spec.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html). §4 케이스 표의 `#`는 이 문서 로컬 번호다. 이 문서는 room-core가 정한 키·스크립트·예외·패키지·설정 위에 더하는 것만 적는다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-api` 한 PR(room-core 머지 뒤)
  - 비번방 생성 — 입장 코드 형식 검사, BCrypt 해시를 RDS·Redis에 저장, room-core의 「`PRIVATE`면 400」 분기 제거
  - 비번방 입장 — 강퇴 선판정, 코드 대조, 사용자 기준(모든 비번방 합산) 시도 횟수 제한, 코드 없는 멱등 재입장
  - 단건 조회에서 비번방 비참여자에게 방 안 정보 가림
  - 코드 로그 차단, 대체 구현 R2
- 도메인: BE
- 연결: PRD [FR-1(비번방), FR-2(코드 검사), FR-3, FR-8, NFR-1, NFR-2, SC-1, US-1-5, US-2-2, US-3, US-6-2] / Architecture [§3 Backend(`yris-cowatch-api`), §4.1, §4.2, §5.1, §6 D-3·D-4·D-5·D-8·D-11, §7, §8, §9, §11] / 장부 [SD-2, SD-3, SD-11, SD-12, SD-13]
- 이 슬라이스 밖: 공개방·기반(FDH-222) · 로비(FDH-227) · 강퇴 실행(FDH-228) · 비밀번호 입력 화면·모달(FDH-261) · 초대 링크(SD-2 비목표) · 비밀번호 변경(PRD 범위 밖 — 해시는 방 수명 동안 바뀌지 않는다)

## 2. 동작 명세 (Behavior Spec — EARS)

### 비번방 생성 (→FR-1, FR-3, NFR-2, US-1-5, ARCH §6 D-3)
- WHEN 인증된 사용자가 비번방 생성을 요청하면, THE SYSTEM SHALL §3.2 순서로 검사하고, 코드를 BCrypt로 해시해 RDS `join_code_hash`와 Redis 방 상태 `joinCodeHash`에 쓴 뒤 스냅샷을 200으로 응답한다.
- IF `visibility`가 `PRIVATE`인데 `joinCode`가 없거나 §3.1 형식에 맞지 않으면, THEN THE SYSTEM SHALL 400 `invalid-request`로 응답하고 아무것도 쓰지 않는다.
- THE SYSTEM SHALL 코드와 해시를 응답·로비 요약·`RoomAccess`·로그 어디에도 싣지 않는다.

### 비번방 입장 (→FR-2, FR-3, US-2-2, US-3-3·3-4, US-6-2, ARCH §6 D-3·D-4)
- WHEN 인증된 사용자가 열린 비번방에 입장을 요청하면, THE SYSTEM SHALL §3.3 순서로 판정한다. 없는 방·끝난 방은 room-core 규칙이 먼저다.
- IF 요청자가 그 방의 강퇴 set에 있으면, THEN THE SYSTEM SHALL 코드와 무관하게 403 `kicked`로 응답하고 시도 횟수를 올리지 않으며 대조하지 않는다.
- WHEN 요청에 코드가 없으면(필드 없음·null — 빈 문자열은 형식 위반), THE SYSTEM SHALL 시도 횟수를 건드리지 않고 입장 스크립트를 「새 참여 불허」로 돌려, 참여자면 200(멱등, `RoomJoined` 없음)·비참여자면 403 `join-condition-failed`로 응답한다.
- IF 코드가 §3.1 형식에 맞지 않으면, THEN THE SYSTEM SHALL 400 `invalid-request`로 응답하고 시도 횟수를 올리지 않는다.
- IF 같은 사용자가 [비공개] 창 안에 비번방 코드를 틀린 횟수(방 합산)가 [비공개]에 닿아 있으면, THEN THE SYSTEM SHALL 대조 없이 429 `join-attempts-exceeded`와 `retryAfterMs`·`Retry-After`로 응답한다.
- IF 코드가 틀리면, THEN THE SYSTEM SHALL 403 `join-condition-failed`로 응답하고 올린 시도 횟수를 유지한다. 요청자가 이미 참여자여도 참여는 그대로 둔다(웹 재입장 — US-2-2).
- WHEN 코드가 맞으면, THE SYSTEM SHALL 올린 시도 횟수를 되돌린 뒤 입장 스크립트를 「새 참여 허용」으로 돌린다. 뒤이은 스크립트가 거절(`KICKED`·끝남)해도 되돌림은 유지한다.
- IF 시도 횟수 예약 스크립트가 실패하면(Redis 장애), THEN THE SYSTEM SHALL 대조하지 않고 5xx로 응답한다.
- IF 코드가 맞은 뒤 되돌림 스크립트가 실패하면, THEN THE SYSTEM SHALL 입장 스크립트를 돌리지 않고 5xx로 응답한다. 올린 시도 횟수는 그대로 남는다.
- WHEN 공개방 입장에 코드가 실려 오면, THE SYSTEM SHALL room-core대로 무시한다(형식이 틀려도 무시).

### 단건 조회 가림 (→FR-8, SD-13, US-3-5)
- WHEN 비번방 비참여자(강퇴자 포함)가 단건을 요청하면, THE SYSTEM SHALL 열린 방·끝난 방(24시간 안) 모두 §3.6의 방 안 정보를 null로 두고 나머지는 room-core §3.3대로 채워 200으로 응답한다. 끝난 비번방은 참여 여부와 무관하게 누구에게나 이렇게 가린다.
- WHEN 열린 비번방의 참여자가 단건이나 내 참여 방 목록을 요청하면, THE SYSTEM SHALL 전체 스냅샷을 응답한다.

### 코드 로그 차단 (→FR-3, NFR-2)
- THE SYSTEM SHALL 생성·입장 요청 DTO의 문자열 표현에서 `joinCode`를 가리고, 코드 형식 위반은 거부 값 없이 필드 이름만 로그·응답에 싣는다.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 입장 코드 형식 (SD-2)

`^[A-Za-z0-9]{4,20}$` — ASCII 영문 대소문자·숫자 4~20자. 대소문자를 구분하고, 앞뒤 공백을 정리하지 않는다(방제의 `strip()`과 다르다 — 코드는 글자 하나가 값이다). 전각 숫자·한글·공백·기호는 거부한다. 검사는 서비스가 한다 — 공개방 입장은 코드를 무시해야 해서 DTO 어노테이션으로 걸 수 없다. 생성에서 `PRIVATE` + 코드 누락·null·빈 문자열은 400, `PUBLIC` + 코드는 room-core 케이스 14대로 400이다. 입장에서는 필드 없음·null만 「코드 없음」이고 빈 문자열은 형식 위반(400)이다 — 빈 제출로 웹 재입장의 비밀번호 재확인(SD-2)을 건너뛰지 못하게 한다. 웹(FDH-261)은 같은 정규식을 쓴다.

### 3.2 비번방 생성 순서

인증(401) → 형식(400, 코드 포함) → 금칙어(422) → 작품 지원(422) → 회차 범위(422) → 생성 잠금(409) → 방장 방 수(409) → **코드 해시 계산** → RDS(`join_code_hash` 포함, 사람 잠금 → 방장 방 수 다시 → 방 행 + 생성자 참여 행 한 트랜잭션 — room-core §3.2) → Redis 생성 스크립트(`joinCodeHash` 인자). 해시는 잠금 안, 방장 방 수 검사 뒤에 계산한다 — 잠금·상한 409로 끝나는 요청(방을 이미 가진 계정의 반복 생성 포함)이 BCrypt를 치르지 않게 한다. 코스트 10 해시는 수십 ms라 10초 잠금 안에서 충분하다(ARCH §6 D-5가 잠금 밖으로 뺀 것은 외부 호출뿐이다). room-core 케이스 15(「`PRIVATE`면 400」)와 그 분기는 이 PR이 걷어낸다.

BCrypt는 `org.springframework.security:spring-security-crypto`(버전은 Spring Boot BOM, 스타터 금지 — admin-api 선례)만 쓰고, 코스트는 10 고정 상수다. 라이브러리 타입은 `common.security.JoinCodeHasher`(`hash`·`matches` 두 메서드) 한 클래스에 가둔다. 코드는 20자 ASCII 이하라 BCrypt 72바이트 한계와 무관하다.

### 3.3 비번방 입장 판정 순서

1. 방 상태 읽기 — 한 번의 파이프라인으로 `info`의 `status`·`visibility`·`joinCodeHash`와 강퇴 set 소속(`SISMEMBER`). 방 상태가 없으면 room-core 끝난 방·복구 규칙(LIVE면 복구 뒤 이 파이프라인 — `info` 필드와 강퇴 set 소속 — 을 다시 돌린다, 아니면 409 `room-ended`·404)
2. `PUBLIC`이면 room-core 입장(코드 무시, 입장 스크립트에 허용 1)
3. 강퇴 set 소속이면 403 `kicked`
4. 코드 없음 → `room-join`(새 참여 불허): `EXISTING` 200 · `CODE_REQUIRED` 403 `join-condition-failed` · `KICKED` 403 `kicked` · `MISSING` 복구 후 한 번 더
5. 형식 위반 → 400 `invalid-request`
6. `join-attempt-reserve` → 초과면 429 `join-attempts-exceeded`
7. `JoinCodeHasher.matches` → 틀리면 403 `join-condition-failed`
8. 맞으면 `join-attempt-release` → `room-join`(새 참여 허용): `NEW` 200 + `RoomJoined` 1회 · `EXISTING` 200 · `KICKED` 403 · `MISSING` 복구 후 한 번 더(끝났으면 409 `room-ended`)

되돌림은 대조 결과가 참일 때만 한다. 예약 뒤 대조 중 예외가 나면 되돌리지 않고(틀린 횟수로 남는다) 5xx, 되돌림 스크립트가 실패해도 5xx다(Redis 장애 — ARCH §6 D-4).

1의 읽기는 전용 record `JoinGate`(`status`·`visibility`·`joinCodeHash`·`kicked`)로 돌려주고, `toString`에서 해시를 `***`로 가린다. 이 record는 대조 외 용도로 넘기지 않는다. 스냅샷 조립은 방 상태를 필드 이름으로 읽고(`HMGET`) `joinCodeHash`를 읽지 않는다 — room-core 조립 코드가 통째 읽기(`HGETALL`)면 이 PR이 필드 지정으로 바꾼다. 3의 선판정은 응답으로 코드 정답 여부가 새지 않게 하고 강퇴자에게 대조 비용을 쓰지 않게 한다. 4·8의 스크립트 안 강퇴 검사는 1 뒤에 강퇴되는 경합을 잡는다(ARCH §6 D-4).

### 3.4 Redis 키와 스크립트 가산 (ARCH §4.2)

| 키 | 타입 | 값 |
|---|---|---|
| `cowatch:room:room:{roomId}:info` | hash | room-core 필드 + `joinCodeHash`(`PRIVATE` 방만) |
| `cowatch:room:join-attempts:{userId}` | string | [비공개] 창 안에 모든 비번방에서 틀린 횟수(SD-2). TTL [비공개]초, 첫 증가 때만 건다(고정 창) |

시도 횟수 키는 방이 아니라 사용자에 달려 방 종료와 무관하게 TTL로 사라진다.

| 스크립트 | 가산·신설 동작 | 반환 |
|---|---|---|
| `room-create` · `room-restore` | 인자 `joinCodeHash` 가산 — `PRIVATE`일 때만 `info`에 쓴다. 복구는 RDS `join_code_hash`에서 받는다 | room-core와 같음 |
| `room-join` | 인자 「새 참여 허용」(0·1) 가산. 판정 순서 `MISSING` → `KICKED` → `EXISTING` → (불허면) `CODE_REQUIRED` → `NEW`. `CODE_REQUIRED`면 아무것도 쓰지 않는다. 스크립트는 공개 여부를 보지 않는다 — 호출자가 공개방·코드 대조 성공에 1, 비번방 코드 없음에 0을 넘기고, room-core 공개방 호출부도 1을 넘기도록 이 PR이 고친다 | room-core 값 + `CODE_REQUIRED` |
| `join-attempt-reserve`(신설) | 값 ≥ 한도면 증가 없이 남은 PTTL(최소 1)을 돌려준다 — 초과 요청이 값을 부풀리지 않는다. 아니면 `INCR`, 결과가 1이면 `PEXPIRE` [비공개]초, 0을 돌려준다 | 0 · 남은 ms |
| `join-attempt-release`(신설) | 키가 있고 값 > 0일 때만 `DECR` — 창이 끝나 키가 사라진 뒤 `DECR`해 TTL 없는 −1 키가 생기는 것을 막는다 | 0·1 |

「비번방에서 코드 검증 없이 비참여자가 참여자 set에 들어가는 일은 없다」는 불변식이 `room-join`의 원자성으로 선다. 복구 뒤 재실행에서도 같다.

### 3.5 오류 응답 (계약 3-4 가산)

| type | HTTP | 언제 |
|---|---|---|
| `join-attempts-exceeded` | 429 | 같은 사용자가 [비공개] 창 안에 비번방 코드를 [비공개]회 틀림(방이 달라도 합산) |

- 429 본문 확장 필드 `retryAfterMs` = 예약 스크립트가 돌려준 PTTL(최소 1), 헤더 `Retry-After` = 초 단위 올림(최소 1). 예외가 확장 필드·헤더를 들고 와 공통 advice 한 곳에서 내보낸다(core `YrisException` 선례). 남은 시도 횟수는 싣지 않는다.
- `join-condition-failed`(403)의 뜻을 「비번방 입장 코드 불일치 또는 비참여자의 코드 누락」으로 넓힌다. 틀림과 누락은 응답으로 구분하지 않고 서버 로그 `result`로만 구분한다.
- 시도 횟수 카운터는 접근 통제라 Redis 장애 때 통과시키지 않는다(core 레이트리밋의 통과 방식과 다르다 — 그것은 남용 완화용이다). 입장 경로 전체가 Redis에 달려 있어 ARCH §6 D-4와도 같다.

### 3.6 단건 조회 가림 (계약 4-2 개정)

| 비번방 비참여자에게 | 필드 |
|---|---|
| 채운다 | `roomId`·`title`·`status`·`visibility`·`anime`·`episodeRange`·`host`·`viewerCount`·`createdAt`·`endedAt` |
| null | `hostVersion`·`me`·`sync`·`subscribe`·`members`·`memberVersion` |

로비 카드(SD-13 「코드 없이 볼 수 있는 정보는 로비 카드까지」)와 같은 선이다. 현재 회차는 스냅샷에 따로 없고 `sync` 안에만 있어 비참여자 모달은 회차 범위만 그린다(Figma 3a~3c 반영). 가림은 응답 조립(컨트롤러 DTO 변환) 단계에서 열린 방(Redis)·끝난 방(RDS 24시간) 두 경로 모두에 건다. 참여 판정은 참여자 set이라 강퇴자도 비참여자다. 끝난 방은 종료 스크립트가 참여자 set을 지워 참여 여부와 무관하게 누구에게나 가린다(끝난 방에서 차이는 `hostVersion` 하나다). B·C가 쓰는 `RoomAccess.find`는 가리지 않는다(내부 조회, 해시는 원래 없음).

### 3.7 설정과 배치

| 키·위치 | 값 |
|---|---|
| `yris.room.join-attempts.limit` | [비공개] |
| `yris.room.join-attempts.window` | [비공개] |
| `common.security.JoinCodeHasher` | BCrypt 코스트 10 상수, `hash(String)`·`matches(String, String)` |
| `room.service.RoomCommandService` | §3.2·§3.3 흐름 가산 |
| `room.repository.RoomRedisRepository` | §3.4 스크립트 가산·신설 |

### 3.8 대체 구현 R2 (계약 8-1·9-1)

- 기동 SQL에 R2 방 행(`PRIVATE`·LIVE·A2 시즌 1 1~3화·방장 U2·`created_at` 기동 2시간 전 — room-core R1과 같은 이유)과 U2 참여 행을 더한다. `join_code_hash`는 `482913`을 코스트 10으로 미리 계산한 BCrypt 문자열 리터럴이다(기동 때 계산하지 않는다).
- `/stub/reset`이 R2도 지우고 다시 넣으며, 고정 사용자 U1~U4의 시도 횟수 키도 지운다(리셋 뒤 이전 테스트의 429가 남지 않게). 고정 데이터 클래스에 R2 ID와 코드 상수 `482913`을 두어 B·C 테스트가 가져다 쓴다. `FixedSyncStateProvider`는 R2에 empty다(room-core 그대로).

### 3.9 관측과 로그 차단

- `room.join` INFO 로그와 지표 `yris.room.join`의 `result`에 `WRONG_CODE`·`ATTEMPTS_EXCEEDED`·`CODE_REQUIRED`·`FORMAT_INVALID`를 더한다. `room.create`에도 `FORMAT_INVALID`. 사용자·방 ID는 지표 태그에 싣지 않는다.
- 생성·입장 요청 record의 `toString`을 재정의해 `joinCode`를 `***`로 가린다. 형식 위반 예외는 한국어 고정 문구이고 값을 싣지 않는다. 공통 검증 예외 처리기도 필드 이름만 로그에 남긴다. 요청 본문 파싱 실패(`HttpMessageNotReadableException`)는 메시지에 문제 토큰이 그대로 실리므로 예외 종류만 남긴다.
- 로그 출력 단의 마스킹 필터는 두지 않는다 — 전역 관측 규칙(`backend/observability.md` 「민감 필드는 마스킹 필터로 차단」)과 의도적으로 다르다. 필터는 253이 연결 IP를 들여올 때 A 소유 로그에 둔다(FDH-253 장부 SD-13 — `joinCode`와 그 해시도 그 목록에 있다). 대신 로그 캡처 테스트(케이스 30)가 거기 열거한 요청 경로에서 코드와 해시 문자열 0회를 확인한다(생성 DB 오류 때의 해시는 §8 수용).

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 비번방 생성 | U1, A1 2기 1~12화, 코드 「Abc123」 | 200. RDS `join_code_hash`가 `$2a$10$`로 시작하고 원문과 다름, Redis `info.joinCodeHash` = RDS 값. 응답·로비 요약 JSON·로그에 코드·해시 없음 | FR-1, FR-3, NFR-2 |
| 2 | 코드 누락 | `PRIVATE` + 코드 없음 / null / 「」 | 400 `invalid-request`, RDS·Redis 변화 없음 | FR-1, US-1-5 |
| 3 | 코드 형식 경계 | 4자·20자 / 「ab1」·21자·「abc 12」·「 Abc123」·「abc-12」·전각 숫자·한글 | 200 / 400 `invalid-request`, 로그·응답에 값 없음 | FR-3, US-3-2 |
| 4 | 거절 순서·해시 위치 | 형식 틀린 코드 + 금칙어 방제 / 방장 방 수 상한 / 생성 잠금 중 | 400(형식 먼저) / 409 `host-room-limit-reached` / 409 `room-creation-in-progress` — 셋 다 `JoinCodeHasher.hash` 호출 0회, RDS·Redis 변화 없음 | FR-1, SD-12 |
| 5 | 해시 비용 위치 | 금칙어 방제 + 정상 코드 | 422, `JoinCodeHasher.hash` 호출 0회 | FR-1 |
| 6 | 맞는 코드 입장 | U3 → R2 「482913」 | 200, 참여자 set에 U3, `RoomJoined` 1회, 시도 횟수 0 | FR-2, US-3-3 |
| 7 | 대소문자 틀림 | 「Abc123」 방에 「abc123」 | 403 `join-condition-failed`, 시도 횟수 1, 참여자 set 불변 | FR-2, US-3-3 |
| 8 | 시도 초과 | 한도만큼 틀린 뒤 한도를 넘는 시도(맞는 코드) | 429 `join-attempts-exceeded`, `retryAfterMs` > 0, `Retry-After` ≥ 1, 대조 0회 | FR-3, US-3-4 |
| 9 | 창 만료 | 한도만큼 틀린 뒤 창 만료 주입(키 삭제), 맞는 코드 | 200 | FR-3 |
| 10 | 되돌림 | 한도보다 하나 적게 틀린 뒤 맞는 코드 | 200, 시도 횟수 그대로(한도 − 1) | FR-3, ARCH §6 D-3 |
| 11 | 동시 대입 | 같은 사용자가 R2에 틀린 코드를 한도보다 많이 동시 | 대조 정확히 한도 횟수, 나머지는 모두 429, 카운터 = 한도 | FR-3, NFR-1 |
| 12 | 방 합산·사용자 분리 | U3가 비번방 A에서 한도만큼 틀린 뒤 비번방 B에 맞는 코드 / U4가 A에 맞는 코드 | 429(방이 달라도 합산) / 200 | FR-3, SD-2 |
| 13 | 참여자 코드 없는 재입장 | R2의 U2, 코드 없음 | 200 `EXISTING`, `RoomJoined` 없음, 시도 횟수 불변 | FR-2, US-2-2 |
| 14 | 참여자 틀린 코드 | U2가 틀린 코드 | 403 `join-condition-failed`, U2 참여·방장 유지, 시도 횟수 1 | FR-2, US-2-2 |
| 15 | 참여자 맞는 코드 | U2가 「482913」 | 200 `EXISTING`, 입장 순서 점수 불변 | FR-2 |
| 16 | 비참여자 코드 누락 | U3, R2, 코드 없음 | 403 `join-condition-failed`, 참여자 set·시도 횟수 불변, 로그 `result` `CODE_REQUIRED` | FR-2, FR-3 |
| 17 | 형식 위반 | U3 「abc 12」 / U3 「」 / 참여자 U2 「」 | 셋 다 400 `invalid-request`, 시도 횟수 불변 | FR-3, SD-2 |
| 18 | 강퇴자 선판정 | R2에서 강퇴된 U3가 맞는 코드 / 틀린 코드 / 형식 위반 코드 / 코드 없음 | 넷 다 403 `kicked`, 시도 횟수 불변, 대조 0회 | FR-2, US-6-2, SD-3 |
| 19 | 끝난 비번방 | 종료 1시간 뒤 맞는·틀린·형식 위반 코드·코드 없음 / 25시간 뒤 | 409 `room-ended`, 시도 횟수 불변 / 404 `room-not-found` | FR-2, ARCH §6 D-11 |
| 20 | 공개방 + 코드 | R1에 형식 맞는 코드 / 형식 틀린 코드 | 둘 다 200(무시, 입장 스크립트에 허용 1) | FR-2 |
| 21 | 복구 | Redis 비운 뒤 U3가 R2에 맞는 코드 / 틀린 코드 / 참여자 U2가 코드 없음 | 복구 스크립트가 RDS에서 `joinCodeHash`를 채움, 200 / 403 / 200 `EXISTING` | FR-8, ARCH §6 D-8 |
| 22 | 스크립트 불변식 | 비번방 비참여자로 `room-join`(새 참여 불허) 직접 실행 | `CODE_REQUIRED`, 참여자 set 불변 | NFR-1 |
| 23 | 대조·종료 경합 | 대조 뒤 입장 스크립트 전에 `end` 주입 | 409 `room-ended`, 시도 횟수 되돌림 유지, 참여 없음 | NFR-1 |
| 24 | 대조·강퇴 경합 | 대조 뒤 입장 스크립트 전에 강퇴 set 주입 | 403 `kicked`, 참여 없음 | NFR-1, ARCH §6 D-4 |
| 25 | 동시 맞는 코드 | 같은 사용자 2건 동시 | 둘 다 200, `RoomJoined` 1회, 참여 행 1 | NFR-1 |
| 26 | 창 경계 되돌림 | 예약 뒤 키 만료 주입 후 되돌림 | 키 없음 유지(TTL 없는 키 없음) | FR-3 |
| 27 | 카운터 장애 | 예약 스크립트 실패 주입 | 5xx, 대조 0회 | FR-3 |
| 28 | 단건 가림 | 전제: 테스트가 `SyncStateProvider`를 R2에 동기화 상태(2화 재생 중)를 주도록 대체. R2: 참여자 U2 / 비참여자 U3 / 강퇴자 / 끝난 R2의 비참여자·옛 참여자 | 전체(`sync` 채움) / §3.6대로 `hostVersion`·`me`·`sync`·`subscribe` null·나머지 채움 / 비참여자와 같음 / 비참여자와 옛 참여자 U2 모두 같은 가림 + `status` ENDED | FR-8, SD-13, US-3-5 |
| 29 | 해시 비노출 | R2의 `RoomAccess.find`·로비 요약 JSON·스냅샷 JSON·참여 방 목록 | 어디에도 `joinCodeHash`·코드 없음 | NFR-2 |
| 30 | 로그 반출 | 로그 캡처 — 생성 성공·422·409·생성 스크립트 실패 5xx·공개방 생성 + 코드(400) / 입장 성공·틀림·429·400·누락·강퇴 + 코드·끝난 방 + 코드·공개방 입장 + 코드·카운터 장애 5xx·대조 뒤 종료·강퇴 경합(케이스 23·24)·대조 중 예외·되돌림 실패 5xx(케이스 36)·잘못된 JSON 본문 / 요청 DTO·`JoinGate`의 `toString` | 코드 문자열과 해시 문자열 모두 0회, `result` `WRONG_CODE`·`ATTEMPTS_EXCEEDED`·`CODE_REQUIRED`·`FORMAT_INVALID` 기록, DTO 문자열에 `***` | FR-3, NFR-2, SC-1 |
| 31 | 대체 프로파일 | `stub`: U3 토큰으로 R2에 「482913」 / 틀린 코드 / `/stub/reset` 뒤 | 200 / 403 / R2 처음 상태(참여 U2만), 틀린 코드를 한도만큼 넣은 뒤 reset하면 맞는 코드 200(시도 키 삭제) | 계약 8-1·9-1 |
| 32 | room-core 분기 제거 | room-core 케이스 15 입력(`PRIVATE` + 정상 코드) | 200(더는 400 아님) | FR-1 |
| 33 | 복구 뒤 강퇴 선판정 | Redis 비운 뒤 R2에서 강퇴된 U3가 맞는 코드 / 틀린 코드 | 둘 다 403 `kicked`, 시도 횟수 불변, 대조 0회 | FR-2, SD-3, ARCH §6 D-8 |
| 34 | 내 참여 방 | 케이스 28과 같은 전제, U2의 `GET /v1/participations` | R2 전체 스냅샷(`hostVersion`·`me`·`subscribe` 채움, `sync` 2화 재생 중) | FR-2, SD-11 |
| 35 | 참여 기록을 잃은 참여자 | Redis 유실로 참여가 복구되지 않은 참여자가 코드 없이 | 403 `join-condition-failed`(§8 수용) | FR-2, ARCH §7 |
| 36 | 되돌림 규칙 | 예약 뒤 대조 중 예외 주입 / 맞는 코드 뒤 되돌림 스크립트 실패 주입 | 둘 다 5xx, 참여자 set 불변, `RoomJoined` 0회, 시도 횟수 +1 유지 | FR-3 |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 마이그레이션 없음 — room-core `V1`이 `room.join_code_hash`와 `ck_room_join_code`(`PRIVATE` ⇔ 해시 NOT NULL)를 이미 만든다. 해시는 방 수명 동안 바뀌지 않는다.
- 트랜잭션 경계는 room-core와 같다. 해시 계산은 생성 잠금 안, 트랜잭션 전이다.
- 상태: 시도 횟수는 사용자별 고정 [비공개] 창에서 모든 비번방의 틀린 횟수를 합산한다. 맞으면 하나 되돌리고, 창이 끝나면 키가 사라진다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- FDH-222(선행): 생성·입장 서비스, 방 상태 hash, `room-create`·`room-restore`·`room-join`, `RoomRestorer`, 예외, 대체 구현 위에 가산한다. room-core 머지 뒤 CodeGen한다.
- FDH-227: 대조 작업의 복구도 같은 `RoomRestorer`를 써서 해시가 따라온다. 요약 투영은 해시를 싣지 않는다.
- FDH-228: 강퇴 set을 채운다. 이 문서는 읽기만 한다.
- FDH-261: 코드 정규식(§3.1), 슬러그 → 화면(`join-condition-failed` 3b · `join-attempts-exceeded` 3c · `kicked` 3d), `retryAfterMs`, 단건 가림 필드(§3.6). 웹은 비번방이면 늘 코드를 싣는다.
- B(확장, FDH-232·234): 코드 없이 멱등 입장한다 — 코드 필드를 보내지 않는다(빈 문자열은 400). 드문 `join-condition-failed`(Redis 유실 창)는 일반 거절 안내로 처리한다. B·C 테스트는 R2(코드 `482913`)를 쓴다.
- FDH-253: 재접속·재구독은 참여 자격만 보고 코드를 묻지 않는다(계약 3-2). 추가 작업 없음.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `spring-security-crypto` 의존성, `JoinCodeHasher`, 설정 `yris.room.join-attempts.*`  (→FR-3, NFR-2)
- [ ] 2. 스크립트 — `room-create`·`room-restore` 해시 인자, `room-join` 새 참여 허용 인자·`CODE_REQUIRED`, `join-attempt-reserve`·`join-attempt-release` 신설, room-core 공개방 호출부에 허용 1 전달  (→FR-2, FR-3)
- [ ] ✅ 체크포인트: 스크립트 단위 테스트, 케이스 22·26
- [ ] 3. 비번방 생성 경로와 room-core `PRIVATE` 400 분기 제거  (→FR-1)
- [ ] 4. 비번방 입장 판정(§3.3)과 429 응답  (→FR-2, FR-3)
- [ ] 5. 단건 조회 가림, 스냅샷 조립의 필드 지정 읽기  (→FR-8, SD-13)
- [ ] 6. 대체 구현 R2 적재, reset 때 U1~U4 시도 키 삭제  (→계약 8-1)
- [ ] 7. 요청 DTO·`JoinGate` `toString` 가림, 검증·본문 파싱 예외 로그, 관측 `result` 가산  (→NFR-2)
- [ ] ✅ 체크포인트: 케이스 1~36 전부, room-core 케이스 회귀(케이스 15는 이 문서 케이스 32로 대체)
- [x] 8. (yris-docs) 계약 HTML — 3-4 `join-attempts-exceeded` 가산·`join-condition-failed` 설명 넓힘 · 4-2 join 행 요청 칸 「`PRIVATE` 비참여자는 필수(참여자는 생략 가능 — 생략은 필드 없음 또는 null, 빈 문자열은 `invalid-request`)」·오류에 `invalid-request`·`join-attempts-exceeded` · 4-2 단건 행의 비번방 비참여자 필드(§3.6) · 4-2 확정 노트의 「규칙은 여기 적지 않는다」 문장을 코드 형식·시도 제한 한 줄과 맞게 고쳐 씀  (→FR-3)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- Redis가 통째로 비어 참여 기록이 사라진 참여자가 확장에서 코드 없이 재입장 → 403 `join-condition-failed`. 웹에서 비밀번호로 다시 들어오면 된다 — 수용(ARCH §7 「Redis가 비는 순간의 기록 창」).
- 한도만큼 틀린 뒤 창 안에 맞는 코드를 넣으면 429 — 설계대로이고 SC-1 집계에서 뺀다.
- 여러 계정에 걸친 대입은 계정 수만큼 대조가 늘어 CPU를 쓴다 — 수용(ARCH §7 「다계정 비밀번호 대입」), `yris.room.join` `WRONG_CODE` 급증으로 감지한다.
- 대조 뒤 방이 끝나거나 요청자가 강퇴되면 입장 스크립트가 거절하고, 되돌린 시도 횟수는 그대로 둔다(틀린 횟수만 센다).
- 예약 스크립트는 Redis `TIME`이 아니라 키 TTL로 창을 재므로 서버 시계 차이와 무관하다.
- 생성의 RDS 쓰기가 제약 위반으로 실패하면 PostgreSQL 오류 상세에 행 값(해시)이 실려 공통 처리기의 ERROR 로그에 남을 수 있다 — 정상 흐름에서는 생기지 않아 수용.
