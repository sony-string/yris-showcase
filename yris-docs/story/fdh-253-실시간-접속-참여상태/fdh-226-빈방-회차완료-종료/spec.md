# Spec: 같이보기 실시간 접속·참여 상태 — 빈 방·회차 완료 종료 (room-close)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-253-room-close |
| 도메인 | BE |
| 목적 | 빈 방 타이머 등록·빈 방 종료 처리기·회차 완료 종료·종료 알림 발행과 253 키 청소·1분 대조를 `yris-cowatch-api`에 구현하는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-253 (Approved) · ARCH-FDH-253 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-09-29 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`US-n`·`NFR-n`·`SC-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html) · 「room-core」 = [SPEC-FDH-252-room-core](../../fdh-252-방-생성-입장-권한/fdh-222-공개방-기반-서버/spec.md) · 「로비 SPEC」 = [FDH-227](../../fdh-252-방-생성-입장-권한/fdh-227-로비-목록-서버/spec.md) · 「presence」·「connection」·「host-grace」·「bridge」 = 이 스토리의 [FDH-223](../fdh-223-접속상태-시청자수/spec.md)·[FDH-221](../fdh-221-실시간-연결-기반/spec.md)·[FDH-225](../fdh-225-방장-유예-위임/spec.md)·[FDH-267](../fdh-267-서버간-브리지/spec.md) SPEC. §4 케이스 표의 `#`는 이 문서 로컬 번호다. 키·포트·사건의 정본은 ARCH §4.2·§5.2와 계약이고 여기서는 구현 수준 세부만 더한다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-api` 한 PR
  - `presence` 패키지의 room-close 클래스 — `RoomCreated` 타이머 리스너, 빈 방 처리기(presence 포트 구현), 회차 완료 리스너, `RoomEnded` 종료 알림·키 청소 리스너, 1분 대조 `PresenceReconciler`
  - 전용 실행기 `roomCloseExecutor`(빈이 아닌 실행기를 가진 수명 빈)
  - `room` 도메인 가산 조회 둘(ARCH §3 Backend 끝 — LIVE 방 목록, ID 목록의 상태)
- 도메인: BE
- 연결: PRD [FR-6, FR-7, FR-8, FR-10, NFR-1, NFR-2, NFR-3, SC-2] / Architecture [§3 Backend, §4.2, §5.2, §6 D-4·D-7·D-10·D-11·D-14·D-15·D-17, §7, §11] / 장부 [SD-4, SD-5, SD-7, SD-8, SD-14] / 계약 [3-2, 3-3, 4-4, 5-2, 6-3, 8-1, 9-1]
- 이 슬라이스 밖(경계만):

| 할 일 | 소유 |
|---|---|
| presence 키 모양과 그 키를 쓰는 Lua 전부(`ensure-timers`·방 키 청소 포함), 1초 스윕·방 처리 잠금·빈 방 재확인·원소 정리·재시도 간격, 빈 방 처리기 포트 정의 | presence |
| `ControlPublisher` 포트·`LocalControlPublisher`·종료 명령 집행(방송 뒤 그 방 구독 거두기)·봉투 레코드·로컬 세션 감사 | connection |
| 원격 서버의 종료 명령 소비 | bridge |
| 유예·위임 처리기 | host-grace |
| RDS 종료 기록·252 방 키 삭제·`RoomEnded` 발행(`RoomLifecycle.end`), 로비 대조의 복구·`end` 재호출 | room-core·로비 SPEC |
| `EpisodeCompleted` 발행(방장 끝내기·서버 러닝타임·건너뛴 링크 없는 회차) | B(FDH-233·235) |

## 2. 동작 명세 (Behavior Spec — EARS)

### 생성 직후 빈 방 타이머 (→FR-6, SD-4, ARCH §6 D-7)
- WHEN `RoomCreated`를 받으면, THE SYSTEM SHALL 발행 스레드에서 동기로 presence `ensureTimers(roomId, now = 사건 at)`를 한 번 불러 빈 방 원소를 마감 `at` + 60초로 건다. 방장도 아직 연결이 없어 유예도 같은 마감으로 걸린다(방장보다 다른 참여자가 먼저 들어와 빈 방 원소가 지워져도 방장 부재가 남지 않게).
- IF 이 호출이 예외를 던지면, THEN THE SYSTEM SHALL 예외를 삼키고 ERROR 한 줄과 지표를 남긴다(1분 대조가 맞춘다).

### 빈 방 종료 처리기 (→FR-6, FR-10, NFR-3, ARCH §6 D-4)
- WHEN presence 스윕이 방 잠금·재확인을 마친 빈 방 원소로 처리기를 부르면, THE SYSTEM SHALL `RoomLifecycle.end(roomId, EMPTY_TIMEOUT)`를 한 번 부르고 정상 반환이면 `ENDED`를 돌려준다. 반환이 `false`(방 상태를 지운 것이 다른 호출)면 `room.ended{EMPTY_TIMEOUT, already-ended}`만 센다 — 종료 성공은 종료 리스너가 기록한다(종료 기록).
- IF `end`가 `room-not-found`를 던지면, THEN THE SYSTEM SHALL presence 방 키 청소를 부른 뒤 `room.ended{EMPTY_TIMEOUT, gone}`을 세고 `ROOM_GONE`을 돌려준다.
- IF `end`가 그 밖의 예외를 던지면, THEN THE SYSTEM SHALL WARN 한 줄과 `room.ended{EMPTY_TIMEOUT, error}` 뒤 `RETRY`를 돌려준다.
- THE SYSTEM SHALL 처리기 안에서 기다리거나 재시도하지 않는다.

