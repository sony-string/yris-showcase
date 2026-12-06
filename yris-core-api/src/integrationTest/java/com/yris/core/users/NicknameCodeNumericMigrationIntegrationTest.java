package com.yris.core.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.support.AuthIntegrationTestSupport;
import db.migration.V21__nickname_code_numeric;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.IntSupplier;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.Configuration;
import org.flywaydb.core.api.migration.Context;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;

/**
 * {@code V21} — 전 행의 식별 코드를 난수 6자리로 다시 뽑고 컬럼을 {@code BIGINT}로 바꾼다.
 *
 * <p>형제 마이그레이션 테스트와 같은 방식이다: 같은 컨테이너에 <b>전용 스키마</b>를 만들어 앞 버전까지만 올린 뒤 옛 모양의 행을 심고 이 판을 돌린다.
 *
 * <p>충돌과 재시도 상한은 난수를 고정해야만 재현되므로, 그 둘은 Flyway에 맡기지 않고 마이그레이션 객체를 직접 만들어 돌린다.
 */
class NicknameCodeNumericMigrationIntegrationTest extends AuthIntegrationTestSupport {

  private static final String SCHEMA = "fdh247_code_numeric";
  private static final String PROFILES = SCHEMA + ".user_profiles";

  private static final MigrationVersion BEFORE = MigrationVersion.fromVersion("20");
  private static final MigrationVersion TARGET = MigrationVersion.fromVersion("21");

  private static final String ROLLBACK_SCRIPT = "db/rollback/V21__rollback.sql";

  /** 유일성 단위 {@code (nickname, nickname_code)}의 인덱스 — 타입을 바꿔도 남아야 한다. */
  private static final String UNIQUE_INDEX = "uk_user_profile_nickname";

  @Autowired private DataSource dataSource;

  @BeforeEach
  void migrateToPreviousVersion() {
    dropSchema();
    flywayTo(BEFORE).migrate();
  }

  @AfterEach
  void dropSchema() {
    jdbcTemplate.execute("drop schema if exists %s cascade".formatted(SCHEMA));
  }

  @Nested
  @DisplayName("적용")
  class Apply {

    @Test
    @DisplayName("옛 코드를 전부 새 난수로 덮고 컬럼을 BIGINT로 바꾼다")
    void reissuesEveryCodeAndChangesType() {
      profile("조용한고양이", "KR1233");
      profile("밝은여우", "KR184233");
      profile("느긋한너구리", "ZZ000001");

      flywayTo(TARGET).migrate();

      assertThat(codeColumnType()).isEqualTo("bigint");
      // 접두만 떼는 구현이었다면 옛 값의 숫자 부분이 그대로 남는다.
      assertThat(numericCodes())
          .hasSize(3)
          .allSatisfy(code -> assertThat(code).isBetween(0L, 999_999L))
          .doesNotContain(1233L, 184_233L, 1L);

      assertThat(nullableColumns()).isEmpty();
      assertThat(indexNames()).contains(UNIQUE_INDEX);
    }

    @Test
    @DisplayName("같은 닉네임 안에서 코드가 겹치면 다시 뽑는다")
    void retriesWithinTheSameNickname() throws Exception {
      profile("조용한고양이", "KR1233");
      profile("조용한고양이", "JP1233");
      profile("조용한고양이", "ZZ000001");

      // 접두를 떼는 순간 겹치는 상황 그대로다 — 두 번째 행이 첫 행과 같은 값을 뽑는다.
      runMigration(fixedCodes(111_111, 111_111, 222_222, 333_333));

      assertThat(numericCodes()).containsExactly(111_111L, 222_222L, 333_333L);
    }
  }

  @Nested
  @DisplayName("되돌림")
  class Rollback {

