# yris-cowatch-api

Yris 같이보기 서버. 같이보기 방·영상 싱크·채팅을 담당한다.

> 컨벤션·아키텍처 규범의 정본은 이 파일이 아니라 `yris-docs/context/backend/`다. 여기엔 **실행·빌드·스택 사실**만 적는다.

## 스택

| 항목 | 값 |
|---|---|
| 언어 | Java 25 (toolchain) |
| 프레임워크 | Spring Boot 4.1.2 |
| 빌드 | Gradle 9.9.1 (단일 모듈, wrapper) |
| DB | PostgreSQL `yris_cowatch` — 스키마 권위는 Flyway 단독(`ddl-auto: none`) · Redis · DynamoDB(채팅 메시지) |
| 테스트 DB | PostgreSQL **단일 엔진**, Testcontainers 공급. 임베디드 DB(H2)는 클래스패스에 없다 |
| 포맷/컨벤션 | Spotless(google-java-format) · Checkstyle |
| 포트 | 로컬 8082 · qa·prod 8080 |

**Docker 데몬이 하드 전제다.** DB·Redis를 두드리는 테스트와 로컬 실행이 모두 Testcontainers를 거친다. 임베디드 폴백은 의도적으로 두지 않았다 — 폴백이 있으면 "로컬만 초록"이 되살아난다.

## 실행 명령

```bash
./gradlew spotlessApply                 # 포맷 정리 (커밋 전)
./gradlew spotlessCheck                 # 포맷 검사
./gradlew checkstyleAll                 # 컨벤션 검사 — 전 소스셋
./gradlew test                          # 단위 · 슬라이스 · ArchUnit
./gradlew integrationTest               # @SpringBootTest (Testcontainers PostgreSQL·Redis·DynamoDB Local·RabbitMQ, 브리지 장애 테스트는 Toxiproxy)
./gradlew integrationTest -PitForks=1   # 통합 테스트 JVM 수(로컬 기본 3 · CI 1). 한 샤드만: -PitShard=bridge|realtime|rest
./gradlew build                         # 전체 — integrationTest 포함(check에 배선돼 있다)
./gradlew bootTestRun                   # 로컬 실행(8082) — Testcontainers가 PG·Redis·DynamoDB Local·RabbitMQ를 띄운다
./gradlew bootTestRun --args='--spring.profiles.active=stub'   # 대체 구현(고정 방 R1·R2·R3, 가짜 작품 A1·A2, /stub/tokens) + 채팅 테스트 클라이언트(/stub/chat-test/)
```

기본 프로파일도 혼자 뜬다 — 실시간 연결(`/ws` STOMP와 토큰 없는 티어표 엔드포인트 `/v1/tier-ws`, `common.realtime`)은 프로파일과 무관하게 올라간다. `stub`과 다른 것은 대체 구현(고정 방·가짜 작품·토큰 발급·조작 API)과 핸드셰이크 Origin 허용 목록(`stub`은 전부 허용, 그 밖은 `yris.realtime.allowed-origins`)이다. 서버 간 제어·방송은 `stub`이 아닌 프로파일에서 RabbitMQ 브리지(`common.event.rabbit`)로 돈다 — 로컬은 Testcontainers 브로커에 붙고, 브로커가 없어도 뜬 뒤 5초마다 다시 붙는다. `stub`은 브로커 자동 구성을 빼고 서버 한 대 로컬 구현으로 돈다. qa·prod는 `RABBITMQ_ADDRESSES`·`RABBITMQ_VIRTUAL_HOST`·`RABBITMQ_USERNAME`·`RABBITMQ_PASSWORD`를 기본값 없이 받고, 빠지면 기동에 실패한다.

`stub` 프로파일은 고정 방 R1(공개방)·R2(비번방, 입장 코드 `482913`)·R3(끝난 방)을 기동 시 RDS에 넣고(Redis는 첫 조회가 복구 — 방 조회가 없으면 기동 약 5초 뒤 첫 로비 대조까지, `/stub/reset` 뒤엔 다음 대조(30초 주기)까지 로비 `GET /v1/visitors/rooms`가 비어 있다), `POST /stub/tokens {user:"U1"}`로 U1~U4의 액세스 토큰을, `/stub/rooms/{id}/host`·`/end`·`/kick`(요청자는 그 방의 지금 방장)·`/stub/reset`(고정 사용자와 비회원 IP의 입장 코드 시도 횟수도 지운다)으로 방 조작을 준다. 고정 방도 운영과 같이 60초 동안 아무도 접속하지 않으면 `EMPTY_TIMEOUT`으로 끝나고(기동 약 30초 뒤 첫 1분 대조가 빈 방 타이머를 건다), `/stub/reset`이 되살린다. 고정 ID의 정본은 `common.stub.StubFixtures`다.

## 소스셋

| 소스셋 | 담는 것 |
|---|---|
| `src/main` | 프로덕션 코드 |
| `src/test` | 단위 · 슬라이스(`@DataJpaTest`·`@WebMvcTest`) · ArchUnit 구조 룰 |
| `src/integrationTest` | `@SpringBootTest` 통합 테스트 — `test`와 **소스셋이 물리적으로 분리**돼 태그 누락에 의한 오분류가 불가하다 |
| `src/testFixtures` | 두 테스트 소스셋이 공유하는 Testcontainers 설정(`TestcontainersConfiguration`)·브로커 앞 프록시(`RabbitProxies`)·정리 헬퍼(`DatabaseCleaner`)·`@PostgresDataJpaTest`·`@PostgresSpringBootTest`·액세스 토큰 발급(`TestTokens`)·로그 수집(`CapturedLogs`)·작품 조회 계약 테스트(`CatalogClientContractTest`)·기본 프로파일 테스트용 가짜 작품 조회(`FixedCatalogTestConfiguration`) |

