package com.yris.core.trending.repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 가이드 조회 집계 저장소.
 *
 * <p>엔티티 없이 {@link JdbcClient}로 내려간다 — 쓰기는 {@code ON CONFLICT}(JPQL에 없다), 읽기는 집약뿐이라 매핑할 객체가 없다.
 */
@Repository
public class GuideViewTallyRepository {

  private final JdbcClient jdbcClient;

  public GuideViewTallyRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /** 같은 (작품, 보는 사람, 1시간 칸)이 이미 있으면 아무것도 하지 않는다 — 한 시간 안의 재조회는 한 번이다. */
  public void insert(long animeId, String viewerKey) {
    jdbcClient
        .sql(
            """
            INSERT INTO guide_view_tally (anime_id, viewer_key, hour_bucket)
            VALUES (:animeId, :viewerKey, date_trunc('hour', now()))
            ON CONFLICT DO NOTHING
            """)
        .param("animeId", animeId)
        .param("viewerKey", viewerKey)
        .update();
  }

  /** {@code since}보다 뒤 칸의 작품별 줄 수 — 조회 수 내림차순 → 작품 번호 오름차순. */
  public List<ViewCount> countViewsAfter(Instant since) {
    return jdbcClient
        .sql(
            """
            SELECT anime_id, count(*) AS view_count
              FROM guide_view_tally
             WHERE hour_bucket > :since
             GROUP BY anime_id
             ORDER BY view_count DESC, anime_id
            """)
        .param("since", since.atOffset(ZoneOffset.UTC))
        .query((rs, rowNum) -> new ViewCount(rs.getLong("anime_id"), rs.getInt("view_count")))
        .list();
  }

  /**
   * @return 지운 줄 수
   */
  public int deleteBefore(Instant threshold) {
    return jdbcClient
        .sql("DELETE FROM guide_view_tally WHERE hour_bucket < :threshold")
        .param("threshold", threshold.atOffset(ZoneOffset.UTC))
        .update();
  }

  public record ViewCount(long animeId, int viewCount) {}
}
