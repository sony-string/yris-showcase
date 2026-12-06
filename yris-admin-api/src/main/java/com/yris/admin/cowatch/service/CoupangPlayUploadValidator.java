package com.yris.admin.cowatch.service;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.exception.CoupangPlayRejectReason;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 어드민 확장이 모은 쿠팡플레이 결과를 화면이 올린 본문의 검사(cowatch-extension#66, TVING {@link TvingUploadValidator}와 같은
 * 꼴) — 위반은 전부 400 {@code invalid-request}다.
 *
 * <p>모양은 어드민 확장 규약 4의 {@code coupangPlayCollectedTitle}이다. TVING과 달리 판·묶음·구간이 없고, 회차마다 시즌이 있다. 서버는
 * 쿠팡플레이에 닿지 않으므로 올린 값의 진위를 확인하지 못한다 — 여기서 막는 것은 형식·범위·중복이다.
 *
 * <p>코드 칸은 JSON 문자열만 받고 소문자 UUID여야 한다(대문자는 바꿔 주지 않고 거절한다). 숫자 칸은 원문 노드로 본다(소수·문자열 거절). {@code
 * detail}에는 칸 경로와 규칙만 싣고 값은 싣지 않는다(NFR-3).
 */
final class CoupangPlayUploadValidator {

  /** 작품 ID·회차 코드 — 소문자 UUID. cowatch-api V29 영상 코드 CHECK와 같은 식이다. */
  static final Pattern UUID =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

  static final int MAX_TITLES = 100;
  static final int MAX_TOTAL_EPISODES = 5_000;
  static final int MAX_SEASON = 1_000;
  static final int MAX_NUMBER = 100_000;
  static final int MAX_TITLE_LENGTH = 500;
  static final int MAX_SEC = 86_400;

  /** 실패 보고가 받는 코드 — 확장 쿠팡플레이 수집의 실패 어휘다. */
  private static final Set<String> REPORTABLE_CODES =
      Set.of(
          ErrorCode.COUPANG_PLAY_UNAVAILABLE.getSlug(),
          ErrorCode.COUPANG_PLAY_CHANGED.getSlug(),
          ErrorCode.COLLECT_TIMEOUT.getSlug(),
          ErrorCode.COUPANG_PLAY_INPUT_REJECTED.getSlug());

  private CoupangPlayUploadValidator() {}

  /**
   * 미리보기·붙이기 한 작품 — 모은 것·시작 회차.
   *
   * @param startCowatchEpisodeId 어드민이 고른 시작 회차, 비었으면 null(앞 작품 다음)
   */
  record TitleUpload(CollectedCoupangPlay collected, Long startCowatchEpisodeId) {}

  /**
   * 미리보기·붙이기 {@code titles} — 1~100개. 같은 작품 두 번, 작품 사이 회차 코드 겹침, 회차 합 5,001개 이상을 거절한다.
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
      CollectedCoupangPlay collected = collected(title.get("collected"), name + ".collected");
      Long start =
          optionalInteger(
              title.get("startCowatchEpisodeId"),
              name + ".startCowatchEpisodeId",
              1,
              Long.MAX_VALUE);
      titles.add(new TitleUpload(collected, start));
    }
    requireDistinct(titles.stream().map(TitleUpload::collected).toList(), "titles", ".collected");
    return List.copyOf(titles);
  }

  /** 다시 수집 {@code collected} — 1~100개, 겹침 규칙은 {@code titles}와 같다. */
  static List<CollectedCoupangPlay> refreshCollected(JsonNode node) {
    if (node == null || !node.isArray()) {
      throw CowatchException.invalidRequest("collected must be an array");
    }
    if (node.isEmpty() || node.size() > MAX_TITLES) {
      throw CowatchException.invalidRequest(
          "collected must have 1 to %d items".formatted(MAX_TITLES));
    }
    List<CollectedCoupangPlay> collected = new ArrayList<>(node.size());
    for (int index = 0; index < node.size(); index++) {
      collected.add(collected(node.get(index), "collected[" + index + "]"));
    }
    requireDistinct(collected, "collected", "");
    return List.copyOf(collected);
  }

  /**
   * 검사를 마친 실패 보고 본문.
   *
   * @param reason {@code coupang-play-input-rejected}일 때만 값
   * @param coupangPlayTitleId 실패한 붙은 작품, {@code collect-timeout}이면 null일 수 있다
   */
  record RefreshFailure(String code, CoupangPlayRejectReason reason, String coupangPlayTitleId) {

    /** {@code last_error_message} — 영문 고정꼴(넷플릭스·TVING 선례). */
    String message() {
      return "reported by admin extension: " + code + (reason == null ? "" : " " + reason.name());
    }
  }

  /**
   * 실패 보고 본문 — 코드·사유·작품의 조합. 붙은 작품인지는 흐름이 작품을 읽은 뒤 본다.
   *
   * <p>{@code reason}은 {@code coupang-play-input-rejected}일 때만 필수({@code NOT_FOUND})이고 다른 코드에는 오면 안
   * 된다. {@code coupangPlayTitleId}는 {@code collect-timeout}이 아니면 필수다.
   */
  static RefreshFailure refreshFailure(String code, String reason, JsonNode coupangPlayTitleId) {
    if (code == null || !REPORTABLE_CODES.contains(code)) {
      throw CowatchException.invalidRequest(
          "code must be one of coupang-play-unavailable, coupang-play-changed, collect-timeout,"
              + " coupang-play-input-rejected");
    }
    CoupangPlayRejectReason rejectReason = null;
    if (ErrorCode.COUPANG_PLAY_INPUT_REJECTED.getSlug().equals(code)) {
      if (!CoupangPlayRejectReason.NOT_FOUND.name().equals(reason)) {
        throw CowatchException.invalidRequest(
            "reason must be NOT_FOUND for coupang-play-input-rejected");
      }
      rejectReason = CoupangPlayRejectReason.NOT_FOUND;
    } else if (reason != null) {
      throw CowatchException.invalidRequest(
          "reason is only allowed with coupang-play-input-rejected");
    }
    String titleId = optionalCode(coupangPlayTitleId, "coupangPlayTitleId");
    if (titleId == null && !ErrorCode.COLLECT_TIMEOUT.getSlug().equals(code)) {
      throw CowatchException.invalidRequest(
          "coupangPlayTitleId is required unless code is collect-timeout");
    }
    return new RefreshFailure(code, rejectReason, titleId);
  }

