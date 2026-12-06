package com.yris.admin.cowatch.service;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.exception.TvingRejectReason;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Span;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import com.yris.admin.crossdb.cowatch.entity.TvingVersion;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 어드민 확장이 모은 TVING 결과를 화면이 올린 본문의 검사(SPEC-FDH-409-admin §3.2) — 위반은 전부 400 {@code
 * invalid-request}다.
 *
 * <p>넷플릭스 검사기({@link ExtensionUploadValidator})는 그대로 둔다(SD-20). 서버는 TVING에 닿지 않으므로 올린 값의 진위를 확인하지
 * 못한다(SD-10) — 여기서 막는 것은 형식·범위·중복이다.
 *
 * <p>코드 칸은 JSON 문자열만 받는다 — 숫자로 온 {@code 1336142}를 문자열로 바꿔 주지 않는다. 숫자 칸은 원문 노드로 본다(소수·문자열 거절).
 * {@code detail}에는 칸 경로와 규칙만 싣고 값은 싣지 않는다(NFR-3).
 */
final class TvingUploadValidator {

  static final Pattern TITLE_ID = Pattern.compile("P\\d{9}");
  static final Pattern VIDEO_ID = Pattern.compile("E\\d{9}");
  static final Pattern BUNDLE_CODE = Pattern.compile("T\\d{9}");

  /**
   * 영화 코드 {@code M} + 1~9자리 — 영화는 작품 코드와 재생 코드가 같다(FDH-409 SD-40). 옛 영화는 {@code M38433}처럼 짧다. 직접
   * 넣기(T6)·떼기(T8)에서만 받는다.
   */
  static final Pattern MOVIE_ID = Pattern.compile("M\\d{1,9}");

  /** T6 {@code videoId} — 작품 종류를 읽기 전 모양. 종류별 규칙은 {@link LinkUpload#requireKindShape}. */
  private static final Pattern LINK_VIDEO_ID = Pattern.compile("E\\d{9}|M\\d{1,9}");

  /** T6 {@code ownerTvingTitleId}·T8 경로 — 작품 종류를 읽기 전 모양. */
  private static final Pattern LINK_TITLE_ID = Pattern.compile("P\\d{9}|M\\d{1,9}");

  static final int MAX_TITLES = 100;
  static final int MAX_TOTAL_EPISODES = 5_000;
  static final int MAX_SEASON_NO = 10_000;
  static final int MAX_NUMBER = 100_000;
  static final int MAX_TITLE_LENGTH = 500;
  static final int MAX_SEC = 86_400;

  /** T5가 받는 코드 — 확장 TVING 수집의 실패 어휘다. */
  private static final Set<String> REPORTABLE_CODES =
      Set.of(
          ErrorCode.TVING_UNAVAILABLE.getSlug(),
          ErrorCode.TVING_CHANGED.getSlug(),
          ErrorCode.COLLECT_TIMEOUT.getSlug(),
          ErrorCode.TVING_INPUT_REJECTED.getSlug());

  private TvingUploadValidator() {}

  /**
   * T2·T3 한 작품 — 모은 것·판·시작 회차.
   *
   * @param startCowatchEpisodeId 어드민이 고른 시작 회차, 비었으면 null(앞 작품 다음)
   */
  record TitleUpload(CollectedTving collected, TvingVersion version, Long startCowatchEpisodeId) {}

  /**
   * T2·T3 {@code titles} — 1~100개. 같은 작품 두 번, 작품 사이 회차 코드 겹침, 회차 합 5,001개 이상, 섞인 판을 거절한다.
   *
   * @return 요청 순서 그대로
   */
  static List<TitleUpload> titles(JsonNode node) {
    if (node == null || !node.isArray()) {
      throw CowatchException.invalidRequest("titles must be an array");
    }
    if (node.isEmpty() || node.size() > MAX_TITLES) {
      throw CowatchException.invalidRequest("titles must have 1 to %d items".formatted(MAX_TITLES));
    }
    List<TitleUpload> titles = new ArrayList<>(node.size());
    for (int index = 0; index < node.size(); index++) {
      String name = "titles[" + index + "]";
      JsonNode title = requireObject(node.get(index), name);
      CollectedTving collected = collected(title.get("collected"), name + ".collected");
      TvingVersion version = version(title.get("version"), name + ".version");
      Long start =
          optionalInteger(
              title.get("startCowatchEpisodeId"),
              name + ".startCowatchEpisodeId",
              1,
              Long.MAX_VALUE);
      titles.add(new TitleUpload(collected, version, start));
    }
    requireDistinct(titles.stream().map(TitleUpload::collected).toList(), "titles", ".collected");
    if (titles.stream().map(TitleUpload::version).distinct().count() > 1) {
      throw CowatchException.invalidRequest("titles[].version must be the same in one request");
    }
    return List.copyOf(titles);
  }

