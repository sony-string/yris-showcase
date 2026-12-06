package com.yris.cowatch.catalog.repository;

import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code stub} 기동 시드의 쓰기 — 이 레포에서 작품 표에 쓰는 유일한 자리다(운영의 쓰기 주체는 어드민).
 *
 * <p>행마다 고정 ID로 {@code INSERT … ON CONFLICT (id) DO NOTHING} 한다. 그래서 여러 번 불러도 행 수가 그대로다. 같은 ID에 다른
 * 값이 이미 있으면 덮지 않고 건너뛰므로 목록과 가짜 상세가 어긋난다 — {@code stub}은 빈 DB에서 띄운다.
 */
@Repository
@Profile("stub")
public class CatalogStubSeedRepository {

  private static final List<String> TABLES =
      List.of(
          "cowatch_title",
          "cowatch_netflix_title",
          "cowatch_episode",
          "cowatch_ott_title",
          "cowatch_episode_link");

  private final JdbcClient jdbcClient;

  public CatalogStubSeedRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /**
   * 공개 작품 한 행.
   *
   * @param row 넣을 값
   */
  public void insertTitle(TitleSeed row) {
    jdbcClient
        .sql(
            """
            INSERT INTO cowatch_title
                (id, tmdb_id, title_ko, title_en, anime_id, cover_asset_key, banner_asset_key,
                 published)
            VALUES (:id, :tmdbId, :titleKo, :titleEn, :animeId, :coverAssetKey, :bannerAssetKey,
                    true)
            ON CONFLICT (id) DO NOTHING
            """)
        .paramSource(row)
        .update();
  }

  /**
   * 작품에 붙은 넷플릭스 작품 한 행({@code MANUAL}, 붙인 순서 1).
   *
   * @param id 행 ID
   * @param cowatchTitleId 같이보기 작품 ID
   * @param netflixTitleId 넷플릭스 작품 ID
   */
  public void insertNetflixTitle(long id, long cowatchTitleId, long netflixTitleId) {
    jdbcClient
        .sql(
            """
            INSERT INTO cowatch_netflix_title
                (id, cowatch_title_id, netflix_title_id, found_by, attach_order)
            VALUES (:id, :cowatchTitleId, :netflixTitleId, 'MANUAL', 1)
            ON CONFLICT (id) DO NOTHING
            """)
        .param("id", id)
        .param("cowatchTitleId", cowatchTitleId)
        .param("netflixTitleId", netflixTitleId)
        .update();
  }

  /**
   * 작품에 붙은 OTT 작품 한 행({@code MANUAL}) — 옛 넷플릭스 작품 표와 함께 쓰는 공용 표(V27).
   *
   * @param row 넣을 값
   */
  public void insertOttTitle(OttTitleSeed row) {
    jdbcClient
        .sql(
            """
            INSERT INTO cowatch_ott_title
                (id, cowatch_title_id, provider, external_id, found_by, attach_order, version,
                 bundle_code)
            VALUES (:id, :cowatchTitleId, :provider, :externalId, 'MANUAL', :attachOrder,
                    :version, :bundleCode)
            ON CONFLICT (id) DO NOTHING
            """)
        .paramSource(row)
        .update();
  }

  /**
   * 회차 링크 한 행(출처 {@code AUTO}). 행 ID는 표가 매긴다 — 회차·OTT가 같은 행이 이미 있으면 건너뛴다.
   *
   * @param row 넣을 값
   */
  public void insertEpisodeLink(EpisodeLinkSeed row) {
    jdbcClient
        .sql(
            """
            INSERT INTO cowatch_episode_link
                (cowatch_episode_id, provider, video_id, ott_title_ref, link_source, runtime_sec,
                 opening_start_sec, opening_end_sec, recap_start_sec, recap_end_sec)
            VALUES (:cowatchEpisodeId, :provider, :videoId, :ottTitleRef, 'AUTO', :runtimeSec,
                    :openingStartSec, :openingEndSec, :recapStartSec, :recapEndSec)
            ON CONFLICT DO NOTHING
            """)
        .paramSource(row)
        .update();
  }

  /**
   * TMDB 회차 한 행. TMDB 원래 번호·자동 번호는 같이보기 번호와 같고 번호 출처는 기본값 {@code TMDB}다.
   *
   * @param row 넣을 값
   */
  public void insertEpisode(EpisodeSeed row) {
    jdbcClient
        .sql(
            """
            INSERT INTO cowatch_episode
                (id, cowatch_title_id, season_number, episode_number, cumulative_number,
                 tmdb_season_number, tmdb_episode_number, auto_season_number, auto_episode_number,
                 tmdb_runtime_min, runtime_sec, runtime_source,
                 netflix_video_id, netflix_title_ref, link_source, episode_id)
            VALUES (:id, :cowatchTitleId, :seasonNumber, :episodeNumber, :cumulativeNumber,
                    :seasonNumber, :episodeNumber, :seasonNumber, :episodeNumber,
                    :tmdbRuntimeMin, :runtimeSec, :runtimeSource,
                    :netflixVideoId, :netflixTitleRef, :linkSource, :episodeId)
            ON CONFLICT (id) DO NOTHING
            """)
        .paramSource(row)
        .update();
  }

