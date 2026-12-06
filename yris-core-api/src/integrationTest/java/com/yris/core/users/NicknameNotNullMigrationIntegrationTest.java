package com.yris.core.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.support.AuthIntegrationTestSupport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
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
 * {@code V19} — 코드 폭 확장, 빈 이름·코드·성별·국가 채움, NOT NULL 부여.
 *
 * <p>이미 적용된 스키마에서는 "적용 전 데이터가 어떻게 바뀌는가"를 볼 수 없어, 같은 컨테이너에 <b>전용 스키마</b>를 만들어 V1~V18까지만 올린 뒤 옛 모양의
 * 행을 심고 V19를 돌린다. 컨테이너를 새로 띄우지 않는 것은 그 편이 느리기만 할 뿐 격리에 보태는 것이 없기 때문이다.
 *
 * <p>가입 플로를 쓰지 않지만 공유 컨텍스트를 그대로 받으려고 인증 통합 지원을 상속한다 — 여기만 다른 애노테이션을 달면 앱이 한 번 더 부팅된다.
 */
class NicknameNotNullMigrationIntegrationTest extends AuthIntegrationTestSupport {

  private static final String SCHEMA = "fdh247_migration";
  private static final String PROFILES = SCHEMA + ".user_profiles";

  private static final MigrationVersion BEFORE = MigrationVersion.fromVersion("18");
  private static final MigrationVersion TARGET = MigrationVersion.fromVersion("19");

  private static final String ROLLBACK_SCRIPT = "db/rollback/V19__rollback.sql";

  private static final String KOREAN_NICKNAME = "^[가-힣]{2,20}$";
  private static final String ENGLISH_NICKNAME = "^[A-Z][a-z]+[A-Z][a-z]+$";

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
    @DisplayName("빈 이름·코드·성별·국가를 채우고 폭을 넓힌 뒤 NOT NULL을 건다")
    void fillsAndConstrains() {
      long english = profileWithoutNickname("EN", null);
      long korean = profileWithoutNickname(null, "KR");
      long codeOnly = profileWithoutCode("기존이름", "JP");
      long legacyCode = profileWithLegacyCode("옛이름", "KR12");

      flywayTo(TARGET).migrate();

      assertThat(codeColumnLength()).isEqualTo(8);

      // 발급 언어는 저장된 표시 언어를 따른다 — 비어 있으면 한국어다.
      assertThat(row(english).get("nickname")).asString().matches(ENGLISH_NICKNAME);
      assertThat(row(english).get("nickname_code")).asString().matches("^ZZ\\d{6}$");
      assertThat(row(korean).get("nickname")).asString().matches(KOREAN_NICKNAME);
      assertThat(row(korean).get("nickname_code")).asString().matches("^KR\\d{6}$");

      // 이름이 있는 행은 이름을 그대로 두고 코드만 붙인다.
      assertThat(row(codeOnly).get("nickname")).isEqualTo("기존이름");
      assertThat(row(codeOnly).get("nickname_code")).asString().matches("^JP\\d{6}$");

      // 이미 코드가 있는 행은 4자리든 6자리든 손대지 않는다.
      assertThat(row(legacyCode).get("nickname_code")).isEqualTo("KR12");

      // 성별·국가는 가입 경로와 같은 값으로 채운다.
      assertThat(row(english)).containsEntry("gender", "OTHER").containsEntry("country_code", "ZZ");
      assertThat(row(korean)).containsEntry("gender", "OTHER").containsEntry("country_code", "KR");

      assertThat(nullableColumns()).isEmpty();
    }

    @Test
    @DisplayName("빈 닉네임 행을 만들지 못한다")
    void rejectsNullNicknameAfterMigration() {
      // 앱이 그 경로를 두지 않는 것과 별개로, DB가 직접 막는 것이 이 마이그레이션의 목적이다.
      flywayTo(TARGET).migrate();

      assertThatThrownBy(() -> profileWithoutNickname(null, "KR")).hasMessageContaining("nickname");
    }
  }

  @Nested
  @DisplayName("되돌림")
  class Rollback {

    @Test
    @DisplayName("채움 중 실패하면 폭·값·제약이 전부 이전 상태로 남는다")
    void restoresEverythingOnFailure() {
      long pending = profileWithoutNickname(null, "KR");
      // 이름을 채우는 UPDATE를 실패시킨다 — 폭 확장은 이미 지나간 뒤다.
      jdbcTemplate.execute(
          "alter table %s add constraint tmp_force_failure check (nickname is null)"
              .formatted(PROFILES));

      assertThatThrownBy(() -> flywayTo(TARGET).migrate()).isInstanceOf(Exception.class);

      assertThat(codeColumnLength()).isEqualTo(6);
      assertThat(row(pending).get("nickname")).isNull();
      assertThat(nullableColumns()).containsExactlyInAnyOrder("nickname", "nickname_code");
    }

    @Test
    @DisplayName("되돌림 SQL은 NOT NULL만 풀고 폭과 채운 값은 남긴다")
    void releasesOnlyTheConstraints() {
      long filled = profileWithoutNickname(null, "KR");
      flywayTo(TARGET).migrate();
      Object nickname = row(filled).get("nickname");

      runRollbackScript();

      assertThat(nullableColumns()).containsExactlyInAnyOrder("nickname", "nickname_code");
      assertThat(codeColumnLength()).isEqualTo(8);
      assertThat(row(filled).get("nickname")).isEqualTo(nickname);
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

  private long profileWithoutNickname(String language, String countryCode) {
    return insertProfile(language, null, null, countryCode, null);
  }

  private long profileWithoutCode(String nickname, String countryCode) {
    return insertProfile(null, nickname, null, countryCode, null);
  }

  private long profileWithLegacyCode(String nickname, String code) {
    return insertProfile(null, nickname, code, "KR", "MALE");
  }

  private long insertProfile(
      String language, String nickname, String code, String countryCode, String gender) {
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
            (user_id, birth_date, language, nickname, nickname_code, country_code, gender,
             created_at, updated_at)
        values (?, ?, ?, ?, ?, ?, ?, now(), now())
        """
            .formatted(PROFILES),
        userId,
        LocalDate.of(2001, 4, 16),
        language,
        nickname,
        code,
        countryCode,
        gender);
    return userId;
  }

  private Map<String, Object> row(long userId) {
    return jdbcTemplate.queryForMap(
        "select * from %s where user_id = ?".formatted(PROFILES), userId);
  }

  private int codeColumnLength() {
    return jdbcTemplate.queryForObject(
        """
        select character_maximum_length from information_schema.columns
         where table_schema = ? and table_name = 'user_profiles' and column_name = 'nickname_code'
        """,
        Integer.class,
        SCHEMA);
  }

  /** 두 칸 중 아직 NULL을 받는 칸 — 제약이 걸렸는지의 유일한 증거다. */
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
}
