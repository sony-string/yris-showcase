# Spec: 같이보기 실시간 접속·참여 상태 — 접속 상태·시청자 수 (presence)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-253-presence |
| 도메인 | BE |
| 목적 | `yris-cowatch-api`의 `presence` 도메인 — 연결 단위 접속 상태, 시청자 수·참여자 변화분 발행, 방장 유예·빈 방 타이머의 스윕 판정, 서버 생존 갱신·재구축을 구현하는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-253 (Approved) · ARCH-FDH-253 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-07 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`US-n`·`NFR-n`·`SC-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html) · 「room-core」·「비번방 SPEC」·「로비 SPEC」 = [FDH-252](../../fdh-252-방-생성-입장-권한/)의 SPEC FDH-222·224·227 · 「connection」·「host-grace」·「room-close」·「bridge」 = 이 스토리의 SPEC FDH-221·225·226·267. §4 케이스 표의 `#`는 이 문서 로컬 번호다. 키 이름·포트·이벤트 모양의 정본은 ARCH §4.2·§5와 계약이고 여기서는 구현 수준 세부만 더한다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-api` 한 PR
  - `common.presence` — B·C가 부르는 `PresenceQuery`, room 스냅샷용 `MemberListReader`
  - `presence` — 세션 수명 훅 구현과 재시도 목록, 1초 스윕(유예·보류·해소·빈 방·동시 만료·확인 발행·낡은 유예 복구·죽은 서버), 위임·빈 방 처리기 포트와 기본 빈, 생존 갱신·재구축, 시청자 수·참여자 변화분 발행, 리스너 `RoomCreated`(목록 버전 0)·`HostChanged`(타이머 확인·확인 발행 예약), 종료 단계
  - presence 키를 쓰는 Redis 스크립트 전부 — host-grace·room-close는 부르기만 한다(ARCH §6 D-14)
  - room 스냅샷 조립 가산 — `viewerCount`·`members`·`memberVersion`(room-core §3.3)
- 도메인: BE
- 연결: PRD [FR-2, FR-3, FR-4, FR-5, FR-6, NFR-2, NFR-3, SC-1, SC-2] / Architecture [§3 Backend `presence`, §4.2, §5.2, §6 D-3·D-4·D-5·D-6·D-7·D-8·D-14·D-19, §7, §11] / 장부 [SD-2, SD-3, SD-4, SD-8, SD-9, SD-10, SD-12, SD-13] / 계약 [3-2, 3-3, 3-5, 4-1, 4-2, 4-4, 9-1]
- 이 슬라이스 밖:

| 할 일 | 소유 |
|---|---|
| 훅 포트·무동작 기본 빈, 로컬 세션 표·instanceId, 목적지 셋을 (연결, 방) 한 쌍으로 접기, 로컬 표에서 먼저 빼고 훅, 훅 예외 때 SUBSCRIBE 되돌리기·재시도(정지 예외는 재시도·통지 없이 버림) | connection |
| 위임 처리기(후보 선택·`changeHost`·위임 완료 호출·위임 기록), `room.host-changed` 방송(방장 알림 선점 호출) | host-grace |
| 빈 방 처리기(`end(EMPTY_TIMEOUT)`), `RoomCreated` 빈 방 타이머·1분 대조(`ensure-timers`·`orphan-conns` 호출), `RoomEnded` 뒤 `purge-room` 호출, 회차 완료 | room-close |
| `RoomEventBus` Rabbit 구현(그 전 `LocalRoomEventBus`) | bridge |

## 2. 동작 명세 (Behavior Spec — EARS)

### 연결 추가·제거 (→FR-2, FR-3, ARCH §6 D-4)
- WHEN 훅 `onRoomSubscribed`가 불리면, THE SYSTEM SHALL 부른 스레드에서 `add`를 돌리고, `ROOM_ABSENT`가 아니면(이미 있던 쌍 `EXISTS` 포함) `LocalSessionRegistry.hasPair`로 그 쌍이 로컬 표에 남았는지 보고 없으면 `remove`를 부른다 — 연결이 끊겼다 붙을 때 시간 제한으로 끝난 제거는 버려지고 뒤에 보낸 추가만 다시 가는 일이 있어, 로컬 표에 없는 쌍이 Redis에만 남지 않게 한다.
- IF 정지 표시가 켜져 있으면(§3.6 종료), THEN THE SYSTEM SHALL `add`를 부르지 않고 `SessionLifecycleStoppedException`을 던진다 — `DataAccessException`이 아니라서 connection이 재시도하지 않는다.
- IF `add`가 순간 장애(§3.1)로 실패하면, THEN THE SYSTEM SHALL 그 쌍을 재시도 목록에 넣고 예외를 그대로 던진다(`ROOM_ABSENT`는 오류가 아니다). 그 밖 예외는 목록에 넣지 않고 그대로 던진다.
- WHEN `onRoomReleased`·`onDisconnected`가 불리면, THE SYSTEM SHALL 방마다 `remove`를 부르고 예외를 던지지 않는다. 순간 장애가 나면 그 쌍과 남은 쌍을 더 부르지 않고 재시도 목록에 넣고, 그 밖 예외는 그 쌍만 ERROR로 남기고 다음 쌍을 잇는다.
- WHEN 스크립트가 사용자 첫·마지막 연결을 돌려주면, THE SYSTEM SHALL 그 방 발행 요청을 넣는다.

### 재시도 목록 (→FR-2, SC-1)
- WHILE 목록에 쌍이 있으면, THE SYSTEM SHALL 스윕 틱마다 앞에서부터 최대 200쌍을 하나씩 목록에서 꺼내 로컬 표에 맞춘다 — 있으면 `add`(+재확인), 없으면 `remove` 뒤 다시 보고 그새 생겼으면 `add`. 순간 장애나 정지 예외(`SessionLifecycleStoppedException`)가 나면 그 쌍을 도로 넣고(그 사이 같은 쌍이 새로 실패해 들어왔으면 하나로 합쳐진다) 그 틱의 재시도를 멈춘다. 그 밖 예외가 난 쌍은 다시 불러도 같으므로 버리고 ERROR로 남긴다.
- THE SYSTEM SHALL 재시도 한 차례(목록이 빈 뒤 처음 넣을 때부터 목록을 다 비울 때까지)의 시작 WARN과 비움 INFO를 목록 잠금 안에서 판정·전이·로그까지 한 번에 남긴다 — 훅 스레드의 넣기와 스윕의 비움 판정이 겹쳐도 둘이 번갈아 나오고, 비움은 목록이 빈 순간에만 나온다.
- IF 목록이 상한에 닿으면, THEN THE SYSTEM SHALL 목록을 비우고 재동기화를 성공할 때까지 틱마다 시도한다 — Redis 자기 색인과 로컬 표의 차이만 위 규칙으로 맞추고(Redis에만 있는 쌍 `remove`, 로컬에만 있는 쌍 `add`), 양쪽에 있는 쌍과 생존 원소는 건드리지 않는다. 자기 쌍을 전부 지우고 다시 쓰면 그 사이 전원 나감이 발행되고 유예·빈 방 원소가 잠깐 걸리기 때문이다. 재동기화는 시작할 때 본 넘침 번호까지만 끝낸 것으로 친다 — 도는 중 새로 넘치면 다음 틱에 한 번 더 돈다.

### 발행 (→FR-3, FR-4, ARCH §6 D-8, SD-9)
- WHEN 발행 요청이나 마감 지난 `vc:` 원소를 처리하면, THE SYSTEM SHALL 2초 잠금을 잡은 경우에만 §3.5 순서로 `room.viewer-count`와 `LobbyViewerCount.update`를 함께 낸다.
- IF 변화분이 없거나, 방이 끝났거나, 발행 직전 목록 버전이 바뀌었으면, THEN THE SYSTEM SHALL 발행하지 않는다.
- IF 발행 실행기가 요청을 거절하면, THEN THE SYSTEM SHALL 요청을 버린다 — 스크립트가 걸어 둔 예약을 스윕이 잇는다.

### 스냅샷·조회 (→FR-3, FR-4, 계약 4-1·3-5)
- WHEN room 스냅샷 조립이 `me`를 채우면, THE SYSTEM SHALL `member-snapshot` 한 번으로 `members`·`memberVersion`을 채우고 닉네임은 방장과 함께 한 번에 푼다(`me`가 null이면 둘 다 null). 열린 방의 `viewerCount`는 `PresenceQuery.viewerCount`다.
- WHEN `PresenceQuery`가 불리면, THE SYSTEM SHALL Redis 즉시값을 돌려주고 252 방 상태가 없는 방은 빈 집합·0·false로 답한다.

### 유예·빈 방 원소 (→FR-5, FR-6, SD-3, SD-4, ARCH §6 D-4)
- WHEN 스윕이 마감 지난 `grace:`·`empty:` 원소를 꺼내면, THE SYSTEM SHALL 방 처리 잠금을 잡고 claim 스크립트가 `PROCEED`일 때만 처리기를 부른 뒤 §3.4 표대로 잇는다.
- WHEN 위임 처리기가 `DELEGATED`를 돌려주면, THE SYSTEM SHALL 유예 기록과 원소를 건드리지 않는다(정리는 위임 완료 스크립트).
- IF 빈 방 마감도 지났으면(`EMPTY_FIRST`), THEN THE SYSTEM SHALL 위임 처리기를 부르지 않는다(계약 3-2 동시 만료).
- IF 처리기가 `RETRY`나 예외면, THEN THE SYSTEM SHALL 원소를 읽은 점수 그대로일 때만 지금 + 5초로 옮긴다.
- IF `grace-claim`이 `STALE_HOST`(유예가 지금 방장과 어긋남)면, THEN THE SYSTEM SHALL 확인 발행 예약과 `ensure-timers`를 서로 기대지 않게 모두 부르고 실패는 모아 던진다(그 틱을 끝낸다). 판정이 이미 유예를 지워 이 분기는 다시 오지 않기 때문이다.

### 낡은 유예 복구 (→FR-5, FR-10, NFR-3)
- WHEN 스크립트가 지금 방장 버전보다 뒤처진 유예를 지우거나 덮으면, THE SYSTEM SHALL 같은 스크립트 안에서 복구 표시와 복구 원소를 남긴다(§3.2 표시 남기기). 그 유예의 위임이 반영됐는데 교체 뒤 처리(기록·방장 변경 사건)가 빠졌을 수 있기 때문이다.
- WHEN 스윕이 마감 지난 `stale:` 원소를 꺼내면, THE SYSTEM SHALL 방 처리 잠금 아래 `stale-claim`이 `PROCEED`일 때만 확인 발행을 예약하고 복구 표시 전부를 위임 처리기 `onStaleGrace`에 넘긴 뒤 `stale-done`을 부른다.
- IF `onStaleGrace`가 예외를 던지면, THEN THE SYSTEM SHALL 표시를 둔 채 원소를 읽은 점수 그대로일 때만 지금 + 5초로 옮긴다.

### 리스너 (→FR-4, FR-5, 계약 3-3)
- WHEN `RoomCreated`를 받으면 THE SYSTEM SHALL `member-init`을, `HostChanged`를 받으면 예약과 `ensure-timers`를 사건을 낸 스레드에서 동기로 돌린다. 둘은 서로 기대지 않게 모두 부르고 실패는 모아 던진다 — `ensure-timers`가 실패해도 새 방장이 2초 안에 목록 변화분으로 나간다. 같은 사건을 다시 받아도 결과가 같다.

