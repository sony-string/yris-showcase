package com.yris.cowatch.catalog;

import java.time.LocalDate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 통합 테스트가 작품 표에 직접 넣는 행. 어드민이 쓰는 모양(링크 칸 세 모양·러닝타임 짝)을 그대로 따른다.
 *
 * <p>넷플릭스는 이번 릴리스 어드민처럼 두 곳에 쓴다(ARCH-FDH-409 LD-2) — 옛 칸(넷플릭스 작품 표·회차 링크 칸)과 OTT 공용 표(V27). 공용 표의
 * 넷플릭스 작품 행은 옛 행과 ID가 같다. TVING은 공용 표에만 쓴다.
 *
 * <p>행은 자동 커밋으로 들어간다 — HTTP 계층을 지나는 조회가 같은 트랜잭션에 있지 않아도 보게 하려는 것이다. 그래서 테스트는 시작과 끝에 {@link
 * #clear()}로 작품 표 셋만 비운다.
 */
final class CatalogRows {

  private final JdbcClient jdbc;

  CatalogRows(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * 작품 표 셋만 비우고 ID를 1부터 다시 쓴다.
   *
   * <p>{@code DatabaseCleaner.clear()}를 쓰지 않는다 — 그건 전 표를 비워 다른 도메인의 {@code stub} 시드까지 지운다. {@code
   * stub} 기동 시드(A1·A2)는 컨텍스트가 뜰 때 공유 컨테이너에 커밋되므로 개수를 세는 테스트는 이걸 먼저 부른다. 끝에도 불러 다음 컨텍스트의 시드가 테스트 행과
   * ID로 부딪치지 않게 한다.
   */
  void clear() {
    // 편성표(schedule_slot)가 작품·회차를 외래키로 가리켜 함께 비운다(CASCADE).
    jdbc.sql(
            """
            TRUNCATE cowatch_episode_link, cowatch_title_ott_status, cowatch_ott_title,
                     cowatch_episode, cowatch_netflix_title, cowatch_title
            RESTART IDENTITY CASCADE
            """)
        .update();
  }

  TitleSpec title(String titleKo, String titleEn) {
    return new TitleSpec(titleKo, titleEn);
  }

  /**
   * 작품에 넷플릭스 작품 하나를 붙인다 — 공용 표 행을 먼저 넣고 옛 표에 같은 ID로 넣는다. ID는 공용 표가 매겨 TVING 작품 행과 부딪치지 않는다.
   *
   * @return 붙은 행 ID — 회차 링크가 가리킨다
   */
  long netflixTitle(long cowatchTitleId, long netflixTitleId) {
    long id =
        jdbc.sql(
                """
                INSERT INTO cowatch_ott_title
                    (cowatch_title_id, provider, external_id, found_by, attach_order)
                VALUES (?, 'NETFLIX', ?, 'SEARCH', 1)
                RETURNING id
                """)
            .params(cowatchTitleId, Long.toString(netflixTitleId))
            .query(Long.class)
            .single();
    jdbc.sql(
            """
            INSERT INTO cowatch_netflix_title
                (id, cowatch_title_id, netflix_title_id, found_by, attach_order)
            VALUES (?, ?, ?, 'SEARCH', 1)
            """)
        .params(id, cowatchTitleId, netflixTitleId)
        .update();
    return id;
  }

  /**
   * 작품에 TVING 작품 하나(자막판)를 붙인다 — 공용 표에만.
   *
   * @param programCode TVING 작품 코드(예: {@code P001336142})
   * @return 붙은 행 ID — 회차 TVING 링크가 가리킨다
   */
  long tvingTitle(long cowatchTitleId, String programCode) {
    return jdbc.sql(
            """
            INSERT INTO cowatch_ott_title
                (cowatch_title_id, provider, external_id, found_by, attach_order, version)
            VALUES (?, 'TVING', ?, 'MANUAL', 2, 'SUB')
            RETURNING id
            """)
        .params(cowatchTitleId, programCode)
        .query(Long.class)
        .single();
  }

  EpisodeSpec episode(long cowatchTitleId, int season, int episode) {
    return new EpisodeSpec(cowatchTitleId, season, episode);
  }

  /** 작품 한 행 — 기본은 공개, TMDB 번호는 넣을 때마다 새로. */
  final class TitleSpec {

    private final String titleKo;
    private final String titleEn;
    private Long animeId;
    private String coverAssetKey;
    private String bannerAssetKey;
    private boolean published = true;

    private TitleSpec(String titleKo, String titleEn) {
      this.titleKo = titleKo;
      this.titleEn = titleEn;
    }

    TitleSpec anime(long value) {
      animeId = value;
      return this;
    }

    TitleSpec cover(String value) {
      coverAssetKey = value;
      return this;
    }

    TitleSpec banner(String value) {
      bannerAssetKey = value;
      return this;
    }

    TitleSpec unpublished() {
      published = false;
      return this;
    }

    long insert() {
      return jdbc.sql(
              """
              INSERT INTO cowatch_title
                  (tmdb_id, title_ko, title_en, anime_id, cover_asset_key, banner_asset_key,
                   published)
              VALUES ((SELECT coalesce(max(tmdb_id), 0) + 1 FROM cowatch_title),
                      :titleKo, :titleEn, :animeId, :coverAssetKey, :bannerAssetKey, :published)
              RETURNING id
              """)
          .param("titleKo", titleKo)
          .param("titleEn", titleEn)
          .param("animeId", animeId)
          .param("coverAssetKey", coverAssetKey)
          .param("bannerAssetKey", bannerAssetKey)
          .param("published", published)
          .query(Long.class)
          .single();
    }
  }

  /** 회차 한 행 — 기본은 TMDB 회차(원래 번호·자동 번호 = 같이보기 번호, 출처 TMDB)·빈 링크·러닝타임 없음, 통산 번호는 (시즌, 화)로 겹치지 않게. */
  final class EpisodeSpec {

    private final long cowatchTitleId;
    private final int season;
    private final int episode;
    private int cumulative;
    private String titleKo;
    private LocalDate airDate;
    private Long netflixVideoId;
    private Long goneVideoId;
    private Long netflixTitleRef;
    private String linkSource;
    private Integer runtimeSec;
    private boolean tmdbMissing;
    private Long episodeId;
    private Integer tmdbSeason;
    private Integer tmdbEpisode;
    private boolean manuallyAdded;
    private Long tvingTitleRef;
    private String tvingVideoId;
    private String tvingGoneVideoId;
    private Integer tvingRuntimeSec;
    private Integer tvingOpeningStart;
    private Integer tvingOpeningEnd;

    private EpisodeSpec(long cowatchTitleId, int season, int episode) {
      this.cowatchTitleId = cowatchTitleId;
      this.season = season;
      this.episode = episode;
      this.cumulative = season * 1000 + episode;
    }

    EpisodeSpec cumulative(int value) {
      cumulative = value;
      return this;
    }

    EpisodeSpec episodeTitle(String value) {
      titleKo = value;
      return this;
    }

    EpisodeSpec airDate(LocalDate value) {
      airDate = value;
      return this;
    }

    /** 링크 — 회차 ID·출처·종류. */
    EpisodeSpec link(long netflixTitleRow, long videoId) {
      netflixVideoId = videoId;
      netflixTitleRef = netflixTitleRow;
      linkSource = "AUTO";
      return this;
    }

    /** 사라짐 — 사라진 ID와 출처·종류는 남고 회차 ID는 비었다. */
    EpisodeSpec gone(long netflixTitleRow, long videoId) {
      goneVideoId = videoId;
      netflixTitleRef = netflixTitleRow;
      linkSource = "MANUAL";
      return this;
    }

    /** TVING 링크 — 공용 표에만, 출처 {@code AUTO}. */
    EpisodeSpec tving(long tvingTitleRow, String videoId) {
      tvingTitleRef = tvingTitleRow;
      tvingVideoId = videoId;
      return this;
    }

    /** TVING 사라짐 — 사라진 코드와 출처만 남는다. */
    EpisodeSpec tvingGone(long tvingTitleRow, String videoId) {
      tvingTitleRef = tvingTitleRow;
      tvingGoneVideoId = videoId;
      return this;
    }

    /** TVING 링크 길이(초). */
    EpisodeSpec tvingRuntime(int seconds) {
      tvingRuntimeSec = seconds;
      return this;
    }

    /** TVING 링크 오프닝 구간(초). */
    EpisodeSpec tvingOpening(int start, int end) {
      tvingOpeningStart = start;
      tvingOpeningEnd = end;
      return this;
    }

    EpisodeSpec runtime(int seconds) {
      runtimeSec = seconds;
      return this;
    }

    EpisodeSpec tmdbMissing() {
      tmdbMissing = true;
      return this;
    }

    EpisodeSpec ourEpisode(long value) {
      episodeId = value;
      return this;
    }

    /**
     * TMDB 원래 번호가 같이보기 번호와 다른 TMDB 회차 — 그룹이 다시 매긴 회차처럼 자동 번호는 같이보기 번호와 같다.
     *
     * @param season TMDB 원래 시즌
     * @param number TMDB 원래 화
     */
    EpisodeSpec fromTmdb(int season, int number) {
      tmdbSeason = season;
      tmdbEpisode = number;
      return this;
    }

    /** 직접 추가한 회차 — 원래 번호·자동 번호 없음, 번호·러닝타임 출처 MANUAL. 러닝타임을 함께 준다. */
    EpisodeSpec manuallyAdded() {
      manuallyAdded = true;
      return this;
    }

    long insert() {
      long id = insertEpisode();
      if (netflixTitleRef != null) {
        insertLink(
            id,
            "NETFLIX",
            netflixVideoId == null ? null : netflixVideoId.toString(),
            goneVideoId == null ? null : goneVideoId.toString(),
            netflixTitleRef,
            linkSource,
            null,
            null,
            null);
      }
      if (tvingTitleRef != null) {
        insertLink(
            id,
            "TVING",
            tvingVideoId,
            tvingGoneVideoId,
            tvingTitleRef,
            tvingGoneVideoId == null ? "AUTO" : "MANUAL",
            tvingRuntimeSec,
            tvingOpeningStart,
            tvingOpeningEnd);
      }
      return id;
    }

    private void insertLink(
        long episodeRow,
        String provider,
        String videoId,
        String goneId,
        long source,
        String sourceKind,
        Integer runtime,
        Integer openingStart,
        Integer openingEnd) {
      jdbc.sql(
              """
              INSERT INTO cowatch_episode_link
                  (cowatch_episode_id, provider, video_id, gone_video_id, ott_title_ref,
                   link_source, runtime_sec, opening_start_sec, opening_end_sec)
              VALUES (:episode, :provider, :videoId, :goneId, :source, :sourceKind, :runtime,
                      :openingStart, :openingEnd)
              """)
          .param("episode", episodeRow)
          .param("provider", provider)
          .param("videoId", videoId)
          .param("goneId", goneId)
          .param("source", source)
          .param("sourceKind", sourceKind)
          .param("runtime", runtime)
          .param("openingStart", openingStart)
          .param("openingEnd", openingEnd)
          .update();
    }

    private long insertEpisode() {
      return jdbc.sql(
              """
              INSERT INTO cowatch_episode
                  (cowatch_title_id, season_number, episode_number, cumulative_number,
                   tmdb_season_number, tmdb_episode_number, auto_season_number,
                   auto_episode_number, number_source,
                   title_ko, air_date, runtime_sec, runtime_source,
                   netflix_video_id, gone_video_id, netflix_title_ref, link_source,
                   tmdb_missing, episode_id)
              VALUES (:titleId, :season, :episode, :cumulative,
                      :tmdbSeason, :tmdbEpisode, :autoSeason,
                      :autoEpisode, :numberSource,
                      :titleKo, :airDate, :runtimeSec, :runtimeSource,
                      :netflixVideoId, :goneVideoId, :netflixTitleRef, :linkSource,
                      :tmdbMissing, :episodeId)
              RETURNING id
              """)
          .param("titleId", cowatchTitleId)
          .param("season", season)
          .param("episode", episode)
          .param("cumulative", cumulative)
          .param("tmdbSeason", manuallyAdded ? null : tmdbSeason == null ? season : tmdbSeason)
          .param("tmdbEpisode", manuallyAdded ? null : tmdbEpisode == null ? episode : tmdbEpisode)
          .param("autoSeason", manuallyAdded ? null : season)
          .param("autoEpisode", manuallyAdded ? null : episode)
          .param("numberSource", manuallyAdded ? "MANUAL" : "TMDB")
          .param("titleKo", titleKo)
          .param("airDate", airDate)
          .param("runtimeSec", runtimeSec)
          .param("runtimeSource", runtimeSec == null ? null : manuallyAdded ? "MANUAL" : "TMDB")
          .param("netflixVideoId", netflixVideoId)
          .param("goneVideoId", goneVideoId)
          .param("netflixTitleRef", netflixTitleRef)
          .param("linkSource", linkSource)
          .param("tmdbMissing", tmdbMissing)
          .param("episodeId", episodeId)
          .query(Long.class)
          .single();
    }
  }
}
