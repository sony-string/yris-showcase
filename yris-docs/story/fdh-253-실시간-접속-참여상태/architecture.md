# Architecture: 같이보기 실시간 접속·참여 상태

| 항목 | 값 |
|---|---|
| 문서 ID | ARCH-FDH-253 |
| 목적 | cowatch-api에 인증된 실시간 연결을 세우고, 접속 판단·시청자 수·참여자 목록·방장 위임·방 자동 종료·강퇴 집행을 서버 여러 대에서 어떻게 만들지 확정 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-253 (`prd.md`, Approved) · ARCH-FDH-252 (Approved) |
| 후행 문서 | SPEC-FDH-253-connection · -presence · -host-grace · -room-close · -bridge · -infra (§11) |
| 상태 | Approved |
| 최종 수정일 | 2026-10-07 |

> **BE·인프라 ARCH · FE·AI 해당 없음.** 표기 — `D-n`(수식 없으면 이 문서 §6) · `decisions.md D-n`(전역) · `C-n`=`constraints.md` · `SD-n`=이 스토리 [decision.md](./decision.md) · 「252 D-n」·「252 §n」=[ARCH-FDH-252](../fdh-252-방-생성-입장-권한/architecture.md) · 「252 SD-n」=[FDH-252 장부](../fdh-252-방-생성-입장-권한/decision.md) · 「room-core」·「로비 SPEC」·「강퇴 SPEC」=252의 SPEC FDH-222·227·228 · `FR/US/NFR/SC-n`=PRD-FDH-253 · 「계약 n-m」=[같이보기 공통 인터페이스 계약](../../context/cowatch/interface-contract.html)의 절 · 「결정록」=같이보기 실시간 설계 결정록(사용자 확정 아티팩트 — PRD §8 가정).

🔬 **코드·문서 실측** — 전제 8건

1. **cowatch-api는 아직 템플릿**이다(Boot 4.1·Java 25, WebSocket·AMQP·Redis 의존성 없음). 패키지 개명과 공통 기반은 room-core가 깐다. WebSocket 선례는 머지하지 않는 부하 실험 브랜치(FDH-237) 하나이고, Boot 4.1에서 내장 브로커 + 하트비트 + `TaskScheduler` 구성이 동작했다
2. **스프링 하트비트 판정**(`SimpleBrokerMessageHandler` 소스): 수신 판정 = max(클라, 서버) × 3 = 30초, 검사 주기 10초라 실제 감지는 30~40초다. 넘으면 ERROR 뒤 1002로 닫는다. 클라이언트가 0을 보내면 감지가 꺼지므로 `heartbeat-required` 거부는 인터셉터가 직접 해야 한다
3. **Amazon MQ for RabbitMQ는 AMQP 0-9-1·1.0·JMS만** 지원하고 STOMP·Web-STOMP 플러그인이 없다(AWS 문서). 스프링 STOMP 브로커 릴레이도, 클라이언트 직결도 불가능하다. `mq.t3.micro`는 신규 생성이 막혔고 2026-10-01 지원 종료, `mq.m7g.medium`은 AWS 분류 Evaluation·노드당 연결 최대 300(RabbitMQ 4.x 기본 한도 100)·단일 인스턴스 EBS 200GB다
4. **인프라**(`yris-infra` develop): ALB 유휴 60초·스티키 없음(WebSocket은 101을 준 대상에 고정 — AWS 문서) · 등록 해제 지연 30초 하드코딩 · 팀원 cowatch 서버 배포 작업이 cowatch에 `stopTimeout` 90초·오토스케일 서비스용 블록(`ignore_changes`에 `desired_count` — core·admin 블록은 그대로)·태스크 역할 `cloudwatch:PutMetricData`(네임스페이스 조건)를 넣었다(core·admin은 `stopTimeout` 미설정 → Fargate 기본 30초) · 지표는 Datadog 사이드카
5. **ECS 종료 순서**(AWS 문서): DEACTIVATING(대상 그룹 등록 해제 — 지연이 끝날 때까지 대기) → STOPPING(SIGTERM → `stopTimeout` → SIGKILL). 지연이 끝날 때 ALB가 남은 WebSocket을 닫는지는 문서에 없다(§7)
6. **공유 Redis**는 단일 노드, 파라미터 그룹 기본 축출 정책 `volatile-lru` — TTL이 붙은 키만 축출 대상이다
7. **252 접점의 현실**: 종료 스크립트는 A의 방 키 넷만 지운다 · `LobbyViewerCount.update`는 절대값 `ZADD XX` · `RoomRestorer`는 사건을 내지 않는다 · 동기 리스너 예외는 발행자에게 가지 않는다 · 252 대조의 `end` 재호출은 요약이 남은 끝난 방에만 · `changeHost`는 반환값·기대 방장 인자가 없다 · 252·253 키 이름은 겹치지 않는다
8. **스프링 단순 브로커의 구독 지우기**(spring-messaging 7.0.8): `SimpleBrokerMessageHandler.getSubscriptionRegistry()`가 공개이고, 메시지 타입 UNSUBSCRIBE + 세션 id + 구독 id를 담은 메시지로 `unregisterSubscription`을 부르면 서버가 구독 하나를 지운다(빈 선언 타입이 상위 클래스라 캐스팅 필요) — 연결을 닫지 않고 한 방 구독만 거둘 수 있다. 단 단순 브로커의 구독 등록은 인터셉터(`preSend`)가 끝난 뒤 인바운드 실행기에서 따로 돈다. Tomcat은 연결마다 텍스트 메시지 버퍼(기본 8,192자)를 미리 잡고 넘는 메시지는 1009로 닫으며, 스프링 STOMP 상한(기본 64KB)을 넘는 프레임은 ERROR 뒤 1002로 닫힌다

## 1. 개요 & 설계 원칙

각 cowatch 서버가 STOMP 연결을 받아 내장 브로커로 자기 접속자에게 뿌리고, 서버 사이는 RabbitMQ 토픽 브리지로 잇는다. 연결은 CONNECT 때 core 토큰으로 한 번 식별하고, 한 연결이 방을 5개까지 구독한다. 강퇴·종료는 연결을 닫지 않고 그 방 구독만 거둔다(D-17). 접속 상태는 새 `presence` 도메인이 Redis에 연결 단위로 올리고, 방장 유예·빈 방 마감은 Redis 정렬 집합의 1초 스윕이 처리한다. 방·방장·종료의 정본은 252다(§5.2).

**핵심 원칙**
- **접속의 원천은 서버의 로컬 세션 표, Redis는 공유 사본** — 서버가 죽으면 생존 집합으로 치우고(D-5), Redis가 비면 로컬 표로 다시 채운다(D-6)
- **판정은 Lua 한 번** — 연결 추가·제거가 연결 수·타이머 등록·취소를 한 스크립트로 끝낸다(D-4)
- **타이머는 저장소에, 실행은 아무 서버나** — 정렬 집합 + 1초 스윕 + 방 잠금 + 재확인(보류 해소·확인 발행 포함), 서버 메모리 타이머 없음(D-4·D-8)
- **순서가 필요한 것은 한 메시지로, 유실되면 안 되는 것은 제어 큐로, 그래도 놓친 것은 로컬 감사로** — 강퇴 회수와 종료 알림(D-9·D-10·D-15)
- **거두는 단위는 (연결, 방)** — 강퇴·종료·감사·재확인이 한 곳에서 그 방 구독만 거두고 연결은 남긴다(D-17)
- **252는 포트로만** — 253에 필요한 252 변경은 가산으로 한정한다(§11 252 접점)

## 2. 기술 제약 & 목표

| 항목 | 값 |
|---|---|
| 성능 목표 | 강퇴·종료·방장 변경이 1초 안에 모든 서버·연결에 적용(SD-7). 놓친 제어 메시지는 감사 주기가 상한(SD-7 예외·D-15). 강퇴 응답 p95 300ms(D-9). 시청자 수 이벤트는 방당 2초 1회(계약 4-4) |
| 제약 | 연결 단위 로그 없음(SD-8) · IP·클라이언트 정보·토큰은 A 소유 로그·APM 태그에서 마스킹(C-4, SD-13) · 열린 방의 접속 키에 TTL 없음(축출 회피, 252 D-11과 같은 원리) · 서비스 간 FK 없음 · 서버 보호 상한 — 연결당 방 [비공개] · 서버별 사용자 연결 [비공개] · 연결당 수신 프레임 초당 [비공개](순간 [비공개])(D-16) |
| 규모 | 동시 LIVE 방 ≤ 300(252 §2) · 태스크당 연결 상한은 🔴 SD-11(값은 부하 실험 FDH-237 뒤, 연결 압축 메모리 1,000연결당 약 +176MB — C 9/21 실측 — 도 재료) · 브리지 연결은 서버당 2개(발행·소비) |
| 처리 모드 | 온라인 실시간(STOMP) + 1초 타이머 스윕 + 5초 서버 생존 갱신 + 로컬 세션 감사 + 1분 대조 + 비동기 기록 |
| 비용 목표 | AI 호출 없음. 브로커 요금은 D-13 |

## 3. 시스템 구조 & 컴포넌트

### Frontend
해당 없음 — 확장의 연결·재접속 정책·참여자 목록·강퇴 메뉴와 안내 표시는 B·C 소관이다. 이 문서는 그들이 쓰는 계약 표면만 정한다(§5).

### Backend — `yris-cowatch-api`

패키지 `com.yris.cowatch`, 단일 모듈 + 도메인 패키지 3레이어(`decisions.md D-16`). 도메인 간 참조는 service와 `dto.interdomain`만(`backend/backend-module.md` 룰 5).