### 생존·죽은 서버·재구축·종료 (→NFR-2, SC-1, ARCH §6 D-5·D-6, SD-10)
- WHILE 서버가 떠 있으면, THE SYSTEM SHALL 5초마다 전용 스레드에서 `heartbeat`를 돌린다. 첫 갱신은 컨텍스트 초기화 중(빈 초기화 — 가장 먼저 시작하는 수명 빈보다 앞, 웹 서버 시작 전) 한 번 한다(실패해도 기동은 계속).
- WHEN `heartbeat`가 `MISSING`이면, THE SYSTEM SHALL 재구축한다 — 로컬 표의 방마다 `RoomAccess.find`, 열린 방이면 쌍마다 `add`(+재확인)·`ensure-timers`·발행 요청. `find`가 실패한 방은 다음 갱신 때 다시, 끝난 방은 건너뛴다. 자기 점수가 20초보다 오래됐던 갱신도 `MISSING`이다 — 다른 서버가 이 서버 쌍을 조각으로 지우던 중일 수 있다.
- WHEN 마지막 갱신이 30초를 넘은 다른 서버가 보이면, THE SYSTEM SHALL `dead-instance`를 `PARTIAL`이 아닐 때까지 이어 불러 그 서버의 쌍을 200개씩 지운다 — 끊김 시각은 그 서버의 마지막 갱신(SD-3 예외)이고 색인·생존 원소는 마지막 조각에서 지운다.
- WHEN presence 종료 단계가 오면, THE SYSTEM SHALL 정지 표시를 먼저 켜고 재구축 실행기를 멈춘 뒤 자기 쌍을 정리한다(순서 §3.6). 정리 뒤에 쓰인 쌍은 어느 서버의 스윕도 치우지 않기 때문이다.
- WHEN room-close 1분 대조가 방마다 `orphan-conns`를 부르면, THE SYSTEM SHALL 그 방 `conns` 중 instanceId가 생존 집합에 없는 쌍을 `remove` 규칙으로 지운다(종료 정리 뒤에 끝난 추가 같은 누락분).

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 패키지와 포트

```java
// common.presence — PresenceQuery(B·C 계약)의 시그니처와 뜻은 계약 3-5. 아래는 A 내부
public interface MemberListReader { MemberList members(String roomId); }
public record MemberList(long memberVersion, Set<UUID> userIds) {}

// presence.service — 정의는 이 슬라이스, 구현은 host-grace·room-close
public interface HostDelegationHandler {
  DelegationOutcome onGraceExpired(GraceExpiry expiry);
  default void onStaleGrace(StaleGrace stale) {} // 복구 표시 — 예외면 스윕이 표시를 둔 채 원소를 미룬다
}
public record StaleGrace(String roomId, UUID currentHostId, long currentHostVersion, List<Mark> marks) { // currentHostId 방 상태 없으면 null, marks 유예 버전 오름차순
  public record Mark(long graceHostVersion, UUID absentHostId, UUID successorHostId) {} // 다음 버전 방장 — 모르면 null
}
public record GraceExpiry(String roomId, UUID absentHostId, long expectedHostVersion, UUID resolveTo) {} // resolveTo 없으면 null
public enum DelegationOutcome { DELEGATED, NO_CANDIDATE, HOST_BACK, ROOM_ENDED, RETRY }
public interface EmptyRoomHandler { EmptyRoomOutcome onEmptyExpired(String roomId); }
public enum EmptyRoomOutcome { ENDED, ROOM_GONE, RETRY }
```

- `PresenceQuery`의 Redis 오류는 `DataAccessException` 그대로 던진다. 두 처리기는 방 처리 잠금 안 스윕 스레드에서 불리고, 기본 빈은 늘 `RETRY`(상태를 바꾸지 않음)에 대체할 PR을 할 일 주석으로 단다.
- `StaleGrace`의 `successorHostId`는 스윕이 채운다 — 한 칸 위(유예 버전 + 1) 표시의 부재 방장, 없으면 지금 버전이 유예 버전 + 1일 때 지금 방장, 둘 다 아니면 null(사이에 모르는 교체가 있다).
- 순간 장애 = `QueryTimeoutException`·`TransientDataAccessException`·`RecoverableDataAccessException`·`DataAccessResourceFailureException`(Redis 연결 실패·DB 연결 풀 대기 초과 포함)·`CannotCreateTransactionException` 계열(connection 구독 재시도와 같은 판정). 재시도 목록에 넣고 스윕 틱을 끝내는 것은 이 계열뿐이다 — 스크립트 오류·WRONGTYPE은 다시 불러도 같다.
- `SessionLifecycleStoppedException`(런타임 예외, `DataAccessException` 아님)은 훅 포트와 함께 connection이 `common.realtime`에 정의하고, 이 슬라이스가 종료 단계에서 던진다.
- 클래스: `presence.service` — `PresenceService`(훅 구현, connection 기본 빈은 `@ConditionalOnMissingBean`)·`TimerSweeper`·`InstanceHeartbeat`·`PresenceRebuilder`·`ViewerCountPublisher`·`PresenceQueryImpl`·`MemberVersionInitializer`·`HostChangePresenceListener`·`PresenceLifecycle`. `presence.repository.PresenceRedisRepository` — 스크립트마다 메서드 하나, host-grace·room-close도 이것을 부른다(다른 슬라이스가 부르는 메서드는 §3.3 끝 표). `common`은 `presence`를 참조하지 않는다(backend-module 룰 1).

### 3.2 Redis 값 형식 (ARCH §4.2 키에 더하는 것)

| 자리 | 형식 |
|---|---|
| `conns` 필드 값 | `{userId}\|{instanceId}` |
| `instance:{instanceId}:conns` 원소 | `{roomId}\|{connectionId}` |
| `host-grace` 필드 | `absentHost` · `hostVersion`(유예를 건 스크립트가 읽은 252 방장 버전) · `held`(`0`·`1`) · `resolveTo`(없으면 필드 없음) · `cause`(방을 만들 때 건 유예면 `created`, 그 밖은 필드 없음 — 그 유예의 `HOST_BACK`은 복귀가 아니라 방장의 첫 입장이다) |
| `member-version` 필드 | `version` · `hostVersion`(목록 변화분이 마지막으로 반영한 방장 버전 — `member-diff` 전용) · `announcedHostVersion`(`room.host-changed`로 마지막으로 알린 방장 버전 — 방장 알림 선점 전용) |
| `timers` 원소 | `grace:{roomId}` · `empty:{roomId}` · `vc:{roomId}` — 「원소 셋」은 한 방의 이 셋 · `stale:{roomId}`(복구 원소 — 원소 셋에 들지 않고 복구 표시가 있는 동안만) |
| `host-stale` 필드 | 유예 때 방장 버전 → 그 유예의 부재 방장 userId(복구 표시) |
| `timer-lock` | 소유 토큰(UUID) `SET NX PX 10000`, 해제는 room-core `lock-release` |
| `viewer-count-lock` | instanceId `SET NX PX 2000`(계약 4-4 — 먼저 풀지 않는다) |

- 시각·버전은 epoch ms 정수 문자열이다. 모든 스크립트는 주입 `Clock`의 지금 시각을 인자로 받고, 마감(기준 시각 + 60초)도 자바가 계산해 넘긴다. 스크립트 안 산술은 `dead-instance`의 마감 계산과 복구 표시의 버전 비교·+1뿐이다(13자리라 Lua 숫자 변환 한계 안 — 로비 SPEC). 버전 증가는 `HINCRBY`, 시각 쓰기는 인자 문자열 그대로다.
- **예약** = `ZADD timers GT (지금 + 1초) vc:{roomId}`. 더 늦은 원소가 있으면 그대로 두고, 처리 중인 옛 원소는 올려서 조건부 삭제에 지워지지 않게 한다.
- **표시 남기기** = 지우거나 덮을 `host-grace`의 버전이 현재 방장 버전보다 작을 때만 `host-stale`에 (그 버전 → 그 부재 방장)을 `HSET`하고 `stale:{roomId}`를 `ZADD LT`(마감)로 건다 — 더 이른 원소가 있으면 그대로다. 같은 버전에 부재 방장만 다르면 표시하지 않는다. 마감은 `add`·`ensure-timers`·`grace-claim`이 지금, `remove`·`orphan-conns`·`dead-instance`가 예약 시각(지금 + 1초)이다.
- 「현재 방장」은 스크립트가 KEYS로 받아 읽은 252 방 상태 hash의 `hostId`·`hostVersion`이다. 252 키(방 상태·입장 순서)는 읽기만 한다. 방별 키 이름을 스크립트 안에서 만드는 것은 `dead-instance`·`purge-room`·`orphan-conns`(instance 색인)뿐이다 — 운영 Redis가 클러스터 모드가 아닌 단일 노드라 가능하다.
- 접속·타이머·버전 키에는 TTL이 없다. TTL은 잠금 두 키뿐이다.

### 3.3 스크립트 (`resources/redis/presence-*.lua`, `DefaultRedisScript`)

