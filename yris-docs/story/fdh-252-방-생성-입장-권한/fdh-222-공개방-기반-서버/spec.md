# Spec: 같이보기 방 생성·입장·권한 — 공개방·기반 서버 (room-core)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-252-room-core |
| 도메인 | BE |
| 목적 | `yris-cowatch-api` 기반과 공개방 생성·입장·조회, 방 정본의 Redis·RDS 기록·복구, 253용 쓰기 포트를 구현하는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-252 (Approved) · ARCH-FDH-252 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-07 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`US-n`·`NFR-n`·`SC-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html). §4 케이스 표의 `#`는 이 문서 로컬 번호다. 엔드포인트·오류 슬러그·테이블·키의 정본은 ARCH §4·§5와 계약이고 여기서는 구현 수준 세부만 더한다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-api` 한 PR
  - 템플릿 전환 — 패키지 `com.yris.cowatch`, 의존성 정리, 테스트 기반, ArchUnit
  - `common` — 인증·오류·CORS·관측·설정, 계약 타입(§3.5), 대체 구현
  - `room` — 공개방 생성·입장·단건·내 참여, `RoomAccess` 구현, `RoomLifecycle`, 방 단위 복구, 참여 기록, 금칙어 판정기 복사본, 로비 정렬 집합 쓰기·시청자 수 포트
  - Flyway `V1` — `room`·`room_participation`
- 도메인: BE
- 연결: PRD [FR-1, FR-2, FR-8, FR-9, FR-10, FR-11, NFR-1, NFR-2, NFR-4, SC-1, SC-2] / Architecture [§3 Backend(`yris-cowatch-api`), §4.1, §4.2, §5.1, §5.2, §6 D-2·D-4·D-5·D-6·D-8·D-11·D-12·D-13, §7, §8, §11] / 장부 [SD-5, SD-6, SD-9, SD-11, SD-12, SD-13]
- 이 슬라이스 밖: 비밀번호(FDH-224) · 로비 목록·검색·대조 작업·요약 투영(FDH-227) · 강퇴(FDH-228) · 웹(FDH-260·261) · core 내부 API(FDH-262) · 인프라(FDH-263) · 연결·접속·타이머·회차 완료 종료·위임 기록 작성기와 테이블(FDH-253)

## 2. 동작 명세 (Behavior Spec — EARS)

### 방 생성 (→FR-1, FR-10, FR-11, ARCH §6 D-5)
- WHEN 인증된 사용자가 공개방 생성을 요청하면, THE SYSTEM SHALL §3.2 순서로 검사하고, 방 행과 생성자 참여 행을 한 트랜잭션으로 쓰고, 커밋 뒤 생성 스크립트와 `RoomCreated` 발행을 거쳐 스냅샷(생성자 = 방장·참여자, `RoomJoined` 없음)을 200으로 응답한다.
- IF 방제에 금칙어가 들어 있으면, THEN THE SYSTEM SHALL 422 `room-title-rejected`로 응답하고 걸린 낱말은 WARN 로그에만 남긴다(SD-5).
- IF 내가 방장인 LIVE 방(RDS — 위임받은 방 포함)이 1개 있으면, THEN THE SYSTEM SHALL 409 `host-room-limit-reached`로 응답하고 아무것도 쓰지 않는다(SD-12). 저장 트랜잭션은 맨 앞에서 그 사람 잠금을 잡고 한 번 더 세어, 그 사이 위임으로 방장이 됐으면 같은 409로 롤백한다(ARCH §6 D-5).
- IF 같은 사용자의 생성 잠금이 잡혀 있으면, THEN THE SYSTEM SHALL 409 `room-creation-in-progress`로 응답한다.
- IF Redis 생성 스크립트가 실패하면, THEN THE SYSTEM SHALL 5xx로 응답하되 RDS 행은 남기고 `RoomCreated`는 내지 않는다(복구가 되살린다 — ARCH §6 D-6).
- IF 생성 스크립트가 `EXISTS`를 돌려주면(커밋 뒤 스크립트 전에 대조 작업이나 단건 조회가 먼저 복구함), THEN THE SYSTEM SHALL 오류로 보지 않고 `RoomCreated`를 발행한 뒤 Redis에서 스냅샷을 조립해 200으로 응답한다 — 같은 RDS 행으로 쓴 상태라 내용이 같다.
- IF `visibility`가 `PRIVATE`면, THEN THE SYSTEM SHALL FDH-224가 들어오기 전까지 400 `invalid-request`로 응답한다.

### 입장 (→FR-2, FR-10, NFR-1, ARCH §6 D-4)
- WHEN 인증된 사용자가 열린 공개방에 입장을 요청하면, THE SYSTEM SHALL 입장 스크립트로 참여를 넣고 스냅샷을 200으로 응답한다.
- WHEN 입장 스크립트가 새 참여를 돌려주면, THE SYSTEM SHALL `RoomJoined`를 한 번 발행한다. 이미 참여자면 발행하지 않고 첫 입장 시각을 덮지 않는다.
- IF 요청자가 그 방의 강퇴 set에 있으면, THEN THE SYSTEM SHALL 403 `kicked`로 응답한다.
- WHEN 공개방 입장 요청에 `joinCode`가 문자열로 실려 오면, THE SYSTEM SHALL 그 값을 무시한다. 문자열이 아닌 값(숫자 등)은 §2 요청 본문 타입대로 본문 파싱에서 400 `invalid-request`다.
- IF 입장 스크립트가 `MISSING`을 돌려주면, THEN THE SYSTEM SHALL RDS로 다시 판정해 LIVE면 복구 후 한 번 더 돌리고, 아니면 끝난 방 규칙을 따른다.

### 단건·내 참여 (→FR-2, FR-8, FR-11, SD-11)
- WHEN 인증된 사용자가 열린 방 단건을 요청하면, THE SYSTEM SHALL 스냅샷을 응답하고 참여자가 아니면 `me`·`subscribe`를 null로 둔다.
- WHEN 내 참여 방을 요청하면, THE SYSTEM SHALL 전체 시청자 집합(`viewers:all`)의 열린 방 중 내가 참여자인 방을 첫 입장 늦은 순 스냅샷 목록(없으면 빈 배열)으로 응답한다.

### 끝난 방·없는 방·복구 (→FR-2, FR-8, NFR-1, ARCH §6 D-8·D-11)
- IF 방 ID가 `r_` + 소문자 16진 32자 형식이 아니면, THEN THE SYSTEM SHALL RDS를 조회하지 않고 404 `room-not-found`로 응답한다.
- WHEN 요청한 방이 Redis에 없으면, THE SYSTEM SHALL RDS 방 행으로 판정한다 — LIVE면 복구 후 진행, `ENDED`이고 종료 후 24시간 안이면 입장은 409 `room-ended`·단건은 200(`status: ENDED`), 그 밖은 404 `room-not-found`.
- WHEN 복구하면, THE SYSTEM SHALL RDS 방 행과 참여 행에서 방 상태·참여자·강퇴·입장 순서·요약·필터 집합·작품 집계를 복구 스크립트로 "없을 때만" 쓴다. 요약의 현재 회차는 B의 동기화 상태가 있으면 그 회차, 없으면 시작 회차다.
- WHEN 복구 스크립트가 `RESTORED`를 돌려주면, THE SYSTEM SHALL RDS 방 행을 다시 읽어 `ENDED`면 종료 스크립트를, 버전이 쓴 값보다 크면 그 (방장, 버전)으로 교체 스크립트를 돌린 뒤 판정을 잇는다.
- THE SYSTEM SHALL 요청 경로에서 방을 끝내지 않는다.

### 방 접근 권한 `RoomAccess` (→FR-8, 계약 3-1)
- THE SYSTEM SHALL Redis에 없는 방을 위 복구·판정 규칙으로 다룬다. 끝난 방·없는 방에서 `isMember`·`isHost`는 false, `hostVersion`은 `room-ended`·`room-not-found`를 던지고, `find`는 끝난 방을 24시간 동안만 돌려준다.
- IF `requireMember` 대상이 강퇴 set에 있으면, THEN THE SYSTEM SHALL `kicked`를, 참여자가 아니면 `not-a-member`를 던진다.
- IF `requireHost`의 기대 버전이 현재 버전과 다르면, THEN THE SYSTEM SHALL 409 `host-version-stale`에 `currentHostVersion`을 실어 던진다.

### 쓰기 포트 `RoomLifecycle` (→FR-8, ARCH §6 D-12)
- WHEN `end(roomId, reason)`가 불리면, THE SYSTEM SHALL RDS 방 행을 `ENDED`·사유·종료 시각으로 갱신·커밋한 뒤 종료 스크립트로 A의 방 키와 요약·필터 집합·작품 집계 항목을 지우고 `RoomEnded`를 발행한다.
- WHEN 이미 끝난 방에 `end`가 다시 불리면, THE SYSTEM SHALL RDS를 바꾸지 않고 종료 스크립트와 `RoomEnded`(사유는 RDS `end_reason`)를 다시 실행해 성공으로 끝낸다.
- THE SYSTEM SHALL `end`의 반환(`boolean`)을 이번 호출의 종료 스크립트가 Redis 방 상태를 지웠는지로 하고, 같은 값을 `RoomEnded.endedNow`로 싣는다. 방 상태는 한 번만 지워지므로 두 종료 경로가 겹치거나 RDS를 끝낸 뒤 실패해 다시 불러도(로비 대조의 끝난 방 청소 포함) 방 하나에 `true`는 한 번이다. RDS를 이번에 끝냈는지로 가르지 않는다 — RDS를 끝낸 뒤 Redis에서 실패해 다시 부르면 그 호출은 RDS를 바꾸지 않지만 실제로 방을 끝낸 쪽이다. 스크립트는 돌았는데 응답만 잃었거나 끝낼 때 방 상태가 이미 없던 방은 어느 호출도 `true`가 아니다(두 번 세는 대신 빠뜨리는 쪽을 고른다).
- WHEN `changeHost(roomId, newHostId, reason, expectedHostVersion)`가 불리면, THE SYSTEM SHALL 방을 복구 규칙으로 읽어 대상이 참여자이고 강퇴되지 않았음을 확인한 뒤, 한 트랜잭션에서 대상의 사람 잠금을 잡고 현재 방장 버전이 기대값과 같을 때만 RDS 방장·버전을 커밋하고 그 값으로 방장 교체 스크립트를 돌린다. 대상이 이 방이 아닌 LIVE 방의 방장이어도 바꾼다(253 위임의 맨 뒤 후보·대체 `/host`).
- WHEN `changeHostUnlessHostingElsewhere(roomId, newHostId, reason, expectedHostVersion)`가 불리면, THE SYSTEM SHALL `changeHost`와 같게 하되 사람 잠금 아래에서 대상이 이 방이 아닌 LIVE 방의 방장이면 RDS·Redis를 바꾸지 않고 `HostChanged`도 내지 않은 채 `HOST_ELSEWHERE`(방장 null·버전 −1)를 돌려준다(ARCH §6 D-5·253 SD-3). 강퇴 보정의 두 번째 조건부 UPDATE에서 그렇다면 「두 번째도 0행」과 같게 다룬다.
- IF 조건부 UPDATE가 0행이고 방이 LIVE면(대상이 이미 방장이거나, 버전이 기대값과 달라 다른 교체가 먼저 반영됨), THEN THE SYSTEM SHALL 버전을 올리지 않고 DB의 현재 (방장, 버전)으로 스크립트를 돌린다. Redis는 늘 DB 방장을 따른다.
- IF 조건부 UPDATE가 0행이고 DB 현재 방장이 참여자가 아니면(교체 커밋 뒤 강퇴 — DB의 (방장, 버전)으로 돌린 스크립트가 `NOT_MEMBER`), THEN THE SYSTEM SHALL DB 현재 버전을 기대값으로 조건부 UPDATE를 한 번 더 해 이번 대상으로 교체한다. 이 두 번째 조건부 UPDATE도 0행이면(그 사이 다른 교체가 먼저 반영됨) DB를 다시 읽어 그 (방장, 버전)으로 스크립트를 돌리고 결과를 그대로 돌려주며(`NOT_MEMBER`면 `not-a-member`), 보정은 더 하지 않는다 — 보정이 보정을 부르는 반복을 막는다.
- WHEN 스크립트가 `CHANGED`나 `SAME`을 돌려주면, THE SYSTEM SHALL 스크립트가 함께 돌려준 Redis의 현재 (방장, 버전)으로 `HostChanged`를 발행하고, 그 결과(`CHANGED`·`SAME`)와 (방장, 버전)을 호출자에게 돌려준다. `ABSENT`면 복구한 뒤 한 번 더 돌린다. 결과는 이번 호출의 조건부 UPDATE가 1행을 바꿨거나 스크립트가 `CHANGED`를 돌려줬으면 `CHANGED`, 둘 다 아니면 `SAME`이다. 그래서 RDS를 이긴 호출은 스크립트 실행 순서와 상관없이 `CHANGED`를 받는다. 진 호출도 스크립트를 먼저 돌려 Redis를 옮겼으면 `CHANGED`를 받지만, 돌려받은 방장이 자기 대상이 아니다. 돌려받은 버전이 기대값보다 크고 돌려받은 방장이 부재 방장(유예를 건 이전 방장)이 아닌지는 호출자가 본다(253의 위임 기록 조건). 「기대값 + 1」로 보지 않는 것은 강퇴 보정이 버전을 둘 올릴 수 있어서다. 기록이 두 번 제출돼도 `UNIQUE(room_id, host_version)` 충돌 무시로 한 행이 된다.
- IF 방장 교체 스크립트가 순간 장애(시간 초과·연결 실패 등 다시 하면 나을 수 있는 저장소 실패)로 끝나면, THEN THE SYSTEM SHALL 방 상태를 한 번 다시 읽어 요청한 (방장, 버전)이 이미 들어가 있으면 스크립트가 `CHANGED`를 돌려준 것으로 보고 위와 같이 `HostChanged`를 발행하고 결과를 돌려준다. Redis 명령 시간 제한은 클라이언트가 기다리기를 멈출 뿐이라, 멈칫한 Redis가 풀린 뒤 스크립트가 서버에서 실행될 수 있어서다 — 예외를 그대로 올리면 RDS·Redis는 새 방장인데 사건이 나가지 않는다. 다시 읽기가 실패하거나 값이 다르거나, 실패가 순간 장애가 아니면(Lua 오류 등) 원래 예외를 올린다. 위임뿐 아니라 `changeHost`를 부르는 모든 곳에 해당한다.
- IF 방이 없거나, 끝났거나, 대상이 참여자가 아니면, THEN THE SYSTEM SHALL `room-not-found`·`room-ended`·`not-a-member` 예외를 호출자(253)에게 던진다.
- WHEN `alignHostIfAhead(roomId, expectedHostVersion)`가 불리면, THE SYSTEM SHALL 방이 LIVE인지 확인하고(`room-not-found`·`room-ended`), RDS 방장 버전이 기대값보다 클 때만 RDS의 (방장, 버전)으로 방장 교체 스크립트를 돌려 `HostChanged`를 내고 결과(`CHANGED`·`SAME`, 지금 방장·버전)를 돌려준다. 기대값 그대로이거나 스크립트가 `NOT_MEMBER`(RDS 방장 강퇴)면 아무것도 내지 않고 빈 값이다 — 253 위임 처리기가 후보 없이 끝나는 경로에서 RDS에만 커밋된 교체를 맞춘다.
- WHEN `hostsElsewhere(roomId, userIds)`가 불리면, THE SYSTEM SHALL 그 사용자 중 이 방이 아닌 LIVE 방의 RDS 방장을 한 쿼리로 돌려준다. 빈 입력이면 쿼리하지 않는다. 방이 없거나 끝났어도 오류 없이 같은 규칙으로 답한다(호출자는 이어지는 교체로 판정한다).

