# Spec: 같이보기 실시간 접속·참여 상태 — 방장 유예·위임 (host-grace)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-253-host-grace |
| 도메인 | BE |
| 목적 | 유예가 끝난 방의 방장 위임 처리기, `room.host-changed` 방송, 위임 기록 테이블과 `HANDOVER` 작성기를 구현하는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-253 (Approved) · ARCH-FDH-253 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-07 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`US-n`·`NFR-n`·`SC-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html) · 「room-core」 = [SPEC-FDH-252-room-core](../../fdh-252-방-생성-입장-권한/fdh-222-공개방-기반-서버/spec.md) · 「presence」·「room-close」·「connection」·「bridge」 = 이 스토리의 SPEC FDH-223·226·221·267. §4 케이스 표의 `#`는 이 문서 로컬 번호다. 키·테이블·계약의 정본은 ARCH §4·§5와 계약이고 여기서는 구현 수준 세부만 더한다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-api`의 `presence` 패키지 안 host-grace 몫 한 PR
  - 위임 처리기 — presence가 정의한 포트의 구현(후보 선택·기대 버전 `changeHost`·위임 기록 제출·위임 완료 확인), 낡은 유예 복구(빠진 위임 기록·방장 변경 사건 잇기)
  - `HostChanged` 방송 리스너 — 닉네임 해소, 중복 방송 거르기, `room.host-changed` 발행
  - Flyway 마이그레이션 `room_host_handover`, `HANDOVER` 기록 클래스·작성기·저장소
  - 위임 관측(로그·지표)
- 도메인: BE
- 연결: PRD [FR-5, FR-10, US-4, NFR-1, NFR-2, NFR-3, SC-2] / Architecture [§3 Backend(`presence` — `HostDelegation`·수명 사건 리스너), §4.1, §4.2, §5.2, §6 D-4·D-6·D-12·D-14·D-19, §7, §8, §11] / 장부 [SD-3, SD-8, SD-14]
- 이 슬라이스 밖(경계만):
  - presence — 위임 처리기 포트 정의와 기본 빈, 스윕·방 처리 잠금·재확인, 보류 스크립트 호출, 이 문서가 부르는 스크립트 셋(§3.2)의 작성, 복구 표시를 남기는 스크립트와 복구 원소 판정·복구 완료(§3.10), `HostChanged` 확인 발행 예약과 `ensure-timers` 호출
  - room-close — `RoomEnded` 뒤 253 키·타이머 원소 청소, 1분 대조
  - connection·bridge — `RoomEventBus` 전달(서버 한 대 안·서버 사이)
  - 252 — `changeHost`·`changeHostUnlessHostingElsewhere`(교체 스크립트 시간 초과 뒤 다시 읽기 포함 — §3.3)·`hostsElsewhere`·`alignHostIfAhead`·기록 실행기·`DisplayNameResolver`(room-core §2·§3.9)

## 2. 동작 명세 (Behavior Spec — EARS)

### 위임 처리기 (→FR-5, US-4, SD-3, ARCH §6 D-4)
- WHEN presence 스윕이 재확인을 통과한 유예 원소로 위임 처리기를 부르면, THE SYSTEM SHALL 후보 읽기 스크립트를 한 번 돌려 부재 방장의 접속 수·보류 해소 대상의 상태·접속 중인 후보 전부를 받는다.
- IF 부재 방장의 접속 수가 1 이상이면, THEN THE SYSTEM SHALL `changeHost`를 부르지 않고 `HOST_BACK`을 돌려준다.
- WHEN 보류 해소 대상(보류 중 원래 방장이 아닌 첫 접속자 — SD-3)이 입장 순서에 있고 접속 중이면, THE SYSTEM SHALL 그를 첫 후보로 두고 나머지를 입장 순으로 잇는다.
- THE SYSTEM SHALL 입장 점수가 같은 후보끼리 주입한 난수 생성기로 섞는다.
- WHEN 시도 순서(해소 대상 포함)가 정해지면, THE SYSTEM SHALL `RoomLifecycle.hostsElsewhere(roomId, 순서)`를 한 번 불러 다른 열린 방의 방장을 가리고, 그 밖의 후보를 순서대로 먼저, 가린 후보를 같은 순서로 맨 뒤에 둔다(SD-3, ARCH §6 D-19).
- WHEN 후보에게 넘길 때, THE SYSTEM SHALL 앞쪽 후보에게는 `changeHostUnlessHostingElsewhere`를, 맨 뒤 후보에게는 `changeHost`를 부른다 — 접속 후보가 모두 다른 열린 방의 방장이면 그중 입장이 가장 이른 사람이 두 방의 방장이 된다.
- IF `hostsElsewhere`가 예외를 던지면, THEN THE SYSTEM SHALL 교체를 부르지 않고 `RETRY`를 돌려준다.
- WHEN 넘길 후보가 없어 `NO_CANDIDATE`를 돌려주려 할 때, THE SYSTEM SHALL 먼저 `RoomLifecycle.alignHostIfAhead(roomId, 유예 시작 버전)`를 불러 RDS 방장 버전이 앞서 있으면(앞선 처리의 교체가 RDS에만 커밋됨) 그 결과로 위임 기록·위임 완료 스크립트를 거쳐 `DELEGATED`를 돌려준다. 맞출 것이 없으면 `NO_CANDIDATE`, `room-ended`·`room-not-found`면 `ROOM_ENDED`, 그 밖 예외면 `RETRY`다.
- WHEN 후보가 있으면, THE SYSTEM SHALL `changeHost(roomId, 후보, GRACE_EXPIRED, 유예 시작 버전)`을 부르고, 후보를 바꿔 다시 부를 때도 같은 기대값을 넘긴다.
- IF 교체가 `not-a-member`를 던지거나 `HOST_ELSEWHERE`를 돌려주면, THEN THE SYSTEM SHALL 다음 후보로 넘어가되(`HOST_ELSEWHERE`면 — 앞쪽 후보가 가린 뒤 그 사이 다른 방의 방장이 됨 — 그를 맨 뒤로 보낸다) 한 번의 처리에서 교체를 3번까지만 부르고, 그 안에 넘기지 못하면 WARN을 남기고 `RETRY`를 돌려준다.
- IF `changeHost`가 `room-ended`·`room-not-found`를 던지면, THEN THE SYSTEM SHALL 다음 후보를 시도하지 않고 `ROOM_ENDED`를 돌려준다.
- IF `changeHost`가 그 밖의 예외(DB·Redis 시간 초과·연결 오류)를 던지면, THEN THE SYSTEM SHALL 다음 후보를 시도하지 않고 `RETRY`를 돌려준다.
- IF 접속 중인 후보가 없으면, THEN THE SYSTEM SHALL `NO_CANDIDATE`를 돌려준다(보류 스크립트는 presence가 부른다).
- IF 후보 읽기가 `ROOM_ABSENT`면, THEN THE SYSTEM SHALL `RoomAccess.find`로 252 복구를 한 번 태우고, LIVE면 후보를 다시 읽고, 끝났거나 없으면 `ROOM_ENDED`, 다시 읽어도 `ROOM_ABSENT`면 `RETRY`를 돌려준다.
- WHEN `changeHost`가 `CHANGED`나 `SAME`을 돌려주면, THE SYSTEM SHALL 위임 기록 조건을 보고 기록을 제출한 뒤 같은 잠금 안에서 위임 완료 스크립트를 부르고 `DELEGATED`를 돌려준다.
- IF 위임 완료 스크립트가 실패하면, THEN THE SYSTEM SHALL WARN을 남기고 `RETRY`를 돌려준다(기록은 이미 제출됐다).

