# yris-core-api

Yris 인증/가이드 서버. 가이드 조회(게이팅)·검색·진행도·auth 통합을 담당한다.

> 컨벤션·아키텍처 규범의 정본은 이 파일이 아니라 `yris-docs/context/backend/`다. 여기엔 **실행·빌드·스택 사실**만 적는다.

## 스택

| 항목 | 값 |
|---|---|
| 언어 | Java 25 (toolchain) |
| 프레임워크 | Spring Boot 4.1.2 |
| 빌드 | Gradle 9.9.1 (단일 모듈, wrapper) |
| DB | PostgreSQL — 스키마 권위는 Flyway 단독(`ddl-auto: none`) |
| 테스트 DB | PostgreSQL **단일 엔진**, Testcontainers 공급. 임베디드 DB(H2)는 클래스패스에 없다 |
| 포맷/컨벤션 | Spotless(google-java-format) · Checkstyle |

**Docker 데몬이 하드 전제다.** DB를 두드리는 테스트와 로컬 실행이 모두 Testcontainers를 거친다. 임베디드 폴백은 의도적으로 두지 않았다 — 폴백이 있으면 "로컬만 초록"이 되살아난다.

## 실행 명령

```bash
./gradlew spotlessApply                 # 포맷 정리 (커밋 전)
./gradlew spotlessCheck                 # 포맷 검사
./gradlew checkstyleAll                 # 컨벤션 검사 — 전 소스셋
./gradlew test                          # 단위 · 슬라이스 · ArchUnit
./gradlew integrationTest               # @SpringBootTest (Testcontainers PostgreSQL)
./gradlew build                         # 전체 — integrationTest 포함(check에 배선돼 있다)
./gradlew bootTestRun                   # 로컬 실행 — Testcontainers가 PG를 띄운다 (compose 없음)
```

## 소스셋

| 소스셋 | 담는 것 |
|---|---|
| `src/main` | 프로덕션 코드 |
| `src/test` | 단위 · 슬라이스(`@DataJpaTest`·`@WebMvcTest`) · ArchUnit 구조 룰 |
| `src/integrationTest` | `@SpringBootTest` 통합 테스트 — `test`와 **소스셋이 물리적으로 분리**돼 태그 누락에 의한 오분류가 불가하다 |
| `src/testFixtures` | 두 테스트 소스셋이 공유하는 Testcontainers 설정(`TestcontainersConfiguration`)·정리 헬퍼(`DatabaseCleaner`) |

**새 소스셋을 추가해도 CI 스텝은 고치지 않는다.** Checkstyle은 소스셋별 태스크로 갈리지만 그 목록의 소유자는 Gradle이다 — CI는 `checkstyleAll`(= `tasks.withType(Checkstyle)`) 하나만 부른다. Spotless는 `src/**/*.java`를 통째로 본다. 단, **테스트 스위트를 새로 만들면 `check`에 직접 배선해야 한다** — `jvm-test-suite`는 `test` 스위트만 자동 연결한다(`integrationTest`는 배선돼 있다).

## 테스트 규약

- 컨테이너는 **JVM당 1개**를 전 테스트 컨텍스트가 공유한다. 인메모리와 달리 **클래스 간 상태가 남는다**.
- 슬라이스 테스트는 Spring 기본 트랜잭션 롤백으로 닫는다.
- 롤백이 닿지 않는 통합 케이스(HTTP 계층·별도 스레드)는 `DatabaseCleaner.clear()`로 닫는다 — 각 테스트가 정리 코드를 새로 만들지 않는다.
- **클래스 실행 순서에 의존하는 테스트를 쓰지 않는다.**

## 경로 예약

- `/v1/episode-recall/` 경로는 chatbot-api 몫이라 core-api는 이 접두의 엔드포인트를 두지 않는다(ARCH-FDH-112 LD-11 — ALB가 이 접두를 core-api보다 먼저 chatbot-api로 보낸다).

## 배포 규약

- AT 클레임이나 AT 서명 키(`YRIS_AUTH_ACCESS_SIGNING_SECRET`)를 바꾸면 `yris-chatbot-api`와 함께 배포한다 — chatbot-api가 같은 키·같은 클레임 규칙으로 AT를 오프라인 검증한다(ARCH-FDH-112 LD-2·§7).

## 정본 링크 (yris-docs/context/)

- [backend/backend-module.md](../yris-docs/context/backend/backend-module.md) — 패키지 트리·레이어 역할·ArchUnit 구조 룰 8종
- [backend/conventions.md](../yris-docs/context/backend/conventions.md) · [backend/api.md](../yris-docs/context/backend/api.md) · [backend/dto.md](../yris-docs/context/backend/dto.md)
- [backend/testing.md](../yris-docs/context/backend/testing.md) · [backend/ci.md](../yris-docs/context/backend/ci.md) · [backend/observability.md](../yris-docs/context/backend/observability.md)
- [data-model.md](../yris-docs/context/data-model.md) — 논리 DB 지도. core-api는 `yris_core`만 읽고 쓴다
- [decisions.md](../yris-docs/context/decisions.md) — 전역 의사결정