  /** T4 {@code collected} — 1~100개, 겹침 규칙은 {@code titles}와 같다. */
  static List<CollectedTving> refreshCollected(JsonNode node) {
    if (node == null || !node.isArray()) {
      throw CowatchException.invalidRequest("collected must be an array");
    }
    if (node.isEmpty() || node.size() > MAX_TITLES) {
      throw CowatchException.invalidRequest(
          "collected must have 1 to %d items".formatted(MAX_TITLES));
    }
    List<CollectedTving> collected = new ArrayList<>(node.size());
    for (int index = 0; index < node.size(); index++) {
      collected.add(collected(node.get(index), "collected[" + index + "]"));
    }
    requireDistinct(collected, "collected", "");
    return List.copyOf(collected);
  }

  /**
   * 검사를 마친 T5 본문.
   *
   * @param reason {@code tving-input-rejected}일 때만 값
   * @param tvingTitleId 실패한 붙은 작품, {@code collect-timeout}이면 null일 수 있다
   */
  record RefreshFailure(String code, TvingRejectReason reason, String tvingTitleId) {

    /** {@code last_error_message} — 영문 고정꼴(넷플릭스 선례). */
    String message() {
      return "reported by admin extension: " + code + (reason == null ? "" : " " + reason.name());
    }
  }

  /**
   * T5 본문 — 코드·사유·작품의 조합. 붙은 작품인지는 흐름이 작품을 읽은 뒤 본다.
   *
   * <p>{@code reason}은 {@code tving-input-rejected}일 때만 필수({@code NOT_FOUND})이고 다른 코드에는 오면 안 된다.
   * {@code tvingTitleId}는 {@code collect-timeout}이 아니면 필수다.
   */
  static RefreshFailure refreshFailure(String code, String reason, JsonNode tvingTitleId) {
    if (code == null || !REPORTABLE_CODES.contains(code)) {
      throw CowatchException.invalidRequest(
          "code must be one of tving-unavailable, tving-changed, collect-timeout,"
              + " tving-input-rejected");
    }
    TvingRejectReason rejectReason = null;
    if (ErrorCode.TVING_INPUT_REJECTED.getSlug().equals(code)) {
      if (!TvingRejectReason.NOT_FOUND.name().equals(reason)) {
        throw CowatchException.invalidRequest("reason must be NOT_FOUND for tving-input-rejected");
      }
      rejectReason = TvingRejectReason.NOT_FOUND;
    } else if (reason != null) {
      throw CowatchException.invalidRequest("reason is only allowed with tving-input-rejected");
    }
    String titleId = optionalCode(tvingTitleId, "tvingTitleId", TITLE_ID, "P");
    if (titleId == null && !ErrorCode.COLLECT_TIMEOUT.getSlug().equals(code)) {
      throw CowatchException.invalidRequest(
          "tvingTitleId is required unless code is collect-timeout");
    }
    return new RefreshFailure(code, rejectReason, titleId);
  }

  /**
   * 모양 검사를 마친 T6 본문. 작품 종류별 규칙은 흐름이 작품을 읽은 뒤 {@link #requireKindShape}로 본다.
   *
   * @param ownerTvingTitleId 확장이 확인한 소속 작품, 없으면 null
   * @param version 영화 판(FDH-409 SD-41), 없으면 null
   */
  record LinkUpload(
      String videoId,
      String ownerTvingTitleId,
      Integer runtimeSec,
      Span opening,
      Span recap,
      TvingVersion version) {

    /**
     * 작품 종류별 T6 규칙(FDH-409 SD-40) — 어기면 400.
     *
     * <ul>
     *   <li>{@code TV}: {@code videoId} {@code ^E\d{9}$}, owner {@code ^P\d{9}$} 또는 null, {@code
     *       version} 없음
     *   <li>{@code MOVIE}: {@code videoId} {@code ^M\d{1,9}$}, owner 필수이고 {@code videoId}와 같음,
     *       {@code version} 필수
     * </ul>
     */
    LinkUpload requireKindShape(TitleKind kind) {
      if (kind == TitleKind.MOVIE) {
        if (!MOVIE_ID.matcher(videoId).matches()) {
          throw CowatchException.invalidRequest(
              "videoId must be M followed by 1 to 9 digits for a movie title");
        }
        if (!videoId.equals(ownerTvingTitleId)) {
          throw CowatchException.invalidRequest(
              "ownerTvingTitleId must equal videoId for a movie title");
        }
        if (version == null) {
          throw CowatchException.invalidRequest("version must be SUB or DUB for a movie title");
        }
        return this;
      }
      if (!VIDEO_ID.matcher(videoId).matches()) {
        throw CowatchException.invalidRequest("videoId must be E followed by 9 digits");
      }
      if (ownerTvingTitleId != null && !TITLE_ID.matcher(ownerTvingTitleId).matches()) {
        throw CowatchException.invalidRequest("ownerTvingTitleId must be P followed by 9 digits");
      }
      if (version != null) {
        throw CowatchException.invalidRequest("version must be null for a tv title");
      }
      return this;
    }
  }

