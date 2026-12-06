# Spec: 같이보기 실시간 접속·참여 상태 — 실시간 연결 기반 (connection)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-253-connection |
| 도메인 | BE |
| 목적 | `yris-cowatch-api`의 STOMP 연결 기반(인증·구독 판정·서버 보호·방 구독 거두기·로컬 감사·재배포 나눠 닫기)과, 다른 슬라이스가 구현할 포트의 정의·로컬 구현을 만드는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-253 (Approved) · ARCH-FDH-253 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-09-29 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`US-n`·`NFR-n`·`SC-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html) · 「room-core §n」·「강퇴 SPEC §n」 = FDH-252의 [SPEC FDH-222](../../fdh-252-방-생성-입장-권한/fdh-222-공개방-기반-서버/spec.md)·[SPEC FDH-228](../../fdh-252-방-생성-입장-권한/fdh-228-방장-강퇴/spec.md) · 「presence」·「room-close」·「bridge」 = 이 스토리의 다른 SPEC(ARCH §11). §4 케이스 표의 `#`는 이 문서 로컬 번호다. 목적지·오류 슬러그·종료 코드·봉투의 정본은 ARCH §3·§5와 계약이고 여기서는 구현 수준 세부만 더한다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-api` 한 PR(room-core 머지 뒤) — `common.realtime` 전부(ARCH §3), `common.event` 가산(`ChatDelivery`와 기본 빈·`ControlPublisher`와 로컬 구현·`LocalRoomEventBus`의 내장 브로커 전달·`SessionControlImpl`), 다른 슬라이스가 구현할 포트(세션 수명 훅 — 방 구독·해제·연결 끊김을 presence에 알리는 자리, `RoomBinding`)
- 도메인: BE
- 연결: PRD [FR-1, FR-2, FR-8, FR-9, NFR-1, NFR-2, NFR-4, NFR-5, SC-1, SC-3] / Architecture [§3 Backend, §5.1, §5.2, §6 D-1·D-9·D-10·D-15·D-16·D-17, §7, §8, §11] / 장부 [SD-1, SD-7, SD-8, SD-10, SD-11, SD-13, SD-14]
- 이 슬라이스 밖(경계만):
  - presence — 훅 구현(연결 Lua), 해제 실패 재시도 목록, 추가 뒤 로컬 표 재확인
  - bridge — Rabbit 구현, 제어 큐 소비, 기본 빈의 `stub` 이동, 공용 테스트 픽스처의 RabbitMQ
  - room-close — 종료 봉투를 만들어 `publishEnd`를 부르는 `RoomEnded` 리스너
  - cowatch 서버 배포 작업 — `stopTimeout`, `PutMetricData` 권한, ALB `/ws`, 오토스케일
  - core 인증·B — 웹·확장 동시 재발급 조율(FR-1은 CONNECT의 액세스 토큰 검증만)

## 2. 동작 명세 (Behavior Spec — EARS)

### 연결 수립 (→FR-1, US-1-1~1-4, SD-1, ARCH §6 D-1)
- WHEN CONNECT가 §3.3 판정을 통과하면, THE SYSTEM SHALL Principal(이름 = userId)을 세션에 두고 CONNECTED `user-name`에 userId를 싣는다.
- IF 토큰이 없거나 `AccessTokenVerifier`(room-core §3.5)가 거부하면, THEN THE SYSTEM SHALL ERROR `unauthenticated`(§3.7)로 거부한다 — 스프링이 1002로 닫는다.
- IF 클라이언트 송신 하트비트가 1~10000ms 밖이면(헤더 없음 = 0), THEN THE SYSTEM SHALL ERROR `heartbeat-required`로 거부한다.
- WHILE 연결이 열려 있으면, THE SYSTEM SHALL 토큰 만료와 무관하게 유지한다.
- IF 업그레이드 뒤 10초 안에 CONNECT가 없으면, THEN THE SYSTEM SHALL 4500으로 닫는다.
- IF CONNECT 전에 CONNECT·STOMP 아닌 프레임이 오거나 클라이언트 프레임을 해석하지 못하면, THEN THE SYSTEM SHALL ERROR와 1002로 닫되 로그는 남기지 않고 지표(`frames.dropped{reason=preconnect|parse}`)로만 센다. 스프링은 이 경우를 프레임마다 ERROR 로그로 남겨서, 토큰 없는 웹소켓 메시지 하나에 프레임 1,170개를 이어 붙이면 로그 1,170줄이 된다(실측 — 수신 속도 제한보다 앞 단계라 제한에 걸리지 않는다).

### 서버 보호 (→FR-1, US-1-5, NFR-4, ARCH §6 D-16)
- IF 방 [비공개]개를 구독 중인 연결에 새 방 SUBSCRIBE가 오면, THEN THE SYSTEM SHALL 버리고 `connection-room-limit-reached`로 통지한다(연결 유지).
- IF 이미 구독 중인 목적지(방 목적지 셋·개인 큐)를 다른 구독 id로 다시 SUBSCRIBE하거나, 이 연결에서 쓰고 있는 구독 id로 다른 목적지를 SUBSCRIBE하면, THEN THE SYSTEM SHALL 버리고 `invalid-destination`으로 통지한다(연결 유지). 같은 id로 같은 목적지를 다시 SUBSCRIBE하는 것만 대체로 통과한다 — 스프링 단순 브로커는 같은 id의 새 목적지를 목적지 캐시에만 올리고 세션 기록에는 옛 목적지를 남겨, 그 캐시 항목이 UNSUBSCRIBE·세션 종료 뒤에도 지워지지 않는다(방송 복제·메모리 증가). 한 연결의 구독은 방 짝마다 목적지당 하나·개인 큐 각 하나로 묶인다 — 상한이 없으면 같은 목적지 구독이 쌓여 방송 한 건이 그 수만큼 복제되고, 재시도 대기 상한(방 [비공개] × 목적지 3)의 전제도 깨진다.
- WHEN 이 서버의 같은 사용자 연결이 [비공개]개를 넘으면, THE SYSTEM SHALL 연결 시각이 가장 이른 연결을 1008 `too-many-connections`로 닫는다.
- WHEN 수신 프레임이 §3.6 한도를 넘으면, THE SYSTEM SHALL 버리고 통지하며, 넘침이 이어지거나 극단 속도면 1008 `frame-rate-exceeded`로 닫는다.
- IF 열린 소켓 수가 상한 이상일 때 업그레이드가 오면, THEN THE SYSTEM SHALL HTTP 503(본문 없음)으로 거부한다.
- WHILE 연결이 닫는 중이거나 소켓 표에서 이미 빠졌으면, THE SYSTEM SHALL 그 연결의 프레임을 통지·로그 없이 버리고 `frames.dropped{reason=closing}`으로 센다(닫는 중에 온 CONNECT 포함) — 서버가 닫기를 시작한 뒤에도 컨테이너는 한동안 소켓을 열린 것으로 보고, 그 사이 스프링이 해석기를 먼저 지워 늦게 온 프레임이 ERROR 로그를 남기기 때문이다.
- IF 구독 id가 없는 SUBSCRIBE(개인 큐 포함)나 UNSUBSCRIBE가 오면, THEN THE SYSTEM SHALL 통지·로그 없이 버리고 `frames.dropped{reason=destination}`으로 센다 — 단순 브로커까지 넘기면 프레임마다 헤더 전체가 든 ERROR 로그가 남는다.

### 방 구독 (→FR-1, FR-2, ARCH §6 D-15·D-17, SD-14)
- WHEN 방 목적지 SUBSCRIBE가 오면, THE SYSTEM SHALL §3.5 순서로 처리하고, 단순 브로커(스프링 내장 STOMP 브로커 — ARCH 실측 8)가 등록한 뒤 그 구독 id가 같은 목적지로 로컬 표에 남아 있을 때만 RECEIPT를 보낸다. 아니면 그 구독을 단순 브로커에서 지운다.
- IF 첫 참여 검사가 판정으로 실패하면, THEN THE SYSTEM SHALL `/user/queue/errors`에 그 슬러그를 보낸다(`room-ended`·`room-not-found` 포함).
- IF 참여 재확인이 판정으로 실패하면, THEN THE SYSTEM SHALL 되돌리고 강퇴·비참여는 errors로, 끝난 방·없는 방은 그 세션 `/user/queue/room`에 `room.ended`(reason null)로 알린다.
- WHEN `RoomBinding.acquire`(이 서버가 브로커에서 그 방 메시지를 받도록 묶기 — 계약 5-2)가 미확인(브로커 끊김·1초 초과·거부·방 단위 잠금을 1초 안에 못 잡음)을 돌려주면, THE SYSTEM SHALL 확인된 경우와 같이 계속하고 RECEIPT도 보낸다.
- IF 처리 중 순간 장애(§3.5 실패 표)가 나면, THEN THE SYSTEM SHALL 되돌리고 통지 없이 버린 뒤 그 SUBSCRIBE를 §3.5대로 처음부터 다시 처리한다(연결 유지).
- IF 처리 중 그 밖 오류가 나면, THEN THE SYSTEM SHALL 되돌리고 재시도 없이 그 세션 `/user/queue/errors`에 `internal-error`를 보낸다(연결 유지). presence 종료 중 거부는 알림 없이 버린다.
- WHEN UNSUBSCRIBE로 한 방의 목적지 구독이 모두 풀리면, THE SYSTEM SHALL 연결 잠금 안에서 그 (연결, 방)의 해제 훅과 `release`를 한 번 부른다.

### 전송 검사 (→FR-9, US-6-2)
- IF 로컬 표에 그 방이 없는 연결에서 방 목적지 SEND가 오면, THEN THE SYSTEM SHALL 버리고 `not-a-member`로 통지한다. 규칙(§3.4) 밖 프레임은 `invalid-destination`이다.

