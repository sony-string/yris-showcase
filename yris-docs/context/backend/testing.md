# Backend 테스트 전략

> **SSOT**: 백엔드 테스트 **전략**의 정본은 이 문서다 — `backend` 레포 `CLAUDE.md`에는 요약과 이 문서 링크만 둔다. 단, 테스트 **실행 명령**의 정본은 각 레포 `CLAUDE.md`다([conventions.md](../conventions.md) 테스트 절의 배정).

테스트 계층 기준·테스트 DB·C-1 게이팅 회귀 규칙을 다룬다. 아래는 이 문서 소관이 아니다 — 링크로 위임하고 재서술하지 않는다.

- 모듈 구조·의존 규칙·DB-per-service → [backend-module.md](./backend-module.md)
- 백엔드 CI 파이프라인(잡·스텝·계층↔태스크 매핑·머지 게이트) → [ci.md](./ci.md)
- 어드민의 크로스 DB 테스트 배선(컨테이너 1개·논리 DB 3개·형제 레포 `yris-core-api`의 마이그레이션 원본 실행) → [cross-database.md](./cross-database.md) §7. 아래 테스트 DB 절(PostgreSQL 단일 엔진·Testcontainers 공급)을 `yris-admin-api`에서 어떻게 늘렸는지가 거기 있다 — 여기서 재서술하지 않는다.
- 유닛 테스트 이름·표기(`@DisplayName`·파라미터라이즈드 invocation 이름·`testLogging`) **및 assert 스타일**(AssertJ 단일화·controller 슬라이스의 `MockMvcTester`·소프트 assert 기본 금지) → [conventions.md](./conventions.md) 유닛 테스트 규약 절
- git·공통 CI 원칙(테스트 통과 후 AI 리뷰)·SDD 워크플로·단위/통합 분리 원칙 → [conventions.md](../conventions.md). 이 문서는 그 분리 원칙의 **백엔드 계층 사상**만 다룬다.

## 확정

| 항목 | 내용 | 근거 |
|---|---|---|
| 테스트 실행 명령 | 정본은 `backend/CLAUDE.md` — 명령 원문은 거기서 확인 | [conventions.md](../conventions.md) 테스트 절의 배정 |
| 불변식 단위 테스트 | 불변식은 entity 메서드 우선 관행(구조 강제 아님) — `@Entity`여도 Spring 컨텍스트 없이 **plain JUnit** 가능 | D-16, [backend-module.md](./backend-module.md) §3 |
| 테스트 계층 기준 (4계층) | `entity` 불변식·순수 클래스: 프레임워크 없는 **plain JUnit** / `service`: **Mockito 단위**(repository mock — Spring Data 인터페이스라 바로 mock 가능) / `controller`: `@WebMvcTest` 슬라이스 / 통합: `@SpringBootTest` — **별도 Gradle 태스크로 분리**. 4계층은 최소선(필요 시 `@DataJpaTest` 등 추가 가능) | 팀 확정 |
| 구조 검사 도구 | **ArchUnit 구조 룰 8종 확정**([backend-module.md](./backend-module.md) §3) — 스캐폴딩 첫 PR부터 CI 포함(§7). 게이팅 관련 룰만 🔴 | D-16 |

- ⚠️ 단일 모듈 표준(D-16)은 현 레포별 프로젝트 형태와 정합(`yris-core-api` 등 — 레포 물리 분리 완료) — 도메인 패키지 스캐폴딩 미착수. 경로 인용 규칙은 [architecture.md](../architecture.md) 드리프트 절 참조.

## 테스트 DB — PostgreSQL 단일 엔진 (Testcontainers 공급, 구 D-46)

1. **백엔드 테스트는 계층과 무관하게 PostgreSQL을 쓴다.** H2(및 'PostgreSQL 호환 모드' 방언 흡수층)는 쓰지 않는다.
2. **공급 수단 = Testcontainers.** 로컬·CI가 같은 경로를 탄다 — GitHub Actions `services: postgres`도, 테스트용 `docker-compose`도 두지 않는다. 컨테이너는 **JVM당 static 싱글턴 1개**를 전 테스트 컨텍스트가 공유한다.
3. **테스트 계층 구분 자체는 유지된다.** 이 문서의 4계층과 [ci.md](./ci.md)의 2스텝 분리(`test` + `integrationTest`)는 그대로다 — DB 엔진 배정만 이 절 소관이고, **분리 수단은 `src/integrationTest` 소스셋**이다.
4. **H2 의존을 클래스패스에서 제거한다**(`com.h2database:h2` · `spring-boot-h2console`). 남겨두면 Boot 4.1 `@AutoConfigureTestDatabase` 기본값 `Replace.NON_TEST`가 슬라이스 datasource를 **조용히** H2로 갈아끼워 이 규칙이 무효화된다. 제거하면 같은 실수가 부팅 실패로 드러난다.