### 시청자 수 포트 `LobbyViewerCount` (→ARCH §5.2, ARCH §6 D-2)
- WHEN 253이 `update(roomId, viewerCount)`를 부르면, THE SYSTEM SHALL 방 상태의 `cowatchTitleId`·`visibility`로 네 시청자 집합 키를 정해 `lobby-viewers` 스크립트를 한 번 돌린다.
- IF 방 상태가 없으면(끝났거나 복구 전), THEN THE SYSTEM SHALL 아무것도 쓰지 않고 성공으로 끝낸다. 끝난 방을 집합에 되살리지 않는다.

### 참여 기록 (→FR-10, NFR-4, ARCH §6 D-6)
- WHEN `RoomJoined`를 받으면, THE SYSTEM SHALL 기록 전용 실행기에서 참여 행을 `(room_id, user_uid)` 기준으로 쓴다 — 없으면 넣고, 있으면 입장 시각을 둘 중 이른 값으로 남긴다(강퇴 기록이 행을 먼저 만든 경우를 바로잡는다).
- IF 쓰기가 실패하면, THEN THE SYSTEM SHALL 0.2초·1초·3초 뒤 세 번 다시 시도하고, 그래도 실패하면 Redis 보류 목록에 넣고 WARN을 남긴다.
- IF 실행기가 기록을 거절하거나 작업이 중단되면, THEN THE SYSTEM SHALL 그 기록을 보류 목록에 넣는다.
- WHEN 30초마다, THE SYSTEM SHALL 작업 시작 때의 보류 목록 길이만큼 앞에서 지우지 않고 읽어 반영하고, RDS 쓰기에 성공한 건만 목록에서 지운다. 같은 건이 두 번 반영돼도 결과가 같아 무해하다. 반영은 기록 실행기가 가진 전용 단일 스레드(빈 아님)에서 돈다 — 공용 스케줄러에 두면 DB 장애 때 항목마다 몇 초씩 그 스레드를 붙잡아 같은 스케줄러의 다른 작업(253 하트비트 등)을 밀어낸다. 연결을 얻지 못하면(연결 대기 실패·트랜잭션 시작 실패) 그 회차를 첫 항목에서 끊고 다음 회차에 다시 한다. 멈추는 중에는 항목마다 멈춤 여부를 보고 남은 항목은 목록에 둔다.
- WHEN 종료 신호를 받으면, THE SYSTEM SHALL 웹 요청 마무리(최대 25초)와 웹 서버 정지 뒤, Redis·DB 연결을 끄기 전에 기록 대기열을 20초 동안 비우고 남은 기록을 보류 목록으로 옮긴다. 대기 중이던 기록과 중단된 진행 중 기록을 보류 목록으로 넘겼으면 그 개수와 종류별 개수를 WARN 한 줄로 남긴다(사용자·방 ID 없음, 넘긴 것이 없으면 남기지 않는다) — 종료 드레인이 넘긴 기록의 흔적이 로그에 없으면 운영에서 보류 목록에 쌓인 기록이 어디서 왔는지 추적할 수 없다(실검증에서 드레인이 보류로 넘긴 기록이 로그에 남지 않았다). 253이 들어오면 웹 요청 마무리와 웹 서버 정지 사이에 연결 나눠 닫기(약 10초)·브리지 정지·presence 스윕 정지가 낀다(ARCH-253).

### 기록 종류 (→FR-10, ARCH §6 D-6)
- THE SYSTEM SHALL 기록 실행기·재시도·보류 목록·30초 반영·종료 드레인을 기록 종류(`type`)와 무관한 한 경로로 두고, 반영할 SQL은 그 종류로 등록된 작성기가 정한다 — 이 슬라이스는 `JOIN`, FDH-228은 `KICK`, FDH-253은 `HANDOVER`(방장 위임 기록 — 253 소유 테이블로 가는 INSERT)를 등록한다(§3.9).
- IF 보류 목록 항목의 종류로 등록된 작성기가 없으면, THEN THE SYSTEM SHALL 그 항목을 지우지 않고 ERROR를 남긴 뒤 나머지 항목을 계속 반영한다.

### 서버 안 이벤트 (→FR-8, 계약 3-3)
- IF 동기 리스너가 예외를 던지면, THEN THE SYSTEM SHALL 발행자에게 전파하지 않고 ERROR 로그를 남긴 뒤 나머지 리스너를 계속 실행한다.

### 닉네임 해소 (→FR-9, 계약 2-3)
- WHEN 스냅샷을 만들면, THE SYSTEM SHALL 방장 닉네임을 Redis 캐시에서 찾아 조회한 지 10분 안의 값은 그대로 쓰고, 없거나 10분이 지난 것만 core 내부 API로 100개씩 나눠 조회한다. 응답에 없는 사용자도 「없음」으로 캐시한다. 캐시 값은 조회한 뒤 1시간 보관한다.
- IF core 호출이 실패하거나 시간을 넘기면, THEN THE SYSTEM SHALL 그 조각의 사용자마다 보관 중인 이전 값(1시간 안)을 쓰고, 이전 값도 없으면(새로 참여한 사용자 등) 닉네임·닉네임 코드를 null로 두며 WARN을 남기고 스냅샷은 정상 응답한다.
- THE SYSTEM SHALL core 호출 한 번이 재시도를 합쳐 300ms를 넘지 않게 한다 — 캐시 미스 때 채팅 방송 스레드(ARCH-FDH-237)와 요청 스레드가 오래 묶이지 않게.
- IF 이 인스턴스의 core 호출이 연속 3번 실패하면(실패·제한 시간 초과·core의 200 아닌 응답. 재시도를 합친 호출 한 번을 한 번으로 치고, 끝난 순서로 센다), THEN THE SYSTEM SHALL 30초 동안 core를 부르지 않고, 그동안은 보관 중인 이전 값을 쓰며 그것도 없으면 바로 null로 둔다. 호출이 한 번이라도 성공하면 셈을 0으로 되돌리고, 차단에 들어갈 때도 0으로 되돌린다(차단이 끝난 뒤 다시 연속 3번 실패해야 차단된다). 한두 번의 실패는 차단하지 않는다 — 그 호출의 사용자만 이전 값이나 null로 둔다. 해소기를 쓰는 모든 호출자(스냅샷·로비·B·C)가 같은 차단을 따른다. 한 번 실패로 차단하지 않는 이유: 실검증에서 core 재기동 직후 첫 조회가 운영 CPU(0.5 vCPU)에서 6건 중 5건 읽기 제한 200ms를 넘겨 배포마다 인스턴스당 30초씩 새 닉네임이 null이었고, core 재배포 때 연결 거부 재시도가 JVM DNS 캐시의 같은 옛 IP로 가서 거부 한 번에 바로 차단됐다.
- IF 사용자의 캐시 값을 해석할 수 없으면(형식이 깨졌거나 다른 판의 값), THEN THE SYSTEM SHALL 그 사용자는 캐시가 없는 것으로 보고 core에서 다시 받아 덮어쓰고(차단 중이거나 core가 실패하면 null), 해석하지 못한 개수를 WARN 한 줄로 남긴다(사용자 ID 없음). 배포 사이에 캐시 형식이 바뀌면 생길 수 있는 일이고, 실검증에서 깨진 캐시 값 하나로 방 단건 조회가 500이었다.
- THE SYSTEM SHALL 해소 과정의 어떤 예외(캐시 읽기·해석·쓰기, core 호출)도 호출자에게 던지지 않는다 — 해소하지 못한 사용자만 null이고, 스냅샷·로비 응답은 해소 때문에 5xx가 되지 않으며 다른 사용자의 닉네임도 버려지지 않는다.

### 쿼리 문자열 해석 실패 (→FR-4, SD-9)
- IF 쿼리 문자열을 해석할 수 없으면(깨진 퍼센트 인코딩 `%zz`·`%GG` 등 — Tomcat이 파라미터 해석에서 `InvalidParameterException`을 던진다), THEN THE SYSTEM SHALL 400 `invalid-request`(고정 `detail`)로 응답하고, 로그에 예외 메시지·파라미터 이름·값을 남기지 않는다(예외 클래스 이름만). 이 예외 메시지에는 파라미터 값이 그대로 들어 있어, 공통 처리기의 잡히지 않은 예외 경로로 가면 500과 함께 ERROR 로그에 검색어 원문이 남았다(실검증 — 로비 `title`·`cursor`, 로비 SPEC의 「검색어·필터 값을 로그에 싣지 않는다」 위반). 파라미터를 읽는 모든 경로에 같은 처리가 걸린다(공통 처리기).

### 요청 본문 타입 (→FR-1, FR-2)
- IF 요청 본문 JSON 값의 타입이 필드 타입과 다르면(숫자 칸에 소수 `17.5`·`1.7e1`이나 문자열 `"17"`, 문자열 칸에 숫자 `123`이나 불리언), THEN THE SYSTEM SHALL 값을 바꿔 받지 않고 400 `invalid-request`로 응답한다. `detail`은 고정 문구에 필드 이름만 싣고 값은 싣지 않으며, 로그에도 파싱 예외 메시지(문제 값이 그대로 실린다)를 남기지 않는다(§3.2). 서버 전체의 공통 설정이라 이 서버의 모든 요청 본문(B·C 포함)에 걸린다(§3.6). 형 변환을 그대로 두면 실검증에서처럼 `cowatchTitleId` `17.5`·`"17"`이 17로 잘려 200이 나서 「1 이상 정수」(§3.1)가 지켜지지 않는다. 형 변환에 기대는 요청은 없다 — 이 서버의 요청 DTO와 C 채팅 명령 모두 타입이 고정이다.

### 인증 (→FR-11, ARCH §6 D-13)
- WHEN `Authorization: Bearer` 토큰의 HS256 서명·만료가 유효하고 `sub`가 UUID이면, THE SYSTEM SHALL 그 UUID를 요청 사용자로 둔다.
- IF 토큰에 `jti` 또는 `purpose` 클레임이 있으면, THEN THE SYSTEM SHALL 무효 토큰으로 본다.
- IF 인증이 필요한 엔드포인트에 유효한 토큰이 없으면, THEN THE SYSTEM SHALL `@AuthenticatedUser` 해석기가 401 `unauthenticated`로 응답한다(필터는 401을 던지지 않는다).

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 생성 요청 검증 (계약 4-2 보강)

| 필드 | 규칙 |
|---|---|
| `title` | `strip()`으로 앞뒤 공백을 걷은 뒤 코드 포인트(`codePointCount`, `@Size` 아님) 1~50자. 제어 문자(Cc)·줄·문단 구분자(Zl·Zp) 포함 시 거부. 이모지 허용. 걷은 값을 저장한다 |
| `visibility` | `PUBLIC`·`PRIVATE` 중 하나 |
| `cowatchTitleId` | 1 이상 정수, 필수 |
| `episodeRange.startCowatchEpisodeId`·`endCowatchEpisodeId` | 1 이상 정수, 둘 다 필수 |
| `joinCode` | `PUBLIC`이면 없거나 null이어야 한다. `PRIVATE` 규칙은 FDH-224 |

