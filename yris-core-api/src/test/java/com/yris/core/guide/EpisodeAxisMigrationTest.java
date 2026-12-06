package com.yris.core.guide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.progress.ReadingHistoryFixtures;
import com.yris.core.testsupport.PostgresDataJpaTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V6·V7 정렬 마이그레이션 (SPEC-FDH-7-serving 케이스 22 · ARCH-FDH-7 §4.2).
 *
 * <p>스키마가 전역 {@code data-model.md} §2.2 확정 형태와 일치하는지, {@code DEFERRABLE} 제약이 중간 삽입 재정렬을 실제로 허용하는지를
 * 본다(D-71 선례의 적용).
 */
@PostgresDataJpaTest
class EpisodeAxisMigrationTest {

  @Autowired private JdbcTemplate jdbcTemplate;

  private ReadingHistoryFixtures fixtures;

  @BeforeEach
  void setUp() {
    fixtures = new ReadingHistoryFixtures(jdbcTemplate);
  }

  @Test
  @DisplayName("케이스 22 — rename 후 스키마가 data-model.md §2.2와 일치한다")
  void schemaMatchesGlobalDataModel() {
    assertThat(columns("season"))
        .contains("season_number")
        .doesNotContain("number", "publish_status"); // 공개 축은 anime ∧ episode 둘뿐(FDH-185)
    assertThat(columns("episode"))
        .contains(
            "episode_number",
            "publish_status",
            "anime_id",
            "title_translation_id",
            "absolute_number")
        .doesNotContain("number");
  }

  @Test
  @DisplayName("회차 publish_status 기본값은 opened이고 CHECK가 미지 값을 거부한다")
  void publishStatusIsGuardedByCheck() {
    long animeId = fixtures.anime("체크 검증", 1, 2);
    Long seasonId =
        jdbcTemplate.queryForObject(
            "select id from season where anime_id = ?", Long.class, animeId);

    assertThat(
            jdbcTemplate.queryForObject(
                "select publish_status from episode where season_id = ? and episode_number = 1",
                String.class,
                seasonId))
        .isEqualTo("opened");
    // 쓰기 주체가 어드민 크로스 DB 직접 쓰기라 DB CHECK가 유일한 가드다(V6 주석).
    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    "update episode set publish_status = 'hidden' where season_id = ?", seasonId))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("케이스 19 — IMMEDIATE에서는 기존 통산값 위로 옮기는 UPDATE가 거부된다")
  void immediateConstraintRejectsCollision() {
    long animeId = fixtures.anime("충돌 검증", 1, 3); // absolute 1·2·3

    // PG는 오류 후 트랜잭션을 abort 상태로 두므로 이 테스트는 위반 하나만 본다(후속 검증은 아래 테스트).
    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    "update episode set absolute_number = 3 where anime_id = ? and absolute_number = 2",
                    animeId))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("케이스 22 — 중간 삽입 재정렬이 DEFERRED 제약 아래에서 일괄 성공한다")
  void deferredConstraintAllowsReordering() {
    long animeId = fixtures.anime("재정렬 검증", 1, 3); // absolute 1·2·3
    Long seasonId =
        jdbcTemplate.queryForObject(
            "select id from season where anime_id = ?", Long.class, animeId);

    // DEFERRED로 미루면 커밋 시점에만 검증돼 "+1 밀기 → 중간 삽입"이 한 트랜잭션에서 성립한다(D-71 선례).
    jdbcTemplate.execute(
        """
        do $$
        begin
          set constraints uk_episode_anime_absolute deferred;
          update episode set absolute_number = absolute_number + 1
           where anime_id = %d and absolute_number >= 2;
          insert into episode (season_id, anime_id, episode_number, absolute_number)
          values (%d, %d, 99, 2);
        end $$;
        """
            .formatted(animeId, seasonId, animeId));

    assertThat(
            jdbcTemplate.queryForList(
                "select absolute_number from episode where anime_id = ? order by absolute_number",
                Integer.class,
                animeId))
        .containsExactly(1, 2, 3, 4);
  }

  private java.util.List<String> columns(String table) {
    return jdbcTemplate.queryForList(
        "select column_name from information_schema.columns where table_name = ?",
        String.class,
        table);
  }
}