  /**
   * 작품 표·OTT 표의 identity 시퀀스를 표의 가장 큰 ID 이상으로 올린다 — 고정 ID로 넣은 뒤 ID를 비워 넣는 쪽(로컬에서 어드민 흉내 등)이 시드 ID와
   * 부딪치지 않게. 이미 더 크면 그대로 둔다.
   */
  public void raiseIdentitySequences() {
    for (String table : TABLES) {
      jdbcClient
          .sql(
              """
              SELECT setval(s.seq,
                            greatest(coalesce(pg_sequence_last_value(s.seq), 1),
                                     (SELECT coalesce(max(id), 1) FROM %1$s)))
                FROM (SELECT pg_get_serial_sequence('%1$s', 'id')::regclass AS seq) s
              """
                  .formatted(table))
          .query(Long.class)
          .single();
    }
  }

  /**
   * 작품 행 시드 값.
   *
   * @param id 같이보기 작품 ID
   * @param tmdbId 시드 전용 음수 — 실제 TMDB 번호와 겹치지 않는다
   * @param titleKo 한국어 작품명
   * @param titleEn 영어 작품명
   * @param animeId 이은 우리 작품 ID
   * @param coverAssetKey 목록용 포스터 S3 키
   * @param bannerAssetKey 배너용 포스터 S3 키
   */
  public record TitleSeed(
      long id,
      long tmdbId,
      String titleKo,
      String titleEn,
      Long animeId,
      String coverAssetKey,
      String bannerAssetKey) {}

  /**
   * OTT 작품 행 시드 값.
   *
   * @param id 행 ID — 넷플릭스는 작품 ID, TVING·쿠팡플레이는 고정 ID
   * @param cowatchTitleId 같이보기 작품 ID
   * @param provider OTT 이름
   * @param externalId OTT 작품 코드(넷플릭스는 시드 전용 음수 글자)
   * @param attachOrder 붙인 순서
   * @param version TVING 판({@code SUB}·{@code DUB}). 넷플릭스·쿠팡플레이는 null
   * @param bundleCode TVING 묶음 코드. 넷플릭스·쿠팡플레이는 null
   */
  public record OttTitleSeed(
      long id,
      long cowatchTitleId,
      String provider,
      String externalId,
      int attachOrder,
      String version,
      String bundleCode) {}

  /**
   * 회차 링크 행 시드 값.
   *
   * @param cowatchEpisodeId 같이보기 회차 ID
   * @param provider OTT 이름
   * @param videoId 영상 코드
   * @param ottTitleRef 링크를 찾은 OTT 작품 행
   * @param runtimeSec OTT 길이(초). 넷플릭스는 null(회차 길이를 쓴다, LD-1)
   * @param openingStartSec 오프닝 시작(초)
   * @param openingEndSec 오프닝 끝(초)
   * @param recapStartSec 요약 시작(초)
   * @param recapEndSec 요약 끝(초)
   */
  public record EpisodeLinkSeed(
      long cowatchEpisodeId,
      String provider,
      String videoId,
      long ottTitleRef,
      Integer runtimeSec,
      Integer openingStartSec,
      Integer openingEndSec,
      Integer recapStartSec,
      Integer recapEndSec) {}

  /**
   * 회차 행 시드 값.
   *
   * @param id 같이보기 회차 ID
   * @param cowatchTitleId 같이보기 작품 ID
   * @param seasonNumber 같이보기 시즌. TMDB 원래 시즌·자동 시즌도 이 값이다
   * @param episodeNumber 같이보기 시즌 안 화. TMDB 원래 화·자동 화도 이 값이다
   * @param cumulativeNumber 작품 안 통산 번호
   * @param tmdbRuntimeMin TMDB 러닝타임(분)
   * @param runtimeSec 러닝타임(초)
   * @param runtimeSource 러닝타임 출처
   * @param netflixVideoId 넷플릭스 회차 ID
   * @param netflixTitleRef 링크를 찾은 넷플릭스 작품 행
   * @param linkSource 링크 출처
   * @param episodeId 이은 우리 회차 ID
   */
  public record EpisodeSeed(
      long id,
      long cowatchTitleId,
      int seasonNumber,
      int episodeNumber,
      int cumulativeNumber,
      Integer tmdbRuntimeMin,
      Integer runtimeSec,
      String runtimeSource,
      Long netflixVideoId,
      Long netflixTitleRef,
      String linkSource,
      Long episodeId) {}
}
