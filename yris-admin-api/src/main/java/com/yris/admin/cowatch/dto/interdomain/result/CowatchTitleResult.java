package com.yris.admin.cowatch.dto.interdomain.result;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 작품 조회 한 벌 — GET 작품 조회와 모든 쓰기 응답의 {@code result}가 같은 모양이다(SPEC §3.1·§3.3, ARCH §5.1).
 *
 * <p>쓰기 트랜잭션 안에서 만들고 {@code anime.registrationTmdbId}만 커밋 뒤 guide_gen에서 읽어 채운다(§5.4).
 *
 * @param kind {@code TV}·{@code MOVIE} — 영화는 시즌 1·1화인 회차 하나다(SD-32)
 * @param coverAssetUrl 목록용 포스터 주소. 키나 에셋 주소가 없으면 null
 * @param bannerAssetUrl 배너용 포스터 주소. 키나 에셋 주소가 없으면 null — 어드민은 실제 상태를 보여 주므로 목록용으로 대신 채우지 않는다
 * @param status {@code OK}·{@code INCOMPLETE}·{@code FAILED} — 조회 때 계산한다(LD-6)
 * @param autoRefresh 정기 갱신 켜짐 — 정기 갱신 화면의 대상(SD-40)
 * @param lastError 마지막 수집이 실패했을 때만 값
 * @param anime 이은 우리 작품. 잇지 않았으면 null
 * @param tmdbEpisodeGroup 고른 TMDB 에피소드 그룹. 없으면 null(SD-35)
 * @param episodes 지우지 않은 회차 전부, 통산 순(= 같이보기 (시즌, 화) 순)
 * @param netflixTitles 옛 칸 — 새 표의 넷플릭스 행에서 채운다(SPEC-FDH-409-admin §3.3)
 * @param ottTitles 지우지 않은 OTT 작품 전부 — 넷플릭스 먼저, OTT 안은 붙인 순
 * @param ottStatus 늘 셋 — 넷플릭스 → TVING → 쿠팡플레이
 */
public record CowatchTitleResult(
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

  public CowatchTitleResult {
    netflixTitles = List.copyOf(netflixTitles);
    ottTitles = List.copyOf(ottTitles);
    ottStatus = List.copyOf(ottStatus);
    episodes = List.copyOf(episodes);
  }

  /** 등록 TMDB 식별자를 채운 같은 결과 — 우리 작품이 없으면 그대로다. */
  public CowatchTitleResult withRegistrationTmdbId(Long registrationTmdbId) {
    if (anime == null) {
      return this;
    }
    return new CowatchTitleResult(
        cowatchTitleId,
        tmdbId,
        kind,
        titleKo,
        titleEn,
        coverAssetUrl,
        bannerAssetUrl,
        status,
        published,
        upcomingSkipped,
        autoRefresh,
        lastCollectedAt,
        lastCollectedBy,
        lastError,
        netflixTitles,
        ottTitles,
        ottStatus,
        new Anime(anime.animeId(), registrationTmdbId),
        tmdbEpisodeGroup,
        episodes);
  }

  /**
   * 옛 칸 — 작품 칸 단계가 {@code TMDB}일 때만 싣는다. OTT 실패는 {@link OttStatus#lastError}다.
   *
   * @param stage {@code TMDB}
   * @param at 작품 조회에만 싣는 값 — {@code lastCollectedAt}과 같다
   */
  public record LastError(String stage, String code, String message, Instant at) {}

  /** 붙은 넷플릭스 작품 하나 — 붙인 순. 넷플릭스 제목은 없다(NFR-2). */
  public record NetflixTitle(
      long netflixTitleId, String foundBy, boolean titleMismatch, List<Long> leftoverVideoIds) {

    public NetflixTitle {
      leftoverVideoIds = List.copyOf(leftoverVideoIds);
    }
  }

  /**
   * 붙은 OTT 작품 하나(SPEC-FDH-409-admin §3.3). OTT 제목은 없다(NFR-3).
   *
   * @param provider {@code NETFLIX}·{@code TVING}·{@code COUPANG_PLAY}
   * @param titleId 외부 ID 문자열
   * @param foundBy {@code WIKIDATA}·{@code MANUAL}·{@code SEARCH}
   * @param version {@code SUB}·{@code DUB} — 넷플릭스는 null
   * @param bundleCode 묶음 코드, 없으면 null
   * @param startCowatchEpisodeId 저장값(요청 그대로), 없으면 null
   */
  public record OttTitle(
      String provider,
      String titleId,
      String foundBy,
      String version,
      String bundleCode,
      Long startCowatchEpisodeId,
      boolean titleMismatch,
      List<String> leftoverVideoIds) {

    public OttTitle {
      leftoverVideoIds = List.copyOf(leftoverVideoIds);
    }
  }

  /**
   * 작품 × OTT 하나의 상태(SPEC-FDH-409-admin §3.3·§5.4) — 목록 항목도 같은 모양이다.
   *
   * @param titleCount 그 OTT의 지우지 않은 OTT 작품 수
   * @param linkCount 지우지 않은 회차 중 그 OTT 링크 코드가 있는 수
   * @param missing {@code titleCount > 0}이고 {@code linkCount < 회차 수}
   * @param lastError 붙은 OTT의 상태 행 오류. 그 밖 null
   * @param lastCollectedAt 상태 행의 마지막 성공 시각, 없으면 null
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
   * @param at 상태 행 {@code last_error_at}
   */
  public record OttError(String stage, String code, String message, Instant at) {}

  /**
   * 회차 한 줄의 OTT 링크 행 하나.
   *
   * @param videoId 사라짐이면 null
   * @param titleId 출처 OTT 작품 외부 ID
   * @param linkSource {@code AUTO}·{@code MANUAL} — 사라짐이면 null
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

  /**
   * @param registrationTmdbId 철회하지 않은 파이프라인 등록의 TMDB 식별자. 없거나 읽기 실패면 null(SD-6)
   */
  public record Anime(long animeId, Long registrationTmdbId) {}

  /** 고른 TMDB 에피소드 그룹 — ID(24자)와 TMDB 이름. */
  public record EpisodeGroup(String groupId, String name) {}

  /**
   * 회차 한 줄.
   *
   * @param seasonNumber 같이보기 시즌(어드민이 정한 번호, 기본 TMDB)
   * @param numberSource {@code TMDB}(자동 번호를 따름)·{@code MANUAL}(직접 고친 번호, 직접 추가한 회차)
   * @param autoSeasonNumber 자동 번호 — 직접 추가한 회차면 null
   * @param tmdbSeasonNumber TMDB 원래 번호 — 직접 추가한 회차면 null
   * @param manuallyAdded 직접 추가한 회차면 참
   * @param runtimeSource {@code TMDB}·{@code MANUAL}·null
   * @param netflixTitleId 링크(사라진 링크 포함)를 준 넷플릭스 작품
   * @param linkSource {@code AUTO}·{@code MANUAL} — 빈 칸·사라진 회차는 null
   * @param goneVideoId 넷플릭스에서 사라진 회차면 그 옛 ID
   * @param episodeId 이은 우리 회차
   * @param links 그 회차 링크 행 — 넷플릭스 → TVING → 쿠팡플레이. 옛 넷플릭스 칸은 넷플릭스 행에서 채운다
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
      List<Link> links) {

    public Episode {
      links = List.copyOf(links);
    }
  }
}
