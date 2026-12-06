# Backend 코딩 컨벤션

> **SSOT**: 백엔드 코딩 컨벤션(Spring Boot·JPA·Flyway 규약)의 정본은 이 문서다(루트 [conventions.md](../conventions.md) 첫머리 — 컨벤션 정본은 `docs/context`, 레포 `CLAUDE.md`와 겹치면 정본 우선). 단 **실행·빌드·스택 사실**(명령어·버전 숫자)의 정본은 `backend/CLAUDE.md`에 남긴다.

**경계** — 아래는 여기서 재서술하지 않는다:
- 구조 표준(모듈 구성·의존 규칙·DB-per-service) → [backend-module.md](./backend-module.md)
- git·커밋·SDD 워크플로 → 루트 [conventions.md](../conventions.md) (그중 git·CI 규약은 D-13)
- 테스트 계층·테스트 DB·픽스처 → [testing.md](./testing.md) (단 **유닛 테스트 이름·표기·assert 스타일**과 그 이름이 보이게 하는 빌드 설정은 이 문서 "유닛 테스트 규약" 절 소관)

> ⚠️ 레포 세분화(D-14)는 **물리 분리까지 완료**됐다. 현 코드는 레포별 단일 Gradle 프로젝트이고(`yris-core-api`·`yris-admin-api`·`yris-cowatch-api` — 전부 `yris-spring-api-template` 원본, 베이스 패키지 `com.yris.template`), 단일 모듈 표준(D-16)과 정합하되 **도메인 패키지 스캐폴딩은 미착수**다. 경로 인용은 레포 폴더명 기준(`yris-core-api/...`). → [architecture.md](../architecture.md) 드리프트 절

## 스택 (요약 — 정본은 링크)

- Spring Boot 4.1 계열 · Java 25 · Gradle(wrapper), Spring MVC + Spring Data JPA + Flyway. 버전 숫자·실행 명령의 정본은 `backend/CLAUDE.md`, 스택 결정 근거는 D-08.
- DB: 운영 **PostgreSQL** / 테스트는 **계층 무관 PostgreSQL 단일 엔진 — 공급 = Testcontainers**(H2 의존은 클래스패스에서 제거, 정본 [testing.md](./testing.md) 테스트 DB 절). 상세는 아래 Flyway 절.

## 코드 규약 (확정)

