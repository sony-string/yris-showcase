package com.yris.cowatch.catalog.repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 같이보기 작품·회차 읽기. 쓰기 메서드를 두지 않는다 — 표의 쓰기 주체는 어드민이다({@code yris_cowatch}를 직접 쓴다).
 *
 * <p>{@link JdbcClient}인 이유: 표 정의(마이그레이션)만 있고 엔티티가 없으며, 검색은 DB 함수 {@code cowatch_search_norm}과 CTE로
 * 이루어진 네이티브 문면이다. core의 작품 검색과 같은 모양으로 둬야 두 검색의 규칙이 어긋날 때 한눈에 보인다.
 *
 * <p>회차 제목과 작품 안 통산 번호는 SELECT하지 않는다 — 응답에 싣지 않는 칸은 읽지도 않는다.
 */
@Repository
public class CatalogQueryRepository {

  /** 한 쪽의 작품 수. 요청으로 바꿀 수 없다. */
  public static final int PAGE_SIZE = 20;

  /**
   * 공개이고 지우지 않은 작품 한 행과 지우지 않은 회차 전부, 그 회차의 영상 코드 있는 링크 행을 한 문장으로 읽는다 — 어드민 저장과 겹쳐도 반쪽 결과가 나오지 않는다.
   * 회차가 없으면 회차 칸이 전부 NULL인 한 행이 오고, 링크가 없는 회차는 링크 칸이 전부 NULL인 한 행이 온다. 회차 하나에 링크가 여럿이면 행이 여럿이라 정렬에
   * 회차 ID를 더해 회차 행 묶음을 모은다.
   *
   * <p>회차 표의 넷플릭스 칸(옛 칸)은 읽지 않는다 — 링크의 정본은 링크 표다(SPEC-FDH-409-cowatch-api §3.3). OTT 작품 코드·제목도 읽지
   * 않는다.
   */
  private static final String FIND_DETAIL =
      """
      SELECT t.id, t.anime_id, t.title_ko, t.title_en, t.cover_asset_key, t.banner_asset_key,
             e.id AS episode_row_id, e.season_number, e.episode_number,
             e.episode_id, e.runtime_sec,
             l.provider, l.video_id, l.runtime_sec AS link_runtime_sec,
             l.opening_start_sec, l.opening_end_sec, l.recap_start_sec, l.recap_end_sec
        FROM cowatch_title t
        LEFT JOIN cowatch_episode e
          ON e.cowatch_title_id = t.id AND e.deleted_at IS NULL
        LEFT JOIN cowatch_episode_link l
          ON l.cowatch_episode_id = e.id AND l.video_id IS NOT NULL
       WHERE t.id = :id AND t.published AND t.deleted_at IS NULL
       ORDER BY e.season_number, e.episode_number, e.id
      """;

  /**
   * 검색 대상과 순위. 정규화·매칭은 전부 DB 함수 한 곳에 산다 — 애플리케이션이 규칙을 다시 만들지 않는다. 등급은 0 완전 → 1 앞부분 → 2 부분 일치이고 한
   * 작품이 한·영 두 축으로 걸려도 가장 좋은 등급 하나로 모은다.
   *
   * <p>매칭이 {@code LIKE}가 아니라 {@code position()}이라 검색어의 {@code %}·{@code _}가 와일드카드가 되지 않는다(정규화가 구두점을
   * 지우므로 그 두 글자는 애초에 매칭에 남지 않는다).
   */
  private static final String SEARCH_CTE =
      """
      WITH input AS (
        SELECT coalesce(cowatch_search_norm(:query), '') AS nq
      ),
      target AS (
        SELECT id, anime_id, title_ko, title_en, cover_asset_key,
               coalesce(nullif(btrim(title_ko), ''),
                        nullif(btrim(title_en), '')) AS name_key
          FROM cowatch_title
         WHERE published AND deleted_at IS NULL
      ),
      graded AS (
        SELECT x.id,
               min(CASE WHEN x.tgt = i.nq THEN 0
                        WHEN position(i.nq IN x.tgt) = 1 THEN 1
                        ELSE 2 END) AS grade
          FROM (SELECT id, cowatch_search_norm(title_ko) AS tgt FROM target
                UNION ALL
                SELECT id, cowatch_search_norm(title_en) FROM target) x
         CROSS JOIN input i
         WHERE i.nq <> '' AND x.tgt IS NOT NULL
           AND position(i.nq IN x.tgt) > 0
         GROUP BY x.id
      )
      """;