| 스크립트 | 부르는 곳 | 동작 | 반환 |
|---|---|---|---|
| `add` | 훅·재시도·재구축·재동기화 | ① 방 상태 없음 → 쓰기 없음 ② `conns`에 연결 있음 → 무동작 ③ `conns` 기록, `users[u]` +1, instance 색인·`rooms` 추가 ④ 추가 전 `HLEN` 0이면 `empty:` 삭제 ⑤ u가 현재 방장이면 표시 남기기 뒤 `host-grace`·`grace:` 삭제 ⑥ `held`=1이고 u가 현재 방장이 아니며 사용자 첫 연결이면 `resolveTo` `HSETNX` u, `grace:` = 지금 ⑦ 사용자 첫 연결이면 예약 | `ADDED`·`EXISTS`·`ROOM_ABSENT`, 사용자 첫 연결, `HLEN`, 유예 해소(⑤로 지움 — 그 유예의 부재 방장이 돌아온 것일 때만 1), 해소한 유예의 원인(`created` 또는 빈 값) |
| `remove` | 훅·재시도·재확인·재동기화 | `conns`에 없으면 무동작. `conns`·instance 색인에서 빼고 `users[u]` −1(0이면 필드 삭제 = 사용자 마지막 연결). 방 상태가 있을 때만: `HLEN` 0이면 `empty:` `ZADD NX` 빈 방 마감 · 마지막 연결이고 u가 현재 방장이며 `host-grace`가 없거나 부재 방장이 현재 방장이 아니면 표시 남기기 뒤 `host-grace`={u, 현재 버전, 0}·`grace:` = 유예 마감 · 마지막 연결이면 예약 | `REMOVED`·`ABSENT`, 사용자 마지막 연결, `HLEN`, 유예 시작, 빈 방 시작 |
| `dead-instance` | 스윕(남의 서버) · 종료(자기, 강제) | 생존 점수 없음 → `ABSENT`. 강제가 아니고 점수 ≥ 지금 − 30초 → `ALIVE`. 끊김 시각 = 강제면 인자 시각, 아니면 그 점수. 색인에서 `SPOP` 200쌍, 쌍마다 `remove` 규칙(마감 = 끊김 시각 + 60초, 표시 남기기 포함), 사용자 마지막 연결이 나온 방마다 예약. 색인이 비었으면 생존 원소를 지우고 `CLEANED`, 남았으면 `PARTIAL`(생존 원소 유지 — 다른 서버가 이어 받는다) | 결과, 이번 조각 쌍 수, 이번 조각에서 건 유예 수 |
| `heartbeat` | 생존 갱신 | 점수를 읽고 `ZADD` 지금. 점수가 없거나 인자 기준(지금 − `rebuild-after`)보다 작으면 `MISSING` | `OK`·`MISSING` |
| `grace-claim` | 스윕 | 원소 없음 `GONE` · 점수 > 지금 `NOT_DUE` · 방 상태 없음 `ROOM_ABSENT`(원소 셋·`host-grace` 삭제) · `host-grace` 없음 `STALE`(원소 삭제) · 부재 방장이나 버전이 현재와 다름 `STALE_HOST`(표시 남기기 뒤 `host-grace`·원소 삭제 — 복구 표시·원소는 남김) · `users[부재 방장]` > 0 `HOST_BACK`(삭제) · `empty:` 점수 ≤ 지금 `EMPTY_FIRST`(무동작) · 그 밖 `PROCEED` | 결과, `ROOM_ABSENT`·`HOST_BACK`이면 원인, `EMPTY_FIRST`면 읽은 점수·원인, `PROCEED`면 부재 방장·버전·`resolveTo`·읽은 점수·원인 — 원인은 유예 기록의 `cause`(`created` 또는 빈 값) |
| `hold` | 스윕(`NO_CANDIDATE` 뒤) | 방 상태 없음 `ABSENT` · `host-grace`가 없거나 (부재 방장, 버전)이 인자와 다름 `STALE` · `HLEN` 0이면 `held`=1·`resolveTo` 삭제·`grace:` 삭제 `HELD` · 아니면 `grace:` = 지금 `RETRY` | 넷 중 하나 |
| `empty-claim` | 스윕 | `GONE` · `NOT_DUE` · 방 상태 없음 `ROOM_ABSENT`(원소 셋 삭제) · `HLEN` > 0 `STALE`(원소 삭제) · 그 밖 `PROCEED` | 결과, 읽은 점수 |
| `timer-done` · `timer-postpone` | 스윕·발행 | 원소 점수가 인자(읽은 점수)와 같을 때만 삭제 · 새 점수로 옮김 | 0·1 |
| `ensure-timers` | `HostChanged` 리스너·`STALE_HOST` 뒤·재구축·room-close(`RoomCreated`는 사건 시각, 1분 대조는 지금) | 인자에 지금(표시 마감)이 있다. 방 상태 없음 `ABSENT`(쓰기 없음). `rooms` 추가. `HLEN` 0이고 `empty:` 없으면 빈 방 마감으로 건다. `host-grace`의 (부재 방장, 버전)이 현재와 다르면 표시 남기기 뒤 `host-grace`·`grace:` 삭제. 현재 방장 연결이 있으면 `host-grace`·`grace:` 삭제, 0이고 `host-grace`가 없으면 `host-grace`={현재 방장, 현재 버전, 0}·`grace:` = 유예 마감 — 빈 방 원소 유무와 무관(ARCH §6 D-7). 방을 만들 때(`RoomCreated`)는 인자 원인 `created`를 새 유예 기록의 `cause`에 적는다 | 결과, 빈 방 걸음, 유예 걸음, `HLEN` |
| 후보 읽기 `candidates` | host-grace 처리기 | 방 상태 없음 `ROOM_ABSENT`. 해소 대상은 입장 순서(252 `join-order`)에 있고 `users` > 0일 때만 접속 1이다 — 강퇴된 해소 대상은 입장 순서에서 빠져 0. 입장 순서를 점수 오름차순 100개씩 끝까지 읽어 `users` > 0이고 부재 방장·해소 대상이 아닌 사용자를 모두 담는다(다른 방 방장을 맨 뒤로 미뤄도 뒤의 다른 후보를 놓치지 않게 — ARCH §6 D-19). 쓰기 없음 | `users[부재 방장]`, 해소 대상 접속 0·1, [(userId, 점수)…] |
| 위임 완료 `handover-complete` | host-grace 처리기(`changeHost` 뒤, 같은 잠금) | `host-grace`의 (부재 방장, 버전)이 인자와 같을 때만 `host-grace`·`grace:` 삭제. `host-stale`에 (인자 버전 → 인자 부재 방장) 표시가 있으면 그보다 앞선 버전의 표시가 없을 때만 지우고, 표시가 더 없으면 `stale:` 삭제(앞선 표시가 있으면 남김 — 그 앞 칸의 다음 방장 단서). 그 뒤 방 상태가 있고 `host-grace`가 없으며 현재 방장 연결이 0이면 `host-grace`={현재 방장, 현재 버전, 0}·`grace:` = 유예 마감(빈 방 원소 유무와 무관) | `users[부재 방장]`, 새 유예 0·1 |
| 방장 알림 선점 `host-announce` | host-grace 방송 리스너 | 방 상태 없음 `ROOM_ABSENT` · 인자 v < 현재 버전 `STALE` · `announcedHostVersion` > 현재 버전이면 낡은 값(대체 초기화로 방이 옛 버전부터 다시 시작함)으로 보고 v로 덮어쓰고 `ANNOUNCE` · `announcedHostVersion` ≥ v `DUPLICATE` · 아니면 v로 쓰고 `ANNOUNCE` | 넷 중 하나 |
| `vc-lock` | 발행 | `viewer-count-lock` `SET NX PX 2000` 성공 `ACQUIRED`, 실패면 `vc:`를 `ZADD GT`(지금 + 남은 TTL) `BUSY` | 둘 중 하나 |
| `member-diff` | 발행(잠금 보유) | 방 상태 없음 `ABSENT`(쓰기 없음). joined = `users` 필드 − `published`, left = 그 반대(`version` 필드가 없으면 `published`를 빈 것으로 본다), 방장 변화 = 현재 버전 ≠ `member-version.hostVersion`(없으면 변화). 셋 다 없으면 `UNCHANGED`(쓰기 없음). 아니면 `published`를 `users` 필드 집합으로 바꾸고 `version` `HINCRBY` 1(`version` 필드가 없으면 지금 시각 문자열로 `HSET`), `hostVersion` 갱신, `vc:` = 지금 + 2초. 버전 유무는 키가 아니라 `version` 필드로 판정한다 — `host-announce`가 `announcedHostVersion`만 든 hash를 만들 수 있다 | 결과, `version`, `HLEN`, 현재 방장·버전, joined, left |
| `member-snapshot` | `MemberListReader` | `published`·`version`을 함께 읽는다(없으면 []·0). 쓰기 없음 | `version`, userId 목록 |
| `member-init` | `RoomCreated` 리스너 | 방 상태 없음 → 무동작. `version` `HSETNX` 0, `hostVersion` `HSETNX` 사건의 방장 버전, `rooms` 추가 | 0·1 |
| `query` | `PresenceQuery` | 방 상태 없음 → 빈 값. 모드별 `HKEYS`·`HLEN`·`HEXISTS users` | 모드별 값 |
| `purge-room` | room-close | 방 상태가 있으면 `SKIPPED`. 없으면 `users`·`conns`·`host-grace`·`published`·`member-version`·`host-stale` 삭제, 원소 셋·`stale:`·`rooms`에서 제거, `conns` 값의 instanceId마다 색인에서 그 쌍 제거. 잠금 두 키는 남긴다 | `PURGED`·`SKIPPED` |
| 주인 없는 쌍 정리 `orphan-conns` | room-close 1분 대조(LIVE 방마다) | 방 상태 없음 `ABSENT`(쓰기 없음). `conns` 값의 instanceId마다 `instances` 점수를 보고, 점수가 없는 쌍에만 `remove` 규칙(마감 = 인자, instance 색인에서도 제거, 표시 남기기 포함), 사용자 마지막 연결이 나오면 예약. 점수가 있으면 오래됐어도 건드리지 않는다(`dead-instance` 몫) | `CLEANED`·`ABSENT`, 지운 쌍 수, 건 유예 0·1 |
| 복구 판정 `stale-claim` | 스윕 | 원소 없음 `GONE` · 점수 > 지금 `NOT_DUE` · 방 상태 없음 `ROOM_ABSENT`(표시·원소 삭제) · 표시 없음 `STALE`(원소 삭제) · 그 밖 `PROCEED`. 표시는 지우지 않는다 | 결과, `PROCEED`면 읽은 점수·현재 방장·현재 버전·(유예 버전, 부재 방장)… |
| 복구 완료 `stale-done` | 스윕(`onStaleGrace` 뒤, 같은 잠금) | 넘겨받은 표시 중 값이 그대로인 것만 다룬다. 다음 방장을 푼 표시는 지운다. 풀지 못한 표시(버전 v)는 v + 1의 표시나 버전 v + 1의 `host-grace`가 있으면 남기고 없으면 지운다(방장 버전은 오르기만 해 그 뒤로 단서가 생길 수 없다). 표시가 없으면 `stale:` 삭제. 넘겨받은 것과 다른 표시(새 표시·값이 바뀐 표시)가 있으면 원소 그대로(다음 스윕이 곧 처리), 단서를 기다리는 표시만 남았으면 원소를 인자 시각(지금 + 5초)으로 | 남은 표시 수 |

다른 슬라이스가 부르는 저장소 메서드(`PresenceRedisRepository`)의 이름·시그니처는 아래가 정본이다. 시각은 주입 `Clock`의 `Instant`이고, 마감(시각 + 60초)은 저장소가 설정값으로 계산해 넘긴다. 오류는 `DataAccessException` 그대로, `roomAbsent`는 스크립트의 `ABSENT`·`ROOM_ABSENT`다.

| 메서드 | 스크립트 · 부르는 곳 | 반환 |
|---|---|---|
| `candidates(String roomId, UUID absentHostId, UUID resolveTo)` — `resolveTo` 없으면 null | `candidates` · host-grace | `CandidateRead(boolean roomAbsent, long absentHostConnections, boolean resolveToConnected, List<Candidate> candidates)`, `Candidate(UUID userId, long joinScore)` |
| `handoverComplete(String roomId, UUID absentHostId, long expectedHostVersion, Instant now)` | `handover-complete` · host-grace | `HandoverResult(long absentHostConnections, boolean graceStarted)` |
| `hostAnnounce(String roomId, long hostVersion)` | `host-announce` · host-grace | enum `AnnounceResult` `ROOM_ABSENT`·`STALE`·`DUPLICATE`·`ANNOUNCE` |
| `hold(String roomId, UUID absentHostId, long expectedHostVersion, Instant now)` | `hold` · presence 스윕(host-grace `NO_CANDIDATE` 뒤) | enum `HoldResult` `ABSENT`·`STALE`·`HELD`·`RETRY` |
| `ensureTimers(String roomId, Instant now)` | `ensure-timers` · room-close 1분 대조·presence | `EnsureResult(boolean roomAbsent, boolean emptyStarted, boolean graceStarted, long viewerCount)` |
| `ensureTimersForCreatedRoom(String roomId, Instant now)` — `now`는 사건 시각 | `ensure-timers`(원인 `created`) · room-close `RoomCreated` | `EnsureResult` |
| `purgeRoom(String roomId)` | `purge-room` · room-close | enum `PurgeResult` `PURGED`·`SKIPPED` |
| `roomIndex()` | `SMEMBERS rooms` · room-close 1분 대조 | `Set<String>` — 253 키가 있는 방 ID |
| `removeOrphanConns(String roomId, Instant now)` | `orphan-conns` · room-close 1분 대조 | `OrphanResult(boolean roomAbsent, int removed, boolean graceStarted)` |

