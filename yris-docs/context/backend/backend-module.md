# Architecture: 백엔드 구조 표준 — 단일 모듈 + 도메인 패키지별 레이어드 + DB-per-service

| 항목 | 값 |
|---|---|
| 문서 ID | ARCH-backend-structure |
| 목적 | 백엔드 3개 서비스 레포가 공유하는 내부 소프트웨어 구조 표준(단일 모듈·도메인 패키지 레이어드·ArchUnit 의존 규칙)과 데이터 소유 전략(DB-per-service + 어드민 크로스 DB 예외 — D-37) |
| 작성자 | BE |
| 선행 문서 | `context/` (domain·architecture·decisions·constraints) |
| 후행 문서 | 서빙 ARCH(미작성 — D-17 정적 페이지 서빙), SPEC-* (도메인별 상세 스펙), 각 백엔드 레포 `CLAUDE.md` |
| 상태 | Review |
| 최종 수정일 | 2026-08-14 |

> 이 문서는 백엔드 3개 레포(`yris-core-api`·`yris-admin-api`·`yris-cowatch-api`)가 공통으로 따르는 **구조 표준 + 데이터 소유 전략**만 다룬다. **서빙 아키텍처**(회차별 정적 페이지 — `D-17`)는 별도 ARCH 문서로 분리 예정이며 아직 미작성이다. (2026-07-15 D-37로 개정 — 종전 여기 함께 적혀 있던 **admin→api 데이터 이동 방식**(`D-15` 재검토 중)은 어드민이 원본 DB에 직접 쓰는 것으로 결론나 "이동"이라는 단계 자체가 소멸했다. 대신 어드민의 크로스 DB 접근 수단·`yris_core` 스키마 변경 동기화 절차가 새 ARCH 소관 미결이다.) 참조 표기: `decisions.md D-n` / `constraints.md C-n` / `domain.md §n` = `docs/context/` 문서. 이 문서 §6의 `AD-n`은 이 ARCH 고유 결정 번호로 별개다.
>
> **결번**: `AD-1`·`AD-2`·`AD-5`·`AD-7`·`AD-8`·`AD-9`·`AD-10`·`AD-12` — 폐기된 구설계(포트/어댑터·convention plugin 순수 강제·게이팅 강제·아웃박스·골든 벡터·build-logic 서브모듈·JWKS·이벤트 발행)의 번호. **재사용 금지.** 경위는 `D-15`~`D-18` 참조.

---

## 1. 개요 & 설계 원칙 (Overview & Principles)

백엔드는 3개 서비스(→ `D-14`)이며, 각 서비스는 독립 배포 단위로 **자기 논리 데이터베이스를 소유**한다(단일 PostgreSQL 인스턴스 + `CREATE DATABASE` 분리 — `D-15`·`D-37`). 1차 논리 DB는 `yris_core`·`yris_admin`·`yris_guide_gen` 3개다(`D-37` 1항 — `yris_cowatch`는 1차 열거에서 제외·2차 재검토, DynamoDB 게시본(`D-19`)은 엔진이 달라 이 3분할 밖의 별도 스토어). 각 서비스 내부는 **단일 Gradle 모듈 + 도메인 패키지별 레이어드**로 구성한다(`D-16`).

**핵심 원칙**
- **DB-per-service + 어드민 예외**: 각 서비스가 자기 논리 DB를 소유(스키마·마이그레이션·계정)하고 원칙적으로 자기 DB만 읽고 쓴다. **단 yris-admin-api만 예외로 3개 논리 DB 전부에 직접 읽기·쓰기한다**(`D-37` 2항) — 서비스 간 데이터 **사본·미러 테이블을 두지 않기 위한 의도된 예외**다. yris-core-api·yris-guide-generator는 자기 DB만. (2026-07-15 D-37로 개정 — 종전 "각 서비스가 자기 논리 DB만 읽고 쓴다. 크로스 서비스 SQL 금지 — 서비스 간 데이터는 명시적 계약(API/이벤트 등)으로만") → §4
- **단순 우선 + 최소 도메인 규율**: 격리는 서비스 경계(MSA)가 담당하고, 서비스 내부는 전통 레이어드. 도메인 간 크로스 참조는 **service만** 가능하며, service 간 값 전달은 각 도메인 `dto/interdomain` 패키지의 `…Command`·`…Query`(입력)·`…Result`(출력) **record**로 한다 — entity가 도메인 경계를 넘지 못하게(§3 룰셋).
- **JPA 직결(DIP 없음)**: service가 Spring Data repository를 직접 사용, `@Entity` = 도메인 모델. 매핑·포트 계층 없음.
- **DDD 미채택**: application/domain 분리·domain service 없음 — 클래식 3레이어. 멀티모듈 DDD+Onion(서비스당 8모듈·포트/어댑터·convention plugin 컴파일 강제·build-logic 서브모듈)은 **기각된 대안**이다(D-16 대안·기각).
- **경계 강제는 ArchUnit**: 컴파일(모듈) 강제가 아니라 테스트 시점 룰 강제. 룰셋 §3.
- **AI는 생성 시점에만**(`D-03`), **게이팅도 생성 시점에**(`D-17`): 서빙 경로에 AI 호출도, 런타임 게이팅 판정도 두지 않는다.