- **`common.realtime`** — 계약 1-4가 「A의 한 클래스」로 정한 STOMP 기반
  - `WebSocketConfig`
    - `/ws`(SockJS 없음) · Origin 허용 목록(계약 1-5, `stub`은 전부 허용 — 계약 9-1) · 내장 브로커 `/topic`·`/queue`
    - 하트비트 10000,10000 + 전용 `TaskScheduler` · 스프링 첫 메시지 대기(`timeToFirstMessage`)는 기본 60초로 두고, CONNECT 대기 10초는 connection의 자체 검사가 맡는다(인증 전 소켓도 상한을 차지한다. 스프링 검사는 닫을 때 연결 단위 INFO 로그를 남겨 SD-8과 어긋난다) · 연결 압축 permessage-deflate 협상(계약 7-1)
    - 메시지 크기 상한은 스프링 STOMP 상한을 8KB(8,192바이트)로 내려 명시하고 컨테이너 텍스트 버퍼(기본 8,192자)는 그대로 둔다 — 버퍼는 연결마다 잡혀 키우면 연결 수만큼 메모리가 는다. 넘는 프레임은 연결이 닫힌다(대개 ERROR 뒤 1002, 아주 크면 1009 — 실측 8). 채팅은 이 상한과 200자 검증에 기댄다
    - 순서 — 같은 세션의 수신은 받은 순서대로(`preserveReceiveOrder`), 송신도 세션별 순서 유지(`setPreservePublishOrder`), `brokerChannel`은 실행기 없이 동기(종료 방송 뒤 구독 거두기 순서)
    - `clientInboundChannel`·`clientOutboundChannel` 실행기 크기와 송신 버퍼·시간 상한도 기본값에 기대지 않고 명시(값 SPEC — 부하 실험)
    - 핸드셰이크 인터셉터가 `clientIp`·`userAgent`를, CONNECT 인터셉터가 `x-client`를 세션 속성에 넣는다
  - STOMP 유틸 — `StompFrames`·`Destinations`·`ConnectionInfo`·`StompErrors`·`InterceptorOrder`(계약 1-4·1-5·2-2가 이름을 정했다). `StompErrors`는 SEND 거부 통지에 프레임의 `x-request-id`를 `requestId`로 돌려준다(계약 1-3)
  - `ConnectAuthInterceptor`(AUTH 0) — 252 `common.security`의 토큰 검증기를 그대로 부른다(252 D-13). 하트비트 0 거부, Principal = userId. 수락 때 이 서버의 같은 사용자 연결이 [비공개]개를 넘으면 가장 오래된 연결을 1008로 닫는다(D-16)
  - `FrameRateInterceptor`(RATE_LIMIT 50) — 연결마다 메모리 토큰 버킷으로 수신 프레임을 센다. 넘친 프레임은 버리고 통지, 오래가거나 극단 속도면 1008로 닫는다(D-16). ACCESS가 버리는 프레임도 세도록 ACCESS 앞에 둔다. 하트비트도 수신 속도 한도에 센다 — 넘치면 통지 없이 버리고 지속·극단 넘침은 1008. 협상된 클라이언트 송신 간격은 10초라 정상 클라이언트는 닿지 않는다. 세지 않으면 쉼 없이 보낸 하트비트가 공용 수신 실행기에 쌓여 같은 서버의 다른 연결까지 늦추므로, 수신 실행기에 넣기 전(`preSend`)에 판정한다. 스프링은 인바운드 인터셉터를 `@Order`로 정렬하지 않으므로 `WebSocketConfig`가 인터셉터 빈을 순번대로 받아 그 순서로 등록한다
  - `RoomAccessInterceptor`(ACCESS 100) — 목적지 규칙·연결당 방 [비공개]개(D-16)
    - SUBSCRIBE는 `requireMember` → 로컬 표 등록 → `RoomBinding.acquire` → 세션 수명 훅(presence (연결, 방) 추가) → `requireMember` 재확인 순서로 동기 호출한다. 단순 브로커가 그 구독을 등록한 뒤(`afterMessageHandled`) 그 (세션, 방)이 아직 로컬 표에 있는지 다시 보고, 없으면 — 등록 전에 강퇴·종료로 거둬졌다 — 그 구독을 곧바로 지우고 RECEIPT를 보내지 않는다. 있으면 `receipt` 헤더가 있을 때 RECEIPT를 보낸다(전송 전 단계에서 보내면 등록보다 앞선다 — 계약 1-4)
    - 재확인이 실패하면 되돌리고 강퇴·비참여는 거절 통지, 끝난 방·없는 방은 그 세션 개인 큐로 `room.ended`를 보낸다 — 연결은 닫지 않는다. 브로커가 끊겼거나 바인딩 확인이 1초 안에 오지 않으면 확인 없이 수락하고 RECEIPT도 보낸다(D-15)
    - SUBSCRIBE 처리 중 순간 장애(Redis·DB 시간 초과·연결 오류 — DB 연결 풀 대기 초과 포함)가 나면 그때까지 한 것을 되돌리고 프레임을 버린다(통지 없음, 연결 유지). 서버가 그 SUBSCRIBE를 보관해 0.5·1·2·4·8초(상한 10초, 흔들림)로 인바운드 채널에 다시 넣어 같은 순서를 처음부터 돈다. 다시 넣기는 전용 소형 실행기가 한다 — 인바운드 공용 실행기에서 Redis를 기다리면 모든 방의 처리가 밀린다. 서버 전체 대기 수에 상한을 두고, 최근 Redis 실패가 있었으면 그 시도를 다음 간격으로 미룬다. (세션, 구독 id)당 대기 하나이고, 구독 해제(같은 연결 잠금 안)나 세션 종료면 취소한다. 참여 판정 결과(비참여·강퇴·끝난 방)는 재시도하지 않고 위 거절 규칙을 따른다. 그 밖 오류(스크립트·SQL 오류 등)는 재시도해도 낫지 않으므로 그 세션 `/user/queue/errors`로 `internal-error`를 보낸다(연결 유지, D-17)
    - SEND는 로컬 구독 표만 보고, 이 연결이 그 방을 구독 중이 아니면 `not-a-member`로 통지한다
  - `LocalSessionRegistry` — 이 서버의 연결 표(connectionId → userId·세션·구독 중인 방과 방별 구독 id) · 방별 색인(roomId → 연결) · 사용자별 연결 목록(D-16). 로컬 구독 표이자 제어 명령·감사·재구축·재배포 종료의 대상. 기동 때 instanceId(브리지 큐 이름과 공유)를 정하고 세션 수명 훅 포트(구독·해제·끊김 — presence가 구현)를 낸다
  - `RoomDetacher` — 한 세션의 한 방 구독을 거두는 한 곳(D-17). 순서 고정 — 로컬 표에서 짝을 원자적으로 빼며 그 방 구독 id를 얻고 → 단순 브로커에서 그 id를 해지하고(실측 8) → 알림·세션 수명 훅(접속)·바인딩 release를 부른다. 브로커 등록이 아직 안 끝난 구독은 등록 뒤 확인(위 `RoomAccessInterceptor`)이 지운다. 강퇴 회수·종료 명령·감사가 부르고, SUBSCRIBE 재확인 실패의 되돌리기도 같은 정리를 쓴다
  - `RoomBinding` 포트 — `acquire(roomId)`·`release(roomId)`는 (연결, 방) 쌍이 처음 생길 때·없어질 때마다 한 번 부른다. 서버의 방 바인딩(실시간·제어)은 참조 수 0→1에 만들어 브로커 확인까지 기다리고 1→0에 걷는다. 브로커가 끊겼거나 확인이 1초 안에 오지 않으면 그대로 반환한다(다시 묶기는 Rabbit 구현, 재연결 때 재선언). 로컬 구현은 즉시 성공, Rabbit 구현(참조 수·방 단위 직렬화)은 bridge
  - `LocalSessionAudit` — 주기와 AMQP 재연결 직후 로컬 표의 (연결, 방) 쌍을 252와 대조해 끝난 방·강퇴자 구독을 거둔다(D-15)
  - `SessionControlImpl` — 회수: 대상 사용자의 로컬 연결들에서 그 방 구독을 브로커 없이 거두고(`RoomDetacher` — `you-were-kicked`), 원격 몫은 `ControlPublisher`(D-9). 252 무동작 `SessionControl`을 대체한다
  - `ConnectionLimitFilter` — 업그레이드 단계에서 태스크 상한 초과면 503(SD-11)
  - `ConnectionDrainer` — 종료 신호 뒤 10초에 걸쳐 연결을 나눠 1012로 닫는다(SD-10). 웹 서버 정지보다 앞선 종료 단계(phase)에 둔다 — 웹 요청 마무리(≤25초) → 나눠 닫기(10초) → 브리지 소비·발행 정지 → presence 스윕·생존 갱신 정지(자기 연결 쌍 정리 포함) → 웹 서버 정지 → 252 기록 드레인(최대 28초 — 반영 회차 대기 2 + 드레인 20 + 중단된 쓰기의 보류 6) → Redis. 최악 합 약 73초(웹 25 + 나눠 닫기 12 + 브리지 2 + 접속 정리 5 + 기록 28) < `stopTimeout` 90초(SD-10)
  - 연결 수 지표 — 활성 연결 수 게이지 하나만 Micrometer CloudWatch 레지스트리로 낸다(차원은 서비스 이름만 — 평균이 곧 태스크당 값, SD-11). 이 지표를 쓰는 오토스케일은 cowatch 서버 배포 작업이 건다(§3 인프라). 앱 지표(`yris.*`)의 운영 반출은 이번 범위 밖 — 팀이 Datadog 사용량을 확인한 뒤 정한다(§7 공백)
  - 로그 마스킹 필터(SD-13) — A 소유 로그(`common`·`room`·`presence` 패키지와 A가 설정한 스프링 메시징·웹소켓 로거)에만 건다. 로그는 room-core가 켠 Boot 내장 JSON 구조화 로그이고, 필터는 필드 값과 메시지 문자열의 IP·Bearer/JWT 패턴을 치환한다(스프링 메시징 예외 문자열이 헤더·세션 속성을 통째로 싣는다). B·C 도메인 로그는 각자 가린다
- **`common.event` 구현** — 252가 정의한 `RoomEventBus`, 253의 `ControlPublisher`, 계약 5-1의 `ChatDelivery`
  - `ChatDelivery` 인터페이스와 기본 빈 `PassThroughChatDelivery` — 받는 즉시 원소 1개짜리 배열로 `/topic/rooms/{id}/chat`에 보낸다. C가 자기 구현(방별 100ms 묶음)으로 교체한다(계약 5-1·9-1). 브리지·`LocalRoomEventBus`가 `chat` 원소마다 부르고, 예외는 잡아 지표로 남긴 뒤 다음으로 넘어간다. A 지표는 `deliver` 호출까지다
  - 기본 빈 `LocalRoomEventBus`(내장 브로커로 전달, 되받기 포함, `chat`은 `ChatDelivery`로 — 계약 9-1)·`LocalControlPublisher`(로컬 표에만 집행) — bridge가 아래 구현을 넣으며 `stub` 프로파일 빈으로 옮긴다
  - `RabbitRoomEventBus` — 계약 5-1(발행·소비 연결 분리 — 브로커가 발행을 막아도 제어 소비는 돈다)
  - `RabbitControlPublisher` — `control.room.{roomId}` 발행, 확인을 켠 전용 채널에서 발행 확인 대기(D-9)
  - `BridgeListener` — 실시간 큐 → 로컬 내장 브로커(`chat`은 봉투를 벗긴 원소를 `ChatDelivery`로), 제어 큐 → 명령 집행(`RoomDetacher`로 강퇴·종료 구독 거두기). `RoomBinding`의 Rabbit 구현을 겸한다(자기 접속자가 있는 방만 바인딩). AMQP 재연결·소비자 재시작 때 재선언 뒤 감사를 곧바로 돌린다(계약 5-2). 브로커 상태는 헬스에 넣지 않는다 — 브로커가 멈춰도 ALB 헬스체크가 태스크를 교체하지 않게(SD-14). Redis·DB 헬스도 ALB 헬스에서 뺀다(room-core §3.6) — 모든 태스크에 똑같이 걸려 교체해도 낫지 않고 웹소켓만 끊긴다
- **`presence`** (새 도메인)
  - `service.PresenceService` — 세션 수명 훅에서 연결 추가·제거 Lua를 부른다. (연결, 방) 쌍 기준 멱등 — 추가는 그 연결이 그 방 목적지를 처음 구독할 때 한 번, 제거는 연결 종료(그 연결의 모든 방)·그 방 목적지 구독이 모두 풀릴 때·그 방 구독을 거둘 때(D-17). 모르는 쌍·지워진 방이면 제거는 무동작(음수 없음). 순간 장애로 실패한 추가·제거만 메모리 재시도 목록으로 다시 부른다. 목록이 넘치면 전부 지우지 않고 Redis 자기 색인과 로컬 표의 차이만 맞춘다(생존 원소 유지, §7)
  - `service.TimerSweeper` — 1초마다 마감이 지난 원소(`grace`·`empty`·`vc`·`stale`)를 꺼내 방 잠금 → 재확인 → 처리. 유예 만료·보류 해소는 위임 처리기 포트(host-grace 구현), 빈 방은 빈 방 처리기 포트(room-close 구현 — `end(EMPTY_TIMEOUT)`), `vc`는 확인 발행(D-8), `stale`은 낡은 유예 복구 — 교체는 반영됐는데 기록·방장 변경 사건이 빠진 위임을 복구 표시로 위임 처리기 포트가 잇는다. 실패는 원소를 남겨 재시도, 죽은 서버 정리도 같은 스윕(D-5)
  - `service.InstanceHeartbeat` — 5초 생존 갱신과 재구축 계기(D-5·D-6). 종료 때는 정지 표시로 접속 추가를 막고 재구축 실행기를 먼저 멈춘 뒤 자기 쌍을 정리한다(D-5)
  - `service.PresenceReconciler` — 1분 대조(D-7)
  - `service.ViewerCountPublisher` — 2초 잠금을 잡은 서버가 목록 변화분 Lua 결과로 방 이벤트(시청자 수 + 변화분)와 로비 포트를 함께 낸다(D-8·SD-9)
  - 조회 포트 — `common.presence.PresenceQuery`(B·C 계약, 계약 3-5)는 이 방의 접속 중 사용자·시청자 수·특정 사용자의 접속 여부를 답한다(B는 방장 부재를 이것으로 알고, 부재·복귀 사건은 내지 않는다 — SD-3). `common.presence.MemberListReader`(A 내부)는 스냅샷의 참여자 목록(발행 집합 + 목록 버전, 닉네임은 `DisplayNameResolver` — SD-9)을 준다. 구현은 presence에 두어 room과 presence가 서로 기대지 않는다. 방장은 `RoomAccess`(252)가 답한다
  - `service.HostDelegation`(host-grace) — 위임 처리기. 보류 해소 대상, 없으면 입장 순서 zset(252 §4.2) 오름차순의 접속 중 사용자(같은 점수는 무작위)에서 다른 열린 방의 방장을 252 포트 한 번으로 가려 맨 뒤로 미루고(D-19), 유예 시작 때 방장 버전을 기대값으로 앞쪽 후보는 `changeHostUnlessHostingElsewhere`, 맨 뒤 후보는 `changeHost`로 넘긴다. `not-a-member`면 다음 후보, `HOST_ELSEWHERE`(그 사이 다른 방 방장이 됨)면 그를 맨 뒤로, `room-ended`면 중단. 접속 후보가 없으면 `NO_CANDIDATE`를 돌려준다(보류 Lua는 presence 스윕이 부른다 — SD-3). 위임 직후 같은 잠금 안에서 새 방장의 연결이 0이면 유예를 건다(Redis 반영 전 끊김 대비)
  - 수명 사건 리스너(슬라이스별 클래스, 소유는 §11) — `RoomCreated`(빈 방 타이머·목록 버전 0) · `HostChanged`(`room.host-changed` 방송 — 방송 직전 Lua가 마지막으로 방송한 방장 버전보다 클 때만 통과시켜 서버가 여럿이어도 한 번, 닉네임은 `DisplayNameResolver` · 확인 발행 예약 · presence 리스너의 `ensure-timers` — 대체 `/host` 경로 대비) · `RoomEnded`(종료 제어 메시지 발행·253 키 삭제) · `EpisodeCompleted`(D-11). 재발행에 멱등
  - `repository` — `PresenceRedisRepository`(키·Lua — §4.2), `HostHandoverRepository`(JdbcClient — room-core 선례, §4.1)