### 회차 완료 종료 (→FR-7, SD-5, ARCH §6 D-11)
- WHEN `EpisodeCompleted`를 받으면, THE SYSTEM SHALL `roomCloseExecutor`에서 `RoomAccess.find(roomId)`를 읽어 방이 `LIVE`이고 사건 `episode.cowatchEpisodeId`가 스냅샷 `episodeRange.end.cowatchEpisodeId`와 같을 때만 `end(roomId, EPISODE_COMPLETED)`를 부른다.
- IF 방이 없거나(끝난 지 24시간 넘은 방 포함) `ENDED`이거나 회차가 다르면, THEN THE SYSTEM SHALL 아무것도 부르지 않고 DEBUG만 남긴다.
- IF 사건의 `roomId`나 `episode`가 null이면, THEN THE SYSTEM SHALL WARN 뒤 무시한다.
- WHEN `end`가 돌아오면, THE SYSTEM SHALL `true`면 `episode-completed{matched}`를, `false`(방 상태를 지운 것이 다른 호출)면 `room.ended{EPISODE_COMPLETED, already-ended}`와 `episode-completed{ignored}`를 센다. `end`가 `room-not-found`면 `room.ended{EPISODE_COMPLETED, gone}`과 `ignored`다. 종료 성공은 종료 리스너가 기록한다(종료 기록).
- IF `find`나 `end`가 `room-not-found` 밖의 예외를 던지면, THEN THE SYSTEM SHALL 0.2초·1초·3초 뒤 처음(`find`)부터 다시 하고, 네 번 모두 실패하면 ERROR와 `room.ended{EPISODE_COMPLETED, error}`·`episode-completed{error}`를 남기고 포기한다. RDS를 끝낸 뒤 Redis에서 실패했으면 로비 대조의 끝난 방 청소(`end` 재호출)가 마무리한다.
- THE SYSTEM SHALL `syncVersion`·시즌·화 번호를 비교에 쓰지 않는다.

### 종료 알림과 253 키 청소 (→FR-8, NFR-1, ARCH §6 D-10·D-15·D-17)
- WHEN `RoomEnded`를 받으면, THE SYSTEM SHALL `roomCloseExecutor`에서 그 방 RDS 상태를 `findStatuses`로 다시 읽고, `LIVE`가 아니면 봉투(§3.3)를 한 번 만들어 `ControlPublisher.publishEnd(roomId, envelope)`로 낸 뒤 발행 결과와 무관하게 presence 방 키 청소를 부른다.
- IF 다시 읽은 상태가 `LIVE`면(대체 구현 리셋으로 같은 ID가 되살아남), THEN THE SYSTEM SHALL 발행·청소를 건너뛰고 DEBUG를 남긴다.
- IF 상태 읽기가 실패하면, THEN THE SYSTEM SHALL 발행·청소를 그대로 한다.
- IF 발행이 예외를 던지면, THEN THE SYSTEM SHALL ERROR와 지표를 남기고 다시 발행하지 않는다.
- IF 청소가 예외를 던지면, THEN THE SYSTEM SHALL ERROR와 지표를 남긴다(1분 대조가 거둔다).

### 1분 대조 (→FR-6, FR-8, NFR-2, ARCH §6 D-7)
- WHILE 서버가 떠 있으면, THE SYSTEM SHALL 60초 간격(첫 실행은 기동 30초 뒤)으로 대조 잠금을 잡은 서버 한 대만 §3.4 순서로 대조한다.
- THE SYSTEM SHALL RDS에서 `LIVE`로 보이는 방의 253 키를 어떤 단계에서도 지우지 않고, 청소 직전 그 방 하나의 RDS 상태를 다시 읽어 여전히 `ENDED`·행 없음일 때만 지운다.
- WHEN RDS `LIVE`이고 생성 10초가 지난 방이면, THE SYSTEM SHALL 먼저 presence `removeOrphanConns(roomId, now)`로 생존 집합에 없는 서버의 (방, 연결) 쌍을 지우고, 이어 `ensureTimers`를 부르고, 252 방 상태가 있으면 돌려받은 시청자 수로 `LobbyViewerCount.update`를 비교 없이 부른다. 종료 중인 서버가 자기 정리 뒤에 남긴 쌍은 어느 서버의 스윕도 보지 않으므로, 두면 접속이 남은 것처럼 보여 빈 방·유예가 걸리지 않는다(ARCH §4.2 불변식 — `conns`의 서버는 생존 집합에 있거나 정리된다).
- IF 한 방의 처리가 실패하면, THEN THE SYSTEM SHALL 그 방만 건너뛰고 나머지를 계속한다.
- THE SYSTEM SHALL 대조에서 `end`를 부르거나 `RoomEnded`를 내지 않는다.

### 종료 기록 (→FR-10, SD-8)
- THE SYSTEM SHALL 종료 사유·시각을 252 `end`가 쓰는 `room.end_reason`·`ended_at`에만 남기고 253 테이블에 종료를 쓰지 않는다.
- WHEN `RoomEnded.endedNow`가 `true`인 사건을 받으면, THE SYSTEM SHALL 종료 리스너가 실행기에 넘기기 전 발행 스레드에서 INFO `room.close`와 `room.ended{사건 reason, ok}`를 한 번 남긴다 — 사유는 RDS에 남은 첫 종료 사유다. 호출처(빈 방·회차 완료·로비 대조의 끝난 방 청소·대체 구현 `RESET`)와 무관하게 한 방에 한 건이고, 실행기가 일을 받지 못해도 빠지지 않는다. 빈 방·회차 완료 처리기는 자기 결과(`matched`·`already-ended`·`error`·`gone`)만 센다.
- THE SYSTEM SHALL 다음 경우의 종료 성공은 기록하지 않는다(두 번 세는 대신 빠뜨리는 쪽을 받아들인다): 종료 스크립트는 돌았는데 응답만 시간 초과로 잃고 다시 부른 경우, 끝낼 때 252 방 상태가 이미 없던 방, 로비 대조의 복구(`RoomRestorer`)가 방 상태를 되살리는 사이에 끝나 복구 직후 정리가 종료 스크립트를 직접 돌린 방 — 어느 사건도 `endedNow`가 `true`가 아니다.

