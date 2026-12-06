# Spec: 같이보기 실시간 접속·참여 상태 — 서버 간 브리지 (bridge)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-253-bridge |
| 도메인 | BE |
| 목적 | 서버 여러 대가 방 이벤트와 강퇴·종료 명령을 RabbitMQ로 주고받는 브리지(발행·수신·방 바인딩·재연결)를 구현하는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-253 (Approved) · ARCH-FDH-253 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-09-29 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`NFR-n`·`SC-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「room-core」 = [SPEC-FDH-252-room-core](../../fdh-252-방-생성-입장-권한/fdh-222-공개방-기반-서버/spec.md) · 「강퇴 SPEC」 = [SPEC-FDH-252 강퇴](../../fdh-252-방-생성-입장-권한/fdh-228-방장-강퇴/spec.md) · 「connection」·「presence」·「room-close」·「infra」 = 이 스토리의 SPEC FDH-221·223·226·268 · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html). §4 케이스 표의 `#`는 이 문서 로컬 번호다. 봉투·큐 규칙의 정본은 계약 5-1·5-2와 ARCH §3이다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-api` 한 PR
  - `common.event` 아래 Rabbit 구현 넷(§3.1), 브로커 자원 선언, 연결 상태와 재연결·재선언, 종료 단계, 지표·로그
  - 기본 빈(`LocalRoomEventBus`·`LocalControlPublisher`·로컬 `RoomBinding`)을 `stub` 프로파일로 옮기기
  - 공용 테스트 픽스처에 RabbitMQ 컨테이너 가산
- 도메인: BE
- 연결: PRD [FR-3, FR-5, FR-8, FR-9, NFR-1, NFR-2, SC-3] / Architecture [§2, §3 Backend `common.event`·인프라, §5.1, §6 D-2·D-9·D-10·D-13·D-15·D-17, §7, §11] / 장부 [SD-7, SD-10, SD-14] / 계약 [1-4, 4-4, 5-1, 5-2, 9-1]
- 이 슬라이스 밖(경계만 — 소유는 괄호):
  - 포트·집행기·감사·로컬 구현·instanceId·내장 브로커 설정 (connection — 목록은 §6)
  - 봉투 `RoomEndedEnvelope`를 만들어 `publishEnd`를 부르는 `RoomEnded` 리스너 (room-close)
  - 브로커·사용자 권한·시크릿·끊김 경보(Amazon MQ `ConnectionCount` → CloudWatch 경보 → Slack) (infra)
  - 태스크 주입값(§3.4 환경 변수 넷과 시크릿 매핑)·MQ 5671 보안그룹 규칙 (infra 2단계 — 팀원의 cowatch 모듈 호출에 얹는다, 252 infra 선례)
  - `stopTimeout` 90초 (팀원의 cowatch 서버 배포 작업)

## 2. 동작 명세 (Behavior Spec — EARS)

### 실시간 발행 (→FR-3, FR-5, 계약 5-1)
- WHEN `publish(roomId, domain, type, payload)`가 불리면, THE SYSTEM SHALL 호출 스레드에서 봉투(§3.3)를 바이트로 한 번 직렬화해 실시간 발행 대기열에 넣고 곧바로 돌아간다.
- IF `domain`이 `room`·`sync`·`chat` 밖이면, THEN THE SYSTEM SHALL `IllegalArgumentException`을 던진다(로컬 구현과 같은 규칙).
- IF 발행 연결이 끊김 상태이면, THEN THE SYSTEM SHALL 대기열에 넣지 않고 버린 뒤 `yris.bridge.publish.failed{reason=disconnected}`를 센다.
- IF 대기열이 가득 찼으면(1만 건), THEN THE SYSTEM SHALL 새 것을 버리고 `reason=queue-full`로 센다. 직렬화 실패는 `reason=error`와 ERROR 한 줄. 어느 경우에도 예외를 던지지 않는다.
- WHILE 발행 스레드가 대기열을 비우는 동안, THE SYSTEM SHALL 넣은 순서대로 채널 하나로 보내고, 넣은 지 5초가 넘은 항목은 보내지 않고 `reason=stale`로 센다. 보내다 예외가 나면 그 항목을 `reason=error`로 세고 새 채널로 이어 간다.
- IF 대기열에서 꺼낸 뒤 발행 연결이 끊김·차단 상태이면, THEN THE SYSTEM SHALL 그 항목을 보내지 않고 대기열 맨 앞에 되돌린다(넣은 시각 유지 — 5초가 넘으면 `stale`). 되돌릴 때 대기열이 찼으면 가장 새 것을 `reason=queue-full`로 버린다. 막힌 연결로 보내면 소켓에 실려 막힘이 풀린 뒤에 나가 5초 규칙과 상한을 벗어나기 때문이다(대기열은 양끝 큐).

### 실시간 수신 (→FR-3, FR-5, 계약 5-2)
- WHEN 실시간 큐에서 메시지를 받으면, THE SYSTEM SHALL 봉투의 `domain`·`origin`을 뺀 클라이언트 봉투(계약 4-4 모양)를 한 번 직렬화해 내장 브로커로 `/topic/rooms/{roomId}/{domain}`에 보낸다.
- WHEN `domain`이 `chat`이면, THE SYSTEM SHALL 봉투의 `payload` 노드를 그대로 `ChatDelivery.deliver(roomId, payload)`에 넘긴다.
- IF `deliver`가 예외를 던지면, THEN THE SYSTEM SHALL 잡아 `yris.realtime.chat.delivery.failed`(connection이 정의한 지표 — 로컬 경로와 같은 이름)를 세고 다음 메시지로 넘어간다(재전달 없음).
- IF 메시지가 JSON이 아니거나, `domain`을 모르거나, `roomId`가 없거나 라우팅 키의 방과 다르면, THEN THE SYSTEM SHALL 버리고 WARN `bridge.message.invalid` 한 줄과 `yris.bridge.invalid{queue=realtime}`를 남긴다. 재큐하지 않는다.
- THE SYSTEM SHALL 내보내기 직전 `지금 − at`을 `yris.bridge.lag`에 기록한다.
- IF 그 방이 종료 명령으로 끝남 표시돼 있으면, THEN THE SYSTEM SHALL 실시간 전달(`chat` 포함)을 버린다. 표시와 「표시 확인 + 전달」은 한 잠금으로 줄 세운다 — 표시 전에 확인을 통과한 전달은 종료 알림보다 먼저 나가고, 그 뒤 전달은 버려진다.