NOSCRIPT는 Spring Data Redis가 EVAL로 다시 부른다.

### 3.4 스윕 한 틱 (`TimerSweeper.sweepOnce()`)

1. 재동기화 대기이고 재구축 스레드가 비어 있으면 재동기화 제출 — 그 스레드에서 `SSCAN instance:{self}:conns`(1,000개씩)로 Redis 쪽 쌍을 먼저 모으고 로컬 표 스냅샷과 비교한다. 순간 장애면 멈추고 대기를 남긴다
2. 재시도 목록(§2)
3. `ZRANGEBYSCORE timers -inf 지금 WITHSCORES LIMIT 0 100`을 섞어 원소마다 — `vc:`는 §3.5의 스윕 경로, `grace:`·`empty:`·`stale:`는 `timer-lock`(못 잡으면 건너뜀) → claim → 아래 표 → `lock-release`(finally)
4. `ZRANGEBYSCORE instances -inf (지금 − 30초)`에서 자기를 뺀 서버마다 `dead-instance`를 `PARTIAL`이 아닐 때까지

순간 장애가 나면 그 틱을 끝낸다. 처리기 예외는 그 원소만 미루고 계속한다.

| claim 결과 → 처리기 결과 | 이어서 |
|---|---|
| `grace` `PROCEED` → `DELEGATED` | 없음 |
| `grace` `PROCEED` → `NO_CANDIDATE` | `hold` |
| `grace` `PROCEED` → `HOST_BACK`·`ROOM_ENDED` | `timer-done` |
| `grace` `EMPTY_FIRST` · 처리기 `RETRY`·예외(두 원소 공통) | `timer-postpone` 지금 + 5초 |
| `grace` `STALE_HOST` | 예약과 `ensure-timers`(서로 기대지 않고 둘 다, 실패는 모아 던짐). 빠진 기록·방송은 판정이 남긴 복구 원소 몫 |
| `stale` `PROCEED` | 예약 → `onStaleGrace` → 정상이면 `stale-done`(풀지 못한 표시 버전 전달, 다음 시도 시각 지금 + 5초) · 예외면 `timer-postpone` 지금 + 5초(표시 유지) |
| `empty` `PROCEED` → `ENDED`·`ROOM_GONE` | `ZREM` 원소 셋 |
| 그 밖 | 없음(스크립트가 정리) |

유예 원소의 판정·처리기 결과는 `grace.outcome`으로 센다 — `EMPTY_FIRST` → empty, `HOST_BACK` → host-back, `ROOM_ABSENT`·`ROOM_ENDED` → ended, `DELEGATED` → delegated, `HELD` → held. 태그 `cause`는 판정이 돌려준 원인이다.

### 3.5 발행 흐름 (`ViewerCountPublisher`)

- 요청: 훅·재시도·재구축 → 발행 실행기. 같은 방 요청이 대기 중이면 합친다(가장 이른 요청 시각을 남긴다).
- 처리: `vc-lock` → `BUSY`면 끝 → `member-diff` → `ABSENT`: `timer-done`(스윕 경로만) · `UNCHANGED`: 스윕 경로는 `timer-done`(읽은 점수), 요청 경로는 끝 · `CHANGED`: joined 닉네임 해소 → `HGET version`이 같을 때만 `RoomEventBus.publish(roomId, "room", "room.viewer-count", payload)` → `LobbyViewerCount.update(roomId, viewerCount)`.
- payload(모양은 계약 4-4): `viewerCount` = `HLEN`, `memberVersion`, `hostUserId`·`hostVersion`(스크립트가 읽은 현재 방장), `joined` = `{userId, nickname, nicknameCode, isHost}`(못 풀면 두 닉네임 필드 null, `isHost` = `hostUserId`와 같음), `left` = userId 배열.
- 발행·로비 갱신 실패는 지표만 남긴다. `LobbyViewerCount`의 `ABSENT`(252 로비 복구 전)는 오류가 아니다.
- `HostChanged` 리스너는 요청 대신 예약만 한다(2초 안 — 계약 4-4). 트리거는 사용자 첫·마지막 연결과 방장 변경뿐이다 — 같은 사용자의 둘째 기기는 발행하지 않는다.

### 3.6 설정·스레드

| 키 `yris.presence.*` | 기본값 | 비고 |
|---|---|---|
| `grace-period` · `empty-period` | 60초 · 60초 | SD-3·SD-4. 운영에서 바꾸지 않는다 |
| `sweep.interval` · `sweep.batch` · `retry-delay` | 1초 · 100 · 5초 | |
| `timer-lock-ttl` | 10초 | 평상 처리(다른 방 방장 가리기 + 후보 3명 × `changeHost` + 스크립트)는 1초 안. 겹쳐도 결과가 같아 중복 작업만 줄이는 값 |
| `heartbeat.interval` · `heartbeat.dead-after` · `heartbeat.rebuild-after` · `reserve-delay` | 5초 · 30초 · 20초 · 1초 | `rebuild-after`는 `dead-after`보다 작게 — 서버 사이 시계 오차 여유 10초 |
| `publish.threads` · `publish.queue` | 2 · 1,000 | |
| `retry.max-pairs` · `retry.batch` · `dead-instance.batch` | 10,000 · 200 · 200 | 조각 200쌍 = 스크립트 하나에 명령 약 2,000개 |
| `scheduling.enabled` | true | 테스트는 끄고 `sweepOnce()`·`beatOnce()`를 직접 부른다 |

- 시청자 수 잠금 2초는 계약 값이라 상수다. Redis 명령 시간 제한은 room-core 설정 500ms를 쓴다(훅이 STOMP·Tomcat 스레드에서 부른다).
- 스레드: 스윕 전용 스케줄러 1(fixedDelay) · 생존 갱신 전용 스케줄러 1(fixedRate — 스윕이 처리기에 묶여도 밀리지 않게) · 재구축 단일 스레드(대기 중이면 합침) · 발행 `ThreadPoolTaskExecutor`. STOMP 브로커 스케줄러와 공유하지 않는다. 모두 빈이 아닌 실행기다 — 실행기·스케줄러 빈을 두면 Boot 기본 실행기·스케줄러가 물러나 다른 작업이 엉뚱한 스레드로 간다. 수명 빈이 `start()`에서 만들고 `stop()`에서 닫아 재시작할 수 있게 한다.
- 종료: `PresenceLifecycle` 단계 2147481855 — bridge(2147481983) 뒤, 웹 서버 정지(2147481599) 앞. 순서:
  1. 정지 표시를 켠다 — 이후 `add`(훅·재시도·재구축·재동기화)는 `SessionLifecycleStoppedException`
  2. 스윕·생존 갱신 스케줄을 취소하고 재구축 스레드를 인터럽트해 멈춘다
  3. 진행 중 틱과 이미 스크립트에 들어간 `add`(진행 수 계수기)를 합쳐 최대 2초 기다린다
  4. `dead-instance`(자기, 강제, 끊김 시각 = 1의 시각)를 `CLEANED`까지 최대 3초 이어 부른다. 3초를 넘기거나 실패하면 멈춘다 — 생존 원소와 남은 쌍은 다른 서버가 30초 뒤 정리한다

  발행 대기열은 버린다(예약이 다른 서버 스윕으로 잇는다). 3의 대기를 넘겨 4 뒤에 끝난 `add`의 쌍은 room-close 1분 대조의 `orphan-conns`가 거둔다.

### 3.7 관측

- 지표(사용자·연결 id는 태그에 싣지 않는다. 운영 반출 경로는 없어 테스트·로컬·부하 시험에서 읽는다 — ARCH §7):
  - `yris.presence.hook.failed`(`op`, `kind` = transient·other) · `retry.pending`(게이지) · `retry.overflow`
  - `yris.presence.timer.fired`(`type` = grace·empty·vc·stale, `result` = claim·처리기 결과 소문자 — stale은 recovered·retry·room_absent·stale)
  - `yris.presence.grace.started`(`cause` = created·absent — 유예를 거는 모든 경로가 센다. created는 방을 만들 때 건 유예) · `grace.outcome`(`result` = delegated·held·host-back·empty·ended, `cause` = created·absent — created의 host-back은 방장의 첫 입장) — 유예 만료율(PRD §5 계측)은 `cause=absent`로 계산한다
  - `yris.presence.dead-instance.cleaned`(쌍 수) · `orphan.cleaned`(쌍 수) · `rebuild`(`trigger` = missing·resync)
  - `yris.presence.viewer-count.published` · `dropped`(`reason` = stale-version·absent·rejected) · `failed`(`target` = bus·lobby — 발행·로비 갱신 실패) · `delay`(요청 시각 → 발행 — 감지부터 반영까지의 서버 몫, PRD §5 계측)
  - `yris.presence.snapshot.members`(분포 — SD-9 남는 위험)
- 로그: 추가·제거·생존 갱신·발행은 0줄(SD-8). INFO 한 줄 `presence.timer`(`roomId`·`type`·`result` — 유예·빈 방·복구 원소의 `NOT_DUE`·`GONE` 밖 결과) · `presence.dead-instance`(`instanceId`·쌍 수 — `CLEANED`를 받은 쪽이 자기 조각 합계로 한 줄) · `presence.orphan`(`roomId`·쌍 수 — 0이 아닐 때) · `presence.rebuild`(`trigger`·방·쌍·ms). 재시도는 `presence.retry` 한 이름이다 — 한 차례 시작 WARN(`state` started·`pending`)과 비움 INFO(`state` cleared)가 번갈아 나오고, 넘침은 WARN(`state` overflow). 순간 장애가 아닌 오류는 ERROR 한 줄 `presence.hook.error`(`op`·`roomId`·예외 클래스). 마스킹 대상 로그지만(SD-13) IP·토큰·userId·connectionId를 싣지 않는다. 예외는 위임 처리기(225)의 `presence.handover`·`presence.handover.recovered`다 — 225 §3.8이 방장 ID(`previousHostId`·`newHostId`)를 싣도록 정했다(SD-8 위임 기록과 같은 값).

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

공통: 시계 T = 1,790,000,000,000(epoch ms), 유예·빈 방 60,000ms, 방 R1(방장 U1, 버전 0) 열림. 통합 테스트는 room-core `testFixtures`의 PostgreSQL·Redis Testcontainers 싱글턴, 이동 가능한 `Clock` 빈, 스케줄 끔으로 돈다. 서버 i1·i2는 한 JVM에 instanceId가 다른 presence 묶음 둘과 가짜 `LocalSessionRegistry`로 흉내 낸다. 잠금 만료는 키 삭제로 흉내 낸다(TTL이 Redis 실시간이라). 스크립트 단위 케이스는 Redis 컨테이너에 직접 실행하고, 경합은 `CountDownLatch`로 「claim 뒤 처리기 전」 같은 지점에 끼운다. 처리기·`RoomEventBus`는 대역(캡처), 닉네임은 `FixedDisplayNameResolver`, 「실물」이라 적은 곳만 room-core 실물이다(`RoomLifecycle`·`LobbyViewerCount`·`RoomAccess`는 기본 실물).

