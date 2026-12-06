# yris-admin-api

Yris 어드민 서버 — 생성 요청·검수·게시. 논리 DB 3개(`yris_admin`·`yris_core`·`yris_guide_gen`)에 직접 접근하는 유일한 서비스다.

## 스택

- Spring Boot 4.1 / Java 25 / Gradle (Wrapper 포함 — JDK 25만 있으면 됨)
- Spring MVC + Spring Data JPA + Flyway / PostgreSQL
- 베이스 패키지: `com.yris.admin`

## 시작하기

전제는 둘이다.

1. **Docker 데몬이 떠 있을 것** — 테스트와 로컬 실행이 Testcontainers로 PostgreSQL을 띄운다. 임베디드 DB 폴백은 일부러 두지 않았다(있으면 "내 로컬만 초록"이 되살아난다).
2. **형제 폴더에 `yris-core-api`·`yris-guide-generator`가 있을 것** — 워크스페이스 루트 아래 셋이 나란히. 통합 테스트가 그 두 레포의 스키마 원본을 읽는다.

```
Yris/
├── yris-admin-api/   ← 여기
└── yris-core-api/    ← 통합 테스트가 읽는다 (develop 최신으로)
```

`.env`는 만들지 않아도 된다. 테스트도 로컬 실행도 Testcontainers가 띄운 DB의 접속 정보를 직접 주입한다. `.env.example`의 키는 로컬에 따로 띄운 PostgreSQL에 붙일 때만 쓴다.

```bash
./gradlew build       # 이거 하나면 전부 돈다 — 커밋 전 실행
./gradlew bootTestRun # 로컬 실행 (Ctrl+C로 종료)
```

## 명령

| 명령 | 무엇을 하나 |
|---|---|
| `./gradlew build` | 아래 전부 + 컴파일. **커밋 전 이거 하나** |
| `./gradlew test` | 단위 · 슬라이스 · ArchUnit 룰 |
| `./gradlew integrationTest` | `@SpringBootTest` 통합 테스트 |
| `./gradlew spotlessApply` | 포맷 자동 정리 |
| `./gradlew checkstyleAll` | 컨벤션 검사 — 전 소스셋 |
| `./gradlew bootTestRun` | 로컬 실행 (8080) |

소스셋은 넷이다. `src/main` · `src/test`(단위·슬라이스·ArchUnit) · `src/integrationTest`(`@SpringBootTest`) · `src/testFixtures`(두 테스트 소스셋이 공유하는 컨테이너 설정). 통합 테스트를 **물리적으로 다른 소스셋**에 둔 이유는 태그 누락으로 섞이는 일을 불가능하게 만들기 위해서다.

> 새 테스트 스위트를 추가하면 `check`에 직접 배선해야 한다 — `jvm-test-suite`는 `test` 스위트만 자동 연결한다.

## 로컬에서 실제로 일어나는 일

테스트나 `bootTestRun`을 돌리면 컨테이너 **하나**가 뜨고, 그 안에 논리 DB **셋**이 만들어진다.

```
PostgreSQL 컨테이너 (1개, JVM당 싱글턴)
├── yris_admin      ← 우리 것.  Flyway가 마이그레이션한다
├── yris_core       ← 남의 것.  ../yris-core-api 의 .sql 원본을 그대로 실행
└── yris_guide_gen  ← 남의 것.  ../yris-guide-generator 의 .sql 원본을 그대로 실행
```

앱은 이 셋에 각각 DataSource를 물린다. `yris_admin`이 primary고, 나머지 둘은 자기 트랜잭션 매니저를 따로 갖는다.

여기서 알아 둘 것은 셋이다.

**Flyway는 `yris_admin`에만 건다.** 다른 두 DB의 스키마 소유자는 각각 `yris-core-api`와 `yris-guide-generator`다. 어드민은 읽고 쓸 뿐 스키마를 관리하지 않으므로, 남의 DB에는 이력 테이블(`flyway_schema_history`)조차 만들지 않는다. 이 격리가 깨졌는지는 `CrossDatabaseWiringIT`가 매 실행 확인한다.

**남의 스키마는 사본이 아니라 원본을 쓴다.** `yris_core`는 `../yris-core-api/src/main/resources/db/migration`, `yris_guide_gen`은 `../yris-guide-generator/migrations`의 `.sql`을 파일명 순서대로 실행해 만든다. SQL을 복사해 두지 않으므로, 소유 레포가 스키마를 바꾸면 이 레포 테스트가 **그 변화 위에서** 돈다. 어긋남을 먼저 발견하는 것이 이 배선의 값이다. 대신 대가가 하나 있다 — 아래 "유일한 진짜 함정".