- **ArchUnit 구조 룰 1~8**(레이어 의존 방향 강제 — `dto.api`는 controller만 접근 · `@Transactional`은 service만 · `@Entity`를 controller·dto에 노출 금지 · entity public setter 금지 · 도메인 크로스 참조는 service만 — 대상은 타 도메인 service·`dto.interdomain` 한정 · `dto.interdomain`은 record + `…Command`/`…Query`/`…Result` suffix · `controller.internal`은 `InternalController` 접미·`dto.api.internal`은 `InternalRequest`/`InternalResponse` 접미 강제) — D-16 확정. 규범 전문은 [backend-module.md](./backend-module.md) §3.
- **다중 트랜잭션 매니저 레포에서는 `@Transactional`에 매니저 이름을 명시한다** — `@Transactional("coreTransactionManager")`. 대상은 논리 DB 3개를 직접 쓰는 `yris-admin-api` 하나이고(D-37 2항 — 크로스 DB 접근은 어드민만), 이름을 생략하면 primary(`yris_admin`)에 조용히 붙어 크로스 DB 쓰기의 롤백 경계가 틀어진다. 레포 한정 ArchUnit 룰이 강제한다 — 근거·가드 정본은 [cross-database.md](./cross-database.md) §4·§9.
- **패키지 네이밍**: `com.yris.<서비스 단축명>.<도메인>.<레이어…>`(예: `com.yris.core.guide.service` · 중첩 레이어 `com.yris.core.guide.controller.external`·`…dto.interdomain.command` — 단축명은 core·admin·cowatch) — [backend-module.md](./backend-module.md) §3 트리가 정본.
- **예외 처리**: 도메인 예외는 `common`의 공통 베이스를 상속해 entity·service에서 던지고, HTTP 상태 매핑 **코드의 위치**는 단일 `@RestControllerAdvice`(common)로 한정 — advice는 공통 베이스만 참조(도메인 개별 예외 직접 참조 금지). 어떤 예외가 어떤 상태 코드·에러 바디로 매핑되는지는 [api.md](./api.md) 소관(RFC 9457 ProblemDetail).
- **Lombok 범위**: `entity` 패키지에서 `@Setter`·`@Data` 금지(`@Getter`·생성자 계열만) — setter의 불변식·상태 전이 우회 차단. 강제는 ArchUnit 룰 4(public setter 메서드 `set*` 금지) — Lombok 어노테이션은 SOURCE retention이라 어노테이션이 아닌 생성된 setter 메서드를 검출한다(수기 setter 포함).
- **불변 우선**: VO는 `record`, 필드는 `final` 기본(JPA 제약상 entity 필드는 예외), 컬렉션은 불변 반환 — entity·VO의 부수효과 최소화, 룰 4(setter 금지)의 우회로 차단. 강제 수단 없음 — 리뷰 관행.
- **OSIV off** — 정본은 [backend-module.md](./backend-module.md) AD-4.
- **soft delete·가시 상태 화이트리스트 조회** — 정본은 [backend-module.md](./backend-module.md) §4(D-10·D-15 7항 — D-37 6항으로 존치).
- **enum 표현 — DB·API 경계는 문자열**: 코드에선 Java `enum` 허용(고정 값 집합의 타입 안전)하되 **DB·API 경계에선 문자열로 푼다**. ① **DB**: PostgreSQL native enum(`CREATE TYPE … AS ENUM`) 금지 — 컬럼은 `VARCHAR`, JPA 매핑은 `@Enumerated(EnumType.STRING)` 강제(`ORDINAL` 금지 — enum 상수 순서가 바뀌면 기존 row 의미가 붕괴한다). 허용값 검증은 **앱 레이어**(DB `CHECK` 미사용 — 값 추가 시 마이그레이션 부담 회피). ② **API**: DTO·OpenAPI 필드 타입은 `String`, 닫힌 enum 스키마(`enum: […]`)로 박지 않는다 — 허용값은 [api.md](./api.md)·스펙에 문서화하고 위반은 ProblemDetail 400. 직렬화는 내부 Java enum → String(`name()`/Jackson `@JsonValue`). 근거: native enum·닫힌 스키마는 값 추가가 `ALTER TYPE`·클라이언트 breaking change로 번지고 와이어 표현과 내부 enum을 결합한다. varchar+`STRING`·문자열 DTO는 이식성·전방호환을 확보한다.

- **파라미터 개수 — 5개 이상이면 리팩토링 권장**: 메서드·생성자 파라미터가 **5개 이상이면 리팩토링을 권장**한다(강제 아님 — 리뷰 관행). 기본 대안은 파라미터 객체(`record`)로 묶기 — interdomain 경계는 이미 `…Command`/`…Query`/`…Result` record 규약(룰 6)과 정합. 정당한 근거가 있으면 그대로 두되 판단은 리뷰에서.

## 주석

주석은 **동작이 아니라 의도**를 담는다 — 코드를 읽으면 알 수 있는 것은 쓰지 않고, 코드로는 알 수 없는 것(왜 이 선택인가 · 무엇을 하지 않기로 했는가 · 어기면 무슨 사고가 나는가)만 남긴다. 형식은 **JavaDoc**을 기본으로 한다.

