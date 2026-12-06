package com.yris.core.guide;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.testsupport.CapturedLogs;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.internal.sqlscript.DefaultSqlScriptExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * {@code V36}의 조건부 GRANT — {@code admin_api} 역할이 없는 DB에서는 건너뛰고, 있는 DB에서는 {@code
 * season.display_start_number} 칸 UPDATE를 준다(SPEC-FDH-371-api 케이스 3 · ARCH-FDH-371 §4).
 *
 * <p>역할은 클러스터 전역이라 같은 컨테이너에 <b>빈 DB 둘</b>을 만들어 하나는 역할 없이, 하나는 역할을 만든 뒤 처음부터 마이그레이션한다(선례 {@code
 * UserKindGrantMigrationIntegrationTest}). 끝나면 두 DB와 역할을 지운다.
 *
 * <p>공유 컨텍스트를 그대로 받으려고 인증 통합 지원을 상속한다 — 다른 애노테이션을 달면 앱이 한 번 더 부팅된다.
 */
class SeasonDisplayStartGrantMigrationIntegrationTest extends AuthIntegrationTestSupport {

  private static final String ROLE = "admin_api";
  private static final String WITHOUT_ROLE_DB = "fdh371_grant_without_role";
  private static final String WITH_ROLE_DB = "fdh371_grant_with_role";

  /** V36이 역할이 없을 때 남기는 NOTICE — Flyway가 {@code DB: } 머리를 붙여 INFO로 옮긴다. */
  private static final String SKIP_NOTICE = "DB: role admin_api 가 없어 시즌 시작 번호 GRANT 를 건너뛴다";

  @Autowired private DataSource dataSource;

  @BeforeEach
  void startClean() {
    dropDatabasesAndRole();
  }

  @AfterEach
  void dropDatabasesAndRole() {
    jdbcTemplate.execute("DROP DATABASE IF EXISTS %s WITH (FORCE)".formatted(WITHOUT_ROLE_DB));
    jdbcTemplate.execute("DROP DATABASE IF EXISTS %s WITH (FORCE)".formatted(WITH_ROLE_DB));
    jdbcTemplate.execute("DROP ROLE IF EXISTS " + ROLE);
  }

  @Test
  @DisplayName("FDH-371 케이스 3 ① — 역할이 없으면 NOTICE를 남기고 GRANT를 건너뛰어 마이그레이션이 성공한다")
  void skipsGrantWithoutRole() throws SQLException {
    jdbcTemplate.execute("CREATE DATABASE " + WITHOUT_ROLE_DB);

    try (CapturedLogs logs = CapturedLogs.of(DefaultSqlScriptExecutor.class)) {
      migrate(WITHOUT_ROLE_DB);

      assertThat(logs.infos()).contains(SKIP_NOTICE);
    }
  }

  @Test
  @DisplayName("FDH-371 케이스 3 ② — 역할이 있으면 season.display_start_number 칸 UPDATE가 있다")
  void grantsColumnUpdateWithRole() throws SQLException {
    jdbcTemplate.execute("CREATE ROLE %s NOLOGIN".formatted(ROLE));
    jdbcTemplate.execute("CREATE DATABASE " + WITH_ROLE_DB);
    migrate(WITH_ROLE_DB);

    assertThat(columnPrivilege(WITH_ROLE_DB, "display_start_number", "UPDATE")).isTrue();
    assertThat(columnPrivilege(WITH_ROLE_DB, "season_number", "UPDATE"))
        .as("다른 칸에는 주지 않는다")
        .isFalse();
  }

  private void migrate(String database) throws SQLException {
    SingleConnectionDataSource target = dataSourceOf(database);
    try {
      Flyway.configure().dataSource(target).locations("classpath:db/migration").load().migrate();
    } finally {
      target.destroy();
    }
  }

  private boolean columnPrivilege(String database, String column, String privilege)
      throws SQLException {
    SingleConnectionDataSource target = dataSourceOf(database);
    try {
      return Boolean.TRUE.equals(
          new JdbcTemplate(target)
              .queryForObject(
                  "SELECT has_column_privilege(?, 'season', ?, ?)",
                  Boolean.class,
                  ROLE,
                  column,
                  privilege));
    } finally {
      target.destroy();
    }
  }

  /** 같은 컨테이너의 다른 DB로 가는 연결 하나 — 공용 풀을 쓰지 않는다(접속 수를 늘리지 않는다). */
  private SingleConnectionDataSource dataSourceOf(String database) throws SQLException {
    HikariDataSource shared = dataSource.unwrap(HikariDataSource.class);
    String url = shared.getJdbcUrl().replaceFirst("/yris_core(?=$|\\?)", "/" + database);
    return new SingleConnectionDataSource(url, shared.getUsername(), shared.getPassword(), true);
  }
}
