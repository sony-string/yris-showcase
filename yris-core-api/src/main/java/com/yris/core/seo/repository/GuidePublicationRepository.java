package com.yris.core.seo.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 가이드 게시 시각 읽기 — sitemap 수정일의 원천이다.
 *
 * <p>쓰기는 admin-api가 게시 때 한다(V30). 엔티티 없이 SQL로 읽는다 — 이 서버는 읽기만 하므로 JPA 엔티티를 두면 쓰기 능력이 생긴 것처럼 보인다.
 */
@Repository
public class GuidePublicationRepository {

  private final NamedParameterJdbcTemplate jdbc;

  public GuidePublicationRepository(NamedParameterJdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** 한 작품의 회차·언어별 게시 시각. */
  public Map<PublicationKey, Instant> findByAnime(long animeId) {
    Map<PublicationKey, Instant> found = new HashMap<>();
    jdbc.query(
        """
        select boundary_n, lang, published_at
          from guide_publication
         where anime_id = :animeId
        """,
        new MapSqlParameterSource("animeId", animeId),
        rs -> {
          found.put(
              new PublicationKey(rs.getInt("boundary_n"), rs.getString("lang")),
              rs.getObject("published_at", OffsetDateTime.class).toInstant());
        });
    return found;
  }

  /** 작품마다 가장 늦은 게시 시각 — 게시 기록이 없는 작품은 맵에 없다. */
  public Map<Long, Instant> findLatestByAnime(List<Long> animeIds) {
    Map<Long, Instant> found = new HashMap<>();
    if (animeIds.isEmpty()) {
      return found;
    }
    jdbc.query(
        """
        select anime_id, max(published_at) as published_at
          from guide_publication
         where anime_id in (:animeIds)
         group by anime_id
        """,
        new MapSqlParameterSource("animeIds", animeIds),
        rs -> {
          found.put(
              rs.getLong("anime_id"),
              rs.getObject("published_at", OffsetDateTime.class).toInstant());
        });
    return found;
  }

  /**
   * @param boundaryN 통산 회차 번호
   * @param lang API 경계 표기(ko·en)
   */
  public record PublicationKey(int boundaryN, String lang) {}
}
