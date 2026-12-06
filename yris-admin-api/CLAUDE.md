# yris-admin-api

Yris 어드민 서버. 생성 요청·검수·게시·같이보기 작품 수집을 담당하고, **논리 DB 5개에 직접 접근하는 유일한 서비스**다(D-37 2항).

> 컨벤션·아키텍처 규범의 정본은 이 파일이 아니라 `yris-docs/context/backend/`다. 여기엔 **실행·빌드·스택 사실**만 적는다.

## 스택

| 항목 | 값 |
|---|---|
| 언어 | Java 25 (toolchain) |
| 프레임워크 | Spring Boot 4.1.2 |
| 빌드 | Gradle (단일 모듈, wrapper) |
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
./gradlew integrationTest               # @SpringBootTest (Testcontainers PostgreSQL·Redis)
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

**새 소스셋을 추가해도 CI 스텝은 고치지 않는다.** CI는 `checkstyleAll`(= `tasks.withType(Checkstyle)`) 하나만 부르고 Spotless는 `src/**/*.java`를 통째로 본다. 단, **테스트 스위트를 새로 만들면 `check`에 직접 배선해야 한다** — `jvm-test-suite`는 `test` 스위트만 자동 연결한다.

## 이 레포 고유 사실 (다른 백엔드 레포와 다른 점)

- **논리 DB 5개**: `yris_admin`(자기 것 — Flyway 소유) · `yris_core`(읽기·쓰기, 스키마 소유는 yris-core-api) · `yris_guide_gen`(`contract` 스키마의 뷰·함수만, 스키마 소유는 yris-guide-generator) · `yris_cowatch`(같이보기 작품·회차 표 쓰기 · Slack 알림 스위치 행 바꾸기 · 편성표 `schedule_slot` 읽기·운영 편성 넣기·`cancelled_at` 채우기, 스키마 소유는 yris-cowatch-api — FDH-230·FDH-300·편성 실행·편성표 계약 v2) · `yris_chatbot`(챗봇 기록 읽기 전용 — 엔티티 없이 `chatbotJdbcClient`, 스키마 소유는 yris-chatbot-api — FDH-356). **Flyway는 `yris_admin`에만 건다.**
- **DataSource 5벌을 `common/config/DataSourceConfig`에서 직접 만든다** — DataSource 빈을 하나라도 등록하면 `DataSourceAutoConfiguration`이 통째로 물러나기 때문이다(`@ConditionalOnMissingBean({DataSource, XADataSource})`). admin에 붙은 `@Primary`는 장식이 아니라 Flyway·JPA 오토컨피그가 집을 대상이다. 크로스 DB 네 벌은 lazy 풀(`initializationFailTimeout=-1`)이고 그 EMF는 기동 때 JDBC 메타데이터를 읽지 않아(`CrossDatabaseHibernateSettings`) 그 DB가 없어도 앱은 뜬다. 풀 크기는 다섯 벌 모두 `…hikari.*`로 바인딩한다(태스크 하나 상한 16 — `application.yaml`). 챗봇 풀은 최대 2 · 읽기 전용(`readOnlyMode=always` — pgjdbc 기본값이면 자동 커밋 연결에 읽기 전용이 안 걸린다) · 연결마다 `statement_timeout` 3초다.
- **`@Transactional`에 트랜잭션 매니저 이름을 반드시 쓴다** — `@Transactional("coreTransactionManager")`. 생략하면 primary(`yris_admin`)에 붙어 크로스 DB 쓰기가 조용히 엉뚱한 트랜잭션에 묶인다. `TransactionManagerNamingTest`(ArchUnit)가 생략을 막는다.
- **`yris_guide_gen`의 raw 테이블에 `@Entity`를 만들지 않는다** — GRANT가 `contract` 뷰·함수에만 있어 raw 테이블 매핑은 권한 오류로 끝난다. `contract` **뷰**에 붙이는 읽기 전용 엔티티(`@Immutable` 필수)는 허용하고, 함수 호출은 `JdbcClient`로 한다(정본 — `yris-docs/context/backend/cross-database.md` §5-2).
- **크로스 DB 원자성은 미지원이고, 두 DB에 걸친 쓰기는 순서 규약으로 감당한다** — 다중 DataSource는 2PC가 아니라 DB별로 각각 커밋한다. 규약 5개(정본 — `yris-docs/context/backend/cross-database.md` §4-4): ① 한 `@Transactional`에 두 DB 쓰기를 넣지 않는다 ② 가리켜질 쪽을 먼저 커밋한다(잔해는 고아 행, 댕글링 참조 금지) ③ 되돌릴 수 없는 효과(`contract` 함수 호출)는 마지막 — 멱등이 아니면 먼저 하고 결과를 기록 ④ 뒤 단계는 멱등(UPSERT) ⑤ 잔해를 세는 조회를 남긴다. XA·아웃박스·보상 트랜잭션은 두지 않는다.
- **예약 작업 둘**: 접속 기록 파기(매일)와 같이보기 편성 실행(5초마다 — `CowatchScheduleDispatchJob`, 편성 시작 1시간 전에 봇을 띄운다 — `YRIS_COWATCH_SCHEDULE_OPEN_LEAD` 기본 `PT1H`). 편성 실행은 멱등이 아니라서 편성마다 차지 행(`yris_admin.cowatch_schedule_dispatch`)을 조건부 INSERT·UPDATE로 잡아 태스크가 여럿이어도 봇을 한 번만 만든다. 테스트는 두 cron을 `-`로 끄고 메서드를 직접 부른다(`bootTestRun`에서 편성 실행을 켜려면 `YRIS_COWATCH_SCHEDULE_DISPATCH_CRON`).
- **로그인 세션은 Spring Session으로 공유 Redis 노드에 산다**(키 `admin:session:*` — SD-5). 재배포·Spot 교체에도 로그인이 유지되고 태스크 수에 제약이 없다. **Redis에 닿지 못하면 그 태스크 메모리로 폴백**한다(`FallbackSessionRepository`) — 기존 세션은 끊기지만 재로그인은 된다. 그래서 ① Redis 타임아웃을 500ms로 묶고(Lettuce 기본 60초면 폴백이 사실상 안 돈다) ② 헬스에서 Redis 지표를 끈다(묶이면 장애에 태스크가 교체돼 메모리 세션까지 사라진다). 컨테이너 세션 설정(`server.servlet.session.timeout`·`persistent`)은 쓰이지 않고 쿠키 속성(`…session.cookie.*`)만 Spring Session 쿠키 직렬화기로 간다. **MockMvc 통합 테스트가 심는 `MockHttpSession`은 `MockSessionBridgeFilter`(testFixtures)가 실제 저장소로 옮긴다** — 이 필터가 없으면 그 테스트들이 전부 401이다.
- **미인증으로 열리는 경로는 정확히 셋** — `POST /auth/login` · `POST /auth/logout` · `GET /actuator/health`. 나머지는 세션 인증 인터셉터가 401로 막고, 그 사실을 `UnauthenticatedSurfaceIT`가 매핑된 전 엔드포인트를 순회해 검사한다. 목록(`WebMvcConfig.UNAUTHENTICATED_PATHS`)을 늘리면 그 테스트가 깨진다.
  - **헬스는 actuator 하나만 연다** — `management.endpoints.web.exposure.include=health`, discovery·probes·상세·컴포넌트 전부 off. 인증 인터셉터는 actuator가 자기 매핑에 붙인 경로에는 돌지 않으므로, **노출 목록이 그 표면을 정하는 실질적인 장치**다.
  - ALB 타깃 그룹은 이 경로를 **200**으로 기대한다. `health_check_matcher = "401"` 오버라이드 제거는 인프라 쪽(FDH-154) 몫이라, 두 변경이 짝으로 들어가야 태스크가 healthy가 된다.