  /**
   * 일치 순위 → 가이드 있는 작품(우리 작품에 이은 작품) → 이름 → ID 순. 이름은 한국어 정렬 규칙으로 비교한다 — DB 기본 규칙은 한글을 가나다순으로 놓지
   * 않는다. 이름 없는 작품은 같은 묶음(가이드 있음·없음) 안에서 맨 뒤.
   */
  private static final String SEARCH_PAGE =
      SEARCH_CTE
          + """
          SELECT t.id, t.anime_id, t.title_ko, t.title_en, t.cover_asset_key
            FROM target t
           CROSS JOIN input i
            LEFT JOIN graded g ON g.id = t.id
           WHERE i.nq = '' OR g.id IS NOT NULL
           ORDER BY CASE WHEN i.nq = '' THEN 0 ELSE g.grade END,
                    t.anime_id IS NULL,
                    t.name_key COLLATE "ko-x-icu" NULLS LAST, t.id
           LIMIT %d OFFSET :offset
          """
              .formatted(PAGE_SIZE);

  private static final String SEARCH_COUNT =
      SEARCH_CTE
          + """
          SELECT count(*)
            FROM target t
           CROSS JOIN input i
            LEFT JOIN graded g ON g.id = t.id
           WHERE i.nq = '' OR g.id IS NOT NULL
          """;

  private final JdbcClient jdbcClient;

  public CatalogQueryRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /**
   * 공개이고 지우지 않은 작품과 그 회차.
   *
   * @param cowatchTitleId 같이보기 작품 ID
   * @return 작품이 없거나 비공개거나 지웠으면 empty. 회차는 (시즌, 화) 순
   */
  public Optional<TitleDetailRow> findPublishedDetail(long cowatchTitleId) {
    return jdbcClient
        .sql(FIND_DETAIL)
        .param("id", cowatchTitleId)
        .query(
            rs -> {
              if (!rs.next()) {
                return Optional.<TitleDetailRow>empty();
              }
              TitleRow title =
                  new TitleRow(
                      rs.getLong("id"),
                      rs.getObject("anime_id", Long.class),
                      rs.getString("title_ko"),
                      rs.getString("title_en"));
              String coverAssetKey = rs.getString("cover_asset_key");
              String bannerAssetKey = rs.getString("banner_asset_key");
              List<EpisodeRow> episodes = new ArrayList<>();
              EpisodeRow current = null;
              List<LinkRow> links = new ArrayList<>();
              do {
                Long episodeRowId = rs.getObject("episode_row_id", Long.class);
                if (episodeRowId == null) {
                  continue;
                }
                if (current == null || current.id() != episodeRowId) {
                  if (current != null) {
                    episodes.add(current.withLinks(links));
                  }
                  current =
                      new EpisodeRow(
                          episodeRowId,
                          rs.getInt("season_number"),
                          rs.getInt("episode_number"),
                          rs.getObject("episode_id", Long.class),
                          rs.getObject("runtime_sec", Integer.class),
                          List.of());
                  links = new ArrayList<>();
                }
                String videoId = rs.getString("video_id");
                if (videoId != null) {
                  links.add(
                      new LinkRow(
                          rs.getString("provider"),
                          videoId,
                          rs.getObject("link_runtime_sec", Integer.class),
                          rs.getObject("opening_start_sec", Integer.class),
                          rs.getObject("opening_end_sec", Integer.class),
                          rs.getObject("recap_start_sec", Integer.class),
                          rs.getObject("recap_end_sec", Integer.class)));
                }
              } while (rs.next());
              if (current != null) {
                episodes.add(current.withLinks(links));
              }
              return Optional.of(
                  new TitleDetailRow(title, coverAssetKey, bannerAssetKey, List.copyOf(episodes)));
            });
  }

