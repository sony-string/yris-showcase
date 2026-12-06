# Architecture: 같이보기 방 생성·입장·권한

| 항목 | 값 |
|---|---|
| 문서 ID | ARCH-FDH-252 |
| 목적 | 방·참여·방장의 정본을 cowatch-api에 세우고, 웹 로비·방 만들기·참여 흐름, core 닉네임 조회, 인프라를 어떻게 만들지 확정 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-252 (`prd.md`, Approved) |
| 후행 문서 | SPEC-FDH-252-room-core · -private-room · -lobby · -kick · -web-lobby · -web-join · -core-profiles · -infra (§11) |
| 상태 | Approved |
| 최종 수정일 | 2026-10-17 |

> **FE/BE 통합 ARCH · AI·파이프라인 해당 없음.** 표기 — `D-n`(수식 없으면 이 문서 §6) · `decisions.md D-n`(전역) · `C-n`=`constraints.md` · `SD-n`=이 스토리 [decision.md](./decision.md) · `FR/US/NFR/SC-n`=PRD-FDH-252 · 「계약 n-m」=[같이보기 공통 인터페이스 계약](../../context/cowatch/interface-contract.html)의 절 · A·B·C=같이보기 세 담당 영역(방·접속·권한 / 작품·동기화·확장 / 채팅·모더레이션 — 계약 머리말) · W-n=FDH-234 Figma 화면 번호. REST·STOMP·이벤트·오류 형식의 정본은 계약이고, 이 문서는 252가 소유하는 구현 구조와 계약 개정분만 적는다.

🔬 **코드 실측** — 전제 6건

1. **cowatch-api는 템플릿 그대로다** — 커밋 1개, 패키지 `com.yris.template`. Redis·WebSocket·AMQP·actuator·ArchUnit·Testcontainers·JWT 라이브러리가 없고 webflux·h2는 걷어낼 대상이다. ALB 헬스체크 기본 경로가 `/actuator/health`라 actuator 노출이 첫 배포의 조건이다
2. **core 토큰은 HS256, 키는 설정 문자열의 SHA-256 파생**이다(`yris-core-api/.../common/token/SecretKeys.java`). 액세스 토큰 클레임은 `sub`(users.uid)·`iat`·`exp`, 리프레시 토큰은 여기에 `jti`가 더해진다. FDH-103이 액세스·리프레시 서명 키를 나눴다(core·인프라 develop 반영). core 검증기는 `purpose`(가입 티켓)만 거부하고 `jti`는 보지 않으며, 블랙리스트는 재발급 경로에서만 조회한다(`auth.md`). 서명 시크릿은 `<redacted>`의 `access_signing_secret`(액세스 토큰용)
3. **core에 서비스 간 경로가 없다** — `controller.internal` 0건, 내부 ALB·Service Connect·Cloud Map 0건, 서비스 보안그룹은 ALB 인그레스만 허용. core의 ArchUnit 룰 7·8 테스트는 내부 컨트롤러·DTO 이름이 `Internal`로 **시작**하길 요구해 문서 정본(`backend-module.md` — `…InternalController` 접미)과 어긋난다
4. **Redis는 단일 노드 한 벌**(`yris-prod-redis`, cache.t4g.micro, 페일오버 없음, 파라미터 그룹 `default.redis7` — 축출 정책은 TTL이 붙은 키만 대상)을 core의 RT 블랙리스트·레이트리밋이 쓰고 있다
5. **금칙어 판정기**는 core `users.moderation`의 7개 클래스 묶음(`NicknameModerator`·정규화·목록·허용어 등)과 목록 파일 두 개다(금칙어 [비공개]개·허용어 [비공개]개). 목록 경로가 `users/moderation/`으로 코드에 박혀 있다
6. **core-web에 무한 스크롤·WebSocket·확장 메시징 선례가 없다** — `/cowatch`는 FDH-26의 알림 신청 티저다. 인증 요청은 `lib/api-client.ts`가 `VITE_API_BASE_URL` 하나로 모든 요청에 쿠키를 실어 보내고, 메인·큐레이션·알림 신청 조회는 직접 fetch한다

## 1. 개요 & 설계 원칙

cowatch-api에 `room` 도메인을 세워 방 생성·입장·로비·강퇴를 REST로 제공한다. 열린 방의 현재값(방 상태·참여·강퇴·방장)은 Redis가 정본이고 요청 경로는 Redis만 탄다. 끝난 방은 Redis에서 지우고 RDS가 답한다. RDS `yris_cowatch`는 방 정의와 기록을 담고, 방이 있다는 사실의 정본(LIVE 행)이다. Redis에서 빠진 방은 언제든 RDS로 되살린다. 로비는 필터마다 Redis 정렬 집합을 실시간으로 두고 커서 다음 24개를 꺼낸다. 웹(core-web)은 입장을 판정·실행하고 성공한 방을 확장에 넘긴다. 닉네임은 core 내부 API를 사설 경로로 부른다. 연결·접속·방장 위임·자동 종료는 FDH-253이 맡는다.

**핵심 원칙**
- **열린 방은 Redis, 기록과 끝난 방은 RDS** — 방 행 쓰기(생성·방장 교체·종료)는 Redis보다 먼저 RDS에 동기로 하고(D-6), 참여·강퇴 기록은 이벤트 리스너가 뒤에서 넣는다
- **판정은 스크립트 한 번** — 생성·입장·강퇴·종료·방장 교체는 각각 Redis Lua 한 번으로 판정과 반영을 끝내고, 강퇴·종료가 입장보다 우선한다(D-4)
- **253과는 포트와 사건으로** — Redis 정본을 바꾸는 스크립트와 포트는 252가 정의하고 253이 호출·구현한다(D-12). 253은 `RoomLifecycle`로 RDS 방 행과 Redis를 함께 바꾸고, 252는 그 사건으로 로비 요약만 고친다(SD-1)
- **입장 판정은 웹, 패널은 확장** — SD-14. 거절된 방 때문에 넷플릭스 탭이 열리지 않는다
- **조회 경로에 AI 없음** — `decisions.md D-03`

## 2. 기술 제약 & 목표

| 항목 | 값 |
|---|---|
| 성능 목표 | 로비 목록 p95 < 300ms · 생성·입장 p95 < 500ms · 강퇴 응답 p95 < 300ms(구독 회수 1초는 FDH-253). 입장 응답은 클릭 후 5초 안에 확장에 넘길 수 있어야 한다(SD-14) |
| 제약 | C-1 — 로비·방 정보의 회차는 번호·제목까지(NFR-5). C-4 — 비밀번호 원문 미저장(D-3). 방 ID는 추측 불가(계약 1-1). 서비스 간 FK 없음(`decisions.md D-15` 6항) |
| 규모 | 동시 LIVE 방 ≤ 300 · 로비 조회 피크 100 req/s(10월 광고 랜딩) · 입장 20 req/s. 이 값이 부하 테스트 시나리오다(노션 C팀 티켓 C-09) |
| 처리 모드 | 온라인 동기(REST) + 같은 프로세스 비동기 기록(이벤트 리스너) + 30초 주기 대조(복구·청소) |
| 비용 목표 | 해당 없음 — AI 호출 없음. 인프라는 온디맨드 태스크 1대 기본(D-9) |

## 3. 시스템 구조 & 컴포넌트

### Frontend — `yris-core-web`