### 대체 구현 (→계약 9-1)
- THE SYSTEM SHALL `stub` 프로파일에서도 같은 규칙을 적용한다 — 고정 방 R1·R2도 빈 방 60초로 끝나고 `POST /stub/reset`이 처음 상태로 되살린다. 대체 전용 분기는 없다.
- WHEN `POST /stub/reset`이 열린 방을 `RESET`으로 끝내면, THE SYSTEM SHALL 고정 방 행을 다시 넣기 전에 `roomCloseExecutor`가 빌 때까지 최대 5초 기다린다(넘으면 WARN을 남기고 진행) — `RoomEnded` 리스너가 다시 넣은 `LIVE` 행을 읽고 종료 알림·키 청소를 건너뛰지 않게 한다(room-core 기록 실행기 대기와 같은 자리).

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 클래스 배치

| 클래스 | 위치 | 역할 |
|---|---|---|
| `RoomTimerListener` | `presence.service` | `RoomCreated` 동기 리스너 |
| `EmptyRoomCloser` | `presence.service` | 빈 방 처리기 포트 구현(스프링 빈 — presence 기본 빈을 대체) |
| `EpisodeCompletionListener` | `presence.service` | `@EventListener` — 받은 사건을 `roomCloseExecutor`에 넘긴다 |
| `RoomEndedListener` | `presence.service` | 같은 실행기 |
| `PresenceReconciler` | `presence.service` | 1분 대조 |
| `RoomCloseExecutor` | `presence.service` | 빈이 아닌 실행기를 가진 수명 빈(`SmartLifecycle`, 재시작 가능) — §3.5 |
| `RoomQueryService.listLiveRooms()` · `findStatuses(Collection<String> roomIds)` | `room.service` | 결과 `LiveRoomResult(String roomId, Instant createdAt)` · `RoomStatusResult(String roomId, String status)`(`room.dto.interdomain.result`, 행 없는 ID는 결과에서 빠짐). SQL은 `room.repository`의 `JdbcClient` — 로비 대조가 같은 SQL을 이미 두면 그 메서드를 쓴다 |

`findStatuses`는 방 ID 형식(`r_` + 16진 32자)이 아닌 값을 조회에서 빼고(결과에 없음 = 행 없음), 500개씩 나눠 `uk_room_room_uid` `IN` 조회한다. `listLiveRooms`는 부분 인덱스 `idx_room_live`를 탄다. 둘 다 읽기 전용이고 트랜잭션을 열지 않는다.

### 3.2 presence에 기대는 호출

이름·시그니처는 presence SPEC이 정본이고, 이 슬라이스는 아래 동작에 기댄다.

| 호출 | 기대 동작 |
|---|---|
| 빈 방 처리기 포트 | 입력 `roomId`, 결과 `ENDED`·`ROOM_GONE`·`RETRY`. presence가 `ENDED`면 그 방의 `empty:`·`grace:`·`vc:` 원소를 지우고, `ROOM_GONE`이면 원소를 지우고, `RETRY`면 원소를 지금 + 5초로 옮긴다 |
| `ensureTimers(roomId, now)` | 252 방 상태가 없으면 `ABSENT`(쓰기 없음). 있으면 색인에 넣고, 접속 0·빈 방 원소 없음일 때 빈 방 원소(now + 60초)를 건다. 방장 연결이 0이고 `host-grace`(유예·보류)가 없으면 유예(now + 60초)를 건다 — 빈 방 원소 유무와 무관(ARCH §6 D-7). 방장 연결이 있거나 `host-grace`의 방장·버전이 현재와 다르면 유예를 지운다. 반환: `EnsureResult`(`roomAbsent`, 빈 방 걸음 `emptyStarted`, 유예 걸음 `graceStarted`, 시청자 수 `viewerCount`) |
| `purgeRoom(roomId)` | 252 방 상태 hash가 있으면 `SKIPPED`. 없으면 방 단위 키(`users`·`conns`·`host-grace`·`published`·`member-version`), 타이머 세 원소, 색인 원소, `conns`가 가리키는 서버별 색인의 (방, 연결) 쌍을 지우고 `PURGED`. 잠금 키는 남긴다 |
| `removeOrphanConns(roomId, now)` (스크립트 `orphan-conns`) | 252 방 상태가 없으면 `ABSENT`(쓰기 없음). 있으면 `conns` 값의 instanceId가 생존 집합 `instances`에 점수가 없는 쌍에만 `remove` 규칙(마감 = now + 60초)을 적용하고 서버별 색인에서도 뺀다. 점수가 있으면 오래됐어도 두고 `dead-instance`에 맡긴다. 반환: `OrphanResult`(`roomAbsent`, 지운 쌍 수 `removed`) |
| `roomIndex()` | 색인 `cowatch:presence:rooms` 전체 |

### 3.3 `room.ended` 봉투

`RoomEndedEnvelope`(connection 정의)를 리스너가 한 번 만든다. `eventId` = `e_` + UUID v7의 하이픈 없는 소문자 32자(room-core와 같은 발급기, 주입 `Clock`), `roomId`, `at` = 사건 `at`, `payload.reason` = 사건 `reason` 그대로(`EMPTY_TIMEOUT`·`EPISODE_COMPLETED`·`RESET`). 모든 서버가 이 `eventId`로 방송한다. 계약 4-4 봉투 모양은 바꾸지 않는다.

### 3.4 1분 대조 순서