  /**
   * T6 본문 모양 — 회차 칸 규칙은 {@code collected} 회차와 같다. 코드는 TV·영화 둘 다의 모양({@code E}·{@code M}, {@code
   * P}·{@code M})까지만 보고, {@code version}은 null·{@code SUB}·{@code DUB}만 받는다.
   */
  static LinkUpload link(
      JsonNode videoId,
      JsonNode ownerTvingTitleId,
      JsonNode runtimeSec,
      JsonNode openingSec,
      JsonNode recapSec,
      JsonNode version) {
    return new LinkUpload(
        ruleCode(
            videoId,
            "videoId",
            LINK_VIDEO_ID,
            "E followed by 9 digits or M followed by 1 to 9 digits"),
        ownerTvingTitleId == null || ownerTvingTitleId.isNull()
            ? null
            : ruleCode(
                ownerTvingTitleId,
                "ownerTvingTitleId",
                LINK_TITLE_ID,
                "P followed by 9 digits or M followed by 1 to 9 digits"),
        runtimeSec(runtimeSec, "runtimeSec"),
        span(openingSec, "openingSec"),
        span(recapSec, "recapSec"),
        version == null || version.isNull() ? null : version(version, "version"));
  }

  /**
   * 경로의 TVING 작품 코드(T8) — {@code ^P\d{9}$}·{@code ^M\d{1,9}$}가 아니면 400. 영화 코드는 영화 작품에서만 받는다(흐름이
   * {@link #isMovieId}로 가른다).
   */
  static String pathTitleId(String raw) {
    if (raw == null || !LINK_TITLE_ID.matcher(raw).matches()) {
      throw CowatchException.invalidRequest(
          "tvingTitleId must match P followed by 9 digits or M followed by 1 to 9 digits");
    }
    return raw;
  }

  /** 영화 코드({@code ^M\d{1,9}$})면 참. */
  static boolean isMovieId(String code) {
    return MOVIE_ID.matcher(code).matches();
  }

  private static CollectedTving collected(JsonNode node, String name) {
    JsonNode title = requireObject(node, name);
    String tvingTitleId = code(title.get("tvingTitleId"), name + ".tvingTitleId", TITLE_ID, "P");
    String bundleCode =
        optionalCode(title.get("bundleCode"), name + ".bundleCode", BUNDLE_CODE, "T");
    Integer seasonNo = optionalInt(title.get("seasonNo"), name + ".seasonNo", 0, MAX_SEASON_NO);
    String titleText = optionalText(title.get("title"), name + ".title");
    JsonNode episodes = title.get("episodes");
    if (episodes == null || !episodes.isArray()) {
      throw CowatchException.invalidRequest(name + ".episodes must be an array");
    }
    if (episodes.size() > MAX_TOTAL_EPISODES) {
      throw CowatchException.invalidRequest(
          "%s.episodes must have at most %d items".formatted(name, MAX_TOTAL_EPISODES));
    }
    List<CollectedTving.Episode> parsed = new ArrayList<>(episodes.size());
    Set<String> seen = new HashSet<>();
    for (int index = 0; index < episodes.size(); index++) {
      String field = name + ".episodes[" + index + "]";
      JsonNode episode = requireObject(episodes.get(index), field);
      String videoId = code(episode.get("videoId"), field + ".videoId", VIDEO_ID, "E");
      if (!seen.add(videoId)) {
        throw CowatchException.invalidRequest(field + ".videoId appears twice in the title");
      }
      parsed.add(
          new CollectedTving.Episode(
              videoId,
              (int) integer(episode.get("number"), field + ".number", 0, MAX_NUMBER),
              optionalText(episode.get("title"), field + ".title"),
              runtimeSec(episode.get("runtimeSec"), field + ".runtimeSec"),
              span(episode.get("openingSec"), field + ".openingSec"),
              span(episode.get("recapSec"), field + ".recapSec")));
    }
    return new CollectedTving(tvingTitleId, bundleCode, seasonNo, titleText, parsed);
  }

