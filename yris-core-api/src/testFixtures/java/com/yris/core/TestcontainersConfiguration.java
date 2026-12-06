package com.yris.core;

import javax.sql.DataSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 전 테스트 계층이 공유하는 PostgreSQL·Redis 공급자.
 *
 * <p>테스트 DB는 계층을 가리지 않고 PostgreSQL 하나다(SD-5). 임베디드 DB는 클래스패스에 없으므로, 이 설정을 빠뜨린 테스트는 조용히 다른 엔진으로 폴백하지
 * 않고 부팅 실패로 드러난다.
 *
 * <p>Redis가 여기 함께 있는 이유는 <b>fail-open이 검증을 삼키기</b> 때문이다: RT 블랙리스트는 Redis 장애 시 통과시키므로(auth.md), 컨테이너
 * 없이 돌리면 "회전된 구 RT 재사용은 거부된다"(SPEC-FDH-28-auth-be 케이스 15)가 <b>검증 없이 초록</b>이 된다. CI에 서비스 선언을 두지 않는
 * 것도 PostgreSQL과 같은 이유다 — 테스트가 자기 의존을 직접 들고 다닌다.
 *
 * <p>컨테이너는 {@code static final} 싱글턴이라 JVM당 1개다 — Spring 테스트 컨텍스트가 늘어도 컨테이너 수는 늘지 않는다.
 * Testcontainers reuse는 {@code ~/.testcontainers.properties} 옵트인이 필요해 CI에서 동작하지 않으므로 정본 구성이 아니다(로컬
 * 개발자의 선택 최적화로만 허용).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

  /**
   * 논리 DB 이름은 D-37 1항의 {@code yris_core}를 따른다.
   *
   * <p>접속 상한을 기본 100에서 올린다. 테스트 컨텍스트마다 커넥션 풀(기본 10)이 따로 차므로, 설정이 다른 컨텍스트가 열 개를 넘으면 기본 상한에 닿는다. 닿으면
   * 그 컨텍스트가 부팅에 실패하고, 실패한 컨텍스트를 닫으면서 이 공용 컨테이너까지 멈춰 뒤따르는 통합 테스트가 전부 접속 거부로 깨진다(실측). {@code
   * fsync=off}는 이 클래스의 기본 명령이라 덮어쓰면서 그대로 둔다.
   */
  private static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))
          .withDatabaseName("yris_core")
          .withUsername("yris")
          .withPassword("yris")
          .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=200");

  /** RT 블랙리스트 전용(auth.md — 재발급 경로 한정). 6379는 Boot가 접속 정보를 매핑하는 기준 포트다. */
  private static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  static {
    POSTGRES.start();
    REDIS.start();
  }

  @Bean
  @ServiceConnection
  PostgreSQLContainer postgresContainer() {
    return POSTGRES;
  }

  @Bean
  @ServiceConnection("redis")
  GenericContainer<?> redisContainer() {
    return REDIS;
  }

  /**
   * 정리 헬퍼는 이 설정을 {@code @Import}한 테스트 컨텍스트에만 붙인다.
   *
   * <p>{@code @Component}로 두면 {@code com.yris.core} 컴포넌트 스캔에 걸려, testFixtures가 test 런타임 클래스패스인
   * {@code ./gradlew bootTestRun}(로컬 실행) 컨텍스트에도 "전 테이블 TRUNCATE" 빈이 올라간다. 테스트 수단은 테스트 컨텍스트에만 있어야
   * 한다.
   */
  @Bean
  DatabaseCleaner databaseCleaner(DataSource dataSource) {
    return new DatabaseCleaner(new JdbcTemplate(dataSource));
  }
}