### 방 바인딩 (→FR-3, FR-8, FR-9, 계약 1-4·5-2, ARCH §6 D-15)
- THE SYSTEM SHALL `acquire(roomId)`를 늘 참조 수를 올린 뒤 호출 시각부터 1초 안에 `BindStatus`(`CONFIRMED`·`UNCONFIRMED`)로 돌려주고, 예외를 던지지 않는다.
- WHEN 현 연결 세대에서 이미 확인된 방이면, THE SYSTEM SHALL 브로커도 방 잠금도 거치지 않고 참조 수만 올려 `CONFIRMED`를 돌려준다.
- WHEN 미확인 방이고 소비 연결이 연결 상태이면, THE SYSTEM SHALL 남은 시간만큼 방 잠금을 `tryLock`으로 기다리고, 잡으면 확인 여부를 다시 본 뒤 소비 연결에서 `room.{roomId}`(실시간 큐)·`control.room.{roomId}`(제어 큐) 바인딩을 차례로 만들어 둘 다 브로커 확인을 받으면 `CONFIRMED`를 돌려준다. 바인드는 남은 시간이 바인드 상한(900ms, §3.4) 이상일 때만 시작한다.
- IF 소비 연결이 끊김 상태이거나, 방 잠금을 마감 안에 못 잡거나, 잠금을 잡았을 때 남은 시간이 바인드 상한보다 짧거나, 바인드가 확인되지 않거나 거부되면(채널 대기 초과 포함), THEN THE SYSTEM SHALL 올린 참조 수를 그대로 두고 그 방을 미확인으로 남긴 채 `UNCONFIRMED`를 돌려준다. 맞추기는 아래 1초 재시도가 한다.
- WHILE 미확인 방이 있고 소비 연결이 연결 상태이면, THE SYSTEM SHALL 1초마다 다시 바인드하고, 한 번의 재시도에서 하나라도 확인되면 `LocalSessionAudit`의 즉시 실행을 한 번 부른다. 같은 재시도가 참조 0인데 아직 풀지 못한 방도 푼다.
- WHEN `release(roomId)`로 참조 수가 0이 되면, THE SYSTEM SHALL 1초 마감 안에서 방 잠금을 잡아 참조 수를 다시 보고, 여전히 0이면 두 바인딩을 풀고 방 상태를 지운다. 잠금을 못 잡으면 그 방을 「풀기 대기」로 두고 돌아간다. 소비 연결이 끊겼거나 종료 중이면 풀기를 건너뛴다(배타 큐가 연결과 함께 사라진다).
- THE SYSTEM SHALL 참조 수와 확인 여부는 방 원소 단위 원자 갱신으로만 바꾸고, 브로커 호출(바인드·풀기)은 방 잠금 안에서만 한다. 다른 방끼리는 서로 기다리지 않는다. 풀기 전에는 같은 원자 갱신으로 「참조 0이면 미확인 표시」를 먼저 해, 그 사이 참조를 올린 `acquire`가 풀리는 바인딩을 확인된 것으로 읽지 않게 한다.

### 제어 발행 (→FR-8, FR-9, NFR-1, ARCH §6 D-9, SD-14)
- WHEN `publishRevoke(roomId, userId)`·`publishEnd(roomId, envelope)`가 불리면, THE SYSTEM SHALL 제어 메시지(§3.3)를 `control.room.{roomId}`로 발행하고 발행 확인을 최대 150ms 기다린다.
- IF 150ms 안에 확인이 없거나, nack이거나, 대기 중 채널이 닫히거나, 발행 연결이 끊김·차단 상태이면, THEN THE SYSTEM SHALL `ControlPublishException`을 던진다. 끊김·차단 상태면 브로커를 건드리지 않고 즉시 던진다.
- THE SYSTEM SHALL 제어 발행 실행기의 스레드를 만들 때 미리 띄운다 — 첫 발행이 스레드 만들기를 확인 예산 안에서 기다리지 않게.

### 제어 수신·집행 (→FR-8, FR-9, ARCH §6 D-10·D-17)
- WHEN 제어 큐에서 `REVOKE`를 받으면, THE SYSTEM SHALL `origin`이 자기 instanceId면 건너뛰고, 아니면 connection의 집행기로 그 사용자의 그 방 구독을 거두게 한다.
- WHEN 제어 큐에서 `END`를 받으면, THE SYSTEM SHALL `origin`과 무관하게(자기 발행 포함) 그 방을 끝남으로 표시하고(30초 뒤 거둠), `ChatDelivery.flushRoom(roomId)`로 그 방에 쌓인 채팅 묶음을 곧바로 내보낸 뒤(실패해도 집행 — `yris.realtime.chat.delivery.failed`), 실린 `room.ended` 봉투 그대로 집행기의 종료를 부른다. 로컬 선집행은 없다.
- IF 제어 메시지 모양이 틀리면, THEN THE SYSTEM SHALL 버리고 `bridge.message.invalid`·`yris.bridge.invalid{queue=control}`를 남긴다. 집행기 예외는 ERROR `bridge.control.handle-failed` 뒤 확인한다(재큐 없음 — 감사가 거둔다).

### 연결 상태와 재연결 (→NFR-2, SD-14, ARCH §6 D-15)
- WHEN 소비 연결이 새로 만들어지면, THE SYSTEM SHALL 연결 세대를 올리고 유지 스레드에서 ① 브로커 자원 재선언 ② 참조 수가 1 이상인 방 전부 재바인드 ③ `LocalSessionAudit` 즉시 실행 1회 ④ 발행 연결 열기를 차례로 한다. 짧은 사이에 겹친 호출은 하나로 합친다.
- WHEN 리스너 컨테이너가 소비자를 다시 시작하면(`AsyncConsumerRestartedEvent`), THE SYSTEM SHALL 같은 ①~③을 현 세대 확인 여부와 무관하게 한다.
- WHEN 소비 연결이 닫히면, THE SYSTEM SHALL 끊김 상태로 두고 세대를 올린다. 발행 연결이 닫히면 발행 끊김 상태로 두고 5초마다 다시 연다.
- WHEN 발행 연결이 차단되면(`ConnectionBlockedEvent`), THE SYSTEM SHALL 발행 차단 상태로 두고 풀림 사건에 연결 상태로 되돌린다.
- WHEN 브로커 없이 기동하면, THE SYSTEM SHALL 정상 기동하고 복구 간격(5초)마다 다시 붙는다. 브로커 상태는 `/actuator/health`에 넣지 않는다. 브로커 없이 뜨는 것은 연결 실패뿐이다.
- IF 기동 때 브로커가 인증을 거부하면(`ACCESS_REFUSED`), THEN THE SYSTEM SHALL 기동에 실패한다 — 틀린 접속값으로 붙기를 되풀이하며 뜨지 않게.
- WHEN 기동을 마친 뒤 소비 컨테이너가 치명 실패(인증 실패 — 비밀번호 교체 중, 브로커 재시작 직후 사용자 목록이 늦게 올라옴)로 스스로 멈추면, THE SYSTEM SHALL 복구 간격(5초) 뒤 유지 스레드에서 그 컨테이너를 다시 켜고 INFO `bridge.consumer.restarted`를 남긴다. 다시 켜다 실패하면 WARN `bridge.consumer.restart-failed`를 남기고 컨테이너가 다시 낸 실패 사건으로 다음 시도를 건다(컨테이너당 하나만 건다). 스프링은 인증 실패를 치명으로 보고 컨테이너를 멈춘 채 다시 붙지 않으며, 발행 쪽 자동 선언이 소비 연결을 다시 열어 브리지 상태는 「연결」인데 아무것도 받지 못한다.
- THE SYSTEM SHALL 연결 사건의 첫 수신자(`BridgeConnectionEvents`)를 연결 팩토리 초기화 직후에 리스너로 걸어(발행 연결 팩토리 포함) 자동 선언 리스너(`RabbitAdmin`)보다 먼저 사건을 받는다 — 연결 팩토리는 한 리스너가 예외를 던지면 뒤 리스너를 부르지 않아, 선언이 실패한 연결이 브로커에는 열렸는데 끊김으로 굳기 때문이다. 선언이 실패해도 연결 상태는 연결이 되고, 선언은 재연결 흐름의 재선언·컨테이너 재시작·미확인 방 재시도가 맞춘다. 발행 연결을 열거나 다시 열다 난 예외는 WARN `bridge.publisher.open-failed`(예외 클래스 이름만)로 남긴다.

### 폐기 집계 (→계약 5-1·5-2)
- WHEN 실시간 큐가 길이 상한·TTL로 메시지를 버리면, THE SYSTEM SHALL 폐기 큐로 받은 메시지의 `x-first-death-reason`이 `maxlen`이면 `yris.bridge.dropped{reason=overflow}`, `expired`면 `reason=ttl`로 세고 본문은 읽지 않는다.

