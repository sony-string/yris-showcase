package com.yris.core.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.yris.core.testsupport.PostgresDataJpaTest;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V29 계정 종류 마이그레이션 (SPEC-FDH-336-core-be 케이스 16·17 · ARCH-FDH-336 §4 · LD-1).
 *
 * <p>{@code users.kind}는 어드민이 직접 쓰는 칸이라 DB가 유일한 검사다 — 기본값·CHECK·NOT NULL을 실제 INSERT·UPDATE로 본다. 시드는
 * 엔티티를 거치지 않고 SQL로 직접 넣는다(엔티티는 {@code kind}를 쓰지 않는다).
 *
 * <p>PostgreSQL은 오류 뒤 트랜잭션을 abort 상태로 두므로 위반 한 가지에 테스트 하나씩이다.
 */
@PostgresDataJpaTest
class UserKindMigrationTest {

  /** PostgreSQL SQLSTATE — CHECK 위반과 NOT NULL 위반을 가른다. */
  private static final String CHECK_VIOLATION = "23514";

  private static final String NOT_NULL_VIOLATION = "23502";

  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  @DisplayName(
      "FDH-339 케이스 16 — users.kind는 varchar(20) NOT NULL 기본값 MEMBER에 CHECK가 있고 birth_date는 NULL을 받는다")
  void schemaMatchesV29() {
    Map<String, Object> kind = column("users", "kind");
    assertThat(kind.get("data_type")).isEqualTo("character varying");
    assertThat(kind.get("character_maximum_length")).isEqualTo(20);
    assertThat(kind.get("is_nullable")).isEqualTo("NO");
    assertThat(kind.get("column_default")).asString().startsWith("'MEMBER'");
    assertThat(
            jdbcTemplate.queryForObject(
                """
                select count(*) from pg_constraint
                 where conname = 'ck_users_kind' and conrelid = 'users'::regclass and contype = 'c'
                """,
                Integer.class))
        .isEqualTo(1);

    assertThat(column("user_profiles", "birth_date").get("is_nullable")).isEqualTo("YES");

    assertThat(columnComment("users", "kind"))
        .isEqualTo("계정 종류. MEMBER(회원) | SYSTEM(어드민이 만든 시스템 계정, 동의 판정 밖). ARCH-FDH-336 §4");
    assertThat(columnComment("user_profiles", "birth_date"))
        .isEqualTo("생년월일(법률). 회원은 가입 경로 앱 검사로 필수, 시스템 계정은 NULL. ARCH-FDH-336 LD-1");
  }

  @Test
  @DisplayName("FDH-339 케이스 17 ① — kind 없이 넣은 users 행은 MEMBER다")
  void defaultsToMember() {
    long userId = insertUser();

    assertThat(
            jdbcTemplate.queryForObject(
                "select kind from users where id = ?", String.class, userId))
        .isEqualTo("MEMBER");
  }

  @Test
  @DisplayName("FDH-339 케이스 17 ② — 어휘 밖 값 BOT은 CHECK 위반으로 거절한다")
  void rejectsUnknownKind() {
    long userId = insertUser();

    Throwable thrown =
        catchThrowable(
            () -> jdbcTemplate.update("update users set kind = 'BOT' where id = ?", userId));

    assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
    assertThat(sqlStateOf(thrown)).isEqualTo(CHECK_VIOLATION);
    assertThat(thrown).hasMessageContaining("ck_users_kind");
  }

  @Test
  @DisplayName("FDH-339 케이스 17 ③ — kind를 NULL로 바꾸면 NOT NULL 위반으로 거절한다")
  void rejectsNullKind() {
    long userId = insertUser();

    Throwable thrown =
        catchThrowable(
            () -> jdbcTemplate.update("update users set kind = null where id = ?", userId));

    assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
    assertThat(sqlStateOf(thrown)).isEqualTo(NOT_NULL_VIOLATION);
  }

  @Test
  @DisplayName("FDH-339 케이스 17 ④ — 생년월일이 NULL인 프로필 행을 넣을 수 있다")
  void acceptsNullBirthDate() {
    long userId = insertUser();

    jdbcTemplate.update(
        """
        insert into user_profiles (user_id, birth_date, nickname, nickname_code, created_at, updated_at)
        values (?, null, '진격봇', ?, now(), now())
        """,
        userId,
        userId % 1_000_000);

    assertThat(
            jdbcTemplate.queryForObject(
                "select birth_date is null from user_profiles where user_id = ?",
                Boolean.class,
                userId))
        .isTrue();
  }

  /** {@code kind}를 싣지 않은 계정 행 — 가입 INSERT와 같은 칸만 쓴다. */
  private long insertUser() {
    return jdbcTemplate.queryForObject(
        "insert into users (uid, name, created_at, updated_at) values (?, ?, now(), now()) returning id",
        Long.class,
        UUID.randomUUID(),
        "진격봇");
  }

  private Map<String, Object> column(String table, String column) {
    return jdbcTemplate.queryForMap(
        """
        select data_type, character_maximum_length, is_nullable, column_default
          from information_schema.columns
         where table_schema = current_schema() and table_name = ? and column_name = ?
        """,
        table,
        column);
  }

  private String columnComment(String table, String column) {
    return jdbcTemplate.queryForObject(
        """
        select col_description(c.oid, a.attnum)
          from pg_class c
          join pg_attribute a on a.attrelid = c.oid
         where c.oid = to_regclass(?) and a.attname = ?
        """,
        String.class,
        table,
        column);
  }

  /** 드라이버 예외까지 내려가 SQLSTATE를 읽는다 — 위반 종류를 메시지 문구가 아니라 코드로 가른다. */
  private static String sqlStateOf(Throwable thrown) {
    for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql && sql.getSQLState() != null) {
        return sql.getSQLState();
      }
    }
    return null;
  }
}