모든 칸은 JSON 타입이 맞아야 한다 — 정수 칸에 소수·숫자 문자열, 문자열 칸에 숫자·불리언이 오면 자르거나 바꾸지 않고 400 `invalid-request`다(§2 요청 본문 타입, §3.6).

회차 범위: 두 회차 ID가 모두 `CatalogClient.findSupportedTitle(cowatchTitleId)`가 돌려준 작품의 회차(`Episode.cowatchEpisodeId`)여야 하고, 그 작품의 `(Season.number, Episode.number)` — TMDB 시즌·화 — 순서로 시작 ≤ 종료여야 한다. 시즌을 걸쳐도 된다. `urlStatus`는 보지 않고, 우리 작품·회차 연결(`animeId`·`episodeId`)도 보지 않는다 — 잇지 않은 작품으로도 방을 만든다(계약 6-1).

### 3.2 생성 검사 순서와 가산 슬러그

인증(401) → 형식(400 `invalid-request`) → 금칙어(422) → 작품 지원(422 `anime-not-supported` — `findSupportedTitle`이 empty) → 회차 범위(422 `episode-range-invalid`) → 생성 잠금(409) → 방장 방 수(409, RDS) → RDS(사람 잠금 → 방장 방 수 다시 → 방 행·참여 행) → Redis. 외부 호출은 잠금 전에 끝낸다(ARCH §6 D-5). 작품 조회는 B가 같은 `yris_cowatch` DB를 읽는 것이라 조회 실패는 DB 장애와 같게 일반 5xx로 두고, 따로 슬러그나 대체 동작을 두지 않는다.

계약 3-4의 `anime-not-supported`·`episode-range-invalid`는 422다(형식은 맞고 값으로 처리할 수 없음 — core `nickname-rejected`·`episode-not-found` 선례). 계약 3-4에 가산하는 이 슬라이스 몫 세 가지:

| type | HTTP | 언제 |
|---|---|---|
| `room-title-rejected` | 422 | 방제에 금칙어 |
| `host-room-limit-reached` | 409 | 내가 방장인 LIVE 방이 상한(1)에 닿음 |
| `room-creation-in-progress` | 409 | 같은 사용자의 생성 잠금 중 |

ProblemDetail `title`·`detail`은 한국어 고정 문구이고 입력값을 싣지 않는다.

### 3.3 스냅샷 조립 (계약 4-1)

| 필드 | 원천 |
|---|---|
| `roomId`·`title`·`status`·`visibility`·`hostVersion`·`createdAt` | 열린 방은 Redis 방 상태 hash, 끝난 방은 RDS 방 행 |
| `anime`·`episodeRange` | `CatalogClient.findSupportedTitle`(계약 6-1 `SupportedTitle`) — `anime{cowatchTitleId, animeId, title{ko, en}, coverAssetUrl, bannerAssetUrl}`. `cowatchTitleId`는 방이 가리키는 작품(방 상태의 값)이고, `animeId`는 `SupportedTitle.animeId`(이은 우리 가이드 작품, 없으면 null)를 그대로 옮긴다. `title`은 늘 객체로 싣고 빈 언어는 null 그대로 둔다(core 읽음 이력 API 선례). `coverAssetUrl`은 B가 준 커버 키(`SupportedTitle.coverAssetKey`, nullable)에 `common.asset.AssetUrlFactory`가 `yris.asset.base-url`을 붙인 절대 URL이다 — core `AssetUrlFactory`와 같은 규칙으로, 주소 끝 슬래시와 키 앞 슬래시를 정리해 슬래시 하나로 잇고 키는 경로 인코딩(`UriUtils.encodePath`, UTF-8)해 붙인다. 키가 null이면 null. `bannerAssetUrl`은 배너 키(`SupportedTitle.bannerAssetKey`)로 같은 규칙으로 만들되, 배너 키가 없으면 목록용 키로 만들고 둘 다 없으면 null이다(FDH-230 SD-25 — 대체는 여기 한 곳). 회차(`episodeRange.start`·`end`)는 `EpisodeRef{cowatchEpisodeId, season, episode}`로, 방 상태의 회차 ID에 조회한 작품의 TMDB 시즌 번호(`Season.number`)·화 번호(`Episode.number`)를 붙인다. 작품이 지원 목록에서 빠졌으면(조회가 empty) `cowatchTitleId`는 그대로 두고 `animeId`·`title`의 `ko`·`en`·`coverAssetUrl`·`bannerAssetUrl`을 null로, 회차는 `cowatchEpisodeId`만 채우고 `season`·`episode`를 null로 둔다. 조회 실패는 5xx(§3.2) |
| `host` | 방장 uid + `DisplayNameResolver` |
| `viewerCount` | 열린 방은 253 `PresenceQuery.viewerCount`(253 presence가 두는 접속 조회 포트 — Redis 접속 수, 응답 시점). 253 전과 끝난 방은 `viewers:all` 점수 ÷ 10^7의 정수 몫, 없으면 0 |
| `me` | 참여자 set에 있으면 `{userId, isHost}`, 아니면 null |
| `members`·`memberVersion` | 253 presence 가산 — `me`가 있을 때만 `MemberListReader`(presence의 A 내부 조회 — 발행 집합·목록 버전)와 `DisplayNameResolver`로 채운다. 253 전과 그 밖은 null |
| `sync` | `SyncStateProvider.current`, 비었거나 끝난 방이면 null |
| `subscribe` | 참여자에게만 `/topic/rooms/{roomId}/room·sync·chat` |
| `endedAt` | 끝난 방만 |

방 ID는 `room_uid`의 하이픈을 뺀 소문자 16진 앞에 `r_`를 붙인다. `room_uid`는 service가 core `UuidV7`과 같은 방식(주입 `Clock`)으로 발급해 엔티티에 넘긴다 — Hibernate 자동 생성은 지정 값을 덮어 고정 ID를 넣을 수 없다. `hostVersion`은 0에서 시작한다.

### 3.4 Redis 키와 스크립트 (ARCH §4.2)

| 키 | 타입 | 값 |
|---|---|---|
| `cowatch:room:room:{roomId}:info` | hash | `status`·`visibility`·`title`·`cowatchTitleId`·`startCowatchEpisodeId`·`endCowatchEpisodeId`·`hostId`·`hostVersion`·`createdAt`·`lobbySeq`. `createdAt`은 epoch ms 정수(응답에서는 서비스가 ISO-8601로 바꾼다 — 로비 점수를 스크립트 안에서 계산하므로) |
| `cowatch:room:room:{roomId}:members` | set | 참여자 userId |
| `cowatch:room:room:{roomId}:kicked` | set | 강퇴자 userId(FDH-228이 채운다) |
| `cowatch:room:room:{roomId}:join-order` | zset | userId → 첫 입장 epoch ms |
| `cowatch:room:lobby:summary` | hash | roomId → 요약 JSON `{roomId, title, visibility, anime{cowatchTitleId, animeId, title{ko, en}, coverAssetKey, bannerAssetKey}, episodeRange{start, end}, nowEpisode, hostId, createdAt}`. 회차는 `EpisodeRef{cowatchEpisodeId, season, episode}`, 생성 때 `nowEpisode` = 시작 회차. `animeId`·작품명·커버 키·회차 번호는 생성(복구면 복구) 때 `CatalogClient`로 받은 값을 담는다 — 이은 `animeId`는 RDS에 없다. 커버는 키로 저장하고(팀 API 규칙 — 저장은 S3 키, 주소는 응답 때), 방장 닉네임·시청자 수와 커버 URL은 FDH-227이 조립 때 붙인다 |
| `cowatch:room:lobby:viewers:{scope}` | zset | roomId → 시청자 수 × 10^7 + (`lobbySeq` mod 10^7) |
| `cowatch:room:lobby:created:{scope}` | zset | roomId → 생성 epoch ms × 1000 + (`lobbySeq` mod 1000) |
| `cowatch:room:lobby:anime-count` · `cowatch:room:lobby:anime-title` | hash | cowatchTitleId → 열린 방 수 · 작품 JSON `{animeId, title{ko, en}}`. `animeId`(이은 가이드 작품, 없으면 null)와 작품명은 요약의 `anime`에 담는 것과 같은 값 — 생성(복구면 복구) 때 `CatalogClient`로 받은 `SupportedTitle.animeId`·작품명이다. FDH-227이 로비 `facets.animes[]`의 `animeId`·`title`로 싣는다 |
| `cowatch:room:lobby:seq` | string | 방 일련번호 카운터 |
| `cowatch:room:create-lock:{userId}` | string | 소유 토큰, 10초 |
| `cowatch:room:record-pending` | list | 기록 JSON `{type, …}` — `type`(`JOIN`, FDH-228이 `KICK`, FDH-253이 `HANDOVER`를 더한다)으로 작성기를 골라 반영할 SQL을 정한다(§3.9) |
| `cowatch:profile:{userId}` | string | `{displayName 또는 없음 표시, fetchedAt(epoch ms)}` JSON. 키 TTL 1시간(core 장애 때 쓸 이전 값 보관), 10분 신선도는 `fetchedAt`으로 판정. 해석할 수 없는 값은 없는 것으로 보고 다시 받아 덮어쓴다(§2 닉네임 해소) |

`{scope}`는 `all` · `public`·`private` · `anime:{cowatchTitleId}` · `anime:{cowatchTitleId}:public|private`이고, 방 하나가 `all`·자기 공개 여부·자기 작품·작품×공개 여부 네 scope에 든다(시청자·생성 합쳐 여덟 집합). 두 점수는 double이 정확히 담는 정수 범위(2^53) 안이고, 일련번호를 섞어 같은 점수가 사실상 없다. 방 단위가 아닌 키는 호출자가 RDS 방 행이나 방 상태의 작품·공개 여부로 이름을 만들어 스크립트에 넘긴다.

열린 방 키와 요약·필터 집합·작품 집계·일련번호·보류 목록에는 TTL이 없다(ARCH §6 D-11). 스크립트는 `resources/redis/`에 두고 `DefaultRedisScript`로 올린다(core 선례).

| 스크립트 | 동작 | 반환 |
|---|---|---|
| `room-create` | 방 상태가 없을 때만 `seq`를 `INCR`해 `lobbySeq`로 두고, 상태·참여자(생성자)·입장 순서(생성자, 생성 시각)·요약·여덟 필터 집합(시청자 수 0)을 쓴다. 요약이 새로 들어갈 때만 작품 집계를 올리고 작품 JSON(`animeId`·작품명)을 쓴다 | `CREATED`·`EXISTS` |
| `room-restore` | 위와 같되 참여자·강퇴·입장 순서 목록 전부를 쓴다. 입장 순서에는 강퇴 안 된 참여자만 넣는다 | `RESTORED`·`SKIPPED` |
| `room-join` | 상태 없음 → `MISSING`, 강퇴 set → `KICKED`, 참여자 → `EXISTING`, 그 밖엔 참여자 추가 + 입장 순서 `ZADD NX` | `NEW` 등 |
| `room-end` | 방 키 넷 삭제 + 여덟 필터 집합 `ZREM` + 요약 `HDEL`. `HDEL`이 1일 때만 작품 집계를 내리고 0이 되면 두 hash에서 지운다(재실행 멱등) | `DELETED`·`ABSENT` |
| `lobby-viewers` | 방 상태 없음 → `ABSENT`. 있으면 `lobbySeq`로 점수를 만들어 네 시청자 집합에 `ZADD XX` | `UPDATED`·`ABSENT` |
| `room-change-host` | 상태 없음 `ABSENT` · 대상 비참여·강퇴 `NOT_MEMBER` · 현재 버전 ≥ 입력 `SAME` · 그 밖엔 방장·버전 갱신 | `CHANGED`·`SAME`은 현재 (방장, 버전)과 함께 |
| `room-audit` | 방 상태 hash의 `status`(없으면 `ABSENT`)와, 입력 사용자 중 강퇴 set에 있는 사용자·참여자 set에도 강퇴 set에도 없는 사용자를 한 번에 읽는다. 쓰지 않는다 | `LIVE`·`ENDED`·`ABSENT`와 두 목록 |
| `lock-release` | 토큰이 같을 때만 삭제 | 0·1 |

방장 방 수는 생성 잠금 안에서 RDS를 센다 — `SELECT count(*) FROM room WHERE status = 'LIVE' AND host_uid = :u`(색인 `idx_room_live_host`, `status` 값은 글자 그대로). 저장 트랜잭션은 맨 앞에서 `pg_advisory_xact_lock(hashtextextended('cowatch.room-host:' || 사용자, 0))`로 사람 잠금을 잡고 같은 쿼리로 다시 센다. 두 교체의 트랜잭션도 대상에게 같은 잠금을 잡고, `changeHostUnlessHostingElsewhere`는 이어 `… WHERE status = 'LIVE' AND host_uid = :u AND room_uid <> :roomUid`로 확인한 뒤 조건부 UPDATE를 한다. `hostsElsewhere`는 `SELECT DISTINCT host_uid FROM room WHERE status = 'LIVE' AND host_uid IN (:users) AND room_uid <> :roomUid`(ARCH §6 D-5).

