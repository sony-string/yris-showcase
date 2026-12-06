# Spec: 같이보기 재생 싱크 — 재생 싱크 서버 (sync-api)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-233-sync-api |
| 도메인 | BE |
| 목적 | `yris-cowatch-api` `sync` 도메인: 방 재생 상태(Redis hash·Lua), 방장 보고 STOMP, 조회 REST, 침묵 스윕, 보고 간격, `SyncStateProvider`, 수명 사건 소비와 회차 사건 발행을 구현하는 명세 |
| 작성자 | 김영표 (BE, JIRA FDH-274) |
| 선행 문서 | PRD-FDH-233 (Approved) · ARCH-FDH-233 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-07 |

> 참조: `ARCH §n`·`LD-n`은 `architecture.md`,
> `FR-n`·`NFR-n`·`US-n`·`SC-n`은 `prd.md`, `SD-n`은
> 이 스토리 `decision.md`. 「계약 n-m」은 같이보기 공통
> 인터페이스 계약
> (`context/cowatch/interface-contract.html`)의 절.
> 「room-core」는 SPEC-FDH-252-room-core(FDH-222),
> 「presence」·「host-grace」·「room-close」·
> 「connection」은 FDH-253의 SPEC FDH-223·225·226·221,
> 「catalog」는 SPEC-FDH-230-catalog(FDH-264),
> 「sync-engine」·「sync-bar」는 같은 스토리 SPEC
> (FDH-276·277), 「ext-connection」은
> SPEC-FDH-234-ext-connection(FDH-278).
> §4 `#`는 이 문서 로컬 번호. 키·스크립트·내부 칸
> 이름은 이 문서 §3·§5, 와이어 이름과 뜻은 ARCH §4·§5가
> 정본.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-api` 한 PR
  - `sync` 도메인 전부(ARCH §3 Backend)
    - 입구: 보고 STOMP 하나,
      `GET /v1/rooms/{roomId}/sync`,
      `RedisSyncStateProvider`
    - 안쪽: 초기화, 침묵 스윕, 부하 단계, 수명 사건
      리스너, Lua 여섯(§5.2)
  - B 본문 `SyncStateResponse` 열아홉 칸(§3.2·§3.3).
    공유 타입 `SyncState`는 A 정의 그대로(SD-17)
  - A의 가짜 `FixedSyncStateProvider`를 `stub`
    프로파일 전용으로 옮김(SD-18, §6.1)
- 도메인: BE
- 연결
  - PRD: FR-1, FR-2, FR-3, FR-4, FR-6, FR-7, FR-9,
    FR-10, FR-14, FR-15, NFR-1, NFR-2, SC-1, SC-5,
    SC-6
  - ARCH: §3 Backend, §4, §5.1~§5.4, §6 LD-1·LD-2·
    LD-3·LD-4·LD-5·LD-10·LD-12·LD-13·LD-14·LD-15,
    §7, §8, §11
  - 장부: SD-5, SD-12, SD-17, SD-18, SD-19, SD-20,
    SD-23, SD-24, SD-26, SD-27, SD-28, SD-29,
    SD-30, SD-31, SD-32
- 착수: `develop`의 room-core·FDH-253·catalog
  (FDH-264) 실물 위(§6.1)

**이 슬라이스가 하지 않는 것**

- 방장 보고기, 참가자 판단·적용·안내 상태: sync-engine
- 화면·문구: sync-bar
- 확장 연결·구독·재연결: ext-connection(FDH-234)
- STOMP 설정·인터셉터·구독 검사·수신 속도 제한:
  FDH-253 connection
- 방장 유예·위임: FDH-253 host-grace. 유예 길이
  설정값만 읽음(SD-31)
- 회차 완료·빈 방으로 방 닫기: FDH-253 room-close
- 브리지 발행 대기열과 그 게이지: FDH-267. 읽기만
  (LD-13)
- 반영 속도 보고·집계(FR-12): 후속(LD-8)

## 2. 동작 명세 (Behavior Spec — EARS)

### 초기화 (→FR-6, FR-1, LD-1, SD-5, SD-20)
- WHEN `RoomCreated`를 받으면, THE SYSTEM SHALL 발행
  스레드에서 사건 스냅샷의 작품·범위와 작품 조회로
  시작 회차 0:00 `PREPARING` 상태를 만듦(§5.2
  `sync-init`)
- WHEN 상태가 없는 열린 방에 조회 REST·보고·침묵
  처리가 오면, THE SYSTEM SHALL `RoomAccess.find`로
  범위를 얻어 같은 초기 상태를 만든 뒤 그 처리를 한
  번 다시 함
- IF `find`가 empty이거나 `LIVE`가 아닌 방을
  돌려주면, THEN THE SYSTEM SHALL 상태를 만들지 않음
- THE SYSTEM SHALL 열린 방인지를 사건 스냅샷이나
  `find`로만 정하고 초기화 스크립트에서 A 키를 읽지
  않음. 그 사이 끝난 방에 생긴 상태는 다음 침묵
  처리가 지움(§5.3 `RESTORE_NEEDED`)
- WHEN 상태가 이미 있으면, THE SYSTEM SHALL 초기화를
  건너뜀
- THE SYSTEM SHALL 초기화 때 방송하지 않고 침묵
  예약만 둠(§5.5)

### 상태 제공 `current()` (→FR-1, SD-17~19)
- WHEN `SyncStateProvider.current(roomId)`가
  불리면, THE SYSTEM SHALL `sync-read` 한 번의
  결과로 §3.3 여섯 칸 `SyncState`를 돌려주고, B
  상태가 없으면 empty를 돌려줌
- THE SYSTEM SHALL `current()`에서 A 방 상태 hash와 열린
  방인지를 보지 않고 키를 만들거나 바꾸지 않음. 끝난 방의 스냅샷 `sync`를
  null로 두는 것은 A(room-core §3.3)
- WHILE `stub` 프로파일이면, THE SYSTEM SHALL
  `SyncStateProvider` 빈으로 A의
  `FixedSyncStateProvider`를 씀.
  `RedisSyncStateProvider`는 `stub` 밖 프로파일에만
- IF Redis 호출이 실패하면, THEN THE SYSTEM SHALL
  예외를 그대로 던짐(A 스냅샷의 5xx, room-core §3.2)

### 조회 REST (→FR-1, ARCH §5.3, SD-17, SD-20)
- WHEN 참여자가 `GET /v1/rooms/{roomId}/sync`를
  부르면, THE SYSTEM SHALL `RoomAccess.requireMember`
  뒤 B 상태만 읽어 응답 순간 기준으로 계산한 §3.3
  `SyncStateResponse`를 200으로 줌
- IF `requireMember`가 거절하면, THEN THE SYSTEM
  SHALL 그 슬러그로 응답함
- IF 상태가 없고 `find`가 끝난 방이나 empty를
  돌려주면, THEN THE SYSTEM SHALL B 키를 지우고 A
  `RoomAccessException`(`room-ended`·
  `room-not-found`)으로 응답함
- IF Redis·DB가 실패하면, THEN THE SYSTEM SHALL 503
  `sync-unavailable`로 응답함

### 방장 보고 (→FR-3, FR-4, NFR-1, SD-12, SD-24)
- WHEN `SEND /app/rooms/{roomId}/sync`가 오면, THE
  SYSTEM SHALL STOMP 수신 스레드에서 §3.1로 검사하고
  `RoomAccess.isHost`로 먼저 거른 뒤 `sync-op` 한
  번으로 판정과 전이를 끝냄(§5.3 「보고 흐름」)
- IF 검사가 실패하거나 `isHost`가 false면, THEN THE
  SYSTEM SHALL 작품 조회·초기화·`sync-read`·`sync-op`
  없이 버림. `RoomAccess.hostVersion`은 부르지 않음
- IF 보고를 받아들이지 않으면, THEN THE SYSTEM SHALL
  상태를 바꾸지 않고 `/user/queue/errors`에도 보내지
  않음(LD-5). 형식 위반, 방장 아님, 순번 역행, 다른
  회차, 완료 뒤, Redis 실패, 예상 못 한 예외 모두 같음
- WHEN `sync-op`이 방송 코드를 돌려주면, THE SYSTEM
  SHALL 보고를 받은 서버가 바로 `sync.state`를 한 번
  방송하고, 보낸 세션에 따로 답하지 않음(SC-1)
- THE SYSTEM SHALL 순서를 (`hostVersion`, `seq`)
  쌍으로 비교하고, `newhost`는 순번과 관계없이 받아
  `reportSeq`를 그 값으로 다시 잡음(LD-12)

### 서버 하한 (→FR-4, LD-5, LD-10)
- WHEN `tick` 보고가 n을 바꾸지 않고, 보고 전
  `hostReporting`이 1이고, 마지막 방송 뒤 (보고 전
  n) / 2 안에 오면, THE SYSTEM SHALL Redis만 고치고
  방송하지 않음(`STORED`)
- WHILE 저장만 하더라도, THE SYSTEM SHALL
  `syncVersion`을 올리고 침묵 예약을 미룸
- THE SYSTEM SHALL 바뀜 보고와 종료 회차 완료는
  하한과 관계없이 방송함

### 보고 간격 n (→FR-4, SD-29, LD-13)
- THE SYSTEM SHALL 받아들인 보고·교체마다 같은
  Lua에서 §5.7로 n을 다시 계산해 `reportIntervalMs`에
  둠
- WHEN `tick` 보고가 n을 바꾸면, THE SYSTEM SHALL
  하한과 관계없이 `cause` `interval`로 방송함
- WHEN 바뀜 보고·교체가 n을 바꾸면, THE SYSTEM SHALL
  그 방송에 새 n을 담고 `interval` 방송을 따로 내지
  않음
- WHEN 서버의 부하 단계가 바뀌면, THE SYSTEM SHALL 그
  순간 방송하지 않고, 그 서버로 오는 다음 보고·교체
  부터 새 단계로 n을 계산함

### 재생 상태 (→FR-2, FR-6, SD-5, SD-26)
- THE SYSTEM SHALL 보고 `status`를 재생 상태로 저장함.
  `BUFFERING`·`AD`에서는 위치가 흐르지 않음
- WHILE 방이 `PREPARING`이면, THE SYSTEM SHALL
  `status` `PLAYING` 보고가 올 때까지 위치만 덮어쓰고
  `PREPARING`을 유지함

### 회차 바뀜 보고 (→FR-7, FR-9, NFR-2, SD-30)
- WHEN `cause` `episode` 보고가 오면, THE SYSTEM SHALL
  `sync-read`로 지금 회차를 읽고 작품 조회로 범위 안
  다음 회차를 계산함(§5.4)
- IF 보고 `cowatchEpisodeId`가 지금 회차가 아니거나,
  다음 회차가 없거나(FINAL), 보고 `netflixVideoId`가
  다음 회차 영상이 아니면, THEN THE SYSTEM SHALL
  `sync-op` 없이 버림
- IF 작품 조회가 empty이거나 예외면, THEN THE SYSTEM
  SHALL 그 보고를 버림
- WHEN `sync-op`이 받아들이면(`EPISODE`), THE SYSTEM
  SHALL 다음 회차로 바꾸고 위치·재생 상태를 보고 값으로
  둔 뒤, 방송하고 §5.4 순서로 회차 사건을 발행함

### 종료 회차 완료 (→FR-7, FR-9, SD-32)
- WHEN 종료 회차(`final` 1)에서 받아들인 보고의
  위치가 `runtimeMs` 이상이거나 `status`가 `ENDED`면,
  THE SYSTEM SHALL `completed` 1·`PAUSED`로 바꾸고
  방송한 뒤 완료 사건을 발행함(§5.4)
- WHILE `runtimeMs`가 없으면, THE SYSTEM SHALL
  `ENDED` 보고로만 완료함
- WHEN 종료 회차가 아닌 회차에서 `ENDED` 보고가
  오면, THE SYSTEM SHALL `PAUSED`로 저장함
- WHILE `completed`가 1이면, THE SYSTEM SHALL 모든
  보고를 버리고 상태를 바꾸지 않음

### 방장 교체 (→FR-15, SD-28, LD-14)
- WHEN `HostChanged`를 받으면, THE SYSTEM SHALL 발행
  스레드에서 `sync-host-changed` 실행기에 넘기고 바로
  반환함
- WHEN 실행기에서 사건 `hostVersion`이 A 지금 값과
  같고 `reportHostVersion`보다 크면, THE SYSTEM SHALL
  `hostReporting` 0, 새 방장 버전, 순번 비움, 교체
  직후 횟수 3으로 바꾸고 `cause` `host-changed`로 한
  번 방송함
- IF 같은 사건이 다시 오거나 새 방장 보고가 먼저
  받아들여졌으면, THEN THE SYSTEM SHALL 아무것도
  바꾸지 않음(`UNCHANGED`)

### 침묵 마감 (→FR-10, LD-4, SD-27)
- THE SYSTEM SHALL 받아들인 보고마다 같은 Lua에서
  `{roomId}:silence`를 §5.5대로 미룸
- WHEN 침묵 마감이 지나면, THE SYSTEM SHALL
  `hostReporting`이 1일 때만 0으로 바꾸고 `cause`
  `silence`로 한 번 방송함. 재생 상태·회차·위치는
  바꾸지 않음(SC-6)
- THE SYSTEM SHALL 침묵 처리 뒤 예약을 다시 잡아,
  끝난 방의 B 키 정리를 이 예약이 맡게 함(§5.5)
- THE SYSTEM SHALL 서버마다 전용 스레드 하나에서 1초
  고정 지연으로 때가 된 예약을 최대 100개 꺼내 처리함
- WHEN 여러 서버가 같은 예약을 읽으면, THE SYSTEM
  SHALL 점수 비교로 한 서버만 상태를 바꿈
- WHEN 스윕이 `:resend`·`:autoplay`·`:runtime` 멤버를
  꺼내면, THE SYSTEM SHALL 처리하지 않고 지움(LD-15).
  그 방 침묵 예약이 없으면 지금 + 60초로 넣음(§5.5)

### 방 끝 (→ARCH §5.4, SD-20)
- WHEN `RoomEnded`를 받으면, THE SYSTEM SHALL 발행
  스레드에서 `sync-host-changed` 실행기에 넘기고 바로
  반환함. 실행기는 B 상태와 그 방 예약을 지움. 여러
  번 받아도 결과가 같음(room-close §3.5)
- IF 실행기가 멈췄거나 대기열이 넘쳐 `RoomEnded`를
  버리면, THEN THE SYSTEM SHALL WARN·지표만 남김. 남은 B 키는
  다음 침묵 처리(최대 60초 뒤)가 `RESTORE_NEEDED`로 보고 지움
- WHEN `sync-op`이 `RESTORE_NEEDED`를 돌려주고
  `RoomAccess.find`가 끝난 방이나 empty를 돌려주면,
  THE SYSTEM SHALL 그 방 B 키를 지움

### 모호한 결과 (→FR-4, LD-2)
- IF `sync-op`이 순간 장애로 끝나면, THEN THE SYSTEM
  SHALL 상태를 한 번 다시 읽어 그 보고·침묵 처리가
  들어갔는지 확인하고(§8), 들어갔으면 스크립트가
  냈을 코드대로 방송·발행함. 아니면 버리고, 침묵은
  다음 틱에 맡김
- THE SYSTEM SHALL 회차 사건을 받아들인 보고 하나에
  한 번만 발행함

### 호환 (→FR-4, LD-15)
- THE SYSTEM SHALL 방송·REST에 `autoPlayInMs` null,
  `autoPlayArmed` false, `runtimeMs` null,
  `requestId` null을 한 릴리스 동안 담음
- WHEN 새 칸이 없는 옛 hash를 읽으면, THE SYSTEM SHALL §5.1
  기본값으로 읽고, 상태를 쓸 때 옛 칸 다섯을 지움

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 SEND 검사 (ARCH §5.1 보강)

컨트롤러는 본문을 `JsonNode`로 받아 직접 검사함
(숫자 문자열 자동 변환을 피함).

| 항목 | 규칙 |
|---|---|
| 헤더 `x-request-id` | 핸들러 인자에 없어 받지 않음. 없거나 형식이 틀려도 처리 |
| 본문 | JSON 객체(`content-type: application/json`) |
| `type` | 문자열 `report` |
| `seq` | JSON 정수(`isIntegralNumber`), 1 이상 2^53 − 1 이하(Lua가 수를 double로 다뤄 그 위는 비교가 어긋남) |
| `hostVersion` | JSON 정수, 0 이상 2^53 − 1 이하 |
| `cowatchEpisodeId` | JSON 정수, 1 이상 |
| `netflixVideoId` | 문자열 `^[0-9]{1,20}$`. null 안 됨 |
| `positionMs` | JSON 정수, 0 이상 86,400,000 이하 |
| `status` | 문자열 `PLAYING`·`PAUSED`·`BUFFERING`·`AD`·`ENDED` |
| `cause` | 문자열 `tick`·`play`·`pause`·`seek`·`buffer`·`ad`·`episode`·`newhost` |
| 그 밖 칸 | 무시 |

- 위반은 모두 버림. 오류 프레임 없이 INFO 로그·지표만
  남김(codegen-notes). JSON이 아닌 본문도 같음
- 방 ID 모양과 구독 여부는 A 인터셉터가 먼저 봄(계약
  1-4). 핸들러에 온 보고자는 그 방을 구독한 참여자

```text
SEND
destination:/app/rooms/r_00000000000070008000000000000101/sync
content-type:application/json