- **라우트**: `/cowatch`(로비 — 탭·작품·검색어·정렬은 search params, `validateSearch` + Zod) · `/cowatch/rooms/$roomId`(로비 위 방 모달 — 주소 진입) · `/cowatch?create=1`(방 만들기 모달 — FDH-234 복귀 화면의 「만들기 이어 하기」가 여기로 온다). FDH-26 티저(`cowatch.tsx`)는 로비로 교체한다. 메인(`index.tsx`)의 「준비중」 배너 자리에 `CowatchSpotlight`를 심는다(FR-12 · FDH-26 역반영)
- **비회원 진입**: 비회원이 로비에 들어오면 세션 확정 뒤 로그인 창을 한 번 띄우고, 닫으면 로비를 그대로 둔다(FDH-28 SD-2). 주소 진입·참여하기·방 만들기에서 비회원이면 방 조회 없이 로그인 창(E4)을 먼저 연다 — 방 주소·만들기 주소로 들어오면 이 창만 뜬다. 웹이 돌아올 대상을 탭 저장소에 두고 로그인 착지 뒤 복원하며, 로그인 없이 창을 닫으면 지운다(core 변경 없음 — FDH-28 역반영, US-2-4)
- **데이터**: `api/cowatch-rooms.ts`의 queryOptions — 로비는 `infiniteQueryOptions`(커서 이어 받기, `staleTime` 30초 — D-2), 방 단건 조회, 생성·입장 mutation. `schemas/cowatch.ts`에 Zod 스키마, MSW 핸들러는 계약 8-1 픽스처를 쓴다
- **API 주소**: cowatch는 별도 호스트라(D-1) 두 번째 주소 변수 `VITE_COWATCH_API_BASE_URL`을 둔다. 공용 fetch 래퍼에 호출별 대상 주소 인자를 더하고, cowatch 요청은 쿠키를 싣지 않는다. 401이면 core에서 재발급받아 다시 보내며 재발급은 늘 core로 간다. 주소 변수 규약은 `frontend/conventions.md`. 두 변수(주소·확장 ID)는 배포 워크플로가 빌드에 넣는다
- **확장 메시징**: `lib/cowatch-extension.ts`가 계약 4-3의 확인(`ping`)과 넘김(`open-room`)을 감싼다. 로비·메인 같이보기 블록·방 모달·만들기 모달이 뜰 때 확인해 결과를 화면 수명 동안 들고 있고, 클릭 핸들러는 입장 응답을 받자마자 그 안에서 넘긴다. 클릭과 넘김 사이에 `window.open` 같은 사용자 활성화 소비 API를 부르지 않는다. 확장 ID는 `VITE_COWATCH_EXTENSION_ID`
- **화면**: Figma 「💻 FDH-252 같이보기 방 생성·입장」이 정본이다. 설치 안내·복귀(W10·W10b·W11·W12)와 패널은 FDH-234·232 소유

### Backend — `yris-cowatch-api`

패키지 `com.yris.cowatch`, 단일 모듈 + 도메인 패키지 3레이어(`decisions.md D-16`). 이 스토리는 `room` 도메인과 `common`의 기반을 만든다.

- **`room.controller.external`** — `RoomController`(생성·입장·단건·내 참여·강퇴) · `VisitorRoomController`(`GET /v1/visitors/rooms` — 인증 인자를 선언하지 않는다)
- **`room.service`**
  - `RoomCommandService` — 생성(D-5 순서)·입장(시도 횟수 → 비밀번호 대조 → 입장 Lua → 이벤트)
  - `KickService` — 강퇴 Lua → 세션 회수 포트(D-12)
  - `RoomLifecycle` — 253이 부르는 쓰기 포트. RDS 방 행을 먼저 고치고(동기) 종료·방장 교체 스크립트를 실행한 뒤 `RoomEnded`·`HostChanged`를 낸다. 멱등이고 실패는 253에 오류로 돌려 다시 부르게 한다(D-6·D-12)
  - `LobbyService`(필터 집합에서 커서 다음 24개·검색·작품 후보·방장 닉네임) · `LobbyReconciler`(30초 주기·잠금 잡은 1대 — RDS 열린 방 중 빠진 방 복구, 요약 없는 집합 멤버와 종료 1분 지난 방의 남은 키 청소)
  - `RoomAccessImpl`(계약 3-1, B·C가 부른다) · `RoomProjectionListener`(참여·강퇴 행·로비 요약 투영 — D-6) · `RoomRestorer`(방 단위 복구 — D-8)
- **`room.repository`** — JPA(`RoomRepository`·`RoomParticipationRepository`)와 `RoomRedisRepository`(키 규약·Lua 스크립트 — §4.2)
- **`room.moderation`** — core 판정기 7개 클래스와 목록의 이식본(SD-6). 리소스 경로를 `room/moderation/`으로 바꾸고, 이식 뒤 core와 동기화하지 않는다
- **`common`**
  - `security` — core 서명 키로 액세스 토큰을 로컬 검증하는 필터 + `@AuthenticatedUser UUID` 인자 해석기(필터는 401을 던지지 않고 해석기가 던지는 core 구조). 서명·만료·`sub`(UUID) 필수, **`jti`·`purpose`가 있는 토큰은 거부**(리프레시 토큰·가입 티켓 차단, D-13)
  - `exception` — ProblemDetail·슬러그(계약 1-3) · `web` — CORS(웹 origin, 쿠키 없음) · `profile` — `DisplayNameResolver` 구현(core 내부 API + Redis 캐시 10분, 계약 2-3)
  - `event` — `RoomEventBus`(계약 5-1)와 세션 회수 포트 `SessionControl`. 둘 다 인터페이스는 252, 구현은 FDH-253이다(D-12). 253 전 대체 구현은 `LocalRoomEventBus`와 무동작 `SessionControl`(실시간 연결이 아직 없다). `RoomLifecycle`·`SessionControl`은 A 내부 포트라 계약에 싣지 않는다
  - `stub` — 계약 9-1 대체 구현(`stub` 프로파일 한정). room-core 이후에는 `RoomAccess`도 Redis 구현을 쓰고, 조작 API `/host`·`/end`는 `RoomLifecycle`을 실제로 부르고, `/kick`은 현재 방장을 실행자로 강퇴 서비스를 부르며, `/reset`은 열린 방마다 `RoomLifecycle.end`(대체 전용 사유 `RESET`)를 부른다
  - 관측 — actuator health·Micrometer. 로그는 Boot 내장 구조화 로그로 한 줄 JSON(직접 만든 포매터 없음). 추적·로그 상관관계는 core처럼 Datadog 자바 에이전트가 맡는다(앱 코드 없음)
- **B 의존** — 같이보기 작품(`cowatchTitleId`)의 지원 여부·회차 범위 검증과 스냅샷의 `anime`은 B의 `CatalogClient.findSupportedTitle`(계약 6-1)을, `sync`는 `SyncStateProvider`(계약 6-2)를 부른다. 스냅샷은 만들 때마다 부르고, 로비 요약은 생성 때 받은 작품 값(`cowatchTitleId`·이은 `animeId`·작품명·목록용·배너용 포스터 키)을 담는다. B는 core를 부르지 않고 같은 `yris_cowatch`를 읽으므로 작품 조회 실패는 RDS 장애와 같다. B 구현 전에는 대체 구현(계약 9-1)
- **스레드** — 기록 실행기·보류 반영·로비 대조·요약 투영은 저마다 작은 전용 풀을 갖는다(빈 아님, `@Scheduled`·`@Async` 없음). 풀별 크기·격리 대상은 [ARCH-FDH-253](../fdh-253-실시간-접속-참여상태/architecture.md) §3 「서버 스레드 구성 — 벌크헤드」 표가 252·253을 함께 적는다
- **테스트** — Testcontainers PostgreSQL·Redis 단일 엔진(`backend/testing.md`), ArchUnit 구조 룰 8종은 스캐폴딩 첫 PR부터(`backend/conventions.md`, 룰 7·8은 문서 정본의 접미형)

### Backend — `yris-core-api`

