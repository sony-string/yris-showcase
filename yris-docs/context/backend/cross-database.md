# Backend 크로스 DB 규범 — `yris-admin-api` 한정

> **SSOT**: 어드민의 크로스 DB 접근에 관한 **배선·트랜잭션 경계·접근 수단·스키마 계약·테스트/CI 배선·강제 장치**의 정본은 이 문서다. `yris-admin-api/CLAUDE.md`와 `README.md`에는 요약과 이 문서 링크만 둔다. **구속 범위는 `yris-admin-api` 하나** — 나머지 백엔드 레포(`yris-core-api`·`yris-cowatch-api`)는 자기 DB 단일 접속을 유지한다(AD-3 — 서비스별 단일 DataSource·EMF·TxManager, 어드민만 예외).

아래는 이 문서 소관이 아니다 — 링크로 위임하고 재서술하지 않는다.

- **왜** 어드민만 크로스 DB를 여는가, 서비스 간 데이터 소유·사본 금지 원칙 → [backend-module.md](./backend-module.md) §3·§4 · [decisions.md](../decisions.md) D-37(데이터 경계 재정의 — 논리 DB 3분할·어드민만 전 DB 접근·작품 PK는 어드민 발급)
- 논리 DB ↔ 소유 서비스 ↔ 보유 데이터 지도, 테이블·ERD → [data-model.md](../data-model.md) §1
- 테스트 계층 기준(4계층)·테스트 DB 엔진 선택 → [testing.md](./testing.md). 이 문서는 **어드민 고유의 다중 DB 배선**만 다룬다.
- CI 파이프라인 골격(잡·스텝·머지 게이트) → [ci.md](./ci.md). 이 문서는 **크로스 레포 체크아웃과 그 토큰**만 다룬다.
- 일반 코딩 컨벤션(Flyway·soft delete·예외·테스트 표기) → [conventions.md](./conventions.md)

---

## 1. 범위 · 적용 대상

| 항목 | 값 |
|---|---|
| 구속 범위 | `yris-admin-api` **단독** |
| 근거 코드 | `yris-admin-api` PR #6(머지 `6d823a7`, base `develop`) — 다중 DataSource 배선 |
| 상위 결정 | D-37 2항(크로스 DB 접근 수단 = 다중 DataSource + 단일 계정) · D-37 5항(어드민 계정만 3개 DB 권한, Flyway 소유는 DB별 단일 서비스) |
| 입력 제약 | D-44(`yris_core` 번역 행 INSERT와 부모 포인터 세팅은 동일 커넥션·동일 트랜잭션) |

`yris-core-api`·`yris-cowatch-api`에 이 문서를 적용하지 않는다. 그 레포들이 다중 DataSource를 갖게 되는 순간 **크로스 DB 접근은 어드민만**이라는 D-37 2항이 깨진 것이므로, 배선을 흉내 내기 전에 그 결정을 먼저 고쳐야 한다.

## 2. 접근 지도

| 논리 DB | 어드민의 권한 | 스키마 소유자(Flyway) | 어드민의 접근 수단 | 트랜잭션 매니저 |
|---|---|---|---|---|
| `yris_admin` | 읽기·쓰기 | **어드민 자신** — `classpath:db/migration` | JPA(`@Entity`·`JpaRepository`) | `transactionManager`(JPA 오토컨피그 기본 이름 — 자기 DB 쓰기도 §4-1대로 이름을 명시한다) |
| `yris_core` | 읽기·쓰기 | `yris-core-api` | JPA 경로(현재 `@Entity` 0개 — §5) | `coreTransactionManager` |
| `yris_guide_gen` | `contract` 스키마 한정 — **읽기 = 뷰 SELECT · 쓰기 = 함수 EXECUTE**(raw 테이블 미GRANT) | `yris-guide-generator` | 읽기 = `contract` 뷰에 붙인 **읽기 전용 엔티티**(`@Immutable`) · 함수 호출 = `JdbcClient` (§5-2) | `guideGenTransactionManager`(첫 엔티티 도입 PR이 `JpaTransactionManager`로 승격) |