### 위임 기록 (→FR-10, SD-8, ARCH §6 D-12)
- WHEN `changeHost`가 돌려준 버전이 유예 시작 버전보다 크고 돌려받은 방장이 부재 방장이 아니면, THE SYSTEM SHALL `HANDOVER` 기록을 252 기록 실행기에 제출하고 반영을 기다리지 않는다.
- IF 돌려받은 버전이 유예 시작 버전과 같거나 돌려받은 방장이 부재 방장이면, THEN THE SYSTEM SHALL 기록을 제출하지 않는다.
- WHEN 기록 실행기가 `HANDOVER`를 반영하면, THE SYSTEM SHALL §3.4의 한 문장으로 쓰고, 같은 `(room_id, host_version)`이 이미 있으면 첫 기록을 그대로 둔다.
- IF 반영할 방 행이 없으면, THEN THE SYSTEM SHALL ERROR 로그를 남기고 그 기록을 버린다.

### 낡은 유예 복구 (→FR-5, FR-10, NFR-3)
- WHEN presence 스윕이 복구 원소의 복구 표시를 `onStaleGrace`로 넘기면, THE SYSTEM SHALL 표시마다 바로 다음 버전의 방장을 알고 그가 부재 방장이 아닐 때만 `HANDOVER`(부재 방장 → 다음 방장, 유예 버전 + 1, `GRACE_EXPIRED`)를 제출하고, 지금 (방장, 버전)으로 `HostChanged`를 한 번 낸다.
- IF 표시의 다음 방장을 모르면, THEN THE SYSTEM SHALL 그 표시로는 기록하지 않는다.
- IF 방 상태가 없으면(지금 방장 없음), THEN THE SYSTEM SHALL 기록도 사건도 내지 않는다.

### 방장 변경 방송 (→FR-5, NFR-1, 계약 3-3·4-4)
- WHEN `HostChanged`가 발행되면, THE SYSTEM SHALL 전용 실행기에서 새 방장 닉네임을 풀고, 방장 알림 선점 스크립트가 `ANNOUNCE`를 돌려줄 때만 방 토픽에 `room.host-changed`를 한 번 발행한다.
- IF 선점 스크립트가 `DUPLICATE`(그 버전 이상을 이미 알림)·`STALE`(더 새 방장 변경이 반영됨)·`ROOM_ABSENT`(끝난 방)를 돌려주면, THEN THE SYSTEM SHALL 발행하지 않는다.
- IF 닉네임을 풀지 못하면(결과에 없음·core 장애), THEN THE SYSTEM SHALL `host.nickname`·`nicknameCode`를 null로 두고 발행한다.
- IF 선점 스크립트가 실패하면, THEN THE SYSTEM SHALL 발행하지 않고 WARN을 남긴다(presence 확인 발행이 2초 안에 현재 방장을 싣는다).
- IF 발행이 예외를 던지거나 실행기가 작업을 거절하면, THEN THE SYSTEM SHALL 지표와 WARN만 남기고 다시 시도하지 않는다. `changeHost`와 위임 처리는 영향을 받지 않는다.

### 관측 (→SC-2)
- WHEN 위임 처리가 끝나면, THE SYSTEM SHALL 결과마다 INFO 한 줄과 결과 태그 지표를 남기고, 위임 순간 부재 방장의 접속 수가 1 이상이었으면 별도 카운터를 올린다.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 위임 처리기 포트 (presence 정의, 이 슬라이스 구현)

포트는 `HostDelegationHandler.onGraceExpired(GraceExpiry)` → `DelegationOutcome`이다(이름·패키지의 정본은 presence). `GraceExpiry`는 `roomId`·`absentHostId`·`expectedHostVersion`(유예 시작 버전 — 유예를 건 스크립트가 읽은 252 방장 버전, ARCH §4.2 `host-grace`)·`resolveTo`(보류 해소 대상, 없으면 null)를 담는다. 처리기는 방 처리 잠금(presence, 10초) 안에서 presence 스윕 스레드로 불린다.

| 결과 | 뜻 | presence 후속 |
|---|---|---|
| `DELEGATED` | `changeHost` 성공(`CHANGED`·`SAME`)과 위임 완료 스크립트까지 끝남 | 아무것도 지우지 않는다 — 옛 유예 정리와 새 유예는 위임 완료 스크립트가 했다 |
| `NO_CANDIDATE` | 접속 중인 후보 없음(RDS 정렬도 없음) | 보류 스크립트 |
| `HOST_BACK` | 후보 읽기 때 부재 방장이 접속 중 | 원소 정리(유예는 연결 추가 스크립트가 이미 지웠다) |
| `ROOM_ENDED` | 끝난 방·없는 방 | 원소 정리. 키 청소는 room-close |
| `RETRY` | 시도 상한 초과·일시 오류 | 원소를 지금 + 5초로 미룬다 |

처리기는 예상한 실패를 예외로 던지지 않는다. 예상 밖 런타임 예외가 새어 나가면 presence가 `RETRY`와 같게 다룬다.

포트에는 기본 메서드 `onStaleGrace(StaleGrace)`가 더 있다(기본은 무동작, 이 슬라이스가 구현 — §3.10). `StaleGrace`는 `roomId`·`currentHostId`(방 상태가 없으면 null)·`currentHostVersion`·`marks`(유예 버전 오름차순 `Mark(graceHostVersion, absentHostId, successorHostId)`)를 담는다. `successorHostId`는 presence가 채운다 — 한 칸 위 표시의 부재 방장, 없으면 지금 버전이 유예 버전 + 1일 때 지금 방장, 둘 다 아니면 null. 이 메서드가 예외를 던지면 presence가 표시를 둔 채 복구 원소를 5초 미뤄 다시 부른다.

### 3.2 presence 스크립트에 요구하는 입출력

작성은 presence(ARCH §6 D-14 — 같은 스크립트를 두 SPEC이 열지 않게), 호출은 이 슬라이스다. 모든 스크립트는 서버 시계 `now`를 인자로 받는다.