- `users.controller.internal.UserProfileInternalController` — `GET /v1/internal/users/profiles?ids=`(최대 100개 UUID). 응답은 `UserProfilesInternalResponse`(`userId`·`nickname`·`nicknameCode`), 탈퇴(soft delete) 사용자와 없는 ID는 결과에서 뺀다. core 첫 내부 API다. core는 두 번째 커넥터(내부 포트 8081)를 열고 내부 컨트롤러는 그 포트로 들어온 요청만 받는다(8080이면 404 — SD-15)
- `UserProfileRepository`에 uid 목록으로 프로필을 한 번에 읽는 조회를 더한다. 인증 인자를 선언하지 않고, 방어는 내부 포트 분리와 네트워크가 맡는다(SD-15)
- ArchUnit 룰 7·8 테스트를 문서 정본(접미형)에 맞게 고친다(§ 코드 실측 3)

### 인프라 — `yris-infra`

인프라 슬라이스는 A 몫만 담는다. cowatch-api 한 서비스에 A·B·C가 함께 올라가는 공통 작업은 슬라이스 밖이다.

- **사설 경로(A)**: Cloud Map 사설 DNS 네임스페이스에 core-api를 등록하고(`modules/ecs-service` 등록 변수 가산), cowatch는 그 이름으로 core 내부 포트 8081을 부른다. JVM DNS 캐시를 짧게 두고 호출은 1회 재시도. core 컨테이너 포트 매핑에 8081을 더하고 보안그룹은 cowatch → core 8081만 연다. ALB 대상 그룹은 8080 그대로라 공개 입구에서 8081로 갈 길이 없다. 공개 ALB에 경로 차단 규칙은 두지 않는다(SD-15)
- **서명 키·DB(A)**: JWT는 `<redacted>`의 `access_signing_secret`만 cowatch 태스크에 주입한다(리프레시·티켓 키는 주지 않는다). `yris_cowatch`와 로그인 계정 `cowatch_api`(자기 DB 한정)를 기존 선례대로 수동 SQL로 만들고 `<redacted>`에 넣는다. 보안그룹 cowatch → RDS 5432. 스키마는 cowatch-api Flyway가 만든다
- **공통(cowatch 서버 배포 — 팀원 담당)**: `cowatch-api` 서비스(온디맨드, 기본 1대 + 오토스케일 — D-9, vCPU·메모리는 팀 실측값, Datadog 사이드카) · 모듈 가산(헬스체크 유예 300초 · 컨테이너 종료 대기 90초 — 웹 요청 마무리·253 연결 나눠 닫기·브리지 발행 비우기·접속 정리·기록 대기열 드레인의 최악 합 약 73초를 덮는 값 · 오토스케일 변수 · `desired_count` 변경 무시 — `ignore_changes`는 리터럴만 받아 서비스별로 켤 수 없으므로 오토스케일 서비스용 리소스 블록을 따로 두고 `count`로 고른다(core·admin 불변) · 대상 그룹 등록 해제 지연 변수화, 값은 이 작업이 재배포 실측(ARCH-253 §7) 뒤 정한다) · ECR `yris/cowatch-api` · 배포 역할(OIDC) · Dockerfile(core처럼 Datadog 자바 에이전트) · 태그 배포 워크플로 · Route53 `cowatch.yris.live` · ALB 호스트 규칙(`/v1/*`·`/ws`, 와일드카드 인증서) · 보안그룹 cowatch → Redis 6379 · ALB 전체 공개
- **작품 커버 주소(A)**: cowatch 태스크에 `YRIS_ASSET_BASE_URL`(admin-api와 같은 값, `asset.yris.live`)을 주입한다. B의 작품 조회(계약 6-1)는 포스터 S3 키(목록용 `coverAssetKey`·배너용 `bannerAssetKey`)만 주고, cowatch가 이 주소를 붙여 `coverAssetUrl`·`bannerAssetUrl`을 만든다. 배너 키가 없으면 배너 주소를 목록용 키로 만들고, 둘 다 없으면 null이다(FDH-230 SD-25). 운영 core-api의 같은 변수가 아직 자리표시인 것은 core 사용자 웹 커버의 일이라 이 스토리 밖이다
- **A의 253 몫(ARCH-253)**: RabbitMQ 브로커(Amazon MQ)와 서버 간 브리지, 재배포 연결 드레인, 오토스케일이 쓰는 연결 수 지표(오토스케일 자체는 위 공통 작업)

### AI · 파이프라인
해당 없음.

### 다이어그램
```mermaid
graph LR
  W[core-web 로비·모달] -->|REST| CW[cowatch-api room]
  W -->|ping·open-room| X[크롬 확장 - FDH-234]
  X -->|REST 멱등 입장| CW
  CW -->|Lua 스크립트| R[(Redis 공유 노드)]
  CW -->|방 정본·기록·복구 원천| DB[(RDS yris_cowatch)]
  CW -->|사설 DNS| CO[core-api 내부 프로필]
  CW -.->|CatalogClient·SyncStateProvider| B[B sync 도메인]
  S[FDH-253 연결·접속·타이머] -.->|RoomLifecycle·시청자 수 포트 호출·SessionControl 구현| CW
```

## 4. 데이터 모델

### 4.1 RDS `yris_cowatch` (Flyway 소유: cowatch-api)

**`room`** — 방 한 행이 생성 기록이다. 방 행 쓰기(생성·방장 교체·종료)는 Redis보다 먼저 동기로 하고, 생성은 생성자 참여 행과 한 트랜잭션이다(D-6). 지우지 않는다.

| 열 | 타입 | 비고 |
|---|---|---|
| `id` | BIGINT identity PK | 내부 전용 |
| `room_uid` | UUID UNIQUE | 대외 방 ID(v7). API가 `r_` + 32자로 바꾼다(계약 1-1) |
| `title` | VARCHAR | 형식 검증·금칙어 통과분 |
| `visibility` | VARCHAR | `PUBLIC`·`PRIVATE`(`backend/conventions.md` enum 규약) |
| `cowatch_title_id` · `start_cowatch_episode_id` · `end_cowatch_episode_id` | BIGINT | 같이보기 작품·회차 논리 참조(B 소유, 계약 1-1). 이은 우리 작품 ID(`animeId`)는 두지 않는다 — 스냅샷은 매번 `CatalogClient`로 받고, 로비 요약은 생성 때 값을 담는다 |
| `join_code_hash` | VARCHAR NULL | BCrypt(D-3). 공개방은 NULL |
| `created_by` | UUID | 생성자(users.uid) |
| `host_uid` · `host_version` | UUID · BIGINT | 현재 방장·방장 버전. `RoomLifecycle.changeHost`가 Redis보다 먼저 갱신(RDS가 새 버전을 정함) — 복구 원천 |
| `status` · `end_reason` | VARCHAR | `LIVE`·`ENDED` / 종료 사유(계약 4-4). 방이 있는지·끝났는지의 정본. `RoomLifecycle.end`가 Redis보다 먼저 쓴다 |
| `created_at` · `ended_at` · `updated_at` | timestamptz | |

- 색인 `idx_room_live_host` — `host_uid`, `status = 'LIVE'`인 행만. 방장 방 수 상한과 위임 후보 가리기가 쓴다(D-5)

**`room_participation`** — 방·사용자당 한 행. 참여 기록이자 강퇴 기록이다.

| 열 | 타입 | 비고 |
|---|---|---|
| `id` | BIGINT identity PK | |
| `room_id` | BIGINT FK → room | |
| `user_uid` | UUID | 탈퇴 뒤에도 남아 익명 기록이 된다(SD-9) |
| `joined_at` | timestamptz | 첫 입장. 생성자는 생성 시각 |
| `kicked_at` · `kicked_by` | timestamptz · UUID NULL | 강퇴 기록(US-6-4). 실행자는 사건의 `kickedBy` |
| UNIQUE(`room_id`, `user_uid`) | | 기록 적재는 이 키로 upsert(D-6) |

FDH-253이 이 테이블에 열(마지막 이탈 시각 등)을 더할지는 ARCH-253이 정하고, 더한다면 자기 마이그레이션으로 한다. 위임 기록 테이블은 253이 따로 만든다.

```mermaid
erDiagram
  room ||--o{ room_participation : "참여·강퇴"
```