**트레이드오프**: (얻음) 기능 하나=폴더 하나의 변경 지역성 · 빌드 기계장치 유지비 제거 · 매핑 보일러플레이트 제거. (잃음) 경계·순수성의 컴파일 강제 — ArchUnit 테스트로 약화(→ §7), 영속성 교체 보험 포기(Postgres·JPA 박제 — 교체 시나리오 부재 판단), 순수 단위 테스트 구역의 구조적 보장 없음(불변식은 entity 메서드 우선 관행으로 대체).

## 2. 기술 제약 & 목표 (Technical Constraints & Goals)

| 항목 | 값 |
|---|---|
| 제약 | **C-1 회차 게이팅**(생성·게시 시점 적용 — D-17), **soft delete**(D-10·D-15 7항 — D-37 6항으로 존치), 크로스 DB 직접 접근은 어드민만(D-37 2항 — core·파이프라인은 자기 DB 한정), 스택 Spring Boot 4.1 / Java 25 / Gradle |
| 성능 목표 | 서빙 ARCH 소관(정적 페이지 모델 기준으로 재정의 예정) |
| 규모 | 1차 6개 이상 작품, 장편 "865화 문제" 존재. 소규모 팀 |

## 3. 시스템 구조 & 컴포넌트 (Architecture & Components)

### Backend — 서비스 내부 (각 서비스 공통)

레포당 구조(예: `yris-core-api`, 도메인 = guide·search·progress·account). 패키지·클래스 네이밍은 **서비스 단축명**(core·admin·cowatch) 기준 — `com.yris.<단축명>` / `Yris<단축명>Application`. **논리 DB 이름은 서비스 단축명과 1:1이 아니다**(2026-07-15 D-37로 개정 — 종전 "논리 DB 네이밍도 `yris_<단축명>`"): `yris_core`·`yris_admin`은 Spring 서비스와 대응하지만 `yris_guide_gen`은 Spring 서비스가 아닌 파이프라인(`yris-guide-generator`) 소유다. 논리 DB 지도의 정본은 [data-model.md](../data-model.md) §1:

```
yris-core-api/                   Gradle 단일 모듈 (build-logic·convention plugin 없음)
├─ src/main/java/com/yris/core/
│  ├─ YrisCoreApplication.java   @SpringBootApplication
│  ├─ common/                    config(DataSource·Flyway) · exception · 공용 VO
│  ├─ guide/
│  │  ├─ controller/
│  │  │  ├─ external/           외부 클라이언트 HTTP 경계 — `GuideController`
│  │  │  └─ internal/           타 MSA HTTP 경계 — `GuideInternalController`(InternalController 접미)
│  │  ├─ dto/
│  │  │  ├─ api/
│  │  │  │  ├─ external/        외부 API — `request/`·`response/` (`…Request`/`…Response`)
│  │  │  │  └─ internal/        내부 MSA API — `request/`·`response/` (`…InternalRequest`/`…InternalResponse`)
│  │  │  └─ interdomain/        도메인 간 계약 — record 강제(룰 6)
│  │  │     ├─ command/         상태변경 입력 — `…Command`
│  │  │     ├─ query/           조회 입력 — `…Query`
│  │  │     └─ result/          서비스 반환 — `…Result`
│  │  ├─ service/               @Service — @Transactional · 오케스트레이션 · 도메인 로직 · interdomain↔entity 매핑 · 외부 연동 호출
│  │  ├─ repository/            Spring Data JpaRepository 인터페이스
│  │  └─ entity/                @Entity 도메인 모델 — 불변식 메서드 거처(관행)
│  └─ search/ · progress/ · account/   (동일 레이어, account = auth 통합 D-14)
└─ src/main/resources/application.yaml  open-in-view:false(AD-4) · 커넥션 풀 예산
```

- 도메인 배치(초안): `yris-core-api`=guide·search·progress·**account(auth 통합)** / `yris-admin-api`=anime·episode·block(생성·검수·게시) / `yris-cowatch-api`=room·sync·chat(2차).
- **각 서비스 = 독립 배포 단위 + 독립 논리 DB.** 내부 구조는 동일 표준.