{"type":"report","seq":11,"hostVersion":0,"cowatchEpisodeId":4131,"netflixVideoId":"81004131","positionMs":724000,"status":"PAUSED","cause":"pause"}
```

### 3.2 `sync.state` payload (ARCH §5.2 보강)

`RoomEventBus.publish(roomId, "sync",
"sync.state", payload)`. 봉투 `eventId`·`at`은 A가
채움(계약 4-4·5-1). payload는 계약 6-2 B 본문 열아홉
칸이고 아래 순서(SD-17).

| 칸 | JSON 타입 | null | 값 |
|---|---|---|---|
| `episode` | `{cowatchEpisodeId: 정수, season: 정수, episode: 정수}` | 객체는 아님. 번호 둘은 그 회차로 들어갈 때 작품 조회가 empty였으면 null | hash `episode` |
| `status` | `"PREPARING"`·`"PLAYING"`·`"PAUSED"`·`"BUFFERING"`·`"AD"` | 아님 | hash `status` |
| `playing` | 불리언 | 아님 | `status == "PLAYING"` |
| `positionMs` | 정수 ≥ 0 | 아님 | §5.6 지금 위치 |
| `referenceAt` | ISO-8601 UTC 문자열, 밀리초 3자리 고정 | 아님 | 위치를 계산한 지금(§5.6) |
| `syncVersion` | 정수(JSON number) | 아님 | §5.6 |
| `changeVersion` | 정수(JSON number) | 아님 | hash `changeVersion` |
| `reportSeq` | 정수 ≥ 1 | 첫 보고 전·교체 뒤 null | hash `reportSeq` |
| `reportIntervalMs` | 정수 | 아님 | hash `reportIntervalMs` |
| `hostReporting` | 불리언 | 아님 | hash `hostReporting` = 1 |
| `hostGraceMs` | 정수 | 아님 | 설정 `yris.sync.host-grace`(ms) |
| `completed` | 불리언 | 아님 | hash `completed` |
| `finalEpisode` | 불리언 | 아님 | hash `final` |
| `ott` | `{provider: "NETFLIX", videoId: 문자열, url: 문자열, urlStatus: "OK"·"MISSING"}` | 객체는 아님. 링크 없으면 `videoId`·`url` null과 `MISSING` | `url` = `https://www.netflix.com/watch/` + `videoId` |
| `cause` | 문자열 | 방송은 아님. REST는 바뀜이 없으면 null | 방송은 이번 방송 원인(§5.3), REST는 `lastCause` |
| `autoPlayInMs` | null | 늘 null | 중립값(LD-15) |
| `autoPlayArmed` | 불리언 | 아님 | 늘 false(LD-15) |
| `runtimeMs` | null | 늘 null | 중립값(LD-15). hash `runtimeMs`는 담지 않음 |
| `requestId` | null | 늘 null | 중립값(LD-15) |

```jsonc
// /topic/rooms/r_00000000000070008000000000000101/sync : U1 멈춤 보고를 받아들인 직후
{
  "eventId": "e_…", "type": "sync.state",
  "roomId": "r_00000000000070008000000000000101",
  "at": "2026-10-07T12:00:00.124Z",               // 확장은 쓰지 않음(LD-6)
  "payload": {
    "episode": { "cowatchEpisodeId": 4131, "season": 2, "episode": 5 },
    "status": "PAUSED",
    "playing": false,
    "positionMs": 724000,
    "referenceAt": "2026-10-07T12:00:00.123Z",
    "syncVersion": 1791374400123,
    "changeVersion": 1791374400123,
    "reportSeq": 11,
    "reportIntervalMs": 30000,
    "hostReporting": true,
    "hostGraceMs": 60000,
    "completed": false,
    "finalEpisode": false,
    "ott": { "provider": "NETFLIX", "videoId": "81004131",
             "url": "https://www.netflix.com/watch/81004131", "urlStatus": "OK" },
    "cause": "pause",
    "autoPlayInMs": null,
    "autoPlayArmed": false,
    "runtimeMs": null,
    "requestId": null
  }
}
```

### 3.3 REST 응답·`SyncState`

- `GET /v1/rooms/{roomId}/sync` 200 본문은
  `SyncStateResponse`이고 §3.2 `payload`와 같은
  열아홉 칸(계약 6-2 B 본문). `cause`는 `lastCause`.
  위치는 응답 순간 기준
- `current()`가 돌려주는 `SyncState`는 계약 6-2의 여섯
  칸이고 A 정의 그대로(SD-17). 값은 같은 순간 REST
  본문의 같은 칸과 같음. A 스냅샷 `sync`가 이 값이고,
  empty면 null(ARCH §5.3)
- 방 생성 응답은 A가 `RoomCreated`를 내기 전에 조립해
  `sync`가 늘 null
- 스냅샷의 `referenceAt`은 A의 Jackson `Instant`
  직렬화라 밀리초가 0이면 소수부가 없음. ISO-8601 UTC
  문자열인 것까지만 REST·방송과 같음

```java
// common.syncstate, A 정의 그대로(계약 6-2). B는 구현만 더한다
public record SyncState(EpisodeRef episode, boolean playing, long positionMs,
    Instant referenceAt, long syncVersion, OttRef ott) {}
```

### 3.4 오류 (계약 1-3, 계약 3-4 가산)

- 보고: 어떤 결과도 오류 큐로 보내지 않음(LD-5).
  `@MessageExceptionHandler`는 로그·지표만 남김
- REST: ProblemDetail(`GlobalExceptionHandler`).
  `unauthenticated`·`not-a-member`·`kicked`·
  `room-not-found`·`room-ended`는 A의
  `RoomAccessException` 그대로
- 계약 3-4의 B 예시 `sync-version-stale`은 쓰지 않음

| type | 상태 | title | 언제 |
|---|---|---|---|
| `sync-unavailable` | 503 | 잠시 뒤 다시 시도해 주세요 | REST 조회의 Redis·DB 실패, 시간 초과, 예상 못 한 예외 |

### 3.5 패키지·빈

`com.yris.cowatch.sync`
(`backend/backend-module.md` §3):

- `controller.external`
  - `SyncStompController`:
    `@MessageMapping("/rooms/{roomId}/sync")`
  - `SyncController`: REST. `SyncStateResult`를
    `SyncStateResponse`로 바꾸는 자리(A 구조 규칙 1이
    `dto.api` → `dto.interdomain` 참조를 막음)
- `dto`
  - `api.external.response.SyncStateResponse`
  - `interdomain.command.SyncOperationCommand`: 칸은
    roomId, userId와 §3.1 보고 칸 일곱
  - `interdomain.query.SyncStateQuery`
    (roomId, userId)
  - `interdomain.result.SyncStateResult`
- `service`
  - 진입: `SyncCommandService`(보고),
    `SyncQueryService`(REST),
    `RedisSyncStateProvider`(`@Profile("!stub")`)
  - 상태 만들기·예약·사건: `SyncInitializer`(입력은
    `SyncRoomScope.from(RoomSnapshot)` 한 곳),
    `SyncTimerSweeper`(`SmartLifecycle`,
    `sweepOnce()`), `SyncLifecycleListener`
  - 부하 단계: `SyncLoadMonitor`(§5.7)
  - 스크립트·계산·방송: `SyncScriptRunner`(`sync-op`
    호출, 모호한 결과 다시 읽기, A 복구),
    `EpisodeSequence`(§5.4, 순수), `SyncWireState`
    (§3.2 조립), `SyncBroadcaster`(방송·사건 발행)
  - 공통: `SyncErrorCode`(`sync-unavailable` 하나),
    `SyncException`, `SyncProperties`,
    `SyncMetrics`