`room-audit`는 253 connection의 감사(약 10초마다 이 서버 연결의 방 구독을 방 상태와 대조해 거두는 작업 — ARCH-253)가 방마다 한 번 부른다. 방 상태가 없어도 복구하지 않고 `ABSENT`만 돌려주며, 그 방의 판정(복구·끝난 방)은 호출자가 `RoomAccess.find`로 한다. 감사의 Redis 호출이 (방, 사용자) 수가 아니라 방 수에 비례하게 하려는 것이다.

### 3.5 패키지 배치

B·C가 인터셉터에서 부르는 계약 타입은 `common`에 둔다(도메인 간 참조는 service만 — backend-module 룰 5).

- `common.room` — `RoomAccess`·`RoomAudit`(`check(String roomId, Set<UUID> userIds)` → `RoomAuditResult(status, kicked, nonMembers)` — §3.4 `room-audit`, A 내부 조회라 계약 밖)·`RoomSnapshot`(작품 `RoomAnime(long cowatchTitleId, Long animeId, AnimeTitle title, String coverAssetUrl, String bannerAssetUrl)` 포함)·`EpisodeRef(long cowatchEpisodeId, Integer season, Integer episode)`(번호 둘은 작품이 지원 목록에서 빠졌을 때만 null — §3.3)·`RoomMember(UUID userId, String nickname, String nicknameCode, boolean isHost)`(스냅샷 `members` 항목 — 이 슬라이스는 `members`·`memberVersion`을 늘 null로 내고 253 presence가 채운다)·`OttRef`·`RoomAccessException`
- `common.event` — `RoomEventBus`·`SessionControl`·수명 이벤트 5종(계약 3-3). `SessionControl.revoke(String roomId, UUID userId)`는 그 사용자의 그 방 구독을 모든 서버에서 거두게 하는 요청이다(연결은 남는다 — 한 연결이 방 여러 개를 구독한다) — 멱등이고, 실패하면 예외를 던진다(구현 253, 그전엔 무동작)
- `common.profile` — `DisplayNameResolver`·`DisplayName`·core 클라이언트 구현
- `common.asset` — `AssetProperties`(`yris.asset.base-url`, `@NotBlank`)·`AssetUrlFactory`(core 같은 이름 클래스의 규칙 그대로 — 스냅샷 조립과 FDH-227 로비 응답이 함께 쓴다)
- `common.catalog`·`common.syncstate` — `CatalogClient`(`findSupportedTitle(long cowatchTitleId)`)·`SyncStateProvider`와 그 레코드(계약 6-1·6-2 — `SupportedTitle`·`AnimeTitle(ko, en)`·`Season`·`Episode`·`SyncState`). B는 구현만 더한다. `common.syncstate`에는 B가 발행하는 서버 안 사건 `EpisodeChanged(String roomId, EpisodeRef episode, long syncVersion, Instant at)`·`EpisodeCompleted`(같은 모양) 레코드도 둔다(계약 6-3). B는 발행만 더한다
- `common.record` — `RoomRecord`·`RoomRecordSubmitter`·`RoomRecordWriter`(§3.9)
- `common.security`·`common.exception`·`common.web`·`common.config`·`common.stub`
- `common.security.AccessTokenVerifier.verify(String token) → Optional<UUID>` — 서명·만료·`sub`(UUID)·`jti`·`purpose` 거부를 한 곳에서 한다. HTTP 필터와 FDH-253 STOMP CONNECT 인터셉터가 함께 부른다(core `AccessTokenProvider.verify` 선례)
- `room` — `controller.external`·`dto`·`service`(`RoomCommandService`·`RoomQueryService`·`RoomAccessImpl`·`RoomAuditImpl`·`RoomLifecycle`·`LobbyViewerCount`·`RoomRestorer`·`RoomRecordListener`)·`repository`(JPA 둘 + `RoomRedisRepository`)·`entity`·`moderation`. `changeHost`의 반환 `HostChangeResult(outcome, hostId, hostVersion)`은 `dto`의 도메인 간 결과 레코드다(core `dto/interdomain/result` 선례)

대체 구현 중 `RoomLifecycle`을 부르는 조작 API와 고정 데이터 적재는 `common`이 도메인을 참조할 수 없어(룰 1) `room` 안에 `stub` 프로파일로 둔다.

금칙어 판정기는 core `users.moderation` 7개 클래스와 목록 파일을 `room.moderation`·`room/moderation/`으로 이식하고 판정 묶음 룰 테스트도 옮긴다. 이식 뒤 core와 동기화하지 않는다(SD-6). 방제 정규화는 숫자를 비슷한 글자로 바꾸는 단계를 뺀다 — 닉네임은 숫자를 먼저 막아 이 단계가 무해했지만 방제는 숫자를 허용해, 그대로 두면 연도·회차가 금칙어로 걸린다(「2018년 정주행」이 「18년」 항목에). 숫자를 섞은 욕설 변형이 통과하는 것은 받아들인다(SD-6).

### 3.6 설정

| 키 | 값 |
|---|---|
| `yris.auth.token.access-signing-secret` | 환경 변수 `YRIS_AUTH_ACCESS_SIGNING_SECRET`(core의 액세스 토큰 서명 키와 같은 이름·값, 시크릿 `<redacted>`의 `access_signing_secret` — FDH-263이 주입, 리프레시·티켓 키는 받지 않는다). 로컬 기본값은 core와 같은 `example-access-signing-secret-for-tests`. 키 = 시크릿의 SHA-256 |
| `yris.cors.allowed-origins` | 로컬 `http://localhost:5173`, prod `https://yris.live`. 확장 origin은 계약 1-5 확인 요청(B-04) 뒤 가산. 자격 증명 없음, 메서드 GET·POST·PUT(채팅 클린챗 설정·차단 API가 PUT — 계약 7-1), 헤더 `Authorization`·`Content-Type`·`traceparent` |
| `server.port` | `application.yaml` 기본 8082(로컬 — core 8080·core 내부 포트 8081과 겹치지 않게, FDH-260 dev:live 예시 주소가 인용), qa·prod 프로파일 8080(컨테이너 포트 — 공통 작업의 대상 그룹) |
| `yris.asset.base-url` | 환경 변수 `YRIS_ASSET_BASE_URL`(admin-api와 같은 값 — FDH-263 2단계가 주입). 기본값 없음, 비면 기동 실패(`@NotBlank`, core `AssetProperties` 선례). 로컬·test는 고정 가짜 값 `https://asset.test` |
| `yris.core.internal-base-url` | 환경 변수 `YRIS_CORE_INTERNAL_BASE_URL` = `http://<redacted>:8081`(core 내부 포트 — FDH-263이 주입). 로컬 기본값 `http://localhost:8081`, qa·prod 프로파일은 기본값 없음(비면 기동 실패 — 빠진 채 뜨면 닉네임이 조용히 전부 null이 된다). 연결 100ms·읽기 200ms. 재시도는 연결이 즉시 거부된 경우(제한 시간 초과가 아닌 거부 — core 재배포 중 옛 IP)만 1회이고, 첫 시도에 쓴 시간만큼 줄인 제한 시간으로 해 두 시도를 합쳐 300ms 이하. `ids`는 쉼표 구분·한 번에 100개. 차단은 인스턴스 메모리의 연속 실패 셈으로 한다 — 연속 3번 실패(실패·시간 초과·200 아닌 응답)면 30초 차단, 성공 한 번이나 차단 시작에 셈 0(§2 닉네임 해소). 한두 번의 실패는 그 호출만 이전 값·null. JVM DNS 캐시 10초 — 이미지 `JAVA_TOOL_OPTIONS`에 `-Dsun.net.inetaddr.ttl=10`(core 재배포 뒤 옛 태스크 IP를 오래 붙들지 않게, Cloud Map 레코드 TTL 10초는 FDH-263). 앱 `main`의 `Security.setProperty("networkaddress.cache.ttl", …)`로는 걸리지 않는다 — Datadog 자바 에이전트(`-javaagent`)가 `main`보다 먼저 `InetAddress`를 초기화해 캐시 정책이 기본 30초로 굳는다(실검증: 같은 이미지에서 에이전트가 있으면 30초·없으면 10초, core 이전 흉내에서 +28초까지 옛 IP). 효과 없는 `main`의 설정 줄은 지운다 |
| `spring.datasource.*`·`spring.data.redis.*` | qa·prod 프로파일에서 core와 같은 이름 `DB_HOST`·`DB_PORT`·`DB_USERNAME`·`DB_PASSWORD`(`<redacted>`)·`REDIS_HOST`·`REDIS_PORT`, 기본값 없음. URL의 DB 이름 `yris_cowatch`는 앱이 붙인다. Redis 명령 시간 제한 `spring.data.redis.timeout`은 기본값(Lettuce 60초)에 기대지 않고 500ms로 명시한다 — 평소 명령은 1ms 안쪽이라 공유 노드의 순간 지연(다른 명령·스냅샷·GC)을 넘길 여유가 있고, 생성·입장 목표(p95 500ms — ARCH §2)를 넘지 않으며, 253 연결 훅이 부르는 STOMP·Tomcat 스레드를 오래 묶지 않는 값이다. 부하 테스트의 p99로 조정한다. DB는 커넥션 풀 연결 대기 `spring.datasource.hikari.connection-timeout` 3초(기본 30초), 쿼리 시간 제한 `spring.jdbc.template.query-timeout` 2초(`JdbcClient`도 이 값을 탄다)로 둔다 — 평소 쿼리는 ms 단위라 순간 지연은 넘기고, DB 장애면 요청·STOMP 스레드를 오래 묶지 않고 빨리 실패해 호출자의 재시도로 넘긴다. JPA 조회는 이 값을 타지 않으므로 `spring.jpa.properties.jakarta.persistence.query.timeout` 2000(ms)으로 같은 제한을 건다. 그래서 복구 조회와 FDH-227 대조 조회도 2초 제한을 받는다. 쿼리 시간 제한은 DB에 취소 요청을 보내는 방식이라, DB가 응답 없이 멈추면(네트워크 단절·일시 정지) 취소도 답이 없어 끊기지 않는다 — 그래서 드라이버 소켓 읽기 제한 `spring.datasource.hikari.data-source-properties.socketTimeout` 5(초)를 함께 둔다. 쿼리 제한 2초가 먼저 작동하도록 그보다 길게 잡는다. 쿼리 제한이 보내는 취소 요청의 응답 대기 `cancelSignalTimeout`도 2(초)로 둔다 — 기본 10초면 소켓 제한에 걸린 쿼리 스레드가 취소 대기가 끝날 때까지 돌아오지 못해 응답 없는 DB에서 약 12초 뒤에야 실패한다(실측). 쿼리 2초 + 취소 대기 2초가 소켓 제한 5초 안에 들어간다. 평소 취소는 ms 단위라 영향이 없다. 마이그레이션도 같은 연결 설정을 쓰므로 5초를 넘는 마이그레이션이 생기면 Flyway 쪽에 따로 값을 준다. 값들은 부하 테스트로 조정한다 |
| `yris.room.*` | 방장 방 수 1 · 방제 50 · 생성 잠금 10초 · 끝난 방 응답 24시간 · 기록 재시도 3회 · 보류 반영 30초 |
| `spring.lifecycle.timeout-per-shutdown-phase` | 25초. 컨테이너 종료 대기(stopTimeout)는 90초 — 종료 단계의 최악 합(웹 요청 마무리 25초 + 253 연결 나눠 닫기 12초 + 브리지 정지·발행 비우기 2초 + 접속 정리 5초 + 기록 드레인 28초(반영 회차 대기 2초 + 드레인 20초 + 중단된 쓰기를 보류 목록에 넣기까지 6초 — 응답 없는 DB에서 쓰기가 끊기는 약 5.2초보다 길게) = 약 73초)을 넉넉히 덮는 값이다. 60초면 기록 드레인 도중 강제 종료되어 대기 중이던 기록이 보류 목록에도 못 들어간다(Fargate 상한 120초, 공통 인프라에 전달, ARCH-253) |
| 기록 실행기 | 전용 `ThreadPoolTaskExecutor` — 스레드 최대 2개·대기열 1,000(`yris.room.record.*` 설정, 테스트가 덮는다), `allowCoreThreadTimeOut=true`·유휴 60초로 쉬는 스레드는 없앤다(한가할 때 0개, 기록이 오면 다시 만든다). 두 개로 묶는 것은 기록 쓰기가 DB 연결을 둘 넘게 쓰지 않게 해 요청 처리 몫을 남기려는 것이다. 기록 객체를 든 `Runnable`을 `execute`로 직접 제출한다(`@Async`는 작업을 감싸 기록을 꺼낼 수 없다). `acceptTasksAfterContextClose=true`로 웹 마무리 동안 접수를 유지하고, 실행기 자체의 종료 대기 설정은 쓰지 않는다 — 빈 정리 단계에서 돌아 Redis가 이미 꺼져 있다. 드레인은 끄는 순서(phase)를 웹 서버 정지 단계(`WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE`)보다 작고 Redis 연결(0)보다 큰 값으로 둔 전용 `SmartLifecycle` 빈의 `stop()`이 한다 — 웹 graceful 종료와 웹 서버 정지 사이는 253 연결 나눠 닫기·브리지 정지·presence 스윕 정지 자리다: 실행기 `shutdown()` → 20초 대기 → `shutdownNow()`가 돌려준 기록을 보류 목록에 넣고, 중단된 진행 중 작업은 스스로 보류 목록에 넣는다. 드레인은 중단된 작업이 보류 목록에 넣기를 기다린 뒤 넘긴 개수(대기·중단 합)와 종류별 개수를 WARN 한 줄로 남긴다(사용자·방 ID 없음, 넘긴 것이 없으면 없음 — §3.8) |
| 요청 본문 JSON 타입 엄격 | Boot 4가 만드는 Jackson 3 JSON 매퍼 하나에 거는 공통 설정(`common.config` 소유) — 정수 칸에 소수를 잘라 받기, 숫자 칸에 문자열 받기, 문자열 칸에 숫자·불리언 받기 같은 스칼라 형 변환을 모두 끈다. 정확한 설정 키·API는 구현이 정하고, 기준은 케이스 83이다. 매퍼 하나에 걸어 이 서버의 모든 요청 본문(B·C 포함)이 같은 규칙을 탄다 — C의 STOMP 메시지 변환기도 이 매퍼 빈을 써야 하고, 변환기를 직접 만들면 새 매퍼가 아니라 이 빈을 넘긴다. 어긋난 본문은 파싱 실패로 400 `invalid-request`(§2 요청 본문 타입) |
| 폼 본문 필터 끔 | `spring.mvc.formcontent.filter.enabled=false` — 이 서버는 JSON 본문만 받는다. 켜 두면 PUT·PATCH·DELETE의 `application/x-www-form-urlencoded` 본문을 스프링 `FormContentFilter`가 인증 전에 해석하고, 인코딩이 깨졌으면(`title=%zz`) 공통 처리기에 닿지 않는 예외로 500과 스택 전체 ERROR가 남는다(실검증 — 누구나 ERROR 로그를 늘릴 수 있다). 끄면 그런 요청은 본문 없이 컨트롤러 판정(415·405·400)으로 끝난다 |
| `management.endpoints.web.exposure.include` | `health`만(ALB 헬스체크 `/actuator/health`). 헬스는 앱이 살아 있는지만 본다 — Redis·DB 헬스를 끈다(`management.health.redis.enabled=false`·`management.health.db.enabled=false`). Redis·DB 장애는 모든 태스크에 똑같이 걸려 태스크를 바꿔도 낫지 않고 웹소켓 연결만 전부 끊기기 때문이다. 그 장애는 로그·경보로 안다. 브로커 헬스도 같은 이유로 끈다(`management.health.rabbit.enabled=false` — 브로커가 정비로 끊겨도 태스크가 교체되지 않게, 브로커 장애 수용 — FDH-253 장부 SD-14). 브로커 설정은 253 bridge가 AMQP를 더할 때 넣는다. 헬스 경로는 그대로라 배포 설정은 바뀌지 않는다 |

