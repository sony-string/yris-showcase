package com.yris.cowatch;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/** 스캐폴딩 기반이 실제 부팅·동작하는지 확인한다. */
@PostgresSpringBootTest
class YrisCowatchApplicationTests {

  @Autowired private Environment environment;
  @Autowired private DataSource dataSource;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private DatabaseCleaner databaseCleaner;

  @Test
  @DisplayName("YrisCowatchApplication으로 컨텍스트가 로드되고 앱 이름이 yris-cowatch-api다")
  void contextLoads() {
    assertThat(environment.getProperty("spring.application.name")).isEqualTo("yris-cowatch-api");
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
      assertThat(connection.getCatalog()).isEqualTo("yris_cowatch");
    }
  }

  /** 정리 대상 테이블을 테스트가 직접 만든다 — 도메인 표에 기대면 그 도메인의 마이그레이션이 바뀔 때 이 검사가 함께 흔들린다. 컨테이너를 공유하므로 끝나면 지운다. */
  @Test
  @DisplayName("정리 헬퍼는 public 스키마의 테이블을 비운다")
  void databaseCleanerClearsTables() {
    jdbcTemplate.execute("CREATE TABLE cleaner_probe (id BIGINT)");
    try {
      jdbcTemplate.update("INSERT INTO cleaner_probe (id) VALUES (1)");

      databaseCleaner.clear();

      assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM cleaner_probe", Integer.class))
          .isZero();
    } finally {
      jdbcTemplate.execute("DROP TABLE cleaner_probe");
    }
  }
}