  /**
   * 검사를 마친 링크 직접 넣기 본문.
   *
   * @param ownerCoupangPlayTitleId 확장이 확인한 소속 작품, 없으면 null
   */
  record LinkUpload(String videoId, String ownerCoupangPlayTitleId, Integer runtimeSec) {

    /**
     * 작품 종류별 본문 규칙(계약서 §14) — 쿠팡플레이 영화는 재생 UUID가 작품 UUID와 같다.
     *
     * <ul>
     *   <li>영화: {@code ownerCoupangPlayTitleId}가 {@code videoId}와 같아야 한다(null·다른 값 400)
     *   <li>TV: 지금 규칙 그대로(owner null은 그 칸의 자동·사라진 코드일 때만 — 서비스가 본다)
     * </ul>
     */
    LinkUpload requireKindShape(TitleKind kind) {
      if (kind == TitleKind.MOVIE && !videoId.equals(ownerCoupangPlayTitleId)) {
        throw CowatchException.invalidRequest(
            "ownerCoupangPlayTitleId must equal videoId for a movie title");
      }
      return this;
    }
  }

  /** 링크 직접 넣기 본문 — 회차 칸 규칙은 {@code collected} 회차와 같다. 구간은 받지 않는다. */
  static LinkUpload link(JsonNode videoId, JsonNode ownerCoupangPlayTitleId, JsonNode runtimeSec) {
    return new LinkUpload(
        code(videoId, "videoId"),
        optionalCode(ownerCoupangPlayTitleId, "ownerCoupangPlayTitleId"),
        runtimeSec(runtimeSec, "runtimeSec"));
  }

  /** 경로의 쿠팡플레이 작품 UUID(떼기) — 소문자 UUID가 아니면 400. */
  static String pathTitleId(String raw) {
    if (raw == null || !UUID.matcher(raw).matches()) {
      throw CowatchException.invalidRequest("coupangPlayTitleId must be a lowercase UUID");
    }
    return raw;
  }

  private static CollectedCoupangPlay collected(JsonNode node, String name) {
    JsonNode title = requireObject(node, name);
    String coupangPlayTitleId = code(title.get("coupangPlayTitleId"), name + ".coupangPlayTitleId");
    String titleText = optionalText(title.get("title"), name + ".title");
    JsonNode episodes = title.get("episodes");
    if (episodes == null || !episodes.isArray()) {
      throw CowatchException.invalidRequest(name + ".episodes must be an array");
    }
    if (episodes.size() > MAX_TOTAL_EPISODES) {
      throw CowatchException.invalidRequest(
          "%s.episodes must have at most %d items".formatted(name, MAX_TOTAL_EPISODES));
    }
    List<CollectedCoupangPlay.Episode> parsed = new ArrayList<>(episodes.size());
    Set<String> seen = new HashSet<>();
    for (int index = 0; index < episodes.size(); index++) {
      String field = name + ".episodes[" + index + "]";
      JsonNode episode = requireObject(episodes.get(index), field);
      String videoId = code(episode.get("videoId"), field + ".videoId");
      if (!seen.add(videoId)) {
        throw CowatchException.invalidRequest(field + ".videoId appears twice in the title");
      }
      parsed.add(
          new CollectedCoupangPlay.Episode(
              videoId,
              (int) integer(episode.get("season"), field + ".season", 0, MAX_SEASON),
              (int) integer(episode.get("number"), field + ".number", 0, MAX_NUMBER),
              optionalText(episode.get("title"), field + ".title"),
              runtimeSec(episode.get("runtimeSec"), field + ".runtimeSec")));
    }
    return new CollectedCoupangPlay(coupangPlayTitleId, titleText, parsed);
  }

  /** 같은 작품 두 번·작품 사이 회차 코드 겹침·회차 합 상한. */
  private static void requireDistinct(
      List<CollectedCoupangPlay> titles, String name, String suffix) {
    Set<String> titleIds = new HashSet<>();
    Set<String> videoIds = new HashSet<>();
    int total = 0;
    for (int index = 0; index < titles.size(); index++) {
      CollectedCoupangPlay title = titles.get(index);
      if (!titleIds.add(title.coupangPlayTitleId())) {
        throw CowatchException.invalidRequest(
            "%s[%d]%s.coupangPlayTitleId appears twice".formatted(name, index, suffix));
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

  private static Integer runtimeSec(JsonNode node, String name) {
    Long value = optionalInteger(node, name, 1, MAX_SEC);
    return value == null ? null : value.intValue();
  }

  /** 코드 — JSON 문자열이고 소문자 UUID여야 한다. */
  private static String code(JsonNode node, String name) {
    if (node == null || !node.isString() || !UUID.matcher(node.stringValue()).matches()) {
      throw CowatchException.invalidRequest(name + " must be a lowercase UUID string");
    }
    return node.stringValue();
  }

  private static String optionalCode(JsonNode node, String name) {
    if (node == null || node.isNull()) {
      return null;
    }
    return code(node, name);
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