1. 잠금 `cowatch:presence:reconcile-lock` `SET NX PX 60000`(소유 토큰, TTL = 대조 주기). 못 잡으면 끝. 성공한 회차는 잠금을 풀지 않고 TTL로 흘려보낸다 — 서버마다 60초 주기가 따로 돌므로, 끝나자마자 풀면 N대면 60초에 N번 대조한다. 실패한 회차만 room-core `lock-release`로 풀어 다음 서버가 곧바로 이어받게 한다. 연장 장치 없음 — 잠금이 만료돼 겹쳐도 모든 쓰기가 조건부다. 방 하나의 예외는 그 방만 ERROR로 남기고 나머지 방은 계속한다.
2. ① 색인 전체 → ② `listLiveRooms()` → ③ ①에 있고 ②에 없는 ID만 `findStatuses`.
3. 청소 — ③에서 `ENDED`이거나 결과에 없는 방마다 `findStatuses(그 ID)`로 다시 읽어 여전히 그렇다면 `purgeRoom`. `SKIPPED`(252 방 상태가 남은 끝난 방)는 DEBUG로 두고 로비 대조의 `end` 재호출이 `RoomEnded`로 거두게 한다.
4. 불변식 — ②의 방 중 `createdAt < now − 10초`마다 `removeOrphanConns(roomId, now)` → `ensureTimers(roomId, now)` 순서. 쌍 정리를 먼저 해야 지운 쌍으로 접속 0이 된 방에 같은 회차에서 빈 방 원소가 걸린다. `ABSENT`면 건너뛴다(252 복구 전 — 로비 대조가 복구한 뒤 다음 회차). 아니면 `LobbyViewerCount.update(roomId, 돌려받은 시청자 수)`(로비에 없는 방은 252가 무동작).
5. INFO 한 줄. 잠금은 풀지 않는다(1번).

### 3.5 스레드·실행기

- `RoomCreated`: 생성 요청 스레드에서 동기 — 응답 전에 끝나 첫 SUBSCRIBE보다 앞선다.
- 빈 방 처리기: presence 스윕 스레드(방 처리 잠금 안). `RoomEnded`가 실행기로 넘어가므로 처리기 소요는 `end` 한 번이다.
- `roomCloseExecutor`: 실행기 빈을 두지 않는다 — 실행기 빈이 생기면 Boot 기본 작업 실행기가 물러나고 `@Async` 기본값이 바뀐다(room-core 기록 실행기와 같은 방식). 수명 빈이 `start()`에서 만들고 `stop()`에서 닫는 `ThreadPoolExecutor` core = max = 2, 대기열 1,000, 스레드 이름 `room-close-`. 거절은 직접 만든 `RejectedExecutionHandler`가 작업을 버리고 WARN과 지표만 남긴다(발행자에게 예외 없음). 종료 때 대기 작업을 기다리지 않는다 — 빠진 알림·청소는 감사와 대조가 거둔다. 회차 완료 재시도의 대기는 이 스레드에서 잔다(252 기록 재시도와 같은 방식).
- 대조: 대조기가 가진 전용 단일 스레드(빈 아님, 로비 대조와 같은 방식)에서 1분 고정 지연으로 돈다. 공용 스케줄러에 두지 않는다 — `@EnableWebSocketMessageBroker`가 켜지면 `@Scheduled`가 스프링 STOMP의 `MessageBroker-` 스케줄러로 가서 주기 작업이 한 스케줄러에 섞이고, DB 장애 때 대조가 다른 주기 작업을 밀어낸다. 풀 배치는 ARCH §3 「서버 스레드 구성 — 벌크헤드」 표. 테스트는 끄고 `reconcileOnce()`를 직접 부른다.
- Redis 호출은 room-core의 명령 시간 제한(500ms)을, RDS 호출(`end`·`find`·가산 조회 둘)은 room-core §3.6의 커넥션 풀 연결 대기 3초·쿼리 시간 제한 2초를 따른다. 장애 때 스윕·대조·실행기 스레드가 호출 하나에 몇 초 넘게 묶이지 않는다.

### 3.6 설정

| 키 | 값 |
|---|---|
| `yris.presence.reconcile.enabled` | true(테스트 false) |
| `yris.presence.reconcile.interval` · `initial-delay` | 60초 · 30초(로비 대조 첫 실행 약 5초가 고정·복구 방의 252 상태를 먼저 채우게) |
| `yris.presence.reconcile.lock-ttl` · `new-room-grace` · `status-batch` | 60초 · 10초 · 500 |
| `yris.presence.room-close.executor.pool-size` · `queue-capacity` | 2 · 1,000 |
| `yris.presence.episode-completed.retry-delays` | 200ms, 1s, 3s |

빈 방 60초는 presence 설정(SD-4 값)을 쓴다.

### 3.7 관측

- 로그: 종료 성공 INFO 한 줄 `room.close`(`roomId`·`reason` = RDS 종료 사유) — `endedNow` 사건에서 종료 리스너가 한 번 · 대조 INFO 한 줄 `room.close.reconcile`(청소·죽은 서버 쌍 정리·빈 방 걸기·유예 걸기·로비 갱신·실패 수, 걸린 ms) · 회차 불일치·끝난 방 무시 DEBUG · 처리기 `end` 실패 WARN · 발행·청소·재시도 포기·`RoomCreated` 실패 ERROR. 사용자 식별 값은 싣지 않는다(roomId만 — SD-8).
- 지표:
  - `yris.presence.room.ended` — 태그 `reason`(EMPTY_TIMEOUT·EPISODE_COMPLETED·RESET), `result`(ok·already-ended·gone·error). `ok`는 `endedNow` 사건에서 종료 리스너가 RDS 사유로 한 번 센다. 나머지는 빈 방·회차 완료 처리기가 자기 사유로 센다(`already-ended` = 방 상태를 지운 것이 다른 호출)
  - `yris.presence.room-ended.publish.failed` · `yris.presence.room-ended.purge.failed`
  - `yris.presence.reconcile.fixed` — 태그 `kind`(purged·orphan-cleaned·empty-armed·grace-armed), 단위 방
  - `yris.presence.episode-completed` — 태그 `result`(matched·ignored·error)
  - `yris.presence.room-close.rejected` — 태그 `event`
  - `yris.presence.room-created.timer.failed`
- 앱 지표의 운영 반출 경로는 아직 없다 — 코드에 두고 테스트·로컬에서 확인한다.

### 3.8 테스트 방법

