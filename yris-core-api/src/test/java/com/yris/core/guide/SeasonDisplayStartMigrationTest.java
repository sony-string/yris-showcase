package com.yris.core.guide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.yris.core.progress.ReadingHistoryFixtures;
import com.yris.core.testsupport.PostgresDataJpaTest;
import java.sql.SQLException;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V36 시즌 시작 번호 마이그레이션 (SPEC-FDH-371-api 케이스 1·2 · ARCH-FDH-371 §4).
 *
 * <p>{@code season.display_start_number}는 어드민이 직접 쓰는 칸이라 DB가 유일한 검사다 — 기본값·CHECK를 실제 INSERT·UPDATE로
 * 본다. 시즌 행은 칸 없이 넣는다(메타 게시와 같은 모양).
 *
 * <p>PostgreSQL은 오류 뒤 트랜잭션을 abort 상태로 두므로 위반은 테스트 하나에 하나씩이다.
 */
@PostgresDataJpaTest
class SeasonDisplayStartMigrationTest {

  private static final String CHECK_VIOLATION = "23514";

  @Autowired private JdbcTemplate jdbcTemplate;

  private ReadingHistoryFixtures fixtures;

  @BeforeEach
  void setUp() {
    fixtures = new ReadingHistoryFixtures(jdbcTemplate);
  }

  @Test
  @DisplayName("FDH-371 케이스 1 — 칸 없이 넣은 시즌 행은 1이고, 칸은 integer NOT NULL 기본값 1이다")
  void defaultsToOne() {
    long seasonId = seasonOf(fixtures.anime("기본값 검증", 1, 1));

    assertThat(displayStart(seasonId)).isEqualTo(1);
    Map<String, Object> column =
        jdbcTemplate.queryForMap(
            """
            select data_type, is_nullable, column_default from information_schema.columns
             where table_name = 'season' and column_name = 'display_start_number'
            """);
    assertThat(column.get("data_type")).isEqualTo("integer");
    assertThat(column.get("is_nullable")).isEqualTo("NO");
    assertThat(column.get("column_default")).isEqualTo("1");
  }

  @Test
  @DisplayName("FDH-371 케이스 2 ① — 0은 받는다")
  void acceptsZero() {
    long seasonId = seasonOf(fixtures.anime("0 검증", 1, 1));

    jdbcTemplate.update("update season set display_start_number = 0 where id = ?", seasonId);

    assertThat(displayStart(seasonId)).isZero();
  }

  @Test
  @DisplayName("FDH-371 케이스 2 ② — 음수는 CHECK 위반으로 거절한다")
  void rejectsNegative() {
    long seasonId = seasonOf(fixtures.anime("음수 검증", 1, 1));

    Throwable thrown =
        catchThrowable(
            () ->
                jdbcTemplate.update(
                    "update season set display_start_number = -1 where id = ?", seasonId));

    assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
    assertThat(sqlStateOf(thrown)).isEqualTo(CHECK_VIOLATION);
    assertThat(thrown).hasMessageContaining("ck_season_display_start_number");
  }

  @Test
  @DisplayName("FDH-371 케이스 2 ③ — 9999 를 넘으면 CHECK 위반으로 거절한다")
  void rejectsAboveUpperBound() {
    long seasonId = seasonOf(fixtures.anime("상한 검증", 1, 1));

    jdbcTemplate.update("update season set display_start_number = 9999 where id = ?", seasonId);
    assertThat(displayStart(seasonId)).isEqualTo(9999);

    Throwable thrown =
        catchThrowable(
            () ->
                jdbcTemplate.update(
                    "update season set display_start_number = 10000 where id = ?", seasonId));

    assertThat(sqlStateOf(thrown)).isEqualTo(CHECK_VIOLATION);
    assertThat(thrown).hasMessageContaining("ck_season_display_start_number");
  }

  private static String sqlStateOf(Throwable thrown) {
    for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql && sql.getSQLState() != null) {
        return sql.getSQLState();
      }
    }
    return null;
  }

  private long seasonOf(long animeId) {
    return jdbcTemplate.queryForObject(
        "select id from season where anime_id = ?", Long.class, animeId);
  }

  private int displayStart(long seasonId) {
    return jdbcTemplate.queryForObject(
        "select display_start_number from season where id = ?", Integer.class, seasonId);
  }
}
