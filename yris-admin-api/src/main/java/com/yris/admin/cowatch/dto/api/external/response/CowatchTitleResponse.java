package com.yris.admin.cowatch.dto.api.external.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 작품 조회 — GET 작품 조회와 모든 쓰기 응답의 {@code result}가 이 한 벌이다(SPEC §3.1·§3.3). 값이 없어도 키는 null로 둔다.
 *
 * @param kind {@code TV}·{@code MOVIE}
 * @param coverAssetUrl 목록용 포스터(16:9) 주소, 없으면 null
 * @param bannerAssetUrl 메인 배너용 포스터(5:2) 주소, 없으면 null — 목록용으로 대신 채우지 않는다
 * @param status {@code OK}·{@code INCOMPLETE}·{@code FAILED}
 * @param autoRefresh 정기 갱신 켜짐
 * @param lastError 마지막 수집이 실패했을 때만
 * @param anime 이은 우리 작품이 없으면 null
 * @param tmdbEpisodeGroup 고른 TMDB 에피소드 그룹, 없으면 null
 * @param lastError 옛 칸 — TMDB 실패만(SPEC-FDH-409-admin §3.3)
 * @param netflixTitles 옛 칸 — 새 표의 넷플릭스 행에서 채운다
 * @param ottTitles 지우지 않은 OTT 작품 — 넷플릭스 먼저, OTT 안은 붙인 순
 * @param ottStatus 늘 셋 — 넷플릭스 → TVING → 쿠팡플레이
 */
public record CowatchTitleResponse(
    long cowatchTitleId,
    long tmdbId,
    String kind,
    String titleKo,
    String titleEn,
    String coverAssetUrl,
    String bannerAssetUrl,
    String status,
    boolean published,
    int upcomingSkipped,
    boolean autoRefresh,
    Instant lastCollectedAt,
    String lastCollectedBy,
    LastError lastError,
    List<NetflixTitle> netflixTitles,
    List<OttTitle> ottTitles,
    List<OttStatus> ottStatus,
    Anime anime,
    EpisodeGroup tmdbEpisodeGroup,
    List<Episode> episodes) {

  /**
   * @param at 작품 조회에만 — {@code lastCollectedAt}과 같다
   */
  public record LastError(String stage, String code, String message, Instant at) {}

  public record NetflixTitle(
      long netflixTitleId, String foundBy, boolean titleMismatch, List<Long> leftoverVideoIds) {}

  /**
   * @param provider {@code NETFLIX}·{@code TVING}·{@code COUPANG_PLAY}
   * @param foundBy {@code WIKIDATA}·{@code MANUAL}·{@code SEARCH}
   * @param version {@code SUB}·{@code DUB} — 넷플릭스는 null
   */
  public record OttTitle(
      String provider,
      String titleId,
      String foundBy,
      String version,
      String bundleCode,
      Long startCowatchEpisodeId,
      boolean titleMismatch,
      List<String> leftoverVideoIds) {}

  /**
   * 작품 × OTT 상태 — 목록 항목도 같은 모양이다.
   *
   * @param lastError 붙은 OTT의 상태 행 오류, 그 밖 null
   * @param lastCollectedAt 상태 행 마지막 성공 시각, 없으면 null
   */
  public record OttStatus(
      String provider,
      long titleCount,
      long linkCount,
      boolean missing,
      OttError lastError,
      Instant lastCollectedAt) {}

  /**
   * @param stage 그 OTT 이름
   */
  public record OttError(String stage, String code, String message, Instant at) {}

  /**
   * 회차의 OTT 링크 행 하나.
   *
   * @param videoId 사라짐이면 null
   * @param linkSource 사라짐이면 null
   * @param goneVideoId 사라짐이 아니면 null
   * @param runtimeSec 링크 행 값 그대로 — 넷플릭스는 늘 null
   */
  public record Link(
      String provider,
      String videoId,
      String titleId,
      String linkSource,
      String goneVideoId,
      Integer runtimeSec) {}

  public record Anime(long animeId, Long registrationTmdbId) {}

  public record EpisodeGroup(String groupId, String name) {}

  /**
   * @param numberSource {@code TMDB}·{@code MANUAL}
   * @param autoSeasonNumber 직접 추가한 회차면 null — {@code tmdb*}도 같다
   * @param links 그 회차 링크 행 — 넷플릭스 → TVING → 쿠팡플레이, 없으면 빈 배열
   */
  public record Episode(
      long cowatchEpisodeId,
      int cumulativeNumber,
      int seasonNumber,
      int episodeNumber,
      String numberSource,
      Integer autoSeasonNumber,
      Integer autoEpisodeNumber,
      Integer tmdbSeasonNumber,
      Integer tmdbEpisodeNumber,
      boolean manuallyAdded,
      String titleKo,
      String titleEn,
      LocalDate airDate,
      Integer tmdbRuntimeMin,
      Integer runtimeSec,
      String runtimeSource,
      Long netflixVideoId,
      Long netflixTitleId,
      String linkSource,
      Long goneVideoId,
      boolean tmdbMissing,
      Long episodeId,
      List<Link> links) {}
}
