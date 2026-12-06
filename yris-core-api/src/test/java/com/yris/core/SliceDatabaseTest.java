package com.yris.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.testsupport.PostgresDataJpaTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 케이스 7 — 슬라이스 계층도 PostgreSQL에 붙는다.
 *
 * <p>슬라이스가 컨테이너를 받는 유일한 경로는 {@code @Import(TestcontainersConfiguration.class)}다. 이걸 빠뜨리면
 * datasource가 아예 구성되지 않고 {@code DataSourceAutoConfiguration}이 임베디드 DB 폴백으로 내려간다 — 클래스패스에 임베디드 DB가
 * 없으므로 거기서 부팅이 깨진다(실측: "Failed to configure a DataSource ... embedded datasource could not be
 * configured"). H2를 클래스패스에서 뺀 것이 그 시끄러운 실패를 만드는 장치다. H2가 남아 있으면 같은 실수가 인메모리 H2 위에서 조용히 초록으로 통과한다.
 */
@PostgresDataJpaTest
class SliceDatabaseTest {

  @Autowired private DataSource dataSource;

  @Test
  @DisplayName("슬라이스 테스트의 datasource는 PostgreSQL이다")
  void sliceRunsOnPostgres() throws Exception {
    try (var connection = dataSource.getConnection()) {
      assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
      assertThat(connection.getCatalog()).isEqualTo("yris_core");
    }
  }
}
