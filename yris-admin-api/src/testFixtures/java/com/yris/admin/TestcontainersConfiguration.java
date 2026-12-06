package com.yris.admin;

import com.yris.admin.testsupport.CoreJavaMigrations;
import com.yris.admin.testsupport.MockSessionBridgeFilter;
import com.yris.admin.testsupport.SiblingRepos;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * 전 테스트 계층이 공유하는 PostgreSQL 공급자. 컨테이너는 1개, 논리 DB는 5개다.
 *
 * <p>테스트 DB는 계층을 가리지 않고 PostgreSQL 하나다(testing.md 테스트 DB 절). 임베디드 DB는 클래스패스에 없으므로, 이 설정을 빠뜨린 테스트는
 * 조용히 다른 엔진으로 폴백하지 않고 부팅 실패로 드러난다.
 *
 * <p>컨테이너는 {@code static final} 싱글턴이라 JVM당 1개다 — Spring 테스트 컨텍스트가 늘어도 컨테이너 수는 늘지 않는다.
 *
 * <p><strong>남의 스키마({@code yris_core}·{@code yris_guide_gen}·{@code yris_cowatch}·{@code
 * yris_chatbot})는 소유 레포의 원본 SQL을 그대로 실행해 만든다.</strong> 사본을 두지 않으므로 소유 레포가 스키마를 바꾸면 이 레포의 테스트가 바로 그
 * 변화 위에서 돈다 — 그 어긋남을 여기서 먼저 발견하는 것이 이 배선의 값이다.
 *
 * <p><strong>Flyway를 쓰지 않는다.</strong> 남의 DB에 이력 테이블({@code flyway_schema_history})을 만들지 않는다는 원칙이 DB
 * 상태로 드러나야 하고, 매번 버려지는 테스트 컨테이너에는 버전 관리가 필요 없다.
 *
 * <p><strong>게시본 저장소도 실물로 띄운다</strong>({@code amazon/dynamodb-local} — 작품 게시 FDH-183). 가짜 클라이언트로는
 * 확인할 수 없는 것이 셋이다: 키 구성 · 본문 직렬화 · 같은 키 재업로드의 덮어쓰기. 셋 다 «올린 곳과 서빙이 읽는 곳이 같은가»에 걸린 값이라, 어긋나면 사용자가 다른
 * 회차를 보거나 빈 화면을 본다. 대가는 CI 시간이고 컨테이너는 JVM당 하나다.
 *
 * <p>클라이언트 빈을 갈아 끼우지 않고 <strong>엔드포인트 프로퍼티만</strong> 준다. 그러면 운영에서 환경변수가 들어오는 경로와 같은 배선을 테스트가 그대로
 * 타고, {@code DynamoDbConfig}의 «오버라이드가 있으면 로컬» 분기 자체가 검사 대상이 된다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

  /** 논리 DB 이름은 D-37 1항을 따른다. 컨테이너 기본 DB = 어드민 자기 것. */
  private static final String ADMIN_DATABASE = "yris_admin";

  private static final String CORE_DATABASE = "yris_core";
  private static final String GUIDE_GEN_DATABASE = "yris_guide_gen";
  private static final String COWATCH_DATABASE = "yris_cowatch";
  public static final String CHATBOT_DATABASE = "yris_chatbot";

  /**
   * 남의 스키마 원본의 위치. 형제 폴더가 <strong>유일한 수단</strong>이다 — 환경변수 오버라이드를 두지 않는다(워크스페이스 규약이 이미 형제 배치이고, 경로
   * 선택지를 늘리면 "어디를 읽었는지"가 실행마다 달라진다).
   */
  private static final String CORE_MIGRATION_PATH = "yris-core-api/src/main/resources/db/migration";

  private static final String GUIDE_GEN_MIGRATION_PATH = "yris-guide-generator/migrations";

  /**
   * 같이보기 작품·회차 표(FDH-230)의 원본 — 표 DDL의 정본은 cowatch-api 마이그레이션이다(SPEC-FDH-230-catalog §3.1). 방 기반 등
   * 같은 폴더의 다른 마이그레이션도 함께 적재된다(순수 {@code .sql}만 둔다는 그 레포 규약이 이 적재를 가능하게 한다).
   */
  private static final String COWATCH_MIGRATION_PATH =
      "yris-cowatch-api/src/main/resources/db/migration";

  /**
   * 챗봇 기록 표(FDH-356)의 원본 — 마이그레이션이 Python(alembic)이라 원본을 그대로 실행할 수 없어, 소유 레포가 마이그레이션 head의 스키마 스냅샷을
   * 커밋하고 자기 PR CI가 head와 같은지 검사한다(ARCH-FDH-356 §7). 이 파일 하나가 그 DB의 전부다.
   */
  private static final String CHATBOT_SCHEMA_PATH = "yris-chatbot-api/migrations/schema.sql";

  /**
   * 파일명 머리의 마이그레이션 번호 — {@code V10__…}(Flyway)도 {@code 0139_…}(순번 파일명)도 여기에 걸린다.
   *
   * <p>아래 static 블록이 컨테이너를 띄우며 이 상수를 쓰므로 블록보다 앞에 선언해야 한다 — 정적 초기화는 소스 순서다.
   */
  private static final Pattern MIGRATION_VERSION = Pattern.compile("^[Vv]?(\\d+)_");

  /**
   * pgvector 이미지를 쓴다 — 파이프라인 마이그레이션 0011이 {@code CREATE EXTENSION vector}를 요구한다(임베딩이 별도 벡터 DB가 아니라
   * {@code yris_guide_gen} 안에 있다). 순정 {@code postgres} 이미지로는 그 파일에서 적재가 멈춘다.
   */
  private static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(
              DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"))
          .withDatabaseName(ADMIN_DATABASE)
          .withUsername("yris")
          .withPassword("yris")
          // 커넥션 상한을 올린다. Spring 테스트 컨텍스트는 한 번 뜨면 JVM이 끝날 때까지 캐시에 남고,
          // 이 레포는 컨텍스트마다 커넥션 풀이 5벌(논리 DB 5개)이라 컨텍스트가 하나 늘 때마다 상한을
          // 최대 16개씩 먹는다(application.yaml — 자기 DB 5 + 크로스 3 × 3 + 챗봇 2). 기본값 100은 컨텍스트 예닐곱 개에서
          // 바닥나고, 그때 나오는 것은 "sorry, too many clients already" — 원인이 테스트 내용과 무관해 진단이 오래 걸리는 실패다.
          // 컨텍스트 18개면 288이다. 800은 풀이 Hikari 기본값(풀마다 10 — 컨텍스트당 40)이던 때 셈한 값이고 여유로 둔다.
          .withCommand("postgres", "-c", "max_connections=800");

  /**
   * 게시본 테스트 테이블 — 스키마는 {@code ARCH-FDH-7 §4.1}의 논리 키(PK/SK 문자열)뿐이다. GSI 없음.
   *
   * <p>이름을 운영 기본값과 다르게 두는 것은 의도다. 테스트가 운영 이름을 쓰면 «엔드포인트만 로컬로 돌렸는데 이름은 운영»인 설정 실수가 테스트에서 초록으로 통과한다.
   */
  public static final String GUIDE_TABLE = "guide-published-view-test";

  /** {@code dynamodb-local}은 서명을 검증하지 않는다 — 리전·자격은 형태만 맞으면 된다. */
  private static final Region DYNAMODB_REGION = Region.US_EAST_1;

  private static final GenericContainer<?> DYNAMODB =
      new GenericContainer<>(DockerImageName.parse("amazon/dynamodb-local:2.5.2"))
          .withExposedPorts(8000);

  /**
   * 세션 저장소(SD-5). 운영 공유 노드와 같은 7 계열이다. 테스트끼리 세션 키가 섞여도 식별자가 무작위라 서로 닿지 않는다.
   *
   * <p>장애 케이스는 이 컨테이너를 멈추지 않는다 — 공유 싱글턴이라 멈추면 다른 테스트가 흔들린다. 닿지 않는 주소로 띄운 별도 컨텍스트가 장애를 맡는다.
   */
  private static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);

  static {
    POSTGRES.start();
    REDIS.start();
    // 운영도 계정 하나가 3개 DB 권한을 갖는다(D-37 2·5항) — 테스트도 같은 구조다.
    createDatabase(CORE_DATABASE);
    createDatabase(GUIDE_GEN_DATABASE);
    // core 는 Java 마이그레이션(V19·V21)의 스키마 결과를 21번 자리에 끼워 운영과 같은 스키마로 세운다(FDH-296).
    CoreJavaMigrations.requireKnown(
        CoreJavaMigrations.listFiles(siblingRepoDirectory(CoreJavaMigrations.DIRECTORY)));
    applySqlFiles(
        CORE_DATABASE,
        siblingRepoDirectory(CORE_MIGRATION_PATH),
        CoreJavaMigrations.RESULTS_VERSION,
        CoreJavaMigrations.resultsSql());
    // yris_guide_gen도 소유 레포의 원본을 그대로 적재한다. 어드민이 읽는 것은 contract 스키마의 뷰·함수뿐이지만,
    // 그 뷰는 raw 테이블 위에 서 있어 일부만 골라 적재할 수 없다 — 전량 적재가 유일하게 재현 가능한 경로다.
    applySqlFiles(GUIDE_GEN_DATABASE, siblingRepoDirectory(GUIDE_GEN_MIGRATION_PATH));
    // yris_cowatch도 같다 — 같이보기 작품·회차 표는 cowatch-api가 만들고 어드민은 쓰기만 한다(SD-15).
    createDatabase(COWATCH_DATABASE);
    applySqlFiles(COWATCH_DATABASE, siblingRepoDirectory(COWATCH_MIGRATION_PATH));
    // yris_chatbot은 스냅샷 한 파일이다 — 어드민은 읽기만 한다(FDH-356). pgvector 확장도 이 파일이 만든다.
    createDatabase(CHATBOT_DATABASE);
    applySqlFile(CHATBOT_DATABASE, SiblingRepos.file(CHATBOT_SCHEMA_PATH));
    DYNAMODB.start();
    createGuideTable();
  }

  /*
   * 컨테이너는 빈으로 등록하지 않는다. Spring Boot는 컨텍스트가 닫힐 때 컨테이너 빈을 닫는데(TestcontainersLifecycleBeanPostProcessor),
   * 컨텍스트 캐시(기본 32개)가 넘쳐 가장 오래된 컨텍스트를 버리거나 @DirtiesContext가 닫기만 해도 JVM 공용 컨테이너가 멈춰
   * 뒤 테스트가 전부 Connection refused로 깨진다. 접속 계정이 필요한 픽스처는 아래 static 접근자를 쓴다.
   */

  /** 컨테이너 접속 계정 — 자기 연결을 따로 여는 픽스처용. */
  public static String username() {
    return POSTGRES.getUsername();
  }

  public static String password() {
    return POSTGRES.getPassword();
  }

  /**
   * 다섯 논리 DB의 접속 정보를 테스트 환경에 주입한다.
   *
   * <p><strong>{@code @ServiceConnection}을 쓰지 않는다.</strong> 그것이 만드는 {@code JdbcConnectionDetails}를
   * 소비하는 쪽은 {@code DataSourceAutoConfiguration}인데, {@code DataSourceConfig}가 DataSource를 직접 등록하는 순간
   * 그 오토컨피그가 통째로 물러난다 — 컨테이너는 뜨지만 admin DataSource만 url 없이 실패한다. 프로퍼티로 주면 운영에서 환경변수가 들어오는 경로와
   * <strong>같은 배선</strong>을 테스트가 그대로 탄다.
   *
   * <p>{@code DynamicPropertyRegistrar} 빈이 설정 클래스에서 쓸 수 있는 정식 경로다({@code @DynamicPropertySource}는
   * 테스트 클래스의 static 메서드용이라 여기선 못 쓴다).
   */
  @Bean
  DynamicPropertyRegistrar datasourceProperties() {
    return registry -> {
      registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
      registry.add("spring.datasource.username", POSTGRES::getUsername);
      registry.add("spring.datasource.password", POSTGRES::getPassword);
      registry.add("yris.datasource.core.url", () -> jdbcUrlOf(CORE_DATABASE));
      registry.add("yris.datasource.core.username", POSTGRES::getUsername);
      registry.add("yris.datasource.core.password", POSTGRES::getPassword);
      registry.add("yris.datasource.guide-gen.url", () -> jdbcUrlOf(GUIDE_GEN_DATABASE));
      registry.add("yris.datasource.guide-gen.username", POSTGRES::getUsername);
      registry.add("yris.datasource.guide-gen.password", POSTGRES::getPassword);
      registry.add("yris.datasource.cowatch.url", () -> jdbcUrlOf(COWATCH_DATABASE));
      registry.add("yris.datasource.cowatch.username", POSTGRES::getUsername);
      registry.add("yris.datasource.cowatch.password", POSTGRES::getPassword);
      registry.add("yris.datasource.chatbot.url", () -> jdbcUrlOf(CHATBOT_DATABASE));
      registry.add("yris.datasource.chatbot.username", POSTGRES::getUsername);
      registry.add("yris.datasource.chatbot.password", POSTGRES::getPassword);
      registry.add("yris.dynamodb.region", DYNAMODB_REGION::id);
      registry.add("yris.dynamodb.endpoint", TestcontainersConfiguration::dynamoDbEndpoint);
      registry.add("yris.dynamodb.guide-table-name", () -> GUIDE_TABLE);
      registry.add("spring.data.redis.host", REDIS::getHost);
      registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
      // 예약 작업은 테스트에서 끈다 — 파기 케이스가 메서드를 직접 부른다(SPEC-FDH-294-admin-be §3.7).
      registry.add("yris.member.access-log.purge.cron", () -> "-");
      // 편성 실행도 끈다 — 케이스가 메서드를 직접 부른다. 로컬 실행(bootTestRun)에서 켜려면 그 환경변수를 준다
      // (예: YRIS_COWATCH_SCHEDULE_DISPATCH_CRON="*/5 * * * * *").
      registry.add(
          "yris.cowatch.schedule.dispatch.cron",
          () -> System.getenv().getOrDefault("YRIS_COWATCH_SCHEDULE_DISPATCH_CRON", "-"));
    };
  }

  /** 컨테이너를 향하는 클라이언트 — 픽스처가 아이템을 직접 심고 되읽을 때 쓴다. */
  public static DynamoDbClient dynamoDbClient() {
    return DynamoDbClient.builder()
        .region(DYNAMODB_REGION)
        .endpointOverride(URI.create(dynamoDbEndpoint()))
        .credentialsProvider(
            StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")))
        .build();
  }

  /** 컨테이너의 매핑 포트는 실행마다 다르다 — 프로퍼티도 픽스처도 이 하나를 본다. */
  public static String dynamoDbEndpoint() {
    return "http://" + DYNAMODB.getHost() + ":" + DYNAMODB.getMappedPort(8000);
  }

  private static void createGuideTable() {
    try (DynamoDbClient bootstrap = dynamoDbClient()) {
      bootstrap.createTable(
          CreateTableRequest.builder()
              .tableName(GUIDE_TABLE)
              .billingMode(BillingMode.PAY_PER_REQUEST)
              .attributeDefinitions(
                  AttributeDefinition.builder()
                      .attributeName("PK")
                      .attributeType(ScalarAttributeType.S)
                      .build(),
                  AttributeDefinition.builder()
                      .attributeName("SK")
                      .attributeType(ScalarAttributeType.S)
                      .build())
              .keySchema(
                  KeySchemaElement.builder().attributeName("PK").keyType(KeyType.HASH).build(),
                  KeySchemaElement.builder().attributeName("SK").keyType(KeyType.RANGE).build())
              .build());
    }
  }

  /**
   * 정리 헬퍼는 이 설정을 {@code @Import}한 테스트 컨텍스트에만 붙인다.
   *
   * <p>{@code @Component}로 두면 {@code com.yris.admin} 컴포넌트 스캔에 걸려, testFixtures가 test 런타임 클래스패스인
   * {@code ./gradlew bootTestRun}(로컬 실행) 컨텍스트에도 "전 테이블 TRUNCATE" 빈이 올라간다. 테스트 수단은 테스트 컨텍스트에만 있어야
   * 한다.
   */
  @Bean
  DatabaseCleaner databaseCleaner(DataSource dataSource) {
    return new DatabaseCleaner(new JdbcTemplate(dataSource));
  }

  /**
   * MockMvc 통합 테스트가 심는 세션을 실제 세션 저장소로 옮긴다({@link MockSessionBridgeFilter}). 실제 HTTP 요청에는 아무 일도 하지
   * 않는다.
   */
  @Bean
  MockSessionBridgeFilter mockSessionBridgeFilter(
      ObjectProvider<SessionRepository<Session>> sessionRepository,
      ObjectProvider<CookieSerializer> cookieSerializer) {
    return new MockSessionBridgeFilter(sessionRepository, cookieSerializer);
  }

  /** 어드민 컨테이너 위의 다른 논리 DB로 가는 JDBC URL. 호스트·포트는 같고 DB 이름만 갈린다. */
  public static String jdbcUrlOf(String database) {
    return POSTGRES.getJdbcUrl().replace("/" + ADMIN_DATABASE, "/" + database);
  }

  private static void createDatabase(String database) {
    execute(POSTGRES.getJdbcUrl(), "CREATE DATABASE " + database);
  }

  /** 형제 레포의 디렉터리를 짚는다. 없으면 <strong>시끄럽게 실패</strong>한다 — 규약과 문구는 {@link SiblingRepos}. */
  private static Path siblingRepoDirectory(String relativePath) {
    return SiblingRepos.directory(relativePath);
  }

  /** 원본 파일 하나를 그대로 실행한다. */
  private static void applySqlFile(String database, Path script) {
    try {
      execute(jdbcUrlOf(database), Files.readString(script));
    } catch (IOException e) {
      throw new UncheckedIOException("%s 를 읽지 못했다".formatted(script), e);
    }
  }

  /** {@code V1__…} {@code V2__…}를 버전 번호 순서대로 실행한다(Flyway 없음 = 이력 테이블 없음). */
  private static void applySqlFiles(String database, Path directory) {
    applySqlFiles(database, directory, Long.MAX_VALUE, null);
  }

  /**
   * 번호 순서대로 실행하되, {@code insertedVersion} 자리에서 {@code insertedSql}을 한 번 끼워 실행한다.
   *
   * <p>그 번호보다 큰 첫 원본보다 먼저 돈다 — 원본이 그 번호까지밖에 없으면 마지막에 돈다. {@code insertedSql}이 {@code null}이면 끼우지
   * 않는다.
   */
  private static void applySqlFiles(
      String database, Path directory, long insertedVersion, String insertedSql) {
    List<Path> scripts;
    try (Stream<Path> files = Files.list(directory)) {
      scripts =
          files
              .filter(path -> path.toString().endsWith(".sql"))
              .sorted(
                  Comparator.comparingLong(TestcontainersConfiguration::migrationVersionOf)
                      .thenComparing(path -> path.getFileName().toString()))
              .toList();
    } catch (IOException e) {
      throw new UncheckedIOException("%s 를 읽지 못했다".formatted(directory), e);
    }
    if (scripts.isEmpty()) {
      throw new IllegalStateException(
          "%s 에 .sql 이 0건이다 — 경로가 맞는지, 그 레포가 최신인지 확인하라.".formatted(directory));
    }
    boolean inserted = insertedSql == null;
    for (Path script : scripts) {
      if (!inserted && migrationVersionOf(script) > insertedVersion) {
        execute(jdbcUrlOf(database), insertedSql);
        inserted = true;
      }
      applySqlFile(database, script);
    }
    if (!inserted) {
      execute(jdbcUrlOf(database), insertedSql);
    }
  }

  /**
   * 파일명이 말하는 실행 순서. <strong>사전순 정렬은 순서가 아니다</strong> — {@code V10__}은 {@code V1__}보다도 앞에 선다(셋째 문자
   * {@code '0'} &lt; {@code '_'}). 소유 레포의 실행기(Flyway·순번 파일명)가 정한 것과 같은 숫자 순서로 세워야 두 자리 버전이 생겨도 의존
   * 객체보다 먼저 돌지 않는다. 번호가 없는 파일은 순서를 정할 수 없으므로 시끄럽게 실패한다.
   */
  private static long migrationVersionOf(Path script) {
    String name = script.getFileName().toString();
    Matcher matcher = MIGRATION_VERSION.matcher(name);
    if (!matcher.find()) {
      throw new IllegalStateException(
          "%s 의 마이그레이션 번호를 읽지 못했다 — V<번호>__ 또는 <번호>_ 로 시작해야 한다.".formatted(script));
    }
    return Long.parseLong(matcher.group(1));
  }

  private static void execute(String jdbcUrl, String sql) {
    try (Connection connection =
            DriverManager.getConnection(jdbcUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    } catch (SQLException e) {
      throw new IllegalStateException("SQL 실행 실패: %s".formatted(jdbcUrl), e);
    }
  }
}
