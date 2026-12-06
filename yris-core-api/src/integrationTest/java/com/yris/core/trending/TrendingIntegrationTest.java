package com.yris.core.trending;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.ReadingHistoryTestData;
import com.yris.core.trending.service.TrendingPurgeJob;
import com.yris.core.trending.service.TrendingSnapshotJob;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 순위 계산·정리 작업과 {@code GET /v1/anime/trending} (SPEC-FDH-401 §4 · §11 케이스 5~11 · 18 앞부분).
 *
 * <p>순위 시각은 먼 미래({@link #NOW})로 둔다. 테스트 중에도 5분 작업이 서버 시각으로 돌 수 있는데, 조회는 가장 최근 칸을 읽으므로 미래 칸이 늘 이긴다 —
 * 서버 시각에 걸린 칸이 단언을 흔들지 않는다. 정리 작업만 서버 시각 기준이라 서버 시각에서 상대로 넣는다.
 */
class TrendingIntegrationTest extends AuthIntegrationTestSupport {

  private static final Instant NOW = Instant.parse("2100-01-01T00:02:30Z");
  private static final Instant TAKEN_AT = Instant.parse("2100-01-01T00:00:00Z");

  @Autowired private TrendingSnapshotJob snapshotJob;
  @Autowired private TrendingPurgeJob purgeJob;

  private ReadingHistoryTestData animeAxis;

  @BeforeEach
  void clean() {
    jdbcTemplate.update("delete from guide_view_tally");
    jdbcTemplate.update("delete from trending_snapshot");
    animeAxis = new ReadingHistoryTestData(jdbcTemplate);
    animeAxis.clean();
  }

  @Test
  @DisplayName("케이스 5 — 24시간 조회 순, 모자라면 7일 조회로 채운 줄(is_filler), 목록에 없는 작품은 빠진다")
  void ranksRecentViewsThenFills() {
    long a = anime("A");
    long b = anime("B");
    long c = anime("C");
    long closed = anime("D");
    jdbcTemplate.update("update anime set publish_status = 'closed' where id = ?", closed);
    tally(a, 30, NOW.minus(Duration.ofHours(1)));
    tally(b, 20, NOW.minus(Duration.ofHours(2)));
    tally(closed, 40, NOW.minus(Duration.ofHours(1)));
    tally(c, 50, NOW.minus(Duration.ofHours(25)));

    snapshotJob.takeSnapshot(NOW);

    assertThat(snapshotRows(TAKEN_AT))
        .containsExactly(
            List.of(1, a, 30, false), List.of(2, b, 20, false), List.of(3, c, 50, true));
  }

  @Test
  @DisplayName("케이스 6 — 같은 5분 칸에 두 번 돌아도 스냅숏은 한 벌이다")
  void sameSlotOnce() {
    long a = anime("A");
    tally(a, 3, NOW.minus(Duration.ofHours(1)));

    snapshotJob.takeSnapshot(NOW);
    tally(anime("B"), 5, NOW.minus(Duration.ofHours(1)));
    snapshotJob.takeSnapshot(NOW.plus(Duration.ofMinutes(2)));

    assertThat(snapshotRows(TAKEN_AT)).containsExactly(List.of(1, a, 3, false));
  }

  @Test
  @DisplayName("케이스 7 — 24시간 전 [B, X, Y, Z, A] · 지금 [A, B, N] → A UP 4 · B DOWN 1 · N NEW")
  void trendAgainstDayBefore() {
    long a = anime("A");
    long b = anime("B");
    long n = anime("N");
    Instant before = TAKEN_AT.minus(Duration.ofHours(24));
    snapshot(before, List.of(b, anime("X"), anime("Y"), anime("Z"), a), false);
    snapshot(TAKEN_AT, List.of(a, b, n), false);

    MvcTestResult result = trending("ko");

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[*].trend")
        .asArray()
        .containsExactly(
            Map.of("kind", "UP", "delta", 4),
            Map.of("kind", "DOWN", "delta", 1),
            Map.of("kind", "NEW"));
  }

  @Test
  @DisplayName("케이스 8 — 비교 대상이 없거나(지금 것 하나 · 25시간보다 오래된 것뿐) 모든 trend 가 null")
  void noComparison() {
    long a = anime("A");
    snapshot(TAKEN_AT, List.of(a), false);
    assertThat(trending("ko")).bodyJson().extractingPath("$.items[0].trend").isNull();

    snapshot(TAKEN_AT.minus(Duration.ofHours(26)), List.of(a), false);
    assertThat(trending("ko")).bodyJson().extractingPath("$.items[0].trend").isNull();
  }

  @Test
  @DisplayName("케이스 9 — 지금 줄이 채움 줄이면 trend 가 null 이고, 그때 채움 줄이었던 작품은 NEW 다")
  void fillerRows() {
    long a = anime("A");
    long b = anime("B");
    Instant before = TAKEN_AT.minus(Duration.ofHours(24));
    snapshot(before, List.of(a), false);
    snapshot(before, List.of(b), true, 2);
    snapshot(TAKEN_AT, List.of(b), false);
    snapshot(TAKEN_AT, List.of(a), true, 2);

    assertThat(trending("ko"))
        .bodyJson()
        .extractingPath("$.items[*].trend.kind")
        .asArray()
        .containsExactly("NEW");
  }

  @Test
  @DisplayName("케이스 10 — 스냅숏이 없으면 200 {takenAt:null, items:[]} 이고 60초 공개 캐시다")
  void emptyRanking() {
    MvcTestResult result = trending("ko");

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.takenAt").isNull();
    assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
    assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
        .contains("max-age=60")
        .contains("public");
  }

  @Test
  @DisplayName("케이스 11 — lang=en 은 영어 제목, 그 밖의 언어는 400")
  void language() {
    long a = anime("A");
    snapshot(TAKEN_AT, List.of(a), false);

    MvcTestResult en = trending("en");
    assertThat(en).bodyJson().extractingPath("$.items[0].title").isEqualTo("A-en");
    assertThat(en).bodyJson().extractingPath("$.items[0].animeId").isEqualTo((int) a);
    assertThat(en).bodyJson().extractingPath("$.items[0].rank").isEqualTo(1);
    assertThat(en).bodyJson().extractingPath("$.takenAt").isEqualTo("2100-01-01T00:00:00Z");
    assertThat(trending("ko")).bodyJson().extractingPath("$.items[0].title").isEqualTo("A");
    assertThat(trending("jp")).hasStatus(400);
    assertThat(mvc.get().uri("/v1/anime/trending")).hasStatus(400);
  }

  @Test
  @DisplayName("케이스 18 — 정리 작업이 8일 지난 집계·스냅숏을 지우고 7일 전 것은 남긴다")
  void purgesOldRows() {
    long a = anime("A");
    Instant now = Instant.now();
    Instant old = now.minus(Duration.ofDays(9)).truncatedTo(ChronoUnit.HOURS);
    Instant kept = now.minus(Duration.ofDays(7)).truncatedTo(ChronoUnit.HOURS);
    tally(a, 1, old);
    tally(a, 1, kept);
    snapshot(old, List.of(a), false);
    snapshot(kept, List.of(a), false);

    purgeJob.purge();

    assertThat(jdbcTemplate.queryForObject("select count(*) from guide_view_tally", Integer.class))
        .isEqualTo(1);
    assertThat(
            jdbcTemplate.queryForList(
                "select taken_at from trending_snapshot", java.time.OffsetDateTime.class))
        .containsExactly(kept.atOffset(ZoneOffset.UTC));
  }

  private long anime(String title) {
    return animeAxis.anime(title, 1, 1);
  }

  private MvcTestResult trending(String lang) {
    return mvc.get().uri("/v1/anime/trending").param("lang", lang).exchange();
  }

  /** 서로 다른 보는 사람 {@code viewers}명이 그 시각에 연 것으로 넣는다. */
  private void tally(long animeId, int viewers, Instant viewedAt) {
    for (int viewer = 0; viewer < viewers; viewer++) {
      jdbcTemplate.update(
          "insert into guide_view_tally (anime_id, viewer_key, hour_bucket)"
              + " values (?, ?, date_trunc('hour', ?::timestamptz))",
          animeId,
          "v:" + animeId + "-" + viewer,
          viewedAt.atOffset(ZoneOffset.UTC));
    }
  }

  private void snapshot(Instant takenAt, List<Long> animeIds, boolean filler) {
    snapshot(takenAt, animeIds, filler, 1);
  }

  private void snapshot(Instant takenAt, List<Long> animeIds, boolean filler, int firstRank) {
    for (int index = 0; index < animeIds.size(); index++) {
      jdbcTemplate.update(
          "insert into trending_snapshot (taken_at, rank, anime_id, view_count, is_filler)"
              + " values (?, ?, ?, 1, ?)",
          takenAt.atOffset(ZoneOffset.UTC),
          firstRank + index,
          animeIds.get(index),
          filler);
    }
  }

  private List<List<Object>> snapshotRows(Instant takenAt) {
    return jdbcTemplate.query(
        "select rank, anime_id, view_count, is_filler from trending_snapshot"
            + " where taken_at = ? order by rank",
        (rs, rowNum) ->
            List.<Object>of(
                rs.getInt("rank"),
                rs.getLong("anime_id"),
                rs.getInt("view_count"),
                rs.getBoolean("is_filler")),
        takenAt.atOffset(ZoneOffset.UTC));
  }
}