| 스크립트 | 입력 | 동작 | 반환 |
|---|---|---|---|
| 후보 읽기 | roomId · 부재 방장 H · 해소 대상 T(없으면 빈 값) | 252 방 상태 hash가 없으면 끝. T가 입장 순서에 있고 `users[T]` > 0인지 본다. 입장 순서(252 `join-order` zset — room-core §3.4)를 점수 오름차순으로 100개씩 끝까지 읽어 `users` > 0이고 H·T가 아닌 사용자를 모두 모은다 — 한도가 있으면 앞쪽 후보가 모두 다른 방 방장일 때 뒤의 다른 후보를 놓친다 | `ROOM_ABSENT` 또는 {`users[H]`, T 접속 0·1, [(userId, 점수)…]} |
| 위임 완료 | roomId · H · 유예 시작 버전 · now(유예 마감은 presence 저장소가 설정값으로 계산) | `host-grace`의 부재 방장·버전이 입력과 같을 때만 `host-grace`와 `grace:{roomId}`를 지운다. `host-stale`에 (유예 시작 버전 → H) 표시가 있으면, 그보다 앞선 버전의 표시가 없을 때만 지우고 표시가 더 없으면 `stale:{roomId}`도 지운다. 앞선 버전의 표시가 있으면 남긴다. 그 뒤 `host-grace`가 없고 252 방 상태가 있으며 그 `hostId`의 `users`가 0이면, 빈 방 타이머 유무와 무관하게 `host-grace`{그 `hostId`, 그 `hostVersion`, 보류 아님}와 `grace:` now + 유예를 건다 | {`users[H]`, 새 유예 0·1} |
| 방장 알림 선점 | roomId · 사건의 hostVersion v | 252 방 상태가 없으면 `ROOM_ABSENT`. v < 252 `hostVersion`이면 `STALE`. `member-version` hash의 `announcedHostVersion`이 252 `hostVersion`보다 크면 낡은 값으로 보고 v로 덮어쓴 뒤 `ANNOUNCE`. 그 밖에 `announcedHostVersion` ≥ v면 `DUPLICATE`. 아니면 `announcedHostVersion` = v로 쓰고 `ANNOUNCE` | 네 값 중 하나 |

- 입장 순서에는 강퇴자가 없다(강퇴 스크립트가 지운다). 그래서 회수 전이라 아직 접속으로 남은 강퇴자는 후보가 되지 않는다.
- 위임 완료 스크립트가 입력 대조를 하는 이유: 잠금이 만료돼 겹친 다른 처리가 이미 새 방장 몫의 유예를 걸었으면 그것을 지우지 않아야 한다.
- 위임 완료가 복구 표시를 지우는 이유: 정상 위임에서도 `HostChanged` 리스너의 `ensure-timers`가 옛 유예를 낡았다며 표시로 남긴다. 기록·사건은 이 위임이 이미 냈으므로 지워 복구를 두 번 하지 않는다. 앞선 버전의 표시가 남아 있으면 이 표시의 부재 방장이 그 앞 칸의 다음 방장 단서라 지우지 않는다 — 나중에 복구가 다시 처리해도 기록은 (방, 버전) 한 행이고 방송은 선점 스크립트가 거른다.
- `announcedHostVersion`은 목록 변화분 스크립트가 쓰는 `hostVersion` 필드와 섞지 않는다. 섞으면 방장 변경이 목록 버전을 올리지 못한다.
- `announcedHostVersion` > 252 `hostVersion`은 대체 초기화가 방 행을 지우고 다시 넣어 버전이 0으로 돌아간 경우뿐이다. 이때 `DUPLICATE`로 거르면 초기화 뒤 방장 변경이 방송되지 않는다.

### 3.3 후보 시도와 기록 조건

- 시도 순서: T(접속 중일 때) → 후보 목록. 목록은 같은 점수끼리 묶어 각 묶음 안을 섞는다. 그 순서를 `hostsElsewhere`에 한 번 넘겨 받은 사용자를 맨 뒤로 미루고, 앞쪽은 `changeHostUnlessHostingElsewhere`, 맨 뒤는 `changeHost`로 한 처리에 합쳐 최대 3회 부른다.
- 앞쪽 후보는 `changeHostUnlessHostingElsewhere`가 그 사람 잠금 아래에서 한 번 더 본다(room-core §2) — 가리기와 교체 사이에 그가 다른 방의 방장이 되면(두 방의 위임이 같은 사람을 고른 경우 등) `HOST_ELSEWHERE`로 아무것도 바꾸지 않고, 처리기는 그를 맨 뒤로 보낸다. 그래서 두 방의 방장은 다른 후보가 없을 때만 생긴다.
- 후보가 없을 때의 RDS 정렬: 교체 스크립트가 RDS 커밋 뒤 실패하면 Redis는 부재 방장, RDS는 새 방장으로 갈라진다. 다음 처리의 교체는 0행 뒤 RDS 값으로 스크립트를 돌려 맞추지만, 접속 후보가 없으면 교체를 부르지 않으므로 `alignHostIfAhead`로 같은 정렬을 한다. 돌려받은 (방장, 버전)으로 기록 조건과 위임 완료를 그대로 탄다 — 새 방장이 접속해 있지 않으면 위임 완료가 그의 유예를 건다(케이스 8g).
- 기대값은 늘 `GraceExpiry.expectedHostVersion`이다. 교체가 이미 반영된 방에서는 `changeHost`가 `SAME`과 현재 (방장, 버전)을 돌려주고, DB 방장이 강퇴자로 갈라진 방은 room-core가 DB 버전으로 한 번 더 교체해 `CHANGED`를 돌려준다(room-core §2 쓰기 포트).
- 기록 조건(§2)은 「돌려받은 버전 > 유예 시작 버전이고 돌려받은 방장 ≠ 부재 방장」 하나다. 방장 교체는 유예 위임만 버전을 올리므로(PRD 비목표에 수동 위임) 유예 시작 뒤 오른 버전은 이 유예의 위임이다. 그래서 돌려받은 방장이 이번 후보가 아니어도 기록한다 — 앞선 처리가 교체를 반영하고 기록 전에 실패한 경우, 갈라진 방에서 강퇴 보정이 버전을 2 올린 경우, 그 보정 뒤 스크립트가 실패하고 재처리가 다른 후보를 고른 경우(케이스 11·13·25·25a)가 모두 여기에 든다. `previousHostId`는 늘 부재 방장이고, 두 번 제출돼도 UNIQUE로 한 행이다.
- 기록 제출은 위임 완료 스크립트보다 먼저다 — 스크립트 실패가 기록을 잃지 않게.
- 교체 스크립트가 순간 장애(Redis 명령 시간 제한 500ms 초과 등)로 끝나면 room-core `changeHost`가 방 상태를 한 번 다시 읽어, 요청한 (방장, 버전)이 이미 들어가 있으면 교체된 것으로 보고 `HostChanged`를 내고 `CHANGED`를 돌려준다(WARN `room.host.script-timeout-applied`). 명령 시간 제한은 클라이언트가 기다리기를 멈출 뿐이라 멈칫한 Redis가 풀린 뒤 스크립트가 서버에서 돌 수 있기 때문이다. 대체 조작 API 등 `changeHost`를 부르는 모든 곳에 해당한다. 다시 읽기도 실패하거나 값이 다르면 원래 예외가 올라와 이 처리기는 `RETRY`이고, 교체가 이미 반영됐으면 빠진 기록·방송은 다음 처리의 낡은 유예 복구(§3.10)가 잇는다(케이스 31a·31b).