### 종료 (→NFR-2, SD-10)
- WHEN 종료 신호를 받으면, THE SYSTEM SHALL 연결 나눠 닫기가 끝난 뒤 세 소비 컨테이너를 멈추고, 실시간·제어 발행은 빈 소멸 때까지 받는다. 실시간 발행 대기열은 빈 소멸 때 최대 1초 비우고(닫을 때 보낸 것의 확인을 최대 0.5초 더 기다린다) 남은 것은 `reason=stale`로 센다. 제어 발행은 소멸 때 새 발행을 받지 않고, 보내던 발행과 늦게 오는 확인을 1초까지 기다린다.
- THE SYSTEM SHALL 발행 연결을 따로 건 발행 팩토리로 둔다 — 연결 팩토리의 수명 정지는 소비 연결만 닫고, 발행 연결은 버스·제어 발행 빈이 소멸한 뒤 연결 팩토리가 소멸할 때 닫힌다. 스프링이 만든 발행 팩토리 그대로면 수명 정지의 마지막 단계에서 발행 연결도 함께 닫혀, 빈 소멸 때의 대기열 비우기와 종료 명령이 끊김으로 빠진다.

### 프로파일 (→계약 9-1, ARCH §11)
- WHILE `stub` 프로파일이면, THE SYSTEM SHALL Rabbit 자동 구성을 빼 브로커 연결을 한 번도 시도하지 않고 로컬 구현 셋을 쓴다. 그 밖의 프로파일에는 로컬 구현 빈이 없다.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 구현과 포트

| 클래스(`common.event.rabbit`) | 구현하는 것 | 비고 |
|---|---|---|
| `RabbitRoomEventBus` | `RoomEventBus`(room-core) | 발행 스레드·대기열 소유 |
| `RabbitControlPublisher` | `ControlPublisher`(connection) — `publishRevoke(String roomId, UUID userId)`·`publishEnd(String roomId, RoomEndedEnvelope envelope)` | 봉투(eventId)는 room-close가 한 번 만든다. 모든 서버가 같은 eventId로 방송 |
| `RabbitRoomBinding` | `RoomBinding`(connection) | 호출 단위는 (연결, 방) 쌍. 예외를 던지지 않는다 |
| `BridgeListener` | 소비 컨테이너 셋의 리스너 | 제어는 `ControlCommandHandler`(connection)를 부른다 |
| `BridgeConnectionState`·`BridgeLifecycle` | 연결 상태·재연결 흐름 · 종료 단계(§3.5) | |

`ControlPublishException`(런타임, `common.event`)은 `SessionControlImpl`(connection)을 거쳐 강퇴 API 500이 된다(강퇴 SPEC 케이스 13).

### 3.2 브로커 자원 (계약 5-2)

모든 이름은 `cowatch.` 접두 — 앱 사용자 권한 정규식 `^cowatch\.` 하나로 덮인다(infra).

| 자원 | 종류·속성 | 인수 |
|---|---|---|
| `cowatch.rooms` | topic, 내구, 자동 삭제 없음 | — |
| `cowatch.bridge.dropped` | direct, 내구 — 폐기 전달용 | — |
| `cowatch.bridge.{instanceId}.realtime` | 배타, 비내구, 자동 삭제 없음 | `x-queue-type` classic · `x-max-length` 5000 · `x-overflow` drop-head · `x-message-ttl` 5000 · `x-dead-letter-exchange` `cowatch.bridge.dropped` · `x-dead-letter-routing-key` instanceId |
| `cowatch.bridge.{instanceId}.control` | 배타, 비내구, 자동 삭제 없음 | `x-queue-type` classic만 |
| `cowatch.bridge.{instanceId}.dropped` | 배타, 비내구, 자동 삭제 없음, `cowatch.bridge.dropped`에 키 instanceId로 고정 바인딩 | `x-queue-type` classic · `x-max-length` 1000 · `x-overflow` drop-head |

- 익스체인지·세 큐·폐기 바인딩은 `Declarable` 빈(`RabbitAdmin`이 연결마다 선언). 방 바인딩은 `RabbitRoomBinding`이 방 상태를 원천으로 직접 만든다 — `redeclareManualDeclarations`는 끊긴 채 푼 바인딩을 되살리므로 쓰지 않는다.
- 선언·바인드·소비는 소비 연결(배타 큐는 선언한 연결만 쓴다), 두 발행 템플릿만 발행 연결(`usePublisherConnection=true`).
- 연결 이름은 `cowatch-api-{instanceId}`, 발행 연결은 스프링이 `.publisher`를 붙인다. 수명 리스너는 이 접미로 두 연결을 가른다. 서버당 연결은 이 둘뿐이다.

### 3.3 메시지 모양

- 실시간: 계약 5-2 봉투. `eventId` = `e_` + UUID v7 32자(room-core 생성기), `at` = 주입된 `Clock`의 ISO-8601 UTC 밀리초, `origin` = instanceId. 라우팅 키 `room.{roomId}`, `application/json`, 비영속. 직렬화는 앱 공용 Jackson 3 `JsonMapper`.
- 수신 서버가 내보내는 클라이언트 봉투는 필드 순서 `eventId·type·roomId·at·payload` — connection의 `LocalRoomEventBus` 출력과 바이트가 같아야 한다(계약 9-1 계약 테스트).
- 제어(A 내부, 라우팅 키 `control.room.{roomId}`, 같은 속성):
  - `{"kind":"REVOKE","roomId":…,"userId":<UUID>,"origin":…,"at":…}`
  - `{"kind":"END","roomId":…,"origin":…,"event":<room.ended 봉투 전체>}` — 시각은 실린 봉투의 `at`이라 따로 싣지 않는다
- 제어 검증: `kind` ∈ {REVOKE, END}, `roomId`가 라우팅 키의 방과 같음, REVOKE는 `userId`가 UUID, END는 `event.type` = `room.ended`·`event.roomId` = `roomId`·`event.eventId` 있음.

### 3.4 설정