    @Test
    @DisplayName("재시도 상한을 넘기면 값도 타입도 이전 상태로 남는다")
    void restoresEverythingOnFailure() throws Exception {
      profile("조용한고양이", "KR1233");
      profile("조용한고양이", "JP1233");

      assertThatThrownBy(() -> runMigration(fixedCodes(111_111)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("조용한고양이");

      assertThat(codeColumnType()).isEqualTo("character varying");
      assertThat(textCodes()).containsExactly("KR1233", "JP1233");
    }

    @Test
    @DisplayName("되돌림 SQL은 타입만 되돌리고 새로 뽑은 값은 남긴다")
    void restoresOnlyTheColumnType() throws Exception {
      profile("조용한고양이", "KR1233");
      runMigration(fixedCodes(123));

      runRollbackScript();

      assertThat(codeColumnType()).isEqualTo("character varying");
      assertThat(codeColumnLength()).isEqualTo(8);
      // 0 채움 문자열로 돌아오지만 국가 접두가 붙은 옛 코드는 복원되지 않는다.
      assertThat(textCodes()).containsExactly("000123");
    }
  }

  private Flyway flywayTo(MigrationVersion version) {
    return Flyway.configure()
        .dataSource(dataSource)
        .schemas(SCHEMA)
        .defaultSchema(SCHEMA)
        .locations("classpath:db/migration")
        .target(version)
        .load();
  }

  /**
   * 난수를 고정한 마이그레이션을 전용 스키마에 직접 돌린다.
   *
   * <p>Flyway에 맡기면 인스턴스를 저쪽이 만들어 스텁을 끼울 자리가 없다. 트랜잭션도 직접 잡는다 — "실패하면 전부 되돌아간다"가 검증 대상이라 커밋 경계가 보여야
   * 한다.
   *
   * <p>마이그레이션 SQL이 테이블을 스키마 없이 부르므로 {@code search_path}로 전용 스키마를 가리키되 <b>{@code SET LOCAL}</b>을 쓴다.
   * 연결은 풀에서 빌려 온 것이라, 트랜잭션 밖으로 살아남는 설정을 걸면 뒤이어 그 연결을 받은 테스트가 이미 지워진 스키마를 바라본다.
   */
  private void runMigration(IntSupplier random) throws Exception {
    try (Connection connection = dataSource.getConnection()) {
      connection.setAutoCommit(false);
      try (Statement statement = connection.createStatement()) {
        statement.execute("set local search_path to %s".formatted(SCHEMA));
      }
      try {
        new V21__nickname_code_numeric(random).migrate(contextOf(connection));
        connection.commit();
      } catch (Exception failure) {
        connection.rollback();
        throw failure;
      }
    }
  }

  private static Context contextOf(Connection connection) {
    return new Context() {
      @Override
      public Configuration getConfiguration() {
        return null;
      }

      @Override
      public Connection getConnection() {
        return connection;
      }
    };
  }

  /** 정해진 값을 차례로 내주고 다 쓰면 마지막 값을 되풀이한다 — 상한 초과를 만드는 재료다. */
  private static IntSupplier fixedCodes(int... codes) {
    int[] cursor = {0};
    return () -> codes[Math.min(cursor[0]++, codes.length - 1)];
  }

  /**
   * 되돌림 SQL을 전용 스키마에 돌린다.
   *
   * <p>파일은 운영에서 손으로 돌리는 것이라 테이블 이름이 스키마 없이 적혀 있다 — 여기서만 스키마를 붙인다. 주석을 먼저 걷어 내는 것은 설명문에 등장하는 테이블
   * 이름까지 바꾸지 않기 위해서다.
   */
  private void runRollbackScript() {
    String body =
        readRollbackScript()
            .lines()
            .filter(line -> !line.trim().startsWith("--"))
            .reduce("", (left, right) -> left + "\n" + right);
    Arrays.stream(body.split(";"))
        .map(String::trim)
        .filter(statement -> !statement.isEmpty())
        .forEach(statement -> jdbcTemplate.execute(statement.replace("user_profiles", PROFILES)));
  }

  private String readRollbackScript() {
    try {
      return new String(
          new ClassPathResource(ROLLBACK_SCRIPT).getInputStream().readAllBytes(),
          StandardCharsets.UTF_8);
    } catch (IOException missingScript) {
      throw new IllegalStateException("되돌림 SQL을 읽지 못했습니다: %s".formatted(ROLLBACK_SCRIPT));
    }
  }

  private void profile(String nickname, String code) {
    long userId =
        jdbcTemplate.queryForObject(
            """
            insert into %s.users (uid, name, created_at, updated_at)
            values (?, '기존회원', now(), now()) returning id
            """
                .formatted(SCHEMA),
            Long.class,
            UUID.randomUUID());
    jdbcTemplate.update(
        """
        insert into %s
            (user_id, birth_date, nickname, nickname_code, gender, country_code,
             created_at, updated_at)
        values (?, ?, ?, ?, 'OTHER', 'KR', now(), now())
        """
            .formatted(PROFILES),
        userId,
        LocalDate.of(2001, 4, 16),
        nickname,
        code);
  }

  private List<Long> numericCodes() {
    return jdbcTemplate.queryForList(
        "select nickname_code from %s order by id".formatted(PROFILES), Long.class);
  }

  private List<String> textCodes() {
    return jdbcTemplate.queryForList(
        "select nickname_code from %s order by id".formatted(PROFILES), String.class);
  }

  private String codeColumnType() {
    return jdbcTemplate.queryForObject(codeColumnQuery("data_type"), String.class, SCHEMA);
  }

  private int codeColumnLength() {
    return jdbcTemplate.queryForObject(
        codeColumnQuery("character_maximum_length"), Integer.class, SCHEMA);
  }

  private static String codeColumnQuery(String column) {
    return """
        select %s from information_schema.columns
         where table_schema = ? and table_name = 'user_profiles' and column_name = 'nickname_code'
        """
        .formatted(column);
  }

  /** 두 칸 중 아직 NULL을 받는 칸 — 타입을 바꾸며 제약이 풀리지 않았는지의 증거다. */
  private List<String> nullableColumns() {
    return jdbcTemplate.queryForList(
        """
        select column_name from information_schema.columns
         where table_schema = ? and table_name = 'user_profiles'
           and column_name in ('nickname', 'nickname_code') and is_nullable = 'YES'
        """,
        String.class,
        SCHEMA);
  }

  private List<String> indexNames() {
    return jdbcTemplate.queryForList(
        "select indexname from pg_indexes where schemaname = ? and tablename = 'user_profiles'",
        String.class,
        SCHEMA);
  }
}
