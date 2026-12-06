package com.yris.core.anime;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 검색 정규화의 환경 게이트 — 이걸 먼저 확인하지 않으면 매칭 테스트 전부가 거짓 통과할 수 있다.
 *
 * <p>{@code lower()}·POSIX 문자 클래스는 DB의 LC_CTYPE에 종속하고 {@code normalize()}는 UTF-8이 아닌 서버 인코딩에서 에러를
 * 던진다 — C 로케일이면 테스트 전량 통과 + 운영 검색 조용히 0건이 난다. 운영(RDS) 환경의 동일성 확인은 별도 운영 절차 몫이다.
 */
@AnimeIntegrationTest
class PostgresEnvironmentGateIT {

  @Autowired private DataSource dataSource;

  @Test
  @DisplayName("PostgreSQL 메이저가 13 이상이다 — normalize() 내장 최소 버전")
  void postgresIsAtLeast13() {
    int versionNum =
        Integer.parseInt(
            JdbcClient.create(dataSource)
                .sql("SHOW server_version_num")
                .query(String.class)
                .single());
    assertThat(versionNum).isGreaterThanOrEqualTo(130000);
  }

  @Test
  @DisplayName("서버 인코딩이 UTF-8이다")
  void serverEncodingIsUtf8() {
    assertThat(
            JdbcClient.create(dataSource).sql("SHOW server_encoding").query(String.class).single())
        .isEqualTo("UTF8");
  }

  @Test
  @DisplayName("LC_CTYPE이 C·POSIX가 아니다 — 비ASCII 케이스폴딩·구두점 분류의 전제")
  void lcCtypeIsNotC() {
    String ctype =
        JdbcClient.create(dataSource)
            .sql("SELECT datctype FROM pg_database WHERE datname = current_database()")
            .query(String.class)
            .single();
    assertThat(ctype).isNotIn("C", "POSIX");
  }
}
