package com.yris.core.guide.repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 작품 축 읽기 — 가이드 조회가 PG에서 합성하는 전부다 (SPEC-FDH-7-serving §3.2).
 *
 * <p>엔티티 없이 SQL로 읽는 이유는 {@code AnimeCatalogRepository}(progress)와 같다: 작품 축의 쓰기 소유는 어드민이고
 * (decisions.md D-37 3·4항) 이 도메인은 읽기만 한다 — JPA 엔티티를 만들면 쓰기 능력이 생긴 것처럼 보인다.
 *
 * <p>제목 조인 규약(FDH-99 선례): 언어 선택은 {@code CASE WHEN :lang = 'ko'} — 값 도메인이 {@code en|ko} 둘뿐이라 웹 경계
 * 검증(§3.1)을 통과한 입력에서 ELSE는 곧 en이다. 번역 조인은 전부 LEFT(제목 없는 회차가 행 자체를 지우면 안 된다).
 */
@Repository
public class GuideCatalogRepository {

  private final NamedParameterJdbcTemplate jdbc;

  public GuideCatalogRepository(NamedParameterJdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** 작품 메타 — 노출 제어 판정을 서비스가 하도록 {@code publish_status}를 그대로 실어 온다(404 AND의 입력). */
  public Optional<AnimeMetaRow> findAnime(long animeId, String lang) {
    List<AnimeMetaRow> found =
        jdbc.query(
            """
            select a.id as anime_id,
                   case when :lang = 'ko' then t.ko_text else t.en_text end as title,
                   a.cover_asset_key as cover_asset_key,
                   a.total_episodes as total_episodes,
                   a.genre_code as genre_code,
                   a.publish_status as publish_status
              from anime a
              join translation t on t.id = a.title_translation_id
             where a.id = :animeId
            """,
            new MapSqlParameterSource().addValue("animeId", animeId).addValue("lang", lang),
            (rs, rowNum) ->
                new AnimeMetaRow(
                    rs.getLong("anime_id"),
                    rs.getString("title"),
                    rs.getString("cover_asset_key"),
                    (Integer) rs.getObject("total_episodes"),
                    rs.getString("genre_code"),
                    rs.getString("publish_status")));
    return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst());
  }