- `repository`
  - `SyncRedisRepository`: 스크립트마다 메서드 하나와
    `ZSCORE` 읽기 `silenceScore`(§8), 원문
    `src/main/resources/redis/sync-*.lua`,
    `DefaultRedisScript`(room-core §3.4 선례)
  - `SyncRedisKeys`: A `info` 키 문자열도 자기 상수로
    둠(`sync-op`만 씀). A 키 규약과 같은지는 room 저장소
    쪽 `SyncKeyConventionTest`가 봄
  - `SyncTimerKind`: `SILENCE` 하나

### 3.6 스레드·설정·관측

| 스레드 | 수 · 대기열 | 하는 일 |
|---|---|---|
| `sync-sweep` | 1 | `ScheduledExecutorService.scheduleWithFixedDelay` 1초. 침묵 처리, 부하 표본, 스윕 경로 초기화 |
| `sync-host-changed` | 1 · 1,000 | `ThreadPoolExecutor`. `HostChanged`·`RoomEnded` 처리. 두 사건이 실행기와 대기열을 함께 쓰고, 넘치면 버리고 WARN·지표 |
| STOMP 수신(A `realtime-inbound-`) | A 소유 | 보고 전부(`isHost`, `episode` 보고와 완료 사건의 작품 조회, 보고 경로 초기화 포함). 한 연결의 SEND는 보낸 순서(A `setPreserveReceiveOrder`) |
| 사건 발행 스레드 | 발행자 | `RoomCreated`를 동기로 처리. `HostChanged`·`RoomEnded`는 실행기에 넘기기만 함 |
| Tomcat 요청 | A 소유 | REST 조회 |

- 두 실행기는 빈이 아니고 소유 빈이 `start()`에서
  만들고 `stop()`에서 닫음. `@Scheduled`·`@Async`는
  쓰지 않음(ARCH-FDH-253 스레드 표)
- 종료 단계는 presence와 같은 자리(웹 서버 정지 앞,
  Redis 연결 닫기 전). 스윕을 멈추고 진행 중 틱을 최대
  2초 기다림. 실행기 대기분은 버림
- `com.yris.cowatch.sync` 로거는 A 마스킹 밖이라 토큰·IP·본문
  원문을 넣지 않음
- 설정 키(`yris.sync.*`)·로그 칸·지표 태그는
  [codegen-notes.md](codegen-notes.md)에 둠

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

- 층
  - **단위**: JUnit
  - **Lua**: testFixtures Testcontainers
    `redis:7-alpine`에 스크립트를 직접 실행.
    A `cowatch:room:room:{roomId}:info`는 `sync-op`
    케이스에서 테스트가 `HSET`으로 씀(`status` LIVE·
    `hostId`·`hostVersion`). 다른 스크립트는 A 키를
    받지 않음
  - **통합**: `integrationTest`, `@SpringBootTest` +
    `stub` 프로파일. FDH-253 실물 STOMP 연결 위 실제
    STOMP 클라이언트, A 실물(생성 API·A Lua·수명
    사건). 테스트 빈은 `SyncTestBeans`
    - 작품 조회: `@Primary` 가짜
    - `RoomAccess`: 실물을 감싼 `@Primary`(호출 수
      세기·결과 바꾸기)
    - `RoomEventBus`: 로컬 버스를 감싼 캡처
    - 저장소: 장애 넣기·호출 수 세기를 하는 `@Primary`
    - 사건: 기록 리스너
    - 상태 제공: `@Primary`로 올린
      `RedisSyncStateProvider`(SD-18)
    - 부하: `MeterRegistry`에 올린 테스트 게이지
      `yris.bridge.publish.queue`(값을 바꿀 수 있음).
      `stub`에는 브리지 게이지가 없음
- 고정 데이터
  - U1~U4,
    R1 = `r_00000000000070008000000000000101`
    (방장 U1·`hostVersion` 0, 참여 U1·U2·U3, U4 강퇴,
    room-core §3.7)
  - A1 = 17(4127~4138 = 시즌 2 1~12화, 전부 OK,
    `runtimeSec` 1,560), A2 = 23(2301~2303 = 시즌 1
    1~3화, 2302 MISSING, 2303 `runtimeSec` null)
    (계약 8-1)
  - 가짜 작품 조회(`SyncTestBeans.TestCatalog`)는 OK
    회차의 `netflixVideoId`를 `"8100"` +
    `cowatchEpisodeId`로, A2 1·2화 `runtimeSec`를
    1,440으로 줌. 변형 A1′ = 4138만 MISSING
- 방: R1 = A1 4127~4138. 테스트가 생성 API로 만드는
  방은 방장 U3(`host-room-limit` 1이라 U1은 못 만듦).
  한 테스트의 둘째 방은 방장 U4. Rb = A2 2301~2303,
  Rc = A2 2302~2303, Rd = A1′ 4127~4138
- 시각: Redis `TIME`은 멈출 수 없음. 테스트가 읽은
  Redis 지금을 N, 스크립트가 받아들인 지금을 M이라
  함. 경과는 hash `referenceAt`·`lastBroadcastAt`과
  예약 점수를 과거로 옮겨 흉내 냄. 위치 기대값 ±50ms
- 보고 표기: 「`cause`(seq s, STATUS, 위치)」는 SEND
  `report`. `hostVersion`은 A 지금 값,
  `cowatchEpisodeId`·`netflixVideoId`는 방 회차·영상
  (다르면 적음). STATUS를 적지 않으면 방 재생 상태
- 기본 보고 상태: 케이스가 따로 적지 않으면 R1 hash는
  - `hostReporting` 1, `reportHostVersion` 0,
    `reportSeq` 10, `fastReportsLeft` 없음
  - `reportIntervalMs` = §5.7 값,
    `lastBroadcastAt` = N − 5,000
- 「방송 1회」 = `RoomEventBus.publish(방, "sync",
  "sync.state", …)` 캡처 1건. 「오류 프레임 0」 = 보낸
  연결의 `/user/queue/errors` 수신 0
- 경합은 가짜 작품 조회나 저장소 감싸기 안의
  `CountDownLatch`로 「읽은 뒤 `sync-op` 전」에 끼움.
  서버 두 대 = 같은 Redis를 쓰는 서비스 묶음 둘
- 없어진 동작의 번호는 다시 쓰지 않고 「없음(근거)」
  행으로 남김

