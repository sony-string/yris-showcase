package com.yris.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.testsupport.PostgresSpringBootTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * be-setup이 세운 기반이 실제로 부팅·동작하는지 확인한다(케이스 1·3·4·6·19·20b + SD-5 통합 계층분).
 *
 * <p>케이스 4·6·20b는 <strong>FDH-99가 첫 마이그레이션을 넣으면서 개정</strong>됐다. 종전 문면("적용 0건"·"도메인 테이블 0개"·"테이블
 * 0개에서 no-op")은 스키마가 비어 있던 시점의 표현이었고, 지키려던 불변식은 그대로다 — <em>스키마 권위는 Flyway 단독이고 {@code ddl-auto}는
 * 아무것도 만들지 않는다</em>. 개정은 그 불변식을 스키마가 생긴 뒤에도 관측 가능한 형태로 옮긴 것이다.
 *
 * <p>자산 base는 이 앱의 필수 배포 설정이라(부재 시 부팅 실패) 컨텍스트를 띄우는 테스트가 값을 공급해야 한다.
 */
@PostgresSpringBootTest
@TestPropertySource(properties = "yris.asset.base-url=https://cdn.test.example")
class YrisCoreApplicationTests {

  @Autowired private Environment environment;
  @Autowired private DataSource dataSource;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private MeterRegistry meterRegistry;
  @Autowired private DatabaseCleaner databaseCleaner;

  @Test
  @DisplayName("케이스 1 — YrisCoreApplication으로 컨텍스트가 로드되고 앱 이름이 yris-core-api다")
  void contextLoads() {
    assertThat(environment.getProperty("spring.application.name")).isEqualTo("yris-core-api");
  }

  @Test
  @DisplayName("케이스 3 — OSIV는 off다")
  void openInViewIsOff() {
    assertThat(environment.getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
  }

  @Test
  // 케이스 7은 슬라이스 계층(@DataJpaTest) 몫이다 — SliceDatabaseTest가 진다.
  // 여기는 같은 보증의 통합 계층 대응분이라 케이스 번호를 붙이지 않는다.
  @DisplayName("SD-5 — 통합 계층 datasource도 PostgreSQL이다(임베디드 대체 없음)")
  void datasourceIsPostgres() throws Exception {
    try (var connection = dataSource.getConnection()) {
      assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
      assertThat(connection.getCatalog()).isEqualTo("yris_core");
    }
  }

  /**
   * 케이스 4 — Flyway가 실제로 돌았는가.
   *
   * <p>이력 테이블의 존재만으로는 부족하다: Flyway가 켜져 있기만 하고 location이 어긋나면 "적용 0건"으로 조용히 통과한다. 그래서 적용 건수와 성공 여부를
   * 함께 본다.
   */
  @Test
  @DisplayName("케이스 4 — Flyway가 실제로 돌았다: 이력 테이블이 있고 적용분이 전부 성공이다")
  void flywayAppliedMigrationsSuccessfully() {
    Boolean historyTableExists =
        jdbcTemplate.queryForObject(
            """
            SELECT EXISTS (
              SELECT 1 FROM information_schema.tables
               WHERE table_schema = 'public' AND table_name = 'flyway_schema_history')
            """,
            Boolean.class);
    assertThat(historyTableExists).isTrue();

    Integer appliedCount =
        jdbcTemplate.queryForObject("SELECT count(*) FROM flyway_schema_history", Integer.class);
    assertThat(appliedCount).isPositive();

    Integer failedCount =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM flyway_schema_history WHERE success = false", Integer.class);
    assertThat(failedCount).isZero();
  }

  /**
   * 케이스 6 — 스키마 권위가 Flyway 단독인가.
   *
   * <p>{@code ddl-auto}가 살아 있으면 엔티티에서 파생된 테이블이 <strong>추가로</strong> 생긴다. 그래서 개수가 아니라
   * <strong>집합</strong>을 못박는다 — 마이그레이션이 만든 것 외에 아무것도 없어야 한다. 스키마가 자라면 이 목록도 함께 자라야 하고, 그 손질을 강제하는
   * 것이 이 단언의 값이다.
   */
  @Test
  @DisplayName("케이스 6 — ddl-auto가 스키마를 만들지 않는다(마이그레이션이 만든 테이블이 전부다)")
  void schemaAuthorityIsFlywayOnly() {
    List<String> tables =
        jdbcTemplate.queryForList(
            """
            SELECT table_name FROM information_schema.tables
             WHERE table_schema = 'public'
               AND table_type = 'BASE TABLE'
               AND table_name <> 'flyway_schema_history'
             ORDER BY table_name
            """,
            String.class);

    assertThat(tables)
        .as("마이그레이션에 없는 테이블이 생겼다 — ddl-auto가 되살아났는지 확인하라")
        .containsExactly(
            "anime",
            "anime_alias",
            "anime_block_layout",
            "anime_block_layout_item",
            "anime_like",
            "anime_like_daily_snapshot",
            "credential",
            "curation_item",
            "curation_published",
            "curation_release_event",
            "curation_section",
            "episode",
            "episode_block_override",
            "episode_block_override_item",
            "event_comment",
            "event_comment_report",
            "event_kurumi_comment",
            "event_kurumi_comment_report",
            "event_list_item",
            "guide_progress",
            "guide_publication",
            "guide_recent_view",
            "guide_request",
            "guide_view_tally",
            "inquiry",
            "inquiry_category",
            "main_banner",
            "main_banner_config",
            "main_banner_placement",
            "nickname_ai_review",
            "nickname_ai_trace",
            "notice_snackbar_config",
            "notify_subscription",
            "policy",
            "policy_document",
            "policy_version",
            "season",
            "signup_slack_notify_config",
            "translation",
            "trending_snapshot",
            "user_email",
            "user_policy_consent",
            "user_profiles",
            "users",
            "visitor_email");
  }

  @Test
  @DisplayName("케이스 19 — MeterRegistry가 주입된다(FDH-99 지표 등록의 전제)")
  void meterRegistryIsAvailable() {
    assertThat(meterRegistry).isNotNull();
    meterRegistry.counter("yris.besetup.probe").increment();
    assertThat(meterRegistry.get("yris.besetup.probe").counter().count()).isEqualTo(1.0);
  }

  /**
   * 커넥션 풀 게이지가 풀 이름 태그로 붙는가.
   *
   * <p>Datadog 대시보드·경보가 {@code pool:core}로 이 게이지를 찾는다. 풀 이름이 빠지면 Hikari가 번호 붙은 이름을 달아 기동은 그대로 성공하고
   * 그 조회만 비게 된다.
   */
  @Test
  @DisplayName("커넥션 풀 게이지가 pool=core 태그로 등록된다")
  void connectionPoolGaugesAreTaggedWithPoolName() {
    assertThat(meterRegistry.find("hikaricp.connections.active").tag("pool", "core").gauge())
        .isNotNull();
    assertThat(meterRegistry.find("hikaricp.connections.pending").tag("pool", "core").gauge())
        .isNotNull();
  }

  /**
   * 케이스 20b — 정리 헬퍼가 도메인 테이블만 비우는가.
   *
   * <p>{@code flyway_schema_history}까지 지우면 다음 컨텍스트가 마이그레이션을 다시 적용하려 들고, 이미 있는 객체 위에서 그 적용이 깨진다.
   */
  @Test
  @DisplayName("케이스 20b — 정리 헬퍼는 도메인 테이블을 비우고 Flyway 이력은 남긴다")
  void databaseCleanerKeepsFlywayHistory() {
    jdbcTemplate.update("INSERT INTO translation (ko_text, en_text) VALUES ('정리 대상', 'To clear')");

    databaseCleaner.clear();

    assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM translation", Integer.class))
        .isZero();
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history", Integer.class))
        .isPositive();
  }
}