- **계정은 하나고, 이름은 `admin_api`다**(2026-08-14 확정). 어드민 DB 계정 하나가 3개 DB에 GRANT를 갖는다(D-37 2항·5항). 인프라 런북이 만드는 계정 3벌(`core_api`·`admin_api`·`guide_gen` — `yris-infra/README.md` 부트스트랩 절차)의 접두 규칙을 따른 것이다. 파이프라인 GRANT도 이 이름으로 맞춰졌다(`yris-guide-generator` `0136_publish_contract_grant_admin_api.sql`, PR #4 머지 2026-08-14) — `contract` 스키마 USAGE·뷰 SELECT·함수 EXECUTE에 더해 `ALTER DEFAULT PRIVILEGES`까지 걸어 **이후 생기는 계약 표면도 자동으로 덮는다**. 종전 GRANT 101곳은 관례명 `yris_admin_api`를 향한 채 남아 있으나, 그 블록은 role 존재 조건부라 그냥 스킵된다(스킵 시 `RAISE NOTICE`). 인프라가 주는 것은 `DB_HOST`·`DB_PORT`와 계정 한 벌뿐이고, **논리 DB 이름은 앱이 URL에 붙인다** — 그래서 DB가 늘어도 Terraform을 고치지 않는다(`yris-admin-api/src/main/resources/application.yaml` qa·prod 프로파일).
- **쓰기는 어드민 한 방향뿐이다.** `yris_core`·`yris_guide_gen` 소유 서비스가 `yris_admin`을 읽는 역방향은 없다. 단 `yris_guide_gen` 쓰기는 테이블 직접 UPDATE가 아니라 **`contract` 스키마의 `SECURITY DEFINER` 함수 호출**이다(파이프라인이 전이 가드를 함수 안에 넣어 두었다 — `yris-guide-generator/migrations/0023_publish_contract_schema.sql`). 어드민에는 raw 테이블 권한이 없다.
- **사본·미러 테이블을 두지 않는다**(D-37 3항 — 원본을 있어야 할 곳에 하나만). 작품 축(anime·season·episode)의 원본은 `yris_core`에 있고 어드민이 그 테이블에 직접 써서 온보딩한다.

## 3. 배선 규범 (확정)

정본 코드: `yris-admin-api/src/main/java/com/yris/admin/common/config/DataSourceConfig.java`

**🟢 3-1. DataSource 3벌을 전부 직접 등록한다.** `DataSourceAutoConfiguration`이 `@ConditionalOnMissingBean({DataSource.class, XADataSource.class})`이므로, 크로스 DB DataSource를 **하나라도** 등록하면 오토컨피그가 통째로 물러난다(= DataSource를 하나도 만들지 않는다). 그래서 "primary만 오토컨피그에 맡기고 나머지 둘만 수동 등록"하는 구성은 성립하지 않는다 — 그렇게 쓰면 아무도 만들지 않은 primary가 접속 URL 없이 실패한다.

**🟢 3-2. admin DataSource의 `@Primary`는 장식이 아니다.** Flyway 오토컨피그는 `ObjectProvider<DataSource>.getIfUnique()`로 대상을 고른다. 후보가 여럿인데 primary가 없으면 `null`이 되고, Flyway는 `spring.datasource.url` 프로퍼티로 **새 커넥션을 열어** 마이그레이션한다. 이 폴백은 예외를 내지 않는다 — 프로퍼티가 바뀌는 순간 **남의 DB에 `flyway_schema_history`가 조용히 생긴다**. `@Primary`를 떼는 변경은 스키마 소유(D-37 5항)를 깨는 변경이다. 가드는 §9.

**🟢 3-3. 크로스 DB 풀은 lazy다.** `coreDataSource`·`guideGenDataSource`는 `initializationFailTimeout = -1`이라 부팅 시 커넥션 획득에 실패해도 앱은 뜬다. **대가는 실패 시점이 첫 사용 지점으로 미뤄진다는 것** — 배선 오류가 부팅이 아니라 첫 쿼리에서 드러난다. 얻는 것은 "core 테이블을 쓰지 않는 작업자가 3개 DB를 모두 갖출 필요가 없다"는 로컬 개발 편의다. 자기 DB(`adminDataSource`)에는 이 완화를 걸지 않는다 — 없으면 뜰 이유가 없으므로 Hikari 기본대로 즉시 실패한다.

3-1·3-2·3-3의 골자 — `DataSourceConfig`에서 세 벌이 이 모양으로 갈린다.

```java
@Configuration(proxyBeanMethods = false)
public class DataSourceConfig {

  // 자기 DB — @Primary 여야 Flyway·JPA 오토컨피그가 이 빈을 집는다(3-2).
  @Bean @Primary @ConfigurationProperties("spring.datasource")
  DataSourceProperties adminDataSourceProperties() { return new DataSourceProperties(); }

  @Bean @Primary
  HikariDataSource adminDataSource(@Qualifier("adminDataSourceProperties") DataSourceProperties p) {
    return p.initializeDataSourceBuilder().type(HikariDataSource.class).build();  // 없으면 즉시 실패
  }

  // 남의 DB — 프로퍼티 접두어가 다르고(3-5), 풀이 lazy 다(3-3).
  @Bean @ConfigurationProperties("yris.datasource.core")
  DataSourceProperties coreDataSourceProperties() { return new DataSourceProperties(); }

  @Bean
  HikariDataSource coreDataSource(@Qualifier("coreDataSourceProperties") DataSourceProperties p) {
    HikariDataSource ds = p.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    ds.setInitializationFailTimeout(-1);   // 이 DB가 없어도 앱은 뜬다 — 실패는 첫 사용 지점에서
    return ds;
  }

  @Bean
  JdbcTransactionManager coreTransactionManager(@Qualifier("coreDataSource") DataSource ds) {
    return new JdbcTransactionManager(ds);   // 이름이 곧 @Transactional 의 인자가 된다(§4-1)
  }
  // guideGen 3벌(프로퍼티·DataSource·트랜잭션 매니저 + JdbcClient)도 같은 모양이다.
}
```

**🟢 3-4. Flyway는 `yris_admin`에만 건다.** `spring.flyway.locations: classpath:db/migration` 단일 location, `fail-on-missing-locations: true`(경로 오타를 "적용 0건"으로 통과시키지 않기 위함). 나머지 두 DB에는 마이그레이션을 걸지 않는다 — 쓰기 공유와 스키마 소유는 별개다(D-37 5항).

**🟢 3-5. 접속 정보는 프로퍼티로만 들어온다.** 자기 DB는 표준 `SPRING_DATASOURCE_*`, 크로스 DB 두 벌은 `yris.datasource.core.*`·`yris.datasource.guide-gen.*`. 테스트도 같은 프로퍼티 경로를 탄다(§7).

```yaml
# application.yaml — 논리 DB 이름은 앱이 URL에 붙인다. 인프라는 DB_HOST·DB_PORT와 계정 한 벌만 준다.
yris:
  datasource:
    core:
      url: ${YRIS_DATASOURCE_CORE_URL:jdbc:postgresql://localhost:5432/yris_core}
      username: ${SPRING_DATASOURCE_USERNAME:}   # 계정은 3개 DB 공용(D-37 2항)
      password: ${SPRING_DATASOURCE_PASSWORD:}
    guide-gen:
      url: ${YRIS_DATASOURCE_GUIDE_GEN_URL:jdbc:postgresql://localhost:5432/yris_guide_gen}
```

## 4. 트랜잭션 경계

**🟢 4-1. `@Transactional`에 트랜잭션 매니저 이름을 반드시 명시한다.** `@Transactional("coreTransactionManager")` 형태다. 생략하면 primary(`yris_admin`)에 붙어 **크로스 DB 쓰기가 예외 없이 엉뚱한 트랜잭션에 묶인다** — 롤백 경계만 조용히 틀어지므로 리뷰에서 놓치면 그대로 굳는다. 이름 생략 자체를 ArchUnit이 막는다(§9).

```java
@Service
public class AnimeOnboardingService {

  @Transactional("coreTransactionManager")     // ✅ yris_core 트랜잭션에 붙는다
  public void onboard(AnimeCommand command) { /* yris_core 쓰기 */ }

  @Transactional                                // ❌ primary(yris_admin)에 붙는다 — ArchUnit 실패
  public void onboardWrong(AnimeCommand command) { /* yris_core 쓰기인데 경계는 admin */ }

  @Transactional("transactionManager")          // ✅ 자기 DB 쓰기도 이름을 적는다
  public void recordReview(ReviewCommand command) { /* yris_admin 쓰기 */ }
}
```

**🟢 4-2. DB마다 트랜잭션 매니저를 따로 둔다.** `coreTransactionManager`·`guideGenTransactionManager`는 각자의 DataSource를 들고 있는 `JdbcTransactionManager`다. 이 배선으로 D-44의 입력 제약(번역 행 INSERT와 부모 포인터 세팅이 동일 커넥션·동일 트랜잭션)을 **만족시킬 수단이 생겼다** — 두 쓰기를 같은 `@Transactional("coreTransactionManager")` 경계 안에 두면 된다.

```java
// D-44 충족 형태 — 같은 논리 DB(yris_core) 안의 두 쓰기가 한 트랜잭션·한 커넥션이다.
@Transactional("coreTransactionManager")
public void createTranslation(long episodeId, String text) {
  long translationId = translationRepository.insert(text);        // 번역 행 INSERT
  episodeRepository.pointToTranslation(episodeId, translationId); // 부모 포인터 세팅
  // 둘 중 하나라도 실패하면 함께 롤백된다. 매니저 이름을 빼면 이 보장이 사라진다.
}
```

**🟢 4-3. 크로스 DB 원자성은 미지원이다.** 다중 DataSource는 두 DB의 커밋을 하나로 묶는 2단계 커밋(2PC)이 아니라 **DB별로 각각 커밋**한다. 두 DB에 걸친 쓰기는 한쪽이 커밋된 뒤 다른 쪽이 실패할 수 있고, 그 상태를 프레임워크가 되돌려 주지 않는다. 분산 트랜잭션(XA)을 도입하지 않는다 — 1차 규모에서 비용이 실익을 넘고, 어드민은 내부 도구라 장애 반경이 사용자 서빙으로 번지지 않는다.

**🟢 4-4. 두 DB에 걸친 쓰기를 허용한다 — 원자성 대신 순서 규약으로 감당한다**(2026-08-14 확정). 종전 규범은 "그런 흐름을 만들지 않는다"였고, 그 보류를 푼다. **부분 실패 창은 없어지지 않는다** — 규약이 하는 일은 그 결함을 없애는 것이 아니라 **한 방향으로 몰아넣어 조용하지 않게 만드는 것**이다. 지킬 것은 다섯이다.

1. **한 `@Transactional` 안에 두 DB 쓰기를 넣지 않는다.** 넣으면 원자적이라는 **거짓 신호**만 코드에 남는다 — 매니저 이름은 하나뿐이고 나머지 DB는 그 경계 밖에서 따로 커밋된다. DB마다 경계를 따로 연다.
2. **가리켜질 쪽을 먼저 커밋한다.** 뒤가 실패하면 남는 잔해가 **아무도 안 가리키는 행**(고아 — 조회에 안 잡히므로 무해)이어야 한다. 순서를 뒤집으면 **댕글링 참조**가 남아 읽는 쪽이 깨진다. 이 방향을 뒤집는 흐름은 금지다.
3. **되돌릴 수 없는 효과는 마지막에 둔다.** `contract` 함수 호출(게시·승격)처럼 취소가 없는 쓰기가 그렇다. 단 **그 함수가 멱등이 아니면 반대로 먼저 호출하고 그 결과(반환 id·버전)를 자기 DB에 기록**해 재시도가 두 번 실행되지 않게 한다.
4. **뒤 단계는 멱등이어야 한다.** 어드민은 내부 도구라 실패하면 **사람이 같은 작업을 다시 태운다** — 그 재실행이 안전하면 자동 보정 장치가 필요 없다. INSERT가 아니라 자연키 UPSERT로 쓴다. 아웃박스·보상 트랜잭션은 두지 않는다(1차 규모에서 유지비가 실익을 넘는다).
5. **잔해를 세는 조회를 남긴다.** "앞은 커밋됐는데 뒤 기록이 없는" 행을 찾는 쿼리 하나를 검수 화면이나 운영 쿼리로 둔다. 없으면 불일치가 **조용히** 쌓인다(§9와 같은 결).

```java
// ❌ 금지 — 두 DB 쓰기를 한 경계에 넣었다. core 는 이미 커밋됐고 admin 실패는 되돌아가지 않는다.
@Transactional("coreTransactionManager")
public void publishWrong(long animeId) {
  coreRepository.markPublished(animeId);        // yris_core 커밋
  adminRepository.recordPublication(animeId);   // yris_admin — 이 경계 밖. 터져도 위는 남는다
}

// ✅ 규약 형태 — 경계를 쪼개고, 잔해 방향을 고정하고, 뒤 단계를 멱등으로 만든다.
public void publish(long animeId) {
  // ① 가리켜질 쪽 먼저(규칙 2). 여기서 실패하면 아직 아무 일도 일어나지 않았다.
  coreTx.executeWithoutResult(status -> coreRepository.markPublished(animeId));

  // ② 자기 DB 기록. 실패해도 남는 것은 "core 는 게시됨, admin 기록 없음" = 고아 방향이다.
  //    같은 작업을 다시 태워도 결과가 같아야 한다(규칙 4).
  adminTx.executeWithoutResult(status -> adminRepository.upsertPublication(animeId));
}

// ③ 잔해 조회(규칙 5) — 두 DB에 걸치므로 한 쿼리로는 못 본다. core 목록을 admin 기록과 맞춰 본다.
List<Long> published = coreRepository.findPublishedIds();
List<Long> orphans = published.stream().filter(id -> !adminRepository.hasPublication(id)).toList();
```

**대가(명시)**: 두 커밋 사이에 프로세스가 죽으면 불일치가 남는다. 이걸 감수하는 근거는 셋이다 — ① 잔해가 고아 방향이라 **사용자 서빙 경로가 깨지지 않는다**, ② 어드민은 내부 도구라 사람이 재시도할 수 있다, ③ 잔해 조회가 있어 발견이 가능하다. **원자성이 반드시 필요한 흐름이 나오면 XA를 붙이지 말고 그 흐름을 한 논리 DB 안으로 재설계한다**(§4-3 — 분산 트랜잭션 미도입).

> AD-3(서비스별 단일 DataSource·EMF·TxManager + 어드민 예외)이 "🔴 미정 = 다중 DB 쓰기의 트랜잭션 경계"로 뭉쳐 두었던 항목은 이 문서에서 **쪼개진다**: 매니저 바인딩·이름 강제·원자성 미지원(4-1·4-2·4-3)에 이어 **쓰기 순서 규약(4-4)까지 🟢 확정**됐다(2026-08-14). AD-3의 그 🔴는 남김없이 해소됐다.

## 5. 접근 수단

**🟢 5-1. `yris_core`는 JPA 경로다.** 작품 축 테이블을 어드민이 직접 읽고 쓰므로 엔티티 매핑을 쓴다. 다만 **지금은 core용 `@Entity`가 0개**라 `EntityManagerFactory`가 없고, 그래서 `coreTransactionManager`가 JDBC 매니저(`JdbcTransactionManager`)다. **첫 core 엔티티를 만드는 스토리가 `EntityManagerFactory`와 함께 `JpaTransactionManager`로 승격시킨다** — 그 PR은 이 절과 §9의 가드를 함께 갱신해야 한다.

**🟢 5-2. `yris_guide_gen` 읽기는 `contract` 뷰에 붙인 읽기 전용 엔티티로 한다**(2026-08-14 채택). 쓰기 계약인 `contract` 함수 호출은 엔티티로 표현되지 않으므로 계속 `JdbcClient`(`guideGenJdbcClient`)다. raw 테이블 접근은 권한 자체가 없어 여전히 불가다.

- **매핑**: `@Entity` + Hibernate `@Immutable` + `@Table(schema = "contract")`. `ddl-auto: none`이라 스키마 생성 시도는 없다.
- **식별자**: 뷰가 유일 컬럼 하나를 노출하면 그것을 `@Id`로, 아니면 **복합키**(`@EmbeddedId`)로 잡는다 — 예: `contract.v_job_status`는 `job_id`, `contract.v_review_queue`는 `(anime_id, boundary_n, lang, block_type)`.
- **조회 경계**: `@Transactional("guideGenTransactionManager", readOnly = true)` — 매니저 이름 명시는 §4-1 그대로다.

```java
// ① 뷰가 단일 유일 컬럼을 주는 경우 — contract.v_job_status 는 pipeline_job 1:1 이라 job_id 가 유일하다
@Entity
@Immutable                                    // 더티 체킹·플러시 대상에서 뺀다
@Table(name = "v_job_status", schema = "contract")
class JobStatusView {
  @Id Long jobId;                             // 뷰에 PK 제약은 없다 — 유일성은 계약이 보장한다
  Long animeId;
  String jobType;
  String currentStage;
}

// ② 단일 유일 컬럼이 없는 경우 — 복합키 (뷰·컬럼 이름은 예시)
@Entity
@Immutable
@Table(name = "v_review_queue", schema = "contract")
class ReviewQueueView {
  @EmbeddedId ReviewQueueKey key;
  String status;
}

@Embeddable
record ReviewQueueKey(Long animeId, Integer boundaryN, String lang, String blockType) {}

// 쓰기 계약 — 함수 호출은 엔티티로 표현되지 않는다. 창구는 guideGenJdbcClient 하나다.
guideGenJdbcClient.sql("SELECT contract.promote_views(:payload, :actor, :animeId, :reason)")
    .param("payload", payload).param("actor", actor)
    .param("animeId", animeId).param("reason", reason)
    .query(Integer.class).single();
```

**🟢 5-2-1. 채택의 배선 귀결.** guide-gen 전용 `EntityManagerFactory`와 `JpaTransactionManager`를 등록하는 순간 **admin EMF도 직접 등록해야 한다** — Boot의 JPA 오토컨피그가 `EntityManagerFactory`(또는 `LocalContainerEntityManagerFactoryBean`) 빈 하나에 물러나기 때문이다. §3-1의 DataSource와 **같은 함정**이 EMF 층에서 재현된다. 엔티티 패키지를 DB별로 갈라 `packagesToScan`을 지정하고, Spring Data 리포지토리를 쓰면 `@EnableJpaRepositories`도 DB별로 2벌 둔다. 현재 `guideGenTransactionManager`는 `JdbcTransactionManager`이므로 **첫 guide-gen 엔티티가 생기는 PR이 `JpaTransactionManager`로 승격**시킨다(§5-1의 core와 같은 절차).

**🟢 5-2-2. 엔티티 패키지는 접두어가 서로 형제여야 갈린다.** `packagesToScan`은 **접두어 매칭**이라 상위·하위 관계로는 나눠지지 않는다 — admin EMF에 `com.yris.admin`을 주면 그 아래 크로스 DB 엔티티까지 전부 딸려 들어간다. 그래서 세 갈래는 서로 포함하지 않는 접두어여야 한다.

**지금이 특히 위험하다.** 어드민에 `@Entity`가 0개라 EMF는 아직 오토컨피그 상태이고, 그것은 `@SpringBootApplication`이 붙은 패키지(`com.yris.admin`) **전체**를 스캔한다. 이 상태에서 `contract` 뷰 엔티티를 아무 데나 만들면 admin EMF(= `yris_admin` DataSource)에 조용히 매핑된다 — 앱은 뜨고 **첫 조회에서 "테이블 없음"으로 터진다**.

지킬 것은 셋이다.

1. **DB별 EMF 3벌에 겹치지 않는 패키지 목록을 준다.** 한 엔티티가 두 목록에 걸리면 어느 DataSource로 가는지가 빈 등록 순서에 좌우된다.
2. **리포지토리도 같은 축으로 가른다.** `@EnableJpaRepositories(basePackages = …, entityManagerFactoryRef = …, transactionManagerRef = …)`를 DB별로 둔다. 안 가르면 엔티티만 옳고 커넥션이 틀린 리포지토리가 생긴다.
3. **어느 목록에도 안 잡힌 `@Entity`는 실패시킨다.** 누락은 예외를 내지 않고 매핑만 없는 상태로 통과한다 — §9(강제 장치 — 조용히 통과하는 실패 경로에 가드를 건다)와 같은 결이다.

**🟢 5-2-3. 배치는 `crossdb/` 형제 축이다.** 자기 DB 엔티티는 기존 규약([backend-module.md](./backend-module.md) §3 — 도메인 패키지별 레이어드, `<domain>/entity`)을 그대로 두고, **남의 DB 것만 형제 축 `crossdb/`로 뺀다**. 도메인 축을 어드민만 바꾸지 않으면서 접두어를 형제로 만드는 배치다.

```text
com.yris.admin
├─ anime/ · episode/ · block/      각 도메인의 entity/ ← yris_admin (자기 것)
└─ crossdb/
   ├─ core/entity/                 ← yris_core     (테이블 매핑, 읽기·쓰기)
   └─ guidegen/entity/             ← yris_guide_gen (contract 뷰 전용, @Immutable 필수)
```

```java
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(                      // 자기 DB — 이름 없는 기본 빈들을 가리킨다
    basePackages = {"com.yris.admin.anime.repository",
                    "com.yris.admin.episode.repository",
                    "com.yris.admin.block.repository"},
    entityManagerFactoryRef = "entityManagerFactory",
    transactionManagerRef = "transactionManager")
public class AdminJpaConfig {

  @Bean @Primary
  LocalContainerEntityManagerFactoryBean entityManagerFactory(
      EntityManagerFactoryBuilder builder, @Qualifier("adminDataSource") DataSource ds) {
    return builder.dataSource(ds)
        // com.yris.admin 을 통째로 주면 crossdb 까지 먹는다 — 도메인 패키지를 나열한다.
        .packages("com.yris.admin.anime.entity",
                  "com.yris.admin.episode.entity",
                  "com.yris.admin.block.entity")
        .build();
  }
}

@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(                      // yris_guide_gen — 리포지토리도 같은 축으로 가른다
    basePackages = "com.yris.admin.crossdb.guidegen.repository",
    entityManagerFactoryRef = "guideGenEntityManagerFactory",
    transactionManagerRef = "guideGenTransactionManager")
public class GuideGenJpaConfig {

  @Bean
  LocalContainerEntityManagerFactoryBean guideGenEntityManagerFactory(
      EntityManagerFactoryBuilder builder, @Qualifier("guideGenDataSource") DataSource ds) {
    return builder.dataSource(ds).packages("com.yris.admin.crossdb.guidegen.entity").build();
  }

  @Bean                                      // JdbcTransactionManager 에서 승격(5-2-1)
  JpaTransactionManager guideGenTransactionManager(
      @Qualifier("guideGenEntityManagerFactory") EntityManagerFactory emf) {
    return new JpaTransactionManager(emf);
  }
}
// yris_core 도 같은 모양으로 한 벌 더 (crossdb.core.*, coreEntityManagerFactory).
```

**새 도메인이 생기면 admin 목록에 두 줄(`…entity`·`…repository`)을 더한다.** 빠뜨려도 예외가 안 나므로 ArchUnit 룰을 함께 둔다 — `@Entity`가 붙은 클래스는 세 EMF의 패키지 목록 중 **정확히 하나**에 속해야 하고, 그 목록은 룰이 상수로 들고 있는다.

**기각한 대안**: 도메인을 한 단 밀어 `com.yris.admin.domain.<domain>`으로 만들면 세 접두어가 형제가 되어 나열이 사라진다. 대신 3개 백엔드 레포가 공유하는 패키지 규약을 어드민만 어기게 된다 — 나열 한 줄이 그보다 싸다.

**채택 전제 — 도입 PR이 확인할 목록**(실측은 2026-08-14, 파이프라인 `origin/develop` `726f186`)

| # | 전제 | 왜 | 실측 |
|---|---|---|---|
| 1 | 뷰가 **유일 키를 계약으로 보장**하고, 그 유일성을 깨면 실패하는 테스트가 있다 | 뷰에는 UNIQUE 제약을 걸 수 없어 DB가 막아 주지 않는다. `@Id`가 유일하지 않으면 1차 캐시가 서로 다른 행을 합친다 | **미충족** — 계약이 고정하는 것은 컬럼·타입·null·시그니처까지고 **키 선언이 없다**. 선례: FDH-171 SPEC이 자기 조회 범위에서 **유일성이 깨지면 실패하는 테스트**(케이스 31)를 두는 방식으로 이 가정을 막았다 — 도입 PR은 그 형태를 따른다. 계약 검증 테스트를 넣는 시점에 함께 정리한다(§10) |
| 2 | 읽을 데이터가 **뷰로 노출**돼 있다 | `contract` 함수로만 오는 값은 엔티티로 표현되지 않는다 | **충족** — `contract` 읽기 뷰 20종 이상에 어드민 계정 `GRANT SELECT` |
| 3 | EMF·트랜잭션 매니저 2벌 등록 + 엔티티 패키지 DB별 분리(5-2-1) | 오토컨피그가 물러나고, 패키지를 안 가르면 엔티티가 엉뚱한 EMF에 매핑된다 | **미착수** — 어드민에 `@Entity`가 0개다. 도입 PR의 실제 비용 |
| 4 | 쓰기 차단 — `@Immutable` + `readOnly = true` + 이를 보는 ArchUnit 룰(§9) | 실수한 쓰기가 런타임 권한 오류로만 드러나는 것을 막는다 | **DB가 이미 강제** — 어드민 권한은 뷰 `SELECT` + 함수 `EXECUTE`뿐이다 |

> **`@Id`는 어드민 쪽의 가정이다.** 자기 테이블에서는 `@Id`가 DB의 PK를 옮긴 것이라 유일성을 DB가 강제하지만, 뷰에는 대응하는 제약이 없다. `yris_core`도 스키마 소유자는 남이지만 거긴 물리 테이블 PK가 있어 유일성이 보장된다 — 갈리는 지점은 "누구 레포냐"가 아니라 **"테이블이냐 뷰냐"**다. 컬럼 삭제·개명은 매핑 예외로 시끄럽게 터지는 반면(§6 ②) **유일성 붕괴는 어느 층에서도 안 잡히고 결과만 조용히 틀린다.** 복합키(`@EmbeddedId`·`@IdClass`)는 그 가정을 코드로 적는 수단이지 보장이 아니며, 키 컬럼은 뷰에 전부 노출되고 NULL이 없어야 한다(JPA는 식별자에 `null`을 허용하지 않는다).


**🟢 5-3. `yris_admin`은 종전대로다.** JPA + `JpaRepository`, DIP 없음(D-16 — 포트/어댑터·entity 매핑 계층을 두지 않는다).

## 6. 스키마 계약과 드리프트

**남의 스키마를 사본 없이 신뢰한다.** 어드민은 `yris_core`의 테이블 구조에 결합되지만 그 정의를 복사해 두지 않는다 — 사본을 두면 원본이 바뀐 사실 자체를 놓치기 때문이다. 즉 **서비스 간 계약이 API가 아니라 스키마**이고(D-37 대가 명시), 그 계약의 검증 장치가 아래 순서로 작동한다.

| 드리프트가 터지는 순서 | 어디서 | 무엇이 드러나는가 |
|---|---|---|
| ① 스키마 적재 실패 | `TestcontainersConfiguration` static 초기화 | 형제 레포 폴더 부재·`.sql` 0건 — 예외로 즉시 실패 |
| ② 테이블·계약 표면 소멸·개명 | `CrossDatabaseWiringIT` — core의 `anime`·`episode`·`translation`, 파이프라인의 `contract` 뷰·함수가 실재하는지 assert | 소유 레포가 그 테이블·뷰·함수를 지우거나 이름을 바꿈 |
| ③ 컬럼 수준 변경 | 어드민의 `yris_core` 접근 코드를 태우는 테스트 | 쿼리·매핑이 깨짐. **현재 그 코드가 0개라 이 층은 비어 있고, 여기서 못 걸린 변경은 운영에서 터진다** |

목표는 **core의 스키마 변경이 머지되기 전에, 그 변경을 낸 core PR에서 어드민 테스트가 실패하는 것**이다 — 어드민이 깨진 사실을 어드민 레포가 아니라 원인을 만든 쪽이 즉시 알게 된다(양방향 계약 테스트 — [ci.md](./ci.md) 확정 표 "크로스 레포 계약 테스트 — `yris_core` 스키마 동기화"). 지금은 어드민 CI가 core를 끌어다 보는 한쪽 방향만 돌고, 역방향(core CI가 마이그레이션 변경을 감지해 어드민 테스트를 트리거)은 미구현이다 — 그래서 현재는 어드민 PR을 열 때 비로소 드러난다(§10).

## 7. 테스트 배선

정본 코드: `yris-admin-api/src/testFixtures/java/com/yris/admin/TestcontainersConfiguration.java`

**🟢 7-1. 컨테이너 1개 · 논리 DB 3개.** PostgreSQL 컨테이너는 JVM당 `static final` 싱글턴 1개이고([testing.md](./testing.md) 테스트 DB 절 — 전 계층 PostgreSQL·Testcontainers 공급), 그 안에 `CREATE DATABASE`로 `yris_core`·`yris_guide_gen`을 만든다. 운영과 같은 구조 — 계정 하나가 3개 DB를 본다.

```java
// 컨테이너 static 초기화 — TestcontainersConfiguration
static {
  POSTGRES.start();                                  // 컨테이너 기본 DB = yris_admin
  createDatabase("yris_core");
  createDatabase("yris_guide_gen");
  applySqlFiles("yris_core", siblingRepoDirectory("yris-core-api/src/main/resources/db/migration"));
  applySqlFiles("yris_guide_gen", siblingRepoDirectory("yris-guide-generator/migrations"));
}

// 통합 테스트는 이 설정을 애노테이션 하나로 끌어온다 — 날것 @SpringBootTest 는 부팅이 깨진다.
@PostgresSpringBootTest                              // = @SpringBootTest + @Import(TestcontainersConfiguration)
class SomeCrossDatabaseIT { /* … */ }
```

**🟢 7-2. `yris_core` 스키마는 소유 레포의 원본 `.sql`을 그대로 실행해 만든다.** 경로는 `yris-core-api/src/main/resources/db/migration`이고, 파일명 순서대로(`V1__…`, `V2__…`) 실행한다. **사본을 두지 않고 Flyway도 쓰지 않는다** — 이력 테이블을 남의 DB에 만들지 않는다는 원칙이 테스트 DB 상태로도 드러나야 하고, 매번 버려지는 컨테이너에 버전 관리가 필요 없다. ⚠️ [ci.md](./ci.md) 확정 표는 이 적재를 "Flyway로 적용"이라 적었으나 **구현은 raw `.sql` 직접 실행**이다 — 이 문서가 정본이다.

**🟢 7-3. 경로는 워크스페이스 형제 폴더뿐이다.** 테스트가 `..`을 기준으로 소유 레포의 마이그레이션 폴더를 찾는다. 폴더가 없거나 `.sql`이 0건이면 **예외를 던져 테스트 자체가 뜨지 않는다** — 조용히 건너뛰면 빈 스키마 위에서 테스트가 통과해 버린다.

```text
<워크스페이스 루트>/
├── yris-admin-api/          ← 테스트 실행 위치(Gradle 기준 디렉터리)
│   └── src/testFixtures/java/com/yris/admin/TestcontainersConfiguration.java
├── yris-core-api/
│   └── src/main/resources/db/migration/   ← V1__… V2__… 를 파일명 순서로 실행
└── yris-guide-generator/
    └── migrations/                        ← 0001_… 0002_… 를 파일명 순서로 실행
```

**🟢 7-4. `@ServiceConnection`을 쓰지 않는다.** 이 어노테이션은 컨테이너 접속 정보를 `JdbcConnectionDetails` 빈으로 넘기는데, 그 빈을 읽는 쪽이 `DataSourceAutoConfiguration`이다 — §3-1 때문에 그 오토컨피그가 물러나 있으므로 아무도 읽지 않는다(컨테이너는 뜨지만 admin DataSource만 접속 URL 없이 실패한다). 대신 `DynamicPropertyRegistrar` 빈으로 프로퍼티를 주입해 **운영에서 환경변수가 들어오는 경로와 같은 배선**을 테스트가 그대로 타게 한다.

**대가(명시)**: **형제 레포의 체크아웃 브랜치가 곧 테스트 스키마다.** 로컬에서 `yris-core-api`를 다른 브랜치에 두고 있으면 어드민 테스트가 그 브랜치의 스키마 위에서 돈다 — 로컬 실패·초록이 CI와 갈릴 수 있고, 원인이 자기 레포 밖에 있다. CI는 `develop` 고정이다(§8). 이 대가는 사본을 두지 않는 선택의 이면이므로 완화하지 않는다.

**🟢 7-5. `yris_guide_gen` 스키마도 소유 레포의 원본에서 적재한다.** `yris-guide-generator/migrations`를 파일명 순서로 실행한다(core와 같은 방식). **일부만 골라 적재할 수 없다** — 어드민이 읽는 `contract` 뷰가 raw 테이블 위에 서 있어 전량 적재가 유일하게 재현 가능한 경로다. `CrossDatabaseWiringIT`가 `contract` 뷰·함수가 실재하는지 assert한다. **어드민 슬라이스가 늘면 그 슬라이스가 읽고 쓰는 표면을 이 테스트에 더한다** — 계약 표면의 실재를 보는 자리가 여기 하나뿐이라 빠뜨린 표면은 파이프라인이 지우거나 개명해도 CI가 초록이다(§6 ② 층).

**🟢 7-6. 테스트 컨테이너 이미지는 `pgvector/pgvector:pg17`이다.** 파이프라인 마이그레이션 `0011`이 `CREATE EXTENSION vector`를 요구한다 — 임베딩이 별도 벡터 DB가 아니라 `yris_guide_gen` 안에 있기 때문이다(D-37 1항). 순정 `postgres` 이미지로는 그 파일에서 적재가 멈춘다. 이 이미지는 컨테이너 하나를 세 논리 DB가 공유하므로 `yris_admin`·`yris_core` 테스트도 같은 이미지를 탄다.

## 8. CI 배선

정본 코드: `yris-admin-api/.github/workflows/pr-ci.yml`

**🟢 8-1. CI가 워크스페이스 배치를 재현한다.** 통합 테스트가 형제 폴더를 읽으므로(§7-2), `build-test` 잡은 이 레포를 루트가 아니라 `yris-admin-api/` 아래로 체크아웃하고 모든 `run`을 거기서 돌린다(`defaults.run.working-directory`). 형제 레포 넷(`yris-core-api`·`yris-guide-generator`·`yris-cowatch-api`·`yris-chatbot-api`)은 각자 이름의 폴더 아래로 `sparse-checkout`해 스키마 원본(마이그레이션 폴더·스냅샷)과 대조에 쓰는 폴더만 받는다 — 전체 클론을 받지 않는다. 받는 브랜치는 8-3이다. 아래는 앞의 둘이고, 나머지 둘도 같은 모양이다.

```yaml
# .github/workflows/pr-ci.yml — build-test 잡
defaults:
  run:
    working-directory: yris-admin-api      # 모든 run 이 이 폴더에서 돈다
steps:
  - uses: actions/checkout@v7
    with:
      path: yris-admin-api                 # 루트가 아니라 형제 배치를 만든다
  - uses: actions/checkout@v7
    with:
      repository: fact-is-development-gets-healthy/yris-core-api
      ref: develop                         # core 는 develop(8-3)
      path: yris-core-api
      token: ${{ secrets.WORKSPACE_REPO_TOKEN }}   # private 레포라 필수(8-2)
      sparse-checkout: src/main/resources/db/migration
  - uses: actions/checkout@v7
    with:
      repository: fact-is-development-gets-healthy/yris-guide-generator
      ref: develop
      path: yris-guide-generator
      token: ${{ secrets.WORKSPACE_REPO_TOKEN }}   # 같은 토큰 — 이 레포도 private
      sparse-checkout: migrations
```

**🟢 8-2. 레포 시크릿 `WORKSPACE_REPO_TOKEN`이 있어야 CI가 초록이 된다.** 형제 레포 넷 모두 private이라 워크플로 기본 `GITHUB_TOKEN`으로는 체크아웃할 수 없다(그 토큰의 권한은 자기 레포로 한정된다). 등록 절차 — [ci.md](./ci.md) 적용 가이드 ③ 시크릿 등록 화면(레포 Settings → Secrets and variables → Actions → Secrets 탭)에 다음을 추가한다.

1. `yris-core-api`·`yris-guide-generator`·`yris-cowatch-api`·`yris-chatbot-api` **네 레포 읽기 권한만** 가진 토큰을 발급한다 — fine-grained PAT(Repository access: 그 넷, Permissions: Contents = Read-only) 또는 같은 권한의 GitHub App 설치 토큰.
2. `yris-admin-api` 레포 시크릿에 `WORKSPACE_REPO_TOKEN`으로 등록한다. **어드민 전용**이므로 다른 백엔드 레포에는 등록하지 않는다.

토큰이 만료되면 "형제 레포 가져오기 스텝의 404"로 나타난다 — 코드 변경과 무관한 실패라 추적이 오래 걸리므로 만료일을 팀이 알고 있어야 한다.

**🟢 8-3. CI가 보는 형제 레포는 `develop`이다 — `yris-cowatch-api`만 PR과 같은 이름의 브랜치가 있으면 그 브랜치를 받는다.** core·파이프라인·챗봇의 feature 브랜치 스키마 변경은 develop에 머지된 뒤에야 어드민 CI에 나타난다 — 로컬(체크아웃 브랜치를 그대로 읽음 — §7 대가)과 다른 지점이다. cowatch 표를 새로 쓰는 기능은 표 마이그레이션(cowatch-api)과 어드민 코드가 같은 이름의 브랜치로 함께 열리므로, CI가 `gh api repos/fact-is-development-gets-healthy/yris-cowatch-api/git/ref/heads/<PR 브랜치>`로 그 브랜치가 있는지 묻고 있으면 그 브랜치를, 없으면 develop을 받는다. cowatch-api 쪽이 먼저 머지돼 브랜치가 지워지면 develop으로 저절로 돌아간다. 배포 워크플로(`deploy.yml`)는 네 형제 모두 develop이다.

## 9. 강제 장치

이 레포 한정으로 다음 검사를 둔다. 다섯 가지 실패 경로가 **예외 없이 조용히 통과**하기 때문이다.

| 실패 경로 | 증상 | 가드 |
|---|---|---|
| catalog 오배선 — DataSource가 엉뚱한 논리 DB에 붙음 | 쿼리는 돌고 데이터만 다른 DB의 것 | `CrossDatabaseWiringIT` — 세 DataSource의 `connection.getCatalog()`가 각각 `yris_admin`·`yris_core`·`yris_guide_gen` |
| 남의 DB에 Flyway — `@Primary` 유실 시 조용한 폴백(§3-2) | 남의 DB에 `flyway_schema_history` 생성 | `CrossDatabaseWiringIT` — 이력 테이블이 `yris_admin`에**만** 존재 |
| 트랜잭션 매니저 오바인딩 — 이름 생략(§4-1) | 크로스 DB 쓰기가 primary 트랜잭션에 묶임 | `TransactionManagerNamingTest`(ArchUnit) — 이름 없는 `@Transactional` 부착 금지(클래스·메서드 양쪽) |
| 엔티티 패키지 누락 — 어느 EMF 목록에도 안 잡힌 `@Entity`(§5-2-2) | 매핑만 없는 채 부팅 성공, 첫 조회에서 터짐 | ArchUnit 룰(첫 엔티티 도입 PR이 만든다) — `@Entity`는 세 목록 중 **정확히 하나**에 속한다 |
| 조건부 GRANT 스킵 — 파이프라인이 GRANT하는 role 이름과 어드민 접속 계정이 다름(§2) | 접속·다른 DB 조회는 정상, `contract` 스키마만 안 보임. 첫 계약 조회에서야 드러남 | `CrossDatabaseWiringIT` — 테스트 컨테이너에 **운영과 같은 이름의 role**을 만들고 `guideGenDataSource`만 그 role로 접속시킨다(superuser로 보면 스킵된 GRANT가 보이지 않는다). **스키마 적재와 raw 테이블 픽스처 주입은 superuser 커넥션으로 갈라 둔다** — 적재가 그 role로 돌면 GRANT를 거는 쪽과 받는 쪽이 같아져 검증이 무의미해지고, 픽스처는 raw 테이블에 넣어야 하는데 그 권한은 의도적으로 없다 |

```java
// TransactionManagerNamingTest — 이름 없는 @Transactional 부착을 금지한다(§4-1)
noClasses().should().beAnnotatedWith(UNNAMED_TRANSACTIONAL)
    .as("@Transactional(\"coreTransactionManager\") 처럼 이름을 명시하라")
    .allowEmptyShould(true)                 // 아직 대상 클래스가 0개다 — 아래 자기검증이 그 공백을 메운다
    .check(MainClasses.importAll());

// CrossDatabaseWiringIT — Flyway 가 남의 DB로 샜는지 DB 상태로 확인한다(§3-2)
assertThat(hasFlywayHistory(dataSource)).isTrue();           // yris_admin — 어드민 소유
assertThat(hasFlywayHistory(coreDataSource)).isFalse();      // yris_core — yris-core-api 소유
assertThat(hasFlywayHistory(guideGenDataSource)).isFalse();  // yris_guide_gen — 파이프라인 소유
```

- **ArchUnit 룰은 이 레포 고유 축이다.** 구조 룰 8종([backend-module.md](./backend-module.md) §3 — 레이어 의존 방향·`@Transactional`은 service만 등)과 근거가 다르다. 단일 DB 서비스에는 없는 위험이라 다른 두 백엔드 레포로 복사하지 않는다.
- **금지 룰의 공허 통과를 스스로 검증한다.** `noClasses().should().beAnnotatedWith(...)`는 대상이 0건이어도 통과하므로, 술어가 망가진 상태와 구분되지 않는다. `TransactionManagerNamingTest`는 테스트 파일 안의 픽스처 2개(이름 명시 / 이름 생략)로 술어가 실제로 잡고 놓아주는지 함께 assert한다. **이 자기검증을 지우는 변경은 룰을 지우는 변경과 같다.**
- **`contract` 뷰 엔티티가 생기면 룰이 한 종 는다**(§5-2 채택의 귀결): `contract` 스키마에 매핑된 `@Entity`는 **`@Immutable` 필수**. 빠뜨리면 Hibernate가 더티 체킹으로 UPDATE를 시도하고, 어드민에는 그 권한이 없어 **런타임 권한 오류로만** 드러난다. 룰은 그 실패를 빌드 시점으로 앞당긴다.
- 배치: `TransactionManagerNamingTest`는 `test` 태스크(단위·슬라이스 스텝), `CrossDatabaseWiringIT`는 `integrationTest` 태스크다 — 둘 다 필수 체크 `build-test` 잡 안이다([ci.md](./ci.md) 확정 표).

## 🔴 미결

1. **`contract` 뷰의 유일 키 계약**(§5-2 전제 1) — 읽기 전용 엔티티를 채택했으므로 `@Id`가 가정으로 남아 있다. 파이프라인 계약 문면에 **뷰별 키 컬럼 선언**을 요청하고, 어드민 쪽에 **유일성이 깨지면 실패하는 테스트**를 둔다. 계약 검증 테스트를 넣는 시점에 함께 정리한다(2026-08-14 결정 — 그때까지 도입 PR이 자기 조회 범위에서 키를 확인하고 진행).
2. **계약 검증이 아직 얇다**(§6) — ① 어드민에 `yris_core` 접근 코드가 0개라 컬럼 수준 드리프트를 잡는 층이 비어 있다(지금은 테이블 실재까지만 검증). ② core PR의 마이그레이션 변경이 어드민 테스트를 트리거하는 역방향 경로가 `yris-core-api`에 아직 없다 — 트리거 방식(`repository_dispatch` vs 직접 실행)은 [ci.md](./ci.md) 🔴 계약 테스트 세부 소관.
3. **D-44 해소 여부** — D-44(번역 행 INSERT와 부모 포인터 세팅의 동일 트랜잭션 제약)는 "백엔드 ARCH가 어드민 크로스 DB 트랜잭션 경계를 닫을 때" 해소된다고 적혀 있다. §4-1·4-2가 그 수단을 확정했으므로 해소 후보이나, **전역 [decisions.md](../decisions.md)는 이 문서가 직접 고치지 않는다** — 반영은 `/update-context` 소관이다.

## 제안 (팀 미합의 — 채택 시 본문 승격)

현재 없음.