| # | 케이스 | 입력/조건 | 기대 결과 | 층 | 연결 |
|---|---|---|---|---|---|
| 1 | [초기화] 방 생성 | R1 `RoomCreated`, A `info` LIVE | hash `episode` {4127,2,1}·`status` PREPARING·`positionMs` 0·`completed` 0·`final` 0·`runtimeMs` 1560000·`netflixVideoId` 81004127·`syncVersion` = `changeVersion` = M·`reportIntervalMs` 30000·`hostReporting` 0. `lastCause`·`reportHostVersion`·`reportSeq`·`fastReportsLeft`·`lastBroadcastAt` 없음. 예약은 `R1:silence` = M + 60,000 하나. 방송 0 | 통합 | (→FR-6, SD-5, LD-4) |
| 2 | [초기화] 생성 뒤 스냅샷에 상태 | U3가 생성 API로 A1 4127~4138 방을 만듦. 생성 응답 / 이어 `GET /v1/rooms/{id}` | 응답 `sync` null / `sync` = 4127 0:00 `playing` false인 여섯 칸(null 아님) | 통합 | (→FR-1, ARCH §5.3, SD-17) |
| 3 | [초기화] 두 번 | 같은 `RoomCreated` 두 번(A `EXISTS` 경로) | 둘째 `sync-init` `EXISTS`, `syncVersion`·예약 그대로 | Lua | (→FR-6, ARCH §5.4) |
| 4 | [초기화] 리스너 실패 | 1에서 작품 조회 예외 | 발행자에 예외 없음, WARN 1줄, `yris.sync.init{room-created, failed}` +1, B 키 0. 이어 U2 REST 조회 → 상태 생성·200 | 통합 | (→FR-1, LD-1, ARCH §5.4) |
| 5 | [초기화] Redis 유실 뒤 조회 | R1 B 상태와 `R1:silence`를 지움, A `info` LIVE | U2 `GET …/sync` → 200 4127 0:00 PREPARING, `cause` null, `hostReporting` false, `reportSeq` null, `R1:silence` 생김, `yris.sync.init{rest, created}` +1 | 통합 | (→FR-1, LD-1) |
| 6 | [초기화] 유실 뒤 버전 | 5 전 `syncVersion` = N − 600,000 | 새 `syncVersion` = M > 이전 값 | Lua | (→NFR-1, LD-10) |
| 7 | [초기화] 재귀 없음 | A·B 키 모두 지움. 가짜 `find`가 A `info`를 다시 쓰고 스냅샷을 만들며 `current()`를 부름 | U2 `GET …/sync` 200, `find` 1회, 그 안의 `current()`는 empty·키 생성 0, 정상 종료 | 통합 | (→FR-1, ARCH §5.4) |
| 8 | [초기화] 끝난 방 보고 | A `info` 없음, RDS ENDED. 테스트의 `RoomAccess` 감싸기가 흉내 냄(`isHost` false, `find`는 ENDED 스냅샷). 실제로 방을 끝내면 구독이 거둬져 SEND가 핸들러에 오지 않음 | U1 `tick` → 버림, `isHost` 1회, `hostVersion`·`find`·`sync-read`·`sync-op` 0회, 오류 프레임 0, B 키 그대로(정리는 #86) | 통합 | (→FR-4, SD-20) |
| 9 | 없음(SD-20) | — | — | — | (→SD-20) |
| 10 | [초기화] 시작 회차 링크 없음 | Rc 생성 | `ott` {NETFLIX, null, null, MISSING}, `finalEpisode` false, hash `runtimeMs` 1,440,000, 방송·REST `runtimeMs` null | 통합 | (→FR-6, ARCH §7) |
| 11 | [초기화] 작품 empty | R1 초기화 때 작품 조회 empty | `episode` {4127, null, null}, `ott` MISSING, `runtimeMs` null, `finalEpisode` true | 통합 | (→FR-6, ARCH §4.3) |
| 12 | [조회] 재생 중 | R1 PLAYING `positionMs` 724,000·`referenceAt` = N − 3,000, `lastCause` play, `changeVersion` C, 기본 보고 상태 | 200 `positionMs` 727,000, `referenceAt` = 응답 지금, `cause` play, `changeVersion` C, `reportSeq` 10, `reportIntervalMs` 5000, `hostReporting` true, `hostGraceMs` 60000, 중립 넷(`autoPlayInMs` null·`autoPlayArmed` false·`runtimeMs` null·`requestId` null), 칸 19개 | 통합 | (→FR-1, ARCH §5.3) |
| 13 | [조회] 거절 | U4 / 비참여 사용자 / 끝난 방 / 없는 방 / 토큰 없음 | 403 `kicked` / 403 `not-a-member` / 409 `room-ended` / 404 `room-not-found` / 401 `unauthenticated`. B 키 변화 없음 | 통합 | (→FR-1, ARCH §5.3) |
| 14 | [조회] Redis 멈춤 | `pauseRedis()` | 1초 안 503 `sync-unavailable` | 통합 | (→FR-1, ARCH §5.3) |
| 15 | [current] 읽기만 | B 상태 없음 / 있음 / 있음, A `info` 없음 | empty·키 수 그대로 / §3.3 여섯 칸 / 여섯 칸(A 키를 읽지 않음) | Lua | (→FR-1, ARCH §5.4, SD-17, SD-19) |
| 16 | [보고] 재생 시작 | R1 4127 PREPARING, `hostReporting` 1, `reportSeq` 1, `reportIntervalMs` 30000 | U1 `play`(seq 2, PLAYING, 0) → PLAYING, `positionMs` 0, `referenceAt` = M, `changeVersion` = 새 `syncVersion`, `lastCause` play, `reportSeq` 2, `reportIntervalMs` 5000, `R1:silence` = M + 90,000, 방송 1회(`cause` play) | 통합 | (→FR-3, FR-6, US-1) |
| 17 | 없음(LD-3) | — | — | — | (→LD-3) |
| 18 | 없음(LD-3) | — | — | — | (→LD-3) |
| 19 | 없음(SD-25) | — | — | — | (→SD-25) |
| 20 | [보고] 멈춤 | R1 4131 PLAYING, 기본 보고 상태 | U1 `pause`(seq 11, PAUSED, 724,000) → PAUSED, `positionMs` 724,000, `changeVersion` 오름, `reportIntervalMs` 30000, `R1:silence` = M + 90,000, 방송 1회(`cause` pause) | 통합 | (→FR-2, FR-3, US-2) |
| 21 | 없음(LD-3) | — | — | — | (→LD-3) |
| 22 | 없음(SD-25) | — | — | — | (→SD-25) |
| 23 | [보고] 이동 | R1 PAUSED / PLAYING | `seek`(seq 11, 870,000) → `positionMs` 870,000, 재생 상태 그대로, `changeVersion` 오름, 결과 원인 seek | Lua | (→FR-3, US-2) |
| 24 | 없음(SD-30) | — | — | — | (→SD-30) |
| 25 | 없음(SD-30) | — | — | — | (→SD-30) |
| 26 | 없음(SD-25) | — | — | — | (→SD-25) |
| 27 | 없음(SD-30) | — | — | — | (→SD-30) |
| 28 | [보고] 방장 아님 | U2가 `tick`·`play`·`pause`·`seek`·`buffer`·`ad`·`episode`·`newhost` 보고 | 각각 버림, 상태 그대로, 방송 0, 오류 프레임 0, `yris.sync.rejected{not-host}` +8 | 통합 | (→FR-4, US-2, SD-12) |
| 29 | [보고] 교체 직후 옛 방장 | `reportSeq` 412, A `info`를 `hostId` U2·`hostVersion` 1로 씀 | U1 `tick`(hv 0) → `DROPPED` not-host / U2 `tick`(hv 0) → `DROPPED` not-host / U2 `tick`(hv 1, seq 1) → 받아들임, `reportHostVersion` 1·`reportSeq` 1 | Lua | (→NFR-1, SD-12, LD-12) |
| 30 | 없음(LD-3) | — | — | — | (→LD-3) |
| 31 | [순서] 같은 순번 두 번 | U1 `pause`(seq 11) 받아들임(버전 V) | 같은 (hv 0, seq 11) 다시 → `DROPPED` stale, 버전 V 그대로, 방송 0, 오류 프레임 0 | 통합 | (→FR-4, LD-12) |
| 32 | [순서] 순번 역행 | seq 11·12 받아들임 | `seek`(seq 11) → `DROPPED` stale, 상태 = seq 12 것 | Lua | (→FR-4, LD-12) |
| 33 | [보고] 완료 뒤 | R1 `completed` 1 | 모든 `cause` 보고 → `DROPPED` completed, 상태·버전·예약 그대로 | Lua | (→FR-4, ARCH §4.3) |
| 34 | 없음(SD-30) | — | — | — | (→SD-30) |
| 35 | 없음(SD-30) | — | — | — | (→SD-30) |
| 36 | 없음(SD-30) | — | — | — | (→SD-30) |
| 37 | 없음(SD-30) | — | — | — | (→SD-30) |
| 38 | [보고] 두 서버 동시 | 서버 두 대에서 U1 `pause`(seq 11)·`seek`(seq 12, 870,000) 동시 | seq 12가 먼저 실행되면 seq 11은 stale로 버림, 아니면 둘 다 받아들임. 받아들인 것마다 방송 1회, 버전이 실행 순서대로 커짐, 마지막 상태 = seq 12 것 | 통합 | (→NFR-1, LD-2, LD-12) |
| 39 | [검증] 요청 ID | 핸들러 `report`의 인자 / 맞는 보고 | 방 ID·사용자·본문 셋, 헤더 인자 없음 / 처리. 헤더를 실은 SEND는 #117 | 단위 | (→FR-4, ARCH §5.1) |
| 40 | [검증] 본문 | `{"type":"stop"}` / `{"type":"play"}`(옛 조작) / 배열 / JSON 아님 / `type` 없음 / `{"type":1}` | 버림, `sync-op` 0, 오류 프레임 0 | 단위 | (→FR-4, ARCH §5.1) |
| 41 | [검증] 위치 | `positionMs` `-1` / `1.5` / `"870000"` / 칸 없음 / `86400001` / `long` 범위를 넘는 정수 | 버림 | 단위 | (→FR-4) |
| 42 | [검증] 그 밖 칸 | `seq` 0·`"5"`·없음·2^53 / `hostVersion` -1·없음·2^53·`long` 최댓값 / `cowatchEpisodeId` 0·`"4131"` / `netflixVideoId` 81004131(숫자)·`"8100a"`·null·없음 / `status` `PREPARING`·`playing`·없음 / `cause` `interval`·`resend`·없음. (b) `seq`·`hostVersion` 2^53 − 1(9007199254740991) | 각각 버림. (b) 처리, 값 그대로 | 단위 | (→FR-4, ARCH §5.1) |
| 43 | [검증] 남는 칸 | 맞는 보고 + `"requestId":"x"`·`"at":1` | 처리 | 단위 | (→FR-4, ARCH §5.1) |
| 44 | [오류] 오류 프레임 없음 | U1 연결 둘(c1·c2). c1이 형식 위반 보고, 이어 순번 역행 보고. U2가 보고 | c1·c2·U2 오류 프레임 0, INFO `sync.rejected` 3줄 | 통합 | (→FR-4, LD-5) |
| 45 | 없음(LD-3) | — | — | — | (→LD-3) |
| 46 | 없음(LD-3) | — | — | — | (→LD-3) |
| 47 | 없음(LD-3) | — | — | — | (→LD-3) |
| 48 | 없음(SD-30) | — | — | — | (→SD-30) |
| 49 | 없음(SD-30) | — | — | — | (→SD-30) |
| 50 | 없음(SD-30) | — | — | — | (→SD-30) |
| 51 | 없음(SD-30) | — | — | — | (→SD-30) |
| 52 | 없음(SD-30) | — | — | — | (→SD-30) |
| 53 | 없음(SD-30) | — | — | — | (→SD-30) |
| 54 | 없음(SD-30) | — | — | — | (→SD-30) |
| 55 | [침묵] 점수 바뀜 | 스윕이 `R1:silence` 점수 S를 읽은 뒤 보고가 점수를 옮김 | `sync-op` 침묵(S) → `GONE`, 상태 그대로 | Lua | (→FR-10, LD-4) |
| 56 | [교체] 방장 바뀜 | R1 PLAYING, 기본 보고 상태(`reportSeq` 412), A `hostId` U2·`hostVersion` 1, `HostChanged(R1, U2, 1)`. 통합은 `RoomLifecycle.changeHost(R1, U2, …)`로 바꿈 | `sync-host-changed` 스레드에서 `hostReporting` 0, `reportHostVersion` 1, `reportSeq` 없음, `fastReportsLeft` 3, `reportIntervalMs` 2000, `changeVersion`·`positionMs`·`referenceAt` 그대로, `R1:silence` = M + 60,000, 방송 1회(`cause` host-changed, `hostReporting` false, `reportSeq` null) | 통합 | (→FR-15, SD-28, LD-14) |
| 57 | [교체] 같은 사건 두 번 | 56 뒤 U2 `newhost`(hv 1, seq 1) 받아들임, 같은 `HostChanged(R1, U2, 1)` 다시 | `UNCHANGED`, `hostReporting` 1·`reportSeq` 1 그대로, 방송 0 | Lua | (→FR-15, ARCH §4.3, ARCH §5.4) |
| 58 | [교체] 낡은 사건 | A `hostVersion` 2, `HostChanged(R1, U2, 1)` | `UNCHANGED` | Lua | (→FR-15, ARCH §4.3) |
| 59 | [교체] 신호 없음 중 교체 | R1 PAUSED, `hostReporting` 0(침묵 뒤), A `hostVersion` 1, `HostChanged(R1, U2, 1)` | `OK`, `reportHostVersion` 1, 결과 원인 host-changed(방송 대상) | Lua | (→FR-15, ARCH §4.3) |
| 60 | [교체] 발행 스레드 | `pauseRedis()` 뒤 `HostChanged` 발행 | sync 리스너가 50ms 안 반환(A 리스너는 재지 않음), 처리는 `sync-host-changed` 스레드, WARN 1줄, 다시 시도 0 | 통합 | (→FR-15, ARCH §5.4) |
| 61 | [회차] 다음 화 보고 | R1 4131 PLAYING | U1 `episode`(seq 11, PLAYING, 3,000, `cowatchEpisodeId` 4131, `netflixVideoId` 81004132) → {4132,2,6}, `netflixVideoId` 81004132, `runtimeMs` 1560000, `final` 0, PLAYING, `positionMs` 3,000, `changeVersion` 오름. 방송(`cause` episode) 뒤 `EpisodeCompleted(4131)` → `EpisodeChanged(4132)`, 둘 다 `syncVersion` = 새 버전·`at` = M | 통합 | (→FR-7, FR-9, US-4, SD-30) |
| 62 | [회차] 위치 무관 | R1 4131 PAUSED `positionMs` 100 | `episode`(81004132) 받아들임 | Lua | (→FR-7, SD-30) |
| 63 | [회차] 지난 회차 | R1 4132 | `episode`(`cowatchEpisodeId` 4131, 81004132) → `DROPPED` episode-mismatch, 사건 0 | Lua | (→FR-9, SC-5) |
| 64 | 없음(LD-3) | — | — | — | (→LD-3) |
| 65 | [회차] 조회 실패 | `episode`(81004132) 처리 중 작품 조회 예외 | 버림, 오류 프레임 0, 상태 그대로, 사건 0, WARN `sync.unavailable`(`op` catalog) | 통합 | (→FR-4, ARCH §7) |
| 66 | [회차] 종료 회차에서 `episode` | R1 4138(`final` 1) PLAYING | `episode`(81004139) → 버림(not-next-episode), `sync-op` 0회, 상태·버전·예약 그대로, 방송 0, 사건 0 | 통합 | (→FR-7, NFR-2, SD-30) |
| 67 | 없음(SD-30) | — | — | — | (→SD-30) |
| 68 | 없음(SD-30) | — | — | — | (→SD-30) |
| 69 | 없음(SD-30) | — | — | — | (→SD-30) |
| 70 | 없음(SD-30) | — | — | — | (→SD-30) |
| 71 | 없음(SD-30) | — | — | — | (→SD-30) |
| 72 | [회차] 작품 empty | R1 4131, `episode`(81004132) 처리 중 작품 조회 empty | 버림, 상태 그대로, 사건 0 | 통합 | (→FR-9, ARCH §7) |
| 73 | [건너뜀] 가운데 | Rb 2301 PLAYING / 2303 `runtimeSec`을 0으로 바꾼 작품 | `episode`(81002303) → 둘 다 {2303,1,3}, hash `runtimeMs` 없음, `final` 1. `EpisodeCompleted(2301)` → `EpisodeCompleted(2302)` → `EpisodeChanged(2303)` | 통합 | (→FR-9, SD-30) |
| 74 | [건너뜀] 범위 끝 | Rd 4136 PLAYING `episode`(81004137) / 이어 4137에서 `tick`(1,560,000) | 4137 `final` 1 / `completed` 1, `EpisodeCompleted(4137)` → `EpisodeCompleted(4138)` | 통합 | (→FR-9, SD-32) |
| 75 | [종료] 보고로 완료 | R1 4138(`final` 1) PLAYING / Rb 2303(`final` 1, `runtimeMs` 없음) PLAYING | `tick`(seq 11, 1,560,000) / `pause`(seq 11, ENDED, 1,500,000) → `completed` 1, PAUSED, `positionMs` = 보고 값, 방송 1회(보고 `cause`), `changeVersion` 그대로 / 오름. `EpisodeCompleted(4138)` / `EpisodeCompleted(2303)` | 통합 | (→FR-7, US-4, SD-32) |
| 76 | [계산] 목록 변화 | 4131이 작품 목록에서 사라짐(상태 번호 2·5) / 범위 끝 ID가 목록에 없음 | 다음 = (2, 6) 4132 / FINAL | 단위 | (→FR-7, ARCH §4.3) |
| 77 | [스윕] 두 서버 같은 예약 | R1 `hostReporting` 1, `R1:silence` = N(지남), 두 서버가 읽고 래치에서 멈춘 뒤 동시에 풂 | 한쪽 `OK`, 다른 쪽 `GONE`. 방송 1회(`cause` silence) | 통합 | (→FR-10, LD-4, NFR-1) |
| 78 | [스윕] 보고와 경합 | 스윕이 `R1:silence`를 읽고 래치 → U1 `tick` 받아들임 → 풂 | 스윕 `GONE`, `hostReporting` 1 그대로, 방송은 보고의 1회뿐 | 통합 | (→FR-10, LD-4) |
| 79 | [스윕] 처리 전 서버 멈춤 | 서버 1이 `R1:silence`를 읽고 `sync-op` 전에 정지 | 원소 그대로, 서버 2 다음 틱이 처리 | 통합 | (→FR-10, LD-4) |
| 80 | [스윕] 묶음 | 때가 된 `silence` 150개(방 150) | 첫 틱 100개·둘째 틱 50개, 처리 순서가 점수 순과 다름 | 통합 | (→FR-10, LD-4) |
| 81 | [스윕] Redis 장애 | 틱 도중 `pauseRedis()` | 그 틱 끝, 원소 그대로, 회복 뒤 처리 | 통합 | (→FR-10, LD-4) |
| 82 | [스윕] 스레드·수명 | 소유 빈 `start()` | `sync-sweep` 스레드 1개가 1초 고정 지연. `stop()` 뒤 틱 0, `start()`로 다시. `@Scheduled` 금지는 A 구조 규칙 테스트 몫 | 단위 | (→FR-10, LD-4, ARCH §11) |
| 83 | 없음(SD-24) | — | — | — | (→SD-24) |
| 84 | 없음(SD-24) | — | — | — | (→SD-24) |
| 85 | 없음(SD-24) | — | — | — | (→SD-24) |
| 86 | [침묵] 놓친 방 끝 정리 | A `info` 없음, B 키 남음, 가짜 `find` ENDED, `R1:silence` 지남 | 침묵 처리 → `RESTORE_NEEDED` → `find` → `sync-cleanup`, B 상태·예약 없음, 방송 0 | 통합 | (→FR-1, LD-4, ARCH §5.4) |
| 87 | [침묵] 복구 필요 | A `info`만 없음, `hostReporting` 1, 가짜 `find`가 LIVE로 `info`를 다시 씀 | `find` 1회 뒤 다시 실행, 방송 1회(`cause` silence) | 통합 | (→FR-10, ARCH §5.4) |
| 88 | [방 끝] 정리 | 예약에 `R1:silence`와 옛 `R1:resend`. `RoomEnded(R1)` / 한 번 더 | `sync-host-changed`에서 상태·`R1:silence`·`R1:resend` 삭제 / 같은 결과, 예외 0 | 통합 | (→FR-1, ARCH §5.4, LD-15) |
| 89 | [방 끝] 끝난 뒤 보고 | 88 뒤(A `info` 없음, RDS ENDED, 8과 같은 감싸기) U1 `tick` | `isHost` false → 버림, `sync-op` 0회, B 키 0, 오류 프레임 0 | 통합 | (→FR-4, SD-20) |
| 90 | [방 끝] 늦은 스윕 | 스윕이 `R1:silence`를 읽고 래치 → 88 → 풂 | `GONE`, B 키 0 | 통합 | (→FR-1, ARCH §5.4) |
| 91 | [장애] Redis 멈춤 중 보고 | `pauseRedis()` 중 U1 `pause` | 약 0.5초(`isHost`의 A Redis 읽기가 명령 제한 500ms에 걸림, 테스트 상한 1.5초) 안에 버림, 방송 0, 오류 프레임 0, WARN `sync.unavailable` | 통합 | (→FR-4) |
| 92 | [장애] 시간 초과인데 들어감 | 실제 실행 뒤 `QueryTimeoutException`을 던지게 감싼 저장소. (b)·(c)는 R1 4131 PLAYING, `lastBroadcastAt` N − 1,000, (c)만 `reportIntervalMs` 30000 | U1 `pause`(seq 11) → 다시 읽기 `reportHostVersion` 0·`reportSeq` 11 → 방송 1회(`cause` pause), 오류 프레임 0, WARN `sync.script-timeout-applied`. (b) `tick`(seq 11, PLAYING, 750,000) → 다시 읽은 `lastBroadcastAt` ≠ `referenceAt`이라 저장만: 방송 0, `yris.sync.op{tick, stored}` +1. (c) 같은 `tick` → 방송 1회(`cause` interval, `reportIntervalMs` 5000, `reportSeq` 11) | 통합 | (→FR-4, LD-2) |
| 93 | [장애] 시간 초과이고 안 들어감 | 실행 전에 예외 | 버림, 방송 0, 오류 프레임 0 | 통합 | (→FR-4) |
| 94 | [장애] 회차 보고 시간 초과 | 92의 감싸기로 `episode`(81004132) | 방송 1회, `EpisodeCompleted(4131)`·`EpisodeChanged(4132)` 각 1건 | 통합 | (→FR-9, LD-2) |
| 95 | [장애] 상태 없는 보고 | B 키 지움(A `info` LIVE) | U1 `newhost`(seq 1, PAUSED, 0, 4127) → 초기화 뒤 반영(PREPARING 유지, `hostReporting` 1), 방송 1회 / U1 `tick`(4131) → 초기화 뒤 `DROPPED` episode-mismatch | 통합 | (→FR-1, LD-1) |
| 96 | [장애] A 복구 필요 | U1 `isHost` 뒤 `sync-op` 전에 A `info`를 지움, `find`가 LIVE로 다시 씀 | U1 `pause` → `RESTORE_NEEDED` → `find` 1회 → 다시 실행, 받아들임 | 통합 | (→FR-4, ARCH §5.4, SD-20) |
| 97 | [장애] 예상 못 한 예외 | `sync-op` 스크립트 오류 | 버림, 오류 프레임 0, ERROR `sync.error` 1줄 | 통합 | (→FR-4) |
| 98 | [와이어] payload | 20의 방송 | 칸 19개 이름·순서·타입 = §3.2, `referenceAt` 밀리초 3자리(0이면 `.000Z`), `syncVersion`·`changeVersion` 숫자, 중립 넷 null·false, `hostGraceMs` 60000, `ott.url` watch 주소 | 단위 | (→FR-1, ARCH §5.2, LD-15) |
| 99 | [와이어] REST = 방송 | 같은 상태의 방송 payload와 REST 본문 | 칸 집합·이름·타입 같음 | 통합 | (→FR-1, ARCH §5.3) |
| 100 | 없음(LD-15) | — | — | — | (→LD-15) |
| 101 | [와이어] 링크 없음 | Rc 2302 | `ott` = {provider NETFLIX, videoId null, url null, urlStatus MISSING} | 단위 | (→FR-1, ARCH §5.2) |
| 102 | [순서] 받아들인 뒤에만 | `DROPPED`·`STORED`·`UNCHANGED`·`SKIPPED`·`GONE` / 받아들인 보고 | `RoomEventBus` 호출 0 / 방송 1회, 보낸 세션에 직접 보내는 메시지 0 | 통합 | (→SC-1, FR-4) |
| 103 | [관측] 로그 | 20 / 28의 `tick` / 122 | INFO `sync.change` 1줄(`roomId`·`cause`·`syncVersion`·`changeVersion`·`status`·`cowatchEpisodeId`·`hostVersion`·`seq`·`userId`) / INFO `sync.rejected` 1줄(`reason` not-host) / `sync.change` 없음. `Authorization`·IP·본문 원문 0 | 통합 | (→FR-4, ARCH §3 Backend) |
| 104 | [관측] 지표 | 20·28의 `tick`·123·132 | `yris.sync.op{pause, accepted}`·`{tick, dropped}`·`{tick, stored}`·`yris.sync.rejected{not-host}`·`yris.sync.timer{silence, ok}` 각 +1 | 통합 | (→FR-4, FR-10, ARCH §3 Backend) |
| 105 | [스레드] 처리 위치 | 16·61·75·1·56·88·132 | 보고(`isHost`, `episode`·완료 사건의 작품 조회 포함)는 STOMP 수신 스레드, `RoomCreated`는 발행 스레드, `HostChanged`·`RoomEnded`는 `sync-host-changed`, 침묵·부하 표본은 `sync-sweep` | 통합 | (→NFR-1, ARCH §3 Backend) |
| 106 | [빈] 상태 제공 하나 | 기본 프로파일 / `stub` 프로파일(테스트 `@Primary` 없음) | `SyncStateProvider` 빈 = `RedisSyncStateProvider` 하나 / `FixedSyncStateProvider` 하나. `stub` R1 스냅샷 `sync`는 5화 일시정지(`syncVersion` 1)이고, 같은 방 `GET …/sync`는 Redis 상태라 `syncVersion`이 더 큼 | 통합 | (→FR-1, ARCH §11, SD-18) |
| 107 | [A 실물] A 실제 스크립트 | 생성 API로 A1 4127~4138 방(방장 U3, U2 참여) | B 상태 생김 → U3 `newhost`·`play` 받아들임 → `RoomLifecycle.changeHost(방, U2, …)` → U3 `tick` 버림, U2 `newhost`(hv 1, seq 1) 받아들임 → `end` → B 키 0 | 통합 | (→NFR-1, SD-12, ARCH §7) |
| 108 | [A 실물] 방 닫힘 | 생성 API 방을 4138 PLAYING으로 둠(방장 U3) | U3 `tick`(1,560,000) → `EpisodeCompleted(4138)` → room-close가 `end(EPISODE_COMPLETED)`, `RoomEnded` 처리 뒤 B 키 0 | 통합 | (→FR-9, ARCH §5.4, SD-32) |
| 109 | [A 실물] 범위 끝 건너뜀 | Rd 4137(`final` 1)에서 완료 보고 | `EpisodeCompleted(4138)`로 방이 닫힘 | 통합 | (→FR-9, SD-32) |
| 110 | [A 실물] 스냅샷 | 생성 API로 만든 새 방 | 스냅샷 `sync` = 시작 회차 0:00 `playing` false. 칸 = 계약 6-2 `SyncState` 여섯(`episode`·`playing`·`positionMs`·`referenceAt`·`syncVersion`·`ott`). 이어 부른 REST 본문과 `episode`·`playing`·`positionMs`·`syncVersion`·`ott`가 같고, `referenceAt`은 각자 응답 순간이라 REST 값 이전 5초 안 | 통합 | (→FR-1, ARCH §11, ARCH §5.3, SD-17) |
| 111 | [보고] 방장 아님은 먼저 버림 | R1 4131 PLAYING / R1 B 키 지움(A `info` LIVE) | U2 `episode`(81004132) / U2 `play` → 둘 다 버림, `isHost` 1회, `hostVersion`·`sync-read`·`sync-op`·작품 조회·`find` 0회, B 상태·예약 변화 없음(뒤는 B 키 0 그대로), 방송 0. 앞 경우는 이어 U1 `episode`를 받아들임 | 통합 | (→FR-4, NFR-1, SD-12, SD-20) |
| 112 | [경합] 확인 뒤 방장 바뀜 | R1 4131 PLAYING, U1 방장 | U1 `episode`(81004132)의 작품 조회 도중 A 방장이 U2로 바뀜 → `DROPPED` not-host, 회차 그대로, 방송 0, 사건 0 | 통합 | (→NFR-1, SD-12) |
| 113 | 없음(LD-12) | — | — | — | (→LD-12) |
| 114 | [장애] 종료 회차 완료의 시간 초과 | R1 4138(`final` 1) PLAYING, 92의 감싸기 | U1 `tick`(seq 11, 1,560,000) → 다시 읽기 `reportSeq` 11·`completed` 1 → 방송 1회, `EpisodeCompleted(4138)` 1건, room-close가 방을 닫음 | 통합 | (→FR-9, LD-2, SD-32) |
| 115 | [관측] JSON 아닌 본문 | U1 c1, `content-type: application/json`. 본문 `not json` 뒤 본문 `{}` | 오류 프레임 0, INFO `sync.rejected` 2줄(`reason` invalid-request, `userId` U1), `yris.sync.rejected{invalid-request}`·`yris.sync.op{unknown, dropped}` 각 +2 | 통합 | (→FR-4, ARCH §3 Backend) |
| 116 | [종료] 범위 끝이 목록에 없는 완료 | Rd 4137(`final` 1), 완료 때 작품 조회 목록이 4127~4137 / 완료 때 작품 조회 예외 | 둘 다 `completed` 1, `EpisodeCompleted(4137)` → `EpisodeCompleted({4138, null, null})`, room-close가 `end(EPISODE_COMPLETED)` | 통합 | (→FR-9, 계약 6-3, ARCH §4.3) |
| 117 | [검증] 형식이 틀린 요청 ID | U1 c1이 `x-request-id: c9f2`로 맞는 `pause` | 받아들임, 방송 1회, 오류 프레임 0, 로그에 `requestId` 칸 없음 | 통합 | (→FR-4, ARCH §5.1) |
| 118 | [방 끝] 실행기 | `pauseRedis()` 뒤 `RoomEnded(R1)` 발행 / 실행기 대기열 가득(막힌 작업 주입) | sync 리스너가 50ms 안 반환, 처리는 `sync-host-changed` / 버림, WARN `sync.room-ended.rejected`, `yris.sync.event{room-ended, rejected}` +1. 이어 A `info` 없음·`find` ENDED에서 침묵 처리 → `sync-cleanup`, B 키 0 | 통합 | (→FR-1, ARCH §5.4) |
| 119 | 없음(SD-32) | — | — | — | (→SD-32) |
| 120 | [회차] 새 조회가 FINAL | R1 4131(`final` 0) PLAYING, 작품 조회에서 4132~4138이 MISSING | `episode`(81004132) → 버림(not-next-episode), 상태 그대로, 사건 0 | 통합 | (→FR-7, NFR-2, SD-30) |
| 121 | [current] 복구 요약 회차 | R1 B 상태 4131, A 방 키만 지움(B 키 남김, RDS LIVE) | U1 `GET /v1/rooms/R1` → A 복구가 부른 `current()` = 4131, 로비 요약 `nowEpisode` 4131 | 통합 | (→FR-1, SD-19) |
| 122 | [보고] 주기 보고 바로 방송 | R1 4131 PLAYING, 기본 보고 상태 | U1 `tick`(seq 11, PLAYING, 750,000) → `positionMs` 750,000, `referenceAt` = M, `syncVersion` 오름, `changeVersion`·`lastCause` 그대로, `reportSeq` 11, `lastBroadcastAt` = M, 방송 1회(`cause` tick) | 통합 | (→FR-4, SD-24, LD-5) |
| 123 | [하한] 저장만 | 122 조건에서 `lastBroadcastAt` = N − 1,000 | `tick`(seq 11) → `STORED`: 위치·`reportSeq`·`syncVersion` 바뀜(LD-10), `lastBroadcastAt` 그대로, `R1:silence` = M + 15,000, 방송 0 | Lua | (→FR-4, SD-24, LD-10) |
| 124 | [하한] 저장 뒤 조회 | 123 뒤 U2 `GET …/sync` | `positionMs`·`reportSeq`·`syncVersion`이 123에서 저장한 값 기준 | 통합 | (→FR-1, ARCH §5.3) |
| 125 | [하한] 바뀜 보고는 늘 방송 | `lastBroadcastAt` = N − 500 | `pause`·`seek`·`buffer`·`ad`·`newhost` 각각 → 방송 대상(`OK`), `changeVersion` 오름 | Lua | (→FR-4, SD-24) |
| 126 | [하한] 신호 없음 뒤 첫 주기 보고 | `hostReporting` 0(침묵 뒤), `lastBroadcastAt` = N − 500 | `tick` → `OK`, `hostReporting` 1, 결과 원인 tick | Lua | (→FR-10, SD-27) |
| 127 | [바뀜 버전] 주기 방송에 마지막 바뀜 | U1 `pause`(seq 11) 받아들임(`changeVersion` V1), 이어 `tick`(seq 12) | `tick` 방송의 `changeVersion` V1, `syncVersion` > V1, `cause` tick. REST `cause` pause | 통합 | (→FR-4, LD-6) |
| 128 | [순서] `newhost`는 순번 무관 | R1 4131 PLAYING, 기본 보고 상태(`reportSeq` 412), `hostReporting` 0, A `hostVersion` 0(유예 안 복귀, `HostChanged` 없음) | U1 `newhost`(hv 0, seq 1, PAUSED, 724,000) → 받아들임, `reportSeq` 1, `fastReportsLeft` 3, `reportIntervalMs` 2000, `hostReporting` 1, `changeVersion` 오름, 결과 원인 newhost. 이어 `tick`(seq 2) 받아들임 | Lua | (→FR-15, SD-28, LD-12) |
| 129 | [순서] 같은 방장 패널 둘(브라우저 둘) | U1 c1이 seq 412까지 보냄 | c2 `newhost`(seq 1) 받아들임 → c1 `tick`(seq 413) 받아들임 → c2 `tick`(seq 2) stale로 버림. 방 위치가 c2 화면 → c1 화면 순으로 바뀜(수용) | 통합 | (→NFR-1, LD-12, ARCH §7) |
| 130 | [침묵] 보고마다 미룸 | R1 PLAYING, n 5000 | `tick` 방송 / `tick` 저장만 → 둘 다 `R1:silence` = M + 15,000 | Lua | (→FR-10, LD-4) |
| 131 | [침묵] n 바꾼 직후 | R1 PLAYING, n 5000 | `pause` → n 30000, `R1:silence` = M + 90,000 → `tick` → M + 90,000 → `play` → n 5000, M + 90,000 → `tick` → M + 15,000 | Lua | (→FR-10, SD-24) |
| 132 | [침묵] 마감 | R1 PLAYING `hostReporting` 1, `R1:silence` 점수를 N − 10으로 옮김. (b) 92의 감싸기(실행 뒤 시간 초과) / `hostReporting` 0에서 같은 감싸기 / 실행 전에 예외 | `sweepOnce` → `hostReporting` 0, `syncVersion` 오름, 재생 상태·회차·`changeVersion` 그대로, 방송 1회(`cause` silence), `R1:silence` = M + 60,000. 다시 때가 되면 `SKIPPED`, 방송 0, 예약 다시 + 60,000. (b) 다시 읽은 `hostReporting` 0, 점수 ≠ 읽은 점수, 점수 = `lastBroadcastAt` + 60,000 → 방송 1회(`cause` silence), WARN `sync.script-timeout-applied`, `yris.sync.timer{silence, ok}` +1 / `SKIPPED`라 방송 0, 예약만 다시 잡힘 / 원소 그대로, 다음 틱이 방송 1회 | 통합 | (→FR-10, SC-6, SD-27) |
| 133 | [침묵] 완료 방 | `completed` 1, `hostReporting` 1, `R1:silence` 지남 | `SKIPPED`, 상태 그대로, 방송 0, `R1:silence` = M + 60,000 | Lua | (→FR-10, ARCH §4.3) |
| 134 | [n] 재생 상태별 | 교체 직후 횟수 없음, 부하 꺼짐 | 보고 status PLAYING → 5000 / PAUSED·BUFFERING·AD·ENDED → 30000 / PREPARING 방의 PAUSED 보고 → 30000 | Lua | (→FR-4, SD-29, LD-13) |
| 135 | [n] 교체 직후 | `newhost`(seq 1) 뒤 PLAYING `tick` 셋(2초 간격) | `reportIntervalMs` 2000(횟수 3) → 2000(2) → 2000(1) → 5000(0). 셋째 `tick`의 결과 원인 interval | Lua | (→FR-15, SD-29) |
| 136 | [n] 바뀜 방송에 담음 | R1 PLAYING, n 5000 | U1 `pause` → 방송 1회(`cause` pause, `reportIntervalMs` 30000), `interval` 방송 0 | 통합 | (→FR-4, SD-29) |
| 137 | [n] 부하 단계 | 테스트 게이지 = 1,000, `sweepOnce`로 표본 | 표본 순간 방송 0. 이어 PLAYING 방 `tick` → `reportIntervalMs` 10000, 방송 `cause` interval / PAUSED 방 → 30000 그대로 / `HostChanged` → 10000. 게이지 50 → 표본 뒤 PLAYING 방 첫 `tick` → 5000, `cause` interval | 통합 | (→FR-4, SD-29, LD-13) |
| 138 | [n] 부하 판정 | `SyncLoadMonitor` 표본 차례: 게이지 없음 / 999 / 1,000 / 500 / 101 / 100 | 꺼짐 / 꺼짐 / 켜짐 / 켜짐 / 켜짐 / 꺼짐. 지표 `yris.sync.load` = 단계(0·1) | 단위 | (→FR-4, LD-13) |
| 139 | [상태] 버퍼링 | R1 PLAYING | `buffer`(seq 11, BUFFERING, 750,000) → BUFFERING, 방송 `playing` false·`positionMs` 750,000(흐르지 않음), n 30000, `changeVersion` 오름. 이어 `play`(seq 12, PLAYING) → PLAYING | 통합 | (→FR-2, SD-26) |
| 140 | [상태] 광고 | R1 PLAYING | `ad`(seq 11, AD, 750,000) → `status` AD, 방송 `cause` ad·`playing` false, `current()`의 `playing` false | 통합 | (→FR-2, SD-26) |
| 141 | [상태] 준비중 유지 | R1 PREPARING | `newhost`·`seek`·`pause`의 status PAUSED·BUFFERING·AD·ENDED → PREPARING 유지, 위치만 보고 값 / `play`(PLAYING) → PLAYING | Lua | (→FR-6, SD-5) |
| 142 | [상태] 종료 회차 아닌 끝 | R1 4131(`final` 0) PLAYING | `pause`(ENDED, 1,500,000) → PAUSED, `completed` 0, 사건 0 | Lua | (→FR-7, ARCH §4.3) |
| 143 | [회차] 다른 회차 보고 | R1 4131 | `tick`·`pause`·`newhost`의 `cowatchEpisodeId` 4133 → `DROPPED` episode-mismatch, 상태 그대로, 사건 0 | Lua | (→FR-9, SC-5, SD-28) |
| 144 | [회차] 다음이 아닌 영상 | R1 4131 PLAYING | `episode`의 `netflixVideoId` 81004133(다다음 화) / 81004130(앞 화) / 99999999(다른 작품) → 버림(not-next-episode), `sync-op` 0회, 사건 0 | 통합 | (→NFR-2, SC-5, SD-30) |
| 145 | [유예] `hostGraceMs` | 기본 설정 / 테스트 속성 `yris.presence.grace-period=45s` | 방송·REST `hostGraceMs` 60000 / 45000. `sync` 패키지의 `PresenceProperties` 참조 0(A 구조 규칙 5) | 통합 | (→FR-14, SD-31) |
| 146 | [호환] 옛 hash | 배포 전 모양 hash(`autoPlayArmed`·`autoPlayAt`·`hostVideoId`·`hostVideoHostVersion`·`lastRequestId` 있음, `changeVersion`·`reportIntervalMs`·`hostReporting` 없음), R1 PLAYING | REST 200: `changeVersion` = `syncVersion`, `reportIntervalMs` 5000, `hostReporting` false, 중립 넷. 이어 U1 `newhost` 받아들임 → 옛 칸 다섯 삭제 | 통합 | (→FR-1, LD-15) |
| 147 | [옛 예약] 옛 멤버 | 예약: `R1:resend`(지남)·`R2:autoplay`(지남)·`R3:runtime`(N + 600,000)·`R1:silence`(지남). (b) 옛 초기화 모양 R1(`changeVersion`·`reportIntervalMs`·`hostReporting` 없음, `autoPlayArmed` 있음), 예약은 `R1:resend`(지남) 하나 | `sweepOnce` → `R1:resend`·`R2:autoplay` 삭제, `R1:silence` 처리, `R2:silence` = M + 60,000 생김(R2 B 상태 없음), `R3:runtime`은 남았다가 때가 되면 삭제되고 `R3:silence` 생김. 상태 hash 변화는 `R1:silence` 처리뿐. (b) `R1:resend` 삭제, 예약 = `R1:silence`(M + 60,000) 하나, 상태 그대로, 방송 0. 이어 A `info` 없음·`find` ENDED에서 그 예약이 때가 되면 B 키 0 | 통합 | (→FR-10, LD-15, ARCH §7) |
| 148 | [호출 수] 보고 경로 | R1 4131 PLAYING / R1 4138(`final` 1) | `tick` → `isHost` 1·`sync-op` 1, `sync-read`·작품 조회 0 / `episode` → `isHost` 1·`sync-read` 1·작품 조회 1·`sync-op` 1 / 완료 보고 → 사건용 작품 조회 1 더 | 통합 | (→NFR-1, ARCH §8) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

### 5.1 키와 hash 칸 (ARCH §4.1·§4.2 구현)

- 상태 `cowatch:sync:room:{roomId}:state`(hash), 예약
  `cowatch:sync:timers`(zset). TTL 없음

| 칸 | Redis 값 | 칸이 없으면 |
|---|---|---|
| `cowatchTitleId` · `endCowatchEpisodeId` | 10진 정수 | (늘 있음) |
| `episode` | JSON `{"cowatchEpisodeId":4131,"season":2,"episode":5}`, 번호 null 가능 | (늘 있음) |
| `runtimeMs` | 10진 정수 ≥ 1(`runtimeSec` × 1000. `runtimeSec`이 없거나 0 이하이면 칸 없음) | 러닝타임 없음 |
| `netflixVideoId` | 숫자 문자열 | 링크 없음 |
| `final` · `completed` | `1`·`0` | (늘 있음) |
| `status` | `PREPARING`·`PLAYING`·`PAUSED`·`BUFFERING`·`AD` | (늘 있음) |
| `positionMs` · `referenceAt` | 10진 정수(`referenceAt`은 epoch ms) | (늘 있음) |
| `reportHostVersion` · `reportSeq` | 10진 정수 | 받아들인 보고 없음. `reportSeq`는 교체 뒤에도 없음 |
| `changeVersion` | 10진 정수 | 옛 hash. `syncVersion`으로 읽음 |
| `lastCause` | 바뀜 `cause`(`tick` 아닌 보고 `cause`) | 초기화 뒤 바뀜 없음. 값이 바뀜 원인 일곱(`play`·`pause`·`seek`·`buffer`·`ad`·`episode`·`newhost`) 밖이어도(옛 hash의 `advance`·`autoplay`·`host-video`·`runtime`·`host-changed` 등) 없는 것(null)으로 읽음 |
| `reportIntervalMs` | 10진 정수(ms) | 옛 hash. §5.7 기본값으로 읽음 |
| `fastReportsLeft` | 10진 정수 1~3 | 0 |
| `hostReporting` | `1`·`0` | 옛 hash. 0으로 읽음 |
| `lastBroadcastAt` | epoch ms | 방송 없음(하한에 걸리지 않음) |
| `syncVersion` | 10진 정수 | (늘 있음) |

- 값이 없으면 칸을 지움(`HDEL`). 빈 문자열을 쓰지 않음
- 옛 칸 다섯(`autoPlayArmed`·`autoPlayAt`·
  `hostVideoId`·`hostVideoHostVersion`·
  `lastRequestId`)은 읽지 않고, `sync-op`이 상태를
  쓸 때 지움(LD-15)
- A `cowatch:room:room:{roomId}:info`는 `sync-op`만
  읽음. `status`·`hostId`(UUID 소문자 표기)·
  `hostVersion`만 읽고 쓰지 않음(room-core §3.4,
  SD-12, SD-20)

### 5.2 스크립트

| 스크립트 | KEYS | ARGV | 반환 |
|---|---|---|---|
| `sync-op` | 상태 · 예약 · A `info` | 종류(`report`·`silence`·`host-changed`) · 보고자 uid · `hostVersion` · `seq` · 회차 ID · 위치 · `status` · `cause` · 읽은 예약 점수 · 다음 회차 JSON · roomId · n 넷(재생·그 밖·교체 직후·부하) · 교체 직후 횟수 · 다시 잡는 간격 · 부하 단계(`1`·`0`) | {코드, 지금 ms, 사유 또는 방송 원인, 상태(HGETALL)…}. 사유는 `DROPPED`만, 방송 원인은 `OK`·`EPISODE`·`COMPLETED`만. 상태는 그 셋일 때만 |
| `sync-init` | 상태 · 예약 | roomId · `cowatchTitleId` · `endCowatchEpisodeId` · 회차 JSON · `netflixVideoId` · `runtimeMs` · `final` · 준비중 n · 다시 잡는 간격 | {코드, 지금, 상태…}. 코드 `CREATED`·`EXISTS` |
| `sync-read` | 상태 | 없음 | {코드, 지금, 상태…}. 코드 `OK`·`NO_STATE` |
| `sync-due` | 예약 | 개수 100 · 다시 잡는 간격 | {지금, 지운 옛 멤버 수, 멤버, 점수, …}. `ZRANGEBYSCORE -inf 지금 WITHSCORES LIMIT 0 100`에서 `:silence`가 아닌 멤버는 같은 스크립트에서 지우고 돌려주지 않음. 지울 때 그 방 `{roomId}:silence`가 없으면 `ZADD NX` 지금 + 다시 잡는 간격 |
| `sync-timer-postpone` | 예약 | 멤버 · 읽은 점수 · 지연 ms | 점수가 읽은 값과 같을 때만 스크립트 `TIME` + 지연으로 옮기고 `1`, 아니면 `0` |
| `sync-cleanup` | 상태 · 예약 | roomId | 상태와 그 방 멤버 넷(`silence`, 옛 `resend`·`autoplay`·`runtime`) 삭제, `DELETED`·`ABSENT` |

- 쓰지 않는 ARGV는 빈 문자열. 보고 칸은 `report`만,
  사건 `hostVersion`은 `host-changed`만, 읽은 점수는
  `silence`만, 다음 회차 JSON은 `cause` `episode`만
- 지금 = 스크립트 안 `TIME`(Redis 7.1 효과 복제라 읽은
  뒤 쓰기 가능). A 키는 `sync-op`만 B·예약 키와 함께
  다룸(단일 노드, ARCH §7, SD-20)

### 5.3 `sync-op` 판정과 전이 (ARCH §4.3 구현)

**보고 흐름**(`SyncCommandService`). 1은 한 번만 하고,
2~4는 `NO_STATE`·`RESTORE_NEEDED` 처리 뒤 한 번 다시
함.

1. §3.1 검사, 이어 `RoomAccess.isHost`. 실패하면
   버리고 끝냄(§2 「방장 보고」)
2. `cause` `episode`면 `sync-read`. `NO_STATE`면 초기화
   뒤 2부터 다시
3. `episode`면 보고 회차가 읽은 지금 회차인지
   확인한 뒤 작품을 조회해 §5.4를 계산함. 회차가
   다르면 조회 없이 버리고, NEXT가 아니거나 영상이
   다르면 버림
4. `sync-op` 한 번. 결과는 아래 코드 표

`sync-op` 안에서는 위에서 처음 걸리는 줄이 결과.

| 순서 | 조건 | 결과 |
|---|---|---|
| 1 | (침묵) 멤버 점수 ≠ 읽은 점수 | `GONE` |
| 2 | A `info` 없음 | `RESTORE_NEEDED` |
| 3 | A `status` ≠ `LIVE` | `ROOM_ENDED` |
| 4 | B 상태 없음 | `NO_STATE`(침묵이면 그 멤버 삭제) |
| 5 | (보고) 보고자 ≠ A `hostId`, 또는 `hostVersion` ≠ A `hostVersion` | `DROPPED` not-host |
| 6 | `completed` 1 | 보고 `DROPPED` completed, 교체 `UNCHANGED`, 침묵 `SKIPPED`(예약은 다시 잡음) |
| 7 | (보고) `cowatchEpisodeId` ≠ 지금 회차 ID | `DROPPED` episode-mismatch |
| 8 | (보고) `cause` ≠ `newhost`이고 `hostVersion` = `reportHostVersion`이고 `seq` ≤ `reportSeq` | `DROPPED` stale |
| 9 | 아래 종류별 표 | |

| 종류 | 조건 | 바뀌는 것 · 코드 |
|---|---|---|
| 보고 공통 | 1~8 통과 | 위치 = 보고 값, `referenceAt` = 지금, 재생 상태(§2 「재생 상태」, `ENDED`는 `PAUSED`), `reportHostVersion`·`reportSeq` = 보고 값, `hostReporting` 1, 교체 직후 횟수·n(§5.7), 침묵 예약(§5.5), 옛 칸 삭제, `syncVersion`(§5.6) |
| `episode` | 다음 회차 JSON이 NEXT | 회차·`netflixVideoId`·`runtimeMs`·`final` = NEXT 값, 재생 상태 = 보고 값(`ENDED`는 `PAUSED`, `PREPARING` 유지 없음). `EPISODE` |
| 종료 회차 완료 | `episode`가 아니고, `final` 1이고, 위치 ≥ `runtimeMs`이거나 `status` `ENDED` | `completed` 1, `PAUSED`. `COMPLETED` |
| `tick` | 그 밖 | n이 바뀌면 `OK`(원인 `interval`). 아니면 보고 전 `hostReporting` 1이고 지금 − `lastBroadcastAt` < 보고 전 n / 2일 때 `STORED`, 그 밖 `OK`(원인 `tick`) |
| 그 밖 `cause` | 그 밖 | `OK`(원인 = `cause`) |
| `silence` | 보고 전 `hostReporting` 1 | `hostReporting` 0, `OK`(원인 `silence`). 0이면 `SKIPPED`. 둘 다 예약 = 지금 + 다시 잡는 간격 |
| `host-changed` | A `hostVersion` = 사건 값이고 사건 값 > `reportHostVersion`(없으면 −1) | `hostReporting` 0, `reportHostVersion` = 사건 값, `reportSeq` 삭제, 교체 직후 횟수 3, n(§5.7), 예약 = 지금 + 다시 잡는 간격. `OK`(원인 `host-changed`). 아니면 `UNCHANGED` |

- 보고 `cause`가 `tick`이 아니면 같은 스크립트에서
  `changeVersion` = 새 `syncVersion`, `lastCause` =
  `cause`
- 방송 코드(`OK`·`EPISODE`·`COMPLETED`)는
  `lastBroadcastAt` = 지금
- `STORED`도 `syncVersion`을 올림(LD-10).
  `DROPPED`·`UNCHANGED`·`GONE`은 아무것도 쓰지 않고,
  `SKIPPED`는 예약만 다시 잡음

| 코드 | 보고 | 침묵·교체 |
|---|---|---|
| `OK` | 방송(`cause` = 돌려받은 원인) | 방송(`silence`·`host-changed`) |
| `EPISODE` | 방송 뒤 회차 사건(§5.4) | (없음) |
| `COMPLETED` | 방송 뒤 완료 사건(§5.4) | (없음) |
| `STORED` | 아무것도 하지 않음 | (없음) |
| `DROPPED` | 버림, 사유를 로그·지표에 | (없음) |
| `UNCHANGED`·`SKIPPED`·`GONE` | (없음) | 아무것도 하지 않음 |
| `NO_STATE` | 초기화 뒤 한 번 다시 | 침묵은 초기화(`trigger` sweep), 교체는 없음(바꿀 상태가 없음) |
| `RESTORE_NEEDED` | `find`가 LIVE면 한 번 다시. 끝난 방·empty면 `sync-cleanup` 뒤 버림 | 같은 처리 |
| `ROOM_ENDED` | `sync-cleanup` 뒤 버림 | `sync-cleanup` |

- 다시 한 번 해도 `NO_STATE`·`RESTORE_NEEDED`면 보고는
  버리고, 침묵은 다음 틱에 맡김
- `ROOM_ENDED`는 방어 분기. A `room-end.lua`가
  `info`를 지우므로 끝난 방은 늘 `RESTORE_NEEDED` →
  `find` ENDED → `sync-cleanup`으로 감

### 5.4 회차 계산 (`EpisodeSequence`)

- 입력: 작품 조회 결과, 지금 회차(ID·시즌·화), 범위
  끝 ID(`endCowatchEpisodeId`)
- 회차 줄 = `seasons`를 시즌 번호 순, 그 안을 화 번호
  순으로 편 목록
- 지금 회차를 ID로 찾음. 못 찾으면 상태의 (시즌, 화)
  바로 뒤 회차부터 봄. 상태 번호가 null이거나 범위 끝
  ID를 못 찾으면 FINAL(건너뛴 목록 없음)
- 지금 다음부터 범위 끝까지: `MISSING`(또는
  `netflixVideoId` 없음)은 건너뛴 목록에 넣고, 첫
  `OK`가 다음 회차. `OK`가 없으면 FINAL이고 그 뒤
  범위 회차 전부가 건너뛴 목록
- 작품 조회 empty면 FINAL, 건너뛴 목록 없음
- 회차의 `final` = 그 회차에서 같은 계산이 FINAL.
  초기화·전환 때 정함
- `sync-op`에 넘기는 다음 회차 JSON(값 없는 칸은 null):
  `{"type":"NEXT","episode":{…},"netflixVideoId":`
  `"81004132","runtimeMs":1560000,"final":false}`
- 전환 사건(방송 다음): `EpisodeCompleted(지금)` →
  건너뛴 회차마다 `EpisodeCompleted` →
  `EpisodeChanged(다음)`. 모두 `syncVersion` = 새
  버전, `at` = 받아들인 지금. 건너뛴 회차의
  `EpisodeRef`는 작품 조회의 (ID, 시즌, 화)
- 완료 사건(방송 다음): `COMPLETED` 뒤 작품을 한 번
  조회해 같은 계산을 함
  - `EpisodeCompleted(지금)` → 건너뛴 회차마다
    `EpisodeCompleted`
  - 여기까지 범위 끝 회차가 없으면 범위 끝
    `EpisodeCompleted`를 마지막에 하나 더(계약 6-3,
    room-close). 그 `EpisodeRef`는 조회에 있으면 (ID,
    시즌, 화), 없으면 (`endCowatchEpisodeId`, null,
    null)
  - 조회가 empty·예외면 `EpisodeCompleted(지금)` 뒤,
    지금이 범위 끝이 아닐 때 (`endCowatchEpisodeId`,
    null, null) 하나

### 5.5 예약과 스윕

- 멤버 `{roomId}:silence`, 방마다 최대 하나

| 때 | 점수 |
|---|---|
| 보고를 받아들임(`STORED` 포함) | 지금 + 3 × max(보고 전 n, 새 n) |
| 초기화, 교체, 침묵 처리(`OK`·`SKIPPED`) | 지금 + 60,000(다시 잡는 간격) |
| 옛 멤버를 지운 방에 침묵 예약이 없음(`sync-due`, `NX`) | 지금 + 60,000 |

- 한 틱(`sweepOnce()`)
  - 틱 시작에 부하 표본(§5.7)
  - `sync-due`(옛 멤버 삭제) → 원소를 섞음 → 원소마다
    `sync-op` 침묵(읽은 점수) → §5.3 코드 표
  - Redis 순간 장애면 그 틱을 끝냄. 그 밖 예외는 ERROR
    `sync.error`를 남기고 그 원소를
    `sync-timer-postpone`(지금 + 5초)으로 미룬 뒤(WARN
    `sync.timer.postponed`) 다음 원소로 감
- 처리 전에 서버가 멈추면 원소가 남아 다음 틱에 다른 서버가 처리(LD-4)

### 5.6 시각·버전·위치

- 지금 = `TIME`의 초 × 1000 + 마이크로초 ÷ 1000
  (내림). 앱 서버 시계는 위치·버전·사건 `at`에 쓰지
  않음(LD-2). REST·`current()`의 지금은 `sync-read`가
  돌려준 값
- `syncVersion` = max(지금, 이전 + 1). 초기화는
  지금이고 `changeVersion`도 같은 값(LD-10)
- 지금 위치 = `PLAYING`이면 max(0, `positionMs` +
  (지금 − `referenceAt`)), 아니면 `positionMs`.
  러닝타임으로 자르지 않음
- 트랜잭션 경계: 상태 하나의 변경은 `sync-op` 한 번.
  방송·사건 발행은 그 뒤 Java가 하고, 실패해도 상태를
  되돌리지 않음(빠진 방송은 다음 보고가 메움, LD-5)

### 5.7 보고 간격 n

- 기본: 재생 상태 `PLAYING`이면 5,000, 그 밖
  (`PREPARING`·`PAUSED`·`BUFFERING`·`AD`) 30,000
- 교체 직후 횟수(`fastReportsLeft`)가 1 이상이면 2,000
- 부하 단계면 max(위 값, 10,000)
- 횟수: `newhost` 보고와 교체가 3으로 둠. 그 밖
  받아들인 보고(`STORED` 포함)는 1 줄인 뒤 n을 계산
- n이 바뀜 = 새 n ≠ 보고 전 `reportIntervalMs`
- 부하 단계(`SyncLoadMonitor`, 서버마다)
  - 스윕 틱마다 `MeterRegistry`에서 게이지
    `yris.bridge.publish.queue`를 읽음. 없으면 0
    (`stub`)
  - 꺼짐에서 1,000 이상이면 켬, 켜짐에서 100 이하면 끔
  - 단계는 `sync-op` 인자로 넘김

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

### 6.1 `develop` 위 구현 (ARCH §11)

room-core·FDH-253이 `develop`에 있어 그 타입을 그대로
씀.

- 쓰는 A 타입
  - 방: `RoomAccess`(`find`·`requireMember`·
    `isHost`, 계약 3-1), `RoomSnapshot`,
    `EpisodeRef`, `OttRef`(room-core §3.5).
    `RoomSnapshot`은 `SyncRoomScope.from`만 읽음
  - 사건: `RoomCreated`·`HostChanged`·`RoomEnded`
    (계약 3-3), `EpisodeChanged`·`EpisodeCompleted`
    (계약 6-3)
  - 실시간·공통: `RoomEventBus`, `TransientFailures`,
    `ErrorCode`, `YrisException`,
    `GlobalExceptionHandler`, `@AuthenticatedUser`
- 읽기만
  - 게이지 `yris.bridge.publish.queue`(FDH-267
    `BridgeMetrics`, `MeterRegistry`로 읽음)
  - 설정 `yris.presence.grace-period`:
    `yris.sync.host-grace`가
    `${yris.presence.grace-period}` 자리표시자로 받음.
    `PresenceProperties`는 가져오지 않음(A 구조 규칙 5)
- `PresenceQuery`·`StompErrors`는 쓰지 않음
- A의 `FixedSyncStateProvider`에 `@Profile("stub")`을
  붙이고 `StubProfileRulesTest`의 프로파일 무관 예외
  목록에서 뺌(SD-18). A의 다른 소스와 테스트는 고치지
  않음(아래 탐침 장치 빼고)
- FDH-253 탐침 `RealtimeProbes`를 가져온 테스트
  컨텍스트에서만 `syncStompController` 빈 정의를 걷는
  장치를 둠(SD-23)
- 작품 조회(계약 6-1): `stub`은 A의
  `FixedCatalogClient`, 그 밖은 catalog
  실구현(FDH-264)
- Redis 명령 제한 500ms는 `develop` 설정 그대로
  (room-core §3.6)
- 테스트 기반(`build.gradle`·
  `TestcontainersConfiguration`·`check` 배선)은 고치지
  않음. 새 테스트는 기존 sync 테스트 패키지에 둠
- `stub`의 고정 방 R1은 B 상태 없이 뜨고 첫 조회·보고·침묵 처리가
  만듦(LD-1)

### 6.2 다른 슬라이스·도메인과 맞물리는 것

- sync-engine이 제공(이 슬라이스가 기대)
  - 보고는 §3.1 모양. `seq`는 `hostVersion`마다
    늘어나고, 첫 보고는 `newhost`(SD-28)
  - 재생 상태가 바뀌는 보고는 `tick`이 아닌 `cause`로
    보냄. 바뀜 보고를 묶는 최소 간격(연결당 초당 [비공개]
    프레임 밑, 계약 1-4)은 sync-engine 몫
  - `episode` 보고는 방장 탭에 다음 회차를 연 뒤 새
    영상 ID로 보냄. 종료 회차에서 보내면 버림
  - REST `cause`는 null일 수 있고, 저장만 한 보고
    때문에 REST `syncVersion`이 마지막 방송보다 클 수
    있음
  - 입장·재연결과 큰 `syncVersion`의 스냅샷 때
    `GET …/sync`를 한 번 부름(SD-17)
- sync-bar: 서버 오류 슬러그를 받지 않음
- A(FDH-252·253)
  - A는 `current()`를 스냅샷 조립·`EpisodeChanged`
    뒤 로비 투영·로비 요약 재조정·복구에서 부름
  - 복구(`RoomRestorer.restore`)는 A `info`를 쓰기
    전에 부르고, B 상태가 있으면 그 회차를 받음(SD-19,
    케이스 121)
  - 방송은 보고를 받은 서버·교체를 처리한 서버·스윕
    서버가 따로 냄. 참가자는 `syncVersion`으로만 고름
    (계약 4-4)
- catalog: `CatalogClient.findSupportedTitle`(캐시
  없음, 호출마다 DB)

### 6.3 역반영 필요 (다른 스토리 문서는 고치지 않음)

- ARCH §7 역반영 표 중 이 슬라이스 구현과 맞물리는 행:
  #2·#4·#5·#9·#11

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `SyncStateResponse` 열아홉 칸과 중립 넷,
  `SyncState`·`SyncStateProvider`는 A 정의 그대로
  (→ARCH §5.2, SD-17, LD-15)
- [ ] 2. Lua 여섯(`sync-op` 보고·침묵·교체,
  `sync-due` 옛 멤버 삭제, `sync-cleanup` 멤버 넷),
  `SyncRedisRepository`·`SyncRedisKeys`
  (→LD-2, LD-4, LD-12, SD-12, SD-20)
- [ ] ✅ 체크포인트: Lua 층 케이스
- [ ] 3. `EpisodeSequence`(다음 회차·완료 사건),
  `SyncWireState`, `SyncLoadMonitor`
  (→FR-7, FR-9, LD-13)
- [ ] ✅ 체크포인트: 단위 케이스
- [ ] 4. `SyncInitializer`·
  `RedisSyncStateProvider`·`SyncQueryService`·
  `SyncController`, `stub` 전용
  `FixedSyncStateProvider`, `hostGraceMs` 자리표시자
  (→FR-1, FR-6, FR-14, LD-1, SD-18, SD-19, SD-31)
- [ ] 5. `SyncCommandService`(보고 흐름·버림·모호한
  결과), `SyncStompController`(오류 프레임 없음),
  `RealtimeProbes` 장치
  (→FR-3, FR-4, NFR-1, SD-20, SD-23, SD-24)
- [ ] 6. `SyncTimerSweeper`(침묵·부하 표본·옛 멤버)
  (→FR-10, LD-4, LD-13, LD-15)
- [ ] 7. `SyncLifecycleListener`(`HostChanged` 방송,
  `RoomEnded` 실행기) (→FR-15, ARCH §5.4)
- [ ] 8. 로그·지표(codegen-notes.md)
  (→ARCH §3 Backend)
- [ ] ✅ 체크포인트: 케이스 1~148(「없음」 행 빼고),
  레포 전체 `./gradlew check` 그린

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 모호한 결과(Redis 명령 시간 초과·연결 실패)의
  「들어갔다」 판정은 `sync-read`로 다시 읽은 값으로 함
  - 보고: 다시 읽은 (`reportHostVersion`,
    `reportSeq`)가 보낸 (`hostVersion`, `seq`)와 같음
  - `episode`면 회차가 다음 회차로 바뀌었을 때 전환
    사건을, `completed`가 1이면 완료 사건을 냄
  - `tick`: `lastBroadcastAt` ≠ `referenceAt`이면
    `STORED`. 아니면 방송, 침묵 점수 − `referenceAt`이
    3 × 새 n보다 크면 원인 `interval`, 그 밖 `tick`
  - n이 커진 `tick`(교체 직후 횟수 소진, 부하 켜짐)은
    원인 `tick`(알려진 한계, sync-engine이 둘을 같게
    다룸)
  - 침묵: `hostReporting` 0, 예약 점수가 읽은 값과
    다르고 `lastBroadcastAt` + 60,000이면 방송
  - 교체: `reportHostVersion`이 사건 값이고
    `hostReporting` 0이면 방송
  - 다시 읽기가 실패하면 들어가지 않은 것으로 봄
    (케이스 92~94, 114, 132)
- 사건이 두 번 나갈 수 있음(모호한 결과 처리). A
  소비가 멱등(room-close 종료 회차 비교, 로비 투영
  다시 읽기)
- 시작 회차가 링크 없음: 방장 영상이 생길 수 없어
  보고가 없고 준비중에 머묾(수용, ARCH §7, 케이스 10)
- 보던 중 작품이 공개에서 빠짐: `episode` 보고는 버림
  (케이스 72). 종료 회차 완료는 범위 끝 사건을
  (`endCowatchEpisodeId`, null, null)로 내어 A가 방을
  닫음(케이스 116)
- 전환 사이 어드민이 뒤 회차 링크를 바꿈: `episode`
  보고는 새 조회를 따름(케이스 120). 종료 회차 완료
  판정은 저장된 `final`을 따름
- 같은 방장의 브라우저 둘: 순번이 큰 쪽이 이겨 방
  위치가 두 화면을 오갈 수 있음(수용, ARCH §7, 케이스
  129)
- 롤링 배포 겹침: 옛 서버가 옛 칸·옛 멤버를 다시 쓸 수
  있음. 새 `sync-op`은 옛 칸을 읽지 않고 지우고, 옛
  멤버는 스윕이 지움(ARCH §7, 케이스 146·147)
- `stub` 프로파일의 스냅샷 `sync`(고정값)와 조회
  응답이 다름: 확장은 `syncVersion`이 큰 조회 응답을
  따름(SD-18, 케이스 106)
- 게이지 `yris.bridge.publish.queue` 이름이 바뀌면 부하
  단계가 늘 꺼짐(ARCH §7, 케이스 138). 이름의 정본은
  FDH-267 지표 표