### 4.2 Redis (공유 노드, 키 규약 계약 3-3)

열린 방의 키에는 TTL을 달지 않는다. 공유 노드의 축출 정책은 TTL이 붙은 키만 지우므로 정본이 축출되지 않는다. 방 단위가 아닌 키(로비 요약·필터 집합·작품 집계·보류 목록)도 TTL 없이 두고 종료 스크립트와 대조 작업이 정리한다. TTL이 붙는 키는 생성 잠금·시도 횟수·닉네임 캐시·대조 잠금처럼 잃어도 되는 것뿐이다. 방이 끝나면 종료 스크립트가 A의 방 키를 즉시 지우고, 끝난 방 판정(종료 후 24시간 `ENDED`, 그 뒤 404)은 RDS가 한다(D-11). B·C 키의 정리와 TTL은 각자 `RoomEnded`로 정한다.

| 키(요지) | 내용·규칙 | 쓰는 쪽 |
|---|---|---|
| 방 상태 hash | 상태·공개 여부·비밀번호 해시·방장·방장 버전·범위 | 생성 스크립트(252) · 종료·방장 교체 스크립트(252 정의, 253이 `RoomLifecycle`로 호출) · 복구(D-8) |
| 참여자 set · 강퇴 set | 입장·강퇴 Lua가 함께 다룬다 | 252 |
| 입장 순서 zset | 점수 = 첫 입장 시각, 재입장은 덮지 않는다. 생성 때 생성자를 넣고 강퇴 Lua가 함께 뺀다. 253의 위임 후보 순서(동률 처리는 253) | 252 |
| 로비 요약 hash(방 ID → 요약 JSON) | 로비 응답의 방 정보. 현재 회차 칸 포함(§5.1). 방장은 uid만 두고 닉네임은 로비 요청이 그 페이지 방장만 해소한다. 리스너 갱신은 요약이 있는 방에만 | 252 — 생성 스크립트가 쓰고 `HostChanged`·`EpisodeChanged` 리스너가 고친다. 종료 스크립트가 지운다 |
| 필터별 정렬 zset(방 ID → 시청자 점수 · 생성 점수) | 필터는 전체·방 종류·작품·작품×방 종류이고(작품은 `cowatchTitleId`), 방 하나가 네 필터 × 두 정렬 = 여덟 집합에 든다(D-2). 점수의 동률은 방 일련번호(생성·복구 때 카운터에서 받아 방 상태에 둔다)로 깬다. 시청자 점수는 생성 때 0이고 253은 포트로 기존 멤버만 고친다. 로비·단건의 시청자 수 원천(253 전엔 0) | 넣고 빼기는 252 스크립트, 시청자 수는 253이 252 포트로 |
| 작품 집계 hash 둘(같이보기 작품 ID `cowatchTitleId` → 열린 방 수 · 작품 `{animeId, title{ko, en}}` — `animeId`는 이은 우리 가이드 작품, 없으면 null) | 로비 작품 필터 후보(`facets.animes[]`). 생성·종료·복구 스크립트가 함께 올리고 내리며 0이면 지운다 | 252 |
| 생성 잠금(사용자별, 수 초) | 소유 토큰으로 걸고 풀기(D-5) | 252 |
| 비밀번호 시도 횟수(사용자별 — 모든 비번방 합산, [비공개]) | 대조 전에 원자적으로 올리고 성공하면 되돌린다(결과적으로 틀린 횟수). 코드 없는 멱등 입장은 타지 않는다(D-3) | 252 |
| 기록 보류 목록 | 재시도를 다 쓴 참여·강퇴 기록(253의 위임 기록도 같은 목록 — 종류마다 작성기가 SQL을 정한다). 주기 작업이 RDS에 반영하고 지운다. RDS 장애 대비용이며 Redis가 비면 함께 잃는다(§7) | 252 |

- 비밀번호 해시를 방 상태 hash에도 두는 것은 입장 경로가 RDS를 타지 않게 하려는 것이다. 응답·로그에는 싣지 않는다(SD-2)
- 내 참여 방 조회(`GET /v1/participations`)는 사용자별 색인 없이 열린 방(≤300)의 참여자 set을 파이프라인으로 확인한다. 방이 수천 개가 되면 색인을 더한다

**불변식**
- 한 방·한 사용자는 참여자 set과 강퇴 set에 동시에 있을 수 없다(Lua 원자)
- 방장은 참여자 set에 있고 강퇴 set에 없다
- 강퇴 set에 있으면 그 방이 열려 있는 동안 입장이 성공하지 않는다
- Redis에 없는 방은 입장·조회·강퇴와 `RoomAccess`(find·require 계열)가 RDS로 판정한다. RDS에 LIVE면 그 방을 복구하고 진행하고(D-8), 끝난 방은 `room-ended`·`ENDED`(종료 후 24시간), 없는 방은 404다. 요청 경로에서 방을 종료시키는 일은 없다

**생성 조건** — 생성 시점에 내가 방장인 LIVE 방 수(위임받은 방 포함)가 상한 미만일 때만 만든다. 위임은 다른 열린 방의 방장을 맨 뒤로 미루고 다른 후보가 없을 때만 넘기므로(253 SD-3) 그때만 상한을 넘고, 그 사람은 새 방을 만들 수 없다. 셈은 RDS 방 행이고, 같은 사람을 두고 생성과 방장 교체가 겹치면 사람 잠금이 줄을 세운다(D-5).

**상태 전이** — 방: `LIVE → ENDED`(`RoomLifecycle.end`가 RDS를 먼저 쓰고 Redis 방 키를 지운다). 참여: 없음 → 참여(입장) → 강퇴(재입장 불가). 명시적 퇴장은 비목표라 전이가 없다

## 5. 인터페이스 & 계약

### 5.1 REST (정본: 계약 4-2)

| 메서드 | 경로 | 설명 | 인증/멱등 |
|---|---|---|---|
| POST | `/v1/rooms` | 생성. 생성자 자동 입장·방장 | 필수 / 비멱등(생성 잠금 — D-5) |
| POST | `/v1/rooms/{id}/join` | 입장. 참여자가 코드 없이 오면 통과, 코드가 오면 검사 | 필수 / 멱등 |
| GET | `/v1/rooms/{id}` | 단건 스냅샷. Redis에 없으면 RDS로 판정 — 열려 있으면 복구, 종료 후 24시간 `ENDED`, 그 뒤 404 | 필수 |
| GET | `/v1/participations` | 내가 참여 중인 LIVE 방 | 필수 |
| GET | `/v1/visitors/rooms` | 로비 목록. 커서 기반 24개 고정, 정렬 `sort`, 검색 `title`. 공개방·시청자순 첫 응답의 상위 5개가 메인 블록 | 없음 / 레이트리밋 없음(SD-17) |
| POST | `/v1/rooms/{id}/kick` | 강퇴. 이미 강퇴된 대상은 200 | 필수·방장 / 멱등 |