  /**
   * 검색어에 맞는 공개 작품 한 쪽 — 순위, 이름, ID 순.
   *
   * @param query 검색어. null이거나 정규화 뒤 빈 값이면 대상 전부
   * @param offset 건너뛸 작품 수
   */
  public List<TitleListRow> searchPublished(String query, long offset) {
    return jdbcClient
        .sql(SEARCH_PAGE)
        .param("query", query)
        .param("offset", offset)
        .query(
            (rs, rowNum) ->
                new TitleListRow(
                    rs.getLong("id"),
                    rs.getObject("anime_id", Long.class),
                    rs.getString("title_ko"),
                    rs.getString("title_en"),
                    rs.getString("cover_asset_key")))
        .list();
  }

  /**
   * {@link #searchPublished}와 같은 조건에 맞는 작품 수.
   *
   * @param query 검색어. null이거나 정규화 뒤 빈 값이면 대상 전부
   */
  public long countPublished(String query) {
    return jdbcClient.sql(SEARCH_COUNT).param("query", query).query(Long.class).single();
  }

  /**
   * 작품 행 — 목록과 상세가 함께 쓰는 칸.
   *
   * @param id 같이보기 작품 ID
   * @param animeId 이은 우리 작품 ID, 없으면 null
   * @param titleKo 한국어 작품명 원문
   * @param titleEn 영어 작품명 원문
   */
  public record TitleRow(long id, Long animeId, String titleKo, String titleEn) {}

  /**
   * 목록 행 — 작품 행 칸에 목록용 커버 키를 더한다.
   *
   * @param id 같이보기 작품 ID
   * @param animeId 이은 우리 작품 ID, 없으면 null
   * @param titleKo 한국어 작품명 원문
   * @param titleEn 영어 작품명 원문
   * @param coverAssetKey 목록용 포스터(16:9) S3 키, 없으면 null
   */
  public record TitleListRow(
      long id, Long animeId, String titleKo, String titleEn, String coverAssetKey) {}

  /**
   * 회차 행 — 응답에 싣는 칸만.
   *
   * @param id 같이보기 회차 ID
   * @param seasonNumber TMDB 시즌
   * @param episodeNumber TMDB 시즌 안 화
   * @param episodeId 이은 우리 회차 ID, 없으면 null
   * @param runtimeSec 러닝타임(초), 없으면 null
   * @param links 영상 코드가 있는 링크 행(빈 칸·사라짐 모양은 빠짐). 순서는 정하지 않는다
   */
  public record EpisodeRow(
      long id,
      int seasonNumber,
      int episodeNumber,
      Long episodeId,
      Integer runtimeSec,
      List<LinkRow> links) {

    public EpisodeRow {
      links = List.copyOf(links);
    }

    EpisodeRow withLinks(List<LinkRow> rows) {
      return new EpisodeRow(id, seasonNumber, episodeNumber, episodeId, runtimeSec, rows);
    }
  }

  /**
   * 링크 행 — 영상 코드가 있는 행만 읽는다.
   *
   * @param provider OTT 이름({@code NETFLIX}·{@code TVING}·{@code COUPANG_PLAY}, DB CHECK)
   * @param videoId 영상 코드
   * @param runtimeSec 링크 길이(초), 없으면 null
   * @param openingStartSec 오프닝 시작(초), 없으면 null
   * @param openingEndSec 오프닝 끝(초), 없으면 null
   * @param recapStartSec 요약 시작(초), 없으면 null
   * @param recapEndSec 요약 끝(초), 없으면 null
   */
  public record LinkRow(
      String provider,
      String videoId,
      Integer runtimeSec,
      Integer openingStartSec,
      Integer openingEndSec,
      Integer recapStartSec,
      Integer recapEndSec) {}

  /**
   * 상세 한 건.
   *
   * @param title 작품 행
   * @param coverAssetKey 목록용 포스터 S3 키, 없으면 null
   * @param bannerAssetKey 배너용 포스터 S3 키, 없으면 null
   * @param episodes (시즌, 화) 순 회차, 없으면 빈 목록
   */
  public record TitleDetailRow(
      TitleRow title, String coverAssetKey, String bannerAssetKey, List<EpisodeRow> episodes) {}
}