컨테이너 이미지는 `pgvector/pgvector:pg17`이다. 파이프라인 마이그레이션 `0011`이 `CREATE EXTENSION vector`를 요구해서 — 임베딩이 별도 벡터 DB가 아니라 `yris_guide_gen` 안에 있다 — 순정 `postgres` 이미지로는 적재가 거기서 멈춘다.

**크로스 DB 커넥션 풀은 lazy다.** `yris_core`를 안 쓰는 작업을 하는 사람이 DB 셋을 모두 갖출 필요가 없도록, 크로스 DB 풀은 부팅 시 연결에 실패해도 앱을 죽이지 않는다. 실패는 실제로 그 DB를 처음 쓰는 지점에서 난다.
그 lazy는 풀(`initializationFailTimeout=-1`)과 크로스 EMF의 Hibernate 설정(`CrossDatabaseHibernateSettings` — 기동 때 JDBC 메타데이터를 읽지 않는다)이 짝으로 지킨다. 설정이 빠지면 EMF가 기동 때 연결을 꺼내 풀이 서고, DB를 못 잡으면 방언을 못 정해 앱이 뜨지 않는다.

**풀 크기는 `application.yaml`이 정하고 환경변수로 덮는다.** 자기 DB 최대 5·유휴 최소 1, 크로스 셋(core·guide-gen·cowatch) 최대 3·유휴 최소 0, 챗봇 기록(`yris_chatbot` — 읽기 전용·질의 3초 제한) 최대 2라 태스크 하나의 상한은 16이다. 운영 RDS 한 대를 서비스 여럿이 나눠 쓰므로 늘릴 때는 그 연결 예산을 다시 센다. 키는 `SPRING_DATASOURCE_HIKARI_*`·`YRIS_DATASOURCE_{CORE|GUIDEGEN|COWATCH|CHATBOT}_HIKARI_*`(예: `…_MAXIMUMPOOLSIZE`)이고 대시는 뺀다. URL 변수(`YRIS_DATASOURCE_GUIDE_GEN_URL`)를 본떠 `GUIDE_GEN`과 `MAXIMUMPOOLSIZE`를 섞어 적으면 조용히 무시된다.

## 코드 쓸 때 지킬 것

**`@Transactional`에 트랜잭션 매니저 이름을 반드시 쓴다.**

```java
@Transactional("coreTransactionManager")   // yris_core 에 쓸 때
@Transactional("guideGenTransactionManager")
@Transactional                              // ← 금지. 빌드가 깨진다
```

이름을 생략하면 primary(`yris_admin`)에 붙어 크로스 DB 쓰기가 **엉뚱한 트랜잭션에 조용히 묶인다** — 예외도 안 나고 롤백 경계만 틀어진다. 사람이 리뷰에서 놓치기 쉬워서 ArchUnit 룰(`TransactionManagerNamingTest`)로 막는다.

**`yris_guide_gen`의 raw 테이블에는 `@Entity`를 만들지 않는다.** GRANT가 `contract` 스키마의 뷰·함수에만 있어 raw 테이블 매핑은 권한 오류로 끝난다. `contract` **뷰**에 붙이는 읽기 전용 엔티티(`@Immutable` 필수)는 허용하고, 함수 호출은 `guideGenJdbcClient`로 한다 — 전제와 규칙은 [cross-database.md](../yris-docs/context/backend/cross-database.md) §5-2.

**두 DB에 걸친 쓰기는 순서 규약을 지킨다.** 다중 DataSource는 2PC가 아니라 DB별로 각각 커밋한다 — 한쪽만 커밋된 상태가 될 수 있고 프레임워크가 되돌려 주지 않는다. 그래서 **잔해가 무해한 방향으로 남게** 짠다.

```java
// ❌ 한 경계에 두 DB 쓰기 — 원자적인 척만 한다
@Transactional("coreTransactionManager")
public void publishWrong(long animeId) {
  coreRepository.markPublished(animeId);
  adminRepository.recordPublication(animeId);   // 터져도 위는 이미 커밋됐다
}

// ✅ 경계를 쪼개고, 가리켜질 쪽을 먼저 쓰고, 뒤 단계를 멱등으로
public void publish(long animeId) {
  coreTx.executeWithoutResult(s -> coreRepository.markPublished(animeId));
  adminTx.executeWithoutResult(s -> adminRepository.upsertPublication(animeId));
}
```