**계약 개정분** — 이 ARCH와 함께 계약 HTML을 고친다.
- 작품·회차 참조(계약 4-1·4-2 — B의 계약 6-1을 따른다): 방 스냅샷·방 요약의 `anime`은 `{cowatchTitleId, animeId(이은 우리 작품, nullable), title {ko, en}, coverAssetUrl, bannerAssetUrl}`이고, 회차 참조(`episodeRange.start`·`end`, `nowEpisode`, `sync.episode`)는 `{cowatchEpisodeId, season, episode}`다. 가이드 여부 칸은 작품·회차 어디에도 없다. 생성 요청은 `{title, visibility, cowatchTitleId, episodeRange:{startCowatchEpisodeId, endCowatchEpisodeId}, joinCode?}`이고 범위는 그 작품의 회차 안에서 (시즌, 화) 순서로 시작 ≤ 끝이다. 로비 필터 파라미터는 `cowatchTitleId`, 작품 후보는 `facets.animes[]` = `{cowatchTitleId, title {ko, en}, roomCount}`
- 로비 행: 요약에 현재 회차 `nowEpisode` 가산(B의 `EpisodeChanged`로 갱신), 「IP 기준 레이트리밋」 삭제(SD-17)
- 서버 안 이벤트(계약 3-3): `MemberKicked`에 실행자 `kickedBy` 가산, `RoomJoined`는 생성자에게 내지 않는다(`RoomCreated`가 대표)
- 강퇴 행: 종료 방은 `room-ended`, 이미 강퇴된 대상은 200, 자기 자신은 거부
- Redis 키 규약: 안전망 TTL 문구를 D-11로 교체(열린 방 TTL 없음, 종료 즉시 A 키 삭제, 끝난 방은 RDS, B·C 키 정리·TTL은 각자 `RoomEnded`)
- 대체 구현(계약 9-1): room-core 이후 `RoomAccess`는 Redis 구현, `/host`·`/end`는 실제 방장 교체·종료, `/kick` 실행자는 현재 방장, `/reset`은 열린 방을 `RESET`으로 종료
- 회차 완료 흐름(계약 ④ 그림): A 리스너가 `RoomLifecycle.end`로 RDS 종료 → Redis 방 키 삭제 → `RoomEnded`

**오류 슬러그** — 계약 3-4의 `room-not-found`·`room-ended`·`kicked`·`join-condition-failed`·`not-host`·`not-a-member`·`episode-range-invalid`·`anime-not-supported`·`invalid-request`를 쓴다. 더할 다섯 가지의 이름은 SPEC에서 정해 계약 3-4에 가산한다.
- 방제 금칙어(422)
- 방장 방 수 상한(409)
- 생성 진행 중(409, 생성 잠금)
- 비밀번호 시도 초과(429 + `retryAfterMs`)
- 자기 자신 강퇴(422)

Redis·RDS 장애는 5xx다. B 작품 조회(`CatalogClient`)도 같은 RDS를 읽으므로 그 실패는 RDS 장애와 같이 5xx이고 따로 슬러그를 두지 않는다. Redis에 없는 방은 그 자리에서 복구하므로 재구축 대기 응답은 없다(D-8).

### 5.2 서버 안 이벤트·포트 (정본: 계약 3-3·6-3)

| 이벤트·포트 | 발행·호출 | 252의 반응 |
|---|---|---|
| `RoomCreated` | 252 | 없음 — 방 행·생성자 참여 행은 생성 요청이 이미 썼다(B가 초기 동기화 상태를 만든다) |
| `RoomJoined` | 252 — 입장 Lua가 "새 참여"를 돌려줄 때만 | `room_participation` upsert |
| `MemberKicked` | 252 | 참여 행에 강퇴 기록 · 방송 `room.member-kicked`(RoomEventBus) |
| `RoomLifecycle.end` · `changeHost` · `changeHostUnlessHostingElsewhere` | 253이 호출 | RDS 방 행 갱신(동기) → 종료·방장 교체 스크립트 → `RoomEnded`·`HostChanged` 발행. 멱등 — `end`는 이미 끝난 방도 성공으로 보고 사건을 다시 낼 수 있다(소비자는 멱등). `changeHost`는 기대 방장 버전을 받아 다르면 바꾸지 않고, 결과(`CHANGED`·`SAME`)와 현재 (방장, 버전)을 돌려준다. 새 방장이 다른 LIVE 방의 방장이어도 바꾼다. `changeHostUnlessHostingElsewhere`는 같되 그때 아무것도 바꾸지 않고 `HOST_ELSEWHERE`다(D-5). RDS를 바꾼 호출은 늘 `CHANGED`를 받는다. 키가 없으면 복구 뒤 다시 돌리고 Redis를 DB 방장에 맞추며, 끝난 방·없는 방은 오류다 |
| `RoomLifecycle.hostsElsewhere` | 253 위임 처리기가 호출 | 넘겨받은 사용자 중 이 방이 아닌 LIVE 방의 방장을 RDS 한 번으로 돌려준다 — 처리기가 맨 뒤로 미룬다(D-5) |
| `RoomLifecycle.alignHostIfAhead` | 253 위임 처리기가 넘길 후보 없이 끝날 때 호출 | RDS 방장 버전이 기대값보다 앞서 있으면(교체가 RDS에만 커밋됨) RDS 값으로 방장 교체 스크립트를 돌려 `HostChanged`를 내고 결과를 돌려준다 |
| `HostChanged` | 252(포트 성공 시) | 로비 요약 방장(RDS 방 행은 포트가 이미 고쳤다) |
| `RoomEnded` | 252(포트 성공 시) | 없음 — RDS 방 행은 포트가, 방 키·요약·필터 집합·작품 집계는 스크립트가 이미 처리했다 |
| `LobbyViewerCount.update` | 253이 호출(시청자 수가 바뀔 때) | 방 상태의 작품·공개 여부·일련번호로 네 시청자 집합을 한 스크립트에서 고친다 — 기존 멤버만, 끝난 방은 무동작 |
| `EpisodeChanged` | B | 로비 요약 `nowEpisode`(요약이 있는 방만) |
| `SessionControl.revoke` | 252 강퇴가 응답 전에 호출 | 구현은 253(그 방 구독 회수·안내 — 제어 큐), 그 전엔 대체 구현 |

강퇴 API는 응답 전에 두 가지를 한다 — 강퇴 Lua(호출자=현재 방장·대상≠방장 확인, 참여·입장 순서에서 제거 + 강퇴 표시)와 `SessionControl.revoke`. `MemberKicked`는 기록·방송용이고 253이 회수 계기로 쓰지 않는다.

### 5.3 core 내부 API (정본: 계약 2-3)

내부 포트 8081로 `GET /v1/internal/users/profiles?ids=` → `{items:[{userId, nickname, nicknameCode}]}`. 없는 사용자는 빠지고 호출자는 닉네임을 null로 낸다. cowatch는 방장 닉네임(로비·방 스냅샷)에 이 결과를 Redis 캐시로 쓰고(10분 신선도, core 장애 때는 1시간 안의 이전 값 — 없으면 null), 호출 한 번은 재시도를 합쳐 300ms 안에 끝낸다. 추적 헤더(traceparent)는 Datadog 에이전트가 싣는다. 방어는 내부 포트 분리(8080이면 404 — 핸들러·소켓 포트로 판정) + 사설 DNS + 보안그룹 8081(SD-15)이고, 8080 404 확인은 core-profiles 테스트에 둔다.

### 5.4 웹 → 확장 (정본: 계약 4-3 · SD-14)

- 확인은 화면이 뜰 때 미리, 넘김은 입장·생성 성공 직후 클릭 후 5초 안에 보낸다
- 공개방: 「참여하기」 → 입장 → 넘김. 비번방: 모달 「참여하기」 → 코드 포함 입장 → 넘김(한 번 클릭). 방 만들기: 생성 → 완료 화면 「방 입장하기」 → 넘김
- 미설치이거나 웹과 확장의 규약 번호 차이가 2 이상이면(FDH-234 SD-11 — 차이 1은 통과, 확장이 뒤처지면 업데이트·웹이 뒤처지면 새로고침 안내) 입장·생성 요청 없이 FDH-234 설치 안내로 보낸다. 만들던 입력값은 같은 탭 저장소에 둔다

### 5.5 FE 소비 관점

로비 무한 스크롤은 Figma Spec 1a(미리 받기·roomId 중복 제거)를 따른다. 입장·생성은 버튼을 요청 중 비활성화한다. 거절 슬러그별 화면 — 틀림 3b · 시도 초과 3c · 강퇴 3d · 종료 W12(FDH-234) · 없는 방 4b · 금칙어·상한 2e·2f. 낙관적 업데이트는 쓰지 않는다.

## 6. 주요 기술 결정 & 근거

