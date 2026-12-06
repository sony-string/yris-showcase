package com.yris.core.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.AuthIntegrationTestSupport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;

/**
 * {@code V22} — {@code user_profiles.language} 컬럼을 지운다 (SPEC-FDH-209-api 케이스 34 · SD-3).
 *
 * <p>형제 마이그레이션 테스트와 같은 방식이다: 같은 컨테이너에 <b>전용 스키마</b>를 만들어 앞 버전까지만 올린 뒤 옛 모양의 행을 심고 이 판을 돌린다.
 *
 * <p>검증 대상은 "지운 것"보다 <b>"안 지운 것"</b>이다 — 컬럼 하나를 지우는 문장이 다른 컬럼·행을 건드리지 않았다는 것을 적용 전후 대조로 본다.
 */
class ProfileLanguageDropMigrationIntegrationTest extends AuthIntegrationTestSupport {

  private static final String SCHEMA = "fdh250_drop_language";
  private static final String PROFILES = SCHEMA + ".user_profiles";

  private static final MigrationVersion BEFORE = MigrationVersion.fromVersion("21");
  private static final MigrationVersion TARGET = MigrationVersion.fromVersion("22");

  private static final String ROLLBACK_SCRIPT = "db/rollback/V22__rollback.sql";

  private static final String LANGUAGE = "language";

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
    @DisplayName("language 컬럼만 사라지고 다른 컬럼과 행은 그대로다")
    void dropsOnlyTheLanguageColumn() {
      profile("조용한고양이", 1233L, "KO");
      profile("밝은여우", 184_233L, null);
      List<String> columnsBefore = columns();
      List<Map<String, Object>> rowsBefore = rowsWithoutLanguage();

      flywayTo(TARGET).migrate();

      assertThat(columnsBefore).contains(LANGUAGE);
      assertThat(columns())
          .doesNotContain(LANGUAGE)
          .containsExactlyElementsOf(
              columnsBefore.stream().filter(column -> !column.equals(LANGUAGE)).toList());
      assertThat(rows()).isEqualTo(rowsBefore);
    }
  }

  @Nested
  @DisplayName("되돌림")
  class Rollback {

    @Test
    @DisplayName("되돌림 SQL은 VARCHAR(2) 컬럼만 되살리고 지워진 값은 복원하지 않는다")
    void restoresOnlyTheColumn() {
      profile("조용한고양이", 1233L, "KO");
      flywayTo(TARGET).migrate();
      List<Map<String, Object>> rowsBefore = rows();

      runRollbackScript();

      assertThat(columns()).contains(LANGUAGE);
      assertThat(languageColumn("data_type", String.class)).isEqualTo("character varying");
      assertThat(languageColumn("character_maximum_length", Integer.class)).isEqualTo(2);
      // 옛 값은 V22가 컬럼째 지웠다 — 되살린 칸은 비어 있고 구 코드는 이를 "저장된 언어 없음"으로 읽는다.
      assertThat(jdbcTemplate.queryForList("select language from " + PROFILES, String.class))
          .containsOnlyNulls();
      assertThat(rowsWithoutLanguage()).isEqualTo(rowsBefore);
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

  private void profile(String nickname, long code, String language) {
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
            (user_id, birth_date, nickname, nickname_code, gender, country_code, language,
             created_at, updated_at)
        values (?, ?, ?, ?, 'OTHER', 'KR', ?, now(), now())
        """
            .formatted(PROFILES),
        userId,
        LocalDate.of(2001, 4, 16),
        nickname,
        code,
        language);
  }

  private List<Map<String, Object>> rows() {
    return jdbcTemplate.queryForList("select * from %s order by id".formatted(PROFILES));
  }

  /** 대조용 행 — 지워질(또는 되살아날) 컬럼만 뺀 나머지 전부다. */
  private List<Map<String, Object>> rowsWithoutLanguage() {
    return rows().stream()
        .map(
            row -> {
              Map<String, Object> copy = new LinkedHashMap<>(row);
              copy.remove(LANGUAGE);
              return copy;
            })
        .toList();
  }

  private List<String> columns() {
    return jdbcTemplate.queryForList(
        """
        select column_name from information_schema.columns
         where table_schema = ? and table_name = 'user_profiles'
         order by ordinal_position
        """,
        String.class,
        SCHEMA);
  }

  private <T> T languageColumn(String attribute, Class<T> type) {
    return jdbcTemplate.queryForObject(
        """
        select %s from information_schema.columns
         where table_schema = ? and table_name = 'user_profiles' and column_name = 'language'
        """
            .formatted(attribute),
        type,
        SCHEMA);
  }
}