  /**
   * 요청 튜플의 회차 해석 — 통산 N·회차 노출 제어·제목을 한 번에 끌어온다.
   *
   * <p>회차 {@code publish_status}를 함께 싣는 것은 404 AND(§2 — 작품·회차 두 값을 각각 본다) 때문이다. 두 축은 독립이라 작품이
   * closed여도 회차 값은 그대로다.
   *
   * <p>{@code season} 조인은 시즌 번호를 튜플 좌표로 쓰기 위한 것이다 — 노출 축이 아니다(SPEC-FDH-146-season-axis-cleanup
   * §3.3).
   */
  public Optional<EpisodeAxisRow> findEpisode(long animeId, int season, int episode, String lang) {
    List<EpisodeAxisRow> found =
        jdbc.query(
            """
            select e.id as episode_id,
                   e.absolute_number as absolute_number,
                   e.publish_status as episode_status,
                   case when :lang = 'ko' then t.ko_text else t.en_text end as title
              from episode e
              join season s on s.id = e.season_id
              left join translation t on t.id = e.title_translation_id
             where e.anime_id = :animeId
               and s.season_number = :season
               and e.episode_number = :episode
            """,
            new MapSqlParameterSource()
                .addValue("animeId", animeId)
                .addValue("season", season)
                .addValue("episode", episode)
                .addValue("lang", lang),
            (rs, rowNum) ->
                new EpisodeAxisRow(
                    rs.getLong("episode_id"),
                    rs.getInt("absolute_number"),
                    rs.getString("episode_status"),
                    rs.getString("title")));
    return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst());
  }

  /**
   * 통산 N → 튜플(+제목) — 페이저 prev/next와 publishedCeiling 변환의 공용 읽기.
   *
   * <p>게시·노출 여부를 <b>보지 않는다</b> — prev/next는 게시 여부와 무관하고(D-22 노출 예외 · D-40 상한 없음) ceiling은 표시 정보다.
   */
  public Optional<EpisodePositionRow> findByAbsoluteNumber(
      long animeId, int absoluteNumber, String lang) {
    List<EpisodePositionRow> found =
        jdbc.query(
            """
            select s.season_number as season_number,
                   e.episode_number as episode_number,
                   case when :lang = 'ko' then t.ko_text else t.en_text end as title
              from episode e
              join season s on s.id = e.season_id
              left join translation t on t.id = e.title_translation_id
             where e.anime_id = :animeId
               and e.absolute_number = :absoluteNumber
            """,
            new MapSqlParameterSource()
                .addValue("animeId", animeId)
                .addValue("absoluteNumber", absoluteNumber)
                .addValue("lang", lang),
            (rs, rowNum) ->
                new EpisodePositionRow(
                    rs.getInt("season_number"),
                    rs.getInt("episode_number"),
                    rs.getString("title")));
    return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst());
  }

  /**
   * 작품의 전 회차 축 — 회차 선택 모달의 목록 조회(SPEC-FDH-26-episode-dialog ED-d).
   *
   * <p>회차 노출 제어({@code publish_status})를 행에 실어 오고 판정은 서비스가 한다 — 가이드 조회와 같은 배치. 정렬은 계약이다(시즌·회차
   * 오름차순).
   */
  public List<EpisodeListRow> findEpisodeList(long animeId, String lang) {
    return jdbc.query(
        """
        select e.id as episode_id,
               s.season_number as season_number,
               e.episode_number as episode_number,
               e.absolute_number as absolute_number,
               e.episode_number - 1 + s.display_start_number as display_episode_number,
               e.publish_status as episode_status,
               case when :lang = 'ko' then t.ko_text else t.en_text end as title
          from episode e
          join season s on s.id = e.season_id
          left join translation t on t.id = e.title_translation_id
         where e.anime_id = :animeId
         order by s.season_number, e.episode_number
        """,
        new MapSqlParameterSource().addValue("animeId", animeId).addValue("lang", lang),
        (rs, rowNum) ->
            new EpisodeListRow(
                rs.getLong("episode_id"),
                rs.getInt("season_number"),
                rs.getInt("episode_number"),
                rs.getInt("absolute_number"),
                rs.getInt("display_episode_number"),
                rs.getString("episode_status"),
                rs.getString("title")));
  }

  /** 공개 작품 번호 전부 — 가이드 열람 가능 여부 판정 사본이 이 작품들을 한꺼번에 판정해 둔다. */
  public List<Long> findOpenedAnimeIds() {
    return jdbc.query(
        """
        select a.id as anime_id
          from anime a
         where a.publish_status = 'opened'
         order by a.id
        """,
        (rs, rowNum) -> rs.getLong("anime_id"));
  }

  /**
   * 작품별 가장 앞 공개 회차의 통산 N — 목록 카드의 가이드 열람 가능 여부 판정에 쓴다(ARCH-FDH-27 LD-12).
   *
   * <p>공개된 회차가 하나도 없는 작품은 결과에 <b>없다</b>. 게시 여부는 보지 않는다 — 게시 상한과의 비교는 호출부 몫이다.
   */
  public Map<Long, Integer> findFirstOpenedAbsoluteNumbers(List<Long> animeIds) {
    Map<Long, Integer> firstOpened = new HashMap<>();
    jdbc.query(
        """
        select e.anime_id as anime_id,
               min(e.absolute_number) as first_opened
          from episode e
         where e.anime_id in (:animeIds)
           and e.publish_status = 'opened'
         group by e.anime_id
        """,
        new MapSqlParameterSource().addValue("animeIds", animeIds),
        rs -> {
          firstOpened.put(rs.getLong("anime_id"), rs.getInt("first_opened"));
        });
    return firstOpened;
  }

  /** 작품 메타 행 — {@code publishStatus}는 소문자 {@code opened|closed}(V1 값 도메인). */
  public record AnimeMetaRow(
      long animeId,
      String title,
      String coverAssetKey,
      Integer totalEpisodes,
      String genreCode,
      String publishStatus) {}

  /** 회차 해석 행 — 404 AND 입력(회차 공개 값) + 통산 N + 제목(nullable). */
  public record EpisodeAxisRow(
      long episodeId, int absoluteNumber, String episodeStatus, String title) {}

  /** 통산 N의 좌표 행 — 튜플 + 제목(nullable). */
  public record EpisodePositionRow(int seasonNumber, int episodeNumber, String title) {}

  /** 회차 목록 행 — 회차 ID + 통산 N(저장값) + 회차 노출 제어 + 제목(nullable). 정렬은 쿼리가 보장한다. */
  public record EpisodeListRow(
      long episodeId,
      int seasonNumber,
      int episodeNumber,
      int absoluteNumber,
      int displayEpisodeNumber,
      String episodeStatus,
      String title) {}
}