**근거**: ① **방언 괴리가 0이 된다** — 계층별 분담(슬라이스 = H2) 구조는 "슬라이스는 H2, 그래서 PG 전용 기능은 슬라이스에서 검증 불가"라는 항구적 사각지대를 갖는다(부분 유니크 인덱스 `UNIQUE(...) WHERE status='published'`, 고아 번역 행 GC plpgsql 트리거가 정확히 그 사각지대에 있었다 — ARCH-FDH-26 §4.3·LD-15). ② **파생 기계장치가 통째로 소멸한다** — Flyway 벤더 분기(`db/migration/common` + `vendor/{vendor}`)의 존재 이유가 "H2가 이 구문을 못 읽는다"였다. 벤더가 PostgreSQL 하나면 **단일 `db/migration`**이면 되고, location 간 버전 카운터 규약·CI 중복 버전 검사가 전부 사라진다. ③ **거짓 초록의 원천 제거** — "H2 Java 트리거로 GC 미러링" 같은 미러 불일치 실패 계열이 선택지의 소멸로 성립할 여지가 없다.

**대가**: **도커가 하드 전제**다 — DB를 두드리는 테스트는 도커 없이 하나도 돌지 않으며, 임베디드 폴백을 **의도적으로 두지 않는다**(폴백이 있으면 "로컬만 초록"이 되살아난다). 테스트 속도는 인메모리보다 느리다(싱글턴으로 JVM당 1회 기동에 상각). **상태 격리 부담** — 공유 컨테이너는 클래스 간 상태가 남는다. 완화 = 트랜잭션 롤백 + `be-setup`이 `testFixtures`에 제공하는 공용 truncate 헬퍼.

**되돌릴 조건**: ① 도커 없는 개발/CI 환경이 실제 제약이 되면 계층별 분담(H2·방언 흡수층·벤더 분기)으로 복귀 — 되돌리는 비용이 작지 않다. ② 테스트 시간이 실측으로 병목이 되면 "PG 전용 기능을 쓰지 않는 순수 슬라이스"만 인메모리로 되돌리는 부분 복귀를 검토(사각지대 재도입 비용과 저울질). ③ 벤더가 늘면 Flyway 벤더 분기 규약을 복원.

**구속 범위**: `yris-core-api`(즉시 적용 — SPEC-FDH-26-be-setup/FDH-109) · `yris-admin-api`·`yris-cowatch-api`(같은 구조 표준 D-16 공유 — 스캐폴딩 시 동일 적용). CI 배선 세부는 [ci.md](./ci.md), 로컬 환경 전제는 [dev-environment.md](../dev-environment.md) §2.

## 🔴 테스트에 걸리는 미결

미결의 정본은 [decisions.md](../decisions.md) 미해결 목록과 [backend-module.md](./backend-module.md) 미결정 절이다. 여기엔 테스트 관련성만 적는다.

- 🔴 **게이팅 강제 방식·게이팅 관련 ArchUnit 룰** (D-16·[backend-module.md](./backend-module.md) 미결정 3 — 구조 룰 8종은 확정) — 게이팅 관련 검사는 미결 확정 전 구현 착수 금지([backend-module.md](./backend-module.md) §7).
- 🔴 **게이팅 로직 복제 + 골든 벡터 CI** — 현행 D-16 본문에는 없으나 재평가 약속은 유효: 2차(cowatch·챗봇) 착수 시 재평가 대상, 1차 테스트 계획 범위 아님.

## 제안 (팀 미합의 — 채택 시 본문 승격)

현재 없음. (기각된 제안 — 재논쟁 방지 기록: **C-1 게이팅 회귀 픽스처 의무화**는 기각됐다. 재제안 시 새 근거 필요.)