- **252 room 도메인에 더하는 것**(253 PR) — 1분 대조가 쓸 조회 둘(RDS `status=LIVE` 방 ID — 부분 인덱스 `idx_room_live`, ID 목록의 상태)과 스냅샷의 `members`·`memberVersion`(`me`와 같은 조건, `MemberListReader`로 채운다)·열린 방 `viewerCount`(`PresenceQuery`의 응답 시점 값). 252 브랜치 반영분은 §11

### 서버 스레드 구성 — 벌크헤드 (`yris-cowatch-api`, 252·253·C 공통)

- **막힐 수 있는 의존과 주기 작업은 저마다 작은 전용 풀을 갖는다**(벌크헤드 — 배의 격벽처럼 칸을 나눈다). 브로커·DB·Redis·core 중 하나가 느려져도 그 의존의 풀만 차고, 요청·STOMP 수신·하트비트 스레드는 끌려가지 않게 하려는 것이다
- **Tomcat 요청 스레드(200)는 REST와 WebSocket 입출력이 나눠 쓴다** — 받은 STOMP 프레임 읽기와 세션별 비동기 송신의 완료 알림도 이 풀에서 돈다. 수신 인터셉터(CONNECT 토큰 검증·수신 속도·구독 판정)도 그 세션에 처리 중인 프레임이 없으면 프레임을 받은 이 스레드에서 바로 돈다(수신 순서 보존 장치가 줄이 비었으면 곧장 넘긴다). 그래서 SUBSCRIBE 첫 시도의 참여 확인·바인드 대기도 이 풀을 쓴다. REST가 풀을 다 차지하면 실시간 수신·송신이 함께 멈추므로(송신이 10초 넘게 멈추면 읽기가 멀쩡한 소켓도 4500으로 닫힌다), REST 동시 처리를 150으로 묶어 50을 실시간 몫으로 남긴다. 넘친 REST는 기다리지 않고 503 `server-busy`로 곧바로 돌려준다. WebSocket 연결 요청과 헬스 확인은 세지 않는다(D-18). 이 상한은 REST가 실시간 몫을 먹는 쪽만 막는다 — 재접속이 몰린 채 Redis·바인드가 느려 SUBSCRIBE 판정이 이 풀을 채우는 반대쪽은 막지 않는다
- 요청(Tomcat)·STOMP 수신·수명 스레드는 의존을 SPEC 마감보다 오래 기다리지 않는다 — Redis 명령 500ms, DB 연결 대기 3초·쿼리 2초(응답 없는 DB는 소켓 읽기 5초), 제어 발행 확인 150ms, 바인드 900ms, core 호출 300ms. 브로커 왕복은 직접 하지 않고 전용 스레드에 맡긴 뒤 마감까지만 기다린다
- 풀 크기는 사용자·연결 수와 무관한 고정값이고, 풀마다 이름 접두와 대기열 상한이 있다. 넘치면 받지 않는다 — 버리고 지표·WARN을 남기거나(빠진 일은 감사·대조·스윕이 거둔다), 호출자에게 곧바로 실패를 돌리거나(제어 발행·바인드), 보류 목록으로 옮긴다(기록). 대기열 상한이 없는 곳은 쌓이는 양이 다른 데서 막힌다 — STOMP 채널 실행기는 연결당 수신 속도·송신 버퍼 상한, 닫기는 연결당 한 건, 재구축은 요청을 하나로 합침, 단일 스레드 주기 작업은 고정 주기 작업만 올린다
- 실행기는 빈으로 두지 않고 소유 빈 안에 둔다. 주기 작업과 대기열 풀은 `SmartLifecycle` 빈이 `start()`에서 만들고 `stop()`에서 닫고, 빈 소멸 때까지 받아야 하는 쪽(STOMP 하트비트, 브리지 발행·제어·바인드, 채팅)은 빈을 만들 때 만들어 빈 소멸 때 닫는다. STOMP 채널 실행기(`realtime-inbound-`·`realtime-outbound-`)는 설정 빈이 만들지만 스프링 STOMP 설정이 빈으로 등록해 수명 단계 0의 일시 정지 대상이 된다 — 다만 컨텍스트 닫기 사건이 먼저 종료 표시를 해 그 일시 정지는 작업을 막지 않으므로(엄격한 조기 종료는 끔) 받는 일은 빈 소멸 때까지 이어진다. `@Scheduled`·`@Async`와 실행기·스케줄러 빈은 ArchUnit이 막는다 — 실행기 빈이 생기면 Boot 기본 실행기가 물러나고, 브로커를 켠 뒤의 `@Scheduled`는 스프링 STOMP가 만든 `MessageBroker-` 스케줄러로 가 주기 작업이 한 스케줄러에 섞인다
- 범용 공용 풀은 일부러 두지 않는다 — 나눠 쓰면 DB 장애 때 주기 작업이 하트비트·생존 갱신을 밀어내 멀쩡한 연결이 끊기거나 살아 있는 서버가 죽은 것으로 판정된다

| 스레드(이름 접두) | 수 · 대기열 | 격리하는 것 · 하는 일 | 소유 |
|---|---|---|---|
| `realtime-heartbeat-` | 1 | STOMP 하트비트만 | connection |
| `realtime-inbound-` · `realtime-outbound-` | 16 · 8 | STOMP 수신 처리(핸들러 실행·단순 브로커 구독 등록과 RECEIPT, 같은 세션에 밀려 있던 다음 프레임의 인터셉터·구독 판정 — 줄이 비었을 때의 인터셉터는 Tomcat 요청 스레드에서 돈다) · 송신 프레임을 세션별 대기열에 넣기. 실제 쓰기는 세션별 비동기 쓰기다 — 스레드를 두지 않고 세션마다 진행 중 쓰기 하나, 아직 보내기 시작하지 않은 양 256KB·쓰기 하나 10초를 넘으면 4500. 스프링 STOMP 설정이 빈으로 등록하지만 닫기 때 단계 0의 일시 정지는 작업을 막지 않아 빈 소멸 때까지 돈다 | connection |
| `realtime-timer` | 1 | CONNECT 시간 초과·재시도 예약·나눠 닫기 묶음. 기다리는 일은 넘긴다 | connection |
| `realtime-subscribe-retry-` | 2 · 100 | Redis·DB 순간 장애 때 SUBSCRIBE 재투입 — 수신 실행기가 Redis를 기다리지 않게 | connection |
| `realtime-audit` | 1 | 10초 로컬 세션 감사(Redis) | connection |
| `realtime-close-` | 4 | 막힌 소켓 닫기(최대 20초)를 처리 스레드와 분리. 연결당 한 건 | connection |
| `presence-sweep` | 1 | 1초 타이머 스윕. 위임·빈 방 처리기가 이 스레드에서 돈다 | presence |
| `presence-heartbeat` | 1 | 5초 생존 갱신 — 스윕이 처리기에 묶여도 밀리지 않게 | presence |
| `presence-rebuild` | 1(요청은 하나로 합침) | Redis 재구축·재동기화(방 조회로 DB·core도 부른다) | presence |
| `presence-publish-` | 2 · 1,000 | 시청자 수·목록 변화분 발행(닉네임 조회 포함) | presence |
| `presence-host-broadcast` | 1 · 1,000 | 방장 변경 방송 — 닉네임 조회(최대 300ms)를 스윕 밖으로 | host-grace |
| `room-close-` | 2 · 1,000 | 종료 알림·키 청소·회차 완료 재시도 | room-close |
| `presence-reconcile` | 1 | 1분 빈 방·끝난 방 대조(DB·Redis) | room-close |
| `bridge-publish` | 1 · 10,000(5초 넘으면 버림) | 실시간 발행 — 발행자는 넣고 곧바로 돌아간다 | bridge |
| `bridge-control-` · `bridge-bind-` | 4 · 64 · 4 · 64 | 제어 발행 확인 · 방 바인드 — 호출자는 150ms · 900ms까지만 기다린다 | bridge |
| `bridge-maintenance` | 1 | 재연결·재바인드·발행 연결 다시 열기 | bridge |
| `bridge-consume-realtime-`·`-control-`·`-dropped-` | 각 1 | 소비 컨테이너 — 제어가 실시간 적체 뒤에 서지 않게 따로 | bridge |
| `room-record-` | 2 · 1,000(한가하면 0) | 참여·강퇴·위임 기록 — DB 연결을 둘 넘게 쓰지 않게. 거절되면 보류 목록으로 | room-core |
| `room-record-flush` | 1 | 30초 보류 반영 | room-core |
| `lobby-reconcile` · `lobby-projection` | 1 · 1(대기열 1,000) | 30초 로비 대조 · 요약 투영 | lobby |
| `chat-` · `chat-batch` | 8 · 1,000 · 1 | 저장 뒤 닉네임 조회·방송(STOMP 수신과 분리) · 100ms 묶음 전송 | C 채팅(FDH-237) |
| `sync-sweep` · `sync-host-changed` | 1 · 1 · 1,000 | 1초 재생 상태 스윕(러닝타임 처리의 작품 조회 포함) · 방장 변경 처리(넘치면 버림) | B 싱크(FDH-233) |
| 프레임워크 | Tomcat 요청 최대 200(REST 동시 처리 150 — 나머지는 WebSocket 수신·수신 인터셉터·송신 완료 알림 몫, D-18) · Hikari 연결 10 · Lettuce I/O·계산 스레드(각 vCPU 수, 최소 2) · AMQP 클라이언트(발행·소비 연결마다 수신 루프 1·하트비트 1·배달 풀 `pool-N-thread-M` vCPU 수) · 발행 팩토리 채널 실행기(상한 없음 — 채널 캐시 8로 사실상 묶임) · 스프링 STOMP `MessageBroker-`(최대 vCPU 수 — 하트비트를 따로 빼서 통계 로그 하나만 돈다) · core 호출 JDK HttpClient(상한 없는 기본 작업 풀 — 호출마다 300ms에 끝난다) · 채팅 DynamoDB 비동기 클라이언트(Netty 이벤트 루프, 응답 완료 풀 `sdk-async-response` 8~64·대기열 1,000) | 기본값. Hikari 10이 DB 동시 사용의 상한이다 | — |