- **같은 내용을 중복해서 적지 않는다**: 같은 설명을 여러 곳에 옮겨 적는 대신 한 곳에만 두고, 나머지 지점은 `@see`·`{@link}`로 가리켜 독자가 직접 찾아가게 한다. 설명은 산문이라 컴파일러도 테스트도 중복을 잡지 못하고, 한쪽만 고치면 나머지가 조용히 거짓이 된다. IDE에서 두 태그 모두 클릭 이동하므로 찾아가는 비용은 사실상 0이다.
- **첫 문장은 한 줄 요약, 본문은 `<p>` 3문단 이내**: JavaDoc 첫 문장은 IDE 툴팁·요약 인덱스로 나가므로, 뒤에 긴 설명이 붙으면 호출부에서 툴팁이 쓸모없어진다.
- **주석에 컨텍스트 앵커를 쓰지 않는다**: `D-n`·`SD-n`·`AD-n`·`ARCH §n`·룰 번호는 그 자체로 아무 정보를 나르지 않고, 문서가 개정되면 코드가 조용히 어긋난다. 근거는 **문장으로 병기**하고, 그래도 가리킬 곳이 필요하면 **문서 경로**(`{@code yris-docs/context/backend/backend-module.md}`)를 쓴다. 코드 안 참조는 앵커가 아니라 `@see`·`{@link}`다.
- **시한부 문장에는 `TODO` 마커와 회수조건을 붙인다**: "지금은"·"아직"·"그때 가서"가 들어간 문장은 언젠가 거짓이 된다. 마커는 `TODO` 하나로 통일한다(`STUB`·`FIXME` 병용 금지 — 회수 대상이 grep 한 번에 전량 잡혀야 한다). 티켓 키는 마커가 아니라 본문에 적는다.
- **떠 있는 `//` 블록을 두지 않는다**: 어떤 요소에도 붙지 않은 주석은 javadoc 산출물·IDE 툴팁 어디에도 도달하지 않아 파일을 직접 열어야만 읽힌다. 요소에 붙는 JavaDoc이거나, **위치 자체가 의미인** 문장 옆 인라인 `//`(`TODO` 등)이거나 둘 중 하나다.
- **`@param`은 public API와 `record` 컴포넌트에만 필수**: private 메서드는 산문으로 충분하다. **`@return`은 시그니처가 말하지 않는 것이 있을 때만** 단다(예: 인자가 `null`이면 `null`을 그대로 돌려준다). 전면 강제는 `@return the result` 류의 잡음을 만든다.

## Flyway 규약 (확정)

- 파일명 `V<버전>__<설명>.sql`, 위치 `<서비스 레포>/src/main/resources/db/migration/`(예: `yris-core-api/src/main/resources/db/migration/`) — 실행 명령·경로 사실의 정본은 각 레포 `CLAUDE.md`. 현재 마이그레이션 0건(스키마 미정 — 아래 미결).
- **Flyway 마이그레이션 소유는 DB별 단일 서비스**(자기 논리 DB 한정 — D-37 5항): `yris_core` = yris-core-api, `yris_admin` = yris-admin-api, `yris_guide_gen` = yris-guide-generator. 남의 DB에 마이그레이션을 추가하지 않는다.
- **GRANT는 어드민만 예외** — 어드민 DB 계정만 3개 논리 DB(`yris_core`·`yris_admin`·`yris_guide_gen`)에 권한을 갖고, 그 외 서비스 계정은 자기 DB 한정(D-37 2·5항). 어드민이 `yris_core`의 작품 축 테이블에 **직접 쓰는 것이 정상 경로**다(사본·미러 테이블 금지 — D-37 3항). (2026-07-15 D-37로 개정 — 종전 "마이그레이션·계정·GRANT는 자기 논리 DB 한정 + 크로스 서비스 SQL 금지"에서 어드민 예외가 생겼다.) 일반 규범의 정본은 [backend-module.md](./backend-module.md) §4.
- **테스트 DB**: 전 계층 **PostgreSQL**(Testcontainers 공급 — JVM당 static 싱글턴) / 운영 = **PostgreSQL**(D-08). Flyway는 **단일 `db/migration`**(벤더가 PostgreSQL 하나라 벤더 분기 불요) — 상세는 [testing.md](./testing.md) 테스트 DB 절.

