# 로컬 개발환경 — 실측 현황 · DB 방언 전략 · 컨테이너/프로필 방향

네 레포를 로컬에서 돌리기 위한 **워크스페이스 수준 전략**(DB·방언·컨테이너·프로필·시크릿·툴체인)의 문서다. 레포별 빌드·테스트·실행 명령의 정본은 각 레포 `CLAUDE.md`다(→ [conventions.md](./conventions.md) 테스트 절의 위임 규칙). 이 문서는 **실측(코드에 실재)** / **확정(팀 결정, 미구현)** / **「제안」·🔴 미정**을 구분해 표기한다.

> 기준일: 2026-07-15. backend는 Spring Initializr 초기 상태에 가깝고, frontend는 스캐폴드 완료, ai는 스캐폴드 전(문서뿐)이다. 이 문서의 상당 부분은 "아직 없음"의 정직한 기록이며 — 그 자체가 정보다 — 설정이 생기는 즉시 해당 절을 실측으로 승격한다.

## 1. 레포별 현재 상태 (실측)

| 레포 | 로컬 실행 | 실측 내용 |
|---|---|---|
| **backend** | ✅ `./gradlew bootRun` (`backend/yris/`에서) | Spring Boot 4.1.0 · Java 25(Gradle toolchain 핀) · Gradle 9.5.1(wrapper). 의존성: Spring Data JPA, H2 + PostgreSQL 드라이버, Flyway(+ flyway-database-postgresql), h2console, Lombok, devtools, WebMVC(서버) + WebFlux(WebClient 용도). `application.yaml`은 앱 이름 설정뿐 — datasource·프로필·포트 명시 없음(오토컨피그 기본), 마이그레이션 `.sql` 0개 |
| **frontend** | ✅ Vite dev 서버 | 스캐폴드 완료 — Vite 8 · React 19 · TS 6 · TanStack Router·Query · Zustand · MSW · Zod · Tailwind 4, Vitest·Testing Library·MSW 셋업 완료, Playwright E2E 스캐폴드(`e2e/`·`playwright.config.ts`) 실재. ESLint·Prettier는 도입 결정만, 미설치([frontend/conventions.md](./frontend/conventions.md) §9) |
| **ai** | ❌ 스캐폴드 전 | 챗봇 API는 Python 확정(D-14), 파이프라인은 Python 🟡 잠정([infrastructure.md](./infrastructure.md) 결정 #2). 파이프라인 확정 기술: LangGraph 서브그래프·Langfuse, 스테이징 저장소 = **논리 DB `yris_guide_gen`(PostgreSQL + pgvector 임베딩) — yris-guide-generator가 소유·쓰기, yris-admin-api가 검수차 직접 읽는다**(D-37) — 게시 전·미승인 전 산출물(미승인은 플래그로 잔존) — → [ai/ai-pipeline.md](./ai/ai-pipeline.md) §6.12·§6.13·§7 (2026-07-15 D-37로 개정 — 종전 "물리 인스턴스는 배포 결정, 개발 중 단일 인스턴스 공유 가능") |
| **docs** | 해당 없음 | 문서 레포 |

**워크스페이스 전체에 아직 없는 것(실측)**: docker-compose·Dockerfile 0개, Spring 프로필 0개, testcontainers 없음, CI 워크플로 0개, Node·Python 버전 핀 없음. `.env` 규약은 frontend만 실재(`.env.example` + gitignore `.env` 패턴) — backend·ai는 없음.

## 2. DB · 방언 전략

**확정(정본 = [backend/testing.md](./backend/testing.md) 테스트 DB 절, 구 D-46)** — 테스트 DB는 **계층 무관 PostgreSQL 단일 엔진**이다:
- **전 계층 PostgreSQL — 공급 = Testcontainers**(JVM당 static 싱글턴 1개). 로컬·CI가 같은 경로를 탄다 — GitHub Actions `services: postgres`도 테스트용 docker-compose도 없다. **도커가 하드 전제**다: DB를 두드리는 테스트는 도커 없이 하나도 돌지 않으며, 임베디드 폴백을 의도적으로 두지 않는다("로컬만 초록" 차단).
- **H2는 쓰지 않는다** — 의존을 클래스패스에서 제거한다(`com.h2database:h2`·`spring-boot-h2console`). 남겨두면 `@AutoConfigureTestDatabase` 기본값이 슬라이스 datasource를 조용히 H2로 갈아끼운다.
- **운영 = PostgreSQL**(RDS). 스키마는 **Flyway**가 관리 — 벤더가 PostgreSQL 하나이므로 **단일 `db/migration`**(벤더 분기 불요).
- **`ai/` 스테이징 = 논리 DB `yris_guide_gen`(PostgreSQL + pgvector)** — AI 파이프라인이 소유·쓰기하고 **어드민 서버(yris-admin-api)가 검수차 직접 읽는다**(D-19·D-37 2항). 게시 전·미승인 전 산출물이 여기 있고, 미승인 뷰는 플래그로 구분해 잔존(DynamoDB로 승격 안 함). 로컬·운영 모두 단일 PostgreSQL 인스턴스 안의 별도 논리 DB다 — 스키마 분리 재량은 없다(§3, → [ai/ai-pipeline.md](./ai/ai-pipeline.md) §6.13).

방언 유의점은 하나로 줄었다 — 전 계층이 실 PostgreSQL이라 **방언 괴리 자체가 없다**(PG 전용 기능 — `jsonb`·부분 인덱스·plpgsql 트리거·pgvector — 이 전 계층에서 그대로 검증된다). **마이그레이션·스키마의 권위는 Flyway**이며 `ddl-auto`에 의존하지 않는다(현재 코드도 미설정 — 유지).

## 3. docker-compose 전략

- **테스트는 Testcontainers가 스스로 DB를 띄우므로 compose가 필요 없다**(§2 — 로컬·CI 동일). compose는 **테스트가 아니라 런타임**에 쓴다 — **로컬 앱 실행(`bootRun`)용 PostgreSQL**과 **`yris_guide_gen` 스테이징(+pgvector)**·Redis·DynamoDB Local 등.
- **로컬도 논리 DB 3개를 고정한다**(D-37 1항) — 단일 PostgreSQL 인스턴스에 `CREATE DATABASE`로 `yris_core`·`yris_admin`·`yris_guide_gen`을 만든다. "스키마로 나눌지 별도 DB로 나눌지"의 재량은 없다(2026-07-15 D-37로 개정 — 종전 "개발 중엔 단일 인스턴스에 스키마/DB로 나눠 담을 수 있다"). **pgvector 확장은 `yris_guide_gen`에 설치**한다. 계정·GRANT도 운영과 같은 모양으로 — **어드민 DB 계정만 3개 DB 전부에 권한**을 갖고, core·guide-generator 계정은 자기 DB 한정(D-37 5항). 어드민의 크로스 DB 접근 수단은 **다중 DataSource + 단일 계정으로 확정**(D-37 2항) — compose·프로필의 어드민 datasource 배선은 남은 트랜잭션 경계 결정(D-44, 백엔드 ARCH) 뒤에 확정한다. compose 위치·소유(루트 공용 vs 특정 레포)는 첫 관련 SPEC에서 확정하되, 멀티 레포 원칙(D-07)상 워크스페이스 설정은 루트 meta-repo가 추적한다. (DynamoDB 서빙 스토어는 엔진이 달라 이 3분할 밖의 별도 스토어 — 로컬은 DynamoDB Local.)
- 현재 compose 파일 0개(실측) — 첫 관련 SPEC에서 추가하며 이 절을 실측으로 승격.

## 4. 프로필 전략

- 현재 프로필 0개(실측 — `application.yaml`은 앱 이름뿐). 방향(§2 확정에 종속):
  - **테스트 = PostgreSQL(Testcontainers)** — 컨테이너가 datasource를 스스로 주입하므로 테스트용 datasource 프로필 배선이 얇다(로컬·CI 동일).
  - **로컬 실행 프로필 = PostgreSQL**(compose 컨테이너 — §3).
  - **운영 프로필 = PostgreSQL**(RDS — 자격증명은 시크릿 주입, §5).
- 확정 배선은 backend 첫 datasource SPEC에서 — 결정되면 이 절을 실측으로 승격.

## 5. 시크릿 · 환경변수 「제안」

- 앞으로 등장할 시크릿: DB 자격증명(backend·ai — 서비스별 계정, 어드민 계정만 3개 논리 DB 권한 §3·D-37 5항), LLM API 키·Langfuse 키(ai), 외부 API 키(TMDB 등 — ai).
- **지금부터 적용할 최소 원칙**: 시크릿 커밋 금지, 각 레포 `.gitignore`에 `.env*` 등재, 필요한 변수 목록은 `.env.example`로만 커밋.
- 주입 방식(로컬 `.env` vs 프로필 yaml vs 시크릿 매니저)은 🔴 미정 — 배포 토폴로지(계획 문서: infrastructure.md)와 함께 결정.

## 6. 툴체인 버전 핀 (실측)

| 레포 | 핀 지점 | 비고 |
|---|---|---|
| backend | Java 25 = `build.gradle` toolchain / Gradle 9.5.1 = wrapper | 외부 핀 파일(.sdkmanrc·mise 등) 없음 — JDK 25만 있으면 toolchain이 처리 |
| frontend | 없음 | Node 버전 핀(.nvmrc 등) 미도입 — 도입 시 이 표 갱신 |
| ai | 없음 | Python 버전·패키지 매니저는 스택 확정과 함께 |

## 7. 포트 지도

| 포트 | 용도 | 상태 |
|---|---|---|
| 8080 | backend API | 스프링 기본값(명시 설정 없음 — 실측) |
| 5173 | frontend dev 서버 | Vite 기본값(실측) |
| 5432 | PostgreSQL(compose) — 로컬 앱 실행용(테스트는 Testcontainers가 임의 포트로 자체 기동 — §2). 논리 DB 3개 `yris_core`·`yris_admin`·`yris_guide_gen`(pgvector는 guide_gen에 설치, D-37) | compose 미작성(§3) |

포트 충돌·proxy 구성(frontend dev 서버 → backend)은 frontend 셋업 시 이 표를 갱신하며 확정한다.