> 전역감·상속 결정은 복제하지 않는다 — [decision.md](./decision.md)의 SD-6(금칙어 판정기 복사)·SD-14(인계)·SD-15(내부 API 방어)·SD-17(로비 레이트리밋 없음)이 정본이다. 아래는 이 ARCH 고유의 결정이다.

### D-1: cowatch는 전용 호스트 `cowatch.yris.live` (→FR-4 · FR-11)
- REST와 `/ws`를 한 호스트로 받아 core와 `/v1` 이름 공간이 섞이지 않고 엔드포인트를 더해도 ALB를 고칠 일이 없다. 대가는 웹의 두 번째 API 주소 변수, 확장 호스트 권한, CORS(쿠키 없음). 기각: `api.yris.live` 경로 분기 — 엔드포인트마다 ALB 규칙을 맞춰야 한다

### D-2: 로비는 필터별 Redis 정렬 집합을 실시간으로, 커서는 「이 방 다음」 (→FR-4 · FR-12 · SD-16)
- 필터(전체·방 종류·작품·작품×방 종류)마다 시청자순·최신순 정렬 집합을 둔다. 넣고 빼기와 시청자 수 갱신은 각각 스크립트 한 번이다(§4.2). 점수에 방 일련번호를 섞어 같은 점수가 없게 하고, 커서는 직전 마지막 방의 점수다 — 그 점수 다음부터 24개를 꺼내므로 뒤 페이지도, 작품 필터도 방 수와 무관하다. 방제·작품명 검색만 고른 필터의 요약을 모두 읽어 거른다. 방장 닉네임은 그 페이지 방장만 10분 캐시로 해소한다. 응답 `Cache-Control`과 웹 `staleTime`은 30초
- 근거: 정렬이 쓰기 때 끝나 있어 요청은 24개만 읽는다. 시청자순은 페이지 사이에 순위가 바뀐 방의 중복을 roomId로 거르고(위로 올라간 방은 새로고침 때 보인다), 최신순은 생성 시각이 바뀌지 않아 중복·누락이 없다. 기각: 30초 한 벌 스냅샷(주기 작업·인스턴스 캐시가 붙고 최대 30초 늦음) · 오프셋(뒤 페이지가 느려짐) · 요청마다 정렬(방 수에 비례)

### D-3: 비밀번호는 BCrypt 해시, 시도 횟수는 대조 전에 예약 (→FR-3 · NFR-2)
- `spring-security-crypto` 모듈만 쓴다. 느린 해시라 DB가 새도 4~20자 코드의 오프라인 대입이 비싸다. 대조 전에 시도 횟수를 원자적으로 올려 상한을 넘으면 해시 대조 없이 429로 거절하고, 성공하면 되돌려 결과적으로 틀린 횟수를 센다(SD-2) — 동시 요청이 확인과 증가 사이를 뚫지 못하고 대입에 CPU를 쓰지 않는다. 기각: Argon2id(의존성·튜닝 부담) · HMAC+페퍼(시크릿 추가, DB와 함께 새면 무력)

### D-4: 판정은 Redis Lua 한 번, 강퇴·종료 우선 (→NFR-1 · FR-2 · FR-7)
- 입장 Lua는 방 상태·강퇴 여부를 보고 참여를 넣으며 "새 참여"인지 돌려준다. 강퇴 Lua는 호출자=현재 방장·대상≠방장을 스크립트 안에서 대조한 뒤 참여를 지우고 강퇴를 표시한다. 종료·방장 교체도 스크립트 한 번이다(D-12). Redis가 스크립트를 순서대로 실행하므로 어느 순서든 강퇴·종료가 이기고, 위임과 겹친 옛 방장의 강퇴는 `not-host`, 동시 입장은 `RoomJoined` 한 번이다. Redis 장애 시 입장·강퇴·생성은 실패로 응답한다. 기각: RDS 행 잠금(정본이 Redis라 두 곳 동기화) · 분산 락(스크립트 원자성으로 충분)

### D-5: 방장 방 수 상한은 RDS 열린 방 개수 + 사람별 트랜잭션 잠금 — 생성은 막고 위임은 피한다 (→FR-1 · SD-12 · 253 SD-3)
- 외부 호출(작품 검증·금칙어)을 먼저 끝내고 사용자별 생성 잠금(Redis, 수 초, 소유 토큰)을 건다. 잠금 안에서 RDS의 내가 방장인 LIVE 방을 세어 상한이면 409다(입장 코드 해시 계산 전). 방 행 쓰기 트랜잭션은 맨 앞에서 그 사람 단위 잠금(PostgreSQL 트랜잭션 advisory lock)을 잡고 한 번 더 센 뒤 쓴다 — 넘으면 409로 롤백. 이어 Redis 생성 스크립트(상태·참여·입장 순서·요약·필터 집합·작품 집계). 생성 잠금 중 요청은 409. 요약에는 방장 uid만 두고 닉네임은 로비 요청이 해소하므로 잠금 안에 core 호출이 없다. 스팸 방은 253의 빈 방 60초 종료로 청소된다
- 방장 교체도 같은 잠금을 새 방장 기준으로 잡는다. 위임 처리기는 시도 전에 `hostsElsewhere`로 다른 LIVE 방의 방장을 가려 맨 뒤로 미루고(253 D-19), 앞쪽 후보에게는 `changeHostUnlessHostingElsewhere`로 넘겨 그 사이 다른 방의 방장이 된 사람을 잠금 아래에서 잡는다(`HOST_ELSEWHERE` — 아무것도 바꾸지 않음). 맨 뒤 후보에게는 `changeHost`로 넘겨 그가 두 방의 방장이 된다(253 SD-3). 위임 쪽 가리기는 상한 설정값과 무관하게 다른 열린 방을 하나라도 맡은 사람이다. 설정값은 생성 셈에만 쓴다
- 색인 `idx_room_live_host`(`host_uid`, `status = 'LIVE'`인 행만). 끝난 방 행은 지우지 않고 쌓이므로 열린 방만 담아 크기가 열린 방 수에 머문다. 쿼리는 `status = 'LIVE'`를 바인딩 값이 아니라 글자 그대로 써야 이 색인을 고른다
- 근거: 색인만으로는 같은 사람을 두 방에 동시에 넘길 때 각 UPDATE가 자기 방 행만 잠가 둘 다 통한다. 사람 잠금이 줄을 세워 뒤쪽이 앞쪽 커밋을 보고 판단하고, 다른 사람끼리는 기다리지 않는다. 방장 교체가 Redis보다 RDS를 먼저 쓰므로 RDS가 방장 정본이라 따로 맞출 목록이 없다
- 기각: 로비 요약 전부 읽기(열린 방 수에 비례하고 위임이 피할 사람을 가리지 못함) · 사용자별 방장 목록(Redis — 생성·교체·종료·복구 네 곳에서 함께 맞춰야 함) · 열린 방 방장 UNIQUE 색인(이미 두 방의 방장인 행이 있으면 마이그레이션이 실패하고 상한 설정값을 1로 못 박음) · 잠금 없는 개수 확인(동시 요청에 뚫림)

### D-6: 기록 — 방 행 쓰기는 동기, 참여·강퇴 기록은 비동기 + 재시도 (→FR-10 · NFR-4)
- 방 행 쓰기(생성·방장 교체·종료)는 Redis보다 먼저 RDS에 동기로 한다. 생성은 방 행과 생성자 참여 행을 한 트랜잭션으로 쓰고, Redis 생성 스크립트가 실패하면 사용자에게 오류를 주되 방 행은 그대로 둔다 — 대조 작업이 복구하고 아무도 오지 않으면 253의 빈 방 60초로 끝난다. 방장 교체·종료는 `RoomLifecycle`이 같은 순서로 한다(D-12)
- 참여·강퇴 기록은 리스너가 재시도하며 upsert하고, 태스크 종료 때 대기열을 비운다(stopTimeout). 재시도를 다 쓴 건은 Redis 보류 목록에 두었다가 주기 작업이 반영한다(RDS 장애 대비). 기각: 전부 비동기(복구 원천이 뒤처져 끝난 방이 되살아남) · 강퇴 기록까지 동기(응답이 RDS에 묶임)