## 유닛 테스트 규약 (확정)

이름·표기와 **그 이름이 보이게 하는 최소 빌드 설정**만 여기 둔다. 테스트 계층·테스트 DB·픽스처는 [testing.md](./testing.md), 이름의 트랙 공통 원칙(단위 용어·시나리오 단위·판별자)은 루트 [conventions.md](../conventions.md) 유닛 테스트 이름 절.

- **식별자는 영문, 한국어 이름은 `@DisplayName`으로 단다**: `@Nested` 클래스와 `@Test` 메서드에 붙인다. **최상위 테스트 클래스에는 붙이지 않는다** — 클래스 이름이 곧 대상 유닛 식별자(`GuideServiceTest`)이고 JUnit이 그대로 표시한다(루트 [conventions.md](../conventions.md) 유닛 테스트 이름 절의 "최상위 suite = 식별자 그대로"). `@Nested`는 상황을 나타내는 한국어 명사구(`@DisplayName("진행도 이후 회차")`), 메서드는 기대 동작 한 문장(`@DisplayName("조회를 거부한다")`)(구 D-59 — 이 절이 정본).
- **메서드명을 한글이나 언더스코어로 쓰지 않는다**: checkstyle `TypeName`·`MethodName`이 Checkstyle 기본 정규식(`^[A-Z][a-zA-Z0-9]*$` · `^[a-z][a-zA-Z0-9]*$`)으로, CI에서 `checkstyleMain checkstyleTest` 둘 다 `maxWarnings = 0`으로 강제된다([ci.md](./ci.md)). Gradle `--tests` 필터도 raw 메서드명만 매칭하므로 선별 실행을 하려면 식별자가 영문이어야 한다. **검토·기각한 대안(구 D-59)**: 한글 메서드명 직접 — javac·JUnit·Gradle·XML·`--tests` 전 구간 동작을 프로브로 확인했고 checkstyle도 `SuppressionXpathSingleFilter` 한 블록으로 통과 가능하나, `maxWarnings = 0` 무관용 정책 아래 **예외 창구를 처음 여는 비용**이 이름 이중 관리를 없애는 이득보다 크다. / `@DisplayNameGeneration(ReplaceUnderscores.class)` — 언더스코어 메서드명이 같은 `MethodName` 규칙에 걸려 같은 예외가 선행돼야 하므로 같은 이유로 기각.
- **이름 이중 관리는 리뷰에서 잡는다**: 메서드명과 `@DisplayName`이 어긋난 채로 한쪽만 수정된 것은 리뷰 반려 사유다. 강제 수단 없음 — 리뷰 관행.
- **`@DisplayName`은 JUnit XML까지 도달한다**: Gradle 현행 버전에서 `<testcase name>`·`<testsuite name>`에 그대로 실린다. 다만 `classname`은 항상 FQCN이다 — CI 그룹핑 전제는 루트 [conventions.md](../conventions.md) 유닛 테스트 이름 절.
- **파라미터라이즈드는 `@ParameterizedTest(name = "…")`로 invocation 이름을 짓는다**: `@DisplayName`을 파라미터라이즈드에 붙이면 **컨테이너 이름**이 되고 개별 invocation 이름이 되지 않는다. 최소 하나의 인자를 이름에 넣어 행을 식별한다.
- **String 인자는 이름에 따옴표째 실린다**: `quoteTextArguments` 기본값이 `true`라 `tier` 인자가 `"FREE"`로 표기된다. 따옴표가 거슬리면 `@ParameterizedTest(quoteTextArguments = false)`로 개별 해제한다. 단 이 속성은 도입 시점 기준 `@API(EXPERIMENTAL)`이라 업그레이드 때 재확인 대상이다.
- **Jupiter 메이저 계열에 따라 기본값이 갈린다**: 현행 BOM이 끌어오는 계열의 정확한 버전은 `backend/CLAUDE.md`가 정본이다. 외부 가이드를 그대로 옮기기 전에 그 가이드가 어느 계열 기준인지 확인한다 — 위 `quoteTextArguments`와 `DisplayNameGenerator` 오버라이드 시그니처(옛 arity는 `@Deprecated`)가 계열 사이에서 갈린 지점이다. 파라미터라이즈드 **기본 이름 패턴 자체**는 계열 사이에 차이가 없다(달라 보이는 것은 인자 값에 따옴표가 붙기 때문).
- **콘솔에 이름이 보이게 `testLogging`을 켠다**: Gradle 기본은 실패만 로깅해 통과한 테스트의 `@DisplayName`이 아예 출력되지 않는다. 각 백엔드 레포 `build.gradle`의 `test` 태스크에 `testLogging`의 `events`(passed·skipped·failed)와 `displayGranularity`를 설정한다(D-14).

