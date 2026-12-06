package com.yris.cowatch.tierlist.repository;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 작품 풀 읽기 — 어드민이 직접 쓰는 표라 이 서버는 읽기만 한다. */
@Repository
public class TierItemRepository {

  private final JdbcClient jdbcClient;

  public TierItemRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /**
   * 작품 하나.
   *
   * @param id 작품
   * @param title 제목
   * @param posterAssetKey 포스터 S3 키 — 없으면 null
   * @param animeId 어드민이 이은 가이드 작품({@code yris_core} anime.id) — 없으면 null
   * @param status {@code ACTIVE}·{@code ARCHIVED}·{@code DELETED}
   * @param firstAiredYear 첫 방영 연도 — 없으면 null
   * @param firstAiredQuarter 첫 방영 분기(1~4) — 없으면 null
   * @param popularity 인기도(0 이상) — 없으면 null
   */
  public record ItemRow(
      long id,
      String title,
      String posterAssetKey,
      Long animeId,
      String status,
      Integer firstAiredYear,
      Integer firstAiredQuarter,
      Integer popularity) {}

  /**
   * @return 모든 작품(DELETED 포함), 작품 풀 순서
   */
  public List<ItemRow> findAll() {
    return jdbcClient
        .sql(
            """
            SELECT id, title, poster_asset_key, anime_id, status,
                   first_aired_year, first_aired_quarter, popularity
              FROM tier_item
             ORDER BY sort_order, id
            """)
        .query(
            (rs, rowNum) ->
                new ItemRow(
                    rs.getLong("id"),
                    rs.getString("title"),
                    rs.getString("poster_asset_key"),
                    rs.getObject("anime_id", Long.class),
                    rs.getString("status"),
                    rs.getObject("first_aired_year", Integer.class),
                    rs.getObject("first_aired_quarter", Integer.class),
                    rs.getObject("popularity", Integer.class)))
        .list();
  }
}