| 키 | 값 |
|---|---|
| `spring.rabbitmq.addresses`·`virtual-host`·`username`·`password` | qa·prod: 환경 변수 `RABBITMQ_ADDRESSES`(`amqps://…:5671` — TLS, 공인 CA라 기본 신뢰 저장소)·`RABBITMQ_VIRTUAL_HOST`·`RABBITMQ_USERNAME`·`RABBITMQ_PASSWORD`(시크릿 `<redacted>`), 기본값 없음. 넷 중 하나라도 없거나 빈 값이면 기동에 실패한다 — 설정 바인딩은 풀리지 않은 자리표시자를 글자 그대로 두므로 기동 때 직접 확인한다. 로컬은 Boot 기본값, 테스트는 공용 픽스처가 접속 속성으로 넣는다 |
| `spring.rabbitmq.requested-heartbeat` | 10초(조용한 끊김 감지 10~25초 — amqp-client 탐지식으로 최대 약 22.5초) |
| `spring.rabbitmq.connection-timeout` | 2초 |
| `spring.rabbitmq.channel-rpc-timeout` | 10초(연결 전체 — 소비자 시작·선언·채널 열기). 이 대기에 붙잡히는 것은 브리지 전용 스레드(`bridge-publish` 1·`bridge-control` 4·`bridge-bind` 4)와 스프링 소비 컨테이너 스레드뿐이다 — 요청·인바운드·수명 스레드는 브로커 왕복(채널 열기·확인 모드 켜기·바인드·발행 확인)을 직접 하지 않고, 전용 스레드에 맡긴 뒤 명세 마감(실시간 발행 즉시·제어 발행 확인 150ms·바인드 900ms)까지만 기다린다. 전용 스레드 수와 대기열에 상한이 있어, 느린 브로커에서도 붙잡히는 스레드 수는 정해져 있고 넘치는 요청은 곧바로 실패(`UNCONFIRMED`·`publish.failed`·제어 발행 실패)로 끝난다. 바인드 마감은 이 값이 아니라 호출 쪽 대기로 건다: 두 바인드를 채널 하나(`RabbitTemplate.execute` 한 번)에서 전용 실행기로 돌리고, `acquire`는 바인드 상한 900ms(채널 대기 100ms + 400ms씩 두 번)까지만 기다린 뒤 넘기면 `UNCONFIRMED`로 돌아간다. 늦은 바인드는 끝까지 기다렸다 채널을 캐시로 돌려주고, 늦게 성공해도 방은 미확인으로 남아 다음 재시도가 확인한다. 연결 전체 응답 대기를 400ms로 줄이면 느린 브로커에서 응답 대기를 넘긴 채널 열기가 브로커에만 늦게 열린 채 남는다 — 스프링 소비 컨테이너·선언 경로는 그 채널을 닫을 자리가 없어, 소비자가 다시 시작할 때마다 쌓여 노드 채널 한도(500)를 몇 분 만에 채울 수 있다(실측). 응답 종류 검사(`setChannelShouldCheckRpcResponseType`)는 켠다 — 닫은 채널 번호를 다음 채널이 다시 쓸 때 옛 채널의 늦은 응답을 새 요청의 응답으로 읽지 않게. 방 바인딩 경로는 응답 대기를 넘긴 채널 열기의 채널을 찾아 닫고, 채널 닫기는 따로 띄운 스레드에 맡겨 부른 쪽은 닫힘 표시까지만 기다린다 |
| `spring.rabbitmq.cache.channel.size` · `spring.rabbitmq.cache.channel.checkout-timeout` | 8 · 100ms — 대기 시간이 0보다 크면 크기가 연결당 채널 상한이 되고, 다 쓰였을 때 대기를 넘기면 `AmqpTimeoutException`이다(Spring AMQP). 발행 연결에도 같은 값이 옮겨진다. 소비 연결은 소비자 3 + 선언·바인드, 발행 연결은 `bridge-publish`·`bridge-control`이 쓰되 확인을 기다리는 채널은 다시 쓰이지 않아 부하 때 상한 8까지 찬다(실측: 쉴 때 소비 4 + 발행 1, 부하 뒤 소비 7 + 발행 8 = 15 — 캐시는 쉬는 채널을 닫지 않는다). 그래서 서버당 채널은 최대 16이다 — 브로커 노드당 채널 한도 500을 태스크 수로 나누는 식은 infra 케이스 26 |
| `spring.rabbitmq.publisher-confirm-type` | `correlated` — 발행 연결에만 건다(소비 연결 채널은 확인 모드를 켜지 않는다: 소비 채널마다 `confirm.select` 왕복이 생기고, 느린 브로커에서 스프링이 헛 ERROR를 남긴다). 발행 반환(mandatory)은 끈다 — 받을 서버가 없는 방은 정상 |
| `management.health.rabbit.enabled` | false(room-core §3.6 management 행과 짝) |
| `spring.autoconfigure.exclude`(`stub`) | `RabbitAutoConfiguration` |
| `yris.bridge.publish.queue-capacity` · `yris.bridge.publish.max-age` | 10000 · 5초 |
| `yris.bridge.control.confirm-timeout` | 150ms |
| `yris.bridge.rebind.retry-interval` · `yris.bridge.publisher-reopen-interval` | 1초(고정 주기 — 한 회차가 응답 대기로 길어져도 다음 회차가 밀리지 않는다) · 5초 |
| `yris.bridge.shutdown.publish-drain` | 1초 |
| 컨테이너 | `SimpleMessageListenerContainer` 셋(실시간·제어·폐기), 각 소비자 1, prefetch 250, 복구 간격 5초, 정지 대기(`shutdownTimeout`) 1초, `defaultRequeueRejected=false`, `missingQueuesFatal=false`. 확인 모드: 실시간·제어 `AUTO`(리스너가 모든 예외를 잡으므로 늘 확인), 폐기 `NONE`. 실시간을 `NONE`으로 두면 prefetch가 걸리지 않아 브로커가 큐를 곧바로 클라이언트로 밀어내고, 받는 쪽이 느리면 소비 연결의 수신 스레드가 멈춰 같은 연결의 제어 배달까지 실시간 적체 뒤에 선다(케이스 35 실패). 큐 길이 상한·수명·폐기 집계도 서버 메모리 쪽으로 새어 작동하지 않는다. `AUTO`면 확인 안 된 것이 250건까지만 나가고 나머지는 큐에 남는다 — 대가는 메시지마다 확인 프레임 하나다 |

실시간 큐 길이·TTL은 계약 값 고정이다(인수가 바뀌면 재선언이 거부된다).

### 3.5 스레드와 종료 단계

| 스레드 | 수 | 하는 일 |
|---|---|---|
| `bridge-publish` | 1 | `RabbitTemplate.invoke`로 채널 하나를 쥐고 순서대로 보냄. 채널 오류면 새 채널로 다시 쥔다 |
| `bridge-control` | 4, 대기열 64 | 발행 + 확인 대기 전체, 호출자는 `Future.get(150ms)`. 대기열이 차면 즉시 예외(`result=error`). 스레드는 미리 띄운다 |
| `bridge-bind` | 4, 대기열 64 | 방 바인드 둘을 채널 하나에서 처리, 호출자는 900ms까지만 기다림(§3.4 `channel-rpc-timeout` 행). 대기열이 차면 즉시 `UNCONFIRMED` |
| `bridge-maintenance` | 1 | 재연결 흐름·재바인드·발행 연결 다시 열기 |
| 소비 컨테이너(`bridge-consume-realtime`·`-control`·`-dropped`) | 3 | 실시간·제어·폐기 각 1 |

`BridgeLifecycle`과 세 컨테이너의 종료 단계는 2147481983 — `ConnectionDrainer`(2147482111)와 웹 서버 정지(2147481599) 사이. presence의 스윕·생존 갱신 정지는 이보다 작은 단계에 둔다(나눠 닫기 → 브리지 → presence → 웹 서버 정지 → 기록 드레인 → Redis). 종료 중 `acquire`는 참조 수만 올린다. 이 슬라이스 몫은 컨테이너 정지와 발행 대기열 비우기(각 상한 1초)이고, 웹 마무리·나눠 닫기·presence 정리·기록 드레인과 합친 최악값이 컨테이너 종료 대기 `stopTimeout` 90초(SD-10) 안에 든다.

### 3.6 관측

| 지표(`yris.bridge.*`) | 종류 | 태그 |
|---|---|---|
| `publish.failed` | 카운터 | `reason`=disconnected·queue-full·stale·error |
| `publish.queue` | 게이지 | — (발행 대기열 길이) |
| `dropped` | 카운터 | `reason`=overflow·ttl |
| `lag` | 타이머 | `domain` |
| `connected` | 게이지 0/1 | `connection`=publish·consume |
| `control.confirm` | 타이머 | `kind`=revoke·end, `result`=ack·nack·timeout·disconnected·blocked·error |
| `bindings` | 게이지 | — (확인된 방 수) |
| `rebind` | 카운터 | `trigger`=connect·consumer-restart·retry |
| `invalid` | 카운터 | `queue`=realtime·control |

