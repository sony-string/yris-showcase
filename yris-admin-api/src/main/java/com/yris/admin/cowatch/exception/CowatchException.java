package com.yris.admin.cowatch.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 같이보기 작품 수집·관리가 내는 실패 전부 — 코드마다 클래스를 두지 않고 팩토리로 갈래를 연다.
 *
 * <p>{@code detail}은 진단용 영문이고 입력 원문·넷플릭스 제목을 싣지 않는다(SPEC §3.1, NFR-2). 확장 필드는 값이 null이어도 키를 둔다.
 */
public class CowatchException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private CowatchException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  private CowatchException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  public static CowatchException invalidRequest(String detail) {
    return new CowatchException(ErrorCode.INVALID_REQUEST, detail);
  }

  public static CowatchException invalidQuery(String detail) {
    return new CowatchException(ErrorCode.INVALID_QUERY, detail);
  }

  public static CowatchException titleNotFound(long cowatchTitleId) {
    return new CowatchException(
        ErrorCode.COWATCH_TITLE_NOT_FOUND, "cowatch title %d".formatted(cowatchTitleId));
  }

  public static CowatchException episodeNotFound(long cowatchTitleId, long cowatchEpisodeId) {
    return new CowatchException(
        ErrorCode.COWATCH_EPISODE_NOT_FOUND,
        "cowatch episode %d of title %d".formatted(cowatchEpisodeId, cowatchTitleId));
  }

  /** 같은 TMDB 작품이 이미 있다. 확장 필드 {@code cowatchTitleId}는 그 작품이다. */
  public static CowatchException titleExists(long tmdbId, Long existingCowatchTitleId) {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("cowatchTitleId", existingCowatchTitleId);
    return new CowatchException(
        ErrorCode.COWATCH_TITLE_EXISTS,
        "tmdb title %d is already a cowatch title".formatted(tmdbId),
        properties);
  }

  public static CowatchException titlePublished(long cowatchTitleId) {
    return new CowatchException(
        ErrorCode.COWATCH_TITLE_PUBLISHED,
        "cowatch title %d is published — unpublish it first".formatted(cowatchTitleId));
  }

  public static CowatchException netflixEpisodeInUse(String detail) {
    return new CowatchException(ErrorCode.NETFLIX_EPISODE_IN_USE, detail);
  }

  public static CowatchException episodeLinkConflict(String detail) {
    return new CowatchException(ErrorCode.EPISODE_LINK_CONFLICT, detail);
  }

  public static CowatchException netflixTitleAlreadyAttached(long netflixTitleId) {
    return new CowatchException(
        ErrorCode.NETFLIX_TITLE_ALREADY_ATTACHED,
        "netflix title %d is already attached".formatted(netflixTitleId));
  }

  public static CowatchException netflixTitleNotAttached(long netflixTitleId) {
    return new CowatchException(
        ErrorCode.NETFLIX_TITLE_NOT_ATTACHED,
        "netflix title %d is not attached".formatted(netflixTitleId));
  }

  /**
   * 넷플릭스 입력 거부 — 서버가 직접 내는 것은 직접 넣기의 {@code OTHER_TITLE}·{@code NO_ATTACHED_TITLE}뿐이다(§3.6).
   *
   * @param reason 확장 필드 {@code reason}
   * @param netflixTitleId 확장 필드 {@code netflixTitleId} — 이 API는 늘 null
   */
  public static CowatchException netflixInputRejected(
      NetflixRejectReason reason, Long netflixTitleId, String detail) {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("reason", reason.name());
    properties.put("netflixTitleId", netflixTitleId);
    return new CowatchException(ErrorCode.NETFLIX_INPUT_REJECTED, detail, properties);
  }

  public static CowatchException tvingEpisodeInUse(String detail) {
    return new CowatchException(ErrorCode.TVING_EPISODE_IN_USE, detail);
  }

  /** 이미 붙은 TVING 작품 — 확장 필드 {@code tvingTitleId}. */
  public static CowatchException tvingTitleAlreadyAttached(String tvingTitleId) {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("tvingTitleId", tvingTitleId);
    return new CowatchException(
        ErrorCode.TVING_TITLE_ALREADY_ATTACHED,
        "tving title %s is already attached".formatted(tvingTitleId),
        properties);
  }

  public static CowatchException tvingTitleNotAttached(String tvingTitleId) {
    return new CowatchException(
        ErrorCode.TVING_TITLE_NOT_ATTACHED,
        "tving title %s is not attached".formatted(tvingTitleId));
  }

  /**
   * 붙은 TVING 작품의 판과 다르다(SD-13).
   *
   * @param attachedVersion 확장 필드 {@code version} — 붙은 판 {@code SUB}·{@code DUB}
   */
  public static CowatchException tvingVersionConflict(String attachedVersion) {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("version", attachedVersion);
    return new CowatchException(
        ErrorCode.TVING_VERSION_CONFLICT,
        "another version (%s) is already attached".formatted(attachedVersion),
        properties);
  }

  /**
   * TVING 입력 거부(SPEC-FDH-409-admin §3.4).
   *
   * @param reason 확장 필드 {@code reason}
   * @param tvingTitleId 확장 필드 {@code tvingTitleId} — 서버가 내는 갈래는 늘 null
   */
  public static CowatchException tvingInputRejected(
      TvingRejectReason reason, String tvingTitleId, String detail) {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("reason", reason.name());
    properties.put("tvingTitleId", tvingTitleId);
    return new CowatchException(ErrorCode.TVING_INPUT_REJECTED, detail, properties);
  }

  public static CowatchException coupangPlayEpisodeInUse(String detail) {
    return new CowatchException(ErrorCode.COUPANG_PLAY_EPISODE_IN_USE, detail);
  }

  /** 이미 붙은 쿠팡플레이 작품 — 확장 필드 {@code coupangPlayTitleId}. */
  public static CowatchException coupangPlayTitleAlreadyAttached(String coupangPlayTitleId) {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("coupangPlayTitleId", coupangPlayTitleId);
    return new CowatchException(
        ErrorCode.COUPANG_PLAY_TITLE_ALREADY_ATTACHED,
        "coupang play title %s is already attached".formatted(coupangPlayTitleId),
        properties);
  }

  public static CowatchException coupangPlayTitleNotAttached(String coupangPlayTitleId) {
    return new CowatchException(
        ErrorCode.COUPANG_PLAY_TITLE_NOT_ATTACHED,
        "coupang play title %s is not attached".formatted(coupangPlayTitleId));
  }

  /**
   * 쿠팡플레이 입력 거부(TVING {@link #tvingInputRejected}와 같은 꼴).
   *
   * @param reason 확장 필드 {@code reason}
   * @param coupangPlayTitleId 확장 필드 {@code coupangPlayTitleId} — 서버가 내는 갈래는 늘 null
   */
  public static CowatchException coupangPlayInputRejected(
      CoupangPlayRejectReason reason, String coupangPlayTitleId, String detail) {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("reason", reason.name());
    properties.put("coupangPlayTitleId", coupangPlayTitleId);
    return new CowatchException(ErrorCode.COUPANG_PLAY_INPUT_REJECTED, detail, properties);
  }

  /** TMDB에 그 TV 작품이 없다 — 미리보기·작품 추가는 이 슬러그로 404다. 다시 받기는 흐름이 502로 바꾼다. */
  public static CowatchException tmdbTitleNotFound(long tmdbId) {
    return tmdbTitleNotFound("tv", tmdbId);
  }

  /**
   * TMDB에 그 작품이 없다 — 종류별 주소로 말한다.
   *
   * @param kindPath TMDB 주소의 종류 마디 — {@code tv}·{@code movie}
   */
  public static CowatchException tmdbTitleNotFound(String kindPath, long tmdbId) {
    return new CowatchException(
        ErrorCode.NOT_FOUND, "tmdb %s %d not found (404)".formatted(kindPath, tmdbId));
  }

  public static CowatchException tmdbUnavailable(String detail) {
    return new CowatchException(ErrorCode.TMDB_UNAVAILABLE, detail);
  }

  public static CowatchException collectTimeout(String detail) {
    return new CowatchException(ErrorCode.COLLECT_TIMEOUT, detail);
  }

  /**
   * 정해질 같이보기 번호가 겹친다(SD-38).
   *
   * @param conflicts 확장 필드 {@code conflicts} — 겹친 번호마다 {@code {seasonNumber, episodeNumber,
   *     episodes: [{cowatchEpisodeId, tmdbSeasonNumber, tmdbEpisodeNumber}]}}
   */
  public static CowatchException episodeNumberConflict(List<Map<String, Object>> conflicts) {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("conflicts", List.copyOf(conflicts));
    return new CowatchException(
        ErrorCode.COWATCH_EPISODE_NUMBER_CONFLICT,
        "%d episode number(s) would be used twice".formatted(conflicts.size()),
        properties);
  }

  public static CowatchException titleIsMovie(long cowatchTitleId) {
    return new CowatchException(
        ErrorCode.COWATCH_TITLE_IS_MOVIE,
        "cowatch title %d is a movie — it has one episode".formatted(cowatchTitleId));
  }

  public static CowatchException episodeNotDeletable(long cowatchEpisodeId) {
    return new CowatchException(
        ErrorCode.COWATCH_EPISODE_NOT_DELETABLE,
        "cowatch episode %d is a TMDB episode — only manually added episodes can be deleted"
            .formatted(cowatchEpisodeId));
  }

  public static CowatchException episodeGroupNotFound(String groupId, long tmdbId) {
    return new CowatchException(
        ErrorCode.TMDB_EPISODE_GROUP_NOT_FOUND,
        "tmdb episode group %s is not a group of tmdb tv %d".formatted(groupId, tmdbId));
  }

  /**
   * 고른 그룹으로 번호를 매길 수 없다(LD-18).
   *
   * @param reason 확장 필드 {@code reason} — {@code MIXED_SPECIALS}·{@code DUPLICATE_EPISODE}·{@code
   *     NO_MAIN_EPISODES}
   */
  public static CowatchException episodeGroupUnusable(String groupId, String reason) {
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("reason", reason);
    return new CowatchException(
        ErrorCode.TMDB_EPISODE_GROUP_UNUSABLE,
        "tmdb episode group %s is unusable: %s".formatted(groupId, reason),
        properties);
  }

  public static CowatchException animeNotFound(long animeId) {
    return new CowatchException(ErrorCode.ANIME_NOT_FOUND, "anime %d".formatted(animeId));
  }

  public static CowatchException upstreamUnavailable(String detail) {
    return new CowatchException(ErrorCode.UPSTREAM_UNAVAILABLE, detail);
  }

  public static CowatchException coverUploadFailed(String detail) {
    return new CowatchException(ErrorCode.COVER_UPLOAD_FAILED, detail);
  }
}