- 통합(`integrationTest` 소스셋): room-core `testFixtures`의 PostgreSQL·Redis 싱글턴, 이동 가능한 `Clock`, 스케줄 끔 → presence 스윕 한 틱과 `reconcileOnce()`를 직접 부른다. 제어 발행은 `LocalControlPublisher`(서버 한 대). `EpisodeCompleted`는 `ApplicationEventPublisher`로 직접 발행한다. 서버 두 대는 presence SPEC의 방식(instanceId가 다른 서비스 묶음 둘)을 쓴다. 경합은 `CountDownLatch`로 지점을 끼운다.
- 단위: 처리기·리스너·대조를 Mockito로 — `RoomLifecycle`·`RoomAccess`·`ControlPublisher`·presence 서비스 mock.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

시각 t0 = 12:00:00. 방 R의 회차 범위는 A1 4127~4138(계약 8-1, room-core §3.7 고정 ID).

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 생성 직후 빈 방 종료 | U1이 R 생성(t0), 아무도 구독 안 함 | t0+60초 스윕: `end(R, EMPTY_TIMEOUT)` 1회, RDS `ENDED`·`end_reason` EMPTY_TIMEOUT·`ended_at`, 종료 명령 1회(reason EMPTY_TIMEOUT), presence 키·색인·타이머 원소 0 | FR-6, FR-10, SD-4 |
| 2 | 생성 마감 = 사건 시각 | `RoomCreated.at` = t0, 리스너가 t0+0.3초에 실행 | `empty:R`·`grace:R` 모두 점수 t0+60,000ms, `host-grace`={U1, 방장 버전} | FR-6 |
| 3 | `RoomCreated` 두 번 | 생성 스크립트 `EXISTS` 경로로 같은 방 `RoomCreated` 재발행(t0+1초) | `empty:R` 하나, 점수 t0+60,000ms 유지 | FR-6, NFR-3 |
| 4 | 생성 뒤 첫 접속 취소 | 생성 t0 | t0+30초 방장 U1 구독 → `empty:R`·`grace:R` 없음, t0+61초 스윕 뒤 LIVE | FR-6 |
| 5 | 마지막 이탈 뒤 60초 | U1·U2 접속, U2 끊김 t1, U1 끊김 t2 | t2+59초 스윕 LIVE, t2+60초 스윕 `end` 1회 | FR-6 |
| 6 | 마감 직전 재접속 | 접속 0, 마감 t+60초 | t+59.5초 U2 구독 → 다음 스윕 `end` 0회, `empty:R` 없음 | FR-6 |
| 7 | 동시 만료 | 방장 U1이 마지막 접속자, 끊김 t | t+60초 스윕: 처리기 1회·`end(EMPTY_TIMEOUT)` 1회, `changeHost` 0회(판정은 presence) | FR-6, SD-4 |
| 8 | 두 서버 동시 스윕 | 서버 i1·i2가 같은 `empty:R`을 같은 틱에 꺼냄(래치) | 처리기 1회(방 잠금), `end` 1회 | FR-6, NFR-3 |
| 9 | 처리기 종료 실패 | `end`가 RDS 예외, 스윕 시각 t | `RETRY`, `empty:R` 점수 t+5초, `room.ended{EMPTY_TIMEOUT,error}` +1, WARN 1줄. 오류 해소 뒤 t+5초 스윕 `end` 1회 | FR-6, ARCH §6 D-4 |
| 10 | 없는 방 원소 | `empty:R`·presence 키와 252 방 상태는 남고 RDS 행 없음 / 252 방 상태도 없음 | `end`가 `room-not-found` → 처리기가 청소를 부르지만 252 방 상태가 남아 있어 청소는 건너뜀(`SKIPPED`) → `ROOM_GONE`, 원소 0, 다음 스윕 호출 0. presence 키는 로비 대조가 RDS에 없는 방의 252 상태를 지운 뒤 1분 대조가 청소(케이스 20) / 스윕이 방 없음으로 원소 셋을 지우고 처리기 0회. 남은 presence 키는 1분 대조가 청소(케이스 20) | FR-6 |
| 11 | 처리기가 발행을 기다리지 않음 | `publishEnd`가 2초 걸리게 주입 | 처리기 반환 < 500ms, 발행은 `room-close-` 스레드 | FR-6, NFR-1 |
| 12 | `RoomCreated` 처리 실패 복구 | 리스너의 `ensureTimers`에 Redis 오류 주입(생성은 200) | ERROR 1줄·`room-created.timer.failed` +1. t0+30초 대조가 `empty:R`·`grace:R`(둘 다 대조 시각+60초), 그 뒤 `end` | FR-6 |
| 13 | 생성 스크립트 실패 방 | RDS LIVE, 252 방 상태·`RoomCreated` 없음 | 로비 대조 복구 전 대조 회차는 `ABSENT`로 건너뜀. 복구 뒤 대조가 빈 방·유예 원소, 60초 뒤 종료 | FR-6, ARCH §7 |
| 14 | 신규 방 유예 | 생성 5초 된 방, 타이머 없음(리스너 지연 주입) | 대조: 그 방 `ensureTimers` 0회 | FR-6, ARCH §6 D-7 |
| 15 | 불변식 — 방장 부재 | LIVE, 방장 U1 연결 0, U2 접속, 유예·보류·빈 방 원소 없음, 252 `hostVersion` 3 | 대조 now: `grace:R` = now+60초, `host-grace` 버전 3, `fixed{grace-armed}` +1 | FR-6, ARCH §6 D-7 |
| 16 | 불변식 — 이미 맞음 | (가) 시청자 0·`empty:R` 마감 T·`host-grace`={U1, 현재 버전}·`grace:R` 마감 T / (나) 방장 연결 0·보류 표시 | 원소 점수 그대로, `fixed` 증가 0 | FR-6 |
| 17 | 252 상태 없는 LIVE 방 | RDS LIVE(생성 2분 전), 252 방 상태 없음 | `ensureTimers` `ABSENT`, `LobbyViewerCount` 호출 0, 예외 0 | FR-6 |
| 18 | 로비 점수 재동기 | 로비 `viewers:all` 점수 몫 0, presence 시청자 3 / 로비에 없는 방 | 점수 몫 3 / 무동작 | ARCH §6 D-7 |
| 19 | 대조 청소 — 끝난 방 | 종료 리스너 청소 실패 주입으로 ENDED 방 R에 presence 키 남음 | 대조: 키·색인·타이머·서버별 쌍 0, `end` 0회, `RoomEnded` 0회, `fixed{purged}` +1 | FR-8, ARCH §6 D-7 |
| 20 | 대조 청소 — 행 없는 방 | 색인에 RDS 행 없는 ID | 청소 | FR-8 |
| 21 | 형식 이상 색인 원소 | 색인에 `junk` | 행 없음으로 보고 `purgeRoom` 호출(252 상태 없음 → `PURGED`), 예외 0 | FR-8 |
| 22 | 읽기 사이 생성 | ① 읽은 뒤 ② 전에 새 방 N 생성·U1 구독(래치) | N 키 그대로, N 불변식 검사 0(10초 유예) | ARCH §6 D-7, NFR-3 |
| 23 | 방 단위 재확인 | ③에서 행 없음인 R1이 청소 직전 LIVE로 다시 들어옴(리셋 주입) | 청소 0 | ARCH §6 D-7 |
| 24 | 252 상태가 남은 끝난 방 | RDS ENDED인데 252 방 상태 남음(`room-end` 실패 주입) | `purgeRoom` `SKIPPED`, DEBUG. 로비 대조가 `end` 재호출 → `RoomEnded` → 리스너 청소 | FR-8 |
| 25 | 대조 잠금 | 두 서버가 동시에 대조 / 성공한 회차 직후 다른 서버의 회차 / 실패한 회차 직후 | 한 서버만 실행 / 잠금이 남아 건너뜀(60초에 한 번) / 토큰이 같은 잠금만 풀려 곧바로 이어받음 | NFR-3 |
| 26 | 잠금 소유 서버 사망 | i1이 잠금을 잡고 중단 | 60초 뒤 i2가 실행 | NFR-2 |
| 27 | 한 방 실패 | LIVE 방 셋 중 둘째의 `ensureTimers` 예외 | 첫·셋째 처리, 로그 실패 수 1, 다음 회차 정상 | NFR-2 |
| 28 | Redis 비움과 재구축 겹침 | Redis 비움, 재구축이 연결을 다시 쓰기 전에 대조가 빈 방·유예를 걺 | 재구축 연결 추가가 두 원소를 취소, `end`·`changeHost` 0회 | NFR-2, ARCH §6 D-6 |
| 29 | 재시작 중 마감 | `empty:R` 마감이 i1 재배포 중 지남 | i2 스윕 `end` 1회 | NFR-2 |
| 30 | 중간 회차 무시 | 단위: LIVE R | `EpisodeCompleted(4129)` → `end` 0, `episode-completed{ignored}` +1 | FR-7, SD-5 |
| 31 | 종료 회차 | LIVE R | `EpisodeCompleted(4138)` → `end(EPISODE_COMPLETED)` 1, `end_reason` EPISODE_COMPLETED, 종료 명령 reason EPISODE_COMPLETED, `matched` +1 | FR-7, FR-10 |
| 32 | 중복 | 4138 두 번 연달아 | RDS 갱신 1, 두 번째는 `find` ENDED라 `end` 0 | FR-7 |
| 33 | 역순 | 4138 뒤 4137 | ENDED 유지, 추가 `end` 0 | FR-7 |
| 34 | 두 출처 동시 | i1(방장 보고)·i2(러닝타임 대비)가 4138 완료를 동시 발행, 둘 다 LIVE를 읽게 래치 | 조건부 UPDATE 1행, `end_reason` EPISODE_COMPLETED 하나, `RoomEnded`·종료 명령 ≤ 2. INFO `room.close` 1줄, `room.ended{EPISODE_COMPLETED, ok}` +1·`already-ended` +1, `matched` +1 | FR-7, NFR-3, SC-2 |
| 35 | 회차 완료와 빈 방 경합 | 빈 방 마감과 4138 완료가 겹침 | 종료 1회, 사유는 먼저 커밋한 쪽, 늦은 `end`는 성공. INFO `room.close` 1줄(사유 = RDS `end_reason`), `ok` 두 사유 합계 +1(RDS 사유 쪽), 방 상태를 지우지 못한 쪽은 자기 사유로 `already-ended` +1, `error` 0 | FR-6, FR-7, SC-2 |
| 36 | 지원 목록에서 빠진 작품 | 작품 조회가 empty(회차 번호 null) | 4138 완료 → 종료 | FR-7, ARCH §6 D-11 |
| 37 | 끝난 방·없는 방 | R3(ENDED 1시간) / 종료 25시간 방 / 없는 ID | 완료 사건 → `end` 0, DEBUG | FR-7 |
| 38 | null 회차 | 단위: `episode` null | `end` 0, WARN | FR-7 |
| 39 | 일시 오류 재시도 | `find`가 첫 2회 예외 | 약 1.2초 뒤 셋째 시도에 `end` 1. 단위: 4회 모두 실패면 ERROR·`error` +1, R은 LIVE | FR-7 |
| 40 | 발행 스레드 비차단 | B 핸들러 스레드에서 발행, `find`를 래치로 붙잡음 | `find`가 아직 붙잡혀 있는 동안 `publishEvent`가 반환(시험 판정 1초 미만), 래치를 풀면 리스너가 `room-close-` 스레드에서 끝남 | FR-7 |
| 41 | 종료 알림 순서 | 서버 한 대, R1에 U1 | `end(R1, EMPTY_TIMEOUT)` → U1이 `/topic/rooms/R1/room`에서 `room.ended`(reason EMPTY_TIMEOUT, eventId `e_`+32자)를 받은 뒤 R1 구독이 거둬지고 연결 유지, 이후 R1 SEND는 `not-a-member` | FR-8, ARCH §6 D-10·D-17 |
| 42 | 한 연결 여러 방 | U1 연결이 R1·R2 구독 | R1 종료 → R2 수신 계속, R1만 거둠 | FR-8 |
| 43 | 발행 실패 | `publishEnd` 예외 주입 | ERROR·`publish.failed` +1, 청소 수행, 감사 주기(약 10초) 안에 R1 구독 거둠 + 개인 큐 `room.ended`(reason null) | FR-8, ARCH §6 D-15 |
| 44 | 재발행된 `RoomEnded` | 끝난 방에 `end` 재호출 | 종료 명령 다시(새 eventId), 구독이 없어 클라이언트 추가 수신 0, 청소 무동작 | FR-8 |
| 45 | 대체 구현 리셋 | `stub`, U1이 R1 구독 | `POST /stub/reset` → `room.ended`(reason RESET) 수신 뒤 거둠. 리셋 뒤 R1 재구독하면 접속 유지(늦은 청소는 `SKIPPED`) | FR-8, 계약 9-1 |
| 46 | 리셋 뒤 늦은 `RoomEnded` | `RoomEnded(R1, RESET)` 처리를 래치로 붙잡고 R1이 다시 LIVE·U1 구독이 된 뒤 풀어 줌 | RDS 재확인 LIVE → 발행·청소 0, DEBUG, U1 구독 유지 | FR-8, 계약 9-1 |
| 47 | 종료 직후 REST | 종료 직후 / 24시간 뒤 | `requireMember` → `room-ended` / `room-not-found` | FR-8 |
| 48 | 종료 기록 | 빈 방 종료 / 회차 완료 종료 | `room.end_reason`·`ended_at` 채움(`ck_room_ended`), 253 테이블 쓰기 0 | FR-10, SD-8 |
| 49 | 실행기 대기열 초과 | 대기열 1,000 가득(막힌 작업 주입) | `RoomEnded` 1건 → 발행자 예외 0, WARN·`rejected{RoomEnded}` +1. 키는 다음 대조가 청소, 구독은 감사가 거둠 | FR-8, NFR-1 |
| 50 | 종료 때 대기 작업 | 종료 신호 시 실행기에 `RoomEnded` 대기 | 기다리지 않고 버림. 다른 서버의 대조 ≤ 60초가 키 청소, 각 서버 감사가 구독 거둠 | NFR-2 |
| 51 | 고정 방도 운영과 같음 | `stub` 기동, 아무도 접속 안 함 | 로비 대조 복구 → 1분 대조 → 60초 뒤 R1 `ENDED(EMPTY_TIMEOUT)`. `POST /stub/reset` 뒤 R1 LIVE | FR-6, 계약 9-1 |
| 52 | 생성 뒤 확장 미접속 | 웹 생성 뒤 60초 넘게 구독 없음 | 빈 방 종료(생성 직후 규칙의 수용 확인) | FR-6, SD-4 |
| 53 | 생존 집합에 없는 서버의 쌍 | LIVE R(생성 2분 전), 방장 U1 연결 0, U2의 연결 c9만 `conns`에 `U2\|i9`로 남음, `instances`에 i9 없음(i9가 자기 정리 뒤 쌍을 씀), 타이머 원소 없음 / 같은 조건에서 i9가 생존 집합에 있음 | 대조 now: `removeOrphanConns` 1회 → c9 제거, `users[U2]` 필드 없음, `instance:i9:conns`의 R 쌍 0, `empty:R`·`grace:R` = now+60초, `fixed{orphan-cleaned}`·`fixed{grace-armed}` 각 +1, 60초 뒤 스윕 `end` 1회 / 쌍 그대로, `empty:R` 없음, `grace:R` = now+60초 | FR-6, NFR-2, ARCH §4.2 |
| 54 | 빈 방 부분 실패 재시도 | 빈 방 `end`의 Redis 종료 스크립트 첫 호출만 연결 오류(RDS는 끝냄) | 첫 스윕 `RETRY`·RDS `ENDED(EMPTY_TIMEOUT)`, 5초 뒤 스윕의 `end`가 방 상태를 지움 → INFO `room.close` 1줄(EMPTY_TIMEOUT), `room.ended{EMPTY_TIMEOUT, ok}` +1, 252 방 상태 없음 | FR-6, FR-10 |
| 55 | 회차 완료 부분 실패 재시도 | 4138 완료, Redis 종료 스크립트 첫 호출만 연결 오류 | 0.2초 뒤 재시도가 방 상태를 지움 → INFO 1줄(EPISODE_COMPLETED), `room.ended{EPISODE_COMPLETED, ok}` +1, `matched` +1 | FR-7, FR-10 |
| 56 | 두 경로 부분 실패 | 빈 방 마감 상태에서 4138 완료, Redis 종료 스크립트 첫 호출만 실패 → 그 사이 빈 방 스윕 | 스윕의 `end`가 방 상태를 지움. INFO 1줄, 사유 = RDS `end_reason` EPISODE_COMPLETED, `ok` 합계 +1(EPISODE_COMPLETED 쪽, EMPTY_TIMEOUT `ok` 0), 252 방 상태 없음 | FR-6, FR-7, FR-10 |
| 57 | 로비 대조 마무리 | 4138 완료, Redis 종료가 재시도까지 모두 실패해 포기 → Redis 복구, 61초 뒤 로비 대조 → 빈 방 처리기 | 포기 때 `room.ended{EPISODE_COMPLETED, error}` +1·RDS `ENDED(EPISODE_COMPLETED)`·252 방 상태 남음 / 로비 대조의 끝난 방 청소가 방 상태를 지움 → INFO 1줄(EPISODE_COMPLETED), `ok` +1(EPISODE_COMPLETED), `EMPTY_TIMEOUT` `ok` 0, 빈 방 처리기 `ENDED`·`room.ended{EMPTY_TIMEOUT, already-ended}` +1 | FR-7, FR-10 |