- **주 트랜잭션 매니저(`transactionManager`)도 직접 등록한다** — 크로스 DB 매니저를 하나라도 만들면 JPA 오토컨피그의 트랜잭션 매니저가 물러난다(DataSource와 같은 함정). 빠지면 기동은 성공하고 **첫 `@Transactional` 호출에서** "그런 이름의 빈이 없다"로 터진다.
- **주소**: `admin-api.example.com` + `/v1/*`(호스트 기반 ALB 라우팅). 어드민 웹(`admin.example.com`)과는 오리진이 달라 CORS·쿠키 설정이 필요하다.
- **테스트가 남의 레포 마이그레이션을 쓴다**(계약 테스트): `yris_core` 스키마는 `../yris-core-api/src/main/resources/db/migration`, `yris_guide_gen` 스키마는 `../yris-guide-generator/migrations`, `yris_cowatch` 표는 `../yris-cowatch-api/src/main/resources/db/migration`, `yris_chatbot` 표는 `../yris-chatbot-api/migrations/schema.sql`(alembic head의 스키마 스냅샷 한 파일)에서 읽는다. **형제 폴더가 유일한 수단이고**(환경변수 오버라이드 없음), 없으면 시끄럽게 실패한다. CI는 이 레포를 `yris-admin-api/` 아래로, 네 형제 레포를 각각 같은 이름 폴더로(`develop` — `yris-cowatch-api`만 PR과 같은 이름의 브랜치가 있으면 그 브랜치) 체크아웃해 같은 배치를 만든다 — **전부 private이라 레포 시크릿 `WORKSPACE_REPO_TOKEN`(yris-core-api·yris-guide-generator·yris-cowatch-api·yris-chatbot-api 읽기 권한 PAT/App 토큰)이 있어야 CI가 초록이 된다.**
- **테스트 컨테이너 이미지는 `pgvector/pgvector:pg17`이다** — 파이프라인 마이그레이션 0011이 `CREATE EXTENSION vector`를 요구한다(임베딩이 별도 벡터 DB가 아니라 `yris_guide_gen` 안에 있다). 순정 `postgres` 이미지로는 그 파일에서 적재가 멈춘다.

## 정본 링크 (yris-docs/context/)

- [backend/backend-module.md](../yris-docs/context/backend/backend-module.md) — 패키지 트리·레이어 역할·ArchUnit 구조 룰 8종
- [backend/conventions.md](../yris-docs/context/backend/conventions.md) · [backend/api.md](../yris-docs/context/backend/api.md) · [backend/dto.md](../yris-docs/context/backend/dto.md)
- [backend/testing.md](../yris-docs/context/backend/testing.md) · [backend/ci.md](../yris-docs/context/backend/ci.md) · [backend/observability.md](../yris-docs/context/backend/observability.md)
- [data-model.md](../yris-docs/context/data-model.md) — 논리 DB 지도
- [decisions.md](../yris-docs/context/decisions.md) — 전역 의사결정(D-18 어드민 인증 분리 · D-37 크로스 DB · D-44 번역 행 트랜잭션 제약)