| # | 케이스 | 조건(Given) | 동작(When) | 기대 결과(Then) | 연결 |
|---|---|---|---|---|---|
| 1 | 첫 연결 | presence 비어 있음 | i1 c1(U2) `onRoomSubscribed`(R1) | `users`={U2:1}, `conns`={c1:"U2\|i1"}, `instance:i1:conns`∋"R1\|c1", `rooms`∋R1, 반환 (`ADDED`, 첫 연결 1, `HLEN` 1), 스크립트 직후 예약 `vc:R1` = T+1000, 발행 요청 1회 | FR-3 |
| 2 | 둘째 기기 | `users`={U3:1}(c2) | c3(U3) 구독 훅 | `users`={U3:2}, `HLEN` 1, 발행 요청 0회, 예약 없음 | FR-3, US-2-1 |
| 3 | 같은 쌍 재추가 | c1(U2)이 R1에 있음 | `add(c1, R1)` 다시 | `EXISTS`, `users`={U2:1} | NFR-3 |
| 4 | 두 기기 중 하나 끊김 | `users`={U3:2}(c2·c3) | c2 `onRoomReleased` | `users`={U3:1}, 발행 요청 0회 | FR-2, US-2-2 |
| 5 | 마지막 연결 끊김 | `users`={U2:1, U3:1} | c3(U3) `onDisconnected`({R1}) | `users`={U2:1}, 마지막 연결 1, 발행 요청 1회, 예약 `vc:R1` = T+1000, `empty:` 없음 | FR-2, FR-3 |
| 6 | 모르는 쌍 제거 | `conns`에 c9 없음 | `remove(c9, R1)` | `ABSENT`, `users` 불변, 0·음수 필드 없음 | NFR-3 |
| 7 | 한 연결 두 방 끊김 | c1(U2)이 R1·R2 구독, 두 방 모두 U2뿐 | `onDisconnected(c1, U2, {R1, R2})` | `remove` 2회, 두 방 `users`={}, `empty:R1`·`empty:R2` = T+60000 | FR-2 |
| 8 | 그 방만 해제 | c1이 R1·R2 구독 | R1 `onRoomReleased` | R1에서 U2 빠짐, R2 `users`={U2:1} | FR-2, US-2-2 |
| 9 | 끝난 방 추가 | R3 방 상태 hash 없음 | c1 R3 구독 훅 | `ROOM_ABSENT`, 예외 없음, R3 presence 키·원소·`rooms` 항목 0개 | FR-2, FR-8 |
| 10 | 끝난 방 제거 | R3 방 상태 없음, R3 `conns`={c1}, `users`={U2:1} | c1 R3 `onRoomReleased` | `conns`·`users`에서 빠짐, R3 원소 0개 | FR-6 |
| 11 | 불변식 경합 | 사용자 3·연결 5·방 2 | 스레드 4개가 무작위 `add`·`remove` 1,000회 | 모든 방에서 `users[u]` = `conns` 중 u 항목 수, 0 이하 필드 없음, `instance:i1:conns` = 모든 방 `conns`의 쌍 | NFR-3 |
| 12 | 추가 뒤 재확인 | c4-R1이 로컬 표 등록 뒤 `add` 직전에 로컬 표에서 빠짐(주입) | `onRoomSubscribed(c4, R1)` | `ADDED` 뒤 재확인이 `remove` 1회, `conns`에 c4 없음 | FR-2, NFR-3 |
| 12a | 이미 있던 쌍 재확인 | c4-R1이 Redis에 이미 있고(`EXISTS`) 로컬 표에서는 빠짐(주입) | `onRoomSubscribed(c4, R1)` | `EXISTS` 뒤 재확인이 `remove` 1회, `conns`에 c4 없음 | FR-2, NFR-3 |
| 13 | 추가 실패 | `add`가 `QueryTimeoutException`(주입) | c5 R1 구독 훅 → 로컬 표에서 빠진 뒤 `sweepOnce` | 훅이 `DataAccessException`을 던짐, 재시도 목록 (c5, R1) → 틱에서 `remove` 1회(`ABSENT`), 목록 비움 | FR-2 |
| 13a | 순간 장애 아닌 오류 | ① `add`가 스크립트 오류(`RedisSystemException`) ② c1(U2)이 R1·R2 구독, R1 `remove`만 스크립트 오류 | ① c5 R1 구독 훅 ② c1 `onDisconnected` | ① 같은 예외를 던짐, 재시도 목록 0, `hook.failed{add, other}` +1 ② 예외 없음, R1 ERROR 1줄·목록 0, R2 `remove` 성공 | FR-2 |
| 14 | 제거 실패 재시도 | `users`={U2:1}(c1), `remove`가 `RedisConnectionFailureException`(주입) | c1 끊김 훅 → Redis 회복 → 시각 S에 `sweepOnce` | 훅 예외 없음, 게이지 1 → S 틱에서 `remove` 성공, `empty:R1` = S+60000, 게이지 0 | FR-2, SC-1 |
| 15 | 재시도 대상이 다시 구독됨 | (c1, R1) `remove` 실패로 목록에 있음, 그 뒤 c1이 R1을 다시 구독해 로컬 표에 있음 | `sweepOnce` | 목록 처리는 `add`(`EXISTS`) — `conns`에 c1 남음, 목록 비움 | FR-2, NFR-3 |
| 16 | 재시도 중 Redis 멈춤 | 목록 50쌍, Redis 멈춤 | `sweepOnce` | 재시도의 Redis 호출 1회 뒤 그 단계 중단, 목록 50쌍 그대로 | SC-1 |
| 16a | 꺼낸 쌍 재실패 | 목록 (c1, R1), 재시도가 꺼내 맞추는 중 같은 쌍의 훅이 순간 장애로 다시 넣고(주입) 재시도의 `remove`도 순간 장애 / 종료 중이라 재시도의 `add`가 `SessionLifecycleStoppedException` | `sweepOnce` | 목록 (c1, R1) 1개(잃지 않고 합쳐짐), 그 틱 재시도 멈춤 / 목록에 도로 들어감 | FR-2, SC-1 |
| 17 | 끊김 중 첫 실패 | c1이 R1~R5 구독, 첫 `remove` 실패 | `onDisconnected` | Redis 호출 1회, 목록 5쌍, 예외 없음 | FR-2 |
| 18 | 목록 넘침 → 차이만 맞춤 | `retry.max-pairs` 3. Redis i1 색인 {R1\|c1(U2), R1\|c5~c8}(c5~c8은 로컬에 없음 — 넷째 `remove` 실패로 넘침), 로컬 표 {R1\|c1, R2\|c4(U3)}(c4는 Redis에서 지워 둠), Redis 회복 | `sweepOnce` → 재구축 스레드 끝까지 | 목록 비움 → c5~c8 `remove` 4회, c4 `add` 1회, c1 호출 0회, `dead-instance` 0회, `instances[i1]` 유지. Redis i1 쌍 = 로컬 표 쌍, `users[U2]`는 줄지 않음(left에 U2 없음), `retry.overflow` +1, `rebuild{resync}` +1 | FR-2, NFR-2 |
| 18a | 재동기화 중 새 넘침 | 18의 재동기화가 Redis 쪽 쌍을 모은 뒤 목록이 다시 넘침(주입) | 재구축 스레드 끝까지 → `sweepOnce` | 첫 재동기화가 끝나도 대기가 남아 다음 틱에 한 번 더 제출, `rebuild{resync}` +2 | FR-2, NFR-2 |
| 18b | 시작·비움 로그 짝 | 훅 스레드 8개가 순간 장애로 쌍을 넣는 동안 스윕이 재시도(로그 쓰기 지연 주입) | 반복 | `presence.retry` started·cleared가 번갈아 나오고 마지막은 cleared, cleared가 찍힌 순간 목록 0 | SC-1 |
| 19 | 방장 유예 시작 | `users`={U1:1, U2:1} | T에 c1(U1) 끊김 훅 | `host-grace`={U1, 0, held 0}, `grace:R1` = T+60000, `empty:` 없음, `grace.started` +1 | FR-5, US-4-1 |
| 20 | 유예 안 복귀 | 19 상태 | T+30000 U1 구독 훅 → T+60001 `sweepOnce` | `host-grace`·`grace:` 없음, 유예 해소 1, 처리기 0회, `grace.outcome{host-back}` +1 | FR-5, US-4-1, SC-2 |
| 21 | 방장 한 기기만 | `users`={U1:2} | U1 연결 하나 해제 | `host-grace`·`grace:` 없음 | FR-5, US-4-4 |
| 22 | 만료 — 위임 | `grace:R1` = T+60000, `users`={U2:1}, 처리기 `DELEGATED` | T+60001 `sweepOnce` | 처리기 1회 `GraceExpiry(R1, U1, 0, null)`, 스윕은 `host-grace`·원소를 건드리지 않음, 잠금 풀림 | FR-5, US-4-2 |
| 23 | 유예 경계 | `grace:R1` = T+60000 | T+59999 / T+60000 `sweepOnce` | 처리기 0회·원소 유지 / 처리기 1회 | FR-5 |
| 24 | 후보 없음 → 보류 | U1 T 끊김, U2 T+10000 끊김(`empty:R1` = T+70000), 처리기 `NO_CANDIDATE` | T+60001 `sweepOnce` | `hold` → `HELD`: `held`=1, `grace:` 없음, `empty:R1` = T+70000 유지, `grace.outcome{held}` +1 | FR-5, US-4-6 |
| 25 | 보류 해소 | 24 상태 | T+65000 U3 구독 훅 → T+65001 `sweepOnce` | `resolveTo`=U3, `grace:R1` = T+65000, `empty:` 없음 → 처리기 1회 `GraceExpiry(R1, U1, 0, U3)` | FR-5, US-4-6 |
| 26 | 보류 중 방장 복귀 | 24 상태 | U1 구독 훅 | `host-grace` 없음, `grace:`·`empty:` 없음, 이후 처리기 0회 | FR-5, US-4-6 |
| 27 | 해소 대상은 첫 사람 | 24 상태 | U3 구독 뒤 스윕 전 U2 구독 | `resolveTo`=U3 그대로 | FR-5, US-4-6 |
| 28 | 보류 끝까지 아무도 없음 | 24 상태 | T+70001 `sweepOnce` | 빈 방 처리기 1회, 위임 처리기 0회 | FR-5, FR-6, US-4-6 |
| 29 | 보류 스크립트 경합 | 처리기가 `NO_CANDIDATE`를 돌려준 직후 `hold` 전에 U2 구독 주입 | `hold` | `RETRY`, `held` 0, `grace:R1` = 지금 → 다음 `sweepOnce`가 처리기 호출 | FR-5 |
| 30 | 동시 만료 | `users`={U1:1}(방장이 마지막) | T 끊김 → T+60001 `sweepOnce`(원소 순서 두 가지 각각) | `grace:`·`empty:` 모두 T+60000. 빈 방 처리기 1회(`ENDED`), 위임 처리기 0회. 유예가 먼저면 `EMPTY_FIRST`로 미룬 뒤 빈 방 처리가 원소 셋을 지움 | FR-6, US-5-2 |
| 31 | 낡은 유예 — 새 방장 접속 | `host-grace`={U1, 0}, 실물 `/stub/rooms/R1/host`로 U2(연결 1)·버전 1 / 같은 조건에서 리스너의 `ensure-timers` 실패 주입 | 리스너(시각 S) → T+60001 `sweepOnce` | 리스너가 표시 {0: U1}·`stale:R1` = S를 남기고 `host-grace`·`grace:` 삭제, 위임 처리기 0회, 다음 스윕 복구가 `onStaleGrace` 1회(`[{0, U1, U2}]`, 현재 (U2, 1)) / 리스너의 예약은 그대로(`vc:R1` = S+1000), 스윕이 `STALE_HOST` → 표시 {0: U1}을 남기고 예약·`ensure-timers`로 같은 결과 | FR-5, NFR-3 |
| 31a | `STALE_HOST` 뒷일 격리 | 31 둘째 조건에서 스윕의 예약 실패 주입 / `ensure-timers` 실패 주입 | T+60001 `sweepOnce` | 둘 다 다른 하나는 불림, 예외는 모아 그 틱을 끝냄, 복구 표시·원소는 판정 스크립트가 이미 남김 | FR-5, NFR-3 |
| 32 | 낡은 유예 — 새 방장 부재 | `host-grace`={U1, 0}, 실물 `/host`로 U3(연결 0)·버전 1 | 리스너(시각 S) | 표시 {0: U1}, `host-grace`={U3, 1, held 0}, `grace:R1` = S+60000 | FR-5, NFR-3 |
| 33 | 위임 뒤 유예 보존 | 처리기 대역이 실물 `changeHost(R1, U2, GRACE_EXPIRED, 0)` → `handover-complete(R1, U1, 0)` 뒤 `DELEGATED`, U2 연결 0으로 주입 | 시각 S `sweepOnce` | `HostChanged` 리스너가 표시 {0: U1}을 남기고 `host-grace`={U2, 1}·`grace:` = S+60000을 걸고, 위임 완료는 유예를 입력 불일치로 지우지 않되(새 유예 0) 표시 {0: U1}과 `stale:R1`은 지움. 스윕 뒤에도 유예 하나 그대로, 복구 처리기 0회 | FR-5, NFR-3 |
| 34 | 위임 완료 단위 | ① `host-grace`={U1,0}, 현재 방장 U2(연결 1) ② ①에서 U2 연결 0 ③ `host-grace`={U2,1} ④ ①에 표시 {0: U1}·`stale:R1` ⑤ 표시 {0: U1, 1: U2}·`stale:R1`, 현재 (U3, 2) | ①~④ `handover-complete(R1, U1, 0)`(시각 S) ⑤ `handover-complete(R1, U2, 1)` | ① `host-grace`·`grace:` 없음, 새 유예 0 ② 새 유예 1: {U2, 1}·S+60000 ③ 그대로, 새 유예 0 ④ 표시·`stale:R1` 삭제 ⑤ 표시 둘·원소 그대로(앞선 {0: U1}이 있음) | FR-5 |
| 35 | 마감 뒤 복귀 경합 | `PROCEED` 직후 처리기 전에 U1 구독 주입, 처리기 `HOST_BACK` | `sweepOnce` | `add`가 `host-grace`·`grace:` 삭제, `timer-done` 무동작, U1 방장 유지 | FR-5, US-4-1, SC-2 |
| 36 | 처리기 `ROOM_ENDED` | 처리기 `ROOM_ENDED` | `sweepOnce` | `grace:R1` 삭제(읽은 점수) | FR-5 |
| 37 | 처리기 재시도 | 처리기 `RETRY` / 런타임 예외, 시각 S, 만료 원소 R1·R2 | `sweepOnce` | `grace:R1` = S+5000, 잠금 풀림, R2 처리는 계속 | FR-5, NFR-3 |
| 38 | 후보 읽기 | 입장 순서 {U1:100, U2:200, U3:200, U4:300, U5:400}, `users`={U2, U3, U4, U5}에서 ① 그대로 ② U2~U5 점수 모두 200 ③ U1 접속 ④ U5가 강퇴돼 입장 순서에 없음(`users[U5]` 1) ⑤ R3 방 상태 없음 ⑥ ①에 입장 순서 250명을 더하고 그중 225명 접속 | ①③④⑤ `candidates(R1, U1, U5)`(⑤는 R3) ②⑥ `candidates(R1, U1, 없음)` | ① [U2, U3, U4], `users[U1]` 0, 해소 대상 접속 1 ② U2~U5 넷 ③ `users[U1]` 1 ④ 해소 대상 접속 0, [U2, U3, U4] ⑤ `ROOM_ABSENT` ⑥ 229명(U2~U5와 접속한 225명, 입장 순 — 페이지 셋). 모두 쓰기 없음 | FR-5 |
| 39 | 방장 알림 선점 | ① 현재 버전 3, `announcedHostVersion` 없음 ② ① 뒤 현재 4로 바꿈 ③ 현재 1, `announcedHostVersion` 3(대체 초기화 뒤) ④ R3 방 상태 없음 | ① v = 3 → 3 → 2 ② i1·i2가 동시에 v = 4 ③ v = 1 ④ v = 1 | ① `ANNOUNCE`·`DUPLICATE`·`STALE` ② `ANNOUNCE` 합계 1 ③ `ANNOUNCE`, 필드 1 ④ `ROOM_ABSENT`, `member-version` 키 안 생김 | FR-5, NFR-3 |
| 40 | 생성 직후 다른 참여자가 먼저 접속 | T에 room-close 경로 `ensure-timers(R1, T)`(접속 0), T+10000 U2 구독, U1 접속 없음 | T+60001 `sweepOnce` | T에 `empty:`·`grace:` 모두 T+60000·`host-grace`={U1, 0}. U2 구독이 `empty:`만 지움. 위임 처리기 1회 | FR-5, FR-6 |
| 41 | 빈 방 취소 | `empty:R1` = T+60000 | T+30000 U2 구독 | `empty:` 없음 | FR-6, US-5-1 |
| 42 | 빈 방 만료 | `users`={}, `empty:R1` = T+60000, `vc:R1`·`grace:R1`도 있음, 처리기 `ENDED` | T+60001 `sweepOnce` | 빈 방 처리기 1회(R1), 원소 셋 모두 삭제 | FR-6, US-5-1 |
| 43 | 빈 방 경계 | `empty:R1` = T+60000 | T+59999 / T+60000 `sweepOnce` | 처리기 0회 / 1회 | FR-6 |
| 44 | 낡은 빈 방 원소 | 과거 점수 `empty:R1`, `users`={U2:1}(주입) | `sweepOnce` | `STALE`, 처리기 0회, 원소 삭제 | FR-6 |
| 45 | 빈 방 재시도와 새 원소 | 처리기 `RETRY`, 시각 S / 처리기 실행 중 U2 구독·해제를 주입(해제 시각 S+1000) | `sweepOnce` | `empty:R1` = S+5000 / 다시 걸린 원소 S+61000은 미룸에 덮이지 않음 | FR-6, NFR-3 |
| 46 | 끝난 방 원소 | `empty:R1` 있음, R1 방 상태 없음 | `sweepOnce` | `ROOM_ABSENT`, 원소 셋 삭제, 처리기 0회 | FR-6 |
| 47 | 처리기 `ROOM_GONE` | 처리기 `ROOM_GONE` | `sweepOnce` | 원소 셋 삭제 | FR-6 |
| 48 | 기본 빈 | 위임·빈 방 처리기 모두 기본 빈 | 만료 `grace:R1`·`empty:R2`로 `sweepOnce`(시각 S) | 둘 다 `RETRY` → 원소 S+5000, 방·방장 그대로 | FR-5, FR-6 |
| 49 | 2초 묶음 | `member-init`으로 버전 0 | T U2 구독, T+500 U3 구독 → 잠금 삭제 뒤 T+3000 `sweepOnce` → 잠금 삭제 뒤 T+6000 `sweepOnce` | T 발행 {`viewerCount` 1, `memberVersion` 1, joined [U2], left []}. T+500 발행 없음(`vc:R1` ≥ 잠금 만료). T+3000 발행 {2, 2, joined [U3]}. T+6000 `UNCHANGED`·`vc:` 삭제. 합계 2회 | FR-3, FR-4 |
| 50 | 2초 안 상쇄 | T 발행 직후 | T+300 U4 구독, T+800 U4 해제 → 잠금 삭제 뒤 T+3000 `sweepOnce` | 발행 0회, `vc:` 삭제, `published` 불변 | FR-4, SD-9 |
| 51 | 방장 변경만 | 접속 변화 없음, `member-version`={version 5, hostVersion 0} | `HostChanged(R1, U2, 1)`(시각 S) → S+1000 `sweepOnce` | `vc:R1` = S+1000, 발행 {`memberVersion` 6, joined [], left [], `hostUserId` U2, `hostVersion` 1} | FR-4 |
| 52 | 같은 방장 재발행 | `member-version.hostVersion` 1 | `HostChanged(R1, U2, 1)` 다시 → `sweepOnce` | 발행 0회 | FR-4, NFR-3 |
| 53 | 저장소 비었을 때 버전 | ① `member-version`·`published` 없음 ② `member-version`에 `announcedHostVersion`만 있음, `published` 없음. 둘 다 `users`={U1:1, U2:1}, 시계 1790000000000 | 발행 | 둘 다 `memberVersion` 1790000000000, joined [U1, U2], left [] | FR-4 |
| 54 | 발행 직전 버전 비교 | `member-diff`가 7을 만든 뒤 닉네임 해소 중 `version`을 8로 주입 | 발행 단계 | 7 안 보냄, `dropped{stale-version}` +1 | NFR-3 |
| 55 | 로비 갱신 | R1 `lobbySeq` 42 | `viewerCount` 3 발행 | `LobbyViewerCount.update(R1, 3)` 1회(실물), `viewers:all` 점수 30000042 | FR-3, US-2-4 |
| 56 | 끝난 방 발행 없음 | `vc:R1` 있음, R1 방 상태 없음 | `sweepOnce` | 발행 0회, 로비 호출 0회, `vc:` 삭제, `dropped{absent}` +1 | FR-3, FR-8 |
| 57 | 발행 서버 사망 | ① i1 U2 구독 스크립트 뒤 실행기 전에 멈춤 ② i1이 잠금만 잡고 `member-diff` 전에 멈춤 | ① T+1000 i2 `sweepOnce` ② T+1000 i2 `sweepOnce` → 잠금 삭제 뒤 `vc:R1` 점수 시각에 i2 `sweepOnce` | ① i2가 {1, joined [U2]} 발행 ② T+1000 `BUSY`로 `vc:R1` ≥ 잠금 만료, 다음 처리에서 i2가 발행 | FR-3, NFR-2 |
| 58 | 실행기 거절 | 발행 대기열 용량 1로 가득 | U2 구독 → T+1000 `sweepOnce` | 요청 버림, `dropped{rejected}` +1 → 스윕이 발행 | FR-3 |
| 59 | 같은 방 요청 합치기 | 실행기 멈춤(주입), R1 요청 10개 | 실행기 재개 | R1 처리 1회 | FR-3 |
| 60 | 잠금 못 잡음 | 다른 서버가 잠금 보유(남은 TTL 1500ms), `vc:R1` = S+500 | 요청 처리(시각 S) | `BUSY`, `vc:R1` ≈ S+1500(남은 TTL). 원소가 S+1800이었으면 그대로 | FR-3 |
| 61 | 강퇴는 나간 사람 | U4 접속 중 | 강퇴 회수로 U4 쌍 `onRoomReleased` → 발행 | left [U4] | FR-4, FR-9 |
| 62 | 닉네임 못 풂 | U3 해소 실패 | joined에 U3 | {userId U3, nickname null, nicknameCode null, isHost false} | FR-4 |
| 63 | 발행 실패 | `RoomEventBus.publish` 예외 | 발행 | 로비 갱신은 그대로 1회, 지표만, `version`은 올라간 채 | FR-3 |
| 64 | 스냅샷 members | `published`={U1, U2}, `version` 5, 방장 U1 | 참여자 U2 단건 | `members` = [{U1, 고정 해소기 닉네임, isHost true}, {U2, …, isHost false}], `memberVersion` 5, `DisplayNameResolver` 호출 1회(방장 포함) | FR-4, SD-9 |
| 65 | 스냅샷 null 조건 | 비참여자 U4 단건 / 비번방 R2 비참여자 / 끝난 R3 / `RoomAccess.find(R1)` | 조회 | 넷 모두 `members`·`memberVersion` null, `member-snapshot` 호출 0회 | FR-4 |
| 66 | 스냅샷 + 변화분 | 스냅샷 v5 {U1, U2} | 이벤트 v6 joined [U3] left [U2] 적용 | {U1, U3} = v6의 `published` | FR-4 |
| 67 | 버전 키 없는 스냅샷 | `member-version` 없음 | 참여자 단건 | `members` [], `memberVersion` 0, 키는 여전히 없음 | FR-4 |
| 68 | 스냅샷 viewerCount | R1 `users` 3명, `viewers:all` 점수 20000042(마지막 발행 2) / 끝난 R3 | 단건 | 3 / 0 | FR-3 |
| 68a | 끊겼다 다시 구독 | R1 `users`={U1, U2, U3, U4}(U4는 c4 하나), 발행 v5 | T c4 끊김 → 잠금 삭제 뒤 T+3000 c5(U4) 구독 → U4 단건 스냅샷 | T 발행 {`viewerCount` 3, `memberVersion` 6, left [U4]}, T+3000 발행 {4, 7, joined [U4]}, 스냅샷 `viewerCount` 4·`members`에 U4·`memberVersion` 7 | FR-2, FR-3, US-2-3 |
| 69 | PresenceQuery | `users`={U1:1} / 이어서 U1 끊김 / R1 방 상태를 지운 뒤(청소 전) | `connectedUsers`·`viewerCount`·`isConnected(U1)`·`isConnected(U2)` | {U1}·1·true·false / `isConnected(U1)` false / 빈 집합·0·false | FR-3 |
| 70 | RoomCreated 초기화 | 새 방 R5(버전 0) / `version` 3이 이미 있음 | 리스너 | `member-version`={version 0, hostVersion 0}, `rooms`∋R5 / 덮지 않음 | FR-4 |
| 71 | 생존 갱신 | i1, T | `beatOnce` / `instances`에서 i1을 지운 뒤 `beatOnce` | `instances[i1]`=T, `OK` / `MISSING`, 재구축 제출 1회 | NFR-2 |
| 72 | 기동 첫 갱신 | 새 서버 i3 기동(앱을 직접 띄움) | 가장 먼저 시작하는 수명 빈이 시작하는 순간(웹 서버 시작 전) | `instances[i3]` 이미 있음 — 첫 갱신은 빈 초기화 중 | NFR-2 |
| 73 | 죽은 서버 정리 | i2 마지막 갱신 T, i2 쌍 {R1\|c7(U1 방장), R2\|c8(U5)}, 다른 연결 없음 | T+30001 i1 `sweepOnce` | 두 쌍 제거, R1 `host-grace`={U1, 0}·`grace:R1` = T+60000, `empty:R1`·`empty:R2` = T+60000, `vc:R1`·`vc:R2` = T+31001, `instance:i2:conns`·`instances[i2]` 삭제, `cleaned` +2 | SC-1, NFR-2, SD-3 |
| 73a | 죽은 서버 조각 정리 | i2 마지막 갱신 T, i2 쌍 450개(R1~R9 각 50, 다른 연결 없음), 조각 200 | T+30001 i1 `sweepOnce` | `dead-instance` 3회(`PARTIAL` 200 → `PARTIAL` 200 → `CLEANED` 50), 앞의 두 번 뒤에는 `instances[i2]` 남음, 마지막 뒤 색인·생존 원소 없음, 아홉 방 `users` 비고 `empty:` = T+60000, `cleaned` +450 | SC-1, NFR-2 |
| 74 | 판정 경계 | i2 마지막 갱신 T | T+30000 `sweepOnce` | 정리 안 함 | SC-1 |
| 75 | 두 서버가 같은 죽은 서버 | i2 죽음, 쌍 450개 | i1·i3 같은 틱 | 쌍마다 계수 1번만 줄어듦, 두 서버 조각 쌍 수 합 450, `CLEANED` 1번, 늦은 쪽 마지막 호출은 `ABSENT` | NFR-3 |
| 76 | 죽었다 살아난 서버 | i2가 45초 멈췄다 돌아옴(정리 완료), 로컬 표 c7(U1 방장)·c8 | i2 `beatOnce` | `MISSING` → 재구축이 두 쌍 `add`, R1 `host-grace` 삭제, `empty:` 없음 | NFR-2 |
| 76a | 정리 도중 돌아온 서버 | i2 마지막 갱신 T, i2 로컬 표 쌍 450개, i1이 T+30001에 조각 하나만 지움(`PARTIAL` 200) | T+31000 i2 `beatOnce` → i1 `sweepOnce` | `MISSING`(점수가 20초보다 오래됨), `instances[i2]` = T+31000 → 재구축이 200 `ADDED`·250 `EXISTS`. i1 스윕은 i2를 고르지 않음. Redis i2 쌍 = 로컬 450 | NFR-2, SC-1 |
| 77 | Redis 전체 비움 | `FLUSHALL`, i1 로컬 표 R1 {c1 U1 방장, c2 U2} | `beatOnce`(시각 S) → 발행 | 실물 `RoomAccess.find(R1)` 1회(252 복구), `users`={U1:1, U2:1}, 유예 없음, 발행 `memberVersion` = 그때 시각(ms) | NFR-2 |
| 78 | 재구축 중 끊김 | 재구축이 R1 쌍 목록을 읽은 뒤 c2 끊김 주입 | 재구축 `add(c2)` | 재확인으로 제거, `users`에 U2 없음 | NFR-3 |
| 79 | 재구축 — 끝난 방 | 로컬 표에 R3(RDS ENDED) | 재구축 | R3 `add` 0회 | FR-8 |
| 80 | 재구축 find 실패 | R1 `find`가 RDS 예외 | 재구축 → 다음 `beatOnce`(`OK`) | R1 건너뜀 → 다음 갱신 때 R1만 다시, 성공 | NFR-2 |
| 81 | 스윕이 갱신을 막지 않음 | 처리기가 20초 멈춤(주입), 스케줄 켬 | 그동안 | `instances[i1]`이 5초마다 갱신, i2가 i1을 정리하지 않음 | NFR-2 |
| 82 | 종료 정리 | i1 나눠 닫기 뒤 쌍 1개 남음(재시도 목록의 제거), 재구축이 방 하나를 `find` 중(주입 대기) | 컨텍스트 종료 → 그 뒤 c9 `onRoomSubscribed`(재투입 흉내)·재구축 대기 풀기 | presence 단계가 bridge 단계 뒤·웹 서버 정지 전. 정지 표시 뒤 재구축의 `add` 0회, c9 훅은 `SessionLifecycleStoppedException`·Redis 호출 0. `dead-instance`(i1, 강제, 끊김 시각 = 정지 시각) `CLEANED`, `instances[i1]`·`instance:i1:conns` 없음 | NFR-2, SD-10 |
| 82a | 주인 없는 쌍 정리 | R1 `conns` = {c1: U1\|i1, c7: U2\|i9, c8: U3\|i8}, `users`={U1:1, U2:1, U3:1}, `instances`에 i1(지금)·i8(40초 전), i9 없음, `instance:i9:conns`∋"R1\|c7" / 같은데 현재 방장이 U2(버전 1) / R3 방 상태 없음 | `orphan-conns(R1, S)` / 같음 / R3 | c7만 제거(i8은 `dead-instance` 몫이라 그대로), `users`={U1:1, U3:1}, `instance:i9:conns` 없음, 반환 1, `vc:R1` = S+1000 / 추가로 `host-grace`={U2, 1}·`grace:R1` = S+60000 / `ABSENT`, 쓰기 없음 | NFR-2, NFR-3 |
| 83 | 두 서버 같은 틱 | 만료된 `grace:R1` | i1·i2 `sweepOnce` 동시 | 처리기 합계 1회 | NFR-3 |
| 84 | 잠금 만료 겹침 | 처리기가 12초 멈춤(잠금 10초), 처리기 대역이 실물 `changeHost` 호출 | i1 처리 중 잠금 삭제 뒤 i2 `sweepOnce` | 처리기 2회, 둘 다 기대 버전 0, RDS 버전 1(교체 1번) | NFR-3, SC-2 |
| 85 | 조건부 원소 연산 | 처리 중 `grace:R1`이 다른 점수로 다시 걸림(주입) | `timer-done` / `timer-postpone`(읽은 점수) | 둘 다 0, 새 원소 보존 | NFR-3 |
| 86 | ensure-timers | ① 접속 0 ② 접속 있음·방장 연결 있음 ③ 보류 중 ④ `host-grace`={U9, 0}·U1 연결 1 ⑤ 방 상태 없음 ⑥ `host-grace`={U1, 0}, 현재 (U2, 1)·U2 연결 0 | `ensure-timers(R1, S)` | ① `empty:`·`grace:` = S+60000, `host-grace`={U1, 0}, `HLEN` 0 ② `rooms`만 ③ 그대로 ④ `host-grace`·`grace:` 삭제, 표시 없음(같은 버전) ⑤ `ABSENT`, 쓰기 없음 ⑥ 표시 {0: U1}·`stale:R1` = S, `host-grace`={U2, 1}·`grace:` = S+60000 | FR-5, FR-6 |
| 87 | 방 키 청소 | R1 끝남(방 상태 없음), 복구 표시·`stale:R1` 있음 / 리셋으로 R1 다시 열림 | `purge-room(R1)` | 키 6개(`host-stale` 포함)·원소 셋·`stale:R1`·`rooms`·instance 색인의 R1 쌍 삭제, 잠금 두 키 남음 / `SKIPPED`, 쓰기 없음 | FR-6 |
| 88 | Redis 시간 제한 | Redis `CLIENT PAUSE` | 구독 훅 | Lettuce 명령 시간 제한 설정 500ms, 훅은 800ms 이하에 `DataAccessException` | NFR-2 |
| 89 | 연결 단위 로그 없음 | 구독·해제·갱신·발행 각 100회 | 로그 캡처 | 연결 단위 사건(구독·해제·갱신·발행)의 presence 로거 줄 0, connectionId가 실린 줄 0. 유예·빈 방 처리는 방 단위 INFO만 남고 userId가 없다 — 위임 처리기의 `presence.handover`·`presence.handover.recovered`에 실리는 방장 ID는 225 §3.8이 정한 필드(SD-8 위임 기록과 같은 값)라 이 판정 밖이다 | SD-8 |
| 90 | 대체 프로파일 | `stub` 프로파일, R1 | U2 토큰으로 CONNECT·R1 구독 / R1 모두 해제 뒤 60초 | `/topic/rooms/R1/room`에 `room.viewer-count` / `empty:R1`이 빈 방 처리기로 넘어감(대체 전용 분기 없음) | FR-3, FR-6 |
| 91 | 표시 남기기 | `host-grace`={U1, 0}, 현재 (U2, 1), 시각 S에서 ① U2 `add` ② U2(연결 1)의 연결 `remove` ③ U2(연결 1)의 쌍이 주인 없는 쌍인 `orphan-conns` ④ U2(연결 1)의 쌍이 죽은 서버 쌍인 `dead-instance` ⑤ `ensure-timers` ⑥ 마감 지난 `grace-claim` / `host-grace`={U9, 1}(같은 버전) | 각 스크립트 | 여섯 모두 `host-stale`={0: U1}. `stale:R1` = ①⑤⑥ S, ②③④ S+1000. 더 이른 `stale:R1`이 있으면 그대로 / 표시·원소 없음 | FR-5, NFR-3 |
| 92 | 복구 판정 | ① 원소 없음 ② 마감 전 ③ R1 방 상태 없음 ④ 표시 없음 ⑤ 표시 {0: U1, 1: U2}, 현재 (U3, 2) | `stale-claim(R1, S)` | ① `GONE` ② `NOT_DUE` ③ `ROOM_ABSENT`, 표시·원소 삭제 ④ `STALE`, 원소 삭제 ⑤ `PROCEED`·읽은 점수·U3·2·표시 둘, 표시 그대로 | FR-5 |
| 93 | 복구 완료 | 넘긴 표시 ① {0: U1 풂} ② {0: U1 못 풂}, 버전 1 표시·유예 없음 ③ ②인데 `host-grace` 버전 1 ④ ①인데 처리 중 새 표시 {1: U2} 생김 ⑤ ①인데 처리 중 표시 값이 U9로 바뀜 | `stale-done(R1, 다음 시도 S+5000)` | ① 표시·원소 삭제, 0 ② 같음 ③ 표시 남김, `stale:R1` = S+5000, 1 ④ {0} 삭제, 원소 그대로, 1 ⑤ 건드리지 않음, 원소 그대로 | FR-5, NFR-3 |
| 94 | 복구 스윕 분기 | 표시 {0: U1}, 현재 (U2, 1), 처리기 대역 정상 / 예외, 시각 S / 방 상태 없음 | `sweepOnce` | 예약 `vc:R1` = S+1000, `onStaleGrace` 1회 `StaleGrace(R1, U2, 1, [{0, U1, U2}])`, 표시·원소 없음, `timer.fired{stale, recovered}` +1 / 표시 그대로, `stale:R1` = S+5000, `result=retry` / 처리기 0회, `result=room_absent` | FR-5, NFR-3 |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- RDS 쓰기 없음. 키는 ARCH §4.2, 값은 §3.2. 누적 접속 시간(🔴 SD-12)은 두지 않는다 — 정해지면 `remove`의 「사용자 마지막 연결」 반환에 붙인다.
- 유예 기록 상태: 없음 →(방장 마지막 연결 제거·방장 연결 0 확인) 유예 →(만료 + 후보 없음, `hold`) 보류 →(방장 아닌 사용자의 첫 연결, `add` ⑥) 해소 대기 → 다음 스윕에서 위임 처리기. 해소 대상도 나가면 다시 보류. 어느 상태든 방장이 연결하면(`add` ⑤) 없음, 위임 완료는 옛 기록을 지우고 새 방장 연결이 0이면 곧바로 새 유예다.
- 복구 표시 상태: 없음 →(낡은 유예를 지우는 스크립트, 표시 남기기) 표시 → 복구 스윕이 다음 방장을 풀면 지움, 못 풀면 단서(한 칸 위 표시나 유예)가 있는 동안만 남음. 위임 완료는 자기 버전 표시를 앞선 표시가 없을 때 지우고, 방 상태가 없으면 복구 판정·방 키 청소가 지운다.
- 트랜잭션 경계: 스크립트 하나가 원자 단위다. 스크립트 사이(claim → 처리기 → `hold`·`timer-done`)는 방 처리 잠금·점수 조건부 원소 연산·252 포트의 멱등과 기대 버전으로 겹침을 막는다.
- ARCH §4.2 불변식을 지키는 스크립트:
  - 연결 수 — `add`·`remove`·`dead-instance`·`orphan-conns`
  - 접속 0이면 빈 방 원소 — `remove`·`ensure-timers`
  - 방장 연결 0이면 유예 또는 보류(빈 방 원소와 별개) — `remove`·`ensure-timers`·`handover-complete`, 남는 틈은 room-close 1분 대조
  - `conns`의 instanceId는 생존 집합에 있거나 정리된다 — `dead-instance` 조각 정리, 정리 중 돌아온 서버는 `heartbeat` `MISSING` 뒤 재구축, 놓친 쌍은 `orphan-conns`
  - 스냅샷 목록·버전 함께 읽기 — `member-snapshot`

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- 선행 머지: room-core(방 상태 hash·입장 순서·`RoomLifecycle`·`LobbyViewerCount`·`RoomAccess.find`·수명 사건·`lock-release`·`Clock`·Redis 시간 제한·`testFixtures`) → connection → 이 슬라이스.
- connection에서 받는 것: `SessionLifecycleListener`와 기본 빈 · `LocalSessionRegistry`의 `instanceId()`·`hasPair`(잠금 없는 읽기)·(연결, 방) 스냅샷 · 쌍마다 한 번 훅 · `onRoomSubscribed` 예외 때 되돌리기(`onRoomReleased` 포함)와 재시도(같은 순간 장애 판정) · `SessionLifecycleStoppedException` 정의와 받으면 재시도·통지 없이 버리기 · 종료 단계 값.
- 후행과 교체 지점:
  - host-grace — `HostDelegationHandler` 기본 빈 대체(`onStaleGrace` 포함). 그 전에는 유예가 만료돼도 방장이 그대로고, 복구는 기록·사건 없이 표시만 정리한다.
  - room-close — `EmptyRoomHandler` 기본 빈 대체와 1분 대조의 `removeOrphanConns` 호출. 그 전에는 빈 방이 끝나지 않고 끝난 방의 presence 키와 주인 없는 쌍이 남는다(개발 환경 한정).
  - bridge — `RoomEventBus` 실제 구현. 그 전 발행 검증은 `LocalRoomEventBus`(서버 한 대)이고 서버 여러 대 케이스는 Redis 공유만 검증한다.