**레이어 역할·규칙**
- `controller.external`: 외부 클라이언트(프론트·브라우저 확장) HTTP 경계. 클래스명 `GuideController`·`AuthController`(접두 없음). `dto.api.external`을 받아 `dto.interdomain`(Command/Query)으로 바꿔 service를 호출하고, `…Result`를 `dto.api.external` 응답으로 되돌린다. `@Entity` 시그니처 등장 금지.
- `controller.internal`: 다른 MSA 서비스용 내부 HTTP 경계. 클래스명 `InternalController` 접미(`GuideInternalController`). 취급 DTO가 `dto.api.internal`이라는 점만 external과 다르고 역할(api↔interdomain 변환 후 service 호출)은 동일.
- `dto.api`: 웹/HTTP로 주고받는 전송 객체. `external`(외부 클라이언트 — `…Request`/`…Response`)·`internal`(타 MSA — `…InternalRequest`/`…InternalResponse`)로 나뉘고 각각 `request`/`response` 하위 패키지를 둔다. **controller만** 참조(룰 1). `@Entity`를 필드로 담지 않는다. 상세는 [dto.md](./dto.md).
- `dto.interdomain`: **service의 입출력 계약** — 입력 `command`(상태변경)·`query`(조회), 출력 `result`(반환). controller·service가 공유하는 유일한 서비스 입출력 계약이라 external·internal·다른 도메인 호출이 **같은 service 메서드를 재사용**한다. **record 강제**, suffix `…Command`/`…Query`/`…Result`, `@Entity` 노출 금지(룰 3·6). 웹 경계 DTO(`dto.api`)와 별개 하위 레이어.
- `service`: 트랜잭션 경계(`@Transactional` 유일 위치). 오케스트레이션·도메인 로직·**`interdomain↔entity` 매핑**(`dto.api`는 참조하지 않는다 — `api↔interdomain` 변환은 controller 소관). 외부 연동(AI 호출 WebClient·DynamoDB 클라이언트)도 service가 직접 사용 — 전용 어댑터 레이어 없음, 클라이언트 빈 설정은 `common/config`. **도메인 간 크로스 참조는 service만** — 다른 도메인 접근은 그 도메인의 service 호출로만 하고, 값은 그 도메인 `dto.interdomain`의 `…Result` record로 받는다. 다른 도메인의 repository·entity 직접 참조 금지(룰 5). 비대화 완화: 불변식은 entity 메서드 우선, 치명 로직(게이팅 등)은 필요 시 순수 클래스 추출 — 강제 아님.
- `repository`: Spring Data 인터페이스.
- `entity`: `@Entity` = 도메인 모델. 불변식은 entity 메서드가 1순위 거처(관행).

**의존 방향**(패키지 레벨): 도메인 내부 — controller → service, controller → dto.api, controller·service → dto.interdomain, service → repository·entity, repository → entity, 전 레이어 → common. 역방향 금지. **도메인 간** — `A.service` → `B.service`·`B.dto.interdomain`만 허용, 그 외 크로스 참조(controller·dto.api·repository·entity) 전면 금지.

**데이터 흐름**
- 외부 HTTP: `External Request → controller.external → Command/Query → service → Result → External Response`
- 내부 MSA HTTP: `Internal Request → controller.internal → Command/Query → service → Result → Internal Response`
- 동일 서비스 내부 도메인 호출: `A.service → B.service → B.dto.interdomain`

**ArchUnit 룰셋 (구조 룰 8종 — 확정)**

| # | 룰 |
|---|---|
| 1 | **레이어 의존 방향 강제**(layeredArchitecture) — 위 의존 방향 선언 그대로: controller → service, controller → dto.api, controller·service → dto.interdomain, service → repository·entity, repository → entity, 전 레이어 → common. **`dto.api`는 controller만 접근**(service→dto.api 위반)·역방향 의존(service→controller, repository→service 등)·`common`→도메인 패키지 역참조 금지. controller의 repository 직접 접근(레이어 건너뛰기)도 이 룰이 차단 |
| 2 | `@Transactional`은 `..service..`에만 |
| 3 | `@Entity` 타입을 `..controller..`·`..dto..`(`dto.api`·`dto.interdomain` 전체)에 노출 금지 — 웹 경계는 DTO, 도메인 경계는 `…Result`로만 |
| 4 | `..entity..` 클래스에 public setter 메서드(`set*`) 금지 — 불변식·상태 전이 우회 차단. Lombok `@Setter`·`@Data` 생성분·수기 작성분 모두 검출 (`@Getter`·생성자 계열만) |
| 5 | **도메인 크로스 참조는 service만** — 다른 도메인 패키지의 클래스 참조는 `..service..`에서만 허용하고, 참조 대상은 그 도메인의 `..service..`·`..dto.interdomain..`로 한정. 다른 도메인의 repository·entity·dto.api·controller 참조 금지 |
| 6 | **`..dto.interdomain..` 계약 규약** — 최상위 타입은 **record**(`java.lang.Record` 상속 — 바이트코드로 검증 가능)이고 클래스명은 서브패키지별 suffix: `..command..`→`…Command`·`..query..`→`…Query`·`..result..`→`…Result` |
| 7 | **내부/외부 controller 명명 강제** — `..controller.internal..` 컨트롤러 클래스명은 `InternalController` 접미(`GuideInternalController`), `..controller.external..`은 `InternalController` 접미 금지(그냥 `…Controller`). external은 `Controller`로도 끝나므로 external 룰은 "`Controller` 접미 ∧ `InternalController` 접미 아님"으로 표현. 내부/외부 경계 혼입 차단 |
| 8 | **내부 API DTO 명명 강제** — `..dto.api.internal..` 최상위 타입은 `InternalRequest`/`InternalResponse` 접미(`GuideDetailInternalRequest`), `..dto.api.external..`은 해당 접미 금지(그냥 `…Request`/`…Response`). 룰 7과 같이 external은 부정절(`Request`/`Response` 접미 ∧ `Internal…` 접미 아님)로 표현 |