- **느린 의존이 붙잡을 수 있는 최대** — 브로커: 브리지 전용 13(발행 1 · 제어 4 · 바인드 4 · 유지 1 · 소비 3)과 AMQP 클라이언트 스레드(연결 2개분)뿐이고, 요청·수신 스레드는 150ms·900ms에 풀려나며 대기열이 차면 곧바로 실패한다. DB: 전용 스레드 11(기록 2 · 보류 반영 1 · 로비 대조 1 · 종료 2 · 빈 방 대조 1 · 스윕 1 · 재구축 1 · SUBSCRIBE 재투입 2)이고, 이들과 요청·수신 스레드가 Hikari 10을 나눠 쓰며 연결을 못 얻으면 3초에 실패한다. Redis: 명령마다 500ms에 끊겨 어느 스레드도 명령 하나에 그 이상 묶이지 않는다. core(닉네임): 호출 한 번이 재시도를 합쳐 300ms에 끝나, 부르는 스레드(시청자 발행 2 · 방장 변경 방송 1 · 재구축 1 · 채팅 8 · 요청)가 그 이상 묶이지 않는다
- 닫기 풀(`realtime-close-` 4)은 느린 의존에 간접으로 묶일 수 있다 — SUBSCRIBE 판정이 연결 잠금을 쥔 채 참여 확인·바인드를 기다리는 동안 그 연결을 닫으면, 닫기 스레드의 끊김 정리가 같은 잠금을 기다린다(최대 그 판정의 의존 마감 합). 닫힘 프레임은 곧바로 나가 클라이언트 쪽 지연은 없고, 서버 쪽 정리와 다른 소켓의 닫기만 밀린다
- 배포 사양 스택(2 vCPU·4GB, 브리지·presence 없이)에서 1,000 연결을 2분 유지할 때 JVM 스레드 132~139, CPU 2~4%, 앱 메모리 673~773MiB였고, 1,000명 채팅 팬아웃 직후에도 스레드는 165였다 — 연결이 늘어도 스레드는 풀 크기에서 멈춘다(connection 실측)
- **풀을 더할 때** — 크기·대기열 상한·이름 접두·지표(대기열 길이나 거절 수)를 갖추고 소유 빈의 수명과 종료 단계에 묶은 뒤 이 표에 한 줄을 더한다. 기존 풀에 성격이 다른 일(특히 기다리는 일)을 얹지 않는다

### 인프라 — `yris-infra`

- **Amazon MQ for RabbitMQ**: `mq.m7g.medium` 단일 인스턴스(D-13), 사설 서브넷, 보안그룹 `mq_from_cowatch_api`로 AMQPS 5671만. 관리 API 443은 상시 닫고 브로커 사용자 부트스트랩 동안만 VPC 안에서 임시로 연다. 주 1회 정비 창은 이용이 가장 적은 KST 새벽(`maintenance_window_start_time`)
- **브로커 끊김 알림**(SD-14): CloudWatch 경보(브로커 지표 `ConnectionCount`가 2분 연속 0이거나 지표가 없으면) → SNS → AWS Chatbot → Slack. 경보·SNS·Chatbot 채널은 253 infra 몫이고, Slack 워크스페이스 연결 승인만 콘솔에서 한 번 수동으로 한다
- **브로커 사용자**: 초기 관리자는 자리표시 비밀번호로 만들고 `ignore_changes` 뒤 RabbitMQ 관리 API로 바꾼다(Amazon MQ 콘솔로는 못 바꾼다. State에 실값 없음 — yris-infra 시크릿 원칙). 앱 사용자는 관리 API로 따로 만들어 vhost 권한을 `cowatch.*` 자원으로 한정하고, 그 비밀번호만 Secrets Manager에 수동 주입해 태스크에 넣는다
- **253 infra(FDH-268)는 브로커만** — 위 Amazon MQ·브로커 사용자·보안그룹(cowatch 서비스 보안그룹을 참조하므로 서비스 배포 뒤)·정비 창·끊김 알림. RabbitMQ 환경 변수 4개(`RABBITMQ_ADDRESSES`·`RABBITMQ_VIRTUAL_HOST`·`RABBITMQ_USERNAME`·`RABBITMQ_PASSWORD`)와 시크릿 매핑은 253 infra 2단계가 팀원 모듈 호출에 얹는다(252 FDH-263 2단계 선례)
- **cowatch 서버 배포 작업(팀원 담당)에 기대는 것** — 서비스·ECR·호스트 규칙·Redis 보안그룹, 모듈 가산(헬스 유예·종료 대기 `stopTimeout` 90초·`desired_count` 변경 무시·등록 해제 지연 변수화 — 앞 셋은 들어갔고 등록 해제 지연은 아직 30초 고정), 오토스케일(「활성 연결 수」·CPU 목표 추적은 확장만 — `disable_scale_in`, 축소는 단계 조정 정책으로 한 대씩·쿨다운 600초, 수치는 🔴 SD-11), 태스크 역할의 `cloudwatch:PutMetricData`(네임스페이스 조건), cowatch 등록 해제 지연 값(§7 실측 뒤)과 §7 실측 ③이 확인되면 공유 ALB `client_keep_alive`(core·admin에도 걸려 영향 확인을 함께 적는다). `ignore_changes`는 리터럴이라 오토스케일 서비스용 리소스 블록을 따로 두고 `count`로 고른다(core·admin 불변). 앱 쪽 연결 수 지표는 connection 슬라이스가 낸다

### AI · 파이프라인
해당 없음.

### 다이어그램
```mermaid
graph LR
  X[확장 패널 - B] -->|wss /ws STOMP| C1[cowatch 서버 1]
  X2[확장 패널 - B] -->|wss /ws STOMP| C2[cowatch 서버 2]
  C1 <-->|AMQPS 토픽 cowatch.rooms 실시간·제어 큐| MQ[(Amazon MQ RabbitMQ)]
  C2 <-->|AMQPS| MQ
  C1 -->|연결 Lua·타이머·생존| R[(Redis cowatch:presence)]
  C2 --> R
  C1 -.->|RoomLifecycle·LobbyViewerCount·RoomAccess·기록 실행기| RM[252 room 도메인]
  RM -->|위임 기록 비동기| DB[(RDS yris_cowatch)]
```

## 4. 데이터 모델

### 4.1 RDS `yris_cowatch` (Flyway: cowatch-api, 253 마이그레이션)

**`room_host_handover`** — 방장 위임 기록(SD-8). 이전 방장은 사건(`HostChanged`)에 없으므로 `changeHost`를 부른 253이 `host-grace`의 부재 방장으로 안다.

| 열 | 타입 | 비고 |
|---|---|---|
| `id` | BIGINT identity PK | |
| `room_id` | BIGINT FK → `room` ON DELETE CASCADE | 252 테이블(같은 DB). 방 행은 운영에서 지우지 않고 대체 초기화만 지운다 |
| `previous_host_uid` · `new_host_uid` | UUID | |
| `host_version` | BIGINT | `changeHost`가 돌려준 버전(기록 조건은 D-12) |
| `reason` | VARCHAR | `GRACE_EXPIRED` |
| `handed_over_at` | timestamptz | |
| UNIQUE(`room_id`, `host_version`) | | 재시도·보류 반영이 겹쳐도 한 행 |

- 종료 기록(사유·시각)은 252 `room.end_reason`·`ended_at`이 채운다. `room_participation` 열 가산 없음·보존·탈퇴는 SD-8, 누적 접속 시간은 🔴 SD-12

```mermaid
erDiagram
  room ||--o{ room_host_handover : "위임"
```

### 4.2 Redis (공유 노드, 도메인 칸 `presence`, 키 규약 계약 3-3)

접속 상태 키에는 TTL을 달지 않는다. TTL이 붙는 키는 잠금뿐이고, 잠금이 축출·만료돼도 처리 전 재확인과 252 포트의 멱등·기대 버전으로 결과가 같다. 방이 끝나면 `RoomEnded` 리스너가 방 단위 키와 타이머 원소를 지운다. 리스너가 실패하면 남은 키는 1분 대조가, 연결은 각 서버의 로컬 세션 감사가 치운다(D-15) — 252 대조의 `end` 재호출에는 기댈 수 없다(실측 7).

| 키 | 모양·내용 | 쓰는 쪽 |
|---|---|---|
| `cowatch:presence:room:{roomId}:users` | hash userId → 이 방에 열린 연결 수. 0이면 필드 삭제. 시청자 수 = `HLEN` | 연결 Lua |
| `cowatch:presence:room:{roomId}:conns` | hash connectionId → userId·instanceId | 연결 Lua · 죽은 서버 정리 |
| `cowatch:presence:room:{roomId}:host-grace` | hash — 부재 방장 userId · 유예 시작 때 방장 버전 · 보류 여부 · 보류 해소 대상(SD-3) | 연결 Lua · 스윕 |
| `cowatch:presence:room:{roomId}:host-stale` | hash 유예 때 방장 버전 → 그 유예의 부재 방장 — 복구 표시. 지금 방장 버전보다 뒤처진 유예를 지우거나 덮을 때 남긴다. TTL 없음 | 쓰기: 연결 추가·제거·주인 없는 쌍 정리·죽은 서버 정리·타이머 확인·유예 판정 Lua · 지우기: 복구 완료·위임 완료·복구 판정(방 상태 없음)·방 키 청소 Lua |
| `cowatch:presence:room:{roomId}:viewer-count-lock` | string `SET NX PX 2000`(계약 4-4) | 집계 |
| `cowatch:presence:room:{roomId}:published` | set — 마지막으로 발행한 참여자 userId(SD-9) | 목록 변화분 Lua · 스냅샷 |
| `cowatch:presence:room:{roomId}:member-version` | hash — `version`(목록 버전, 새 방은 0) · `hostVersion`(변화분에 마지막으로 알린 방장 버전) · `announcedHostVersion`(마지막으로 방송한 방장 버전 — `room.host-changed` 중복 방송 거르기) | 목록 변화분 Lua · 스냅샷 · 방장 변경 방송 Lua |
| `cowatch:presence:room:{roomId}:timer-lock` | string — 방 단위 처리 잠금. TTL은 위임 처리기 최대 소요(후보 시도 상한 × `changeHost` + Lua)보다 넉넉히(값 SPEC — 10초) | 스윕 |
| `cowatch:presence:rooms` | set — 253 키가 있는 방 ID(대조용 색인) | 연결 Lua · 타이머 등록 · 삭제 |
| `cowatch:presence:timers` | zset `grace:{roomId}`·`empty:{roomId}`·`vc:{roomId}`·`stale:{roomId}`(복구 원소 — 복구 표시가 있는 동안만) → 마감 epoch ms | 연결 Lua · 리스너 · 대조 · 스윕 · 집계 |
| `cowatch:presence:instances` | zset instanceId → 마지막 생존 갱신 epoch ms. TTL 없음 | 생존 갱신 · 스윕 |
| `cowatch:presence:instance:{instanceId}:conns` | set `roomId`·`connectionId` 쌍 — 죽은 서버 정리 색인 | 연결 Lua · 스윕 |
| `cowatch:presence:reconcile-lock` | string, 1분 대조 1대 | 대조 |

- 한 연결이 방 여러 개를 구독하면 방마다 `conns`에 따로 들어간다 — 연결 Lua의 단위는 (연결, 방) 쌍이고, 연결 종료는 그 연결의 모든 쌍을 지운다
- 연결 Lua는 252 방 상태 hash의 `hostId`·`hostVersion`을 읽기만 한다(쓰기는 252 스크립트만 — 로비 SPEC의 스크립트 안 `hostId` 읽기 선례). 유예를 거는 모든 경로(연결 제거 Lua·재구축·위임 직후 확인·`ensure-timers` — `RoomCreated`·`HostChanged` 리스너와 1분 대조)는 같은 스크립트 안에서 읽은 `hostVersion`을 `host-grace`에 적는다
- 목록 변화분 Lua는 `users` 필드 집합과 `published`의 차로 들어온·나간 사람을 구하고, 252 `hostVersion`이 마지막으로 알린 값과 달라도 변화로 쳐서 페이로드에 현재 방장(`hostUserId`·`hostVersion`)을 싣는다 — 방장 변경도 버전을 올려 `room.host-changed`를 놓친 클라이언트가 틈으로 알아챈다. 변화가 없으면 아무것도 쓰지 않는다
- 방장 변경 방송 Lua는 받은 버전이 `announcedHostVersion`보다 클 때만 그 값을 올리고 방송을 허락한다. 단 저장된 값이 252 현재 방장 버전보다 크면(대체 초기화로 버전이 되돌아감) 낡은 값으로 보고 덮어쓴다. `hostVersion` 필드와 섞지 않는다 — 섞으면 방장 변경이 목록 버전을 올리지 못한다
- 버전 키가 없을 때(저장소가 비었을 때)는 1이 아니라 현재 시각(ms)에서 시작한다 — 옛 버전보다 늘 커서 같은 번호가 다른 집합을 가리키지 않고, 클라이언트는 틈으로 보고 스냅샷을 다시 받는다