원격 서버의 종료 명령 적용(제어 큐 소비 → 방송 → 거두기)은 bridge 케이스다.

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 엔티티/필드: 새 테이블·열 없음. RDS는 252 `end`가 `room.status`·`end_reason`·`ended_at`을 쓰고, 이 슬라이스는 `room.status`·`created_at`을 읽기만 한다. Redis presence 키는 presence 스크립트로만 쓴다(ARCH §4.2).
- 상태 전이: 방 `LIVE` → `ENDED`(EMPTY_TIMEOUT·EPISODE_COMPLETED·RESET)는 252. 253 방 키는 종료 리스너가 지우고, 남으면 1분 대조가 지운다.
- 트랜잭션 경계: 이 슬라이스는 트랜잭션을 열지 않는다. `end`의 RDS 커밋 → 252 키 삭제 → `RoomEnded` 순서는 252 몫이다. 대조는 방마다 독립이고 부분 실패를 허용한다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- 선행 순서(ARCH §11): connection → presence → room-close. 252 room-core·로비 SPEC 위(로비 대조가 복구한 방에 이 대조가 타이머를 건다).
- 통합 지점: `RoomLifecycle.end`·`RoomAccess.find`·`LobbyViewerCount.update`·수명 사건(ARCH §5.2), `EpisodeCompleted` 레코드(room-core `common.syncstate` 가산), `ControlPublisher.publishEnd`(connection), presence 호출(§3.2).
- 대체와 교체 지점:

