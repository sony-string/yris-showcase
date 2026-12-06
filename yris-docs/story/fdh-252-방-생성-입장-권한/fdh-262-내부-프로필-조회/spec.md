# Spec: 같이보기 방 생성·입장·권한 — core 내부 프로필 조회 (core-profiles)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-252-core-profiles |
| 도메인 | BE (`yris-core-api`) |
| 목적 | cowatch가 방장 닉네임을 해소하도록 core에 첫 내부 API(사용자 UUID 목록 → 닉네임·닉네임 코드)와 그 전용 내부 포트를 두고, 내부 이름 규칙 ArchUnit 룰 7·8을 문서 정본에 맞추는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-252 (Approved) · ARCH-FDH-252 (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-09-30 |

> 참조: `ARCH §n` = [architecture.md](../architecture.md) · `FR-n`·`US-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · `C-n` = [constraints.md](../../../context/constraints.md) · 「room-core §n」 = [SPEC-FDH-252-room-core](../fdh-222-공개방-기반-서버/spec.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html). §4 케이스 표의 `#`는 이 문서 로컬 번호다. 코드 사실은 `yris-core-api` develop 기준이다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-core-api` 한 PR
  - `GET /v1/internal/users/profiles?ids=` — 활성 사용자의 닉네임·닉네임 코드 일괄 조회
  - 내부 포트 — 두 번째 커넥터 8081과 포트 가드. 내부 컨트롤러는 8081로 들어온 요청만 받고 8080이면 404(SD-15)
  - ArchUnit 룰 7·8을 문서 정본(접미형)으로 정정 — 내부 컨트롤러·DTO가 처음 생기므로 같은 PR이어야 한다(지금의 접두형 룰은 `…InternalController`를 실패시킨다)
  - 노출 필드 가드(`PersonalDataExposureTest` 확장)
- 도메인: BE
- 연결: PRD [FR-9, US-4-1] / Architecture [코드 실측 3, §3 Backend(`yris-core-api`), §5.3, §11] / 장부 [SD-9, SD-15] / 전역 [`backend/backend-module.md` 룰 7·8, `backend/observability.md`, C-4]
- 머지·배포 순서: FDH-263과 독립이다. 공개 ALB 대상은 8080이고 포트 가드가 8080의 내부 호출을 404로 끊으며, 8081은 263 2단계가 cowatch 보안그룹을 열기 전까지 아무도 닿지 못한다. 대신 포트 가드 케이스(17~19)가 머지 조건이다.
- 이 슬라이스 밖: 호출 쪽 해소기·캐시·100개 분할·장애 차단(room-core §2 닉네임 해소) · 사설 DNS·보안그룹·컨테이너 포트 매핑(FDH-263) · cowatch 쪽 ArchUnit(room-core 작업 2 — 이 문서의 룰 표현을 따른다)

## 2. 동작 명세 (Behavior Spec — EARS)

### 조회 (→FR-9, US-4-1, 계약 2-3)
- WHEN 내부 포트로 `GET /v1/internal/users/profiles?ids=`가 오면, THE SYSTEM SHALL 활성 사용자(탈퇴 표시 없음) 중 요청한 UUID의 `{userId, nickname, nicknameCode}`를 `items`로 200 응답한다. 없거나 탈퇴한 사용자는 빠지고, 모두 없으면 빈 배열이다.
- THE SYSTEM SHALL `nicknameCode`를 저장된 숫자의 6자리 0 채움 문자열로 낸다(예: `000123`, `#` 없음 — 표시용 `#`는 화면이 붙인다).
- THE SYSTEM SHALL 조회를 SQL 한 번으로 끝낸다(사용자마다 쿼리를 내지 않는다).

### 입력 검증 (→계약 2-3)
- IF `ids`가 없거나, 빈 토큰(빈 값·끝 쉼표·연속 쉼표)이 있거나, 정규 UUID 표기가 아닌 값이 있거나, 중복을 합친 개수가 100을 넘으면, THEN THE SYSTEM SHALL 요청 전체를 400 `invalid-request`로 거절한다. 거부 값은 응답·로그에 싣지 않는다.

### 인증 없음 (→SD-15, ARCH §5.3)
- THE SYSTEM SHALL 이 엔드포인트에 인증 인자를 두지 않는다. `Authorization` 헤더가 없거나 무효여도 결과는 같다. 방어는 내부 포트 분리와 네트워크(사설 DNS·보안그룹 cowatch → 8081)가 맡는다.

### 내부 포트 (→SD-15, ARCH §5.3)
- THE SYSTEM SHALL 두 번째 커넥터로 내부 포트(기본 8081)를 연다.
- IF Spring이 고른 핸들러가 `..controller.internal..` 패키지의 컨트롤러이고 요청이 들어온 소켓 포트가 내부 포트가 아니면, THEN THE SYSTEM SHALL 핸들러를 실행하지 않고 없는 경로와 같은 404로 응답한다.
- IF 내부 포트로 들어온 요청의 핸들러가 내부 컨트롤러가 아니면, THEN THE SYSTEM SHALL 같은 404로 응답한다.
- THE SYSTEM SHALL 이 판정에 경로 문자열·`Host` 헤더·`X-Forwarded-*`를 쓰지 않는다.

### 관측 (→C-4, `backend/observability.md`)
- WHEN 조회가 200으로 끝나면, THE SYSTEM SHALL 앱 로그 INFO 한 줄에 요청 개수(중복을 합친 뒤)와 찾은 개수만 남기고 UUID·닉네임은 싣지 않는다. 400이면 이 줄을 남기지 않는다. 여기서 「로그」는 앱 로그다 — Datadog 에이전트가 서버 스팬에 쿼리 문자열(`ids`의 UUID 목록)을 태그로 남기는 것은 서비스 간 추적용으로 수용한다(UUID는 내부 식별자이고 닉네임은 담기지 않는다).

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 요청·응답 (계약 2-3 보강)

| 항목 | 규칙 |
|---|---|
| `ids` | 쉼표로 구분한 UUID 1~100개. 컨트롤러가 문자열 하나로 받아 직접 나눈다 — `split(",", -1)` → 각 토큰 `strip()` → 빈 토큰이면 400 → 정규 표기 `^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$`가 아니면 400(`UUID.fromString`은 `1-1-1-1-1` 같은 비정규 표기도 받아들여 먼저 걸러야 한다) → 대소문자 무관 파싱 → 순서를 유지한 채 중복 제거(`LinkedHashSet`) → 101개 이상이면 400 |
| 누락 | `@RequestParam(required = false)`로 받아 null이면 400 — Spring 기본 누락 처리와 경로가 갈리지 않게 한다 |
| 오류 | `InvalidRequestException`(400 `invalid-request`, core 선례 — 쿼리 파라미터 파싱은 컨트롤러가 직접 던진다). `detail`은 한국어 고정 문구, 거부 값 없음 |
| 응답 | `{items:[{userId, nickname, nicknameCode}]}`. 항목 순서는 보장하지 않는다(호출자는 `userId`로 맵을 만든다). 캐시 헤더 없음 |

UUID 100개와 쉼표는 약 3.7KB로 기본 요청 줄 한도(8KB) 안이다. 더 긴 요청은 Tomcat이 스스로 400을 낸다(ProblemDetail이 아님 — 수용).

### 3.2 배치 (`backend-module.md` 3레이어)

| 위치 | 내용 |
|---|---|
| `users.controller.internal.UserProfileInternalController` | `@RestController`, `GET /v1/internal/users/profiles`, §3.1 파싱. 인증 인자 없음 |
| `users.dto.api.internal.response.UserProfilesInternalResponse` | `record(List<Item> items)`, 중첩 `record Item(UUID userId, String nickname, String nicknameCode)`. 정적 팩터리가 저장 숫자를 `NicknameCodes.format`으로 문자열로 만든다(`UserProfileResponse.from` 선례 — `dto.api`는 `dto.interdomain`을 참조하지 않는다) |
| `users.dto.interdomain.query.DisplayNamesQuery` · `result.DisplayNameResult` | `DisplayNamesQuery(Set<UUID> uids)`, `DisplayNameResult(UUID uid, String nickname, Long nicknameCode)`. 기존 `UserProfileQuery`·`UserProfileResult`(표시 3종 + email 전용, 필드 고정 테스트 있음)는 재사용하지 않는다 |
| `users.service.UserProfileService` | `findDisplayNames(DisplayNamesQuery)` — `@Transactional(transactionManager = "transactionManager", readOnly = true)` |
| `users.repository.UserProfileRepository` | JPQL `select p from UserProfile p join fetch p.user u where u.uid in :uids and u.deletedAt is null`, 메서드 `findActiveByUids`(밑줄 없음 — checkstyle 선례) |

레이트리밋 규칙은 걸지 않는다(내부 호출).

### 3.3 ArchUnit 룰 7·8 정정 (ARCH 코드 실측 3, `backend-module.md` 룰 7·8)

| 룰 | internal 쪽 | external 쪽 |
|---|---|---|
| 7 | `..controller.internal..`의 최상위 클래스 중 `@Controller`로 메타 애너테이션된 것(`@Controller`·`@RestController` — `@RestControllerAdvice`는 아님)은 이름이 `InternalController`로 끝나야 한다 | `..controller.internal..` 밖(`controller.external`·`controller` 바로 아래·`controller.internals` 같은 이웃 이름 포함)에 이름이 `InternalController`로 끝나는 클래스가 없어야 한다 — 내부 API를 구획 밖에 잘못 두면 가드가 내부로 보지 못해 공개 포트로 열리므로, 이름과 위치가 어긋나면 빌드에서 막는다 |
| 8 | `..dto.api.internal..`의 최상위 타입은 `InternalRequest` 또는 `InternalResponse`로 끝나야 한다 | `..dto.api.external..`에 그 두 접미로 끝나는 타입이 없어야 한다 |

- external 쪽은 부정형만 검사한다 — external에는 컨트롤러·요청·응답이 아닌 보조 클래스(`HoneypotResponseAdvice`·`InquirySubmissionReader`·`SubmissionText` 등)가 이미 있어 긍정형(「…Controller로 끝나야」)이면 기존 코드가 깨진다.
- 이 PR 뒤에는 구조 룰이 보는 구획에 빈 곳이 없다(`interdomain.command`에도 이미 실물이 있다). 룰 7·8의 네 룰(internal 긍정형·구획 밖 부정형 `noClasses`)과 접미 헬퍼의 `allowEmptyShould(true)`를 모두 걷고, 클래스 javadoc과 헬퍼 주석의 「1차에 실물이 없는 구획」 목록을 지운다. 남는 완화는 룰 2의 `noMethods` 한 곳뿐이다.
- 반증: 위반 표본을 `com.yris.core` 스캔 밖의 테스트 패키지(예: `com.yris.archfixture.….controller.internal`)에 두고 따로 import해 각 룰의 `check`가 실패하는지 단언한다 — 실패 메시지에 표본 클래스 이름이 들어 있는지까지 본다(대상이 비어서 난 실패와 가르기 위해). 표본은 internal의 접두형 `InternalFooController`(`@RestController`를 단다 — 없으면 룰 7 대상에서 빠진다), internal의 `InternalFooResponse`·`FooResponse`, external의 `BarInternalController`·`BarInternalResponse`다. 본 룰 테스트(`MainClasses` 대상)와 반증 테스트는 같은 룰 팩터리(패키지 가시 정적 메서드)를 불러 같은 룰 객체를 검사한다.
- cowatch-api의 룰 7·8(room-core 작업 2)도 이 표현을 쓰되, internal 구획이 아직 빈 cowatch는 그 구획의 `allowEmptyShould(true)`를 유지한다.

### 3.4 노출 가드 (C-4 최소 노출)

`PersonalDataExposureTest`에 `UserProfilesInternalResponse.Item`과 `DisplayNameResult`의 필드가 정확히 3개(`userId`/`uid`·`nickname`·`nicknameCode`)라는 단언을 더한다 — 다음 확장 때 프로필 항목(생년월일·성별·국가·언어)이나 이메일이 서비스 간 경로로 새지 않게 한다.

### 3.5 관측

- 컨트롤러가 200일 때만 INFO `users.profiles.internal requested={} found={}`를 남긴다(`requested` = 중복을 합친 개수). 추적은 컨테이너의 Datadog 자바 에이전트가 `traceparent`를 받아 이어 준다(코드 변경 없음). 에이전트 기본 설정이 스팬에 쿼리 문자열을 태그로 남겨 `ids`가 APM에 저장되는 것은 수용한다(§2) — 쿼리 문자열 태그를 끄지 않는다. 따로 지표는 두지 않는다(APM span으로 갈음).

### 3.6 내부 포트 (SD-15)

| 위치 | 내용 |
|---|---|
| `common.internalapi.InternalApiConfig` | 내부 포트는 `WebMvcConfig`처럼 `@Value("${yris.internal-api.port:8081}")`로 받는다 — `@WebMvcTest` 슬라이스는 `@ConfigurationPropertiesScan`을 돌지 않아 속성 빈을 요구하면 기존 컨트롤러 슬라이스 테스트가 부팅에 실패한다. `WebServerFactoryCustomizer<TomcatServletWebServerFactory>`(Boot 4 패키지 `org.springframework.boot.web.server`·`org.springframework.boot.tomcat.servlet`)가 `addAdditionalConnectors`로 커넥터 하나를 더한다(Spring Boot 공식 how-to, 웹서버 없는 슬라이스에서는 무해). 가드는 `@Bean MappedInterceptor`(경로 `/**`)로 등록한다 — `WebMvcConfigurer.addInterceptors`는 액추에이터 매핑(`WebMvcEndpointHandlerMapping`)에 붙지 않아 8081의 `/actuator/health`가 가드를 비켜 간다. `common.ratelimit`과는 구획 배치만 같다 |
| `common.internalapi.InternalPortGuard` | `HandlerInterceptor.preHandle`. `DispatcherType.REQUEST`만 본다. 핸들러가 `HandlerMethod`면 `getBeanType()`의 패키지에 `.controller.internal`이 들어 있는지로 내부 여부를 가린다 — 애너테이션 표시가 아니라 패키지라, 위치는 ArchUnit 룰 7이 이름과 함께 맞춘다. 내부 ∧ `request.getLocalPort()` ≠ 설정한 내부 포트, 또는 내부 포트 ∧ 내부가 아님(`HandlerMethod`가 아닌 핸들러 포함)이면 `NoResourceFoundException(HttpMethod, requestPath, resourcePath)`를 던진다 — `requestPath` = `getRequestURI()`, `resourcePath` = 정적 리소스 처리기와 같은 계산을 같은 API로 한다 — 원문 경로(디코딩 없음)에 `PathPattern("/**").extractPathWithinPattern`을 적용해 중복 `/`를 축약하고 앞뒤 `/`를 걷은 값에, `UrlPathHelper`의 `removeSemicolonContent`로 조각별 `;` 파라미터를 제거한다(예: `/v1//nope;a=b/` → `v1/nope`) |

- 404는 `GlobalExceptionHandler`가 기존 없는 경로 404와 같은 ProblemDetail로 만든다. 위 두 경로 인자가 정적 리소스 처리기와 같은 모양이어야, 가드가 없을 때 같은 요청이 받을 404와 본문이 바이트 단위로 같다. core는 오류 응답을 디스패처 안의 예외로 한곳에 모은다(인증 실패를 `ArgumentResolver`가 던지는 선례).
- 포트는 `ServletRequestWrapper`를 끝까지 벗긴 컨테이너 요청의 `getLocalPort()`(소켓 값)로만 읽는다 — `getServerPort()`는 `Host` 헤더를 따라 `Host: …:8081` 한 줄로 뚫리고(실측), 감싼 요청의 `getLocalPort()`도 믿지 않는다: `server.forward-headers-strategy=framework`로 `ForwardedHeaderFilter`가 켜지면 감싼 요청의 `getLocalPort()`는 클라이언트가 보낸 `Forwarded: by=<host>:8081`의 포트를 돌려준다(실측). 지금은 그 설정이 없지만 환경 변수 한 줄로 켜지는 값이라 막아 둔다. 경로 문자열로도 판정하지 않는다 — 원문 URI 접두어 검사(`RateLimitFilter`식)는 `/v1/%69nternal/…`·`/v1;x/internal/…`로 뚫린다(실측). 핸들러 기준이면 Spring이 어떤 표기로 매칭했든 막힌다.
- 공개 포트로 GET 이외 메서드를 보내면 핸들러 매핑 단계에서 405가, 프리플라이트가 아닌 `OPTIONS`면 200과 `Allow` 헤더가 먼저 난다 — 둘 다 경로가 있다는 사실만 드러나고 내부 핸들러는 돌지 않아 수용한다.
- 필터 체인(CORS·인증·레이트리밋)과 `DispatcherServlet`은 8081에도 같이 돈다 — 인증 필터는 401을 내지 않는다. 가드는 핸들러 선택 뒤에 돌므로, 8081에서 공개 경로가 404 대신 받는 응답이 둘 있다: 메서드가 맞지 않으면 405, 레이트리밋 규칙이 걸린 POST 둘이 한도를 넘으면 429 또는 조용한 빈 200. 어느 쪽도 핸들러는 돌지 않고 8081은 cowatch 보안그룹만 닿으므로 받아들인다. `/v1/**` 전체에 IP 기준 규칙을 새로 두면 내부 경로를 빼야 한다(직접 호출이라 키가 cowatch 사설 IP 하나로 모인다). 액추에이터 `health`는 8080(ALB 헬스체크)만 쓴다 — 가드가 `MappedInterceptor`라 8081에서는 404다.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 활성 사용자 조회 | 활성 사용자 2명 | 200, `items` 2개, 항목 필드 정확히 `userId`·`nickname`·`nicknameCode`, `nicknameCode`는 `^\d{6}$`, `Cache-Control` 헤더 없음 | FR-9 |
| 2 | 0 채움 | 저장 코드 123인 사용자 | `nicknameCode` 「000123」 | FR-9 |
| 3 | 탈퇴 제외 | 저장소 슬라이스에서 활성·탈퇴 표시(`deleted_at`)·없는 UUID를 섞어 `findActiveByUids` | 탈퇴·없는 사용자는 결과에서 빠짐 | FR-9, ARCH §3·§5.3 |
| 4 | 없는 ID | 없는 UUID 1개 + 활성 1명 / 모두 없는 UUID | 활성 1명만 / 200 `items: []` | FR-9 |
| 5 | 표기 | 같은 UUID의 대문자 표기 / 앞뒤 공백이 낀 토큰(`%20<uuid>`) | 둘 다 같은 사용자로 해소 | FR-9 |
| 6 | 중복 | 같은 UUID 두 번 | 서비스에 넘긴 `DisplayNamesQuery.uids` 크기 1 | FR-9 |
| 7 | 개수 경계 | 서로 다른 100개 / 101개 / 중복 포함 101토큰이 합치면 100개 | 200 / 400 `invalid-request` / 200 | 계약 2-3 |
| 8 | 형식 위반 | `ids` 누락 / `ids=` / `a,b,`(끝 쉼표) / `a,,b` / UUID 아닌 값 / `1-1-1-1-1` | 모두 400 `invalid-request`, ProblemDetail `type` 슬러그, `detail`에 거부 값 없음 | 계약 2-3 |
| 9 | 인증 없음 | `Authorization` 헤더 없음(`@WebMvcTest`) / 무효 토큰 동봉(통합 — 인증 필터가 떠 있어야 의미가 있다) | 둘 다 200(401 아님) | SD-15 |
| 10 | SQL 한 번 | 100명 조회 | 테스트 클래스에 `@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")`, 통계는 `EntityManagerFactory.unwrap(SessionFactory.class).getStatistics()`. 100명 저장 → `flush()`·`clear()`(1차 캐시를 비워야 N+1 회귀가 드러난다 — core 저장소 테스트 선례) → `Statistics.clear()` → `findActiveByUids` + 각 항목의 `getUser().getUid()`·`getNickname()`·`getNicknameCode()` 접근 → `getPrepareStatementCount()` = 1(새 의존성 없음) | FR-9, ARCH §3 |
| 11 | 통합 | 실제 가입 → 조회 → 탈퇴 → 다시 조회 | 200 1명 → 빠짐 | FR-9 |
| 12 | 로그 | 케이스 1 / 케이스 8 (앱 로그 캡처) | `users.profiles.internal` 한 줄, `requested`·`found` 값 일치 / 그 줄 없음 — 둘 다 캡처 출력에 요청 UUID·닉네임·거부 토큰 문자열 없음(APM 스팬 태그는 §3.5대로 범위 밖) | C-4 |
| 13 | 룰 7 | `UserProfileInternalController` / internal의 `InternalFooController`(`@RestController`) 표본 / external의 `BarInternalController` 표본 / 구획 밖 `controller.internals`의 `BazInternalController` 표본 / 기존 external 보조 클래스 | 통과 / 실패(메시지에 표본 이름) / 실패(메시지에 표본 이름) / 실패(메시지에 표본 이름) / 통과 | ARCH 코드 실측 3 |
| 14 | 룰 8 | `UserProfilesInternalResponse` / internal의 `InternalFooResponse`·`FooResponse` 표본 / external의 `BarInternalResponse` 표본 / `SubmissionText` | 통과 / 실패(메시지에 표본 이름) / 실패(메시지에 표본 이름) / 통과 | ARCH 코드 실측 3 |
| 15 | 노출 가드 | `Item`·`DisplayNameResult` 필드 | 정확히 3개, 프로필 항목·이메일 없음 | C-4 |
| 16 | 기존 테스트 회귀 | core 전체 테스트·ArchUnit | 통과(룰 정정이 기존 external 코드를 깨지 않음) | ARCH §3 |
| 17 | 공개 포트 차단 | 공개 포트로 `GET /v1/internal/users/profiles?ids=<활성>`와 변형 `/v1/internal;x=1/…`·`/v1/%69nternal/…`·`/v1;x/internal/…`·`/v1/internal/users/profiles;x`, 위조 `Host: …:<내부 포트>`·`X-Forwarded-Proto`+`X-Forwarded-Port: <내부 포트>`·`Forwarded: by=127.0.0.1:<내부 포트>`(`server.forward-headers-strategy=framework`를 켠 컨텍스트에서), `HEAD` | 전부 404, 본문은 가드가 없을 때 같은 요청이 받을 404와 같음 — `application/problem+json` `{"detail":"No static resource <resourcePath>.","instance":"<원문 URI>","status":404,"title":"Not Found"}`, `HEAD`는 본문 없는 404, 서비스 호출 0회 | SD-15 |
| 18 | 공개 포트 다른 메서드 | 공개 포트로 `POST /v1/internal/users/profiles` / 프리플라이트가 아닌 `OPTIONS` | 405 / 200·`Allow` 헤더, 둘 다 서비스 호출 0회 | SD-15 |
| 19 | 내부 포트 | 내부 포트로 `GET /v1/internal/users/profiles?ids=<활성>` / `GET /v1/anime`·`/actuator/health` / `GET /v1//nope;a=b/`(끝 `/`) | 200 / 둘 다 404 / 404, 본문 `detail`이 `No static resource v1/nope.` | SD-15 |

테스트 층: 1·2·4~8·9(헤더 없음)·12는 `@WebMvcTest`(서비스는 목 — 가드가 슬라이스에 뜨든 안 뜨든 통과하도록 요청의 로컬 포트를 기본 내부 포트 8081로 맞춘다, `MockHttpServletRequest.setLocalPort(8081)`), 3·10은 `@PostgresDataJpaTest`, 9(무효 토큰)·11은 통합(`src/integrationTest`)의 기본 MOCK 환경(`@PostgresSpringBootTest` + `@AutoConfigureMockMvc`, 선례 `ErrorShapeIntegrationTest`)이다 — 여기서는 전체 컨텍스트라 가드가 뜨고 MockMvc 요청의 로컬 포트 기본값은 80이므로, 요청 후처리기로 로컬 포트를 기본 내부 포트 8081로 맞춘다(`request.setLocalPort(8081)`). 가드를 약하게 고쳐 통과시키지 않는다. 17~19는 통합이되 `@PostgresSpringBootTest`의 기본 MOCK 환경이 아니라 `webEnvironment = RANDOM_PORT`로 두 커넥터를 실제로 띄운다(Testcontainers 구성은 그대로). 내부 포트는 `TestSocketUtils.findAvailableTcpPort()`를 `@DynamicPropertySource`로 넣어 가드와 테스트가 같은 값을 쓰고, 17·18은 원문 요청 줄을 소켓으로 보내 클라이언트 정규화를 피한다, 13·14는 ArchUnit, 15는 plain JUnit, 16은 전체 스위트다.

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 마이그레이션 없음. `users.uid`(UNIQUE)와 `user_profiles.user_id`(UNIQUE, 1:1)로 조회한다. 닉네임·코드는 NOT NULL이라 항목 값이 null일 수 없다.
- 트랜잭션: 읽기 전용 한 번. 상태 변화 없음.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- room-core(FDH-222): 해소기가 캐시에 없는 ID를 100개씩 나눠 부르고, 호출 한 번은 재시도를 합쳐 300ms(연결 100ms·읽기 200ms, 연결이 즉시 거부될 때만 1회 재시도)를 넘지 않는다. 실패(연결 실패가 재시도까지 이어짐·시간 초과·200 아닌 응답)하면 그 조각을 이전 값이나 null로 두고, 같은 인스턴스에서 연속 3번 실패하면 30초 차단한다 — 한 번이라도 성공하면 셈을 0으로 되돌리고, 한두 번의 실패로는 차단하지 않는다(room-core §2·§3.6). core 재기동 직후 첫 조회가 느려 읽기 제한을 넘기는 일이 흔해서다. 이 API 배포 전에는 닉네임이 null이다.
- FDH-263: Cloud Map 등록·core 컨테이너 포트 8081 매핑·보안그룹 cowatch → core 8081을 둔다. 이 PR과 순서 의존은 없다(§1). 운영 첫 배포 뒤 공개 주소로 `/v1/internal/…`이 404인지는 263이 curl로 확인한다.
- 소비자: 로비(FDH-227)·방 스냅샷(room-core)·FDH-253 참여자 목록·C 채팅 발신자 — 모두 cowatch 해소기를 거친다. 코드를 보이는 화면(C 채팅 발신자 등)은 `#` + 코드로 표시한다. 웹의 로비 카드·메인 블록·방 모달은 닉네임만 보인다.
- 전역 문서: `backend/backend-module.md` 룰 7·8의 external 조항(긍정절 「`Controller` 접미 ∧ …」)을 이 문서의 부정형 검사로 개정하고, 같은 문서와 `dto.md`의 「1차엔 서비스 간 호출이 없다」 취지 서술을 갱신하고, `controller.internal` 정의에 「내부 포트(8081)로만 받는다 — 포트 가드는 패키지로 판정」을 더해야 한다 — 전역 문맥 문서라 `/update-context` 대상이다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. ArchUnit 룰 7·8 정정·`allowEmptyShould` 정리(§3.3)와 위반 표본 반증 테스트  (→ARCH 코드 실측 3)
- [ ] 2. `UserProfileRepository.findActiveByUids`, `DisplayNamesQuery`·`DisplayNameResult`, `UserProfileService.findDisplayNames`  (→FR-9)
- [ ] 3. `UserProfileInternalController`·`UserProfilesInternalResponse`, §3.1 파싱·검증, 관측 로그  (→FR-9)
- [ ] 4. `PersonalDataExposureTest` 확장  (→C-4)
- [ ] 5. `common.internalapi` — 속성·커넥터·`InternalPortGuard`(§3.6)  (→SD-15)
- [ ] ✅ 체크포인트: 케이스 1~19 전부 — 한 PR 안이라 작업 1~5를 마친 최종 상태에서 한 번에 확인한다(작업 1 직후에는 internal 구획이 비어 룰이 설 수 없다)
- [x] 6. (yris-docs) 계약 — 2-3에 `ids` 규칙(쉼표 구분 1~100개, 중복은 합친 뒤 셈, 벗어나면 400 `invalid-request`)·탈퇴 사용자도 빠짐·항목 순서 비보장·모두 없으면 빈 배열  (→FR-9)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 공개 ALB는 `/v1/internal;x=1/…` 같은 변형을 `/v1/*`로 core 8080까지 넘긴다 — 막는 것은 포트 가드 하나다. 가드를 경로 문자열·`getServerPort()` 기반으로 바꾸거나 지우는 회귀는 케이스 17이 잡는다.
- 내부 여부는 패키지로만 가린다 — 내부 API를 `controller.internal` 밖에 두면 가드가 보지 못하고 공개된다. 새 서비스 간 API는 반드시 이 구획에 둔다. 룰 7은 구획 안의 이름을 맞추고, 구획 밖의 `…InternalController`를 막는다. 판정은 패키지 이름에 `.controller.internal`이 들어 있는지(부분 문자열)로 한다 — `controller.internalapi` 같은 이웃 이름도 내부로 보아 공개 포트에서 막는 쪽이 안전하다(잘못 막힌 공개 API는 테스트에서 바로 드러나지만, 잘못 열린 내부 API는 드러나지 않는다).
- 탈퇴 유예(30일) 중인 사용자 → 탈퇴 표시가 있으면 빠진다. 계정 파기 뒤에는 행이 없어 역시 빠진다(SD-9).
- DB 장애 → 공통 처리기의 5xx. cowatch는 그 조각의 닉네임을 이전 값이나 null로 둔다(5xx나 읽기 200ms 초과가 같은 인스턴스에서 연속 3번이면 30초 차단).