### 3.7 대체 구현 (`stub` 프로파일, 계약 9-1)

- `POST /stub/tokens {user:"U1"}` → 같은 서명 키의 12시간 액세스 토큰. 받는 값은 U1~U4뿐이고 그 밖은 400 `invalid-request`
- `stub` 프로파일에서는 모든 경로(`/v1/**`·`/stub/**`)가 모든 origin을 허용한다(자격 증명 없음 — 계약 9-1). 확장 ID가 정해지기 전에도 확장 개발자가 부를 수 있게 하려는 것이다. 기본 프로파일의 CORS는 §3.6
- 프로파일과 무관한 기본 빈: `LocalRoomEventBus`(로그만)·무동작 `SessionControl`·`FixedSyncStateProvider`(R1 5화 일시정지). 가짜 작품 조회 `FixedCatalogClient`(A1·A2, 계약 8-1 — A1은 `cowatchTitleId` 17, 이은 `animeId` 9, 두 언어 작품명과 목록용·배너용 포스터 키, TMDB 시즌 2의 1~12화가 모두 우리 회차에 이어져 있고 URL 전부 OK·러닝타임 1,560초. A2는 `cowatchTitleId` 23, `animeId` null, `ko` 작품명만이고 `en`·두 포스터 키 null, TMDB 시즌 1의 1~3화가 모두 `episodeId` null이고 2화 URL MISSING·3화 러닝타임 null)는 이 슬라이스에서는 B 구현 전 기본 프로파일이 뜨도록 기본 빈으로 두고, B PR(SPEC-FDH-230-catalog §3.6)이 실제 구현(`@Profile("!stub")`)을 넣으면서 `@Profile("stub")`으로 옮겨 `stub` 전용이 된다. 그 뒤 방·로비 통합 테스트는 `stub`을 켜지 않고 `testFixtures`의 `FixedCatalogTestConfiguration`이 `@Primary` 빈으로 주는 `FixedCatalogClient`를 쓴다(케이스 75 CORS·78 `/stub/**` 404가 기본 프로파일 전제라서다). 실제 구현을 넣는 PR이 기본 빈을 바꾼다 — 무동작 `SessionControl`은 253 connection의 구현이 대체하고, `LocalRoomEventBus`는 걷지 않고 253 connection이 내장 SimpleBroker 전달·되받기(계약 9-1)로 바꾸고, 253 bridge가 Rabbit 구현을 넣으며 `stub` 프로파일 빈으로 옮긴다. `FixedSyncStateProvider`의 처리는 싱크 슬라이스(FDH-233)가 정한다. 가짜 빈마다 그 할 일을 주석으로 단다
- `stub`에서는 core 클라이언트 대신 `FixedDisplayNameResolver`
- 조작 API `POST /stub/rooms/{id}/host {userId}`·`/end {reason}`는 `RoomLifecycle`을(`/host`는 방 상태의 현재 방장 버전을 기대값으로 넘긴다), `POST /stub/reset`은 RDS LIVE 행마다 `end(RESET)`를 부른 뒤 예시 방의 참여 행, 방 행 순으로 지우고 기동 SQL로 다시 넣는다. `/kick`은 FDH-228이 더한다
- 기동 시 SQL `INSERT … ON CONFLICT DO NOTHING`으로 RDS에만 R1·R3 방 행과 R1 참여 행(U1·U2·U3, U4 강퇴)을 넣는다. R1·R3의 `created_at`은 기동(리셋이면 리셋) 2시간 전, R3 종료 시각은 1시간 전이다 — 로비 대조의 신규 방 유예(10초)에 걸리지 않게(FDH-227). Redis는 첫 조회의 복구가 채운다. R2는 FDH-224가 넣는다

고정 ID(정본은 코드의 고정 데이터 클래스 — B·C 테스트가 상수를 가져다 쓴다):

| 이름 | 값 |
|---|---|
| U1~U4 | `00000000-0000-7000-8000-00000000000{1~4}` |
| R1·R2·R3 | `r_0000000000007000800000000000010{1~3}` |
| A1 · A2 (`cowatchTitleId`) | 17 · 23 |
| A1 회차 1~12 (`cowatchEpisodeId`) | 4127~4138 |
| A2 회차 1~3 (`cowatchEpisodeId`) | 2301~2303 (계약 8-1에 값이 없어 여기서 정한다) |

### 3.8 관측

- 입장·생성 판정마다 INFO 한 줄 `room.join`·`room.create` — `roomId`·`userId`·`result`. 방제·코드·토큰 값은 싣지 않는다(SC-1·SC-2, NFR-2)
- 방장 교체 스크립트가 순간 장애로 끝났지만 다시 읽은 방 상태에 요청한 (방장, 버전)이 들어가 있어 교체로 보면 WARN 한 줄 `room.host.script-timeout-applied` — `roomId`·`hostVersion`
- 종료 드레인이 기록을 보류 목록으로 넘기면 WARN 한 줄 `room.record.drain` — 넘긴 개수·종류별 개수(`JOIN` 3 등). 사용자·방 ID는 싣지 않는다. 닉네임 캐시 값을 해석하지 못하면 WARN 한 줄에 그 개수만 싣는다(§2 닉네임 해소)
- 지표: `yris.room.created` · `yris.room.join`(태그 `result`) · `yris.room.restored`(태그 `trigger`) · `yris.room.record.failed` · `yris.room.record.pending`(보류 목록 길이). 다계정 생성 스팸은 `yris.room.created`로 감지한다(ARCH §7)
- 추적과 로그 상관관계는 core처럼 Datadog 자바 에이전트에 맡긴다 — 에이전트가 들어오는 `traceparent`를 읽고 core 호출에 붙이며 로그에 추적 ID를 넣는다. 앱에는 추적 필터를 두지 않는다. 에이전트는 cowatch 이미지(Dockerfile — 공통 작업)에 core와 같은 방식으로 싣는다. 추적 ID가 한 곳에서만 만들어져 겹치지 않는다
- 로그는 Boot 내장 구조화 로그로 콘솔에 한 줄 JSON을 낸다(`logging.structured.format.console`) — 직접 만든 포매터·인코더는 두지 않는다. `context/backend/observability.md`의 필수 필드를 싣고(이름 맞춤은 내장 설정 `logging.structured.json.*`), 추적 ID는 Datadog 에이전트가 넣는 값을 쓴다 — Datadog의 추적·로그 연결이 보는 `dd.trace_id`·`dd.span_id`는 이름을 바꾸지 않고, 같은 값을 `traceId`로도 싣는다(`logging.structured.json.customizer`). 에이전트가 없는 로컬·테스트에서는 비어 있다. SLF4J 키-값은 최상위 필드로 실린다 — B·C 도메인 로그도 이 설정 위에서 쓴다
- 구조화 로그 사용자 지정 클래스(`logging.structured.json.customizer`)는 하나이고 이 슬라이스가 만든다. 253 connection은 이 클래스에 A 소유 로그 마스킹 단계를 더한다 — 두 PR이 같은 설정 키를 따로 지정해 다투지 않게 한다

### 3.9 기록 종류와 작성기 (ARCH §6 D-6, ARCH-253 D-12)

- 포트는 `common.record`에 둔다 — 다른 도메인이 기록을 넘기는 입구 `RoomRecordSubmitter.submit(RoomRecord)`(room 구현)와 종류별 작성기 `RoomRecordWriter`(`type()`·레코드 클래스·`write`). 기록 실행기는 스프링이 모은 작성기 목록에서 `type`으로 작성기를 고르고, 보류 목록에는 레코드 JSON을 넣었다가 같은 작성기의 레코드 클래스로 읽는다. room은 다른 도메인 패키지를 참조하지 않는다(backend-module 룰 5).
- 작성기는 한 기록을 한 문장으로 반영하고, 같은 기록을 두 번 반영해도 결과가 같아야 한다(보류 반영이 겹칠 수 있다). 방 행이 없어 버리는 판단도 작성기가 한다.

| type | 등록 | 기록 JSON | 반영 |
|---|---|---|---|
| `JOIN` | 이 슬라이스 | `{type, roomId, userId, at}` | §5 참여 upsert |
| `KICK` | FDH-228 | `{type, roomId, userId, kickedBy, at}` | 강퇴 SPEC §3.5 |
| `HANDOVER` | FDH-253 host-grace | `{type, roomId, previousHostId, newHostId, hostVersion, reason, at}` | `room_host_handover` INSERT, `(room_id, host_version)` 충돌은 무시 |