### D-7: Redis는 core와 공유하는 단일 노드 (→§3 인프라)
- `cowatch:` 네임스페이스로 동거한다. 열린 방 키는 TTL이 없어 축출 대상이 아니다(D-11). 장애·유지보수 재시작 때 비는 것은 D-8로 복구한다. 기각: 복제본·페일오버(월 +$15~20) · cowatch 전용 그룹(+$30~40)

### D-8: Redis에서 빠진 방은 RDS로 방 단위 복구 (→FR-8 · NFR-1)
- 방이 있다는 정본은 RDS의 LIVE 행이다. 요청이 Redis에 없는 방을 만나면 그 방만 RDS의 방 행·참여·강퇴·입장 시각으로 되살리고 진행한다. 스크립트는 "없을 때만 쓴다"라 겹쳐도 한 번이다. 30초 대조 작업도 RDS 열린 방과 로비 요약을 대조해 빠진 방을 복구하므로, Redis가 통째로 비어도 표지 키·재구축 중 503 없이 돌아온다
- 방장·버전은 RDS 값을 그대로 쓴다(방장 쓰기가 RDS 먼저라 최신이다). RDS에 없는 로비 요약의 작품 값(이은 `animeId`·작품명·포스터 키)은 복구 때 `CatalogClient`로 다시 받는다. 복구된 방은 생성 직후처럼 253의 빈 방 타이머 대상이다(253 접점). 기각: 표지 키 + 일괄 재구축(재시작 순간 요청과 엇갈려 살아 있는 방을 잘못 판정) · 영향 방 전부 종료

### D-9: 태스크는 온디맨드, 기본 1대 + 오토스케일 (→§3 인프라)
- 사용자 트래픽이고 긴 연결을 들고 있어 Spot 회수에 의한 일괄 재접속을 피한다. 구조는 서버 간 브리지(253)로 처음부터 여러 대 전제라 1대로 시작해도 설계는 같다. vCPU·메모리는 팀 실측값, 인프라 미배포면 CodeGen·배포 시점에 정한다

### D-10: 슬라이스는 기존 티켓 그대로 8개 (→§11)
- BE 4개가 Jira 하위 작업 222·224·227·228과 1:1, FE 2개·core 1개·인프라 1개는 새 하위 작업(FDH-260~263)이다. PR이 작고 티켓 추적이 그대로다. 224는 222의 생성·입장에 비밀번호를 더하는 가산분이다. 기각: 222+224 병합 · 레포 단위 4개

### D-11: 끝난 방은 Redis에서 즉시 지우고 RDS가 답한다 (→FR-2 · US-2-3 · NFR-1)
- 열린 방 키는 TTL 없이 두고, 종료 스크립트가 A의 방 키를 지운다. 조회·입장·강퇴와 `RoomAccess`의 find·require 계열은 Redis에 없으면 RDS로 종료 여부와 24시간 경과를 판정한다(§4.2). 축출 위험이 설계로 사라지고 끝난 방의 판정 원천이 하나다. 남은 키는 대조 작업이 청소한다. 기각: 종료 뒤 24시간 Redis 유지(TTL 키가 축출 대상, 판정 원천 둘)

### D-12: 253 경계 — 스크립트·포트는 252, 구현·호출은 253 (→FR-7 · FR-8 · SD-1 · SD-3)
- 종료·방장 교체 스크립트와 쓰기 포트 `RoomLifecycle`은 252가 두고 253이 부른다. 포트는 RDS 방 행을 먼저 고치고, 멱등이며 실패는 253에 오류로 돌려 다시 부르게 한다(D-6). 세션 회수 포트 `SessionControl`은 252가 정의하고 253이 제어 큐로 구현하며, 강퇴가 응답 전에 부른다(집행 주체는 253 구현 — SD-3). 253 전에는 대체 구현의 조작 API가 `RoomLifecycle`을 부르고 `SessionControl` 대체는 무동작이다. 253 없이는 방이 끝나지 않아 운영에 공개하지 않는다(§11). 기각: 강퇴 사건을 동기 발행해 253 리스너가 회수 · ARCH-253으로 미룸

### D-13: cowatch 토큰 검증은 `jti`·`purpose` 거부 (→FR-11 · C-4)
- 액세스 토큰 서명 키만 받아 로컬 검증한다. 리프레시 토큰은 FDH-103 뒤 키가 달라 서명 단계에서 떨어지고, `jti` 거부는 키가 다시 합쳐지거나 설정이 잘못 매핑될 때를 막는 이중 방어다 — 탈퇴·로그아웃 뒤 남는 창이 액세스 토큰 수명(10분)으로 준다. 가입 티켓(`purpose`)은 별도 키의 JWE라 원래 파싱되지 않지만 core와 같은 이중 방어로 거부한다. 테스트 벡터에 "core 리프레시 토큰 → 401"을 넣는다. core도 FDH-103 키 분리로 리프레시 토큰이 서명 단계에서 떨어진다. 기각: core 블랙리스트 조회(재발급 경로 전용이라 일반 요청은 안 본다, core 인증 내부에 결합)

## 7. 리스크 & 트레이드오프

- **탈퇴 사용자의 남은 액세스 토큰** — cowatch는 core의 활성 검사(`deleted_at`)를 못 해 탈퇴 뒤 최대 10분 입장이 가능하다. 수용 — 재발급은 core가 막는다.
- **서명 키 파생 불일치** — core는 시크릿 문자열의 SHA-256을 키로 쓴다. 완화: 같은 시크릿·토큰 테스트 벡터로 cowatch 검증기 테스트
- **금칙어 목록 두 벌** — 수용. 이식 뒤 두 목록은 따로 간다. 방제는 숫자 변환 없이 판정해 숫자를 섞은 욕설 변형은 통과한다(SD-6)
- **크롬 제스처 전제** — "웹이 기다린 뒤 넘겨도 패널이 열린다"는 Chromium 소스 판독(유력)이다. 안 열리면 FDH-234의 「패널이 열렸나요」 분기(툴바 안내)로 흡수되고 웹은 바뀌지 않는다
- **Redis가 비는 순간의 기록 창** — 보류 목록(재시도를 다 쓴 참여·강퇴 기록)은 Redis와 함께 잃고, 복구는 그 기록 없이 돈다. 결과는 그 창의 강퇴 해제·참여 누락이다. 방 행(종료·방장)은 동기라 끝난 방이 되살아나지 않는다. 접속·타이머는 재접속까지 비어 있다
- **생성 오류인데 잠깐 보이는 방** — Redis 생성 스크립트가 실패한 방은 복구된 뒤 빈 방 60초로 끝날 때까지 로비에 보일 수 있다. 수용
- **종료 사건 유실** — `RoomLifecycle.end`가 방 키를 지운 뒤 사건 발행 전에 죽으면 B·C의 키 정리와 클라이언트 통지가 빠진다. 수용 — 방 행은 이미 종료이고 B·C 키 정리는 각자 책임이다
- **다계정 비밀번호 대입** — 시도 제한은 사용자 기준(모든 비번방 합산)이라 계정을 여러 개 쓰면 계정 수만큼 BCrypt 대조가 늘어 CPU를 쓴다. 수용 — 완화: 입장 판정 지표의 틀린 코드 급증 감시
- **다계정 생성 스팸** — 계정당 상한·빈 방 60초로 묶이지만 계정을 여러 개 쓰면 로비 「최신순」 위쪽이 찬다. 완화: 생성 수 지표로 감지, 필요하면 core 범용 레이트리밋 필터를 가져와 생성 규칙을 더한다
- **문서 개정** — `auth.md`(서비스 간 토큰 검증)·`infrastructure.md`(같이보기 인프라 서술)는 이 ARCH 승인 뒤 `/update-context`로 반영한다
- **B 구현 전** — `CatalogClient`·`SyncStateProvider`는 대체 구현으로 개발하고, "대체로만 검증 = 단독 검증 완료"(계약 9-1)로 표기한다