- 도메인 격리는 전면 금지도 전면 허용도 아닌 **service 한정 크로스 + interdomain 계약**이다(양극단은 기각 대안). entity의 도메인 경계 이탈은 룰 3(노출 금지)·5(참조 주체 한정)·6(record 계약)이 삼중 차단한다.
- 룰 4를 어노테이션 기준(`@Setter` 부착 금지)으로 쓰지 않는 이유: Lombok 어노테이션은 SOURCE retention이라 바이트코드에 없음 — ArchUnit(바이트코드 기반)이 탐지 불가. setter **메서드** 검출이 Lombok 생성분과 수기 setter를 모두 잡아 더 강하다.
- 게이팅 관련 룰(admin ungated 예외 등)은 🔴 미정 — 정적 서빙(D-17) 전제 재검토 후 추가.
- OSIV off(AD-4) + 룰 3 = 최후 방어선: entity 직렬화 시도는 LazyInitializationException으로 시끄럽게 드러남 — 의도된 설계.

**ArchUnit 룰셋 (테스트 스타일 룰 2종 — 확정)**

위 구조 룰 8종과 **별개 축**이다 — 대상이 프로덕션 구조가 아니라 테스트 코드의 assert 스타일이고, 근거도 D-16이 아니라 assert 스타일 강제 결정(구 D-64)이다. 룰 번호만 이어 붙인다. 규약 본문·근거는 [conventions.md](./conventions.md) 유닛 테스트 규약 절.

| # | 룰 |
|---|---|
| 9 | **Jupiter `Assertions` 금지** — `org.junit.jupiter.api.Assertions` 의존 금지. assert 진입점은 AssertJ `assertThat` 하나다 |
| 10 | **Hamcrest assert 진입점 금지** — `org.hamcrest.MatcherAssert` 의존 금지. **`org.hamcrest.Matchers`는 금지하지 않는다** — MockMvc가 matcher를 인자로 받는 자리를 막지 않기 위한 경계다(패키지 전체를 금지하면 그 경로가 통째로 막힌다) |

- 이 두 룰은 **테스트 클래스를 대상으로 돈다** — 기본 `ClassFileImporter`가 테스트를 이미 포함하므로 별도 옵션은 필요 없다(`new ClassFileImporter().importPackages("com.yris.<서비스 단축명>")`). 주의는 반대 방향이다: 구조 룰 8종용 importer에 `ImportOption.Predefined.DO_NOT_INCLUDE_TESTS`가 붙어 있으면 이 두 룰이 **대상 0건으로 조용히 통과**한다 — importer를 공유하지 않는다.
- 바이트코드 호출 기준이라 `import static`으로 우회한 호출도 import 줄이 아니라 **실제 호출 지점**으로 적발된다. checkstyle이 아닌 ArchUnit을 택한 근거는 [conventions.md](./conventions.md) 유닛 테스트 규약 절(D-64).
- **도입 자체는 아직이다** — 구조 룰 8종과 마찬가지로 세 백엔드 레포의 `build.gradle`·테스트에 ArchUnit 실물이 없다. 도입 시점은 구조 룰과 동일하게 스캐폴딩 첫 PR부터 CI 포함(§7)이고, 그전까지 위 두 룰은 강제 없는 리뷰 관행이다(D-64 선행 조건).

### Backend — 서비스 간