되돌릴 수 없는 효과(`contract` 함수 호출)는 마지막에 두되, 멱등이 아니면 먼저 호출하고 결과를 자기 DB에 기록한다. "앞은 커밋됐는데 뒤 기록이 없는" 행을 세는 조회를 하나 남긴다 — 규약 전문은 [cross-database.md](../yris-docs/context/backend/cross-database.md) §4-4.

## 유일한 진짜 함정

**형제 레포의 체크아웃된 브랜치가 곧 테스트 스키마다.** `yris-core-api`나 `yris-guide-generator`를 feature 브랜치로 바꿔 두면 그 스키마 위에서 어드민 테스트가 돈다. 통합 테스트가 설명 안 되게 굴면 여기부터 본다.

```bash
git -C ../yris-core-api status && git -C ../yris-core-api pull
git -C ../yris-guide-generator status && git -C ../yris-guide-generator pull
```

## 막혔을 때

| 증상 | 원인 | 조치 |
|---|---|---|
| 컨테이너 시작 실패로 즉시 죽음 | Docker 데몬이 꺼져 있다 | Docker 실행. 폴백은 없다 |
| `... 가 없다` | 형제 폴더에 그 레포가 없다 | 워크스페이스 루트 아래로 클론 |
| `.sql 이 0건이다` | 그 레포 브랜치에 마이그레이션이 없다 | 해당 레포에서 `git pull` |
| `extension "vector" is not available` | 컨테이너 이미지가 순정 `postgres`다 | `pgvector/pgvector:pg17` 인지 확인 |
| 테이블·뷰가 없다는 오류 | 소유 레포가 스키마를 바꿨다 | 실제 변경이라면 이쪽 코드를 맞춘다 |
| `Failed to determine a suitable driver class` | datasource 프로퍼티 주입이 끊겼다 | `TestcontainersConfiguration`을 `@Import` 했는지 확인 |

## 지금 없는 것

`bootTestRun`으로 띄워도 **엔드포인트가 0개다** — 아무 URL이나 404다. 지금 이 명령의 값은 "컨텍스트가 뜨는가" 하나다.

- **health API를 두지 않는다.** 전 엔드포인트 인가 필수에 프로브 예외를 만들지 않기 때문이다. 그래서 배포 환경의 ALB는 헬스체크 응답으로 200이 아니라 **401**을 기대한다 — 인가 필터가 붙기 전에는 배포해도 태스크가 healthy가 되지 않는다.

## CI (`.github/workflows/pr-ci.yml`)

develop/main 대상 PR마다 두 잡이 돈다.

1. **build-test** — Spotless(포맷) · Checkstyle(전 소스셋) · `test` · `integrationTest`. 브랜치 보호의 필수 체크로 걸 것.
2. **ai-review** — `build-test` 통과 후에만 Claude가 리뷰 코멘트를 남긴다. 참고용(advisory)이라 필수 체크로 걸지 말 것.

CI도 로컬과 같은 형제 배치를 재현한다 — 이 레포를 `yris-admin-api/` 아래로, 형제 둘을 `yris-core-api/`·`yris-guide-generator/` 아래로 체크아웃한다(마이그레이션 폴더만 sparse). 둘 다 private이라 레포 시크릿 `WORKSPACE_REPO_TOKEN`이 있어야 초록이 된다.

### 사용 준비 (레포 Settings)

- Secret `WORKSPACE_REPO_TOKEN` — `yris-core-api`(private) 체크아웃용. **없으면 통합 테스트가 체크아웃에서 죽는다.** 리소스 오너를 조직으로 둔 fine-grained PAT, 권한은 Contents Read-only면 충분하다
- Secret `CLAUDE_CODE_OAUTH_TOKEN` — `claude setup-token`으로 발급
- Variable `ENABLE_AI_REVIEW` = `true` — 없으면 ai-review는 조용히 스킵
- [Claude GitHub App](https://github.com/apps/claude) 설치
- 라벨 `dependencies`, `ci` 생성 (Dependabot용)

## 더 읽을 것

- [`CLAUDE.md`](./CLAUDE.md) — 이 레포 고유 사실 요약 (에이전트·신규 합류자용)
- [`yris-docs/context/backend/`](../yris-docs/context/backend/) — 컨벤션·아키텍처·테스트 전략의 정본
- [`yris-docs/context/data-model.md`](../yris-docs/context/data-model.md) — 논리 DB 지도