## 8. 비기능 대응 방안

- (→NFR-1) 경합 수렴·강퇴 우선: 판정 Lua(D-4), 동시 입장의 기록 중복은 UNIQUE upsert(§4.1), 방 행은 `RoomLifecycle`이 RDS 먼저(D-6)
- (→NFR-2) 비밀번호: BCrypt(D-3), Redis·RDS 모두 해시만, 응답·로그 미포함(SD-2). 입력란 평문 표시는 화면 문제라 저장과 무관
- (→NFR-3) 로비 조회 제한 없음(SD-17). 무거운 경로가 없다 — 요청은 정렬 집합에서 24개 꺼내기, 검색만 고른 필터의 요약을 훑는다(D-2)
- (→NFR-4) 신고 근거 조회: `room`·`room_participation`을 SQL로 조회한다(별도 감사 로그·어드민 화면 없음)
- (→NFR-5) 회차 노출: 로비 요약·방 스냅샷의 회차는 번호·제목까지(`nowEpisode`·범위)
- (→SC-1·SC-2) 입장 판정(성공·거절 사유)을 구조화 로그로 남긴다(비밀번호 값 제외). SC-2의 대조 대상은 참여 정본인 Redis 참여자 set이다. RDS 행 한 줄 유실은 SC-2 위반이 아니고, Redis 유실과 겹친 사고는 §7의 수용 리스크로 따로 센다. 그 창에서 강퇴가 풀려 재입장한 경우도 SC-1에서 같이 따로 센다

## 9. 시퀀스 다이어그램

생성·입장·인계 — 확인을 미리 받고, 판정은 웹, 패널은 확장.

```mermaid
sequenceDiagram
  participant W as core-web
  participant X as 확장
  participant A as cowatch-api
  participant R as Redis
  W->>X: ping (로비·모달이 뜰 때)
  X-->>W: installed · protocolVersion
  Note over W: 클릭 — 미설치·버전 다름이면 FDH-234 설치 안내
  W->>A: POST /v1/rooms/{id}/join {joinCode?}
  A->>R: (코드가 오면) 시도 횟수 예약 → BCrypt 대조 → 입장 Lua(성공 시 횟수 되돌림)
  R-->>A: 참여됨(새 참여 여부) / 강퇴·없음(RDS 판정)
  A-->>W: 방 스냅샷 · 거절이면 슬러그
  Note over A: 새 참여면 RoomJoined → 리스너가 참여 행 upsert
  W->>X: open-room {roomId, ottUrl} (클릭 후 5초 안)
  Note over X: 넷플릭스 탭과 그 탭의 패널 → 재발급 → 멱등 입장 (FDH-234)
```

로비 — 필터 집합에서 커서 다음 24개.

```mermaid
sequenceDiagram
  participant S as FDH-253
  participant A as cowatch room
  participant R as Redis
  participant C as core-api
  participant W as core-web
  S->>A: LobbyViewerCount.update(방, 수)
  A->>R: 시청자 스크립트 — 네 시청자 집합 ZADD XX
  W->>A: GET /v1/visitors/rooms?visibility=…&sort=…&cursor=…
  A->>R: 고른 필터 집합에서 커서 점수 다음 24개 · 요약 · 작품 집계
  A->>R: 방장 닉네임 캐시
  A->>C: 캐시에 없는 방장만 한 번에(실패하면 null)
  A-->>W: 24개 · 작품 후보 · 다음 커서(마지막 방의 점수)
```

## 10. AI 품질·평가·비용 인프라

해당 없음 — 이 기능에 AI 호출이 없다(`decisions.md D-03`).

## 11. 슬라이스 분해 & 후행 SPEC 매핑

**후행 SPEC 목록**: SPEC-FDH-252-room-core · SPEC-FDH-252-private-room · SPEC-FDH-252-lobby · SPEC-FDH-252-kick · SPEC-FDH-252-web-lobby · SPEC-FDH-252-web-join · SPEC-FDH-252-core-profiles · SPEC-FDH-252-infra

| 슬라이스 (SPEC 키) | 도메인 | 커버하는 FR | 유형 | 태스크 키 |
|---|---|---|---|---|
| SPEC-FDH-252-room-core | BE (cowatch-api 기반 — 패키지·보안·CORS·관측·포트 정의, 공개방 생성·입장·단건·내 참여, 방 행 동기 기록·참여 비동기 기록, 끝난 방 판정, 방 단위 복구, `RoomLifecycle`, 대체 구현) | FR-1, FR-2, FR-8, FR-9(해소 클라이언트), FR-10(생성·참여), FR-11 | 결정론 | FDH-222 |
| SPEC-FDH-252-private-room | BE (비밀번호 생성·검사·시도 횟수 예약) | FR-1(비번방), FR-2(코드 검사), FR-3 | 결정론 | FDH-224 |
| SPEC-FDH-252-lobby | BE (로비 목록·검색·작품 후보·방장 닉네임·복구 대조·청소·요약 투영·메인 블록 조회) | FR-4, FR-11(비회원 경로), FR-12(API) | 결정론 | FDH-227 |
| SPEC-FDH-252-kick | BE (강퇴 Lua·`SessionControl` 호출(253 전 무동작)·강퇴 기록) | FR-7, FR-10(강퇴) | 결정론 | FDH-228 |
| SPEC-FDH-252-web-lobby | FE (로비·무한 스크롤·필터·로비 진입 로그인 창·메인 블록·주소 변수 배포) | FR-4, FR-11(로비 진입 로그인 창), FR-12 | 결정론 | FDH-260 |
| SPEC-FDH-252-web-join | FE (방 만들기·참여하기·비밀번호·주소 진입·비회원 로그인 복귀·확장 확인·넘김) | FR-1, FR-2, FR-3(입력 규칙), FR-5, FR-6, FR-11(US-2-4) | 결정론 | FDH-261 |
| SPEC-FDH-252-core-profiles | BE (core-api 내부 프로필 API · 내부 포트 8081과 포트 가드 · ArchUnit 룰 7·8 테스트 정정) | FR-9 | 결정론 | FDH-262 |
| SPEC-FDH-252-infra | 인프라 (A 몫 — 사설 DNS·core 내부 포트 8081 매핑·SG·서명 키·DB·시크릿·cowatch 에셋 주소. 공통 서비스 작업은 밖) | — (FR 전반의 배포 기반, SD-15 방어) | 결정론 | FDH-263 |
| **미커버 FR** | — | 없음 | — | — |

- **순서 의존** — `room-core`가 패키지·모델·Lua·포트·공통 기반을 깔고, `private-room`·`lobby`·`kick`이 그 위에 선다. `core-profiles`는 독립이며 `room-core`는 그 전까지 대체 해소기로 돈다. FE 두 슬라이스는 계약·MSW로 BE와 병렬 가능하고, `web-join`의 넘김은 FDH-234 확장 쪽 구현과 통합 검증한다
- **FDH-253 접점** — 253은 `RoomLifecycle`·`LobbyViewerCount`를 부르고 `SessionControl`·`RoomEventBus`를 구현한다. 복구된 방의 빈 방 타이머는 253이 맞춘다(D-8). PRD-253 FR-9의 "강퇴 사건을 받아"는 ARCH-253에서 회수 포트로 읽는다. 253 없이는 방이 끝나지 않아 상한에 걸린 사용자가 방을 못 만든다 — **운영 공개는 253과 함께**
- **인프라 슬라이스 시점** — 공통 서비스 작업이 있어야 태스크가 뜬다. 미배포면 CodeGen·배포 시점에 다시 본다(D-9)