**불변식**
- 한 방에서 `users[u]` = `conns` 중 userId가 u인 항목 수(같은 Lua가 함께 쓴다)
- LIVE 방의 접속자가 0명이면 `empty:{roomId}` 타이머가 있다(복구된 방은 1분 대조 안에 맞춰진다 — D-7)
- LIVE 방에서 방장 연결이 0이면 유예 또는 보류가 있다(빈 방 원소와 별개. 없으면 1분 대조가 유예를 건다 — D-7)
- `conns`의 모든 instanceId는 생존 집합에 있거나, 30초 + 스윕 1회 안에 정리된다(D-5. 놓친 쌍은 1분 대조가 지운다 — D-7)
- 스냅샷의 `members`·`memberVersion`은 `published`·`member-version`을 한 스크립트로 함께 읽은 값이다. 버전 v 이벤트의 `joined`·`left`는 발행 집합 v−1과 v의 차라서, 스냅샷 v에 v+1 변화분을 더하면 발행 집합 v+1이 된다

**상태 전이** — 방장 접속: 접속 → 유예(마지막 연결 끊김) → 복귀면 접속 / 만료 + 후보 있음이면 위임 / 만료 + 후보 없음이면 보류(접속자 없음 확인과 한 Lua — 그 사이 누가 오면 원소를 지금 시각으로 다시 넣는다) → 원래 방장이 아닌 사람의 첫 연결 Lua가 해소 대상을 적고 원소를 지금으로 당겨 다음 스윕이 위임 · 그 전에 원래 방장이 오면 유지 · 빈 방 마감이면 종료(SD-3·SD-4). 위임 후보 순서에서 다른 열린 방의 방장은 맨 뒤다(D-19). 빈 방: 접속 0 → 타이머 → 접속이면 취소 / 마감이면 `end(EMPTY_TIMEOUT)`. 두 마감이 겹치면 빈 방이 이긴다(계약 3-2).

## 5. 인터페이스 & 계약

### 5.1 STOMP·이벤트 (정본: 계약 1-3~1-5·2-2·3-2·4-4·5-1·5-2·7-1 압축·9-1)

253이 구현하는 계약은 위 절 그대로다. **계약 개정분**(A 소유 절, 이 ARCH와 함께 고친다):
- 5-1: 제어 발행만 전용 채널에서 확인 대기(상한 약 150ms), 발행·소비 연결 분리(D-9)
- 5-2: 제어 바인딩은 `control.room.{roomId}` 하나(`control.user`를 걷는다), 명령은 회수(대상 userId)·종료(`room.ended` 본문). 바인드·해제 방 단위 직렬화, 재연결 때 재선언 뒤 감사(D-15)
- 1-4·3-2·5-2: SUBSCRIBE는 바인딩 뒤 참여 재확인, 단순 브로커 등록 뒤 RECEIPT(브로커가 끊겼거나 확인이 1초 안에 오지 않으면 확인 없이 수락하고 RECEIPT도 보냄), 놓친 명령은 감사(D-15). 연결 추가·제거 계기는 §3 `PresenceService`
- 0절 그림·1-3·1-4·3-2·3-4·4-2·4-4·5-1·5-2: 한 연결 여러 방(D-17) — 연결당 방 [비공개]개, 상한을 넘는 방은 `connection-room-limit-reached`(연결 유지). 강퇴·종료는 그 방 구독만 거두고 `you-were-kicked`·`room.ended`로 알린다. `one-room-per-connection`과 종료 코드 4000·4403을 걷는다. 구독하지 않은 방으로 온 SEND는 `not-a-member`, 감사의 비참여 통지에는 그 방 목적지(`destination`)를 싣는다
- 5-1·9-1: `ChatDelivery` 인터페이스와 기본 빈 `PassThroughChatDelivery`(A가 두고 C가 교체)
- 1-3·1-4·3-4: 서버 보호(D-16) — 1008 종료(수신 속도·사용자 연결 수 초과, 자동 재접속 안 함), 슬러그 `frame-rate-exceeded`·`too-many-connections`, `RATE_LIMIT` 순번을 50(ACCESS 앞)으로, A의 설정이 인터셉터를 순번대로 등록
- 3-2·4-4: 방 종료는 제어 메시지 하나로(D-10). 3-2 표에 위임 보류(SD-3)
- 3-2: 방장 유예 만료 행에 다른 열린 방의 방장은 맨 뒤 — 다른 후보가 없을 때만 넘긴다(D-19 · 252 D-5)
- 3-2·4-2·4-4: 명시적 퇴장 잔재(퇴장 행·`POST /v1/rooms/{id}/leave`·`HOST_LEFT`·`NO_HOST_CANDIDATE`)를 걷는다 — PRD 비목표·SD-3 보류
- 6-3: 「방 단위 잠금 + syncVersion 비교」를 걷고(D-11) 자동 종료 확인 요청을 SD-5로 해소
- 1-5: `clientIp` 추출을 2-1(오른쪽부터 첫 공인 주소)에 맞추고, 업그레이드 뒤 CONNECT가 약 10초 안에 없으면 닫는다. 클라이언트 프레임은 8KB까지(넘으면 연결 종료)
- 1-1·4-1·4-2·4-4: 참여자 목록(SD-9·§4.2) — 스냅샷 `members`(발행 집합)·`memberVersion`, `room.viewer-count`에 변화분과 현재 방장. 방장 변경도 확인 발행을 예약해 버전을 올린다
- 4-4·5-2: 한 세션만 거두는 경로(SUBSCRIBE 재확인·감사)의 `room.ended`는 그 세션 개인 큐 `/user/queue/room`으로 가고, 감사 경로는 `reason: null`(감사는 종료 사유를 모른다)
- 9-1: `ControlPublisher`의 실제·대체 행(A 내부)
- 태스크 연결 상한 초과는 업그레이드 단계 HTTP 503(STOMP 슬러그 아님)
- 1-3·3-4: REST 동시 처리 상한(D-18) — 넘친 요청은 모든 REST 경로에서 503 `server-busy`, WebSocket 연결 요청은 세지 않음
- 3-5: `PresenceQuery` 신설. 3-4: `internal-error`(구독 처리 중 고쳐지지 않는 서버 오류, 연결 유지). 4-4: 같은 `hostVersion`의 `room.host-changed`는 한 번만 나간다(Redis가 비었다 복구된 직후 제외). 5-1·5-2: 지표 `yris.bridge.*`, 큐 `cowatch.bridge.{instanceId}.realtime`·`.control`·`.dropped`(배타·자동 삭제 없음·classic)

### 5.2 서버 안 포트·이벤트 (정본: 252 §5.2 · 계약 3-1·3-3·6-3)

| 대상 | 253이 하는 일 |
|---|---|
| `RoomLifecycle.end` | 빈 방 스윕(`EMPTY_TIMEOUT`)·회차 완료(`EPISODE_COMPLETED`)에서 호출 |
| `RoomLifecycle.changeHost` · `changeHostUnlessHostingElsewhere` | 유예 만료·보류 해소에서 `GRACE_EXPIRED`와 기대 방장 버전으로 호출하고 결과(`CHANGED`·`SAME`, 현재 방장·버전)를 받는다. 앞쪽 후보는 `changeHostUnlessHostingElsewhere`로 불러 대상이 그 사이 다른 열린 방의 방장이 됐으면 바꾸지 않은 `HOST_ELSEWHERE`를 받고, 맨 뒤 후보는 `changeHost`로 그대로 넘긴다(252 D-5) |
| `RoomLifecycle.hostsElsewhere` | 위임 처리기가 후보 목록을 넘겨 그중 다른 열린 방의 방장을 받아 맨 뒤로 미룬다(RDS 한 번 — 252 D-5) |
| `RoomLifecycle.alignHostIfAhead` | 위임 처리기가 넘길 후보 없이 끝날 때(`NO_CANDIDATE` 직전) RDS에만 커밋된 교체를 Redis에 맞추고 그 결과로 위임을 마무리한다(D-19) |
| `LobbyViewerCount.update` | 2초 잠금을 잡은 서버가 Redis 현재 값으로(D-8). 복구 전 방은 252가 무동작 처리 |
| `RoomAccess.requireMember`·`find` | SUBSCRIBE 판정·재확인 · 감사 · 재구축 전 방 복구 · 범위 끝 회차(`cowatchEpisodeId`)·방장 조회 |
| `DisplayNameResolver` | `room.host-changed` 닉네임, 참여자 목록(스냅샷 `members`·이벤트 `joined`) |
| 252 기록 실행기·보류 목록 | 위임 기록을 `type: HANDOVER`로 제출(252 반영, D-12) |
| `RoomEventBus`(구현) | 계약 5-1·5-2 |
| `SessionControl.revoke`(구현) | 252 강퇴가 응답 전에 부른다. 그 사용자의 그 방 구독을 모든 서버에서 거둔다(연결은 남긴다 — D-17). 멱등, 실패는 예외(D-9). `MemberKicked`는 회수 계기로 쓰지 않는다(252 D-12) |
| `RoomCreated`·`HostChanged`·`RoomEnded`·`EpisodeCompleted` | §3 리스너 |
| `ChatDelivery`(인터페이스·기본 빈) | A가 두고 C가 구현한다. 브리지·`LocalRoomEventBus`가 `chat` 원소마다 부른다(계약 5-1·5-2) |
| `PresenceQuery`(신설) | §3 조회 포트. 시그니처와 뜻은 계약 3-5 |

### 5.3 REST
253이 여는 REST는 없다. 참여자 목록은 기존 방 스냅샷(4-1)과 `room.viewer-count` 변화분으로 간다(SD-9).

## 6. 주요 기술 결정 & 근거

> 장부가 정본인 결정은 복제하지 않는다 — [decision.md](./decision.md)의 SD-3(방장 유예·위임·보류)·SD-8(기록)·SD-9(참여자 목록)·SD-10(재배포 재접속)·SD-11(연결 상한 — 값 🔴)·SD-12(누적 접속 시간 🔴)·SD-13(로그 마스킹)·SD-14(브로커 장애·정비 중단 수용). 아래는 이 ARCH 고유 결정이다.

### D-1: 실시간 연결은 WebSocket + STOMP, CONNECT 1회 인증 (→FR-1 · FR-2 · SD-1)
- 결정록 결정 1·3과 계약 1-3~1-5·2-2를 박제한다(서버별 내장 브로커, 252 토큰 검증기 재사용, 하트비트 0 거부). 끊김 판정은 스프링 기본(10초 × 3, 실제 30~40초)을 쓰고 PRD SC-1을 「약 40초」로 맞춘다
- 기각: 서버 기대 간격 단축(예: 7초) — 계약 개정·전송량 증가, 숨김 패널 스로틀링 오탐 위험(§7)

### D-2: 서버 간 전파는 Amazon MQ RabbitMQ 토픽 브리지 (→FR-3 · FR-5 · FR-8 · FR-9)
- 결정록 결정 1과 계약 5-1·5-2를 박제한다 — 익스체인지 `cowatch.rooms`, 서버당 실시간·제어 큐, 재연결 때 바인딩 재선언. 되돌릴 조건: MQ 준비가 늦으면 같은 `RoomEventBus` 뒤에서 Redis 브리지로 시작한다
- 기각: STOMP 브로커 릴레이·클라이언트 직결 — Amazon MQ RabbitMQ에 STOMP·Web-STOMP가 없다(실측 3). Redis 브리지 상시 — 결정록에서 탈락

### D-3: 접속 상태는 새 도메인 칸 `cowatch:presence:*`, 연결 수 hash (→FR-2 · FR-3 · NFR-2)
- 키와 청소는 §4.2. 소유가 이름에 드러나 252 청소 로직을 건드리지 않는다
- 기각: 252 방 키 옆(청소 책임이 섞임) · 연결 set(첫·마지막 판정은 같고 키가 늘어남)

### D-4: 타이머는 정렬 집합 + 1초 스윕 + 방 잠금 + 재확인 (→FR-5 · FR-6 · NFR-3)
- 결정록 결정 5를 박제한다. 등록·취소는 연결 Lua가 원자로 한다. 보류 해소도 Lua가 원소를 지금 시각으로 다시 넣어 스윕 한 경로(1초 안)로 모은다. 252 포트가 실패하면 원소를 남겨 재시도하고, `changeHost`는 기대 방장 버전으로 불러 잠금이 만료돼 두 서버가 겹쳐도 위임은 한 번이다
- 기각: 브로커 지연 전달(RabbitMQ 플러그인, Amazon MQ 미지원) · 서버 메모리 타이머(서버가 죽으면 마감이 사라짐) · 보류 해소를 연결 경로에서 즉시 위임(실패를 다시 할 주체가 없고 동시 접속이 두 번 위임)