| 필요한 것 | 제공 | 그 전 대체 | 교체 지점 |
|---|---|---|---|
| 빈 방 처리기 | 이 슬라이스 | presence 기본 빈(`@ConditionalOnMissingBean`) | `EmptyRoomCloser` 빈 등록 |
| 원격 서버 종료 적용 | bridge | `LocalControlPublisher`(서버 한 대) | `ControlPublisher` 빈 — bridge가 Rabbit 구현을 넣고 Local을 `stub`으로 옮긴다 |
| `EpisodeCompleted` 발행 | B | 테스트가 `ApplicationEventPublisher`로 직접 발행(대체 조작 API는 두지 않는다) | B 발행 코드 머지 뒤 통합 확인 — 그때 「완료」 |
| 작품 조회 | B | `FixedCatalogClient` | B PR |

- C: 대체 서버의 종료 알림은 이 슬라이스와 connection이 머지된 뒤 돈다. 고정 방도 빈 방 규칙을 따르므로 C 테스트는 방을 직접 만들거나 `POST /stub/reset`을 부른다.
- 운영 공개는 ARCH §11 조건을 따른다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `room` 가산 조회 `listLiveRooms`·`findStatuses`와 결과 레코드  (→ARCH §6 D-7)
- [ ] 2. `roomCloseExecutor`와 거절 처리기, 설정 키(§3.6)  (→NFR-1)
- [ ] ✅ 체크포인트: 조회 SQL(LIVE·ENDED·행 없음·형식 이상·500개 나눔) 통합 테스트, 거절 시 예외 없음 단위 테스트
- [ ] 3. `RoomTimerListener`  (→FR-6)
- [ ] 4. `EmptyRoomCloser`(포트 구현, 결과 세 값)  (→FR-6, FR-10)
- [ ] ✅ 체크포인트: 케이스 1~12, 29 통과
- [ ] 5. `RoomEndedListener`(재확인 → 봉투 → 발행 → 청소)  (→FR-8)
- [ ] ✅ 체크포인트: 케이스 41~50 통과
- [ ] 6. `EpisodeCompletionListener`(비교·재시도)  (→FR-7)
- [ ] ✅ 체크포인트: 케이스 30~40, 54~57 통과
- [ ] 7. `PresenceReconciler`(잠금·읽기 순서·청소·죽은 서버 쌍 정리·불변식·로비 재동기)  (→FR-6, FR-8, NFR-2)
- [ ] ✅ 체크포인트: 케이스 13~28, 53 통과
- [ ] 8. 로그·지표(§3.7)  (→SC-2)
- [ ] 9. `stub` 확인  (→계약 9-1)
- [ ] ✅ 체크포인트: 케이스 45·46·51·52 통과, `integrationTest` 전체 그린

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- RDS 장애 중 빈 방 종료 → 처리기 `RETRY`, 5초 간격 재시도. `end` 한 번은 연결 대기 3초·쿼리 2초 제한으로 몇 초 안에 실패로 끝나므로(§3.5) 스윕 스레드가 한 방에 오래 묶여 같은 스윕의 방장 위임이 밀리지 않는다.
- 재확인 뒤 `end` 사이에 들어온 접속 → 마감 뒤 도착으로 보고 종료한다. 그 사용자는 종료 알림을 받는다.
- 종료 청소 뒤 늦게 도착한 SUBSCRIBE·연결 제거 → presence 스크립트가 252 방 상태가 없으면 쓰지 않아 키가 되살아나지 않는다.
- Redis 일시 장애 중 끊긴 연결은 presence 재시도가 성공할 때까지 접속으로 남아 빈 방 마감이 그만큼 늦는다.
- 브로커 중단 중 종료 → 발행 실패(ERROR), 구독은 각 서버 감사가 거둔다(SD-14). 방 종료 자체는 막히지 않는다.
- 로비 대조의 `end` 재호출로 `RoomEnded`가 다시 오면 → 발행·청소를 다시 하며 결과는 같다. 앞선 호출이 RDS만 끝내고 방 상태를 못 지웠으면 이 재호출이 `endedNow`라 종료 성공을 기록한다.
- 종료 성공 기록이 빠지는 경우(종료 기록 절의 셋 — 응답만 잃은 재시도, 끝낼 때 252 방 상태가 이미 없던 방, 복구 직후 정리와 겹친 방) → `room.close`·`ok` 0건. 방 종료·알림·청소는 그대로 되고, 사유·시각은 RDS에 남는다.
- 대조가 60초를 넘겨 잠금이 만료 → 다른 서버가 겹쳐 돌아도 모든 쓰기가 조건부라 결과가 같다.