- `ChatDelivery` 예외는 이 표가 아니라 connection의 `yris.realtime.chat.delivery.failed`로 센다(원격·로컬 경로가 한 지표).
- 사용자·방 ID는 태그에 싣지 않는다. 앱 지표는 Micrometer 레지스트리에만 두고 운영 반출은 하지 않는다(반출 공백은 ARCH §7). 브로커 끊김 경보는 infra의 브로커 연결 수 경보이고, 이 슬라이스는 서버당 연결 둘을 늘 열어 두는 것으로 그 신호를 만든다.
- 로그(room-core JSON 로그, IP·토큰·비밀번호 없음):
  - WARN `bridge.disconnected`(`connection`·`cause`) — `cause`는 브로커가 닫았으면 응답 코드 + 사유 이름(예: `530 NOT_ALLOWED`·`320 CONNECTION_FORCED`, 40자까지, 노드 이름 같은 설명 부분 제외), 클라이언트 쪽 원인이면 그 예외 클래스 이름(예: `MissedHeartbeatException`), 둘 다 없으면 신호 클래스 이름. 접속값은 싣지 않는다
  - INFO `bridge.reconnected`(`connection`·`trigger`(소비 연결만 — connect·consumer-restart)·재바인드 방 수·ms) · WARN `bridge.bind.failed`(`roomId`·`op`·결과) · WARN `bridge.publisher.open-failed`(`cause` = 예외 클래스 이름(패키지 없이, 예: `AmqpConnectException`) — 열기·다시 열기 공통, 예외 메시지에는 접속 주소가 들 수 있어 싣지 않는다)
  - INFO `bridge.consumer.restarted`(`queue`) · WARN `bridge.consumer.restart-failed`(`queue`·`cause` = 예외 클래스 이름, 패키지 없이) — 스스로 멈춘 소비 컨테이너 다시 켜기
  - ERROR `bridge.control.publish-failed`(`roomId`·`kind`·`result`) · ERROR `bridge.control.handle-failed`(`roomId`·`kind`·`cause` = 예외 클래스 전체 이름) — 제어 명령 집행기 예외는 집행기가 로그 없이 던지고 여기서만 남긴다
  - WARN `bridge.message.invalid`(`queue`·라우팅 키·바이트 수, 본문 없음) · WARN `bridge.deliver.failed`(서버당 1분 한 줄)

### 3.7 테스트 기반

- room-core `testFixtures`의 JVM당 싱글턴에 `RabbitMQContainer`(이미지 `rabbitmq:4.3`, infra 엔진 버전과 같은 major.minor)를 더하고, 컨테이너를 빈으로 올리지 않고 접속 속성만 넣는다. 모든 통합 테스트가 실제 브리지로 돈다.
- 통합 테스트 JVM 힙은 1GB다 — 서버 두 대를 띄우는 브리지 테스트를 포함해 설정이 다른 컨텍스트가 캐시 상한(32)까지 열려, 기본 512MB로는 모자란다.
- 서버 두 대는 같은 JVM의 `SpringApplicationBuilder` 컨텍스트 둘(같은 브로커·Redis·DB)로 흉내 낸다.
- 장애 주입: 재연결 `rabbitmqctl close_all_connections test` · 정지 창 `stop_app`/`start_app` · 발행 차단 `set_vm_memory_high_watermark 0` · 느림·조용한 끊김 Testcontainers Toxiproxy(소비·발행 연결 앞) · 소비자 재시작 `delete_queue <실시간 큐>` · 권한 `^cowatch\.`만 가진 사용자로 기동 · 한 방 바인드 지연은 바인드 호출을 감싼 테스트 전용 지연기

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