### 3.4 `HANDOVER` 기록 (room-core §3.9)

- 기록 클래스 `HandoverRecord(String roomId, UUID previousHostId, UUID newHostId, long hostVersion, String reason, Instant at)` — `RoomRecord` 구현, `type()` = `HANDOVER`. 보류 목록 JSON은 room-core §3.9의 `{type, roomId, previousHostId, newHostId, hostVersion, reason, at}`.
- 값: `previousHostId` = `absentHostId` · `newHostId`·`hostVersion` = `changeHost` 결과 · `reason` = `GRACE_EXPIRED` · `at` = `changeHost`가 돌아온 순간의 주입 `Clock` 시각.
- 작성기 SQL(`JdbcClient`, room-core 선례): `INSERT INTO room_host_handover (room_id, previous_host_uid, new_host_uid, host_version, reason, handed_over_at) SELECT id, :prev, :new, :ver, :reason, :at FROM room WHERE room_uid = :roomUid ON CONFLICT (room_id, host_version) DO UPDATE SET host_version = room_host_handover.host_version`. 충돌해도 늘 1행을 건드려 첫 기록 값은 남고, 영향 0행은 방 행이 없다는 뜻이다(강퇴 기록 선례). `:roomUid`는 방 ID(`r_` + 16진 32자)를 UUID로 되돌린 값이다(room-core §3.3).

### 3.5 방송 리스너

- `@EventListener(HostChanged)`를 전용 실행기(스레드 1·대기열 1,000)에 비동기로 받는다. 스윕 스레드가 닉네임 조회(최대 300ms — 계약 2-3)에 묶이지 않고, 한 서버 안의 사건은 받은 순서로 처리된다.
- 순서: `DisplayNameResolver.resolve({newHostId})` → 선점 스크립트 → `ANNOUNCE`면 `RoomEventBus.publish(roomId, "room", "room.host-changed", {host{userId, nickname, nicknameCode}, reason, hostVersion})`. 봉투의 `eventId`·`at`은 버스 구현이 채운다(계약 5-1).
- 사건이 난 서버에서 한 번 발행하고 전달은 버스가 한다(서버 사이는 bridge). 브로커가 멈춘 동안(SD-14) 방송은 사라지고 클라이언트는 재구독 스냅샷의 `hostVersion`과 목록 변화분으로 맞춘다.
- 종료 때 실행기 대기분은 버린다 — 재접속 스냅샷이 현재 방장을 준다.

### 3.6 패키지 배치

- `presence.service` — `HostDelegation`(포트 구현) · `HostChangeBroadcastListener` · `HandoverRecordWriter`(`RoomRecordWriter` 구현)
- `presence.repository` — `HostHandoverRepository`(`JdbcClient`). 스크립트 셋은 presence의 `PresenceRedisRepository`로 부른다
- `presence.dto` — `HandoverRecord`
- 252는 `RoomLifecycle`·`RoomAccess`·`RoomRecordSubmitter`·`DisplayNameResolver`·`RoomEventBus`로만 부른다(backend-module 룰 5)

### 3.7 설정

| 키 | 값 |
|---|---|
| `yris.presence.handover.max-attempts` | 3 |
| `yris.presence.host-broadcast.queue-capacity` | 1,000(스레드 1 고정). 거절이면 WARN·지표 |
| 난수 생성기 | `RandomGenerator` 빈(일반 난수). 테스트는 고정 시드로 대체 |

### 3.8 관측

- INFO `presence.handover` — `roomId`·`previousHostId`·`newHostId`(없으면 null)·`hostVersion`·`result`·`tried`(`changeHost` 호출 수)·`previousHostConnections`(위임 완료 스크립트가 돌려준 `users[H]` — 그 반환이 있는 `delegated`에만 싣고, 그 밖 결과는 null로 찍힌다)·`deferred`(다른 열린 방의 방장이라 맨 뒤로 미룬 후보 수 — 그 사이 다른 방의 방장이 돼 보낸 후보 포함, 가리기 전에 끝나면 0)·`newHostElsewhere`(맨 뒤 후보에게 넘겨 그가 두 방의 방장이 됐는지). 시도 상한 초과는 같은 이름 WARN
- INFO `presence.handover.recovered` — 낡은 유예 복구 한 번에 한 줄. `roomId`·`newHostId`(지금 방장)·`hostVersion`(지금 버전)·`marks`(넘겨받은 표시 수)·`recorded`(제출한 기록 수)
- 지표 `yris.presence.handover`(태그 `result` = `delegated`·`no-candidate`·`host-back`·`ended`·`retry`) · `yris.presence.handover.previous-host-connected`(위임 순간 `users[H]` > 0) · `yris.presence.host-changed.broadcast`(태그 `result` = `sent`·`duplicate`·`stale`·`room-absent`·`failed`·`rejected`)
- SC-2의 「위임 순간 이전 방장의 접속 수」는 위 카운터와 로그 필드 둘로 낸다. 앱 지표는 운영 반출 경로가 정해지기 전까지 운영에서 보이지 않으므로, 운영 측정은 CloudWatch로 가는 로그의 `previousHostConnections`로 한다

### 3.9 대체 구현 (계약 9-1)

`POST /stub/rooms/{id}/host`는 처리기를 거치지 않고 `changeHost`를 부르므로 위임 기록은 없고, 방송은 이 리스너가 한다. 대상이 다른 열린 방의 방장이어도 바꾼다. 같은 요청을 반복하면 `SAME` 재발행은 선점 스크립트가 거른다. 대체 초기화로 방 버전이 0부터 다시 시작해도 남은 `announcedHostVersion`은 선점 스크립트가 낡은 값으로 덮어쓰므로 초기화 뒤 방장 변경도 방송된다(덮어쓰기는 presence 스크립트 몫, 케이스 20a). 대체 전용 조작 API는 더하지 않는다. `stub` 프로파일에서도 작성기·리스너는 같은 빈이다.

### 3.10 낡은 유예 복구

교체는 반영됐는데 교체 뒤 처리(기록 제출·`HostChanged`)가 빠지는 경우가 있다 — 교체 스크립트 시간 초과 뒤 다시 읽기도 실패, 교체 커밋 직후 처리 서버 종료. 그 유예는 방장 버전보다 뒤처진 낡은 유예가 되어 다른 스크립트가 지우거나 덮는다. 이때 빠진 것을 잇는 흐름이다. 스크립트·스윕은 presence(presence §3.3·§3.4), 기록·사건은 이 슬라이스다.