- 확정: 각 서비스 독립 배포 + 자기 논리 DB 소유(스키마·마이그레이션·계정). **크로스 DB 직접 접근은 yris-admin-api만** — 3개 논리 DB(`yris_core`·`yris_admin`·`yris_guide_gen`) 전부에 직접 읽기·쓰기하고, 서비스 간 **데이터 사본·미러 테이블은 두지 않는다**(`D-37` 1~3항). yris-core-api·yris-guide-generator는 자기 DB만. (2026-07-15 D-37로 개정 — 종전 "크로스 서비스 SQL 금지, 서비스 간 데이터는 명시적 계약(API/이벤트 등)으로만(`D-15`)")
- **admin→api 콘텐츠 "이동"은 소멸**(2026-07-15 D-37로 개정 — 종전 🔴 미정이던 이벤트 발행/동기 API/폴링 선택지, `D-15` 3·4항). 작품 축(anime·season·episode)의 **원본이 `yris_core`에 있고 어드민이 그 테이블에 직접 써서 온보딩**하므로 이동 단계 자체가 없다. soft-hide 전파도 어드민이 원본 상태 컬럼을 직접 갱신하는 같은 경로 — 별도 전파 채널이 필요 없다. 발행 신뢰성·아웃박스·메시지 브로커 선정 미결도 함께 해소.
- **어드민의 크로스 DB 접근 수단 = 다중 DataSource + 단일 계정 확정**(`D-37` 2항 — 어드민 DB 계정 하나가 3개 DB 권한). **트랜잭션 경계도 확정**(2026-08-14) — DB별 트랜잭션 매니저 + `@Transactional`에 매니저 이름 강제, 크로스 DB 원자성은 미지원(2PC 아님·DB별 커밋). **두 DB에 걸친 쓰기의 순서 규약도 확정**(2026-08-14) — 원자성 대신 순서로 감당한다: DB별 경계 분리 · 가리켜질 쪽 먼저 커밋(잔해는 고아 방향) · 되돌릴 수 없는 효과는 마지막 · 뒤 단계 멱등 · 잔해 조회 유지. 구현 규범 정본은 [cross-database.md](./cross-database.md) §4. → §6 AD-3
- **`yris_core` 스키마 동기화 = 크로스 레포 계약 테스트(CI 게이트) 확정** — admin CI가 core 레포를 추가 체크아웃해 core 마이그레이션 위에서 계약 테스트를 돌리고, core CI는 마이그레이션 변경 시 admin 스위트를 트리거한다. 절차 정본은 [ci.md](./ci.md) 계약 테스트 절(구 D-70).

### Frontend / AI · 파이프라인
해당 없음 (백엔드 전용).

## 4. 데이터 모델 (Data Model)

**서비스별 DB 소유 (DB-per-service + 어드민 크로스 DB 예외, D-15·D-37):** 논리 DB 지도(DB ↔ 소유 서비스 ↔ 보유 데이터)의 **정본은 [data-model.md](../data-model.md) §1**이다 — 여기서 재서술하지 않는다. 아래는 이 문서 소관의 데이터 소유 규범만 남긴다.

- **가이드 결과물·블록 원본은 AWS DynamoDB**(D-19 확정) — 소유·쓰기 경로는 확정(BE 소유, 게시 승격이 유일한 서빙-쓰기 — AI는 스테이징까지), **테이블 설계(파티션/정렬 키·GSI)만 🔴미정**. RDB 지도와의 정합 관리는 [data-model.md](../data-model.md) §0·§5 소관.
- **JWT 무상태 인증**: 서버 측 세션 저장을 두지 않는다 — 인증 세부의 정본은 [../auth.md](../auth.md)([data-model.md](../data-model.md) §2.5 참조).
- **크로스 DB 직접 접근은 yris-admin-api만**(2026-07-15 D-37로 개정 — 종전 "각 서비스는 자기 DB만 읽고 쓴다. 크로스 DB SQL 없음."). 어드민 DB 계정만 3개 논리 DB에 권한을 갖고, 그 외 서비스 계정은 자기 DB 한정(`D-37` 2·5항). yris-core-api·yris-guide-generator는 자기 DB만 읽고 쓴다. Flyway 마이그레이션 소유는 DB별 단일 서비스로 유지.
- **사본·미러 테이블 금지**(`D-37` 3항): 작품 축(anime·season·episode)의 **원본은 `yris_core`가 보유**하고, 어드민이 그 테이블에 직접 써서 작품을 온보딩한다. 종전 `yris_core` 사본 후보였던 `anime_catalog`·`season_catalog`·`episode_catalog`는 원본 승격으로 소멸.
- **anime·guide PK 채번은 yris-admin-api 단독**(`D-37` 4항). Fandom 식별자는 자연키·출처 표기이지 PK가 아니다. 파이프라인 내부 식별자(`entity_id`·delta 키 등)는 파이프라인이 계속 자체 발급 — 두 체계 공존.
- **서비스 내부 물리 FK 허용**(AD-6). 크로스 서비스 참조는 다른 DB라 FK 불가 — 논리 참조(ID만). 어드민이 크로스 DB에 직접 접근하더라도 **논리 DB가 다르면 물리 FK 자체가 불가**하므로 이 규범은 불변이다(`D-37` 6항).
- **soft delete 유지**(D-10·D-15): 물리 삭제 금지, 상태 컬럼. 조회는 **가시 상태 화이트리스트**(`status IN (published,…)`)로만(블랙리스트 금지 — 신규 상태 추가 시 뚫림).
- **콘텐츠 상태 전이**: 정본은 [ai/ai-pipeline.md](../ai/ai-pipeline.md) §6.7 — `draft → validated → approved → published`(+`hidden`: 스포일러 의심 1건 즉시 soft-hide, D-10 → 재검증 → 재게시). RDB 메타의 상태 표현은 DynamoDB 테이블 설계(D-19)와 함께 확정([data-model.md](../data-model.md) §3). RDB 메타 상태 변화의 서비스 간 전파는 **어드민이 원본 DB에 직접 쓰므로 별도 전파 채널이 필요 없다**(2026-07-15 D-37로 개정 — 종전 "전파 방식은 🔴미정").
- 회차 번호 체계(전역 오디널 vs (시즌,회차) 튜플)·블록 게이팅 태깅 입도는 guide 스펙에서 확정(미결 — `decisions.md` 미해결 참조).

