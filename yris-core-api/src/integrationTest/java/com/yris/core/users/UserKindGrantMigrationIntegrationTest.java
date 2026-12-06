package com.yris.core.users;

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
 * {@code V29}의 조건부 GRANT — {@code admin_api} 역할이 없는 DB에서는 건너뛰고(로컬·테스트), 있는 DB에서는 {@code users}에
 * SELECT·INSERT·UPDATE, {@code user_profiles}에 SELECT·INSERT만 준다(SPEC-FDH-336-core-be 케이스 22·23 ·
 * ARCH-FDH-336 §3 인프라 「운영 확인」).
 *
 * <p>역할은 클러스터 전역이라 같은 DB에서 앞뒤를 보면 둘이 섞인다. 그래서 같은 컨테이너에 <b>빈 DB 둘</b>을 만들어 하나는 역할 없이, 하나는 역할을 만든 뒤
 * 처음부터 마이그레이션한다. 끝나면 두 DB와 역할을 지운다 — 공용 DB({@code yris_core})는 역할 없이 이미 마이그레이션돼 권한이 남지 않는다.
 *
 * <p>가입 플로를 쓰지 않지만 공유 컨텍스트를 그대로 받으려고 인증 통합 지원을 상속한다 — 여기만 다른 애노테이션을 달면 앱이 한 번 더 부팅된다.
 */
class UserKindGrantMigrationIntegrationTest extends AuthIntegrationTestSupport {

  private static final String ROLE = "admin_api";
  private static final String WITHOUT_ROLE_DB = "fdh339_grant_without_role";
  private static final String WITH_ROLE_DB = "fdh339_grant_with_role";

  /** V29가 역할이 없을 때 남기는 NOTICE — Flyway가 {@code DB: } 머리를 붙여 INFO로 옮긴다. */
  private static final String SKIP_NOTICE = "DB: role admin_api 가 없어 시스템 계정 표 GRANT 를 건너뛴다";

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
  @DisplayName("FDH-339 케이스 22 — 역할이 없으면 NOTICE를 남기고 GRANT를 건너뛰어 마이그레이션이 성공하고 users.kind가 있다")
  void skipsGrantWithoutRole() throws SQLException {
    jdbcTemplate.execute("CREATE DATABASE " + WITHOUT_ROLE_DB);

    try (CapturedLogs logs = CapturedLogs.of(DefaultSqlScriptExecutor.class)) {
      migrate(WITHOUT_ROLE_DB);

      assertThat(logs.infos()).contains(SKIP_NOTICE);
    }
    assertThat(kindColumnExists(WITHOUT_ROLE_DB)).isTrue();
  }

  @Test
  @DisplayName(
      "FDH-339 케이스 23 — 역할이 있으면 users SELECT·INSERT·UPDATE와 user_profiles SELECT·INSERT만 있고 두 표 DELETE는 없다")
  void grantsOnlyListedPrivilegesWithRole() throws SQLException {
    jdbcTemplate.execute("CREATE ROLE %s NOLOGIN".formatted(ROLE));
    jdbcTemplate.execute("CREATE DATABASE " + WITH_ROLE_DB);
    migrate(WITH_ROLE_DB);

    assertThat(privilege(WITH_ROLE_DB, "users", "SELECT")).isTrue();
    assertThat(privilege(WITH_ROLE_DB, "users", "INSERT")).isTrue();
    assertThat(privilege(WITH_ROLE_DB, "users", "UPDATE")).isTrue();
    assertThat(privilege(WITH_ROLE_DB, "user_profiles", "SELECT")).isTrue();
    assertThat(privilege(WITH_ROLE_DB, "user_profiles", "INSERT")).isTrue();
    assertThat(privilege(WITH_ROLE_DB, "users", "DELETE")).isFalse();
    assertThat(privilege(WITH_ROLE_DB, "user_profiles", "DELETE")).isFalse();
  }

  private void migrate(String database) throws SQLException {
    SingleConnectionDataSource target = dataSourceOf(database);
    try {
      Flyway.configure().dataSource(target).locations("classpath:db/migration").load().migrate();
    } finally {
      target.destroy();
    }
  }

  private boolean kindColumnExists(String database) throws SQLException {
    SingleConnectionDataSource target = dataSourceOf(database);
    try {
      return Boolean.TRUE.equals(
          new JdbcTemplate(target)
              .queryForObject(
                  """
                  SELECT EXISTS (SELECT FROM information_schema.columns
                                  WHERE table_name = 'users' AND column_name = 'kind')
                  """,
                  Boolean.class));
    } finally {
      target.destroy();
    }
  }

  private boolean privilege(String database, String table, String privilege) throws SQLException {
    SingleConnectionDataSource target = dataSourceOf(database);
    try {
      return Boolean.TRUE.equals(
          new JdbcTemplate(target)
              .queryForObject(
                  "SELECT has_table_privilege(?, ?, ?)", Boolean.class, ROLE, table, privilege));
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