**새 소스셋을 추가해도 CI 스텝은 고치지 않는다.** CI는 `checkstyleAll`(= `tasks.withType(Checkstyle)`) 하나만 부른다. 단, **테스트 스위트를 새로 만들면 `check`에 직접 배선해야 한다** — `jvm-test-suite`는 `test` 스위트만 자동 연결한다(`integrationTest`는 배선돼 있다).

## 테스트 규약

- 컨테이너는 **JVM당 1개**를 전 테스트 컨텍스트가 공유한다. 인메모리와 달리 **클래스 간 상태가 남는다**. 통합 테스트는 로컬에서 JVM 여러 개(`maxParallelForks`)로 나뉘어 돌지만 JVM마다 컨테이너가 따로 떠서 JVM끼리는 상태를 나누지 않고, JVM 안에서는 순차다.
- 통합 테스트의 Awaitility 기본값은 폴 간격·첫 확인 지연 모두 10ms다(`IntegrationTestSession`이 JVM마다 한 번 건다). 상태가 바뀐 직후 몇 ms 더 도는 일을 기다려야 하는 대기는 `pollDelay`를 직접 준다.
- CI는 실패한 통합 테스트를 한 번 다시 돌린다 — 샤드마다 3개까지(`build.gradle`의 `integrationTestRetryMaxFailures`). 재시도로 통과하면 리포트에 flaky로 남고, 로컬은 재시도하지 않는다.
- 컨텍스트를 띄우는 테스트는 `@PostgresSpringBootTest`·`@PostgresDataJpaTest`를 쓴다 — 날것 `@SpringBootTest`·`@DataJpaTest`는 `TestcontainersEnforcementTest`가 막는다.
- 롤백이 닿지 않는 통합 케이스(HTTP 계층·별도 스레드)는 `DatabaseCleaner.clear()`로 닫는다.
- 통합 테스트는 로비 대조 주기를 끈다(`src/integrationTest/resources/config/application.properties`의 `yris.lobby.reconcile-enabled=false` — 날것 컨텍스트·직접 띄우는 앱까지 닿는다). 켜 두면 캐시된 컨텍스트가 공유 컨테이너의 Redis·RDS를 다른 클래스 도중에 고친다. 대조가 필요한 테스트는 `LobbyReconciler.reconcile()`을 직접 부른다.
- 같은 파일의 `yris.presence.scheduling.enabled=false`로 접속 상태의 1초 스윕·5초 생존 갱신 스케줄도 끈다. 발행·재구축·방장 변경 방송 실행기는 그대로 돈다. 스윕·갱신이 필요한 테스트는 `TimerSweeper.sweepOnce()`·`InstanceHeartbeat.beatOnce()`를 직접 부른다.
- 같은 파일의 `yris.presence.reconcile.enabled=false`로 빈 방·회차 완료 종료의 1분 대조 주기도 끈다. 종료 실행기(`room-close-`)는 그대로 돈다. 대조가 필요한 테스트는 `PresenceReconciler.reconcileOnce()`를 직접 부른다.
- 같은 파일의 `yris.tier.scheduling.enabled=false`로 티어표 반영·정리·보는 사람 수 주기도 끄고, `yris.tier.pool-refresh=0s`로 작품 풀 캐시를 읽을 때마다 다시 읽는다(테스트가 넣은 작품이 바로 보이게). 보는 테스트는 `TierFlusher.flushOnce()`·`TierSweeper.sweepOnce()`·`TierViewerCounter.refreshOnce()`를 직접 부른다.
- `stub` 컨텍스트는 뜰 때 가짜 작품 A1·A2를 작품 표에 커밋한다(`CatalogStubSeeder`). 작품 수를 세는 테스트는 작품 표 셋만 비우고 시작한다.
- 기본 프로파일의 작품 조회(`CatalogClient`)는 실제 구현 하나라 작품 표를 읽는다 — 예시 작품 A1·A2가 없어 그 작품으로 방을 만들면 422다. 기본 프로파일로 뜨며 A1·A2에 기대는 테스트는 `FixedCatalogTestConfiguration`을 가져온다(`@Import`, 직접 띄우는 앱은 소스로).
- **클래스 실행 순서에 의존하는 테스트를 쓰지 않는다.**

## 배포

`vX.Y.Z` 태그 push가 `.github/workflows/deploy.yml`을 돌린다(ECR `<redacted>` → SSM으로 서버가 컨테이너 무중단 교체 · 롤백 = `workflow_dispatch`에 옛 태그). **인프라 2단계 주입값과 DB 부트스트랩 전에는 태그를 밀지 않는다** — README 배포 절.

## 정본 링크 (yris-docs/context/)

- [backend/backend-module.md](../yris-docs/context/backend/backend-module.md) — 패키지 트리·레이어 역할·ArchUnit 구조 룰 8종
- [backend/conventions.md](../yris-docs/context/backend/conventions.md) · [backend/api.md](../yris-docs/context/backend/api.md) · [backend/dto.md](../yris-docs/context/backend/dto.md)
- [backend/testing.md](../yris-docs/context/backend/testing.md) · [backend/ci.md](../yris-docs/context/backend/ci.md) · [backend/observability.md](../yris-docs/context/backend/observability.md)
- [data-model.md](../yris-docs/context/data-model.md) — 논리 DB 지도. cowatch-api는 `yris_cowatch`만 읽고 쓴다
- [decisions.md](../yris-docs/context/decisions.md) — 전역 의사결정
- [cowatch/interface-contract.html](../yris-docs/context/cowatch/interface-contract.html) — 같이보기 공통 인터페이스 계약