## 5. 인터페이스 & 계약 (Interfaces & Contracts)

### repository (서비스 내부)
- 각 도메인 `repository` 패키지의 Spring Data `JpaRepository`를 service가 직접 사용한다. **DIP 없음** — 포트/어댑터·entity 매핑 계층을 두지 않는다(D-16). 근거: Postgres·JPA 박제로 교체 시나리오 부재, Spring Data 인터페이스는 이미 mock 가능.
- DynamoDB 접근(D-19 가이드 콘텐츠)은 JPA 아님 — SDK 클라이언트 직접 사용, 테스트 불편이 실증되면 그때 얇은 인터페이스 도입(선제 강제 안 함).

### 서비스 간 계약
- **어드민의 데이터 경로는 DB 직접 접근이다**(`D-37` 2항) — 콘텐츠 온보딩·반영을 위한 admin→api 서비스 간 API·이벤트 계약을 두지 않는다. (2026-07-15 D-37로 개정 — 종전 "🔴 데이터 이동 방식(admin→api 콘텐츠 전파를 동기 HTTP/이벤트/폴링 중 무엇으로)은 `D-15` 재검토에 종속 — 확정 전 구체 호출 미구현"의 **보류 사유(이동 방식 미결)가 소멸**했으므로 폐기. 구현 보류 게이트도 함께 해제.)
- **타 MSA HTTP 계약의 구조적 자리는 유지**: 서비스 간 HTTP가 필요해지면(예: cowatch 2차) 경계는 각 도메인 `controller.internal`, 와이어 스키마는 `dto.api.internal`(`…InternalRequest`/`…InternalResponse`) 소유다(§3 룰 7·8). 단 **어드민→core 콘텐츠 경로는 이 자리를 쓰지 않는다**(직접 DB 접근) — 1차엔 이 구조를 쓰는 구체 인터-MSA 호출이 아직 없다. ※ 서비스 내부 도메인 간 계약 `dto.interdomain`(§3)과는 별개 레이어다.
- 어드민 크로스 DB의 미결은 남지 않았다 — 접근 수단(다중 DataSource + 단일 계정), 트랜잭션 경계(DB별 매니저·이름 강제·원자성 미지원), **두 DB에 걸친 쓰기 순서 규약**(2026-08-14 확정)까지 정본은 [cross-database.md](./cross-database.md) §3·§4다.

### BE ↔ FE (동적 API — progress·auth·admin 등)
- **계약 정본은 코드(code-first), FE는 Zod 스키마를 수기로 작성해 소비**한다 — OpenAPI 문서는 Spring 코드에서 생성(springdoc)하고, FE 타입의 정본은 `z.infer`다(**D-36**, 2026-07-14 — [frontend/conventions.md](../frontend/conventions.md) 상태 분리·검증 원칙과 정합). ⚠️ **이전 서술("계약 정본은 OpenAPI, FE는 코드젠으로 소비")은 D-36으로 정정됐다** — 코드젠을 쓰지 않는다. 게이팅이 걸리는 사용자 가이드 서빙은 정적 페이지(D-17)라 이 절의 대상이 아니다 — 상세는 서빙 ARCH.

## 6. 주요 기술 결정 & 근거 (Decisions)

> 결번 안내는 문서 상단 참조. AD-1·2·9의 대체 내용 = D-16과 이 문서 §3.

### AD-3: 서비스별 단일 DataSource·EntityManagerFactory·TransactionManager (+ 어드민 예외 — D-37)
- 결정: 각 서비스는 자기 논리 DB에 단일 DataSource/EMF/TxManager. `common` config 소유. **단 yris-admin-api는 3개 논리 DB에 직접 접근하므로 단일 접속 전제의 예외다**(2026-07-15 D-37로 개정 — 종전 근거 "서비스 간 DB 공유가 없고"가 어드민에 한해 성립하지 않는다).
- 이유: yris-core-api 등 나머지 서비스는 여전히 자기 DB 단일 접속 — 불필요한 다중 EMF는 트랜잭션 경계를 모호하게 만들므로 두지 않는다.
- 접근 수단은 **다중 DataSource + 단일 계정으로 확정**(`D-37` 2항). **트랜잭션 경계는 2026-08-14 확정**됐다 — DB별 트랜잭션 매니저(`coreTransactionManager`·`guideGenTransactionManager`) + `@Transactional`에 매니저 이름 강제(생략하면 primary `yris_admin`에 조용히 붙는다) + **크로스 DB 원자성 미지원**(2PC 아님 — DB별 커밋). 이 바인딩이 D-44(번역 행 INSERT와 부모 포인터 세팅의 동일 트랜잭션)의 입력 제약을 만족시킬 수단이다.
- **두 DB에 걸친 쓰기의 순서 규약도 2026-08-14 확정**됐다 — 원자성을 얻는 것이 아니라 **부분 실패의 잔해를 고아 방향으로 몰아넣는** 규약이다: 한 `@Transactional`에 두 DB 쓰기를 넣지 않고, 가리켜질 쪽을 먼저 커밋하며, 되돌릴 수 없는 효과는 마지막에 두고, 뒤 단계는 멱등(UPSERT)으로 쓰며, 잔해를 세는 조회를 남긴다. 그래서 **두 DB에 걸친 쓰기 흐름을 이제 만들 수 있다** — 아웃박스·보상 트랜잭션·XA는 도입하지 않는다.
- **어드민 예외의 구현 규범 일체(배선·트랜잭션 경계·접근 수단·스키마 계약·테스트/CI 배선·강제 장치)의 정본은 [cross-database.md](./cross-database.md)다** — 구속 범위는 `yris-admin-api` 하나이고, 이 문서에서 재서술하지 않는다.

