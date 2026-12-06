package com.yris.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 셋업이 세운 기반이 실제로 부팅·동작하는지 확인한다.
 *
 * <p>단언은 개별 기능이 아니라 <strong>배선이 켜져 있는가</strong>를 본다 — datasource·Flyway·{@code ddl-auto}·정리 헬퍼.
 * 스키마가 자라면 {@code schemaAuthorityIsFlywayOnly}의 테이블 목록도 함께 자라야 한다: 그 목록이 실제 스키마보다 뒤처지면 {@code
 * ddl-auto} 재발을 못 잡는다.
 */
@PostgresSpringBootTest
class YrisAdminApplicationTests {

  @Autowired private Environment environment;
  @Autowired private DataSource dataSource;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private DatabaseCleaner databaseCleaner;

  @Test
  @DisplayName("YrisAdminApplication으로 컨텍스트가 로드되고 앱 이름이 yris-admin-api다")
  void contextLoads() {
    assertThat(environment.getProperty("spring.application.name")).isEqualTo("yris-admin-api");
  }

  @Test
  @DisplayName("OSIV는 off다")
  void openInViewIsOff() {
    assertThat(environment.getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
  }

  @Test
  @DisplayName("통합 계층 datasource도 PostgreSQL이다(임베디드 대체 없음)")
  void datasourceIsPostgres() throws Exception {
    try (var connection = dataSource.getConnection()) {
      assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
      assertThat(connection.getCatalog()).isEqualTo("yris_admin");
    }
  }

  /**
   * Flyway가 실제로 돌았는가.
   *
   * <p>마이그레이션 파일이 0개여도 이력 테이블 자체는 Flyway가 만든다 — 그 존재가 "Flyway가 켜졌고 location을 실제로 읽었다"의 증명이다. 경로가
   * 틀렸다면 {@code fail-on-missing-locations: true} 때문에 여기까지 오지 못하고 부팅이 깨진다.
   */
  @Test
  @DisplayName("Flyway가 실제로 돌았다: 이력 테이블이 있고 실패한 적용분이 없다")
  void flywayRan() {
    Boolean historyTableExists =
        jdbcTemplate.queryForObject(
            """
            SELECT EXISTS (
              SELECT 1 FROM information_schema.tables
               WHERE table_schema = 'public' AND table_name = 'flyway_schema_history')
            """,
            Boolean.class);
    assertThat(historyTableExists).isTrue();

    Integer failedCount =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM flyway_schema_history WHERE success = false", Integer.class);
    assertThat(failedCount).isZero();
  }

  /**
   * 스키마 권위가 Flyway 단독인가.
   *
   * <p>{@code ddl-auto}가 살아 있으면 엔티티에서 파생된 테이블이 함께 생긴다. 그래서 목록을 <em>비어 있음</em>이 아니라 마이그레이션이 만든 것과
   * 정확히 일치하는지로 본다 — 스키마가 자라면 이 목록도 함께 자란다.
   */
  @Test
  @DisplayName("ddl-auto가 스키마를 만들지 않는다(마이그레이션이 만든 테이블이 전부다)")
  void schemaAuthorityIsFlywayOnly() {
    assertThat(domainTables())
        .as("마이그레이션에 없는 테이블이 생겼다 — ddl-auto가 되살아났는지 확인하라")
        .containsExactly(
            "admin_account", "admin_audit_log", "cowatch_schedule_dispatch", "policy_draft");
  }

  /**
   * 정리 헬퍼가 테이블을 비우되 지우지는 않는가.
   *
   * <p>TRUNCATE는 행만 걷어 내고 테이블은 남긴다. {@code flyway_schema_history}는 제외 대상이라 함께 살아남는다 — 지우면 다음 컨텍스트가
   * 마이그레이션을 다시 적용하려 든다.
   */
  @Test
  @DisplayName("정리 헬퍼는 테이블을 남긴 채 비우고 Flyway 이력도 남긴다")
  void databaseCleanerKeepsSchemaAndHistory() {
    databaseCleaner.clear();

    assertThat(domainTables())
        .containsExactly(
            "admin_account", "admin_audit_log", "cowatch_schedule_dispatch", "policy_draft");
    assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM admin_account", Long.class))
        .isZero();
    Boolean historyTableExists =
        jdbcTemplate.queryForObject(
            """
            SELECT EXISTS (
              SELECT 1 FROM information_schema.tables
               WHERE table_schema = 'public' AND table_name = 'flyway_schema_history')
            """,
            Boolean.class);
    assertThat(historyTableExists).isTrue();
  }

  private List<String> domainTables() {
    return jdbcTemplate.queryForList(
        """
        SELECT table_name FROM information_schema.tables
         WHERE table_schema = 'public'
           AND table_type = 'BASE TABLE'
           AND table_name <> 'flyway_schema_history'
         ORDER BY table_name
        """,
        String.class);
  }
}