### 끊김 (→FR-2, US-2-2, SC-1)
- WHEN 클라이언트 DISCONNECT를 처리하면, THE SYSTEM SHALL (receipt가 있으면 RECEIPT를 보낸 뒤) 소켓을 닫는다. 스프링은 receipt가 붙은 DISCONNECT에 RECEIPT만 보내고 소켓을 열어 두어, 그 소켓이 로컬 표·하트비트 감시에서 빠진 채 태스크 연결 칸만 차지하고 남는다. 닫을 때를 RECEIPT 프레임 글의 receipt 값으로 가리지 않는다 — 스프링 인코더가 헤더 값의 `:`·`\`·줄바꿈을 다시 이스케이프해서 원문과 맞지 않는다. DISCONNECT의 receipt 값을 인코더와 같은 규칙(`\`→`\\`, `:`→`\c`, 줄바꿈→`\n`, CR→`\r`)으로 이스케이프해 적어 두고, 그 receipt-id를 가진 RECEIPT를 쓴 뒤, DISCONNECT 전에 넘긴 구독 RECEIPT를 모두 쓰고 나서 닫는다 — 구독 RECEIPT와 DISCONNECT의 RECEIPT는 둘 다 세션 순서 장치 없이 송신 실행기(여러 스레드)로 나가 쓰는 순서가 보장되지 않으므로, 「DISCONNECT 뒤 첫 RECEIPT」가 DISCONNECT의 것이라는 보장도, 앞선 구독 RECEIPT가 먼저 쓰인다는 보장도 없다. 소켓마다 넘겼지만 아직 안 쓴 구독 RECEIPT 수를 세어 0이 될 때 닫는다. 닫는 중 상태가 5초를 넘긴 소켓은 타이머가 닫는다(DISCONNECT를 처리한 소켓은 1000, 그 밖은 1011).
- WHEN 연결이 어떤 경로로든 닫히면, THE SYSTEM SHALL 로컬 표에서 그 연결을 빼고 끊김 훅을 방 목록과 함께 한 번, `release`를 방마다 부른다.
- IF 해제·끊김 훅이 예외를 던지면, THEN THE SYSTEM SHALL 로컬 정리를 마치고 지표와 WARN(roomId만)을 남긴다(presence 종료 중 거부는 남기지 않는다).

### 구독 거두기·강퇴·종료 (→FR-8, FR-9, US-5-5, US-6-1, NFR-1, ARCH §6 D-9·D-10·D-17)
- WHEN `SessionControl.revoke(roomId, userId)`가 불리면, THE SYSTEM SHALL 이 서버의 그 사용자 그 방 구독을 거두고 세션마다 `you-were-kicked`를 보낸 뒤 `publishRevoke`를 부르고, 발행 예외는 그대로 던진다.
- WHEN 종료 명령을 집행하면, THE SYSTEM SHALL 받은 봉투를 그대로 `/topic/rooms/{id}/room`에 보낸 뒤 그 방 구독을 거둔다. 거둔 짝의 그 세션 `room` 목적지 구독이 방송 전에 등록 확인되지 않았으면(등록 확인 전이거나, 방송 뒤·거두기 전에 확인됐으면) 그 세션 `/user/queue/room`에 같은 봉투를 보내고, 나머지는 알림 없이 거둔다. 「방송 전 확인」은 등록 확인 때 서버 전역 단조 순번을 찍고 방송 직전에 잡은 순번 스냅숏과 비교해 가린다 — 방송은 연결 잠금을 잡지 않아 거두는 시점의 「확인됨」이 「방송 전에 등록됨」을 뜻하지 않는다. 겹쳐 받으면 클라이언트가 eventId로 거른다(계약).
- IF 거둘 (연결, 방)이 이미 없으면, THEN THE SYSTEM SHALL 알림·훅 없이 끝낸다.

### 로컬 세션 감사 (→FR-8, FR-9, SC-3, ARCH §6 D-15)
- WHEN 감사 주기가 되거나 `runNow()`가 불리면, THE SYSTEM SHALL 로컬 (연결, 방) 쌍을 방별로 §3.8대로 대조해 끝난 방·강퇴·비참여 구독을 거두고, Redis 오류가 난 방만 다음 주기로 넘긴다.

### 방 이벤트 로컬 전달 (→FR-1, US-1-1, 계약 5-1·9-1)
- WHEN `LocalRoomEventBus.publish`가 불리면, THE SYSTEM SHALL `room`·`sync`는 봉투를 채워 `/topic/rooms/{id}/{domain}`으로 보내고, `chat`은 앱 공용 JsonMapper로 JsonNode를 만들어 `ChatDelivery.deliver`에 넘기며 그 예외는 지표로만 남긴다. 그 밖 도메인은 `IllegalArgumentException`이다.

### 웹 요청 동시 상한 (→NFR-2, NFR-4, ARCH §6 D-18)
- WHILE 이 서버가 처리 중인 HTTP 요청이 `rest-max-concurrent`개이면, THE SYSTEM SHALL 새 HTTP 요청을 기다리게 하지 않고 503 `server-busy`(계약 1-3)로 곧바로 돌려준다. WebSocket 연결 요청(`/ws`)과 `/actuator/**`는 세지 않는다.

### 재배포 종료 (→NFR-2, SD-10)
- WHEN 종료 신호를 받으면, THE SYSTEM SHALL 웹 요청 마무리 뒤·웹 서버 정지 전에 그때 열린 연결을 섞어 10초에 걸쳐 1012로 닫는다.

### 기록·마스킹 (→NFR-5, SD-8, SD-13)
- THE SYSTEM SHALL 연결 수립·종료와 서버 보호 종료를 로그 없이 지표로만 세고, A 소유 로거의 로그에서 §3.10의 IP·토큰·민감 키 값을 가린다 — 키-값 필드뿐 아니라 메시지 본문 안의 `키=값`·`키: 값` 꼴(스프링 메시징 예외가 세션 속성을 `{xClient=…, userAgent=…}`로 통째로 찍는다)도 가린다.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 포트와 타입 (이 슬라이스가 정의 — 교체 지점은 §6)

| 타입 | 시그니처 | 이 PR의 구현 |
|---|---|---|
| `common.realtime.SessionLifecycleListener` | `onRoomSubscribed(String connectionId, UUID userId, String roomId)` · `onRoomReleased(같은 인자)` · `onDisconnected(String connectionId, UUID userId, Set<String> roomIds)` | 무동작 기본 빈 |
| `common.realtime.RoomBinding` | `BindStatus acquire(String roomId)`(`CONFIRMED`·`UNCONFIRMED`, 예외 없음) · `void release(String roomId)`. `acquire`는 방 단위 잠금 대기까지 넣어 1초 안에 반환한다 — 잠금은 남은 시간으로 `tryLock`하고 못 잡으면 `UNCONFIRMED` | `LocalRoomBinding` — 늘 `CONFIRMED` |
| `common.event.ControlPublisher` | `publishRevoke(String roomId, UUID userId)` · `publishEnd(String roomId, RoomEndedEnvelope envelope)` — 실패는 예외 | `LocalControlPublisher` — 집행기 직접 호출 |
| `common.event.RoomEndedEnvelope` | `record(String eventId, String roomId, Instant at, String reason)` — 와이어 모양은 계약 4-4 `room.ended` | room-close가 한 번 만들고 모든 서버가 같은 eventId로 방송 |
| `common.realtime.ControlCommandHandler` | `revoke(String roomId, UUID userId)` · `end(String roomId, RoomEndedEnvelope envelope)` | 로컬·원격 공용 집행기 |
| `LocalSessionRegistry` 조회 | 연결 목록 · 방별 연결 · 사용자별 연결 · `instanceId()` · (연결, 방) 스냅샷 · `hasPair(connectionId, roomId)` | 잠금 없는 동시 맵 읽기 — 훅 안에서 불러도 교착 없음 |
| `common.realtime.SessionLifecycleStoppedException` | `RuntimeException`(데이터 접근 예외가 아님) | 훅 구현(presence)이 종료 중 접속 추가를 거부할 때 던진다(§3.5) |
| `common.event.ChatDelivery` | `deliver(String roomId, tools.jackson.databind.JsonNode element)` · `default void flushRoom(String roomId)`(기본 무동작) | `PassThroughChatDelivery`(`@ConditionalOnMissingBean`) — `[원소]`를 봉투 없이 `/topic/rooms/{id}/chat`, `flushRoom`은 기본 그대로 |

- `SessionControlImpl`이 room-core의 무동작 `SessionControl` 클래스를 대신한다(그 클래스는 지운다).
- `ChatDelivery.flushRoom`은 종료 명령 집행 때, 그 방 `room.ended`를 보내기 직전에 불린다. 구현은 돌아온 뒤 그 방 원소를 더 내보내지 않아야 한다(내보내는 중이던 것도 돌아오기 전에 끝낸다) — 그러지 않으면 종료 알림 뒤, 구독을 거두기 전에 그 방 채팅이 나간다. 받는 대로 보내는 구현은 할 일이 없고, 모아 보내는 구현(C의 100ms 묶음)은 반드시 구현한다. 예외는 `chat.delivery.failed`로 세고 종료는 그대로 집행한다(계약 5-1).
- 훅은 연결 잠금을 잡은 스레드에서 불린다. `onRoomSubscribed`는 Redis 오류를 스프링 데이터 접근 예외 그대로 던지고(§3.5 실패 표대로 재시도 또는 `internal-error`), 종료 중이면 `SessionLifecycleStoppedException`을 던진다. 나머지 둘은 던지지 않는 것이 계약이고, 던지면 §2 끊김 규칙대로 삼킨다 — `SessionLifecycleStoppedException`은 지표·로그 없이 삼킨다.
- `instanceId` = `cw-` + 무작위 UUID의 하이픈 뺀 앞 12자(소문자 16진), 기동마다 새로. connectionId = 스프링 세션 id(무작위 UUID 36자 — 서버 여러 대에서 유일).

### 3.2 `WebSocketConfig`

- `/ws`, SockJS 없음, Origin 허용 목록(`stub`은 `setAllowedOriginPatterns("*")`). Origin 헤더 없는 비브라우저 클라이언트는 통과한다 — 인증은 CONNECT
- `enableSimpleBroker("/topic", "/queue")`·하트비트 10000,10000 + 전용 스케줄러, 접두 `/app`·`/user`
- `setPreserveReceiveOrder(true)`(엔드포인트)·`setPreservePublishOrder(true)`(브로커). `brokerChannel` 실행기는 등록하지 않는다 — 동기라서 종료 방송이 아웃바운드에 들어간 뒤 구독을 지운다
- 전송: 메시지 크기 8192·송신 한도(§3.9). 스프링 STOMP 처리기가 세션 수립 때 컨테이너 텍스트 버퍼를 STOMP 한도보다 크게(16,640자) 올리므로, 세션 핸들 데코레이터가 수립 직후 텍스트 버퍼를 8,192자로 되돌린다 — 그래야 8,192자를 넘는 텍스트 메시지가 컨테이너에서 1009로 닫힌다(케이스 9). 스프링 첫 메시지 대기(`timeToFirstMessage`)는 기본 60초 그대로 두고 CONNECT 대기 10초는 자체 검사(§3.9 `connect-timeout`)가 맡는다 — 스프링 검사는 닫을 때 연결 단위 INFO 로그를 남겨 SD-8과 어긋나고, 새 연결이 올 때만 돈다. 세션 핸들 데코레이터(`addDecoratorFactory`)가 수립 때 원 세션을 connectionId로 등록(수립 시각·상태 `CONNECT 전`)하고 열린 소켓 수를 센다 — 상한·게이지·서버발 닫기가 쓴다
- CONNECT 거부 ERROR는 인증 인터셉터가 직접 만든다 — §3.7 ERROR 프레임을 그 세션 앞으로 `clientOutboundChannel`에 보내고 CONNECT는 버린다(`null` 반환). 스프링은 ERROR를 보낸 뒤 1002로 닫는다. 오류 처리기(`setErrorHandler`)에 맡기지 않는 이유: `setPreserveReceiveOrder(true)`가 쓰는 순서 보존 채널 데코레이터가 인터셉터 예외를 잡아 로그만 남기고 버려서 처리기까지 오지 않는다(Spring 7.0.x)
- 인터셉터: `ObjectProvider<ChannelInterceptor>.orderedStream()` 순서로 등록(A 셋 0·50·100). 기동 검사는 실제 등록 순서로 판정한다 — 정렬된 목록에서 `common.realtime` 밖 인터셉터가 ACCESS(100)보다 앞이나 같은 자리에 있으면 기동 실패. 클래스 애노테이션만 읽으면 `@Bean` 메서드의 `@Order`나 프록시로 감싼 인터셉터가 검사를 빠져나간다
- permessage-deflate는 Tomcat 기본 설치 확장이라 코드 없음

### 3.3 CONNECT 판정 (`ConnectAuthInterceptor`, CONNECT만)

1. `Authorization` 네이티브 헤더가 `Bearer `로 시작하면 `AccessTokenVerifier.verify` — 비었거나 접두가 없으면 `unauthenticated`
2. `heart-beat`의 클라이언트 송신 값이 1~10000 밖이면 `heartbeat-required`
3. `x-client`가 64자 이하·인쇄 가능한 ASCII(0x20~0x7E)면 세션 속성 `xClient`, 아니면 넣지 않는다
4. Principal 설정, 로컬 표 등록(연결 시각 = 주입 `Clock`)
5. 사용자 단위 잠금 안에서 그 사용자 연결이 [비공개] 초과면 가장 이른 연결을 `SessionCloser`로 1008 — 동시 CONNECT여도 대상이 겹치지 않는다

핸드셰이크 인터셉터가 `clientIp`(`X-Forwarded-For`를 오른쪽부터 읽은 첫 공인 IP 리터럴 — 사설·특수 대역 건너뜀, core `IpKeyResolver` 규칙, 없으면 원격 주소)와 `userAgent`(256자로 자름)를 넣는다. 읽기는 `ConnectionInfo.from(message)`·`from(attrs)`(없으면 null).

### 3.4 목적지 규칙 (`RoomAccessInterceptor`)

| 명령 | 허용 | 그 밖 |
|---|---|---|
| SUBSCRIBE | `^/topic/rooms/(r_[0-9a-f]{32})/(room\|sync\|chat)$` · 정확히 `/user/queue/errors`·`/user/queue/room` | `invalid-destination`(방 ID 모양 틀림 포함) |
| SEND | `^/app/rooms/(r_[0-9a-f]{32})/(room\|sync\|chat)$` | `invalid-destination` — `/topic`·`/queue`·`/user`로의 SEND는 단순 브로커가 그대로 뿌리므로 반드시 막는다 |
| ACK·NACK·BEGIN·COMMIT·ABORT | 없음 | 버리고 `invalid-destination` |
| UNSUBSCRIBE·DISCONNECT·CONNECT | 통과 | — |

`/app/rooms/{id}/room`은 핸들러가 없어 구독 중이면 통과하고 아무 일도 없다. SUBSCRIBE·SEND·UNSUBSCRIBE 경로의 인터셉터는 예외를 밖으로 내지 않는다(내면 스프링이 연결을 닫는다).

### 3.5 방 SUBSCRIBE 처리

`preSend`에서 연결 단위 재진입 잠금을 잡고:
1. 이 연결에 그 방 짝이 있으면 구독 id만 더하고 통과(Redis 없음)
2. 짝이 [비공개]개면 `connection-room-limit-reached`
3. `requireMember`
4. 로컬 표 등록(구독 id → 방·목적지)
5. `RoomBinding.acquire` — `UNCONFIRMED`도 계속(지표만)
6. 훅 `onRoomSubscribed`
7. `requireMember` 재확인
8. 통과. 등록 뒤 확인 — `afterMessageHandled`에서 핸들러가 `SimpleBrokerMessageHandler`일 때 로컬 표에 그 구독 id가 같은 목적지로 있으면 등록 확인으로 표시하고 `receipt`가 있을 때 RECEIPT(세션 id·receipt-id로 `clientOutboundChannel`), 없거나 목적지가 다르면 단순 브로커 구독 표에서 그 id를 지운다

`/user/queue/*` SUBSCRIBE는 1~7 없이 통과하고, RECEIPT는 핸들러가 `UserDestinationMessageHandler`일 때 보낸다.

| 실패 | 처리 |
|---|---|
| 3·7의 `RoomAccessException` | 판정 — §2 통지, 재시도 없음 |
| 3·6·7의 순간 장애 — `TransientDataAccessException`(`QueryTimeoutException` 포함)·`RecoverableDataAccessException`·`DataAccessResourceFailureException`(Redis 연결 실패 `RedisConnectionFailureException`·DB 연결 풀 대기 초과 `CannotGetJdbcConnectionException`의 부모 — 스프링 분류로는 비일시 계열이라 따로 적는다)·`CannotCreateTransactionException`(트랜잭션 시작 때 DB 연결을 못 얻음)과 그 하위 | 되돌리고(짝이 생겼으면 짝 제거 → 해제 훅 → `release`) 버린 뒤 재시도 대기 |
| 6의 `SessionLifecycleStoppedException` | 되돌리고 알림 없이 버림, 재시도 없음 — 곧 나눠 닫기가 1012로 닫는다 |
| 그 밖 예외(Lua 오류 `RedisSystemException`·SQL 오류·코드 오류 포함) | 되돌리고 그 세션 `/user/queue/errors`에 `internal-error`, 재시도 없음, 연결 유지, `subscribe{result=error}`·ERROR(roomId와 예외) |

재시도 대기는 (세션, 구독 id)당 하나이고, 같은 구독 id의 UNSUBSCRIBE·새 SUBSCRIBE·세션 종료가 취소한다. 간격은 0.5·1·2·4·8초, 이후 10초이고 각 간격에 ±20% 무작위를 섞으며, 성공하거나 재시도하지 않는 결과(실패 표)가 나오거나 취소될 때까지 계속한다. 대기는 연결당 [비공개](방 [비공개] × 목적지 3), 서버 전체 1,000까지이고 넘는 새 프레임은 대기 없이 버린다.

때가 되면 타이머 스레드는 다시 넣기(`clientInboundChannel.send`)를 전용 재투입 실행기(2스레드·대기열 100)에 맡긴다 — `preSend`는 `send`를 부른 스레드에서 돌아 Redis를 기다리므로, 인바운드 공용 실행기에 맡기면 Redis 장애 때 모든 방의 SEND·UNSUBSCRIBE 처리가 밀린다. 맡기기 직전에, 이 서버의 구독 처리에서 난 가장 최근 순간 장애가 이 대기의 마지막 실패보다 뒤이고 1초 안이면(다른 시도가 방금 실패했으면) 그 시도를 건너뛰고 다음 간격으로 예약한다. 실행기 대기열이 차 있어도 같다.

다시 넣는 메시지는 원 메시지에 서버 전용 헤더 `yrisRetryToken`(네이티브 헤더가 아니라 클라이언트가 싣지 못한다)을 붙인 것이다. 순서 보존 장치(스프링 `OrderedMessageChannelDecorator`)가 붙인 콜백 헤더 `simpNextMessageTask`는 남아 있어도 무해하다 — 그 장치는 원 메시지를 참조로 비교해 대기열에서 빼고, 첫 시도에서 `preSend`가 null을 돌려도 그 메시지를 빼고 다음으로 넘어가 세션 대기열이 막히지 않는다. `RATE_LIMIT`은 이 헤더가 있는 프레임을 세지 않는다.

다시 넣은 SUBSCRIBE는 세션 순서 보존 밖에서 돈다(세션별 순서 장치가 스프링 내부에 있어 원 채널로만 넣을 수 있다). 그래서 같은 세션의 UNSUBSCRIBE·같은 id 재SUBSCRIBE와 겹치지 않게 연결 잠금으로 묶는다.
- `ACCESS`는 연결 잠금을 잡은 뒤 토큰을 대기 표와 대조해, 같으면 대기를 지우고 1단계부터 돌고 다르거나 없으면(취소됨) 통지 없이 버린다. 토큰 확인부터 7단계까지 한 임계 구역이다
- 단순 브로커 처리도 잠금 안에서 한다. 핸들러가 `SimpleBrokerMessageHandler`일 때 `beforeHandle`에서 잠금을 잡고, 로컬 표에 그 구독 id가 같은 목적지로 없으면 잠금을 풀고 null을 돌려 등록하지 않는다. 있으면 등록과 등록 뒤 확인을 마치고 `afterMessageHandled`에서 푼다. 수신 순서 보존(`setPreserveReceiveOrder`)의 다음 프레임 콜백은 이 인터셉터가 직접 실행한다 — 스프링은 그 콜백을 실행기 인터셉터 맨 뒤에 두고, `beforeHandle`이 null이면 뒤 인터셉터의 `afterMessageHandled`를 부르지 않아 그 세션의 수신 줄이 영원히 멈춘다(Spring 7.0.x). 정상 경로에서도 콜백이 이 인터셉터의 `afterMessageHandled`보다 먼저 돌면 다음 프레임이 잠금 안·RECEIPT 판단 전에 끼어든다. 그래서 `beforeHandle`에서 콜백 헤더를 떼어 보관하고, `afterMessageHandled` 끝(등록 확인·RECEIPT 판단·잠금 해제 뒤)과 null 경로에서 실행한다. 단순 브로커 구독 표는 id 하나에 먼저 넣은 목적지만 두므로(`putIfAbsent`) 등록 뒤 대조만으로는 같은 id를 새 목적지로 다시 쓴 경우를 되돌릴 수 없다

(연결, 방) 정리 권한: 로컬 표에서 짝을 원자적으로 뺀 쪽만 해제 훅·`release`를 부른다 — 되돌리기·UNSUBSCRIBE·거두기·끊김이 겹쳐도 한 번이다. 1~7, UNSUBSCRIBE(구독 id 제거·대기 취소·마지막 목적지면 해제 훅·`release`), 거두기, 끊김은 같은 연결 잠금을 잡는다. 거두기(`RoomDetacher`)는 순서가 고정이다 — 로컬 표에서 짝을 빼며 그 방 구독 id들을 얻고 → 단순 브로커에서 그 id들을 해지하고 → 알림·해제 훅·`release`. 브로커를 먼저 지우면 등록과 겹칠 때 브로커 구독만 남고, 로컬 표만 보는 감사가 찾지 못한다(ARCH §6 D-17).

잠금 안 대기는 호출마다 끊긴다 — Redis 명령 500ms, 방 상태 복구의 RDS 조회는 연결 대기 3초·쿼리 2초(room-core §3.6), 바인딩은 방 단위 잠금 대기를 넣어 1초. 평소는 수 ms이고, 두 `requireMember`가 모두 복구를 타는 최악은 수 초다. 그동안 묶이는 것은 그 연결의 잠금과 부른 스레드 하나다(첫 시도는 수신 스레드나 인바운드 실행기 스레드, 재시도는 재투입 실행기).

### 3.6 수신 속도 (`FrameRateInterceptor`)

- CONNECT·DISCONNECT(합성 포함)·재시도 헤더 프레임을 뺀 모든 수신 프레임을 센다(뺀 것은 버리지도 않는다). 하트비트도 센다 — 협상된 클라이언트 송신 간격은 서버 수신 설정(10초)보다 짧아질 수 없어 정상 클라이언트는 10초에 하나뿐인데, 세지 않으면 인증된 클라이언트가 하트비트를 쉼 없이 보내 공용 수신 실행기에 쌓고 같은 서버의 다른 연결까지 늦춘다. 하트비트가 넘치면 통지 없이 버리고, 지속·극단 넘침은 다른 프레임과 같이 1008로 닫는다. 수신 실행기에 넣기 전(보내는 쪽 스레드의 preSend)에 판정해 쌓이지 않게 한다
- 연결마다 토큰 버킷(초당 [비공개] 보충·용량 [비공개]). 버킷 상태는 소켓 수명에 묶는다 — 소켓 표의 종료 정리에서 지우고, 소켓 표에 없는 세션의 프레임은 상태를 새로 만들지 않고 버린다(합성 DISCONNECT 뒤 순서 줄에 남은 프레임이 지운 상태를 되살리지 않게). 비면 버리고 `frame-rate-exceeded`를 연결당 초당 1회까지 통지(버린 프레임의 `x-request-id`·destination)
- 넘침 구간(첫 버림부터 1초 넘게 버림이 없을 때까지)이 [비공개]초를 넘거나, 1초 고정 창의 도착(버림 포함)이 [비공개]을 넘으면 1008. 시각은 `preSend` 시각(단조 시계)

### 3.7 알림 모양

- CONNECT 거부: ERROR, `message` = 슬러그, `content-type: application/json`, 본문 ProblemDetail(`destination`·`requestId` null, `status` = `unauthenticated` 401·`heartbeat-required` 400, 한국어 고정 문구)
- 프레임 거부: `StompErrors.sendToSession` → `/user/queue/errors`(`destination`, SEND면 `requestId`). 감사 비참여의 `destination` = `/topic/rooms/{id}/room`. 구독 처리의 그 밖 오류는 `internal-error`(500, 계약 3-4)
- 한 세션 알림: `convertAndSendToUser(세션 id, "/queue/room", 봉투, simpSessionId 헤더)` — `you-were-kicked`·`room.ended`(감사·재확인은 reason null, 종료 집행의 등록 확인 전 구독은 받은 봉투 그대로)
- 봉투: `eventId` = `e_` + UUID v7 하이픈 뺀 32자(room-core와 같은 발급), `at` = 주입 `Clock`, 없는 값은 null
- 서버발 닫기: `SessionCloser`가 「닫는 중」 표시 뒤 전용 실행기에서 원 세션 `close(CloseStatus(코드, 사유))` — 1008 사유 = 슬러그, 1012 나눠 닫기, 4500 CONNECT 시간 초과·송신 한도(밀린 바이트가 `send-buffer-limit`를 넘거나 진행 중 쓰기가 `send-time-limit`를 넘김), 1011 그 밖의 쓰기 실패

### 3.8 감사 (`LocalSessionAudit`)

전용 단일 스레드의 고정 지연 주기라 겹쳐 돌지 않는다. `runNow()`(bridge가 재연결 뒤 부른다)는 같은 스레드에 한 번 더 예약하고, 이미 예약돼 있으면 합친다. 방마다 `RoomAudit.check(roomId, 그 방 로컬 사용자들)`(room-core §3.4)를 한 번 부른다.
- `LIVE` — `kicked`의 짝은 `you-were-kicked`, `nonMembers`의 짝은 `not-a-member`로 거둔다
- `ENDED` — 그 방 짝 전부 `room.ended`(reason null)로 거둔다
- `ABSENT` — `RoomAccess.find`(복구 포함)가 비거나 `ENDED`면 위와 같고, `LIVE`면 `check`를 한 번 더
- `DataAccessException` — 그 방만 건너뛴다(`audit.failed`, WARN roomId)

### 3.9 설정 (`yris.realtime.*`)

| 키 | 기본값 |
|---|---|
| `allowed-origins` | `http://localhost:5173`. 운영 = 확장 origin 2개(계약 1-5 확인 요청 B-04 뒤), 웹 origin 없음. room-core CORS 키와 별개 |
| `max-connections` | 2000(`server.tomcat.max-connections`는 2200) |
| `inbound-threads` · `outbound-threads` · `send-time-limit` · `send-buffer-limit` | 16 · 8 · 10초 · 256KB |
| `rest-max-concurrent` | 150(`server.tomcat.threads.max` 200을 명시해 둔다 — 나머지 50은 WebSocket 수신·송신 완료 알림 몫) |
| `connect-timeout` · `connect-timeout-check` | 10초 · 5초(자체 검사 — §3.2) |
| `heartbeat` · `max-rooms-per-connection` · `max-connections-per-user` | 10000(테스트만 줄인다) · [비공개] · [비공개] |
| `rate.*` | 초당 [비공개] · 용량 [비공개] · 넘침 [비공개]초 · 극단 [비공개] |
| `subscribe-retry.*` 간격 | 0.5·1·2·4·8초 · 상한 10초 · 흔들림 0.2 |
| `subscribe-retry.*` 대기·실행기 | 연결당 대기 15 · 서버 대기 1,000 · 재투입 실행기 2스레드·대기열 100 · 최근 실패 뒤 미룸 1초 |
| `audit.period` · `drain.duration` · `drain.interval` | 10초 · 10초 · 100ms |
| `metrics.cloudwatch.enabled` · `.namespace` | false · 없음(prod만 켜고 네임스페이스는 배포 작업의 `PutMetricData` 조건 값) |

연결 상한·`max-connections`·채널 스레드·송신 한도는 초기값이고 값 확정은 🔴 SD-11(부하 실험 FDH-237 뒤)이다 — 설정만 바꾼다.

### 3.10 실행기·종료·관측

- 실행기
  - 하트비트 스케줄러 1
  - `realtime-timer` 1 — CONNECT 시간 초과 검사·재시도 예약·나눠 닫기 묶음. 기다리는 일은 다른 실행기에 넘긴다
  - `realtime-subscribe-retry` 2 — SUBSCRIBE 재투입(§3.5)
  - `realtime-audit` 1
  - `SessionCloser` 4 — 막힌 소켓 close가 최대 20초 걸려 처리 스레드와 떼어 둔다
- `ConnectionDrainer`: `SmartLifecycle` 단계 2147482111(웹 graceful 2147482623과 웹 서버 정지 2147481599 사이). 그때 열린 연결을 섞어 `drain.interval`마다 균등 묶음으로 1012를 보내고, 마지막 묶음의 닫기가 끝나면(상한 `drain.duration` + 2초) 콜백한다. 브리지·presence 정지는 이보다 작고 2147481599보다 큰 단계다. 남은 연결은 단계 0에서 스프링이 1001로 닫는다. 종료 전체의 최악 합은 약 73초(웹 마무리 25 + 나눠 닫기 12 + 브리지 2 + 접속 정리 5 + 기록 비우기 28 — room-core §3.6)로 `stopTimeout` 90초(SD-10) 안이다
- `ConnectionLimitFilter`: `/ws` GET에만 거는 `OncePerRequestFilter`. 판정과 수립 사이 경합으로 동시 요청 수만큼 넘칠 수 있다(수용)
- `RestConcurrencyLimitFilter`: 모든 HTTP 요청에 거는 필터로, CORS 필터 바로 뒤·연결 상한 필터와 인증 필터 앞에 둔다 — CORS보다 앞이면 교차 출처 웹이 503을 CORS 헤더 없이 받아 읽지 못하고, 사전 요청(OPTIONS)은 CORS 필터가 답하고 끝나 세지 않는다. `/ws`·`/actuator/**`는 정규화한 서블릿 경로로 판정해 그냥 통과시킨다. 세마포어 `tryAcquire`(기다리지 않음)에 실패하면 503 `server-busy` ProblemDetail과 `Cache-Control: no-store`를 쓰고 끝내며, 얻으면 요청이 끝날 때 `finally`에서 돌려준다. Tomcat은 응답 뒤 읽지 않은 요청 본문을 끝까지 읽어 버려(503으로 닫을 때도), 본문을 덜 보낸 요청이 허가를 돌려준 뒤에도 읽기 제한 시간까지 스레드를 붙잡는다 — 본문을 읽지 않고 끝나는 요청(인증 없는 401·GET·404·`/ws`·`/actuator/**`의 다른 메서드)으로 상한을 비켜 갈 수 있다. 그래서 컨텍스트 밸브가 거절 여부·계수 여부와 무관하게, 응답 뒤 요청 본문이 다 읽히지 않았고 남은 본문이 아직 도착하지 않은 교환이면 남은 본문 읽기를 끄고 연결을 닫는다(`DISABLE_SWALLOW_INPUT`, 거절 응답에 오류 페이지 덧붙임은 막는다). 남은 본문은 최대 200ms까지 도착을 기다려(비차단 확인을 짧은 간격으로 되풀이) 다 오면 읽고 연결을 이어 쓰고, 그때까지 다 오지 않으면 닫는다 — 본문을 읽기 전에 401을 낸 정상 요청(머리와 본문이 몇 ms 차이로 따로 도착할 수 있다)을 곧바로 닫으면 뒤늦게 온 본문 때문에 FIN 대신 RST가 나가, 클라이언트가 401을 받기 전에 응답을 버리고 토큰 갱신 흐름을 못 탈 수 있고, 응답이 이미 커밋돼 `Connection: close`도 실을 수 없어 ALB가 같은 연결로 다음 요청을 보내는 경합이 남는다. 200ms 상한이라 본문을 덜 보낸 요청이 스레드를 붙잡는 시간은 요청당 200ms를 넘지 않는다. 다만 상한에 걸려 503 `server-busy`로 거절한 요청과, 세지 않는 경로(`/ws`·`/actuator/**`)의 GET 아닌 요청은 기다리지 않고 곧바로 닫는다 — 포화된 바로 그때 실시간 몫의 스레드를 기다림에 내주지 않으려는 것이고, 503은 Tomcat이 커밋할 때 `Connection: close`를 스스로 싣는다. 길이를 모르는 chunked 본문과, 한 번에 읽을 수 있는 양(읽기 버퍼 약 8KB)을 넘는 남은 본문은 기다리지 않고 닫는다(지금 API 본문은 1KB 아래). 지표 `yris.web.busy.rejected`(카운터)·`yris.web.in-flight`(게이지), 로그는 거절이 있던 1분마다 WARN `web.busy` 한 줄(거절 수)
- 지표(`yris.realtime.` 접두, 사용자·방 ID 태그 금지):
  - 게이지: `connections`(열린 소켓 수), `subscribe.retry.pending`
  - 연결: `connect{result}`, `closed{reason}`, `upgrade.rejected`. `closed{reason}` 값 — 서버가 닫으면 그 사유(`connect-timeout`·`too-many-connections`·`frame-rate-exceeded`·`drain`·`send-limit`), 클라이언트가 1000·1001로 닫으면 `client`, 나머지(하트비트 끊김·ERROR 뒤 1002·1006·1009)는 `other`. `send-limit`은 송신 한도 둘로 닫은 경우에만 쓴다 — 진행 중 쓰기 뒤에 밀린, 아직 쓰기를 시작하지 않은 바이트가 `send-buffer-limit`(256KB)를 넘었을 때(진행 중 메시지는 세지 않는다), 진행 중 쓰기가 `send-time-limit`(10초) 안에 끝나지 않았을 때(실시간 타이머의 검사, 또는 같은 한도의 컨테이너 비동기 송신이 `SocketTimeoutException`으로 끝남 — 읽지 않는 클라이언트). 그 밖의 쓰기 실패와 닫힌 세션의 거부는 1011로 닫고 닫는 중 사유 없이 닫힘 코드대로 센다(`other`, 클라이언트가 먼저 1000·1001로 닫았으면 `client`)
  - 재접속률(PRD 계측 항목, 목표치 없음)은 새 코드 없이 이 지표로 계산한다 — 같은 구간의 `connect{result=ok}` 수 ÷ `client`가 아닌 `closed` 수. 새 사용자의 첫 연결도 섞이는 근사다
  - 프레임·구독: `frames.dropped{reason=preconnect|parse|rate|destination|room-limit|not-a-member|closing}`, `subscribe{result=ok|rejected|retry|retry-overflow|error}`, `binding.unconfirmed`
  - 정리: `audit.detached{reason}`, `audit.failed`, `hook.failed{hook}`, `chat.delivery.failed`. 채팅 전달 실패는 bridge의 원격 전달 실패도 같은 이름 `yris.realtime.chat.delivery.failed` 하나로 센다
- CloudWatch: `metrics.cloudwatch.enabled`일 때만 `CloudWatchMeterRegistry` 빈(`micrometer-registry-cloudwatch2` — Boot 4.1에 자동 설정 없음)을 만들고, `connections`만 통과시키는 필터를 그 레지스트리 `config()`에 건다(빈 `MeterFilter`는 모든 레지스트리에 걸린다). 차원 `service` 하나, 1분 간격. 그 밖 지표는 운영 반출 경로가 없다(ARCH §7)
- 로그: 연결 단위 사건(수립·종료·보호 종료·CONNECT 시간 초과)과 거부 통지는 로그 없음(SD-8). 감사 실패·훅 예외는 WARN(roomId만). 제어 명령 집행기(`ControlCommandHandler`)는 로그 없이 예외를 부른 쪽에 던진다 — 브리지 경로는 브리지가 ERROR `bridge.control.handle-failed`(`roomId`·`kind`·`cause`)로 남기고(FDH-267 §3.6), 로컬 경로(`LocalControlPublisher`)는 발행 예외로 호출자에게 간다. 구독 처리의 그 밖 오류(`internal-error`)는 ERROR(roomId와 예외), `ChatDelivery` 예외는 1분 1회 WARN 요약
- 마스킹(SD-13): room-core §3.8의 JSON 사용자 지정 클래스에 단계로 더한다(설정 키 하나에 클래스 하나). `message`·예외·키-값 멤버를 경로로 걸러 내고, 로거 이름이 A 소유 접두로 시작하면 가린 값을, 아니면 원값을 내는 추출기로 다시 더한다
  - A 소유 접두: `com.yris.cowatch.common`, `com.yris.cowatch.room`, `com.yris.cowatch.presence`, `org.springframework.messaging`, `org.springframework.web.socket`
  - IPv4 리터럴, IPv6 리터럴(16진 그룹 8개이거나 `::` 포함 — `12:00:03` 같은 시각은 제외) → `[ip]`
  - `Bearer ` 뒤 값, JWT 모양(`eyJ`로 시작해 점으로 나뉜 세 조각) → `[token]`
  - 키 `clientIp`·`userAgent`·`x-client`·`xClient`·`Authorization`·`joinCode`·`joinCodeHash`의 값 → `[masked]`
  - IP·UA·`x-client`는 스팬 태그로 싣지 않는다

### 3.11 대체 구현 (`stub`, 계약 9-1)

연결 판정은 운영과 같고 Origin 전부 허용만 다르다. 로컬 구현 셋(`LocalRoomEventBus`·`LocalControlPublisher`·`LocalRoomBinding`)은 이 PR에서 프로파일과 무관한 기본 빈이고, 빈마다 할 일을 주석으로 단다.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

통합은 `integrationTest`의 `@SpringBootTest(RANDOM_PORT)` + room-core Testcontainers + `WebSocketStompClient`(프로토콜 위반은 `StandardWebSocketClient` 원문 프레임), 시간 값은 설정으로 줄인다. 버킷·파서·IP 추출·재시도 간격은 가짜 시계 단위 테스트다. 서버 두 대 = 같은 컨테이너를 쓰는 컨텍스트 둘. U1~U4·R1~R3는 계약 8-1 고정 데이터, Ra~Re는 테스트가 만든 공개방(U1·U2 참여)이다.

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | CONNECT 성공·식별 | U1 대체 토큰, `heart-beat:10000,10000`, `x-client:test-client/0.1` | CONNECTED `user-name`=U1·`heart-beat:10000,10000`. 테스트 `@MessageMapping` 핸들러의 `Principal.getName()`=U1, `ConnectionInfo.from(attrs).xClient()`=`test-client/0.1`, 로컬 표 1건, `connect{result=ok}` +1 | FR-1, US-1-1 |
| 2 | 토큰 위반 | 만료 / 다른 서명 / `sub`가 UUID 아님 / `jti` 있는 토큰 / `purpose` 토큰 / `Authorization` 없음 / `Bearer ` 없는 값 | 각각 ERROR `message:unauthenticated`·`content-type:application/json`·본문 `status` 401·`destination`·`requestId` null, 1002로 닫힘, 로컬 표 0건 | FR-1, US-1-2 |
| 3 | 재발급 뒤 재접속 | 2의 만료 거부 직후 새 토큰으로 CONNECT | CONNECTED | FR-1, US-1-2 |
| 4 | 하트비트 경계 | 클라이언트 송신 값 0 / 헤더 없음 / 10001 / 30000 / 1 / 10000 | 앞 넷은 ERROR `heartbeat-required`(본문 `status` 400) + 1002, 뒤 둘은 CONNECTED | FR-1, US-1-3, SC-1 |
| 5 | 토큰 만료 뒤 유지 | 수명 2초 토큰(고정 시계)으로 연결·R1 구독, 3초 뒤 SEND `/app/rooms/R1/chat` | 연결 유지, 테스트 핸들러 도달 | FR-1, US-1-4 |
| 6 | `x-client` 경계 | 64자 ASCII / 65자 / 한글 포함 / 제어 문자 포함 / 헤더 없음 | `xClient()` = 그 값 / null / null / null / null, 다섯 모두 CONNECTED | FR-1, NFR-5 |
| 7 | `clientIp`·`userAgent` | XFF `10.0.0.5, 203.0.113.7, 10.1.1.1` / XFF 없음 / XFF `fc00::1`만 / UA 256자·257자 | `clientIp()` = `203.0.113.7` / 원격 주소 / 원격 주소, UA 256자는 그대로·257자는 앞 256자 | NFR-5 |
| 8 | CONNECT 없는 소켓 | `connect-timeout` 1초·검사 500ms(스프링 첫 메시지 대기는 기본값), 업그레이드 뒤 아무것도 안 보냄(그 뒤 새 연결 없음) / CONNECT 전에 SEND / CONNECT 전에 `SEND` 프레임 1,000개를 이어 붙인 메시지 하나 / 해석할 수 없는 프레임(끝나지 않은 프레임의 `content-length`가 숫자가 아니거나 int 범위를 넘는 경우 포함 — `content-length:x`·`content-length:99999999999`) | 대기 1초가 지난 뒤(검사 500ms 고정 지연이라 1.0~1.5초에 퍼짐) 4500으로 닫힘 — 시험 판정은 0.9초 전에는 닫지 않고 3초 안에 닫힘·`closed{reason=connect-timeout}` +1·로그 0줄 / ERROR + 1002·로그 0줄 / ERROR + 1002·로그 0줄·`frames.dropped{reason=preconnect}` 증가 / ERROR + 1002·로그 0줄·`reason=parse` | FR-1 |
| 9 | 프레임 크기 | SEND 전체 프레임 8,192바이트(한글 포함) / 8,193바이트 / 텍스트 9,000자 | 통과 / ERROR + 1002 / 1009 | FR-1 |
| 10 | Origin | 허용 목록 `chrome-extension://test-id`에 그 값 / `https://evil.example` / `https://yris.live` / Origin 없음 / `stub`에서 `https://evil.example` | 101 / 403 / 403 / 101 / 101 | FR-1 |
| 11 | 확장 실제 Origin(수동) | B가 준 개발 확장 ID로 사이드 패널에서 `wss` 연결 | 핸드셰이크 Origin 값을 기록하고 `allowed-origins`와 일치 확인(ARCH §7 실측 ②) | FR-1 |
| 12 | 압축 협상 | `Sec-WebSocket-Extensions: permessage-deflate` 요청 | 101 응답에 `permessage-deflate` | NFR-4 |
| 13 | 인터셉터 순서 | B 흉내 인터셉터 `@Order(200)` + A 셋 / 밖 패키지 인터셉터 `@Order(90)`(클래스) / 밖 패키지 인터셉터를 `@Bean` 메서드 `@Order(90)`으로 등록 | 프레임 하나의 호출 순서 AUTH → RATE_LIMIT → ACCESS → 200 / 기동 실패 / 기동 실패 | FR-1 |
| 14 | 상한을 넘는 방 | U1이 상한만큼 방 구독(목적지 셋씩), 다음 방 `room` SUBSCRIBE(`receipt:r-n`) | errors `connection-room-limit-reached`(409, `destination`), RECEIPT 없음, 연결·구독한 방 수신 유지. 한 방의 셋 UNSUBSCRIBE 뒤 같은 요청은 RECEIPT | FR-1, US-1-5 |
| 15 | 사용자 연결 상한 초과 | U1 연결을 상한까지(연결 시각 t1<…<tn) + 상한을 넘는 CONNECT / 상한을 넘는 둘 동시 | 넘는 연결 CONNECTED, t1 연결 1008 사유 `too-many-connections`(통지 프레임 없음) / t1·t2만 닫히고 남은 연결은 상한 수 | FR-1, US-1-5 |
| 16 | 수신 속도 — 버림 | 0.5초 안에 SEND [비공개]개(각 `x-request-id`), 사이사이 하트비트 | SEND·하트비트 합쳐 [비공개]개 이상, 용량 [비공개] + 실제 송신 구간 동안의 보충(초당 [비공개]) + 1 이하 통과(0.5초에 보내면 [비공개])·나머지 버림(하트비트도 버킷을 쓴다) — 시험은 송신이 1초 안에 끝나야 한다, `frame-rate-exceeded`(429) 통지는 1초에 최대 1회이고 첫 버린 프레임의 `requestId`, 끊김 감지 없음 | NFR-4 |
| 17 | 수신 속도 — 지속·극단 | ① 보충 속도를 넘는 SEND를 넘침 한도보다 오래 ② 1초에 극단 한도를 넘는 프레임 ③ 규칙 밖 목적지 SEND를 ①처럼 | ① 넘침 구간 [비공개]초 초과 시점에 1008 `frame-rate-exceeded`(시험 판정: 송신 시작 기준 [비공개]초, 송신 박자는 시작 기준 [비공개]ms 마감) ② 극단 한도를 넘는 도착에서 즉시 1008 ③ ①과 같음(ACCESS가 버리는 프레임도 셈) | NFR-4 |
| 18 | 수신 속도 경계 | 단위(가짜 시계): 보충 속도와 같은 속도로 SEND를 60초 | 버림 0·통지 0·연결 유지 | NFR-4 |
| 18a | 하트비트 넘침 | 인증 뒤 하트비트만 ① 1초에 극단 한도를 넘게 ② 보충 속도를 넘게 넘침 한도보다 오래 / 정상 간격(10초)으로 5분 | ① 극단 한도를 넘는 도착에서 1008 `frame-rate-exceeded` ② 넘침 구간 [비공개]초 초과 시점에 1008, 통지 없음 / 버림 0·연결 유지. 같은 서버 다른 연결의 SEND 지연이 늘지 않음 | NFR-4 |
| 19 | 합성 DISCONNECT | 버킷이 빈 연결의 소켓 닫힘 | 합성 DISCONNECT가 버려지지 않고 끊김 훅 1회 | FR-2 |
| 20 | 닫는 중 프레임 | 닫기 실행기를 지연시킨 채 17①의 1008 결정 직후 같은 연결로 SEND 10개 | 핸들러 도달 0·통지 0·`frames.dropped{reason=closing}` +10 | NFR-4 |
| 21 | 태스크 연결 상한 | `max-connections`=3, 열린 소켓 3(1개는 CONNECT 전), 넷째 업그레이드 | HTTP 503·본문 없음, 소켓 3 유지, `upgrade.rejected` +1. 하나 닫은 뒤 업그레이드는 101 | NFR-4, SD-11 |
| 22 | 연결 수 게이지 | 소켓 2개(1개는 CONNECT 전) → 하나 닫기 / `metrics.cloudwatch.enabled=true`(가짜 CloudWatch 클라이언트) | `yris.realtime.connections` 2 → 1 / CloudWatch 레지스트리에는 이 게이지만 있고 차원은 `service` 하나, 기본 레지스트리의 `connect`는 그대로 셈 | NFR-4, SD-11 |
| 23 | 목적지 셋은 한 쌍 | U1이 R1 `room`·`sync`·`chat` 순서로 SUBSCRIBE(각 receipt) | `requireMember` 2회(첫 목적지의 확인·재확인), `onRoomSubscribed` 1회, `acquire` 1회, RECEIPT 3회 | FR-2 |
| 24 | RECEIPT는 등록 뒤 | U2가 `receipt:r-1`로 R1 `chat` SUBSCRIBE, RECEIPT 수신 즉시 다른 스레드가 `/topic/rooms/R1/chat` 발행 | 100회 반복 유실 0, RECEIPT는 구독마다 1회 | FR-1 |
| 25 | 개인 큐 구독 | `/user/queue/errors`(`receipt:r-0`) / `/user/queue/room`(`receipt:r-00`) | 둘 다 RECEIPT, 이어진 거부 통지를 errors로 받음 | FR-1 |
| 26 | 첫 확인 실패 | U4(강퇴자)의 R1 / U1의 R2(비참여) / R3(종료) / 형식 맞는 없는 방 | errors `kicked` / `not-a-member` / `room-ended`(409) / `room-not-found`(404), 연결 유지, 훅 0회, `subscribe.retry.pending` 0 | FR-1 |
| 27 | 목적지 규칙 | SUBSCRIBE `/topic/rooms/R1/other`·`/queue/room-user{남의 세션 id}`·`/topic/foo`·`/user/queue/other`·`/topic/rooms/r_XYZ/room` / SEND `/topic/rooms/R1/chat`·`/queue/x` / ACK | 모두 `invalid-destination`, 단순 브로커 도달 0, 연결 유지, 남의 세션 큐 메시지 수신 0 | FR-1 |
| 28 | 재확인 실패 — 강퇴 | U2 R1 SUBSCRIBE, 첫 확인 통과 뒤 강퇴 set에 U2를 넣는 지연 주입 | 되돌림(로컬 표 0·`onRoomReleased` 1·`release` 1), errors `kicked`, RECEIPT 없음, 연결 유지 | FR-9 |
| 29 | 재확인 실패 — 종료 | SUBSCRIBE 처리 중 R1 `end(EMPTY_TIMEOUT)` | 그 세션 `/user/queue/room`에 `room.ended {reason:null}`, RECEIPT 없음, 연결 유지 | FR-8 |
| 29a | 등록 확인 전 종료 | U2가 R1 `room` SUBSCRIBE(`receipt:r-3`), 7단계 통과 직후·단순 브로커 등록 전에 `publishEnd(R1, 봉투 e_2·EMPTY_TIMEOUT)`(지연 주입) / U1이 R1 `room`을 구독(등록 확인)한 채 `chat` SUBSCRIBE, 그 단순 브로커 등록 전에 같은 주입 / U3가 R1 `room`을 구독하고 그 단순 브로커 등록 확인이 방송 뒤·거두기 전에 끝나게 지연 주입 | 그 세션 `/user/queue/room`에 `room.ended`(eventId e_2·reason `EMPTY_TIMEOUT`) 1회, RECEIPT 없음, 단순 브로커에 그 세션 R1 구독 0, 연결 유지 / 방 토픽으로 1회만 받고 개인 큐 0 / 그 세션 `/user/queue/room`에 1회(방 토픽으로는 못 받음) | FR-8 |
| 30 | 등록 전 거둬진 구독 | U2 R1 SUBSCRIBE가 `preSend` 통과, 단순 브로커 등록 직전 `revoke(R1, U2)`(지연 주입) | 등록 뒤 확인이 구독을 지움, 이후 R1 방송 수신 0, RECEIPT 없음, `you-were-kicked` 1회 | FR-9 |
| 30a | 거두기 순서 | 30과 같되 거두기가 로컬 표에서 짝을 뺀 직후·단순 브로커 해지 전에 지연 주입, 그 사이 단순 브로커 등록 | 등록 뒤 확인이 로컬 표에 없음을 보고 지움, 거두기의 해지는 무동작, 이후 R1 방송 수신 0, RECEIPT 없음, `you-were-kicked` 1회, 감사 한 주기 뒤에도 단순 브로커에 그 세션 R1 구독 0 | FR-9 |
| 31 | 바인딩 미확인 | 테스트 `RoomBinding`이 `UNCONFIRMED` 반환 | `onRoomSubscribed` 1회, RECEIPT, 연결 유지, `binding.unconfirmed` +1 | FR-2, SD-14 |
| 32 | UNSUBSCRIBE 해석 | R1 셋 구독 뒤 `room`·`sync` UNSUBSCRIBE / 이어서 `chat` / 모르는 구독 id | 훅 0 / `onRoomReleased` 1·`release` 1 / 무동작·통지 없음 | FR-2, US-2-2 |
| 33 | 예약 목적지 SEND | R1 구독 중 SEND `/app/rooms/R1/room` | 통지 0, 연결 유지 | FR-1 |
| 34 | Redis 일시 오류 — 재시도 | `RoomAccess` 감싸기가 처음 2회 `QueryTimeoutException`, U2(Ra 구독 중)가 R1 `room` SUBSCRIBE(`receipt:r-2`) | 첫 시도: 통지 0·RECEIPT 0·연결 유지·Ra 수신 유지. 0.4~0.6초 뒤 1차 재시도 실패, 2차 재시도에서 등록·RECEIPT `r-2`. 재시도 프레임은 버킷을 쓰지 않음 | FR-2, NFR-2 |
| 35 | 재시도 간격 | Redis 실패가 계속(가짜 시계·가짜 스케줄러) | 예약 간격 0.5·1·2·4·8·10·10초, 각 ±20% 안 | FR-2, NFR-2 |
| 36 | 접속 등록 실패 | 훅 `onRoomSubscribed`가 1회 `RedisConnectionFailureException` | 로컬 표 0·`onRoomReleased` 1·`release` 1로 되돌림 → 재시도에서 훅 성공·RECEIPT | FR-2 |
| 37 | 재확인 중 실패 | 재확인 `requireMember`만 1회 시간 초과 | 36과 같은 되돌림·재시도 | FR-2 |
| 38 | 대기 중 UNSUBSCRIBE | 34 대기 중 같은 구독 id UNSUBSCRIBE | 대기 취소, 이후 재시도 0, `subscribe.retry.pending` 0 | FR-2 |
| 38a | 재투입 중 UNSUBSCRIBE — 토큰 확인 직후 | 34의 재투입이 잠금 안 토큰 확인 직후(지연 주입) 같은 구독 id UNSUBSCRIBE | UNSUBSCRIBE는 재투입의 7단계 뒤에 돈다. `acquire`·`release` 각 1, `onRoomSubscribed`·`onRoomReleased` 각 1, 로컬 표 0, 단순 브로커에 그 세션 구독 0 | FR-2 |
| 38b | 재투입 중 UNSUBSCRIBE — 등록 직후 | 34의 재투입이 4단계(로컬 표 등록) 직후(지연 주입) 같은 구독 id UNSUBSCRIBE | 38a와 같음 | FR-2 |
| 39 | 대기 중 세션 종료 | 대기 중 소켓 닫힘 | 재시도 0, 훅 0 | FR-2 |
| 40 | 대기 중 SEND | 대기 중 SEND `/app/rooms/R1/chat` | `not-a-member` 통지 | FR-9 |
| 41 | 같은 구독 id 재SUBSCRIBE | 대기 중 같은 구독 id로 다시 SUBSCRIBE | 대기 1건(옛 토큰의 재투입은 무통지 버림), 성공 시 RECEIPT 1회 | FR-2 |
| 41a | 같은 id를 새 목적지로 | 34의 재투입이 7단계를 마친 직후·단순 브로커 처리 전(지연 주입) 같은 구독 id UNSUBSCRIBE → 같은 id로 `/topic/rooms/Ra/chat` SUBSCRIBE | 단순 브로커에 그 id는 Ra `chat` 하나, 이후 R1 방송 수신 0·Ra `chat` 수신, R1 `acquire`·`release` 각 1, RECEIPT는 Ra 구독에만 | FR-2 |
| 42 | 재시도가 판정으로 끝남 | 대기 중 U2 강퇴 → 다음 재시도 | errors `kicked`, 대기 종료 | FR-9 |
| 43 | 대기 상한 | Redis 실패 중 서로 다른 구독 id를 연결당 대기 상한보다 하나 더 | 대기는 상한까지, 상한을 넘는 것은 대기 없이 버림·`subscribe{result=retry-overflow}` +1 | NFR-4 |
| 43a | 서버 대기 상한 | 서버 대기 3 설정, Redis 실패 중 서로 다른 연결 넷이 각각 SUBSCRIBE | 대기 3, 넷째는 대기 없이 버림·`subscribe{result=retry-overflow}` +1 | NFR-4 |
| 43b | 재시도 격리 | 사용자당 연결 상한을 푼 설정, Redis를 멈추기 전 U2가 R1 구독. Redis 컨테이너를 멈추고 U1 연결 100개가 Ra~Re `room` SUBSCRIBE(대기 [비공개]건), 이어서 30초 동안 U2가 SEND `/app/rooms/R1/chat` 초당 10 | SEND의 테스트 핸들러 도달 지연 p99 200ms 이하·유실 0, 그 30초 동안 `RoomAccess`를 부른 스레드는 재투입 실행기뿐이고 한 번에 도는 재투입 2 이하, Redis 재개 뒤 대기가 모두 끝나 `subscribe.retry.pending` 0 | FR-2, NFR-4 |
| 44 | 그 밖 예외 | `acquire`가 `IllegalStateException` / `requireMember`가 `RedisSystemException`(Lua 오류) | 둘 다 되돌림, errors `internal-error`(500, `destination`), 재시도 0, `subscribe{result=error}` +1, ERROR(roomId와 예외), 연결 유지 | FR-2 |
| 44a | 종료 중 접속 추가 거부 | 훅 `onRoomSubscribed`가 `SessionLifecycleStoppedException` / 해제 훅이 같은 예외 | 되돌림, 통지 0, RECEIPT 0, 재시도 0, 연결 유지 / 로컬 정리 완료, `hook.failed` 0, 로그 0줄 | FR-2, NFR-2 |
| 45 | 구독 안 한 방 SEND | U1이 R1만 구독, SEND `/app/rooms/R3/chat` `x-request-id:c9f2` | errors `not-a-member`(`requestId` c9f2, `destination` `/app/rooms/R3/chat`), 핸들러 도달 0 | FR-9 |
| 46 | 조용한 끊김 | 하트비트 1000ms 설정, U2 R1 구독 뒤 클라이언트가 프레임·하트비트 중단 | 마지막 읽음 + 3초를 넘긴 뒤의 감시 회차(1초 고정 지연)에 ERROR `Session closed.` + 1002 — 시험 판정은 마지막으로 보낸 하트비트 기준 2.7~4.8초, `onDisconnected(연결, U2, {R1})` 1회 | FR-2, SC-1 |
| 47 | 정상 종료 | U2가 R1·Ra 구독 뒤 DISCONNECT 프레임 + 소켓 닫힘 / 소켓만 닫힘 | 두 경우 모두 `onDisconnected` 정확히 1회(방 둘), `release` 방마다 1회 | FR-2, US-2-2 |
| 48 | 끊김과 SUBSCRIBE 경합 | U2 R1 SUBSCRIBE가 바인딩 대기 중(지연 주입) 소켓 닫힘 | R1의 `onRoomSubscribed`와 끊김 훅이 짝이 맞거나 둘 다 0, `acquire`·`release` 횟수 같음, 단순 브로커에 그 세션 구독 0 | FR-2 |
| 49 | 해제 훅 예외 | `onRoomReleased`·`onDisconnected`가 예외 | 로컬 표·`release` 정리 완료, `hook.failed` +1, WARN(roomId만) | FR-2 |
| 50 | 동시 해제 | `revoke(R1, U2)`와 같은 연결의 R1 마지막 목적지 UNSUBSCRIBE를 동시에, 100회 반복 | 매번 `onRoomReleased` 1·`release` 1, `you-were-kicked`는 거두기가 먼저 뺐을 때만 1 | FR-2, FR-9 |
| 51 | 로컬 강퇴 회수 | 서버 한 대, U2 연결 A(R1·Ra)·B(R1), `SessionControl.revoke(R1, U2)` | A·B 모두 R1 구독 거둠, 세션마다 `/user/queue/room` `you-were-kicked` 1회, Ra 수신 유지, 연결 유지, 이후 A의 R1 SEND는 `not-a-member`, `revoke` 반환 전에 로컬 집행 끝 | FR-9, US-6-1, US-6-2, SC-3 |
| 52 | 회수 멱등 | 51 직후 `revoke(R1, U2)` 다시 | 예외 없음, 알림·훅 추가 0 | FR-9 |
| 53 | 회수 발행 실패 | 테스트 `ControlPublisher`가 예외 | 로컬 회수는 끝났고 예외가 호출자에게 전파 | FR-9 |
| 54 | 종료 로컬 집행 | U1·U2·U3 R1 구독(U1은 Ra도), `publishEnd(R1, 봉투 e_1·EMPTY_TIMEOUT)` | 세 세션이 `/topic/rooms/R1/room` `room.ended`(eventId e_1)를 받은 뒤 R1 구독 거둠, 이후 R1 방송 수신 0, U1 Ra 유지, 연결 3개 유지. 같은 명령 재집행 시 알림 0 | FR-8, US-5-5 |
| 55 | 원격 명령 집행 | `ControlCommandHandler.revoke(R1, 이 서버에 연결 없는 사용자)` / `end(R1, 다른 서버가 만든 봉투 e_7)` | 무동작 / 방송 eventId e_7 그대로 | FR-8, FR-9 |
| 56 | 두 서버 — 감사 수렴 | 두 컨텍스트(같은 PostgreSQL·Redis, 로컬 발행자, 감사 500ms), U2가 서버 B에서 R1 구독, 서버 A에서 강퇴(강퇴 set 쓰기 + `revoke`) | 서버 B의 U2가 한 주기 안에 `you-were-kicked`, R1 구독 거둠, 연결 유지 | FR-9, SC-3, NFR-1 |
| 57 | 감사 — 놓친 종료·강퇴·비참여 | 제어 발행을 버리는 테스트 발행자로 R1 `end`, Ra 강퇴 set에 U2, Rb 참여 set에서 U1 제거 | R1 구독자 개인 큐 `room.ended {reason:null}` 뒤 거둠, U2 Ra `you-were-kicked`, U1 Rb errors `not-a-member`(`destination` `/topic/rooms/Rb/room`), 연결 유지, `audit.detached` 태그별 1 | FR-8, FR-9, SC-3 |
| 58 | 감사 중 Redis 실패 | `RoomAudit.check(R1)`만 예외 | R1만 건너뜀(`audit.failed` +1), 다른 방 처리, 다음 주기에 R1 처리 | FR-8 |
| 59 | Redis 비운 뒤 감사 | `FLUSHALL` 뒤 감사 / 종료 25시간 지난 방 구독이 남은 경우 | `ABSENT` → `find` 복구 → `check` 다시 → 거둠 0 / `find`가 비어 `room.ended {reason:null}` 뒤 거둠 | FR-8 |
| 60 | 감사 겹침 없음 | 주기 100ms, 한 주기 300ms가 걸리게 지연 / `runNow()` 연속 두 번 | 동시 실행 0 / 추가 실행 1회 | FR-8 |
| 61 | 로컬 방 이벤트 | U1·U2 R1 구독, `publish(R1, "room", "room.viewer-count", {…})` / `publish(R1, "chat", "chat.message", 원소 {i,u,b})` | 봉투(`eventId` `e_`+32자·`at`·`roomId`) 수신 / 봉투 없는 `[원소]` 배열, 값 없는 필드는 키 없음 | FR-1, US-1-1 |
| 62 | `ChatDelivery` 교체·예외 | 테스트 `ChatDelivery` 빈 / 예외 던지는 구현, chat 발행 2회 | `PassThroughChatDelivery` 빈 없음·테스트 구현 2회 호출 / `chat.delivery.failed` +2, 발행자에게 예외 없음 | FR-1 |
| 63 | 도메인 밖 발행 | `publish(R1, "other", …)` | `IllegalArgumentException` | FR-1 |
| 64 | 나눠 닫기 | 연결 50개, `drain.duration` 1초, 브리지·presence 단계 자리에 테스트 수명 빈(각 1초·2초 걸림), 컨텍스트 종료 | 50개 모두 1012, 첫·마지막 닫힘 차 ≥ 0.8초, 끊김 훅 50회가 presence 단계 전에 끝남, 전체 종료 시간 ≤ 단계 상한의 합(운영 값으로 60초 — `stopTimeout` 90초 안) | NFR-2, SD-10 |
| 65 | 종료 단계 순서 | 진행 중 REST 요청 1개(2초) + 연결 5개, 64의 테스트 수명 빈, 컨텍스트 종료 | 단계 기록이 REST 응답 → 1012 닫기 → 브리지 단계 → presence 단계 → 웹 서버 정지 → 기록 드레인 순. graceful 종료가 WebSocket 연결을 25초 기다리지 않음 | NFR-2, SD-10 |
| 66 | 재시작 `instanceId` | 기동 → 기록 → 재기동 | 두 값이 다르고 모두 `^cw-[0-9a-f]{12}$` | NFR-2 |
| 67 | 두 서버 식별자 | 두 컨텍스트 동시 기동, 연결 100개씩 | connectionId 200개 모두 다르고 UUID 36자, 두 `instanceId` 다름 | NFR-2 |
| 68 | 마스킹 | A 로거(`com.yris.cowatch.common.realtime`)·스프링 메시징 로거·B 흉내 로거(`com.yris.cowatch.sync`)에 「clientIp=203.0.113.7 Authorization: Bearer eyJa.b.c」와 키-값 `clientIp`·`joinCode`, 스프링 메시징 로거에 세션 속성 덤프 「simpSessionAttributes={xClient=ext-1.2, clientIp=[ip], userAgent=Mozilla/5.0 X}」 | A·스프링 로거 JSON 한 줄의 `message`·키-값에 `[ip]`·`[token]`·`[masked]`, B 로거는 원문, `traceId` 필드는 그대로 | NFR-5, SD-13 |
| 69 | 마스킹 오탐 | A 로거에 「at 12:00:03 count 52」 / 「2001:db8::1」 | 원문 그대로 / `[ip]` | NFR-5, SD-13 |
| 70 | 연결 단위 로그 없음 | 정상 CONNECT·DISCONNECT 10회, 1008 두 사유 각 1회, CONNECT 거부 1회, CONNECT 없는 소켓(4500) 1회 | 이 일들의 로그 0줄, 지표만 | NFR-5, SD-8 |
| 71 | 수신 줄 멈춤 없음 | 단순 브로커 `beforeHandle`이 null로 막는 경우(29a처럼 등록 전 거둠)와 정상 등록 직후 같은 구독 id UNSUBSCRIBE, 각각 뒤이어 같은 세션의 SEND·SUBSCRIBE·DISCONNECT | 뒤 프레임이 모두 처리된다(SEND 전달·RECEIPT·끊김 훅), 정상 경로의 RECEIPT는 UNSUBSCRIBE보다 먼저 판단된다 | FR-2 |
| 72 | DISCONNECT receipt | CONNECT 뒤 `DISCONNECT`(`receipt:d-1`) / 이스케이프 대상이 든 receipt(`receipt:d:1`·`receipt:d\\1`) / `SUBSCRIBE`(`receipt:s`)와 `DISCONNECT`(`receipt:d`)를 한 메시지로·따로 연달아(각 60회) / 닫는 중 상태에서 RECEIPT가 나가지 못함(송신 지연 주입) — receipt 있음·없음 | RECEIPT d-1 뒤 1000으로 닫힘, 태스크 연결 수 게이지가 줄어듦 / 같음(RECEIPT의 receipt-id는 `d\c1`·`d\\1`) / RECEIPT s와 d 둘 다 받은 뒤 1000(누락 0) / 5초 뒤 타이머가 닫음 — receipt 있으면 1000·없으면 1011, 게이지가 줄어듦 | FR-2 |
| 73 | 구독 중복 | R1 `room`을 id s-1로 구독한 뒤 같은 목적지를 s-2로 / 개인 큐를 두 번째 id로 / 같은 id s-1로 R1 `room` 재구독 / 짝 유지 중 같은 id s-1로 R1 `chat` / 같은 id s-1로 다른 방 Ra `room` / 개인 큐 id q로 `/user/queue/room` 구독 뒤 같은 q로 `/user/queue/errors` / 앞의 거부 셋을 15번 되풀이한 뒤 UNSUBSCRIBE·연결 닫기 | 두 번째는 버리고 `invalid-destination`(연결 유지), 방송은 1회만 옴 / 같음 / 기존 구독으로 대체(중복 없음) / `invalid-destination`, R1 `chat` 방송은 이 연결에 0부 / 같음, R1 짝 유지 / 같음 / 단순 브로커 목적지 캐시에 이 세션 구독 0 | FR-1 |
| 73a | 구독 id 없는 프레임 | 인증 뒤 `UNSUBSCRIBE`(id 없음) 5개 / `SUBSCRIBE destination:/user/queue/room`(id 없음) 5개 | 통지 없음·연결 유지·로그 0줄, `frames.dropped{reason=destination}` +5씩 | FR-1 |
| 73b | 닫는 중에 온 프레임 | 수신 속도 초과 플러드(프레임 [비공개]개)로 1008이 되는 동안 이어 보낸 프레임 / 닫기 창 지연 주입(스프링 정리 시작 뒤·컨테이너가 닫기 전)에 보낸 프레임 — 각 20회 반복 | 로그 0줄(「No decoder」 ERROR 없음), 통지 없음 | FR-2 |
| 74 | 상태 정리 | 사용자 200명의 연결 1,000개를 열고 모두 닫음 / 합성 DISCONNECT 뒤 순서 줄에 남은 프레임 | 사용자 잠금·수신 속도 상태 0개 / 수신 속도 상태를 되살리지 않음 | NFR-4 |
| 75 | 요청 풀 포화 중 실시간 | 인증된 사용자 하나가 본문을 덜 보낸 REST 요청(`Content-Length` 100에 1바이트) 230개를 붙잡음. 그동안 U1 개인 큐로 알림 20개, 새 REST 요청·`/actuator/health`·새 WebSocket 연결 | 알림 20개 모두 100ms 안에 도착·U1 연결 유지(`closed{reason=send-limit}` +0) / 새 REST는 50ms 안에 503 `server-busy` / health 200 / 새 연결 CONNECTED, `yris.web.busy.rejected` 증가·`yris.web.in-flight` 150 | NFR-2, NFR-4 |
| 76 | 상한 풀림 | 75에서 붙잡은 요청이 모두 끝남 | 새 REST 200, `yris.web.in-flight` 0 | NFR-4 |
| 75a | 본문 덜 보낸 비계수·무본문 요청 | 75와 같은 비율에서 본문을 덜 보낸(`Content-Length` 100에 1바이트) 요청을 요청 스레드 수보다 많이 — ① 인증 없는 POST 입장 ② 공개 GET 로비(30ms 간격) ③ POST `/actuator/health` ④ POST `/ws` / 본문 없는 GET·다 읽은 POST·GET을 한 연결로 이어 보냄 / 인증 없는 정상 POST를 머리와 본문을 나눠 보냄 — 간격 1·5·50·150ms, 그리고 300ms | 각각 응답(①② 401·200, 한꺼번에 몰려 상한을 넘은 몫은 503 / ③④ 405) 뒤 연결이 닫히고 요청 스레드가 묶이지 않는다(바쁜 스레드가 상한 아래로 돌아옴). 그동안 U1 개인 큐 알림 20개가 100ms 안에 모두 오고, health 200, 새 REST 200 또는 503 / 셋 다 200이고 연결을 다시 쓴다(`Connection: close` 없음) / 150ms까지는 401을 받고 연결이 이어진다(RST 없음, 다음 요청 200), 300ms는 200ms 뒤 닫힌다. 본문을 덜 보낸 변형의 스레드는 200ms 남짓 뒤 풀린다 | NFR-2, NFR-4 |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 저장소 변경 없음(테이블·Redis 키 신설 없음, 트랜잭션 없음). 상태는 서버 메모리다.
  - 소켓 표(데코레이터): connectionId → 원 세션·수립 시각·상태
  - `LocalSessionRegistry`: connectionId → userId·연결 시각·연결 잠금·짝(방 → 구독 id → 목적지·등록 확인 여부), 방별 색인, 사용자별 목록(사용자 잠금 — 그 사용자의 마지막 연결이 빠질 때 함께 지운다)
  - 연결별 수신 속도 상태, 재시도 대기 표((세션, 구독 id) → 토큰·예약·마지막 실패 시각)와 서버의 마지막 순간 장애 시각
- 연결 상태: `CONNECT 전` → `연결됨` → `닫는 중` → 제거. 재기동하면 사라지고 Redis 쪽은 죽은 서버 정리(ARCH §6 D-5)가 치운다.
- 짝 상태: 없음 → 등록(§3.5 4단계) → 확정(7단계 통과) 또는 되돌림 → 없음. 구독 id마다 등록 확인 전 → 등록 확인(8단계).
- 잠금: 연결 잠금은 한 번에 하나만(감사·집행기는 연결마다 따로), 사용자 잠금은 CONNECT 5단계에서만. SEND 검사·presence 재확인의 읽기는 잠금 없음.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- 선행(대체 없음): room-core(FDH-222) 머지 — `AccessTokenVerifier`·`RoomAccess`·`RoomAudit`·`RoomEventBus`·`SessionControl`, Redis 명령 시간 제한 500ms·DB 연결 대기 3초·쿼리 2초, 기록 드레인 단계, Testcontainers 기반, JSON 로그 사용자 지정 클래스.

| 뒤에 오는 것 | 그 전 대체 | 교체 지점 |
|---|---|---|
| presence(FDH-223) | 무동작 훅 — 시청자 수·접속 없음 | 훅 빈 교체, `LocalSessionRegistry` 조회를 잠금 없이 사용, 종료 중 추가 거부는 `SessionLifecycleStoppedException` |
| bridge(FDH-267) | 로컬 구현 셋 — 서버 한 대 검증 | Rabbit 구현 빈과 로컬 구현 셋의 `stub` 이동, 제어 소비가 `ControlCommandHandler`를, 재연결 뒤 `runNow()`를 부른다 |
| room-close(FDH-226) | 테스트가 `publishEnd`를 직접 부른다 | `RoomEnded` 리스너 |
| 강퇴(FDH-228) | 테스트가 `revoke`를 직접 부른다 | REST 강퇴 → `revoke`(강퇴 SPEC §3.6) |
| C `ChatDelivery` | `PassThroughChatDelivery` | C의 `@Component` |

- 운영 전달(cowatch 서버 배포 작업): `stopTimeout` 90초(SD-10), `cloudwatch:PutMetricData`(네임스페이스 조건)와 prod `metrics.cloudwatch.*`, `DD_TRACE_CLIENT_IP_ENABLED=false`, ALB `/ws`, 연결 수 오토스케일(값 🔴 SD-11). 확장 ID 2개(B-04)가 오면 `allowed-origins` 운영 값과 케이스 11.
- CodeGen 전 계약 A 절 개정:
  - 1-1 connectionId 모양, 1-3 4500과 CONNECT 거부 본문
  - 1-4 통지 경로, 바인딩 1초, Redis 일시 장애 문장, `/app/rooms/{id}/room` 예약
  - 1-5·3-4 `x-client` 위치와 하트비트 범위, 3-4 `internal-error`, 4-4 종료 eventId 공유, 5-1 JsonNode = Jackson 3

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 의존성(`spring-boot-starter-websocket`·`micrometer-registry-cloudwatch2`), `WebSocketConfig`·데코레이터·`SessionCloser`·STOMP 유틸 5종(이름은 계약 1-4·1-5·2-2)  (→FR-1)
- [ ] 2. 핸드셰이크 인터셉터·`ConnectAuthInterceptor`(거부 ERROR 직접 발송)·CONNECT 시간 초과 검사  (→FR-1, NFR-5)
- [ ] ✅ 체크포인트: 케이스 1~13
- [ ] 3. `LocalSessionRegistry`·`instanceId`·훅 포트·`SessionLifecycleStoppedException`·`RoomBinding`과 로컬 구현  (→FR-2)
- [ ] 4. `FrameRateInterceptor`·`ConnectionLimitFilter`  (→FR-1, NFR-4)
- [ ] 5. `RoomAccessInterceptor`(재시도 대기·재투입 실행기 포함)·끊김 리스너  (→FR-1, FR-2)
- [ ] ✅ 체크포인트: 케이스 14~50
- [ ] 6. `RoomDetacher`·`ControlCommandHandler`·`LocalControlPublisher`·`SessionControlImpl`(room-core 무동작 클래스 삭제)·`LocalSessionAudit`  (→FR-8, FR-9)
- [ ] 7. `PassThroughChatDelivery`·`LocalRoomEventBus` 내장 브로커 전달  (→FR-1)
- [ ] ✅ 체크포인트: 케이스 51~63
- [ ] 8. `ConnectionDrainer`·게이지·CloudWatch 레지스트리·지표·마스킹 단계  (→NFR-2, NFR-4, NFR-5)
- [ ] ✅ 체크포인트: 케이스 1~74 전부(가지 번호 29a·30a·38a·38b·41a·43a·43b·44a 포함, 11은 B-04 전달 뒤 수동)
- [ ] 9. (yris-docs) §6의 계약 개정 항목이 계약 HTML에 들어갔는지 대조하고, 빠진 것은 계약 개정 PR에 더한다  (→FR-1)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 클라이언트 DISCONNECT 뒤 소켓 종료로 정리 계기가 두 번 온다 → 로컬 표 제거가 멱등이라 훅은 한 번.
- Redis가 몇 분 멈춘다 → 새 방 구독은 재시도 대기로 쌓이고(§3.5 상한·미룸), 해제 실패는 presence 재시도 목록이 받는다. 이미 구독한 방의 SEND는 로컬 표만 보므로 계속된다.
- presence 추가가 끝난 방이라 아무것도 쓰지 않는다 → 예외가 아니므로 7단계 재확인이 끝난 방으로 거른다.
- 막힌 소켓 닫기 → `SessionCloser` 스레드가 최대 20초 묶이고 넷이 모두 막히면 다음 닫기가 줄 선다. 나눠 닫기는 상한에서 콜백하고 남은 연결은 단계 0이 1001로 닫는다.
- graceful 종료가 업그레이드된 연결을 진행 중 요청으로 세는지는 원본으로 확인하지 못했다 → 케이스 65가 확인한다. 25초를 다 기다려도 최악 합 약 73초로 `stopTimeout` 90초 안이다.