### AD-4: OSIV(Open Session In View) off
- 결정: `spring.jpa.open-in-view=false`. service가 응답에 필요한 데이터를 트랜잭션 안에서 완전 로딩해 반환한다.
- 이유: OSIV=true면 DB 커넥션을 응답 직렬화까지 점유(풀 고갈 요인)하고, 서비스 계층 밖에서 lazy 로딩 쿼리가 예측 불가하게 발생(N+1·트랜잭션 경계 흐림). off면 누락이 예외로 시끄럽게 드러난다.

### AD-6: 서비스 내부 물리 FK 허용 · soft delete 유지 (→ D-15 6·7항 · D-37 6항 존치)
- 결정: 자기 DB 안에서는 **물리 외래키 허용**(참조 무결성). 크로스 서비스 참조는 다른 DB라 FK 불가 — 논리 참조(ID만). soft delete는 유지(D-10).
- **D-37로도 불변**(2026-07-15): 어드민이 3개 논리 DB에 직접 접근하더라도 **논리 DB가 다르면 물리 FK 자체가 불가**하므로 크로스 DB 참조는 여전히 논리 참조뿐이고, soft delete도 그대로다(`D-37` 6항이 D-15 6·7항 존치를 명시).
- 이유: 자기 데이터 참조 무결성은 DB가 보장하는 게 이득. (no-FK 대안은 기각 — MSA로 DB가 실제 분리돼 크로스 경계·향후 분리 대비라는 no-FK의 근거가 소멸.)

### AD-11: progress·account 모두 yris-core-api 소유 (→ D-14·D-15)
- 결정: 진행도·account는 `yris_core` DB 소유(서버 측 세션 없음 — JWT 무상태, [data-model.md](../data-model.md) §2.5).
- 이유: auth를 yris-core-api 내부 도메인으로 통합한 D-14의 자연 귀결. 진행도·계정은 사용자 서빙 서비스의 핵심 데이터이고, 계정 삭제 cascade가 같은 DB 내(물리 FK/애그리거트)로 단순해진다.

## 7. 리스크 & 트레이드오프 (Risks → Mitigation)

- **[H2/Postgres 문법 괴리]** → **소멸** — 테스트 DB가 계층 무관 PostgreSQL 단일 엔진(Testcontainers 공급)으로 확정돼 방언 괴리 자체가 없다([testing.md](./testing.md) 테스트 DB 절, 구 D-46). H2 의존은 클래스패스에서 제거한다.
- **[단일 인스턴스 커넥션 고갈]** → 서비스별 논리 DB라도 인스턴스 커넥션은 공유 → PgBouncer + 서비스별 풀 예산(합계 < max_connections). 수치는 운영 상세(미결).
- **[경계 침식 — 컴파일 강제 부재]** → ArchUnit 룰셋(§3)을 스캐폴딩 첫 PR부터 CI에 포함. 룰이 못 잡는 우회 패턴 발견 시 룰 추가가 기본 대응.
- **[스캐폴딩 시점 ArchUnit 룰의 공허 통과]** → 위 "첫 PR부터"를 지키면 그 시점엔 **도메인 패키지가 0개**라 룰 8종의 대상 클래스가 전부 빈다. ArchUnit은 빈 should 절을 기본적으로 실패로 취급하므로(`archRule.failOnEmptyShould` 기본 `true`) 룰이 그대로는 안 돌고, 그렇다고 `allowEmptyShould(true)`만 붙이면 **아무것도 검사하지 않으면서 초록**인 상태가 되어 도메인이 생긴 뒤에도 조용히 굳는다. → **`allowEmptyShould(true)`와 회수 가드 테스트를 한 쌍으로 넣는다**: `com.yris.<단축명>` 아래에 도메인 패키지(`common`·구조 테스트 패키지 제외)가 **1개 이상 생기면 실패**하고, 실패 메시지가 `allowEmptyShould(true)` 제거를 지시한다. 첫 도메인을 만드는 PR이 물리적으로 이 설정을 걷게 되므로 **조용한 초록이 스스로 만료된다**. 서비스 레포 3개가 전부 도메인 0개에서 스캐폴딩하므로 공통 규약이다.
- **[단일 모듈 비대화]** → 서비스가 이미 MSA로 작아 가능성 낮음. 빌드·테스트 시간이 실제 병목이 되면 모듈 분리 재평가 — 도메인 패키지 경계가 분리선.
- **[service 비대화]** → 트랜잭션·오케스트레이션·도메인 로직이 한 레이어에 집중 → 불변식은 entity 메서드 우선 관행, 치명 로직은 순수 클래스 추출(선택지). 재분리 필요성은 코드 증거로 재평가.
- **[core 스키마 변경이 어드민을 조용히 깨뜨림]** → `yris_core` 스키마 소유(Flyway)는 core인데 어드민이 그 테이블에 직접 쓴다(D-37 3·5항) → **완화 = 크로스 레포 계약 테스트 CI 게이트**(양방향 — [ci.md](./ci.md) 계약 테스트 절, 구 D-70): core의 컬럼 변경이 core PR 단계에서 admin 계약 테스트 실패로 드러난다.
- **[설계 공백이 구현을 앞지르는 위험]** → 게이팅 강제(§3)는 미결 확정 전 구현 착수 금지. 서비스 간 계약(§5) 게이트는 해제(D-37 — 데이터 이동 방식 미결 소멸). 어드민 크로스 DB 게이트는 **해제됐다**(2026-08-14 — 접근 수단·트랜잭션 경계·쓰기 순서 규약 전부 확정). 두 DB에 걸친 쓰기도 착수 가능하며, 대신 [cross-database.md](./cross-database.md) §4-4의 다섯 규칙(경계 분리·가리켜질 쪽 먼저·되돌릴 수 없는 효과 마지막·뒤 단계 멱등·잔해 조회)을 지킨다. 미결 목록을 스캐폴딩 전 확인.