### D-5: 죽은 서버는 TTL 없는 생존 zset으로 정리 (→SC-1 · NFR-2)
- `cowatch:presence:instances`를 5초마다 전용 스레드에서 갱신하고(RDS·MQ 작업이 밀어 오판하지 않게), 1초 스윕이 30초 넘게 조용한 서버의 연결을 끊김으로 처리한다 — 점수가 여전히 오래됐는지 보며 쌍을 200개씩 나눠 지우고, 색인·생존 원소는 마지막 조각에서 지운다(한 스크립트로 1만 쌍을 지우면 공유 Redis가 그동안 멈춘다). 종료하는 서버는 정지 표시로 접속 추가를 막고 재구축 실행기를 먼저 멈춘 뒤 자기 쌍을 지운다 — 정리 뒤 쓰인 쌍은 어느 서버도 치우지 않는다. 끊김 시각 = 그 서버의 마지막 갱신 시각이라 유예·빈 방 마감도 그때부터 센다(SD-3의 예외)
- 기각: 서버별 TTL 생존 키(`volatile-lru` 축출로 살아 있는 서버를 죽은 것으로 오판) · 연결별 TTL(연결 수 × 0.1회/초 쓰기) · 수용(시청자 수가 부풀고 빈 방이 영영 안 끝남)

### D-6: Redis가 비면 서버가 로컬 세션 표로 재구축 (→NFR-2 · SC-1)
- 생존 갱신 스크립트가 자기 원소가 없다고 돌려주면 Redis가 빈 것으로 보고 재구축한다. 방마다 먼저 `RoomAccess.find`로 252 방 상태를 채우고(252 RDS 복구 — 252 D-8, 방장 판정에 `hostId`가 필요하다) 연결마다 같은 멱등 추가 Lua로 다시 쓴다. 접속 0인 방엔 빈 방 타이머, 방장이 없으면 유예를 새로 건다. 접속 상태는 RDS에 없다(SD-8)
- 기각: 수용(252 §7 — 클라이언트가 재접속할 이유가 없어 끝나지 않음) · 30초 상시 대조(비용) · 복제본(252 D-7을 되돌림)

### D-7: 빈 방 타이머 계기는 `RoomCreated` + 1분 대조 (→FR-6 · US-5-1 · SC-2)
- 새 방은 `RoomCreated` 리스너가 타이머를 건다. 1분 대조는 253 색인을 먼저, RDS `status=LIVE`를 나중에 읽고(로비 대조 선례), 지우기 직전 방 단위로 RDS를 다시 봐 `ENDED`·행 없음일 때만 지운다 — 생성 10초 안 된 방은 건너뛴다
- 불변식 검사: LIVE인데 접속 0·타이머 없음 → 빈 방 타이머(접속 0을 Lua 안에서 확인) · LIVE·방장 연결 0·`grace` 없음·보류 아님 → 유예 · 로비 시청자 점수를 presence 수로 다시 쓴다(비교 없이 절대값) · 생존 집합에 없는 instanceId의 쌍을 지운다(D-5 보강)
- 기각: 복구 신호 신설(승인된 252 SPEC 개정) · 252 스크립트에 253 키 인자(소유 경계 섞임)

### D-8: 시청자 수와 참여자 변화분은 2초 잠금을 잡은 서버가 Redis 현재 값으로 방·로비에 함께 (→FR-3 · FR-4 · US-2-4 · US-3 · NFR-3)
- 잠금(`SET NX PX 2000`)을 잡은 서버가 목록 변화분 Lua(§4.2) 값으로 `room.viewer-count`와 `LobbyViewerCount.update`를 함께 낸다. 잡든 못 잡든 `vc:{roomId}` 원소를 잠금 만료 시각에 걸어 확인 발행을 스윕이 맡는다(서버가 죽어도 이어진다). 처리가 2초를 넘겨도 발행 직전 버전 비교로 옛 버전은 버린다
- 스냅샷은 발행 집합을 준다 — 현재 접속 집합을 주면 두 발행 사이에 들어왔다 나간 사람이 어느 변화분에도 없어 목록에 남는다
- 기각: 변화마다 로비 갱신(쓰기량·순서 역전) · 252 스크립트가 253 키를 직접 읽음(252 역류) · 확인 발행을 서버 메모리에 예약(서버가 죽으면 마지막 값이 빠짐)

### D-9: 강퇴 회수는 로컬 즉시 + `control.room` 발행 확인 대기 (→FR-9 · NFR-1 · SC-3)
- `revoke`를 받은 서버는 대상의 자기 연결들에서 그 방 구독을 거두고 `you-were-kicked`를 보낸다(D-17, 연결 유지). 이어 `control.room.{roomId}`에 대상을 담아 발행하고 publisher confirm을 약 150ms까지 기다린다. 넘거나 거부되면 예외 → 강퇴 API 5xx(252 D-12, 재요청이 회수만 다시 한다). 예산 p95 300ms = 강퇴 Lua + 확인 대기(같은 VPC 왕복 전제, 부하 테스트 C-09에서 잰다)
- 확인은 브로커 수락까지만이다 — 라우팅할 큐가 없어도 ack가 온다(RabbitMQ Confirms 문서). 놓친 명령은 D-15
- 기각: `control.user.{userId}`(사용자마다 바인딩) · 전 서버 팬아웃 · 채널 오류만 예외(브로커가 받지 못한 경우를 모름)

### D-10: 방 종료 알림은 제어 메시지 하나에 싣는다 (→FR-8 · US-5-5)
- `RoomEnded` 리스너가 `room.ended` 본문을 담은 제어 메시지를 낸다. 받은 서버는 그 방 구독자에게 `room.ended`를 보낸 뒤 그 방 구독을 거둔다(D-17). 제어 큐는 drop-head·TTL로 버리지 않아 부하 유실과 역순이 함께 풀린다. 발행 실패(리스너 예외는 252가 삼킨다)는 D-15의 감사가 거둔다
- 기각: 실시간 큐 방송 + 짧은 지연 뒤 거두기(drop-head 유실을 못 막음) · 순서 포기(구독이 먼저 거둬지면 `room.ended`가 닿지 않아 클라이언트가 스냅샷을 다시 봐야 함)

### D-11: 회차 완료 종료는 종료 회차 비교만 (→FR-7 · SD-5)
- `EpisodeCompleted`의 `episode.cowatchEpisodeId`가 방 범위 끝 회차의 `cowatchEpisodeId`(252 `room.end_cowatch_episode_id`)와 같으면 `end(EPISODE_COMPLETED)`를 부른다. 같이보기 회차 ID끼리만 비교하므로 우리 가이드 회차에 잇지 않은 작품도 똑같이 닫힌다. 잠금·syncVersion 비교는 두지 않는다 — `end`가 멱등이고 종료는 되돌릴 수 없는 마지막 상태라 중복·역순이 무해하다. 완료 신호의 출처가 여럿이어도(B의 방장 끝내기·서버 러닝타임·건너뛴 링크 없는 회차) 종료는 한 번이다
- 기각: 계약 6-3 원안(방 잠금 + syncVersion 저장·비교 — 부품만 늘고 정확성은 같음)

### D-12: 위임 기록은 252 기록 실행기에 `HANDOVER`로 (→FR-10 · SD-8)
- `changeHost`가 돌려준 버전이 유예 시작 버전보다 크고 돌려받은 방장이 부재 방장이 아니면 결과 종류와 무관하게 위임 기록을 252 기록 실행기에 `type: HANDOVER`로 제출한다(강퇴 `KICK` 선례). 다른 서버가 먼저 교체해 `SAME`을 받은 경우와 강퇴 보정으로 버전이 2 오른 경우를 함께 덮는다. 재시도·보류 목록 `cowatch:room:record-pending`·30초 반영·종료 드레인을 그대로 탄다. 스윕 경로가 RDS 지연에 묶이지 않고 `UNIQUE(room_id, host_version)`로 중복이 없다
- 기각: 스윕 안 동기 INSERT · 253 전용 보류 목록(실행기·드레인·반영 작업을 한 벌 더 만든다) · `HostChanged`에 이전 방장 가산(252 역류)

### D-13: 브로커는 `mq.m7g.medium` 단일 인스턴스로 시작 (→§3 인프라 · NFR-2)
- 2차 기능 초기 트래픽과 비용에 맞춘다(서울 기준 인스턴스 약 $123/월 + EBS 200GB 약 $23/월). 브리지는 서버당 연결 2개·채널 최대 16개다. 롤링 배포 동안 옛 태스크가 종료 대기(90초) 내내 연결을 쥐고 새 태스크와 함께 떠 있어(ECS 기본 최대 200%) 한도는 배포 중 최대 태스크 수로 나눈다 — 연결 2 × 2N ≤ 100, 채널 16 × 2N ≤ 500이라 오토스케일 상한 N은 15대다(팀원 설정은 지금 최대 4). 노드 채널 한도를 넘으면 RabbitMQ 4.3은 그 연결 전체를 530으로 닫으므로(실측) 한도는 여유를 두고 지킨다(infra 케이스 26). 장애·정비 중단의 수용·끊김 알림(CloudWatch 경보 → Slack, §3 인프라)·되돌릴 조건은 SD-14. 처리량 판단(`mq.m7g.large`로 올릴지)은 부하 테스트(FDH-244)에서 한다 — 운영 앱 지표 반출이 없다(§7)
- 기각: `m7g.large` 단일(운영 권장 하한, 월 약 $245) · `m7g.large` 3노드(결정록 요청, 월 약 $736) · Redis 브리지로 출시(사용자가 확정한 RabbitMQ 선택의 적용 시점을 바꿈)

### D-14: 슬라이스는 기존 티켓 4 + 새 하위 작업 2 (→§11)
- 연결(FDH-221)·참여 상태와 집계(FDH-223)·방장 유예와 위임(FDH-225)·빈 방과 회차 완료 종료(FDH-226)는 티켓 그대로, 브리지와 브로커 인프라는 새 하위 작업이다. 인프라(FDH-268)는 브로커만 맡고, 서비스·오토스케일·태스크 역할은 팀원의 cowatch 서버 배포 작업이다(§3 인프라). 연결 Lua·스윕 판정은 presence가 FR-5·FR-6 몫까지 갖고 host-grace·room-close는 스윕이 부르는 처리기만 — 같은 스크립트를 두 SPEC이 열지 않게
- 기각: 관심사별 6개(티켓과 어긋남) · 4개 병합(한 SPEC이 커짐) · 서버·브리지·인프라 3개

### D-15: 놓친 제어 명령은 SUBSCRIBE 재확인 + 로컬 세션 감사로 거둔다 (→FR-8 · FR-9 · SC-3 · NFR-1)
- 명령이 빠지는 길 — 판정과 바인딩 사이의 SUBSCRIBE, 원격 서버 AMQP 재연결·브로커 끊김 중(바인딩이 없어도 ack), 종료 리스너의 발행 실패. SUBSCRIBE는 등록·바인딩(확인까지) 뒤 `requireMember`를 다시 본다 — 바인딩 뒤 명령은 닿고, 그 전 명령은 먼저 쓰인 강퇴 set·종료 상태를 재확인이 본다. 재확인과 단순 브로커 등록 사이에 거둬진 구독은 등록 뒤 확인이 지운다(§3 `RoomAccessInterceptor`). 브로커가 끊겼거나 바인딩 확인이 1초 안에 오지 않으면 확인 없이 수락해 접속에 올리고(정비 중 재접속자가 빠져 위임·빈 방 종료가 나지 않게 — SD-14) 그동안 놓친 명령은 감사가 거둔다
- 각 서버는 주기(예 10초, 값 SPEC)와 AMQP 재연결 직후 로컬 표의 (연결, 방) 쌍을 `RoomAccess`로 252 방 상태·강퇴 set과 대조해 그 방 구독을 거둔다(D-17) — 끝났거나 없는 방은 그 세션 개인 큐로 `room.ended`, 강퇴는 `you-were-kicked`, 비참여는 `not-a-member` 통지. 브로커와 무관하게 수렴하고, 최악 지연 = 감사 주기(평상시는 SD-7의 1초)
- 기각: 종료 발행 재시도 원소(재연결 중 유실은 못 덮음) · SEND마다 Redis 확인(채팅마다 Redis 읽기) · 연결 Lua가 강퇴 set을 읽어 거절(바인딩 전 명령 유실은 그대로) · 브로커 끊김 중 SUBSCRIBE 거절(정비 중 재접속자가 위임·빈 방 종료를 부름)