공통: S1·S2 = 서버 두 대(§3.7), 방 R1·R2, 사용자 U1~U4. 「구독」은 세 목적지(room·sync·chat)를 모두 구독한 상태다.

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 원격 방송 | U2(S1)·U3(S2)가 R1 구독, S1에서 `publish(R1,"room","room.viewer-count",{viewerCount:3})` | U2·U3 각 `/topic/rooms/R1/room`에 1프레임, 두 프레임 바이트 동일, 필드 `eventId`(`e_`+32자)·`type`·`roomId`·`at`·`payload`만(`domain`·`origin` 없음) | FR-3, 계약 5-1·5-2 |
| 2 | 되받기 단일 경로 | S1 한 대, U2가 R1 구독, S1 실시간 컨테이너 정지 후 `publish` 1회 → 1초 대기 → 컨테이너 재개 | 정지 동안 U2 수신 0(로컬 선전달 없음), 재개 뒤 정확히 1회 | FR-3, 계약 5-1 |
| 3 | sync 도메인 | S1 `publish(R1,"sync","sync.state",{…})` | U3(S2) `/topic/rooms/R1/sync` 1프레임 | FR-3 |
| 4 | chat 분기 | `ChatDelivery` 감시 빈, S1 `publish(R1,"chat","chat.message",{i:"m_1",u:U1,b:"hi"})` / 기본 빈 | S2에서 `deliver(R1, {"i":"m_1","u":…,"b":"hi"})` 1회(봉투 필드 없음) / U3가 `/topic/rooms/R1/chat`에 `[원소]` 1프레임 | FR-3, 계약 5-1 |
| 5 | deliver 예외 | 단위: 감시 빈이 첫 호출에 `RuntimeException`, 이어 chat 2건 | `yris.realtime.chat.delivery.failed` +1, 둘째 정상 전달, 첫째 재전달 0 | FR-3, 계약 5-1 |
| 6 | 순서 | S1 한 스레드에서 R1 이벤트 e1~e200 연속 발행 | U3(S2) 수신 순서 e1~e200 그대로 | FR-3, 계약 5-1 |
| 7 | 방장 변경 전파 | S1 `publish(R1,"room","room.host-changed",{hostVersion:4,…})` | S1·S2의 R1 구독자 전원 각 1회 | FR-5 |
| 8 | 발행 비차단 | 브로커 정상, 발행 1,000회 / 발행 차단(워터마크 0) 중 1,000회 | 두 경우 모두 `publish` 반환 p99 ≤ 5ms | FR-3, 계약 5-1 |
| 9 | 대기열 넘침 | 발행 차단 중 10,001건 | 즉시 반환, `publish.failed{queue-full}` ≥ 1, `publish.queue` ≤ 10000 | 계약 5-1 |
| 10 | 5초 초과 폐기 | 발행 차단 6초 동안 1초 간격 6건 → 해제 | 넣은 지 5초 넘은 항목 `reason=stale`로 버림, 나머지 순서대로 도착 | 계약 5-1 |
| 10a | 꺼낸 뒤 막힘 | 발행 스레드가 빈 대기열을 기다리는 중 발행 차단 → 1건 넣음(꺼낸 뒤 막힘을 봄) → 1건 더 / 같은데 상한 5에서 5건 더 | 막힌 동안 전송 0, 해제 뒤 꺼냈던 것·뒤의 것 순서로 전송 / 되돌린 항목이 상한에 들어 `queue` 5·`publish.failed{queue-full}` +1, 해제 뒤 되돌린 것부터 다섯 전송 | 계약 5-1 |
| 11 | 끊김 중 발행 | `stop_app` 뒤 발행 연결 끊김 상태에서 `publish` 3회(측정 밖에서 같은 경로로 한 번 데움) | 예외 0, `publish.failed{disconnected}` +3, 연결 대기 없이 곧바로 반환(시험 판정 각 ≤ 5ms) | SD-14 |
| 12 | 첫 바인딩 | S2에 R1 접속 0 → `acquire(R1)` 반환 직후 S1이 R1 발행 | 반환 시점에 `list_bindings`로 S2 실시간 큐 `room.R1`·제어 큐 `control.room.R1` 존재, 반환 직후 발행분 S2 구독자 수신(누락 0) | FR-3, 계약 1-4 |
| 13 | 참조 수 | S2에서 `acquire(R1)` 2회 → `release` 1회 → `release` 1회 / `acquire`→`release`→`acquire`(구독 되돌리기 재시도) | 바인드 RPC 2회(첫 acquire만), 첫 release 뒤 풀기 0, 둘째 뒤 풀기 2·방 상태 없음 / 끝 상태 참조 1·바인딩 2 | FR-3, 계약 5-2 |
| 14 | 방 단위 직렬화 | 같은 방에서 참조 1→0 `release`와 `acquire`를 100회 교차 동시 실행 후 참조 1로 끝나게 | 끝 상태 참조 1·바인딩 2 존재, 마지막 `acquire` 반환 뒤 발행분 누락 0, 참조 음수 0 | FR-3, 계약 5-2 |
| 15 | 다른 방 병렬 | 단위: R1 바인드를 지연기로 800ms 붙잡은 동안 R2 `acquire` | R2 반환 ≤ 100ms(R1을 기다리지 않음) | 계약 5-2 |
| 16 | 바인드 느림 | Toxiproxy로 소비 연결 지연 1,500ms, R1 `acquire` → 지연 제거 | `acquire`는 바인드 상한(900ms) 뒤 지연이 걷히기 전에 예외 없이 `UNCONFIRMED` 반환(시험 판정 ≤ 1.3초)·참조 +1·`bind.failed` 로그 / 제거 뒤 다음 재시도 회차에 재바인드(주기 1초 + 바인드 왕복 — 제거 순간 재시도 하나가 상한까지 매달려 있을 수 있어 시험 대기 상한 4초), `rebind{retry}` +1, 감사 즉시 실행 1회 | SD-14, ARCH §6 D-15 |
| 17 | 바인드 거부 | 앱 사용자 권한에서 큐 write를 잠시 빼고 R1 `acquire` → 권한 복구 | 예외 없이 반환·미확인 → 복구 뒤 다음 재시도 회차에 바인딩 2(단언 상한 1.5초) | SD-14 |
| 17a | 방 잠금 경합 | R1 참조 1에서 `close_all_connections`, 재연결 재바인드를 지연기로 4,000ms 붙잡아 R1 방 잠금을 쥔 동안 다른 연결의 `acquire(R1)` → 지연 해제 → 두 연결 차례로 `release` | `acquire`는 방 잠금 대기 상한(1초) 뒤 잠금이 풀리기 전에 `UNCONFIRMED`(시험 판정 2초 미만)·참조 2 / 해제 뒤 다음 재시도 회차에 R1 확인·바인딩 2(시험 대기 상한 5초) / 첫 `release` 뒤 풀기 0, 둘째 뒤 풀기 2·방 상태 없음(참조 유실 0) | FR-3, SD-14 |
| 17b | 채널 상한 | 브로커 정상, 서로 다른 방 50개를 인바운드 16스레드로 동시 `acquire` / 지연기로 바인드를 붙잡아 소비 연결 채널을 다 쓴 상태에서 새 방 `acquire` | 연결마다 채널 ≤ 8 / 새 방은 채널 대기 100ms 뒤 `UNCONFIRMED`(반환 100~300ms), 예외 0, 해제 뒤 다음 재시도 회차에 확인(단언 상한 1.5초) | 계약 5-2, ARCH §6 D-13 |
| 18 | 끊김 중 acquire | `stop_app` → 소비 끊김 감지 뒤 R1 `acquire`(측정 밖에서 다른 방으로 한 번 데움) → `start_app` | `acquire`는 바인드 상한을 기다리지 않고 곧바로 반환(시험 판정 ≤ 50ms)·참조 +1·바인드 시도 0 / 재연결 뒤 R1 바인딩 2, 감사 즉시 실행 정확히 1회(재바인드 끝난 뒤 — 첫 감사 뒤 2초 동안 더 없음), `rebind{connect}` +1 | FR-8, FR-9, SD-14 |
| 19 | 조용한 끊김 | Toxiproxy로 소비 연결을 응답 없이 끊음 | 10~25초 안에(amqp-client 탐지식 최대 약 22.5초) `connected{consume}` 0·WARN `bridge.disconnected`, `connected{publish}` 1 유지 | SD-14 |
| 20 | 재연결 재선언 | 참조 R1·R2 > 0, R3는 참조 0으로 해제, `close_all_connections` | 재연결 뒤 같은 이름의 세 큐 재선언, 바인딩은 R1·R2만(R3 없음), 감사 1회 | NFR-2, ARCH §6 D-15 |
| 21 | 재연결 중 놓친 강퇴 | Toxiproxy로 S2만 끊은 동안 S1이 `revoke(R1,U3)`(ack 받음) → S2 복구 | S2 재연결 직후 감사 호출 → U3의 R1 구독 거둠·`you-were-kicked` 1회(감사 본체는 connection — 여기서는 호출 순서와 결과) | FR-9, SC-3, ARCH §6 D-15 |
| 22 | 원격 강퇴 | U3가 S1·S2에 연결 1개씩, 둘 다 R1·R2 구독, S1에서 `SessionControl.revoke(R1,U3)` | 브로커 확인 ack(확인 상한 150ms 안 — `control.confirm{result=ack}`), `revoke` 반환은 앞선 로컬 회수를 더해 시험 판정 ≤ 500ms, S2가 1초 안에 U3의 R1 구독 거둠·`you-were-kicked` 1회 / 이후 R1 발행 U3 수신 0, U3의 R2 수신 계속·연결 유지 | FR-9, NFR-1, SC-3 |
| 23 | 자기 REVOKE | S1에서 `revoke(R1,U3)`, S1의 R1에 다른 구독자 U1이 남아 바인딩이 유지된 채 자기 `origin`의 REVOKE를 되받음 | 되받은 REVOKE의 집행기 호출 0(로컬 선집행 1회뿐), U1 `you-were-kicked` 0 | FR-9, 계약 5-1 |
| 24 | 확인 시간 초과 | Toxiproxy로 발행 연결 응답 1,000ms 지연(확인 상한보다 한참 길게), `publishRevoke`와 강퇴 API / 단위: 발행 확인이 600ms 걸림 | `ControlPublishException`(`timeout`), 호출은 확인 상한(150ms)에서 돌아오고 늦은 확인을 기다리지 않음(시험 판정 반환 150~600ms), 강퇴 API 500(강퇴 SPEC 케이스 13), `control.confirm{result=timeout}` +2 / 발행기가 잰 확인 대기 150~200ms, 호출 스레드는 느린 발행을 기다리지 않음(반환 150ms 이상 600ms 미만) | FR-9, ARCH §6 D-9 |
| 25 | 발행 차단 중 제어 | 워터마크 0 → `ConnectionBlockedEvent` 뒤 `publishRevoke` / 같은 동안 S2 제어 소비·새 방 `acquire` | ≤ 10ms 예외, `result=blocked` / S2 제어 집행·바인드 정상(소비 연결은 막히지 않음) | ARCH §6 D-9, SD-14 |
| 26 | nack·채널 종료 | 별도 AMQP 클라이언트로 `cowatch.rooms` 삭제 뒤 `publishRevoke` → 재선언 | 채널 오류로 대기 확인 실패 → 예외, `result=nack` / 재연결·재선언 뒤 다음 발행 성공 | ARCH §6 D-9 |
| 27 | 끊김 중 revoke | 발행 끊김 상태에서 `publishRevoke`(측정 밖에서 같은 경로로 한 번 데움) | 브로커 접촉 없이 확인 상한(150ms)을 기다리지 않고 예외(시험 판정 ≤ 50ms), `result=disconnected` | SD-14, ARCH §6 D-9 |
| 28 | 원격 종료 | U1(S1), U2·U3(S2, U3은 R2도) R1 구독, S1에서 `publishEnd(R1, 봉투 e_X EMPTY_TIMEOUT)` | 두 서버 R1 구독자 각 `room.ended` 1회(모두 `eventId` e_X) → 그 뒤 R1 구독 전부 거둠·양쪽 참조 0·바인딩 해제 / 이후 R1 발행 수신 0, U3의 R2 유지 | FR-8, ARCH §6 D-10 |
| 29 | 종료 순서 | 케이스 28 동안 S1이 R1 방·채팅 이벤트 50건을 이어 발행 / 같은데 한 연결의 구독 거두기가 0.8초 붙잡힘(다른 방 바인드 지연으로 연결 잠금을 쥠) | 두 경우 모두 세션마다 `room.ended` 뒤 R1 토픽(room·sync·chat) 프레임 0, `room.ended`는 반드시 도착. 단위: 종료 명령은 표시 → `flushRoom` → 집행 순서, `flushRoom` 예외에도 집행 | FR-8, ARCH §6 D-10 |
| 30 | 자기 END | S1 한 대, 제어 컨테이너 정지 중 `publishEnd` → 재개 | 정지 동안 방송 0(로컬 선집행 없음), 재개 뒤 `room.ended` 1회·구독 거둠 | FR-8, ARCH §6 D-10 |
| 31 | END 중복 | 같은 봉투로 `publishEnd` 2회 | 세션마다 `room.ended` 1회(둘째 집행은 거둘 구독 없음), 예외 0 | FR-8 |
| 32 | 길이 상한 | S2 실시간 컨테이너 정지, R1 이벤트 5,001건 → 재개 | 큐 5,000, `dropped{overflow}` +1, 재개 뒤 첫 수신 e2 | 계약 5-2 |
| 33 | TTL | #32의 느린 소비자 시험 안에서 판정 + 선언 인수 TTL 5000(#42) | 5초 넘은 것 폐기(`dropped{ttl}` > 0), 받은 수 + 버린 수 = 낸 수, 받은 것은 순서대로 | 계약 5-2 |
| 34 | 제어 큐 무제한 | S2 제어 소비를 10초 멈춘 동안 REVOKE 6,000건을 고르게 발행 → 재개 | 가장 오래된 것이 10초 묵었어도 6,000건 전부 집행기 호출(제어 큐에 TTL·길이 제한 없음) | FR-9, 계약 5-2 |
| 35 | 제어가 실시간 적체에 안 막힘 | S2 `deliver` 감시 빈이 건당 1ms 지연, 실시간 4,000건 적체 중 REVOKE | 1초 안 집행 | FR-9, NFR-1 |
| 36 | 지연 지표 | 고정 `Clock`으로 `at`=T, S2 수신 처리 시각 T+120ms | `lag{domain=room}` 120ms 기록 | 계약 5-1 |
| 37 | 잘못된 메시지 | 원시 AMQP로 실시간 `room.R1`에 `not-json` / `domain:"foo"` / `roomId` 없음 / `roomId` R2, 제어에 `kind:"X"` / REVOKE `userId` 없음 | 여섯 건 모두 버림·WARN 1줄씩·`invalid` 증가·재전달 0, 다음 정상 메시지 처리 | 계약 5-2 |
| 38 | 기동 때 브로커 없음 | `stop_app` 상태로 S1 기동 → R1 SUBSCRIBE → `start_app` | 기동 성공, `/actuator/health` 200(rabbit·redis·db 항목 없음 — room-core §3.6), SUBSCRIBE 수락·RECEIPT / 10초 안 연결·큐 선언·R1 바인딩 | SD-14 |
| 39 | 정비 중 헬스 | 가동 중 `stop_app` | `/actuator/health` 200 유지 | SD-14 |
| 40 | 종료 순서 | S1 종료 신호, 나눠 닫기 동안 S2가 R1 발행 / S1 빈 소멸 중 이벤트 4,000건과 `publishEnd` / 발행 링크 응답 200ms 지연 채 종료 | 연결이 닫히기 전의 S1 구독자는 계속 수신, 컨테이너는 나눠 닫기 뒤 정지, 컨테이너 정지 뒤 `publishEnd` 성공(ack), 발행 대기열을 비우기 한도 안에 비움(운영 값 1초 — 이 시험은 보는 것이 「연결 공장이 먼저 닫혀 잃지 않음」이라 비우기 한도 3초·제어 확인 상한 1초로 띄운다) / 소멸 시점 발행 연결은 연결 상태, 종료 명령 ack, 4,000건이 순서대로 전부 S2에 도착 / 이벤트·종료 명령의 확인 처리 ERROR 0 | NFR-2, SD-10 |
| 41 | 프로파일 | `stub` / 기본·`prod` | `stub`: Rabbit 빈·연결 팩토리 0, 브로커 연결 0, `LocalRoomEventBus` 되받기 동작 / 기본·`prod`: Rabbit 빈 존재, 로컬 구현 빈 0(운영 공개 게이트) | 계약 9-1, ARCH §11 |
| 42 | 선언 모양 | 기동 후 `list_exchanges`·`list_queues`(인수 포함) | §3.2 표와 이름·속성·인수 일치, 자동 삭제 큐 0 | 계약 5-2 |
| 43 | 권한 | `^cowatch\.` 권한만 가진 사용자로 기동 | 선언·바인드·발행·소비·폐기 전달 전부 성공, `amq.gen` 큐 0 | ARCH §3 인프라 |
| 44 | 소비자 재시작 | R1 참조 > 0, `delete_queue` 실시간 큐 | 큐 재선언, R1 재바인드, 감사 1회, `rebind{consumer-restart}` +1, 이후 R1 수신 정상 | ARCH §6 D-15 |
| 45 | 재연결 후 수신 재개(계약 테스트) | 실제: `close_all_connections` / 대체: 로컬 버스 발행·수신 시험 | 실제: 10초 안 R1 수신 재개·감사 1회 / 대체: 같은 로컬 버스로 발행한 이벤트를 받는다 | 계약 9-1 |
| 46 | 연결·채널 수와 이름 | S1·S2 기동 → 케이스 17b 부하와 제어 발행 동시 20건 중 `rabbitmqctl list_channels connection` | 브로커 연결 4개, 서버마다 `cowatch-api-{instanceId}`·`….publisher` 둘 / 연결마다 채널 ≤ 8, 서버당 ≤ 16 | SD-14, ARCH §2 |
| 47 | 연결 게이지 | `stop_app` → `start_app` | `connected{publish}`·`{consume}` 1 → 0 → 1 | SD-14 |
| 48 | 끊긴 까닭 | 앱 계정 연결을 브로커에서 강제로 닫음 / 단위: 브로커 530 닫힘·하트비트 끊김·원인 없음 | WARN `bridge.disconnected` 두 줄의 `cause` 모두 `320 CONNECTION_FORCED` / `530 NOT_ALLOWED`·`MissedHeartbeatException`·신호 클래스 이름 | SD-14 |
| 49 | 선언 거부 중 연결 | 앱 계정의 설정 권한을 뺀 채 그 계정 연결을 모두 끊음 → 권한 복구 | 다시 붙은 소비 연결이 선언 거부 중에도 5초 안 연결 상태(세대 증가) / 복구 뒤 발행 연결·큐·R1 바인딩 둘 되돌아옴 | SD-14, ARCH §6 D-15 |
| 50 | 접속값 누락 | `prod` 프로파일에서 `RABBITMQ_ADDRESSES` 없음 / `RABBITMQ_PASSWORD` 빈 값 | 기동 실패(원인에 `RABBITMQ_ADDRESSES`) / 기동 실패(원인에 `spring.rabbitmq.password`) | SD-14 |
| 51 | 인증 실패 | 붙은 뒤 앱 계정 비밀번호를 바꾸고 그 계정 연결을 끊은 채 7초(소비·발행 끊김 유지) → 비밀번호 되돌림 / 기동 때 비밀번호 틀림 | 소비 셋 실행·소비자 있음, 발행 연결, R1 바인딩 둘 복구, 다른 서버의 회수 명령 수신, INFO `bridge.consumer.restarted` / `ACCESS_REFUSED`로 기동 실패 | SD-14 |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 엔티티/필드: 저장소 없음(DB·Redis 미사용). 서버 메모리 상태만.
  - 방 상태(`roomId` → 참조 수 · 확인한 연결 세대 · 풀기 대기 · 방 잠금) — 재바인드의 원천. 참조 수·확인 여부는 맵 원소 단위 원자 갱신(`ConcurrentHashMap.compute`)으로만 바꾼다. 참조가 0이고 풀기가 끝나면 원자 갱신 안에서 지우고, 지워진 상태를 잡은 `acquire`는 새 상태로 다시 시작한다(참조를 잃지 않는다).
  - 연결 상태 — 소비(연결·끊김), 발행(연결·끊김·차단), 연결 세대(소비 연결이 생기거나 닫힐 때마다 +1). 둘 다 끊김에서 시작한다.