- 252: 비번방 비참여자 단건의 `members`·`memberVersion` null(비번방 SPEC 가림 표), `DisplayNameResolver` 실물(FDH-262, 그 전과 `stub`은 고정 해소기), 로비가 `viewers:all`을 읽는다(로비 SPEC).
- 다른 트랙: B는 방장 부재를 `PresenceQuery.isConnected`로 묻는다(조용한 끊김은 30~40초 뒤 false). C 클린챗 화면은 새 필드를 무시해도 된다. `stub`에서도 presence는 실물이다(계약 9-1).

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `common.presence` 인터페이스·레코드, 두 처리기 포트와 기본 빈, `yris.presence.*` 설정 바인딩  (→FR-3, FR-5, FR-6)
- [ ] 2. `PresenceRedisRepository`와 §3.3 스크립트 전부  (→NFR-3)
- [ ] ✅ 체크포인트: 스크립트 단위 케이스 3·6·9·10·11·34·38·39·82a·85·86·87·91·92·93
- [ ] 3. `PresenceService` — 훅 구현, 추가 뒤 재확인, 재시도 목록과 재동기화  (→FR-2)
- [ ] ✅ 체크포인트: 케이스 1~18·12a·13a·16a·18a·18b
- [ ] 4. `ViewerCountPublisher`·발행 실행기, 리스너 둘  (→FR-3, FR-4)
- [ ] ✅ 체크포인트: 케이스 49~63·70
- [ ] 5. `TimerSweeper` — 유예·빈 방·확인 발행·죽은 서버 분기(§3.4)  (→FR-5, FR-6)
- [ ] ✅ 체크포인트: 케이스 19~48·31a·73~75·73a·83~84·94
- [ ] 6. `InstanceHeartbeat`·`PresenceRebuilder`·`PresenceLifecycle`  (→NFR-2)
- [ ] ✅ 체크포인트: 케이스 71~72·76~82·76a·88
- [ ] 7. `PresenceQueryImpl`과 room 스냅샷 조립 가산  (→FR-3, FR-4)
- [ ] ✅ 체크포인트: 케이스 64~69·68a, room-core 기존 케이스 회귀
- [ ] 8. 관측(§3.7)  (→SC-1, SC-2)
- [ ] ✅ 체크포인트: 케이스 1~94 전부(a·b 붙은 케이스 포함), ArchUnit(`common` → `presence` 참조 없음)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 서버끼리 시계 오차 → 마감이 서버마다 앞뒤로 밀린다. 태스크 시계 오차는 재지 않았고 판정 단위(초)보다 작다는 전제다.
- Redis 일시 장애 → 끊긴 연결은 재시도가 성공할 때까지 접속으로 남는다(시청자 수가 부풀고 빈 방·유예가 늦게 걸린다). 오래가면 목록 상한 뒤 재동기화한다.
- 대량 끊김 → 한 틱 100원소라 300방은 몇 틱에 나뉘고 빈 방 종료는 처리기 소요만큼 늘어난다. 서버 여러 대가 나눠 처리한다.
- 죽은 서버 정리는 200쌍 조각마다 스크립트 하나라 공유 Redis를 한 번에 오래 막지 않는다(쌍마다 명령 약 10개). 부하 시험에서 1만 쌍 정리 소요(조각 50개)와 그동안 다른 호출의 지연을 잰다.
- 30초 가까이 멈췄다 돌아온 서버 → 점수가 20초보다 오래됐으면 정리가 시작됐는지와 무관하게 재구축한다. 조각 정리 도중 되살아나 남은 조각이 `ALIVE`로 멈추면 이미 지워진 쌍이 영영 빠지기 때문이다.
- 기동 첫 갱신이 실패한 채 받은 연결 → 첫 성공 갱신 전에 1분 대조를 만나면 그 쌍이 주인 없는 쌍으로 지워지고, 다음 갱신의 `MISSING` 재구축이 5초 안에 되돌린다.
- 발행 서버가 `member-diff` 뒤 발행 전에 죽음 → 그 변화분은 나가지 않고 다음 변화분의 버전 틈으로 클라이언트가 스냅샷을 다시 받으며, 로비 점수는 room-close 1분 대조가 다시 쓴다. 창이 닉네임 해소(최대 300ms) 정도라 수용한다.
- 해소 대기 중(스윕 전, 1초 안) 원래 방장이 돌아옴 → 방장 유지(`add` ⑤, host-grace `HOST_BACK`과 같은 규칙).
- 조용한 끊김 → 방장 부재는 감지 30~40초 + 유예 60초로 최대 약 100초다(ARCH §7).
- 복구 표시에는 TTL이 없다. 방장 버전은 오르기만 해 단서 없는 표시는 복구 완료가 지우므로 오래 남지 않는다. 처리기 예외가 이어지면 5초마다 다시 부르고 표시는 남는다.
- Redis 비움 직후 → 252 로비 복구 전의 `LobbyViewerCount` `ABSENT`는 오류가 아니고 1분 대조가 맞춘다. 첫 발행 전 스냅샷은 `members` []·`memberVersion` 0이다.