  /** 같은 작품 두 번·작품 사이 회차 코드 겹침·회차 합 상한. */
  private static void requireDistinct(List<CollectedTving> titles, String name, String suffix) {
    Set<String> titleIds = new HashSet<>();
    Set<String> videoIds = new HashSet<>();
    int total = 0;
    for (int index = 0; index < titles.size(); index++) {
      CollectedTving title = titles.get(index);
      if (!titleIds.add(title.tvingTitleId())) {
        throw CowatchException.invalidRequest(
            "%s[%d]%s.tvingTitleId appears twice".formatted(name, index, suffix));
      }
      for (String videoId : title.videoIds()) {
        if (!videoIds.add(videoId)) {
          throw CowatchException.invalidRequest(
              "%s[%d]%s has a videoId of another title".formatted(name, index, suffix));
        }
      }
      total += title.episodes().size();
    }
    if (total > MAX_TOTAL_EPISODES) {
      throw CowatchException.invalidRequest(
          "%s must have at most %d episodes in total".formatted(name, MAX_TOTAL_EPISODES));
    }
  }

  private static TvingVersion version(JsonNode node, String name) {
    if (node != null && node.isString()) {
      for (TvingVersion version : TvingVersion.values()) {
        if (version.name().equals(node.stringValue())) {
          return version;
        }
      }
    }
    throw CowatchException.invalidRequest(name + " must be SUB or DUB");
  }

  private static Integer runtimeSec(JsonNode node, String name) {
    return optionalInt(node, name, 1, MAX_SEC);
  }

  /**
   * 구간 {@code [시작, 끝]} — 정수 둘, 0~86,400, 시작 ≤ 끝. 시작 = 끝(0~0 같은 빈 구간)은 null로 바꾼다(저장 전에 비움). null이면
   * null.
   */
  private static Span span(JsonNode node, String name) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isArray() || node.size() != 2) {
      throw CowatchException.invalidRequest(name + " must be [start, end] or null");
    }
    int start = (int) integer(node.get(0), name + "[0]", 0, MAX_SEC);
    int end = (int) integer(node.get(1), name + "[1]", 0, MAX_SEC);
    if (start > end) {
      throw CowatchException.invalidRequest(name + " start must not be after end");
    }
    return start == end ? null : new Span(start, end);
  }

  /** 코드 — JSON 문자열이고 형식에 맞아야 한다. */
  private static String code(JsonNode node, String name, Pattern pattern, String prefix) {
    return ruleCode(node, name, pattern, prefix + " followed by 9 digits");
  }

  /**
   * @param rule 오류 문구의 형식 설명(값은 싣지 않는다)
   */
  private static String ruleCode(JsonNode node, String name, Pattern pattern, String rule) {
    if (node == null || !node.isString() || !pattern.matcher(node.stringValue()).matches()) {
      throw CowatchException.invalidRequest("%s must be a string of %s".formatted(name, rule));
    }
    return node.stringValue();
  }

  private static String optionalCode(JsonNode node, String name, Pattern pattern, String prefix) {
    if (node == null || node.isNull()) {
      return null;
    }
    return code(node, name, pattern, prefix);
  }

  private static JsonNode requireObject(JsonNode node, String name) {
    if (node == null || !node.isObject()) {
      throw CowatchException.invalidRequest(name + " must be an object");
    }
    return node;
  }

  /** 범위 안 정수 — 문자열·소수·null은 거절한다. */
  private static long integer(JsonNode node, String name, long min, long max) {
    if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
      throw outOfRange(name, min, max);
    }
    long value = node.asLong();
    if (value < min || value > max) {
      throw outOfRange(name, min, max);
    }
    return value;
  }

  private static Long optionalInteger(JsonNode node, String name, long min, long max) {
    if (node == null || node.isNull()) {
      return null;
    }
    return integer(node, name, min, max);
  }

  private static Integer optionalInt(JsonNode node, String name, int min, int max) {
    Long value = optionalInteger(node, name, min, max);
    return value == null ? null : value.intValue();
  }

  /** 문자열 1~500자(코드 포인트) 또는 null. 값은 오류 문구에 싣지 않는다(NFR-3). */
  private static String optionalText(JsonNode node, String name) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isString()) {
      throw CowatchException.invalidRequest(name + " must be a string or null");
    }
    String value = node.stringValue();
    int length = value.codePointCount(0, value.length());
    if (length < 1 || length > MAX_TITLE_LENGTH) {
      throw CowatchException.invalidRequest(
          "%s must be 1 to %d characters".formatted(name, MAX_TITLE_LENGTH));
    }
    return value;
  }

  private static CowatchException outOfRange(String name, long min, long max) {
    return CowatchException.invalidRequest(
        "%s must be an integer between %d and %d".formatted(name, min, max));
  }
}