- 상태 전이: 방은 없음 → 미확인(참조 ≥ 1) → 확인(현 세대 바인드 확인) → 세대가 바뀌면 미확인 → 참조 0이면 미확인 표시 뒤 풀기(잠금을 못 잡으면 풀기 대기) → 없음. 연결 전이는 §2 「연결 상태와 재연결」.
- 트랜잭션 경계: 해당 없음 — 트랜잭션 채널을 쓰지 않는다. 바인드 두 개는 원자가 아니고, 한쪽만 된 방은 미확인으로 남아 멱등 재바인드가 맞춘다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- 선행
  - connection(FDH-221) — 포트 `RoomBinding`·`ControlPublisher`·`RoomEndedEnvelope`, `ControlCommandHandler`, `LocalSessionAudit`의 즉시 실행 진입점, instanceId(`cw-` + 16진 12자), `ChatDelivery`(`flushRoom(roomId)` — 기본은 할 일 없음)·`PassThroughChatDelivery`, `LocalRoomEventBus`·`LocalControlPublisher`·로컬 `RoomBinding`, 내장 브로커 송신 순서 유지와 `brokerChannel` 동기 유지. connection 머지 뒤 착수한다.
  - room-core(FDH-222) — `RoomEventBus`, ID 생성기, 구조화 로그, `testFixtures`, 종료 단계·헬스 행.