- 표시 남기기: 낡은 유예를 지우거나 덮는 스크립트 여섯(`add`·`remove`·`orphan-conns`·`dead-instance`·`ensure-timers`·`grace-claim`)이 지우기 전에, 유예 버전이 지금 방장 버전보다 작을 때만 `host-stale`에 (유예 버전 → 부재 방장)을 쓰고 복구 원소 `stale:{roomId}`를 건다. 같은 버전에 부재 방장만 다른 유예는 표시하지 않는다.
- 스윕: 복구 원소를 방 처리 잠금 아래에서 판정해 표시가 있으면 확인 발행을 예약하고 표시 전부를 `onStaleGrace`에 넘긴다. 끝나면 복구 완료 스크립트가 넘긴 표시를 정리하고, 처리기 예외면 표시를 둔 채 원소를 5초 미룬다.
- `onStaleGrace`: 표시마다 `successorHostId`가 있고 부재 방장과 다르면 `HandoverRecord(roomId, 부재 방장, 다음 방장, 유예 버전 + 1, GRACE_EXPIRED, 지금)`을 제출한다. 모르면 기록하지 않는다. 사건은 지금 (방장, 버전)으로 `HostChanged` 한 번이다 — 방송은 선점 스크립트가 같은 버전을 거르고 presence 리스너도 결과가 같다. 끝에 INFO `presence.handover.recovered`. 방 상태가 없으면(`currentHostId` null) 아무것도 하지 않는다.
- 다음 방장을 버전 한 칸씩만 잇는 이유: 방장 교체는 유예 위임만 버전을 올리므로 유예 버전 v 다음 칸 v + 1의 방장은 이 유예의 위임 결과다. 더 뛴 칸은 사이에 표시 없는 교체가 있어 이전 방장을 알 수 없다 — 틀린 행을 만들지 않게 기록하지 않는다.
- 같은 (방, 버전)이 정상 위임과 복구에서 두 번 제출돼도 UNIQUE로 한 행이다(§3.4).

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