### D-16: 서버 보호 상한은 연결당 방 [비공개] · 서버별 사용자 연결 [비공개] · 연결당 수신 초당 [비공개] (→FR-1 · US-1-5 · NFR-4 · SD-11)
- 한 연결의 상한을 넘는 방 SUBSCRIBE는 `connection-room-limit-reached`로 거절한다(연결 유지). 한 서버에서 같은 사용자 연결이 [비공개]개를 넘으면 가장 오래된 연결을 1008(`too-many-connections`)로 닫는다. 수신 프레임은 연결마다 메모리 토큰 버킷 초당 [비공개]·순간 [비공개]이고, 넘친 프레임은 버리고 `frame-rate-exceeded`로 통지한다(초당 1회까지). 넘침이 [비공개]초 넘게 이어지거나 초당 [비공개]을 넘으면(값 SPEC) 1008로 닫는다. 하트비트도 수신 속도 한도에 센다 — 넘치면 통지 없이 버리고 지속·극단 넘침은 1008. 협상된 클라이언트 송신 간격은 10초라 정상 클라이언트는 닿지 않는다. 클라이언트는 1008에 자동 재접속하지 않는다(계약 1-3)
- 근거: 정상 사용(확장은 방마다 연결 하나 — 방 [비공개]개까지, 연결마다 그 방 목적지 셋, 채팅·제어 초당 몇 회)과 부딪히지 않고 서버 메모리만으로 센다. 수신 속도 인터셉터는 ACCESS 앞(`RATE_LIMIT` 50)이다 — 뒤에 두면 ACCESS가 버리는 프레임이 세어지지 않아 거절 통지를 끝없이 부르는 연결을 못 막는다
- 기각: 사용자 전체 연결 상한(Redis 계수 — 연결마다 쓰기) · 넘치면 즉시 닫기(순간 몰림에 정상 클라이언트가 끊김) · 서버 보호 제한 없음(자동 도배가 거절 통지·로그를 폭주시킨다) · 하트비트를 세지 않음(인증된 클라이언트가 쉼 없이 보낸 하트비트가 공용 수신 실행기에 쌓여 같은 서버의 다른 연결까지 늦춘다)

### D-17: 한 연결이 방 여러 개를 구독하고, 강퇴·종료는 그 방 구독만 거둔다 (→FR-1 · FR-8 · FR-9 · SD-1)
- 강퇴·종료·감사·재확인은 연결을 닫지 않는다. `RoomDetacher` 한 곳이 로컬 표에서 짝을 원자적으로 빼며 구독 id를 얻고 → 단순 브로커에서 그 id를 해지하고(실측 8) → 알림·접속·바인딩 참조를 정리한다. 브로커를 먼저 지우면 강퇴가 등록과 겹칠 때 브로커 구독만 남고, 로컬 표만 보는 감사가 찾지 못한다. 알림은 방 토픽 방송(`room.ended`) 또는 그 세션 개인 큐(`you-were-kicked`, 한 세션만 거둘 때의 `room.ended`)로 보낸다. 종료 코드 4000·4403은 걷는다. 연결을 닫을 때는 스프링이 그 세션 구독을 모두 지웠지만 이제는 방마다 지우므로, 등록이 늦게 끝난 구독은 등록 뒤 확인이 지운다(§3)
- 근거: 인터페이스 설계 때 정한 원 설계(연결 하나에 구독 여럿)다. 한 연결 한 방은 구독 하나만 지우는 API가 없다는 전제였는데 스프링 7.0.8에 공개 API가 있다(실측 8). 방마다 연결을 열면 연결·하트비트·TLS가 방 수만큼 늘고, 강퇴로 연결을 닫으면 같은 연결의 다른 방까지 끊긴다
- Redis 일시 오류로 SUBSCRIBE를 처리하지 못해도 연결을 닫거나 거절하지 않고 서버가 다시 돌린다(§3 `RoomAccessInterceptor`) — 연결을 닫으면(스프링 기본) 같은 연결의 다른 방까지 끊기고, 거절하면 클라이언트마다 그 방 재구독 처리가 필요하다. 재시도는 순간 장애만이고, 고쳐지지 않는 오류는 끝없이 돌지 않게 `internal-error`로 알린다
- 기각: 한 연결 한 방(위 비용) · 강퇴 때 연결을 닫고 클라이언트가 나머지 방을 재구독(다른 방 실시간이 잠깐 끊기고 재구독이 몰림) · Redis 일시 오류 때 새 슬러그로 그 구독만 거절(클라이언트 재구독 필요)


### D-18: REST 동시 처리 상한 150으로 Tomcat 요청 스레드의 실시간 몫을 남긴다 (→NFR-2 · NFR-4)
- 서버마다 처리 중인 HTTP 요청이 150이면 새 요청은 기다리지 않고 503 `server-busy`(계약 1-3·3-4)로 곧바로 돌려준다. WebSocket 연결 요청과 `/actuator/**`는 세지 않는다. Tomcat 요청 스레드 200 가운데 50은 받은 STOMP 프레임 읽기·수신 인터셉터와 비동기 송신 완료 알림에 남는다
- 근거: DB가 멈추면 REST 하나가 스레드를 3~5초 붙잡아 초당 40~67건이면 풀이 찬다. 그때 송신 완료 알림이 돌지 못해 그 서버의 실시간 송신이 멈추고 10초 뒤 멀쩡한 연결이 4500으로 끊겼다(실측: 붙잡힌 요청 230개 → 다른 사용자 알림 20개 중 19개 미도착·10.3초에 끊김). 받는 쪽도 같은 풀이라 하트비트 읽기가 밀린다
- 기각: WebSocket 전용 커넥터(포트) — 풀은 완전히 나뉘지만 ALB 대상 그룹·보안그룹·헬스 확인을 포트별로 바꿔야 함 · 송신을 전용 스레드의 블로킹 쓰기로 되돌림 — 받는 쪽 막힘은 남고 느린 클라이언트가 송신 스레드를 붙잡는 문제가 돌아옴

### D-19: 다른 방 방장은 위임 후보 맨 뒤로 미루고, 다른 후보가 없을 때만 넘긴다 (→FR-5 · US-4-7 · SD-3)
- 위임 처리기는 접속 후보 전부를 읽어(후보 읽기 Lua에 한도가 없다 — 앞쪽 몇 명이 다른 방 방장이어도 뒤의 다른 후보를 놓치지 않게) 252 `hostsElsewhere`로 다른 열린 방의 방장을 가린다. 그 밖의 후보를 순서대로 먼저, 가린 후보를 같은 순서로 맨 뒤에 둔다. 판별·경합 방지는 252 D-5(RDS 열린 방 색인 + 사람별 트랜잭션 잠금)
- 앞쪽 후보는 `changeHostUnlessHostingElsewhere`로 넘긴다 — 가린 뒤 그 사이 다른 방의 방장이 됐으면(두 방의 위임이 같은 사람을 고른 경우 등) 사람 잠금 아래에서 `HOST_ELSEWHERE`로 아무것도 바꾸지 않고 그를 맨 뒤로 보낸다. 맨 뒤 후보는 `changeHost`로 그대로 넘겨 그가 두 방의 방장이 된다. 시도 상한(한 처리 3회)은 둘을 합쳐 센다. 접속 후보가 없을 때(`NO_CANDIDATE`)는 그 전에 252 `alignHostIfAhead`로 RDS에만 커밋된 교체를 맞춘다
- 근거: 방장 방 수 상한(252 SD-12)은 생성 남용을 막는 장치라 위임에서는 다른 후보가 있을 때만 피하면 된다. 엄격히 빼면 다른 방 방장만 남은 방이 방장 없이 멈추고(재생 조작·강퇴 불가), 시간을 두고 닫으면 보던 사람이 방을 잃는다. 두 방의 방장이 생기는 빈도는 `presence.handover` 로그의 `newHostElsewhere`로 본다
- 기각: 엄격 제외 + 60초 위임 대기 뒤 종료(보던 사람이 방을 잃고 별도 종료 안내가 든다) · 엄격 제외 + 즉시 종료 · 입장 순 그대로(다른 후보가 있어도 두 방의 방장이 생긴다)

## 7. 리스크 & 트레이드오프

- **실측 미해결 3건**(결정록, 실측은 B의 FDH-232) — ① 숨김 패널의 하트비트 스로틀링 ② 확장 WebSocket의 Origin 값(fetch는 `chrome-extension://<ID>`로 확인 — FDH-234 PoC, WebSocket은 connection 착수 때 확인) ③ ALB 1시간 절대 수명(`client_keep_alive` 3600초가 WebSocket에 걸리는지). 패널에서 쿠키로 재발급받는 것은 FDH-234 PoC에서 확인돼 해소됐다. ①·③은 재접속을 늘리지만 60초 유예 안이라 위임·종료는 없다. ③이 확인되면 cowatch 서버 배포 작업이 `client_keep_alive`를 정한다(§3 인프라)
- **재배포 때 ALB의 WebSocket 처리** — 등록 해제 지연 끝에 ALB가 남은 WebSocket을 닫으면(실측 5) 1012 나눠 닫기 대신 1006 선형 재접속이 된다 — 유예 안이라 NFR-2는 지키고 평탄화만 준다(SD-10). 완화: cowatch 서버 배포 작업이 재배포 실측(종료 코드)으로 확정하고 등록 해제 지연 값을 정한다
- **Amazon MQ 평가용 등급·단일 장애점** — `m7g.medium`은 AWS가 테스트용으로 권한다. 브로커가 장애·정비(최대 2시간)로 멈추면 발행 서버도 되받아 뿌리므로 태스크가 1대여도 방 안 실시간(채팅·싱크·시청자 수·방장 변경)·종료 알림이 멈추고 강퇴 API가 5xx가 된다. 그동안 새 SUBSCRIBE는 바인딩 없이 수락돼 접속은 유지되므로 위임·빈 방 종료는 일어나지 않는다(D-15). 수용 — SD-14
- **ALB 경유 대량 끊김** — C의 부하 실측에서 약 1만 7천 연결 중 절반이 끊겼고 원인은 아직 모른다. 연결 상한(🔴 SD-11)과 함께 재현 실험(FDH-244)으로 보고, ALB 설정 검토는 cowatch 서버 배포 작업과 잇는다
- **연결 압축의 메모리** — 1,000연결당 약 +176MB(C 9/21 실측). 태스크 메모리와 연결 상한(SD-11) 산정에 넣는다
- **연결 하나에 방 여럿** — 연결 하나가 끊기면 그 연결의 방 전부에서 접속이 한꺼번에 빠진다. 재접속·재구독이 60초 유예 안이면 위임·종료는 없다(SD-10과 같은 조건)
- **놓친 제어 명령의 지연** — 발행 실패·원격 재연결 중·브로커 끊김 중에는 1초(SD-7) 대신 감사 주기가 상한이다(SD-7 예외). 감사 부하는 서버당 주기마다 로컬 방 수(≤300)만큼의 Redis 읽기다 — 방마다 252 감사용 일괄 조회(`RoomAudit.check` — 방 상태·참여자·강퇴를 한 스크립트로 읽는다, room-core) 한 번
- **Redis 스크립트 실패로 남는 접속** — 연결 추가·제거 Lua가 일시 장애로 실패하면 그 (연결, 방) 작업을 서버 메모리 재시도 목록에 넣어 1초마다 다시 부르고, 목록이 넘치면 Redis 자기 색인과 로컬 표의 차이만 맞춘다(생존 원소 유지). Redis 일시 장애 중 끊긴 연결은 재시도가 성공할 때까지 접속으로 남는다(그동안 시청자 수가 부풀고 빈 방·유예가 늦는다). 수용
- **앱 지표 반출 공백** — `yris.*` 앱 지표는 코드에 두되(테스트·로컬 확인용) 운영 반출은 이번 범위 밖이다. 학생 팩 Datadog의 사용자 지정 지표 과금 조건이 확인되지 않아 팀이 사용량 화면을 본 뒤 정한다. 그 전 운영에서 보이는 것은 오토스케일용 연결 수 게이지(CloudWatch, SD-11)와 브로커 끊김 경보뿐이다. 브로커 경보는 브로커 전체 연결 0 또는 지표 없음만 잡는다 — 서버 한 대만 못 붙는 경우는 경보가 없고, 그 서버의 방은 로컬 감사로 정리가 계속된다
- **법무 🔴 ⓑ**(252 SD-9) — 통신비밀보호법 시행령 제41조(로그기록 3개월)가 적용으로 나오면 SD-8(연결 단위 로그 없음)·SD-13을 다시 본다
- **방장 부재 최대 약 100초** — 감지 30~40초 + 유예 60초(SD-3)
- **복구된 방의 빈 방 마감 지연** — 최대 1분(대조 주기), 그 사이 로비에 보일 수 있다. 수용
- **Redis 유실 창** — 위임 기록 보류 목록(252 목록)은 Redis와 함께 잃는다(252 §7과 같은 수용). 재구축 직후 로비 집합 복구(252 30초 대조) 전의 로비 시청자 수 갱신은 무동작이라 1분 대조가 로비 점수를 다시 쓴다
- **발행 직전 서버 사망** — 목록 변화분 스크립트 뒤 발행 전에 서버가 죽으면 그 변화는 다음 변화의 버전 틈으로 스냅샷 재조회가 메우고, 로비 점수는 1분 대조가 다시 쓴다. 처리 서버가 `changeHost` 뒤 기록 제출 전에 죽으면 그 위임 기록은 빠진다 — 기록 실행기 대기열 유실과 같은 수용
- **재접속 폭주 때 목록 전송량** — 방당 N² 바이트 한 번(300명 방 약 10~15MB). SD-9 남는 위험
- **1대 재배포의 재접속 몰림** — 10초 나눠 닫기 + 지터 0~2초(계약 1-3). 한계는 연결 상한(🔴 SD-11)과 함께 부하 실험에서
- **문서 개정** — `infrastructure.md`의 MQ 서술(ActiveMQ 우선·STOMP 릴레이·`mq.t3.micro`)은 이 ARCH 승인 뒤 `/update-context`로 맞춘다