### assert — 진입점은 AssertJ 하나 (확정)

세 후보(AssertJ 3.27.7 · JUnit Jupiter 6.0.3 · Hamcrest 3.0)가 **이미 전부 테스트 클래스패스에 있다** — 모듈형 테스트 스타터 4개가 각각 `spring-boot-starter-test`를 전이로 끌어오기 때문이다. 고를 문제만 남았고, 아래가 그 선택이다(구 D-62~D-65 — 이 절이 정본. 같은 픽스처를 세 스타일로 실패시켜 메시지를 비교해 정했다).

- **assert는 AssertJ `assertThat`만 쓴다**: `org.junit.jupiter.api.Assertions`와 `org.hamcrest.MatcherAssert`는 금지다. 근거는 실패 메시지의 정보량 — Jupiter의 컬렉션 assert는 전체 동등 비교뿐이라(`assertIterableEquals`·`assertArrayEquals`·`assertLinesMatch`) **포함 검증**이 `assertTrue(list.contains(x))`로 접히고 메시지가 `expected: <true> but was: <false>`로 실제 값을 잃는다. 객체 비교도 통짜 `toString`이라 어느 필드가 틀렸는지 사람이 대조해야 한다(AssertJ `usingRecursiveComparison`은 다른 필드를 이름·값으로 짚는다). 알려진 대가 하나 — **예외가 아예 발생하지 않은 경우**의 메시지는 Jupiter가 더 낫다(`but nothing was thrown` vs 기대 타입이 빠진 AssertJ 문구). 잃는 정보가 테스트 소스를 열면 즉시 보이는 한 줄이라 감수한다.
- **`org.hamcrest.Matchers`(matcher 자체)는 금지 대상이 아니다**: 금지되는 것은 assert **진입점**뿐이다. MockMvc가 matcher를 인자로 받는 자리(`jsonPath("$.x", is(...))`)를 막지 않기 위한 경계다.
- **정적 임포트 표기도 하나로**: `import static org.assertj.core.api.Assertions.assertThat;` 형태만 쓴다. `Assertions.assertThat(...)`처럼 클래스명을 붙이면 Jupiter `Assertions`와 육안 구분이 안 된다.
- **인자 순서는 actual → expected** — Jupiter(`assertEquals(expected, actual)`)와 반대다. 섞어 쓰면 실패 로그가 거꾸로 읽힌다.
- **상황별 표준 표현**: 값 동등 `isEqualTo` · 불리언 `isTrue`(조건식을 접지 않는다 — 값 assert로 바꿀 수 있으면 그쪽) · 컬렉션 `contains`/`containsExactly`/`containsExactlyInAnyOrder` · 객체 전체 `usingRecursiveComparison().isEqualTo(...)`(equals가 id 기반인 entity에 특히 필요) · 필드 일부 `extracting(A::x, A::y).containsExactly(...)` · 예외 `assertThatThrownBy(...).isInstanceOf(...).hasMessage(...)`(부분 일치는 `hasMessageContaining`, 단 식별자는 포함시킨다) · 예외 없음 `assertThatCode(...).doesNotThrowAnyException()`.
- **controller 슬라이스는 `MockMvcTester` + `assertThat`**: `assertThat(mvcTester.get().uri("/api/guides/1")).hasStatus(200)` 형태로 쓰고, 고전 `mockMvc.perform(...).andExpect(...)`는 신규 코드에서 쓰지 않는다 — 레이어마다 assert 문법이 갈리는 것을 막는다. spring-test에 이미 포함돼 있어 의존성 추가는 없다(D-63).
- **소프트 assert(`SoftAssertions`·`assertSoftly`)는 기본 금지**: 먼저 `usingRecursiveComparison`·`extracting`으로 대체되는지 본다 — 대부분 대체된다. 여러 실패를 모아 보고 싶다는 충동은 대개 **한 케이스에 시나리오가 여럿**이라는 신호다(루트 [conventions.md](../conventions.md) 유닛 테스트 이름 절). 대체 불가한 이유를 리뷰에서 설명할 때만 쓴다 — 강제 수단 없음, 리뷰 관행(D-65).
- **강제는 ArchUnit 룰**: 위 두 금지는 ArchUnit으로 잡는다(바이트코드 기준이라 `import static` 우회도 실제 호출 지점으로 적발). checkstyle 정규식은 AssertJ 자신을 오탐하고 `IllegalImport`는 static import를 놓쳐 채택하지 않았다 — `maxWarnings = 0` 정책에서 오탐은 곧 빌드 실패다([ci.md](./ci.md)). 룰 정의는 [backend-module.md](./backend-module.md) §3 ArchUnit 룰셋(테스트 스타일 룰 2종). **단 ArchUnit은 아직 세 백엔드 레포 어디에도 실물이 없다** — 도입 전까지 이 절의 금지는 강제 없는 리뷰 관행이고, 의존성 도입과 룰 구현은 별도 태스크다(D-64 선행 조건).