## 8. 비기능 대응 방안 (How NFRs are met)

- **격리/독립성**: DB-per-service(D-15·D-37 — 크로스 DB 직접 접근은 어드민만) + ArchUnit 경계·순수 룰(§3).
- **배포 안정성**: 서비스 독립 배포, 커넥션 예산, readiness/liveness 분리. 단 **admin 서버는 health API를 두지 않는다**(전 엔드포인트 인가 필수 D-18에 예외를 만들지 않음 — [api.md](./api.md) 확정 규칙) — 프로브는 core·cowatch만.
- 정확성(C-1)·서빙 성능은 서빙 ARCH 소관(D-17).

## 9. 시퀀스 다이어그램
해당 없음 — 서빙 흐름은 재검토 확정 후 서빙 ARCH에서 작성(D-17). 데이터 "이동" 흐름은 D-37로 소멸(어드민이 원본 DB에 직접 쓴다 — §3 서비스 간).

## 10. AI 품질·평가·비용 인프라
해당 없음 (서빙 백엔드는 AI 미호출). 챗봇·파이프라인은 각 ai 레포 ARCH.

---

## 미결정 (NEEDS CLARIFICATION)

1. ~~어드민의 두 DB에 걸친 쓰기 순서 규약~~ → **해소**(2026-08-14) — 접근 수단·트랜잭션 경계에 이어 순서 규약까지 확정됐다([cross-database.md](./cross-database.md) §4-4 — 원자성 대신 잔해를 고아 방향으로 몰아넣는 다섯 규칙). D-44(번역 행 INSERT와 부모 포인터 세팅의 동일 트랜잭션)는 확정된 매니저 바인딩으로 충족 수단이 생겼다 — 전역 반영은 `/update-context` 소관. → §6 AD-3.
2. **서빙 아키텍처** — 회차별 정적 페이지(`D-17`)의 생성 주체·저장 위치·서빙 방식·재생성 전파·성능 목표. → 별도 서빙 ARCH(미작성).
3. **게이팅 강제 방식·게이팅 관련 ArchUnit 룰** — 정적 서빙(`D-17`) 전제 재검토. 구조 룰 8종은 확정(§3). 룰 확정 시 admin ungated 예외 포함.
4. **인증 세부 스펙** — 유저 토큰 스펙·클레임·폐기, admin 자체 인증 방식(분리 원칙은 `D-18` 확정). 크로스 서비스 검증은 2차 재평가.
5. **검색 경로** — 정적 페이지 모델에서의 검색·게이팅 재설계.
6. ~~`yris_core` 스키마 변경 동기화 절차~~ → **해소** — 크로스 레포 계약 테스트 CI 게이트로 확정(정본 [ci.md](./ci.md) 계약 테스트 절, 구 D-70). 남는 세부(트리거 방식·마이그레이션/릴리스 순서 규약)는 CI 구현에서. → §7.
7. **장편 회차 번호 체계** — 전역 오디널 vs (시즌,회차) 튜플. → guide 스펙.
8. **블록 게이팅 태깅 입도** — 회차형/누적형 저장 단위. → guide 스펙.
9. **챗봇 봉합선 상세** — 2차 별도 ARCH.
10. **운영 상세**(커넥션 예산·헬스체크 수치) — 배포 시점.