공통: 방 R1(방장 U1, 버전 0), 사용자 U1~U5(U5는 테스트 전용), 고정 시계 T, 「유예 만료」 = presence가 넘긴 `GraceExpiry(R1, U1, 0, null)`. 「입장」은 입장 순서 점수.

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 정상 위임 | U2(입장 12:00:05)·U3(12:00:10) 접속, 유예 만료 | `changeHost(R1, U2, GRACE_EXPIRED, 0)` 1회 → `CHANGED`·(U2, 1). `HANDOVER {R1, U1, U2, 1, GRACE_EXPIRED, T}` 제출 1회 → `room_host_handover` 1행. `host-grace`·`grace:R1` 없음. `room.host-changed {host{U2, "영표", "000412"}, GRACE_EXPIRED, 1}` 1회. 결과 `DELEGATED` | FR-5, FR-10, US-4 |
| 2 | 입장 순 선택 | U2 비접속·U3 접속 | U3에게 위임, U2 호출 0 | FR-5 |
| 3 | 동점 무작위 | U2·U3 입장 점수 같음, 입장이 더 이른 U5 비접속. 시드 A / 시드 B | U2 / U3에게 위임. 두 시드 모두 U5 호출 0 | FR-5, US-4 |
| 3a | 동점 묶음이 상한을 넘음 | 점수 같은 접속자 U2·U3·U4·U5 | 후보 읽기가 넷 모두 돌려주고, 섞은 순서의 첫 사람에게 위임 | FR-5 |
| 4 | 옛 방장 복귀 | 후보 읽기 때 `users[U1]` = 1 | `changeHost` 0, 기록·방송 0, 결과 `HOST_BACK` | US-4, SC-2 |
| 5 | 강퇴 경합 | U2 `changeHost`가 `not-a-member`, U3 접속 | 같은 기대값 0으로 `changeHost(U3)` → `CHANGED`·(U3, 1). 기록 이전 U1·새 U3 | FR-5 |
| 6 | 시도 상한 | U2·U3·U5 모두 `not-a-member`, U4도 접속 | `changeHost` 3회, 네 번째 없음. 결과 `RETRY`, WARN 1줄, 기록·방송 0 | FR-5, NFR-3 |
| 7 | 끝난 방 | `changeHost`가 `room-ended` / `room-not-found` | 다음 후보 호출 0, 기록·방송 0, 결과 `ROOM_ENDED` | FR-5 |
| 8 | 후보 없음 | U1 말고 접속자 0 | `changeHost` 0, `hostsElsewhere` 0, 결과 `NO_CANDIDATE`(presence 통합: 보류 표시 1) | FR-5, US-4 |
| 8a | 다른 방 방장 뒤로 미루기 | U2(입장 12:00:05)는 R2의 방장(LIVE), U3(12:00:10) 접속 | `hostsElsewhere(R1, [U2, U3])` 1회 → {U2}, `changeHostUnlessHostingElsewhere(R1, U3, GRACE_EXPIRED, 0)`, U2 호출 0, INFO `deferred` 1·`newHostElsewhere` false | FR-5, US-4-7 |
| 8b | 다른 방 방장뿐 | U2(12:00:05)·U3(12:00:10) 모두 다른 LIVE 방의 방장 | `changeHost(R1, U2, GRACE_EXPIRED, 0)` 1회로 U2에게 위임(U2가 방장인 LIVE 방 2), `changeHostUnlessHostingElsewhere` 0, `HANDOVER` (U1 → U2, 1) 1행, INFO `deferred` 2·`newHostElsewhere` true, 방은 열린 채 | FR-5, US-4-7 |
| 8c | 앞쪽 후보가 모두 다른 방 방장 | 접속자 U2~U5 중 입장이 이른 U2·U3·U4가 다른 방 방장, U5는 아님 | 후보 읽기가 넷 모두 돌려주고 U5에게 위임(`changeHostUnlessHostingElsewhere` 1회, `changeHost` 0) | FR-5, US-4-7 |
| 8d | 해소 대상이 다른 방 방장 | `GraceExpiry(R1, U1, 0, U3)`, U3은 다른 방 방장, U2 접속 | U3은 맨 뒤 — 호출 0, U2에게 위임 | FR-5, US-4-7 |
| 8e | 가린 뒤 다른 방 방장이 됨 | 8a에서 `hostsElsewhere` 뒤 교체 전에 U3이 R3의 방장이 되도록 주입, U4 접속 / U4 없음 | `changeHostUnlessHostingElsewhere(U3)` → `HOST_ELSEWHERE`(R1 RDS·Redis 불변, `HostChanged` 0) → U4에게 위임, `tried` 2·`deferred` 2 / 맨 뒤에서 `changeHost(U2)`로 U2에게 위임(입장 순), `newHostElsewhere` true. 두 방이 같은 사람에게 동시에 넘길 때 한 방만 통하는 것은 room-core 62e | FR-5, NFR-3 |
| 8f | 가리기 실패 | `hostsElsewhere`가 DB 시간 초과 | 교체 0, 결과 `RETRY` | FR-5, NFR-3 |
| 8h | 시도 상한 안에 맨 뒤까지 못 감 | 앞쪽 U2·U3·U4 모두 `not-a-member`, 맨 뒤 U5(다른 방 방장) | 교체 3회 뒤 `RETRY`, `changeHost(U5)` 0, 기록 0 | FR-5, NFR-3 |
| 8g | 후보 없을 때 RDS 정렬 | RDS (U2, 1)·Redis (U1, 0)(교체 스크립트 실패), U2 끊김, 접속 후보 없음 | 교체 0, `alignHostIfAhead` → Redis (U2, 1), `HANDOVER` (U1 → U2, 1) 1행, `room.host-changed` 1회, 유예 {U2, 1}, 결과 `DELEGATED` | FR-5, FR-10, NFR-3 |
| 9 | 보류 해소 | `GraceExpiry(R1, U1, 0, U3)`, U3(입장이 U2보다 늦음)·U2 접속 | `changeHost(R1, U3, GRACE_EXPIRED, 0)` | FR-5, US-4 |
| 10 | 해소 대상 끊김 | 9에서 `users[U3]` = 0 / U2도 비접속 | U2에게 위임 / `NO_CANDIDATE` | US-4 |
| 10a | 해소 대상 강퇴 | 9에서 U3이 강퇴돼 입장 순서에 없음(`users[U3]` = 1) | U3 호출 0, U2에게 위임 | FR-5 |
| 11 | 겹친 처리 | 다른 서버가 이미 (U2, 1)로 위임하고 기록 전, 이 처리기가 U3을 먼저 고름 | `changeHost(U3, 0)` → `SAME`·(U2, 1), 버전 1 > 0이고 U2 ≠ U1이라 기록 제출(이전 U1·새 U2). 행 1, 첫 값 유지. 두 번째 `HostChanged(U2, 1)`은 선점 `DUPLICATE` → `room.host-changed` 합계 1회. 위임 완료 스크립트는 다른 처리가 건 유예를 지우지 않음 | NFR-3, SC-2 |
| 12 | 동시 두 처리기 | 두 서버 몫 처리기가 같은 R1 만료를 `CountDownLatch`로 동시에 처리 | 방장 변경 1회(버전 1), `room_host_handover` 1행, `room.host-changed` 1회 | NFR-3 |
| 13 | 부분 실패 재시도 | 첫 `changeHost(U2, 0)`이 RDS 커밋 뒤 Redis 스크립트에서 실패 → 5초 뒤 재처리, 그새 U2 끊겨 U3 선택 | 1차 결과 `RETRY`. 2차 `changeHost(U3, 0)` → `CHANGED`·(U2, 1), 기록 조건(버전 1 > 0·U2 ≠ U1)으로 기록(이전 U1·새 U2·1). 위임 완료가 `users[U2]` = 0을 보고 유예(버전 1, 마감 = 재처리 시각 + 60초) | FR-10, NFR-3 |
| 14 | 위임 직후 새 방장 끊김 | 후보 읽기 뒤 `changeHost` 전에 U2의 마지막 연결 제거 주입 / 같은 주입에 U2가 마지막 접속자라 빈 방 타이머도 걸림 / 주입 없음(U2 접속 중) | `host-grace`{U2, 1}·`grace:R1` T + 60초 / 빈 방 타이머가 있어도 같게 건다 / 유예 없음 | FR-5 |
| 15 | 기록 재시도·보류 | `HANDOVER` INSERT 첫 2회 실패 / 첫 시도와 재시도 3회가 모두 실패(4회) | 3회째 반영, 행 1 / 보류 목록에 `{type: HANDOVER, roomId: R1, previousHostId: U1, newHostId: U2, hostVersion: 1, reason: GRACE_EXPIRED, at: T}` 1건 → 30초 반영 뒤 행 1·목록 0 | FR-10 |
| 16 | 기록 중복 반영 | 같은 `HANDOVER`를 두 번 / 같은 (R1, 1)에 `newHostId` U3·시각 T+1초인 두 번째 기록 | 행 1, 오류 없음 / 행 1, U2·T 유지 | FR-10, NFR-3 |
| 17 | 방 행 없는 기록 | 없는 방 ID의 `HANDOVER` | ERROR 로그 후 버림, 보류 목록 0 | FR-10 |
| 18 | 닉네임 | 해소기가 U2 → {"영표", "000412"} / 결과에 없음 / core 장애 | 그 값으로 1회 / `nickname`·`nicknameCode` null로 1회 / null로 1회 | FR-5 |
| 19 | 옛 방장 권한 | 1 뒤 U1의 `requireHost(R1, U1)` | `not-host` | FR-5, NFR-1 |
| 20 | 대체 구현 | `stub`: `POST /stub/rooms/R1/host {U2}` / 같은 요청 반복 | `room.host-changed`(U2, 1) 1회, `HANDOVER` 0 / `SAME` 재발행, 추가 방송 0 | FR-5, 계약 9-1 |
| 20a | 대체 초기화 뒤 방송 | `stub`: R1에서 (U2, 1)·(U3, 2) 방송(`announcedHostVersion` 2) 뒤 `POST /stub/reset` → R1이 버전 0으로 다시 LIVE → `POST /stub/rooms/R1/host {U2}` | `room.host-changed`(U2, 1) 1회, `broadcast{result=sent}` +1, `announcedHostVersion` 1 | FR-5, 계약 9-1 |
| 21 | 방송 실패 격리 | `publish` 예외 / 실행기 대기열 가득 | `changeHost`는 정상 반환, `broadcast{result=failed}` +1 / WARN, `rejected` +1, 위임·기록 그대로 | FR-5 |
| 21a | 선점 스크립트 실패 | 선점 스크립트에 Redis 오류 주입 | 방송 0, WARN. (presence 통합) 2초 안 목록 변화분에 `hostUserId` U2·`hostVersion` 1 | FR-5, NFR-1 |
| 21b | 순서 뒤집힘·끝난 방 | `HostChanged(U3, 2)`를 먼저, 이어 `(U2, 1)` 처리 / 방이 끝난 뒤 도착한 `HostChanged` | (U3, 2)만 방송, (U2, 1)은 `stale` / 방송 0, `room-absent` | FR-5 |
| 22 | 종료 드레인 | 기록 실행기에 `HANDOVER` 대기 중 종료 신호 | 보류 목록으로 옮겨짐, 유실 0 | FR-10 |
| 23 | 방 종료와 경합 | `end(EMPTY_TIMEOUT)`이 먼저 / `changeHost` 커밋 뒤 `end`, 리스너는 종료 스크립트 뒤 실행 | `ROOM_ENDED`, 기록 0 / 기록 1행·방 `ENDED`, 방송 0(`room-absent`) | FR-5, FR-10 |
| 24 | Redis 유실 뒤 | Redis를 비운 뒤 재구축이 RDS 버전 0으로 유예를 다시 건 방 / 후보 읽기 직전 252 방 상태만 비움 | `changeHost(…, 0)` → `CHANGED`·(U2, 1) / `RoomAccess.find` 1회 뒤 다시 읽어 위임 | FR-5, NFR-2 |
| 25 | 강퇴자 방장 갈라짐 | RDS (U2, 1)·U2 강퇴, Redis (U1, 0), U3 접속 | `changeHost(U3, 0)` → `CHANGED`·(U3, 2), 기록(이전 U1·새 U3·2). 다음 스윕 반복 없음 | FR-5, NFR-3 |
| 25a | 갈라진 방 보정 뒤 재처리 | 25에서 1차 `changeHost(U3, 0)`이 RDS에 (U3, 2)를 커밋한 뒤 Redis 스크립트 시간 초과. 5초 뒤 재처리 때 U3 끊김, U4 접속 | 1차 `RETRY`·기록 0. 2차 `changeHost(U4, 0)` → (U3, 2), 버전 2 > 0이고 U3 ≠ U1이라 기록 제출 → `room_host_handover` 1행(이전 U1·새 U3·2). 버전 1 행 없음. 위임 완료가 `users[U3]` = 0을 보고 유예 {U3, 2} | FR-10, NFR-3 |
| 26 | 마이그레이션 | Flyway 적용 뒤 | §5 열·타입·NOT NULL·`uk_room_host_handover`·`fk_room_host_handover_room`(ON DELETE CASCADE) 확인. 기록이 있는 방 행 삭제 → 기록도 삭제 | FR-10 |
| 26a | 대체 초기화 | `stub`: R1에 위임 기록 1행(빈 방으로 끝난 R1 포함) 뒤 `POST /stub/reset` | 초기화 성공, R1 위임 기록 0 | 계약 9-1 |
| 27 | 회수 전 강퇴자 | U2 강퇴로 입장 순서에서 빠졌지만 `users[U2]` = 1, U3 접속 | U2 호출 0, U3에게 위임 | FR-5 |
| 28 | 관측 | 1 / `changeHost` 뒤 위임 완료 스크립트 전에 U1 재접속 주입 / 4·7·8·31 | INFO `presence.handover`(`result` delegated·`tried` 1·`previousHostConnections` 0), `yris.presence.handover{result=delegated}` +1 / `previousHostConnections` 1·`previous-host-connected` +1 / `previousHostConnections` null | SC-2 |
| 29 | 서버 여러 대 | (bridge 머지 뒤) 서버 i1이 위임, U3은 i2에 접속 | U3이 `room.host-changed` 1회 수신 | FR-5, NFR-1, NFR-2 |
| 30 | 처리 중 서버 종료 | `changeHost` 커밋 직후 기록 제출 전 처리 서버 강제 종료(리스너의 `ensure-timers`도 실패) | 다음 처리의 유예 판정이 `STALE_HOST`로 유예를 지우며 표시 {0: U1}을 남기고, 복구가 기록(U1 → U2, 1) 1행·`room.host-changed`(U2, 1) 1회를 잇는다. 방장 (U2, 1) 유지, 두 번째 교체 0, 위임 처리기 재호출 0 | FR-10, NFR-2, NFR-3 |
| 31 | Redis 시간 초과 | `changeHost` 안 Redis 명령이 500ms 초과, 교체 스크립트는 서버에서도 돌지 않음 | 결과 `RETRY`, 다음 후보 호출 0. 5초 뒤 재처리에서 위임 | FR-5, NFR-3 |
| 31a | 클라이언트만 시간 초과 | 교체 스크립트는 서버에서 실행됐고 클라이언트만 500ms 초과(Redis `CLIENT PAUSE` 700ms) | 방 상태를 다시 읽어 (U2, 1)을 확인해 교체로 보고 사건, WARN `room.host.script-timeout-applied` 1줄, 결과 `DELEGATED`. 기록 1행(U1 → U2, 1)·`room.host-changed` 1회·2초 안 목록 변화분(`hostUserId` U2·`hostVersion` 1) | FR-5, FR-10, NFR-3 |
| 31b | 다시 읽기도 실패 | 31a에서 다시 읽기도 시간 초과 | 1차 결과 `RETRY` — 방장은 이미 (U2, 1), 기록·방송 0, 유예 {U1, 0}은 5초 뒤로. 다음 처리의 유예 판정 `STALE_HOST`가 표시 {0: U1}을 남기고 복구 원소가 기록 1행·`room.host-changed` 1회·확인 발행 예약(2초 안 목록 변화분)을 잇는다. 위임 처리기 재호출 0, 끝나면 표시·복구 원소 없음. 그 사이 새 방장의 다른 연결 추가·1분 대조가 유예를 지워도 같고, U2가 나가 유예가 {U2, 1}로 덮이면 그 유예가 끝난 뒤 버전 2 기록(U2 → U3)도 남는다 | FR-10, NFR-3 |
| 32 | 복구 처리기 단위 | ① `StaleGrace(R1, U3, 2, [{0, U1, U2}, {1, U2, U3}])` ② `[{0, U1, null}]`, 지금 (U3, 2) ③ `[{0, U1, U1}]`, 지금 (U1, 1) ④ `currentHostId` null | ① 기록 (U1 → U2, 1)·(U2 → U3, 2), `HostChanged(R1, U3, 2)` 1회 ② 기록 0, `HostChanged(R1, U3, 2)` 1회 ③ 기록 0 ④ 기록·사건 0 | FR-10, NFR-3 |
| 33 | 정상 위임의 자기 표시 | 1에서 `HostChanged` 리스너의 `ensure-timers`가 옛 유예 {U1, 0}을 표시 {0: U1}로 남김 | 위임 완료가 표시와 복구 원소를 지움 → 복구 처리기 호출 0, 기록 1행·방송 1회 그대로 | NFR-3 |
| 34 | 복구가 다음 교체보다 늦음 | 31b에서 U2가 나가 유예 {U2, 1}이 걸린 뒤 ① 복구 처리기 예외가 다음 위임(U2 → U3, 2)이 끝날 때까지 이어짐 ② 스윕이 60초 넘게 멈췄다 한 틱에 복구 원소와 U2 유예를 처리(순서 무관) ③ 두 번째 교체도 반영 뒤 `RETRY` ④ 죽은 서버 정리가 60초 넘게 늦음 | 네 경우 모두 기록 두 행(U1 → U2, 1 · U2 → U3, 2), 끝나면 표시·복구 원소 없음. 위임 완료는 앞선 표시 {0: U1}이 있어 자기 표시 {1: U2}를 남기고, 복구 완료는 다음 방장 단서(한 칸 위 표시나 한 칸 위 버전의 유예)를 기다리는 표시를 남긴다 | FR-10, NFR-3 |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 마이그레이션 `V<머지 시점 최대 + 1>__create_room_host_handover.sql`(번호는 고정하지 않는다). 열은 ARCH §4.1을 따른다.

  | 열 | 타입 |
  |---|---|
  | `id` | BIGINT GENERATED ALWAYS AS IDENTITY PK |
  | `room_id` | BIGINT NOT NULL |
  | `previous_host_uid`·`new_host_uid` | UUID NOT NULL |
  | `host_version` | BIGINT NOT NULL |
  | `reason` | VARCHAR(32) NOT NULL — 값 목록 CHECK 없음(`backend/conventions.md`) |
  | `handed_over_at` | TIMESTAMPTZ NOT NULL |

  제약: `uk_room_host_handover (room_id, host_version)` · `fk_room_host_handover_room` → `room(id)` ON DELETE CASCADE. 방 행은 운영에서 지우지 않고, 대체 초기화(room-core §3.7)만 예시 방 행을 지운다 — CASCADE면 252가 253 테이블을 몰라도 초기화가 막히지 않는다(빈 방으로 끝난 R1은 `end(RESET)`을 거치지 않아 사건으로는 지울 계기가 없다). 사용자 열 색인은 두지 않는다(방 단위로만 읽는다). 보존·탈퇴는 SD-8(252 SD-9와 같음 — 별도 파기 작업 없음).