## 제안 (팀 미합의 — 채택 시 본문 승격)

현재 없음.

## 미결

- 🔴 **게이팅 강제 방식·게이팅 관련 ArchUnit 룰** — 구조 룰 8종은 확정(D-16, [backend-module.md](./backend-module.md) §3), 게이팅 관련 룰만 정적 서빙(D-17) 전제에서 재검토. 정본은 backend-module §3·미결 #3.
- 🟡 **DB 스키마·ERD** — DB 종류는 코드상 확정, 스키마 설계는 미정(D-08). 마이그레이션이 0건인 이유.
- 🔴 **인증(auth) 세부 스펙** — 유저 토큰 스펙·admin 자체 인증 방식 미정(분리 원칙만 D-18 확정). 확정 전까지 인증 관련 코드 컨벤션은 이 문서에 두지 않는다.
- **어드민 크로스 DB의 다중 DB 쓰기 순서 규약 = 확정**(2026-08-14 — 정본 [cross-database.md](./cross-database.md) §4-4). 접근 수단·트랜잭션 매니저 바인딩·이름 강제·원자성 미지원에 이어 마지막 미결이 닫혔다. 원자성을 얻은 것이 아니라 **부분 실패의 잔해를 무해한 방향으로 고정**하는 규약이다 — 한 `@Transactional`에 두 DB 쓰기를 넣지 않고, 가리켜질 쪽을 먼저 커밋하며(잔해 = 고아 행), 되돌릴 수 없는 효과는 마지막에 두고, 뒤 단계는 멱등(UPSERT)으로 쓰며, 잔해를 세는 조회를 남긴다.
- **`yris_core` 스키마 동기화 = 크로스 레포 계약 테스트(CI 게이트)로 확정** — 절차 정본은 [ci.md](./ci.md) 계약 테스트 절. 마이그레이션/릴리스 순서 규약 등 세부만 CI 구현에서 남는다.

전체 미해결 목록은 [decisions.md](../decisions.md) 하단 참조.