`HANDOVER`의 테이블·마이그레이션·작성기와 SQL은 253 소유다. 이 슬라이스는 종류 분기 자리와 제출 입구만 열고 그 작성기나 테이블을 만들지 않으며, 분기는 테스트 전용 종류로 검증한다.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1a | 작품 정보 모양 | A1(이은 작품·두 언어 작품명·커버) 방 / A2(잇지 않은 작품·`ko`만·커버 없음) 방 생성 | 스냅샷·`RoomCreated` 스냅샷의 `anime` = `{cowatchTitleId: 17, animeId: 9, title{ko, en}, coverAssetUrl, bannerAssetUrl}`, 작품명은 대체 목록 그대로·`coverAssetUrl` = `https://asset.test/` + A1 커버 키, `guideSupported` 칸 없음 / 요약 hash의 `anime`은 `coverAssetUrl` 없이 `coverAssetKey`(키 그대로)이고 `cowatchTitleId`·`animeId`는 스냅샷과 같음 / A2는 `cowatchTitleId` 23, `animeId`·`title.en`·커버 null 그대로. `anime-title`의 17 값 = `{animeId: 9, title{ko, en}}`, 23 값 = `{animeId: null, title{ko, en: null}}` JSON | FR-1, 계약 4-1 |
| 1b | 커버 주소 조립 | `AssetUrlFactory` 단위 — base 끝 슬래시 있음·없음 / 키 앞 슬래시 / 공백·한글·`#`·`?`가 든 키 / 키 null | 슬래시 하나로 이음 / 앞 슬래시 정리 / 경로 인코딩(퍼센트 인코딩, 슬래시 보존) / null | FR-4 |
| 1c | 배너 주소와 대체 | A1(두 키)·목록용 키만 있는 작품·두 키 없는 작품으로 각각 방 생성 → 스냅샷과 로비 요약 응답 | `bannerAssetUrl` = base + A1 배너 키 / base + 목록용 키(`coverAssetUrl`과 같음) / null. 요약 hash `anime`에는 `bannerAssetKey`가 키 그대로(없으면 null — 대체한 값을 저장하지 않음) | FR-4, FDH-230 SD-25 |
| 1 | 공개방 생성 | U1, `cowatchTitleId` 17(A1), 회차 4127~4138(TMDB 시즌 2 1~12화), 「3기 정주행」 | 200. `status` LIVE, `host` U1, `me.isHost` true, `hostVersion` 0, `viewerCount` 0, `episodeRange` = `{cowatchEpisodeId: 4127, season: 2, episode: 1}`~`{4138, 2, 12}`. RDS 방 행(`cowatch_title_id` 17·`start_cowatch_episode_id` 4127·`end_cowatch_episode_id` 4138) + U1 참여 행(`joined_at` = 생성 시각). Redis 상태·참여자·입장 순서·요약(`nowEpisode` = 시작 회차), 여덟 필터 집합(시청자 점수 = `lobbySeq` mod 10^7), `anime-count`의 17 = 1. `RoomCreated` 1회, `RoomJoined` 0회 | FR-1, FR-10 |
| 2 | 시작 = 종료 | A1 4127~4127(시즌 2 1화) | 200 | FR-1 |
| 3 | 시즌 걸침 | 테스트 전용 작품 가짜(TMDB 시즌 2개)로 시즌 2 12화 → 시즌 3 1화 | 200 | FR-1 |
| 4 | 방제 공백 정리 | 「  3기 정주행  」 | 200, 저장값 「3기 정주행」 | FR-1 |
| 5 | 방제 길이 경계 | 이모지 포함 코드 포인트 50자 / 51자 / 「」 / 공백만 | 200 / 400 `invalid-request` / 400 / 400 | FR-1 |
| 6 | 방제 제어 문자 | 줄바꿈 포함 | 400 `invalid-request` | FR-1 |
| 7 | 방제 금칙어 | 금칙어 목록 항목 포함 | 422 `room-title-rejected`, `detail`에 낱말 없음, WARN 로그에 걸린 낱말 | FR-1, SD-5 |
| 7a | 방제 숫자 | 「2018년 정주행」·「시즌3 06화」·「3기 6화」 | 모두 200(숫자 변환 없음) | FR-1, SD-6 |
| 8 | 허용 낱말 예외 | 허용어 목록 구간만 걸리는 제목 | 200 | FR-1, SD-6 |
| 9 | 미지원 작품 | 대체 목록에 없는 `cowatchTitleId` / A1의 이은 `animeId` 9를 `cowatchTitleId`로 보냄 | 둘 다 422 `anime-not-supported` | FR-1 |
| 10 | 다른 작품 회차 | `cowatchTitleId` 17에 A2 회차 2301 | 422 `episode-range-invalid` | FR-1 |
| 11 | 역순 범위 | A1 4131 → 4127(시즌 2 5화 → 1화) | 422 `episode-range-invalid` | FR-1 |
| 12 | 잇지 않은 작품·링크 없는 회차 | A2(`animeId` null) 2301~2303, 2화 URL MISSING 포함 | 200, `anime.animeId` null, `episodeRange` = `{2301, 1, 1}`~`{2303, 1, 3}` | FR-1 |
| 13 | 형식 위반 | `visibility` 누락·모르는 값, `cowatchTitleId` 0·누락, `endCowatchEpisodeId` 누락 | 400 `invalid-request` | FR-1 |
| 14 | 공개방 + 코드 | `PUBLIC` + `joinCode` | 400 `invalid-request` | FR-1 |
| 15 | 비번방(224 전) | `PRIVATE` | 400 `invalid-request` | FR-1 |
| 16 | 방장 방 수 상한 | U1이 방장인 LIVE 방 1개 | 409 `host-room-limit-reached`, RDS·Redis 변화 없음 | FR-1, SD-12 |
| 17 | 위임받은 방도 셈 | RDS `host_uid` = U2인 LIVE 방 1개(Redis를 비워 로비 요약 없음), U2 생성 | 409 `host-room-limit-reached` | FR-1, SD-12 |
| 18 | 동시 생성 | U1 생성 요청 2건 동시 | 하나 200, 하나 409(`room-creation-in-progress` 또는 `host-room-limit-reached`), U1 방장 LIVE 방 정확히 1 | NFR-1, ARCH §6 D-5 |
| 18a | 생성과 위임 동시 | U2 생성이 미리 확인을 통과한 직후 저장 트랜잭션 전에 R1을 U2에게 넘기는 `changeHost` 커밋 주입 / 생성과 같은 사람에게의 `changeHostUnlessHostingElsewhere`가 사람 잠금에서 함께 기다림 | 409 `host-room-limit-reached`·새 방 행 없음 / 다른 연결이 U2의 사람 잠금을 쥔 채 생성과 교체가 함께 기다리다 풀림 → 먼저 잡은 쪽만 통함(생성 200·`HOST_ELSEWHERE` 또는 409·`CHANGED`). 두 경우 모두 U2가 방장인 LIVE 방 정확히 1 | NFR-1, ARCH §6 D-5 |
| 19 | 잠금 선점 | `create-lock:U1`을 다른 토큰으로 미리 설정 후 U1 생성 | 409 `room-creation-in-progress`, RDS·Redis 변화 없음, 선점 키 유지(다른 토큰 해제 무시) | FR-1, ARCH §6 D-5 |
| 20 | 끝난 뒤 재생성 | U1 방을 `end` 후 생성 | 200 | FR-1 |
| 21 | 비인증 생성 | 토큰 없음 | 401 `unauthenticated` | FR-11 |
| 22a | 생성 중 먼저 복구됨 | 커밋 뒤 생성 스크립트 전에 복구 스크립트 실행 주입 | 200 스냅샷(U1 방장·참여자), `RoomCreated` 1회, 잠금 해제, Redis 상태는 1벌 | FR-1, ARCH §6 D-8 |
| 22 | Redis 스크립트 실패 | 스크립트 호출 실패 주입 | 5xx, RDS 방 행·참여 행 남음, `RoomCreated` 없음, 잠금 해제됨. 이후 단건 조회 시 복구되어 200 | FR-8, ARCH §6 D-6 |
| 23 | RDS 실패 | 트랜잭션 실패 주입 | 5xx, Redis 쓰기 없음, 잠금 해제됨 | ARCH §6 D-6 |
| 23a | 작품 조회 실패 | `CatalogClient` 예외 주입 — 생성 / R1 단건 | 5xx, 잠금·RDS·Redis 쓰기 없음 / 5xx(작품 칸을 null로 채워 200을 내지 않는다) | ARCH §6 D-5 |
| 24 | 공개방 입장 | U1이 만든 공개방에 U2 입장 | 200, `me.isHost` false, 참여자 set·입장 순서에 U2, `RoomJoined` 1회 → 참여 행 1 | FR-2, FR-10 |
| 25 | 재입장 | 이미 참여자 U2가 다시 입장 | 200, `RoomJoined` 없음, 입장 순서 점수 불변 | FR-2, SD-11 |
| 26 | 동시 입장 | U2 입장 2건 동시 | 둘 다 200, `RoomJoined` 1회, 참여 행 1 | NFR-1 |
| 27 | 강퇴자 입장 | 강퇴 set의 U4 → R1 | 403 `kicked`, 참여자 set 불변 | FR-2, SD-3 |
| 28 | 끝난 방(24시간 안) | 종료 1시간 뒤 R3 입장 | 409 `room-ended` | FR-2, ARCH §6 D-11 |
| 29 | 끝난 방(24시간 뒤) | 종료 25시간 뒤 | 404 `room-not-found` | FR-2 |
| 30 | 없는 방 | 형식 맞는 없는 ID | 404 `room-not-found` | FR-2 |
| 31 | 형식 틀린 ID | `abc`·`r_XYZ` | 404 `room-not-found`, RDS 조회 없음 | FR-2 |
| 32 | 공개방 + 코드 입장 | R1에 `joinCode` 동봉 | 문자열이면 200(코드 무시), 숫자면 400 `invalid-request`(케이스 83) | FR-2 |
| 33 | 입장·종료 경합 | 조회 뒤 스크립트 전에 `end` | 409 `room-ended`, 참여 추가 없음 | NFR-1, ARCH §6 D-4 |
| 34 | 강퇴 불변식 | 강퇴 set에 있는 사용자에 입장 스크립트 직접 실행 | `KICKED`, 참여자 set과 강퇴 set 동시 소속 없음 | NFR-1 |
| 35 | 비인증 입장·조회 | 토큰 없이 입장 / 단건 / 내 참여 방 | 각각 401 `unauthenticated` | FR-11 |
| 36 | 참여자 단건 | U1 → R1 | 전체 스냅샷, `subscribe` 3개 | FR-8 |
| 37 | 비참여자 단건 | 고정 데이터 밖 사용자 U5 → R1 | 전체 스냅샷, `me`·`subscribe` null | FR-8, SD-13 |
| 38 | 끝난 방 단건 | R3(1시간 전 종료) | 200 `status` ENDED, `endedAt`, `viewerCount` 0, `me`·`subscribe`·`sync` null | FR-2 |
| 39 | 내 참여 방 | U2가 두 방 참여 | 첫 입장 늦은 순 2개. 없으면 `items: []` | FR-2, SD-11 |
| 40 | 끝난 방 제외 | 참여 방 하나 `end` | 목록에서 빠짐 | FR-2 |
| 41 | 닉네임 없음 | core 응답에 방장 없음 | `host.nickname`·`nicknameCode` null, 200 | FR-9 |
| 42 | core 장애 | 내부 API 응답 250ms 지연 / 첫 연결이 즉시 거부된 뒤 재시도 성공 / 거부 뒤 재시도도 늦음 | 닉네임 null·WARN·200, 해소 300ms 이하, 차단 없음(다음 해소는 core를 부른다) / 닉네임 채움 / 닉네임 null, 두 시도 합쳐 300ms 이하, 차단 없음 | FR-9 |
| 43a | 100명 넘는 해소 | 캐시에 없는 방장 150명을 한 번에 해소 / 둘째 조각 실패 | core 호출 2회(100·50) / 첫 100명만 닉네임, 나머지 50명 null | FR-9 |
| 43b | core 차단 | core 호출이 연속 3번 읽기 시간 초과한 뒤 29초 안 캐시에 없는 사용자 해소 / 같은 창에서 20분 전에 조회한 사용자 / 30초 뒤 | core 호출 0회·닉네임 null / core 호출 0회·이전 닉네임 / 다시 호출 | FR-9 |
| 43 | 닉네임 캐시 | 10분 안 두 번째 스냅샷 / core가 돌려주지 않은 사용자 | core 호출 0회 / 「없음」도 10분 안 재호출 0회 | FR-9 |
| 43c | 이전 값 사용 | 20분 전에 조회한 방장, core 시간 초과 / 70분 전에 조회한 방장(키 만료), core 시간 초과 / 20분 전 값이 있고 core 정상 | 이전 닉네임·200 / 닉네임 null·200 / core 호출 1회, 새 값으로 갈아씀·키 TTL 1시간 다시 | FR-9 |
| 44 | 동기화 상태 | R1(대체 5화 일시정지) / 새 방 / 지원 목록에서 빠진 A1의 방 | `sync` 채움(`sync.episode` = `{4131, 2, 5}`, `guideAvailable` 칸 없음) / null / `anime.cowatchTitleId` 17 유지, `animeId`·`title`의 `ko`·`en`·`coverAssetUrl`·`bannerAssetUrl` null, 회차는 `cowatchEpisodeId`만이고 `season`·`episode` null | FR-8 |
| 45 | 방 단위 복구 | Redis 비운 뒤 U1이 R1 단건 | 200. 참여자 = 강퇴 안 된 참여 행, 강퇴 set = `kicked_at` 행, 입장 순서 = 강퇴 안 된 행의 `joined_at`, `hostVersion` = RDS, 요약 현재 회차 = 동기화 상태의 회차, 여덟 필터 집합(시청자 0)·작품 집계 복구, `yris.room.restored` +1 | FR-8, ARCH §6 D-8 |
| 46 | 동시 복구 | Redis 비운 뒤 R1 요청 10건 동시 | 전부 200, 복구 스크립트 `RESTORED` 정확히 1회, `yris.room.restored` +1, 참여자 set은 45와 같음 | NFR-1, ARCH §6 D-8 |
| 47 | 동기화 없는 복구 | 동기화 상태 없는 방 복구 | 요약 현재 회차 = 시작 회차 | FR-8 |
| 48 | 복구 후 강퇴 유지 | Redis 비운 뒤 U4 입장 | 403 `kicked` | FR-2, SD-3 |
| 49 | 끝난 방 복구 안 함 | Redis 비운 뒤 R3 입장 | 409 `room-ended`, Redis 쓰기 없음 | ARCH §6 D-11 |
| 50 | 권한 조회 | R1: U1·U2·U4 / R3·없는 방 | `isMember` T·T·F, `isHost` T·F·F, `hostVersion` 0 / `isMember`·`isHost` F·F, `hostVersion` → `room-ended`·`room-not-found` | FR-8 |
| 51 | requireMember | 비참여 / U4 / R3 / 없는 방 | `not-a-member` / `kicked` / `room-ended` / `room-not-found` | FR-8 |
| 52 | requireHost | 비방장 U2 / 기대 버전 0·현재 1 | `not-host` / 409 `host-version-stale`, `currentHostVersion` 1 | FR-8 |
| 53 | find | R3 1시간 뒤 / 25시간 뒤 / 없는 방 | `status` ENDED / empty / empty | FR-8 |
| 53a | 감사 일괄 조회 | `RoomAudit.check(R1, {U1, U4, U5})` / Redis 비운 뒤 같은 호출 / R3(끝난 방) | `LIVE`·kicked {U4}·nonMembers {U5}, Redis 호출 1회 / `ABSENT`·두 목록 빈 값, Redis 쓰기 없음(복구 안 함) / `ABSENT` | FR-8 |
| 54 | 종료 | `end(R1, EMPTY_TIMEOUT)` | 반환 `true`, RDS ENDED·`end_reason`·`ended_at`, 방 키 넷·요약·여덟 필터 집합 삭제, `anime-count`의 17 −1, `RoomEnded` 1회(`endedNow` true) | FR-8, ARCH §6 D-12 |
| 55 | 종료 재호출 | 54 뒤 다른 사유로 다시 / RDS를 끝낸 뒤 종료 스크립트가 실패한 방에 다시 | 성공·반환 `false`, RDS 불변, 작품 집계 더 내리지 않음, `RoomEnded` 재발행(사유는 첫 호출의 RDS `end_reason`, `endedNow` false) / 반환 `true`, RDS 불변, `RoomEnded`(`endedNow` true) | ARCH §6 D-12 |
| 56 | 종료 오류 | 없는 방 / 모르는 사유 | `room-not-found` / `IllegalArgumentException`(허용 사유: `EPISODE_COMPLETED`·`EMPTY_TIMEOUT`·`RESET` — 방장 후보가 없으면 253이 위임을 보류하고 빈 방으로 끝낸다) | FR-8 |
| 57 | 방장 교체 | `changeHost(R1, U2, GRACE_EXPIRED, 0)` | RDS `host_uid` U2·버전 1, Redis 같음, `HostChanged(hostVersion=1)` 1회, 반환 `CHANGED`·(U2, 1) | FR-8 |
| 58 | 교체 재호출 | 57 뒤 같은 대상·기대 버전 0 / 57의 RDS 커밋 뒤 스크립트 실패 주입 후 같은 인자로 재호출 | `SAME`·`HostChanged(U2, 1)` 재발행, 반환 `SAME`·(U2, 1) / `CHANGED`로 Redis U2·버전 1, `HostChanged(U2, 1)`, 반환 `CHANGED`·(U2, 1), RDS 버전 1 유지 | ARCH §6 D-12 |
| 58a | 교체 스크립트 시간 초과 | 스크립트는 Redis에 반영된 뒤 클라이언트에 `QueryTimeoutException` 1회 주입하고 `changeHost(R1, U2, GRACE_EXPIRED, 0)` / 스크립트 실행 전에 같은 예외 1회 주입 / 첫 경우에 시간 초과 직후 다시 읽기도 실패 주입 | 반환 `CHANGED`·(U2, 1), RDS·Redis 방장·버전 = (U2, 1), `HostChanged(U2, 1)` 1회 / `QueryTimeoutException`, Redis 방장 U1, `HostChanged` 0 / `QueryTimeoutException`(다시 읽기 예외가 덧붙음), `HostChanged` 0 | NFR-1, ARCH §6 D-12 |
| 59 | 교체 거절 | 비참여·강퇴 대상 / 끝난 방 / 없는 방 | `not-a-member`(RDS 불변) / `room-ended` / `room-not-found` | FR-8 |
| 60 | 교체 중 Redis 없음 | Redis 비운 뒤 `changeHost(R1, U2, GRACE_EXPIRED, 0)` | 복구 후 교체, Redis 방장·버전 = RDS | FR-8, ARCH §6 D-8 |
| 61 | 종료·교체 동시 | `end`와 `changeHost` 동시 | RDS `ENDED`·사유 불변, Redis 방 키 없음 | NFR-1, ARCH §6 D-12 |
| 62 | 교체 2건 동시 | U2·U3 교체 동시(둘 다 기대 버전 0). 스크립트 순서를 두 가지로 주입 — 이긴 호출이 먼저 / 진 호출이 먼저 | 두 순서 모두: 한 호출만 RDS를 바꿔 버전 1, 이긴 호출은 반환 `CHANGED`·(자기 대상, 1), 진 호출은 반환 방장이 이긴 대상·버전 1(결과 종류는 순서에 따라 `CHANGED`나 `SAME`), 반환 방장이 자기 대상이면서 `CHANGED`인 호출은 정확히 하나, Redis 방장·버전 = RDS | NFR-1, ARCH §6 D-12 |
| 62a | 기대 버전 어긋남 | 방장 (U2, 1)인 R1에 `changeHost(R1, U3, GRACE_EXPIRED, 0)` | RDS·Redis 불변(U2·1), 반환 `SAME`·(U2, 1), `HostChanged(U2, 1)` 재발행 | NFR-1, ARCH §6 D-12 |
| 62b | 교체 커밋 뒤 대상 강퇴 | RDS 방장 (U2, 1)이고 U2는 강퇴됨, Redis 방장 (U1, 0)인 R1에 `changeHost(R1, U3, GRACE_EXPIRED, 0)` | 반환 `CHANGED`·(U3, 2), RDS·Redis 방장·버전 = (U3, 2), `HostChanged(U3, 2)` 1회 | NFR-1, ARCH §6 D-12 |
| 62d | 다른 방 방장에게 교체 | U2가 방장인 LIVE 방 R2가 있고 `changeHostUnlessHostingElsewhere(R1, U2, GRACE_EXPIRED, 0)` / R2가 `ENDED` / R2가 LIVE인 채 `changeHost(R1, U2, GRACE_EXPIRED, 0)` | RDS·Redis 불변(U1·0), `HostChanged` 0, 반환 `HOST_ELSEWHERE`(null, −1) / 반환 `CHANGED`·(U2, 1) / 반환 `CHANGED`·(U2, 1), U2가 방장인 LIVE 방 2, 이어서 U2 생성 409 `host-room-limit-reached` | FR-8, ARCH §6 D-5 |
| 62e | 두 방에서 같은 대상 동시 교체 | R1(방장 U1)·R2(방장 U4)에 `changeHostUnlessHostingElsewhere(…, U2, …, 0)`를 `CountDownLatch`로 동시에 | 한 방만 `CHANGED`·(U2, 1), 다른 방은 `HOST_ELSEWHERE`·불변. U2가 방장인 LIVE 방 정확히 1 | NFR-1, ARCH §6 D-5 |
| 62g | RDS 정렬 | RDS (U2, 1)·Redis (U1, 0)에 `alignHostIfAhead(R1, 0)` / RDS (U1, 0) / RDS 방장 U3 강퇴 / 끝난 방 | `CHANGED`·(U2, 1)·`HostChanged` 1회 / 빈 값·스크립트 0 / 빈 값·사건 0 / `room-ended` | FR-8, NFR-1 |
| 62f | 후보 가리기 | R2 방장 U2(LIVE)·R3 방장 U3(`ENDED`)·R1 방장 U1에서 `hostsElsewhere(R1, [U1, U2, U3, U5])` / 빈 목록 | {U2} / 빈 집합, 쿼리 0 | FR-8, ARCH §6 D-5 |
| 62c | 보정 UPDATE도 0행 | 62b 조건에서 두 번째 조건부 UPDATE 직전에 다른 `changeHost(R1, U4, …)`가 (U4, 2)를 커밋하도록 주입 / 같은 주입 뒤 U4 강퇴 | 조건부 UPDATE는 두 번뿐, RDS·Redis 방장·버전 = (U4, 2), 반환 방장 U4 / 스크립트 `NOT_MEMBER` → `not-a-member`, 세 번째 UPDATE 없음 | NFR-1, ARCH §6 D-12 |
| 63 | 복구 중 종료 | 복구의 RDS 읽기 뒤 `end` 주입 | Redis 방 키 없음, 뒤이은 입장 409 `room-ended`, `RoomJoined` 0 | NFR-1, ARCH §6 D-8 |
| 64 | 복구 중 교체 | 복구의 RDS 읽기 뒤 `changeHost` 주입 | Redis 방장·버전 = RDS | NFR-1, ARCH §6 D-8 |
| 64a | 입장 기록이 늦게 도착 | `joined_at`이 더 늦은 참여 행(강퇴 기록이 먼저 만든 행)이 있는 상태에서 `RoomJoined` 반영 | `joined_at` = 입장 시각(더 이른 값), `kicked_at`·`kicked_by` 불변 | FR-10, ARCH §6 D-6 |
| 65 | 기록 재시도 | 참여 행 쓰기 첫 2회 실패 | 세 번째에 행 1, 보류 목록 비어 있음 | FR-10, ARCH §6 D-6 |
| 66 | 보류 목록 | 재시도 소진 / 반영 작업 중 RDS 쓰기 직전 중단 주입 / RDS 쿼리 실패 중 반영 작업 / RDS 연결 불가 중 반영 작업 | 보류 목록 1건, `yris.room.record.failed` +1, 30초 작업 뒤 행 1·목록 0 / 목록 유지(쓰는 순간에도 항목이 목록에 있다) / 목록 길이 불변, RDS 시도는 시작 때 길이만큼만 / 목록 길이 불변, 첫 항목에서 회차를 끊어 RDS 시도 1회 | FR-10, NFR-4 |
| 66a | 기록 종류 분기 | 테스트 전용 종류 `TEST`의 작성기를 등록하고 그 기록 제출 — 첫 2회 실패 / 재시도 소진 뒤 30초 작업 / 종료 드레인 중 대기 | 세 번째에 그 작성기로 반영 / 보류 항목 `{type: "TEST", …}`이 그 작성기로 반영·목록 0 / 보류 목록에 같은 항목, 유실 0 | FR-10, ARCH §6 D-6 |
| 66b | 모르는 종류 | 등록된 작성기가 없는 `type`의 보류 항목 1건 + `JOIN` 항목 1건 | 30초 작업 뒤 `JOIN`만 반영·목록에서 삭제, 모르는 항목은 목록에 남고 ERROR 로그 | FR-10 |
| 67 | 실행기 거절 | 기록 실행기 대기열 포화로 제출 거절 | 보류 목록 1건, 유실 0 | FR-10, ARCH §6 D-6 |
| 68 | 방 행 없는 기록 | 없는 `room_uid`의 `RoomJoined` | ERROR 로그 후 버림, 보류 목록 0 | FR-10 |
| 69 | 종료 중 기록 | 실제 Redis 컨테이너 위, 기록 스레드 1개·쓰기 1건당 8초 지연 주입, 대기열 5건 두고 `context.close()` | 20초 안 2건 처리, 나머지 3건 보류 목록, 유실 0. WARN 한 줄 `room.record.drain` — 넘긴 3건·`JOIN` 3건, 사용자·방 ID 없음 | ARCH §6 D-6 |
| 70 | 리스너 예외 격리 | `RoomCreated` 리스너가 예외 | 생성 200, 다음 리스너 실행, ERROR 로그 | FR-8 |
| 71 | core 토큰 통과 | core와 같은 시크릿의 액세스 토큰 벡터 | 인증 성공 | FR-11, ARCH §7 |
| 72 | 리프레시 토큰 거부 | core 리프레시 토큰(`jti`) | 401 | FR-11, ARCH §6 D-13 |
| 73 | 가입 티켓 거부 | `purpose` 클레임 토큰 | 401 | FR-11, ARCH §6 D-13 |
| 74 | 토큰 위반 | 만료 / 다른 서명 / `sub`가 UUID 아님 | 401 | FR-11 |
| 75 | CORS | `Origin: https://yris.live` 사전 요청(GET·POST·PUT) / 다른 origin | 허용·`Access-Control-Allow-Credentials` 없음 / 거부 | FR-11 |
| 76 | 구조 룰 | ArchUnit 구조 8종·스타일 2종·판정 묶음 2종 | 통과 | ARCH §3 |
| 77 | 헬스 | `/actuator/health` / Redis 컨테이너 정지 뒤, DB 컨테이너 정지 뒤 같은 경로 / 다른 actuator 경로 | 200 `UP` / 200 `UP`(Redis·DB 상태가 헬스에 들어가지 않음) / 404 | ARCH §3 |
| 77a | DB 대기 상한 | 다른 연결이 `LOCK TABLE room IN ACCESS EXCLUSIVE MODE`를 잡은 채로 복구 조회(JPA)·방장 교체 조건부 UPDATE(`JdbcClient`) / 연결 풀을 모두 붙잡은 채로 요청 / DB 컨테이너를 일시 정지한 채(응답 없음) 복구 조회 | 각각 약 2초 뒤 쿼리 시간 초과 예외(`QueryTimeoutException` 계열) / 약 3초 뒤 연결 대기 실패(`CannotGetJdbcConnectionException` — 253 구독 처리는 이것을 순간 장애로 보고 재시도한다) / 약 5초 뒤 실패(소켓 읽기 제한 — 요청 스레드가 무기한 묶이지 않는다) | NFR-1 |
| 78 | 대체 프로파일 | `stub`: 토큰 발급 → R1 단건, `/stub/rooms/R1/end`, `/stub/reset` / 기본 프로파일 기동(B 구현 전은 기본 빈 `FixedCatalogClient`, B 구현 뒤는 실제 구현)·`/stub/**` | 200(복구 경로)·`RoomEnded`·열린 방 전부 `RESET` 종료 뒤 R1·R3 처음 상태 / 기동 성공·404 | FR-8, 계약 9-1 |
| 79 | 로그 반출 | 생성·입장 판정 로그 | `room.create`·`room.join` 한 줄, 방제·코드·토큰 값 없음 | SC-1, SC-2, NFR-2 |
| 80 | 시청자 수 갱신 | R1(공개, A1)에 `update(R1, 3)` | `viewers:all`·`viewers:public`·`viewers:anime:17`·`viewers:anime:17:public` 점수 = 3 × 10^7 + (`lobbySeq` mod 10^7), 생성 집합 불변, 단건 `viewerCount` 3 | ARCH §6 D-2 |
| 81 | 끝난 방 시청자 수 | R1 종료 뒤 `update(R1, 2)` | 성공, 어느 집합에도 R1 없음 | ARCH §6 D-2, D-11 |
| 82 | 점수 동률 없음 | 같은 ms에 만든 두 방 / 시청자 수가 같은 두 방 | 생성 점수가 서로 다름 / 시청자 점수가 서로 다름 | ARCH §6 D-2 |
| 83 | 요청 본문 타입 엄격 | 생성 본문 `cowatchTitleId` `17.5` / `1.7e1` / `"17"` / `startCowatchEpisodeId` `4127.5` / `title` 숫자 `123` / `title` 불리언 `true` / R1 입장 본문 `joinCode` 숫자 `123456` / 모든 칸이 정상 타입인 생성 | 앞의 일곱 가지 모두 400 `invalid-request`, `detail`에 필드 이름만(값 없음), RDS·Redis 쓰기 없음 / 200 | FR-1, FR-2 |
| 84 | core 차단 셈 | core 호출 연속 2번 실패(시간 초과 1·연결 거부 뒤 재시도도 거부 1) 뒤 캐시에 없는 사용자 해소 / 이어서 3번째 실패 뒤 해소 / 실패·실패·성공·실패·실패 뒤 해소 / 차단 30초가 끝난 뒤 첫 호출 실패, 다음 해소 | core 호출함(차단 없음), 실패한 두 호출의 사용자만 이전 값·null / 이후 29초 core 호출 0 / core 호출함(성공이 셈을 0으로) / core 호출함(차단 시작에 셈 0 — 셈 1) | FR-9 |
| 85 | 닉네임 캐시 해석 불가 | R1 방장 캐시 값을 JSON 아님(`{broken`)·`fetchedAt` 없는 JSON으로 둔 뒤 R1 단건 / 해소기에 깨진 값 1명 + 정상 캐시 2명 / core 차단 중 깨진 값 R1 단건 / 해소기 안 캐시 쓰기 예외 주입 | 200, core 호출 1회로 방장 닉네임 채움·캐시 값 덮어씀(키 TTL 1시간), WARN 한 줄(개수 1, 사용자 ID 없음) / 정상 2명은 캐시 값, 깨진 1명만 core 조회 / 200, 방장 닉네임 null / 200, 받은 닉네임은 그대로 채움 | FR-9 |
| 86 | 쿼리 해석 실패 | `GET /v1/visitors/rooms?title=%EC%A7%84CANARY%zz` / `?cursor=%GG` / 단건 `GET /v1/rooms/R1?x=%zz`(파라미터를 읽지 않는 경로) | 400 `invalid-request`, 앱 로그에 `CANARY`·파라미터 이름 없음(예외 클래스 이름만) / 400 같음 / 200 | FR-4, SD-9 |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- `V1__create_room.sql` — 열은 ARCH §4.1을 따르고, `room`의 작품·회차 열 `cowatch_title_id`·`start_cowatch_episode_id`·`end_cowatch_episode_id`는 BIGINT NOT NULL(같이보기 작품·회차 논리 참조)이다. 이은 우리 작품 ID는 열로 두지 않는다 — 스냅샷은 매번 `CatalogClient`로 받고, 요약 JSON은 생성·복구 때 받은 값을 담는다. `title`은 `VARCHAR(50)`, 열거형은 문자열이고 허용값은 앱이 검사한다(값 목록 CHECK 없음 — `backend/conventions.md`).

  | 테이블 | 제약·인덱스 |
  |---|---|
  | `room` | `uk_room_room_uid` · `ck_room_ended`(`status='ENDED'` ⇔ `ended_at`·`end_reason` NOT NULL) · `ck_room_join_code`(`visibility='PRIVATE'` ⇔ `join_code_hash` NOT NULL) · `idx_room_live (id) WHERE status='LIVE'` · `idx_room_created_by (created_by, created_at DESC)` · `idx_room_live_host (host_uid) WHERE status='LIVE'`(뒤 마이그레이션 `V<머지 시점 최대 + 1>__create_room_live_host_index.sql` — UNIQUE 아님, ARCH §6 D-5) |
  | `room_participation` | `fk_room_participation_room`(RESTRICT) · `uk_room_participation (room_id, user_uid)` · `ck_room_participation_kick`(`kicked_at`·`kicked_by` 둘 다 NULL이거나 둘 다 NOT NULL) · `idx_room_participation_user (user_uid, joined_at DESC)` |