## 8. 비기능 대응 방안

- (→NFR-1) 1초 집행: 강퇴 D-9, 종료 D-10, 방장 변경은 252 `RoomAccess`의 Redis 즉시값 + `room.host-changed`·목록 버전(D-8). 놓친 명령은 감사 주기가 상한(SD-7 예외·D-15)
- (→NFR-2) 여러 대·재배포·축소: Redis 공유(D-3), 죽은 서버 정리(D-5), Redis 유실 재구축(D-6), 나눠 닫기 + 60초 유예 안 재접속(SD-10), 한 대씩 축소(§3 인프라). 브로커 중단은 수용(SD-14)
- (→NFR-3) 정확히 한 번: 연결 Lua 원자·connectionId 멱등(D-4), 스윕 잠금 + 재확인 + `changeHost` 기대 버전(D-4), 시청자 수·목록 변화분 2초 잠금 + 발행 직전 버전 비교(D-8), 252 포트 멱등, 위임 기록 UNIQUE(D-12)
- (→NFR-4) 연결 상한·초과 거부·연결 수 오토스케일: 구조 확정, 값 🔴 SD-11(오토스케일 반영은 cowatch 서버 배포 작업). 인증 전 소켓 상한은 §3, 서버 보호 상한(방 수·사용자 연결 수·수신 속도)은 D-16
- (→NFR-5) IP·클라이언트 정보는 핸드셰이크에서 세션 속성으로(계약 1-5), A 소유 로그·APM 태그는 마스킹(SD-13)
- (→SC-1) 감지 지연은 정상 종료 즉시·조용한 끊김 약 40초(D-1). 부하 테스트(C-09)에 시청자 수 정확도 항목을 더한다
- (→SC-2) 위임·종료 기록(`room_host_handover`, 252 `room`)과 위임 순간 이전 방장의 접속 수로 잰다 — 지표와 INFO 로그 필드 `previousHostConnections`(host-grace가 낸다). 앱 지표 반출이 없어 운영 측정은 로그로 한다(§7)
- (→SC-3) 요청을 받은 서버는 즉시, 원격 서버는 제어 메시지를 소비한 때(1초 안, SD-7)부터 막힌다. 놓친 명령은 감사 주기 안(SD-7 예외·D-15). SC-3은 이 적용 뒤의 전송으로 잰다

## 9. 시퀀스 다이어그램

방장 유예 → 위임 또는 보류 → 빈 방 종료.

```mermaid
sequenceDiagram
  participant S as 서버 A(연결)
  participant R as Redis presence
  participant W as 스윕(아무 서버)
  participant L as 252 RoomLifecycle
  S->>R: 연결 제거 Lua (방장 H의 마지막 연결)
  R-->>S: 마지막 연결·방장 → grace 마감 +60초 등록
  W->>R: 마감 지난 원소 → 방 잠금 → 재확인
  alt 접속 중 후보 있음
    W->>L: hostsElsewhere(후보들) → 다른 방 방장은 맨 뒤
    W->>L: changeHost(앞쪽 후보부터, GRACE_EXPIRED, 기대 방장 버전)
    L-->>W: CHANGED·새 방장·버전 (HostChanged → room.host-changed 방송)
    W->>L: 위임 기록 제출(HANDOVER)
  else 후보 없음
    W->>R: 보류 Lua(접속자 없음 확인 + 보류 표시)
    Note over S,R: H가 아닌 사람의 첫 연결 → 다음 스윕이 위임 / H가 먼저 오면 유지
  end
  W->>L: 빈 방 마감이면 end(EMPTY_TIMEOUT)
```

강퇴 회수와 방 종료 — 제어 큐 경로.

```mermaid
sequenceDiagram
  participant K as 252 강퇴 API
  participant A as 서버 A
  participant MQ as RabbitMQ 제어
  participant B as 서버 B
  K->>A: SessionControl.revoke(방, K)
  A->>A: 대상 연결들에서 그 방 구독을 거두고 you-were-kicked(연결 유지)
  A->>MQ: control.room.{방} REVOKE — 확인 대기(약 150ms)
  MQ-->>A: 확인 (없거나 거부면 예외 → 5xx)
  MQ->>B: REVOKE → 그 방 구독을 거두고 you-were-kicked
  Note over MQ,B: B가 재연결 중이면 ack는 와도 B에 안 닿는다 → B의 감사가 거둔다
  Note over A,B: 종료: RoomEnded 리스너 → control.room.{방} END(room.ended 본문) → 각 서버가 room.ended 방송 뒤 그 방 구독을 거둔다
```

## 10. AI 품질·평가·비용 인프라

해당 없음 — 이 기능에 AI 호출이 없다(`decisions.md D-03`).

## 11. 슬라이스 분해 & 후행 SPEC 매핑

**후행 SPEC 목록**: SPEC-FDH-253-connection · SPEC-FDH-253-presence · SPEC-FDH-253-host-grace · SPEC-FDH-253-room-close · SPEC-FDH-253-bridge · SPEC-FDH-253-infra

| 슬라이스 (SPEC 키) | 도메인 | 커버하는 FR | 유형 | 태스크 키 |
|---|---|---|---|---|
| SPEC-FDH-253-connection | BE (§3 `common.realtime` 전부 — 서버 보호 상한·방 구독 거두기 포함, `ControlPublisher`·`RoomBinding` 포트와 로컬 구현, `LocalRoomEventBus` 내장 브로커 전달, `ChatDelivery`와 기본 빈) | FR-1, FR-2(끊김 감지 훅), FR-8·FR-9(로컬 집행·감사) | 결정론 | FDH-221 |
| SPEC-FDH-253-presence | BE 기반 (presence 키·연결 Lua·스윕 판정 전 분기 — 유예·보류·해소·빈 방·동시 만료·죽은 서버·재구축, 방장 변경 방송 거르기 Lua, 위임 처리기 포트·생존 갱신·시청자 수·로비·확인 발행·`PresenceQuery`·목록 스냅샷·변화분, 보류 호출, 리스너 `RoomCreated` 목록 버전 0·`HostChanged` 확인 발행 예약과 `ensure-timers`) | FR-2, FR-3, FR-4, FR-5·FR-6(연결 Lua·스윕 판정) | 결정론 | FDH-223 |
| SPEC-FDH-253-host-grace | BE (위임 처리기 — 후보 선택·다른 방 방장 맨 뒤로·기대 버전 교체·후보 없음(`NO_CANDIDATE`) 반환·위임 직후 확인, `HostChanged` → `room.host-changed` 방송(거르기 Lua 호출·닉네임 해소), 위임 기록 테이블·`HANDOVER` 제출) | FR-5(위임·방송), FR-10(위임) | 결정론 | FDH-225 |
| SPEC-FDH-253-room-close | BE (`RoomCreated` 타이머·빈 방 종료 처리·1분 대조(읽기 순서·불변식 검사)·회차 완료 종료·`RoomEnded` 종료 알림 발행과 253 키 삭제) | FR-6, FR-7, FR-8, FR-10(종료 — 252 `room` 행) | 결정론 | FDH-226 |
| SPEC-FDH-253-bridge | BE (`RabbitRoomEventBus`·`RabbitControlPublisher`·`RoomBinding` Rabbit 구현·발행·소비 연결 분리·제어 라우팅·재선언과 재연결 감사 호출·기본 빈의 `stub` 이동) | FR-8·FR-9(원격 서버 적용), FR-3·FR-5(방송 전파) | 결정론 | FDH-267 |
| SPEC-FDH-253-infra | 인프라 (브로커만 — Amazon MQ·정비 창·끊김 알림(CloudWatch 경보 → SNS → AWS Chatbot → Slack)·보안그룹·브로커 사용자와 시크릿·RabbitMQ 태스크 주입값. 서비스·오토스케일·지표 권한은 팀원의 cowatch 서버 배포 작업) | — (브리지의 배포 기반, NFR-2) | 결정론 | FDH-268 |
| **미커버 FR** | — | 없음 | — | — |

- **FR-9** — 「강퇴 요청(회수 포트 호출)」은 `SessionControl.revoke` 구현으로 채운다(§5.2)
- **순서 의존** — `connection`이 먼저 로컬 세션 표·instanceId·세션 수명 훅 포트·`ControlPublisher`·`RoomBinding` 포트(로컬 구현)를 깐다. `presence`가 그 훅을 구현하고 위임 처리기 포트를 정의하면 `host-grace`가 구현하고, `room-close`는 presence 스윕·대조 위에 선다. `bridge`는 `connection` 뒤에 Rabbit 구현을 넣고 기본 빈을 `stub`으로 옮긴다 — 그 전 슬라이스는 로컬 구현(서버 한 대)으로 검증한다. 개발은 Testcontainers RabbitMQ, 통합은 `infra`의 브로커. C 채팅의 stub 검증 중 방장 변경 알림과 방 종료 알림은 host-grace·room-close가 들어온 뒤에 돈다 — 그 전에는 stub 조작 API가 사건을 내도 방송하는 리스너가 없다. 나머지는 connection만으로 돈다
- **252 선행** — 모두 room-core 위에 선다. presence 스냅샷 `members`는 비번방 비참여자 단건(FDH-224), room-close 대조는 로비 대조(FDH-227)의 읽기 순서, 회수 통합 검증은 강퇴(FDH-228), 닉네임 실물은 FDH-262에 기댄다. 그 전에는 대체 구현으로 「단독 검증 완료」까지(계약 9-1)
- **252 접점** — 부르고 구현하는 포트는 §5.2, 253 PR의 가산은 §3 Backend 끝. 252 SPEC 문서에서 반영: `changeHost` 기대 방장 버전·결과 반환 · 기록 종류 `HANDOVER`(host-grace 선행) · 기본 빈 처리(`LocalRoomEventBus`는 `stub`으로 이동 — bridge, 무동작 `SessionControl`은 대체 — connection) · 종료 순서와 `stopTimeout` 90초 · `desired_count` 변경 무시·등록 해제 지연 변수화 · 강퇴 SPEC의 `SessionControl` 보호 서술 · room-core의 `SessionControl.revoke` 뜻(그 방 구독 회수)과 JSON 로그. 252 §7의 「접속·타이머는 재접속까지 비어 있다」는 D-6이 보강한다.
- **운영 공개 게이트** — 252와 253을 함께 공개한다. 253 없이는 방이 끝나지 않고 강퇴가 구독을 회수하지 못한다(252 D-12). 조건: 252 8개·253 6개 슬라이스와 cowatch 서버 배포(팀원 작업) 머지, `prod` 프로파일에 대체 빈(`LocalRoomEventBus`·`LocalControlPublisher`) 없음, 브로커 가동, 부하 테스트(C-09)의 집행 지연·시청자 수 정확도 항목 통과. 실제 브리지 부하 측정은 부하 실험 환경에 같은 사양 임시 브로커를 두거나 prod VPC에서 한다 — FDH-244와 정한다