- 트랜잭션 경계: 처리기는 자기 트랜잭션을 열지 않는다. `changeHost`가 자기 커밋을 하고, 기록은 기록 실행기의 한 문장이며, Redis 스크립트는 각자 원자다.
- 상태 전이: ARCH §4.2의 방장 접속 전이 중 「만료 + 후보 있음 → 위임」과 「해소 대상 → 위임」의 실행(다른 방 방장을 맨 뒤로 미루는 후보 순서 포함)만 이 슬라이스다. 유예·보류 판정과 원소 조작은 presence다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- 선행 머지: room-core(`changeHost` 결과·DB 방장 강퇴 보정·`changeHostUnlessHostingElsewhere`(`HOST_ELSEWHERE`)·`hostsElsewhere`·`alignHostIfAhead`, 기록 실행기·`HANDOVER` 분기, `DisplayNameResolver`, `RoomEventBus`, testFixtures) · presence(포트와 기본 빈, 스윕·잠금·재확인, §3.2 스크립트 셋, 5초 재시도). 교체 지점: presence의 기본 빈(늘 `RETRY` — 상태를 바꾸지 않아 이 PR 머지 전에는 방이 보류로 빠지지 않는다)을 이 PR이 `HostDelegation`으로 대체한다.
- presence에 요구하는 것: §3.2의 입출력, 목록 변화분 스크립트가 「버전 키 없음」을 hash 존재가 아니라 `version` 필드 유무로 판정할 것(선점 스크립트가 `announcedHostVersion`만 든 hash를 만들 수 있다).
- connection 전: room-core 판 `LocalRoomEventBus`는 로그만 남기므로 방송은 버스 캡처 빈으로 `publish` 호출까지 검증한다.
- bridge 전: 서버 한 대로 검증한다. 케이스 29는 bridge 머지 뒤.
- FDH-262 전과 `stub`: `FixedDisplayNameResolver`. 테스트는 해소기 대역.
- FDH-228: 케이스 5·10a·25·27의 강퇴 상태는 강퇴 스크립트가 없으면 참여자·강퇴 set·입장 순서를 테스트가 직접 쓴다.
- room-close: `ROOM_ENDED` 뒤 253 키 청소.
- C 테스트 클라이언트의 방장 변경 알림 검증은 이 슬라이스 머지 뒤에 돈다(ARCH §11). 다른 트랙을 기다리는 대체 구현은 없다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 마이그레이션·`HandoverRecord`·`HostHandoverRepository`·`HandoverRecordWriter`  (→FR-10)
- [ ] ✅ 체크포인트: 케이스 15·16·17·22·26·26a
- [ ] 2. `HostDelegation` — 후보 읽기·섞기·시도 상한·`changeHost` 결과 매핑·기록 조건·위임 완료 호출, presence 기본 빈 대체  (→FR-5, FR-10)
- [ ] ✅ 체크포인트: 단위(Mockito, 고정 `Clock`·시드) 케이스 1~10a·8a~8h·13·25·25a·27·31·32, 통합(Testcontainers PostgreSQL·Redis, 스케줄 끔·`sweepOnce()` 직접 호출) 케이스 8a·8b·8g·11·12·14·23·24·30·31a·31b·33·34
- [ ] 3. `HostChangeBroadcastListener`와 전용 실행기  (→FR-5, NFR-1)
- [ ] ✅ 체크포인트: 케이스 18~21b(20·20a는 `stub` 프로파일 통합)
- [ ] 4. 관측(§3.8)  (→SC-2)
- [ ] ✅ 체크포인트: 케이스 28
- [ ] 5. (bridge 머지 뒤) 서버 두 대 통합  (→NFR-2)
- [ ] ✅ 체크포인트: 케이스 29

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 처리가 방 처리 잠금 10초를 넘김(가리기 쿼리와 교체 3번마다 DB 연결 대기 3초·쿼리 2초 — room-core §3.6 — 가 쌓이는 경우 등) → 다른 서버가 겹쳐도 기대 버전과 위임 완료 스크립트의 입력 대조로 교체 한 번·유예 하나다(케이스 11·12).
- 서버가 `changeHost` 뒤 기록 제출 전에 죽음 → 다음 처리의 낡은 유예 정리가 남긴 복구 표시로 빠진 기록·방송을 잇는다(케이스 30). 이미 제출한 기록이 기록 실행기 대기열에서 강제 종료로 사라지는 것은 ARCH §7 수용 그대로다.
- 복구 표시 사이에 표시 없는 교체(강퇴 보정 등)가 끼면 그 칸은 다음 방장을 몰라 기록하지 않는다 — 틀린 행 대신 빠진 행이다.
- 복구 처리기 예외가 이어지면 5초마다 다시 부르고 표시는 남는다.
- Redis 유실 → 보류 목록의 위임 기록을 잃는다(ARCH §7 수용). `announcedHostVersion`도 사라져 복구 뒤 같은 버전 방송이 한 번 더 나갈 수 있다 — 클라이언트는 큰 `hostVersion`을 채택한다.
- 브로커 중단(SD-14) → 방송만 멈추고 위임·기록은 계속된다.
- 대체 조작 `/host`가 유예 처리와 겹침 → 버전 조건으로 대체 조작 몫이 위임 기록으로 남을 수 있다. 부재 방장의 유예가 남은 방에서 `/host`로 방장을 바꿔도 복구가 (부재 방장 → 새 방장, 버전 + 1) 기록 한 행을 만든다. 운영의 방장 교체는 유예 위임뿐이고 `stub` 전용이라 수용.
- 방장 부재 상한(감지 30~40초 + 유예 60초 — ARCH §7)은 presence 몫이다. 이 슬라이스는 마감 뒤 스윕 한 번 안의 처리만 보장한다.