- 대체와 교체 지점
  - room-close 전: END 경로는 테스트가 `publishEnd`를 직접 부른다. 교체 = room-close의 `RoomEnded` 리스너.
  - 강퇴(FDH-228) 전: `SessionControl.revoke`를 직접 부른다. 교체 = 강퇴 API 통합 케이스.
  - infra 전: Testcontainers RabbitMQ, 로컬 실행은 도커 `rabbitmq:4.3` 또는 `stub`. 교체 = infra 2단계가 넣는 qa·prod 환경 변수(§3.4). 그동안은 「단독 검증 완료」(계약 9-1).
  - C의 `ChatDelivery` 구현 전: `PassThroughChatDelivery`. 교체 = C PR의 빈 — `deliver`는 바로 돌아가고 스레드 안전해야 한다(계약 5-1). 묶어 보내는 구현은 `flushRoom`에서 쌓아 둔 그 방 원소를 곧바로 보내고, 주기 비우기가 그 방을 보내던 중이면 끝나기를 기다린다.
- 다른 작업에 기대는 것: infra(FDH-268)의 엔진 4.3·앱 사용자 권한·vhost·시크릿과 2단계의 §3.4 환경 변수·시크릿 주입, 팀원 배포 작업의 `stopTimeout` 90초, presence(FDH-223)의 정지 단계 배치(§3.5).
- B·C: 공용 픽스처에 RabbitMQ가 들어가 모든 통합 테스트가 브로커 컨테이너를 쓴다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 의존성(amqp 스타터·Testcontainers RabbitMQ·Toxiproxy), `testFixtures` 싱글턴에 `RabbitMQContainer` 가산  (→ARCH §11)
- [ ] 2. 설정 §3.4와 `yris.bridge.*` 속성 클래스  (→SD-14)
- [ ] 3. 브로커 자원 빈 §3.2·연결 이름 전략·세 컨테이너  (→계약 5-2)
- [ ] ✅ 체크포인트: 케이스 41·42·43·46 통과
- [ ] 4. `RabbitRoomEventBus` — 봉투·대기열·발행 스레드·실패 사유 집계  (→FR-3, 계약 5-1)
- [ ] 5. `BridgeListener` 실시간 — 검증·클라이언트 봉투·내장 브로커 송신·`ChatDelivery`·지연 지표, 폐기 큐 집계  (→FR-3, FR-5)
- [ ] ✅ 체크포인트: 케이스 1~11·10a, 32·33·36·37(실시간 몫) 통과
- [ ] 6. `RabbitRoomBinding` — 방 상태 원자 갱신·방 잠금 `tryLock`·`BindStatus`·바인드·풀기·풀기 대기·1초 재시도·감사 호출  (→FR-3, 계약 1-4·5-2)
- [ ] ✅ 체크포인트: 케이스 12~17b 통과
- [ ] 7. `RabbitControlPublisher` — 제어 실행기·150ms 확인·상태별 즉시 실패  (→FR-9, ARCH §6 D-9)
- [ ] 8. `BridgeListener` 제어 — 검증·자기 REVOKE 건너뛰기·집행기 호출  (→FR-8, FR-9)
- [ ] ✅ 체크포인트: 케이스 22~31, 34·35, 37(제어 몫) 통과
- [ ] 9. `BridgeConnectionState` — 수명 리스너·차단 사건·재연결 흐름·소비자 재시작·스스로 멈춘 소비 컨테이너 다시 켜기·발행 연결 다시 열기  (→SD-14, ARCH §6 D-15)
- [ ] ✅ 체크포인트: 케이스 18~21, 38·39, 44·45, 47~51 통과
- [ ] 10. `BridgeLifecycle` 종료 단계·발행 대기열 소멸 때 비우기  (→NFR-2, SD-10)
- [ ] 11. 로컬 구현 셋을 `@Profile("stub")`로, Rabbit 빈을 `@Profile("!stub")`로 옮기고 가짜 빈 주석 갱신  (→계약 9-1)
- [ ] ✅ 체크포인트: 케이스 40·41과 252·253 기존 통합 테스트 전부가 실제 브리지로 통과

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 없는 바인딩 풀기도 성공한다(바인드·풀기 모두 멱등).
- 풀기 실패 → WARN `bridge.bind.failed`, 방 상태는 지운다. 남은 바인딩은 구독자 없는 방의 메시지를 받을 뿐이고 다음 `acquire`가 멱등으로 재사용한다.
- 바인드가 `NOT_FOUND`(큐 없음)면 재시도 전에 자원을 다시 선언한다.
- 채널 상한에 닿아 대기를 넘기면(`AmqpTimeoutException`) 바인드는 `UNCONFIRMED`·1초 재시도, 제어 발행은 `ControlPublishException`(`result=error`)이다. 발행 연결은 쓰는 스레드가 5개라 평소에는 닿지 않는다.
- 참조가 없는 방의 `release` → 무동작 + WARN(connection의 짝 보장 위반 신호).
- 서버 간 시계 차이는 `lag`에 섞인다. 음수는 0으로 기록한다.
- 폐기 큐 자체가 넘치면 `dropped`가 적게 센다(받아들인다).
- 발행 스레드가 죽으면 → 다시 띄우고 ERROR 한 줄(대기열 항목은 유지).
- 앱 기동 때 소비 컨테이너 시작은 소비자가 붙을 때까지 기다리고(컨테이너당 스프링 기본값 60초), 세 컨테이너가 차례로 기다려 최대 약 3분이다(실측 160초 — 브로커 무응답·9초 지연). 헬스 유예 300초 안이지만 앱 부팅 시간과 합친 여유가 좁다.
- 응답이 10초를 넘기면서 하트비트는 오가는 브로커에서는 스프링 소비 컨테이너·선언 경로에 열다 만 채널이 남을 수 있다(방 바인딩 경로는 닫는다). 연결이 끊길 때 함께 사라진다.
- 늦게 끝난 바인드가 그사이 풀린 방의 바인딩을 남길 수 있다 — 구독자 없는 방의 메시지를 받을 뿐이고 다음 재연결 때 사라진다.
- 끊긴 동안 스프링 컨테이너가 5초마다 WARN을 남긴다. 정본 신호는 `bridge.disconnected` 한 줄이다.
- 선언이 거부되는 동안 유지 스레드의 재선언이 연결 전체 응답 대기(10초)에 걸려 발행 연결 다시 열기가 약 12초 밀린다.
