package com.yris.admin.cowatch.service;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.exception.NetflixRejectReason;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 어드민 확장이 모은 넷플릭스 결과를 화면이 올린 본문의 검사(SPEC §3.5) — 위반은 전부 400 {@code invalid-request}다.
 *
 * <p>서버는 넷플릭스에 닿지 않으므로 올린 값의 진위를 확인하지 못한다(SD-28). 여기서 막는 것은 형식·범위·중복이고, 믿는 근거는 관리자 세션이다.
 *
 * <p>작품 종류별 회차 모양({@link #requireKindShape})은 작품을 읽어야 알 수 있어 형식 검사와 따로 흐름이 부른다(ARCH LD-14).
 *
 * <p>숫자 칸은 원문 노드로 본다 — {@code "81726714"}·{@code 81726714.5}를 정수로 바꿔 주지 않는다. {@code detail}에는 칸 이름과
 * 규칙만 싣고 넷플릭스 제목은 싣지 않는다(NFR-2).
 */
final class ExtensionUploadValidator {

  /** 넷플릭스 ID 상한 — {@code Videos}가 int32 범위만 받는다. */
  static final long MAX_NETFLIX_ID = Integer.MAX_VALUE;

  static final long MIN_TITLE_ID = 10_000L;
  static final int MAX_EPISODES = 5_000;
  static final int MAX_NUMBER = 100_000;
  static final int MAX_TITLE_LENGTH = 500;
  static final int MAX_SEASON_NAME_LENGTH = 200;
  static final int MAX_MANUAL_CHECKS = 5_000;
  static final int MAX_TYPE_LENGTH = 50;
  static final int MAX_VERSION_LENGTH = 20;

  private static final Pattern VERSION = Pattern.compile("\\d+\\.\\d+\\.\\d+");

  /** 다시 수집 실패 보고(#23)가 받는 코드 — 확장 수집의 실패 어휘다. */
  private static final Set<String> REPORTABLE_CODES =
      Set.of(
          ErrorCode.NETFLIX_UNAVAILABLE.getSlug(),
          ErrorCode.NETFLIX_CHANGED.getSlug(),
          ErrorCode.COLLECT_TIMEOUT.getSlug(),
          ErrorCode.NETFLIX_INPUT_REJECTED.getSlug());

  /** {@code netflix-input-rejected} 보고의 사유 — 작품 입력 거부 넷이다. */
  private static final Set<NetflixRejectReason> REPORTABLE_REASONS =
      EnumSet.of(
          NetflixRejectReason.NOT_FOUND,
          NetflixRejectReason.NOT_TITLE,
          NetflixRejectReason.MOVIE,
          NetflixRejectReason.NOT_AVAILABLE);

  private ExtensionUploadValidator() {}

  /** #9·#10의 {@code collected} — 작품 하나. */
  static CollectedTitle collectedTitle(JsonNode node) {
    return collectedTitle(node, "collected");
  }

  /** #11의 {@code collected} — 작품 목록. 같은 작품이 두 번이거나 작품끼리 회차 ID가 겹치면 거절한다. */
  static List<CollectedTitle> collectedTitles(JsonNode node) {
    if (node == null || !node.isArray()) {
      throw CowatchException.invalidRequest("collected must be an array");
    }
    List<CollectedTitle> titles = new ArrayList<>(node.size());
    Set<Long> titleIds = new HashSet<>();
    Set<Long> videoIds = new HashSet<>();
    for (int index = 0; index < node.size(); index++) {
      CollectedTitle title = collectedTitle(node.get(index), "collected[" + index + "]");
      if (!titleIds.add(title.netflixTitleId())) {
        throw CowatchException.invalidRequest(
            "collected has netflixTitleId %d twice".formatted(title.netflixTitleId()));
      }
      for (long videoId : title.videoIds()) {
        if (!videoIds.add(videoId)) {
          throw CowatchException.invalidRequest(
              "collected has videoId %d in two titles".formatted(videoId));
        }
      }
      titles.add(title);
    }
    return titles;
  }

  /**
   * #11의 {@code manualChecks} — 회차 ID별 답. 0~5,000개, 목록 안에서 회차 ID가 겹치면 거절한다.
   *
   * @return 회차 ID → 답(올린 순서)
   */
  static Map<Long, ManualCheck> manualChecks(JsonNode node) {
    if (node == null || !node.isArray()) {
      throw CowatchException.invalidRequest("manualChecks must be an array");
    }
    if (node.size() > MAX_MANUAL_CHECKS) {
      throw CowatchException.invalidRequest(
          "manualChecks must have at most %d items".formatted(MAX_MANUAL_CHECKS));
    }
    Map<Long, ManualCheck> checks = new LinkedHashMap<>();
    for (int index = 0; index < node.size(); index++) {
      String name = "manualChecks[" + index + "]";
      JsonNode check = requireObject(node.get(index), name);
      long videoId = integer(check.get("videoId"), name + ".videoId", 1, MAX_NETFLIX_ID);
      Long parentShowId =
          optionalInteger(check.get("parentShowId"), name + ".parentShowId", 1, MAX_NETFLIX_ID);
      String type = optionalText(check.get("type"), name + ".type", MAX_TYPE_LENGTH);
      if (checks.putIfAbsent(videoId, new ManualCheck(videoId, parentShowId, type)) != null) {
        throw CowatchException.invalidRequest(
            "manualChecks has videoId %d twice".formatted(videoId));
      }
    }
    return checks;
  }

  /**
   * 작품 종류별 회차 모양(§3.5, ARCH LD-14) — 흐름이 작품을 읽은 뒤 부른다({@code kind}는 바뀌지 않는 칸이라 한 번).
   *
   * <ul>
   *   <li>{@code TV}: 회차마다 {@code videoId} ≠ {@code netflixTitleId}
   *   <li>{@code MOVIE}: {@code episodes}가 정확히 1개이고 그 {@code videoId} = {@code netflixTitleId}. 시즌
   *       이름·번호·제목은 보지 않는다
   * </ul>
   *
   * <p>확장은 영화 페이지를 회차 ID = 작품 ID인 회차 하나로 모은다(§5.4). 어긋남은 화면이 먼저 막고, 여기서는 400으로 거른다.
   *
   * @param name 오류 문구의 칸 이름 — {@code collected}·{@code collected[i]}
   */
  static void requireKindShape(TitleKind kind, CollectedTitle title, String name) {
    long netflixTitleId = title.netflixTitleId();
    if (kind == TitleKind.MOVIE) {
      if (title.episodes().size() != 1 || title.episodes().getFirst().videoId() != netflixTitleId) {
        throw CowatchException.invalidRequest(
            name
                + ".episodes must be exactly one episode whose videoId equals netflixTitleId"
                + " for a movie title");
      }
      return;
    }
    for (int index = 0; index < title.episodes().size(); index++) {
      if (title.episodes().get(index).videoId() == netflixTitleId) {
        throw CowatchException.invalidRequest(
            "%s.episodes[%d].videoId must differ from netflixTitleId".formatted(name, index));
      }
    }
  }

  /** #9·#10 — 작품 하나의 종류별 모양. */
  static void requireKindShape(TitleKind kind, CollectedTitle title) {
    requireKindShape(kind, title, "collected");
  }

  /** #11 — {@code collected} 원소마다 같은 규칙(붙지 않아 무시할 원소도 본다). */
  static void requireKindShape(TitleKind kind, List<CollectedTitle> titles) {
    for (int index = 0; index < titles.size(); index++) {
      requireKindShape(kind, titles.get(index), "collected[" + index + "]");
    }
  }

  /** 넷플릭스 회차 ID — 정수 1~2147483647. */
  static long videoId(JsonNode node, String name) {
    return integer(node, name, 1, MAX_NETFLIX_ID);
  }

  /** 넷플릭스 작품 ID, 없어도 되는 칸 — 키가 없거나 null이면 null, 있으면 정수 10000~2147483647. */
  static Long optionalTitleId(JsonNode node, String name) {
    return optionalInteger(node, name, MIN_TITLE_ID, MAX_NETFLIX_ID);
  }

  /** 확장 버전 — 필수, {@code x.y.z} 숫자 세 마디, 20자 이하. 이력 {@code detail}에 그대로 남는다(§3.7). */
  static String extensionVersion(String raw) {
    if (raw == null || raw.length() > MAX_VERSION_LENGTH || !VERSION.matcher(raw).matches()) {
      throw CowatchException.invalidRequest(
          "extensionVersion is required as x.y.z digits (at most %d characters)"
              .formatted(MAX_VERSION_LENGTH));
    }
    return raw;
  }

  /**
   * 검사를 마친 다시 수집 실패 보고(#23).
   *
   * @param reason {@code netflix-input-rejected}일 때만 값
   * @param netflixTitleId 실패한 붙은 작품, {@code collect-timeout}이면 null일 수 있다
   */
  record RefreshFailure(String code, NetflixRejectReason reason, Long netflixTitleId) {

    /** {@code last_error_message} — 영문 고정꼴(§3.3). */
    String message() {
      return "reported by admin extension: " + code + (reason == null ? "" : " " + reason.name());
    }
  }

  /**
   * #23 본문 — 코드·사유·작품의 조합. 붙은 작품인지는 흐름이 작품을 읽은 뒤 본다.
   *
   * <p>{@code reason}은 {@code netflix-input-rejected}일 때 필수고 다른 코드에는 오면 안 된다. {@code
   * netflixTitleId}는 {@code collect-timeout}이 아니면 필수다(어느 작품에서 실패했는지 확장이 안다).
   */
  static RefreshFailure refreshFailure(String code, String reason, JsonNode netflixTitleId) {
    if (code == null || !REPORTABLE_CODES.contains(code)) {
      throw CowatchException.invalidRequest(
          "code must be one of netflix-unavailable, netflix-changed, collect-timeout,"
              + " netflix-input-rejected");
    }
    NetflixRejectReason rejectReason = null;
    if (ErrorCode.NETFLIX_INPUT_REJECTED.getSlug().equals(code)) {
      rejectReason =
          REPORTABLE_REASONS.stream()
              .filter(candidate -> candidate.name().equals(reason))
              .findFirst()
              .orElseThrow(
                  () ->
                      CowatchException.invalidRequest(
                          "reason must be one of NOT_FOUND, NOT_TITLE, MOVIE, NOT_AVAILABLE"
                              + " for netflix-input-rejected"));
    } else if (reason != null) {
      throw CowatchException.invalidRequest("reason is only allowed with netflix-input-rejected");
    }
    Long titleId = optionalTitleId(netflixTitleId, "netflixTitleId");
    if (titleId == null && !ErrorCode.COLLECT_TIMEOUT.getSlug().equals(code)) {
      throw CowatchException.invalidRequest(
          "netflixTitleId is required unless code is collect-timeout");
    }
    return new RefreshFailure(code, rejectReason, titleId);
  }

  private static CollectedTitle collectedTitle(JsonNode node, String name) {
    JsonNode title = requireObject(node, name);
    long netflixTitleId =
        integer(
            title.get("netflixTitleId"), name + ".netflixTitleId", MIN_TITLE_ID, MAX_NETFLIX_ID);
    String titleText = optionalText(title.get("title"), name + ".title", MAX_TITLE_LENGTH);
    JsonNode episodes = title.get("episodes");
    if (episodes == null || !episodes.isArray()) {
      throw CowatchException.invalidRequest(name + ".episodes must be an array");
    }
    if (episodes.size() > MAX_EPISODES) {
      throw CowatchException.invalidRequest(
          "%s.episodes must have at most %d items".formatted(name, MAX_EPISODES));
    }
    List<CollectedTitle.Episode> parsed = new ArrayList<>(episodes.size());
    Set<Long> seen = new HashSet<>();
    for (int index = 0; index < episodes.size(); index++) {
      String field = name + ".episodes[" + index + "]";
      JsonNode episode = requireObject(episodes.get(index), field);
      long videoId = integer(episode.get("videoId"), field + ".videoId", 1, MAX_NETFLIX_ID);
      if (!seen.add(videoId)) {
        throw CowatchException.invalidRequest(
            "%s.videoId %d appears twice in the title".formatted(field, videoId));
      }
      parsed.add(
          new CollectedTitle.Episode(
              videoId,
              optionalText(
                  episode.get("seasonName"), field + ".seasonName", MAX_SEASON_NAME_LENGTH),
              (int) integer(episode.get("number"), field + ".number", 0, MAX_NUMBER),
              optionalText(episode.get("title"), field + ".title", MAX_TITLE_LENGTH)));
    }
    return new CollectedTitle(netflixTitleId, titleText, parsed);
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

  /** 문자열 또는 null — 길이는 글자(코드 포인트) 수로 센다. 값은 오류 문구에 싣지 않는다(NFR-2). */
  private static String optionalText(JsonNode node, String name, int maxLength) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isString()) {
      throw CowatchException.invalidRequest(name + " must be a string or null");
    }
    String value = node.stringValue();
    if (value.codePointCount(0, value.length()) > maxLength) {
      throw CowatchException.invalidRequest(
          "%s must be at most %d characters".formatted(name, maxLength));
    }
    return value;
  }

  private static CowatchException outOfRange(String name, long min, long max) {
    return CowatchException.invalidRequest(
        "%s must be an integer between %d and %d".formatted(name, min, max));
  }
}
