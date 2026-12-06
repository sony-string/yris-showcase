package com.yris.core.trending.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 순위 스냅숏 저장소 — 쓰기가 {@code ON CONFLICT}라 {@link GuideViewTallyRepository}와 같이 {@link JdbcClient}로
 * 내려간다.
 */
@Repository
public class TrendingSnapshotRepository {

  private final JdbcClient jdbcClient;

  public TrendingSnapshotRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  public boolean exists(Instant takenAt) {
    return Boolean.TRUE.equals(
        jdbcClient
            .sql("SELECT EXISTS (SELECT 1 FROM trending_snapshot WHERE taken_at = :takenAt)")
            .param("takenAt", utc(takenAt))
            .query(Boolean.class)
            .single());
  }

  /** 같은 칸·같은 순위가 이미 있으면 그 줄은 건너뛴다 — 두 서버가 같은 칸을 써도 한 벌이다. 호출자가 트랜잭션으로 묶는다. */
  public void insertAll(Instant takenAt, List<SnapshotRow> rows) {
    for (SnapshotRow row : rows) {
      jdbcClient
          .sql(
              """
              INSERT INTO trending_snapshot (taken_at, rank, anime_id, view_count, is_filler)
              VALUES (:takenAt, :rank, :animeId, :viewCount, :filler)
              ON CONFLICT (taken_at, rank) DO NOTHING
              """)
          .param("takenAt", utc(takenAt))
          .param("rank", row.rank())
          .param("animeId", row.animeId())
          .param("viewCount", row.viewCount())
          .param("filler", row.filler())
          .update();
    }
  }

  /** 가장 최근 칸. */
  public Optional<Instant> findLatestTakenAt() {
    return jdbcClient
        .sql("SELECT taken_at FROM trending_snapshot ORDER BY taken_at DESC LIMIT 1")
        .query(OffsetDateTime.class)
        .optional()
        .map(OffsetDateTime::toInstant);
  }

  /** {@code bound} 이전(같은 시각 포함)의 가장 최근 칸. */
  public Optional<Instant> findLatestTakenAtNotAfter(Instant bound) {
    return jdbcClient
        .sql(
            """
            SELECT taken_at FROM trending_snapshot
             WHERE taken_at <= :bound
             ORDER BY taken_at DESC LIMIT 1
            """)
        .param("bound", utc(bound))
        .query(OffsetDateTime.class)
        .optional()
        .map(OffsetDateTime::toInstant);
  }

  /** 그 칸의 줄 — 순위 오름차순. */
  public List<SnapshotRow> findRows(Instant takenAt) {
    return jdbcClient
        .sql(
            """
            SELECT rank, anime_id, view_count, is_filler FROM trending_snapshot
             WHERE taken_at = :takenAt
             ORDER BY rank
            """)
        .param("takenAt", utc(takenAt))
        .query(
            (rs, rowNum) ->
                new SnapshotRow(
                    rs.getInt("rank"),
                    rs.getLong("anime_id"),
                    rs.getInt("view_count"),
                    rs.getBoolean("is_filler")))
        .list();
  }

  /**
   * @return 지운 줄 수
   */
  public int deleteBefore(Instant threshold) {
    return jdbcClient
        .sql("DELETE FROM trending_snapshot WHERE taken_at < :threshold")
        .param("threshold", utc(threshold))
        .update();
  }

  private static OffsetDateTime utc(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  /**
   * @param filler 24시간 조회로 못 채워 7일 조회로 채운 줄
   */
  public record SnapshotRow(int rank, long animeId, int viewCount, boolean filler) {}
}