- 참여 기록은 `INSERT … SELECT id FROM room WHERE room_uid = ? ON CONFLICT (room_id, user_uid) DO UPDATE SET joined_at = LEAST(room_participation.joined_at, EXCLUDED.joined_at)`. 강퇴 칸은 건드리지 않는다. 방 행이 없으면 ERROR 로그 후 버린다.
- 트랜잭션 경계: 생성 = 사람 잠금 + 방장 방 수 + 방 행 + 생성자 참여 행(한 트랜잭션). 방장 교체 = 사람 잠금 + (`changeHostUnlessHostingElsewhere`면) 다른 방 방장 확인 + 조건부 UPDATE(한 트랜잭션). 참여 기록 = 한 행. Redis 스크립트·잠금 해제·이벤트 발행은 모두 커밋 뒤다.
- 종료·방장 교체는 엔티티 저장이 아니라 조건부 UPDATE 한 문장이다. 종료는 `WHERE room_uid=? AND status='LIVE'`, 교체는 `SET host_uid=?, host_version=host_version+1 … WHERE room_uid=? AND status='LIVE' AND host_uid<>? AND host_version=?(기대값) RETURNING host_version`. 0행이면 다시 읽어 없음·끝남이면 오류, LIVE면 그 행의 현재 (방장, 버전)을 쓴다. 조건부 UPDATE와 다시 읽기는 `JdbcClient`로 실행한다(core `anime/repository/AnimeSearchRepository` 선례) — JPA 수정 쿼리는 `RETURNING` 값을 받지 못하고, 다시 읽기가 JPA 캐시의 옛 값을 볼 수 있다.
- 상태 전이: 방 `LIVE → ENDED`만, 참여는 없음 → 참여(강퇴 전이는 FDH-228).

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- B: `CatalogClient`·`SyncStateProvider` 구현(그전엔 대체), `RoomCreated` 소비. 방은 작품·회차를 같이보기 ID(`cowatchTitleId`·`cowatchEpisodeId`)로 가리키고, `SupportedTitle`의 이은 `animeId`·작품명 `{ko, en}`·포스터 키 `coverAssetKey`·`bannerAssetKey`를 방 요약·스냅샷의 `anime`에 옮긴다 — 포스터는 이 서버가 주소를 붙여 싣고, 배너가 없으면 목록용 주소로 대신한다(계약 6-1·4-1). B는 core를 부르지 않고 같은 `yris_cowatch` DB를 읽으므로 조회 실패는 이 서버에서도 일반 5xx다. 복구된 방의 동기화 상태 재수립은 B 소관이라 A는 신호를 내지 않는다.
- core(FDH-262): `ids` 쉼표 구분·응답 모양을 이 문서와 맞춘다. 배포 전엔 닉네임이 null이다.
- C: 요청 본문 JSON 타입 엄격(§2 요청 본문 타입·§3.6)은 서버 공통 설정이라 C 채팅 요청에도 걸린다 — 숫자 칸에 소수·문자열, 문자열 칸에 숫자·불리언이 오면 형식 위반이다. C 채팅 명령은 타입이 고정이라 형 변환에 기대는 요청이 없다. STOMP 메시지 변환기를 직접 구성하면 공통 매퍼 빈을 넘겨야 이 규칙이 걸린다. 해소기는 예외를 던지지 않고 해소하지 못한 사용자만 결과에서 뺀다(§2 닉네임 해소).
- 253: `RoomLifecycle`·`LobbyViewerCount`·`RoomAudit` 호출(복구된 방은 시청자 0에서 다시 맞춘다), `SessionControl`·`RoomEventBus` 구현, 복구된 방의 빈 방 타이머. `changeHost`에는 유예 시작 때의 방장 버전을 기대값으로 넘기고 결과로 위임 기록 여부를 정하며, `HANDOVER` 작성기와 위임 기록 테이블을 더한다(§3.9).
- FDH-227: 요약 JSON·필터 집합·작품 집계를 읽어 로비를 만들고(작품 필터 파라미터 `cowatchTitleId`, 작품 후보 `facets.animes[]` = `{cowatchTitleId, animeId, title{ko, en}, roomCount}` — `animeId`·`title`은 `anime-title` hash 값), 요약 투영 리스너·대조 작업(복구·청소)을 더한다. 내 참여 방 목록은 `viewers:all`에 없는 방(복구 전)을 보여 주지 않는다.
- FDH-224·228: 이 문서의 스크립트·키·예외 위에 비밀번호와 강퇴를 더한다.
- 인프라(FDH-263·공통): 환경 변수 이름(§3.6), 종료 대기 90초. 에셋 주소 `YRIS_ASSET_BASE_URL`도 FDH-263 2단계가 주입하므로 cowatch는 첫 기동부터 실값으로 커버 URL을 만든다.
- B 구현 전 검증은 「단독 검증 완료」로 표기한다(계약 9-1).

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 템플릿 전환 — 패키지 `com.yris.cowatch`·`YrisCowatchApplication`, webflux·h2 제거, validation·data-redis·actuator·nimbus-jose-jwt·archunit·testcontainers 추가, `integrationTest` 소스셋·`testFixtures`(PostgreSQL·Redis 싱글턴, core 선례)  (→ARCH §3)
- [ ] 2. ArchUnit 구조 8종(룰 7·8은 접미형)·스타일 2종  (→ARCH §3)
- [ ] ✅ 체크포인트: 빈 컨텍스트 기동, 케이스 76(구조·스타일)·77
- [ ] 3. `common.exception`·`common.security`·`common.web`·`common.config`(Clock·비동기·스케줄·Redis·RestClient·이벤트 오류 처리기·요청 본문 JSON 타입 엄격)  (→FR-11)
- [ ] ✅ 체크포인트: 케이스 71~75(테스트 전용 컨트롤러로)
- [ ] 4. 계약 타입(§3.5)과 대체 구현(§3.7)  (→FR-8)
- [ ] 5. `V1` 마이그레이션·엔티티·JPA 저장소  (→FR-10)
- [ ] 6. `RoomRedisRepository`와 스크립트 8개  (→NFR-1)
- [ ] ✅ 체크포인트: 케이스 34와 스크립트 단위 테스트
- [ ] 7. 금칙어 판정기 복사  (→FR-1, SD-6)
- [ ] ✅ 체크포인트: 판정기 단위 테스트(금칙어 항목 거절·허용어 구간 통과·숫자 변환 없음), 케이스 7a·76(판정 묶음)
- [ ] 8. 생성·입장·단건·내 참여 서비스와 스냅샷 조립, 닉네임 해소기  (→FR-1, FR-2, FR-9)
- [ ] 9. `RoomRestorer`·`RoomAccessImpl`·`RoomAuditImpl`·`RoomLifecycle`·`LobbyViewerCount`  (→FR-8)
- [ ] 10. 참여 기록 리스너·재시도·보류 목록·종료 드레인(`SmartLifecycle`)·기록 종류 분기와 제출 입구(§3.9)  (→FR-10)
- [ ] 11. 컨트롤러·DTO, 대체 조작 API·고정 데이터 적재, 관측(§3.8)  (→FR-2, FR-11)
- [ ] ✅ 체크포인트: 케이스 1~86 전부(가지 번호 1a·1b·7a·22a·23a·43a·43b·43c·53a·62a·62b·62c·64a·66a·66b·77a 포함)
- [x] 12. (yris-docs) 계약 HTML 반영 — 3-4 슬러그 가산과 `anime-not-supported`·`episode-range-invalid` 422 · 4-2 생성 오류 목록 · 3-1 끝난 방·없는 방·강퇴 동작 · 3-3 리스너 예외 격리. 대체 구현 세부는 계약이 아니라 코드 주석에 둔다  (→FR-8)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 방장 교체 중 대상이 강퇴됨 → 그 호출은 `not-a-member`. 다음 후보 호출이 DB의 강퇴자 방장을 보고 DB 버전으로 한 번 더 교체해 덮는다(§2 쓰기 포트, 케이스 62b). 그 사이 Redis가 비면 강퇴자가 방장으로 복구될 수 있다 — 수용.
- 생성 잠금이 작업 중 만료됨 → 다음 요청이 새 잠금을 잡고, 앞 요청의 해제는 토큰이 달라 무시된다. 상한 검사가 겹칠 수 있으나 RDS·Redis가 10초 넘게 멈춘 장애 때뿐이라 수용.
- Redis 장애 → 생성·입장·단건·권한 조회는 5xx, 기록 보류 목록 쓰기 실패는 ERROR 로그 후 버린다(ARCH §7).
- 지원 목록에서 작품이 빠진 뒤의 열린 방 → 스냅샷은 §3.3 규칙으로 null을 채워 200. 작품 조회 자체가 실패하면(DB 장애) 5xx다.
- 종료 스크립트 실패(RDS는 `ENDED`, Redis 키 잔존) → 그동안 요청은 Redis 기준으로 열린 방처럼 답한다. `end`가 253에 오류를 돌려 재시도로 지우고, 놓치면 FDH-227 청소가 종료 1분 뒤 지운다 — 수용.
