package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 조회 파라미터·본문 칸의 선검증(§3.4) — 쿼리는 문자열로 받아 여기서 본다. 위반은 쿼리면 {@code invalid-query}, 본문이면 {@code
 * invalid-request}다.
 *
 * <p>숫자 본문 칸을 Jackson의 정수 변환에 맡기지 않는다 — {@code 1.5}가 {@code 1}로, {@code "12"}가 {@code 12}로 조용히
 * 바뀐다(§8).
 */
final class CowatchRequestValidator {

  static final int DEFAULT_PAGE = 1;
  static final int DEFAULT_SIZE = 20;
  static final int MAX_SIZE = 200;
  static final int MAX_QUERY_LENGTH = 100;

  /** 같이보기 시즌·화 번호의 상한(§3.5) — 넷플릭스 회차 번호 상한과 같다. */
  static final int MAX_EPISODE_NUMBER = 100_000;

  /** 직접 추가한 회차 제목 한·영의 길이 상한(§3.5) — 넷플릭스 제목 상한과 같다. */
  static final int MAX_EPISODE_TITLE_LENGTH = 500;

  private static final String KIND_RULE = "kind must be TV or MOVIE";

  /** TMDB 에피소드 그룹 ID — 24자 소문자 16진. */
  private static final Pattern GROUP_ID = Pattern.compile("[0-9a-f]{24}");

  private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

  /**
   * 디스코드 초대 주소(SPEC-FDH-404 §3) — {@code https}만, 호스트는 소문자 그대로, 포트·쿼리·조각·끝 빗금 없음. 가장 긴 모양이 63자라 길이
   * 상한 200자는 이 모양이 먼저 막는다.
   */
  private static final Pattern DISCORD_INVITE =
      Pattern.compile(
          "https://(?:discord\\.gg/|(?:www\\.)?discord\\.com/invite/)[A-Za-z0-9-]{2,32}");

  private CowatchRequestValidator() {}

  /** 빈 문자열은 생략과 같다. */
  static String blankToNull(String raw) {
    return raw == null || raw.isBlank() ? null : raw;
  }

  static int page(String raw) {
    String value = blankToNull(raw);
    return value == null ? DEFAULT_PAGE : positiveIntQuery(value, "page", Integer.MAX_VALUE);
  }

  static int size(String raw) {
    String value = blankToNull(raw);
    return value == null ? DEFAULT_SIZE : positiveIntQuery(value, "size", MAX_SIZE);
  }

  /** 불리언 쿼리 — 소문자 {@code true}·{@code false}만. 생략·빈 값은 null(거르지 않음). */
  static Boolean booleanQuery(String raw, String name) {
    String value = blankToNull(raw);
    if (value == null) {
      return null;
    }
    return switch (value) {
      case "true" -> Boolean.TRUE;
      case "false" -> Boolean.FALSE;
      default -> throw CowatchException.invalidQuery(name + " must be true or false");
    };
  }

  /** 1 이상 정수 쿼리. */
  static long positiveLongQuery(String raw, String name) {
    String value = blankToNull(raw);
    if (value == null) {
      throw CowatchException.invalidQuery(name + " is required");
    }
    return parsePositive(value.strip(), name, Long.MAX_VALUE, true);
  }

  private static int positiveIntQuery(String value, String name, int max) {
    return (int) parsePositive(value.strip(), name, max, true);
  }

  private static long parsePositive(String value, String name, long max, boolean query) {
    if (!value.matches("\\d{1,19}")) {
      throw failure(query, name + " must be a positive integer");
    }
    BigInteger parsed = new BigInteger(value);
    if (parsed.signum() <= 0 || parsed.compareTo(BigInteger.valueOf(max)) > 0) {
      throw failure(query, name + " must be between 1 and " + max);
    }
    return parsed.longValue();
  }

  /** 본문의 1 이상 정수 칸 — 없거나 null이면 거절한다. */
  static long positiveLongBody(JsonNode node, String name) {
    if (node == null || node.isNull() || !node.isIntegralNumber() || !node.canConvertToLong()) {
      throw CowatchException.invalidRequest(name + " must be a positive integer");
    }
    long value = node.asLong();
    if (value <= 0) {
      throw CowatchException.invalidRequest(name + " must be a positive integer");
    }
    return value;
  }

  /**
   * 작품 종류 쿼리(미리보기) — 빈 값은 생략과 같고 {@code TV}다. {@code TV}·{@code MOVIE} 밖은 400 {@code
   * invalid-query}(SD-32).
   */
  static TitleKind kindQuery(String raw) {
    String value = blankToNull(raw);
    if (value == null) {
      return TitleKind.TV;
    }
    return parseKind(value).orElseThrow(() -> CowatchException.invalidQuery(KIND_RULE));
  }

  /**
   * 작품 종류 본문 칸(작품 추가) — 키가 없거나 JSON null이면 {@code TV}다(옛 화면 호환, 케이스 173). 문자열 {@code TV}·{@code
   * MOVIE} 밖({@code "ANIME"}·{@code 1})은 400 {@code invalid-request}.
   */
  static TitleKind kindBody(JsonNode node) {
    if (node == null || node.isNull()) {
      return TitleKind.TV;
    }
    if (!node.isString()) {
      throw CowatchException.invalidRequest(KIND_RULE);
    }
    return parseKind(node.stringValue())
        .orElseThrow(() -> CowatchException.invalidRequest(KIND_RULE));
  }

  private static Optional<TitleKind> parseKind(String value) {
    return Arrays.stream(TitleKind.values()).filter(kind -> kind.name().equals(value)).findFirst();
  }

  /**
   * 러닝타임 본문 — 1 이상 정수(Integer 범위) 또는 JSON null. 키가 없으면 거절한다.
   *
   * @return null이면 TMDB 값으로 되돌리기
   */
  static Integer runtimeSec(JsonNode node) {
    if (node == null) {
      throw CowatchException.invalidRequest("runtimeSec is required (a positive integer or null)");
    }
    if (node.isNull()) {
      return null;
    }
    if (!node.isIntegralNumber() || !node.canConvertToInt() || node.asInt() <= 0) {
      throw CowatchException.invalidRequest("runtimeSec must be a positive integer or null");
    }
    return node.asInt();
  }

  /** 러닝타임 본문(회차 직접 추가) — 1 이상 정수(Integer 범위). 직접 추가한 회차는 러닝타임이 늘 있으므로 null도 거절한다(SD-37). */
  static int requiredRuntimeSec(JsonNode node) {
    Integer value = node == null || node.isNull() ? null : runtimeSec(node);
    if (value == null) {
      throw CowatchException.invalidRequest("runtimeSec must be a positive integer");
    }
    return value;
  }

  /**
   * 그룹 정하기 본문 — TMDB 그룹 ID(소문자 16진 24자) 또는 JSON null(풀기). 키가 없으면 거절한다.
   *
   * @return null이면 그룹을 푼다
   */
  static String groupIdBody(JsonNode node) {
    if (node == null) {
      throw CowatchException.invalidRequest("groupId is required (an episode group id or null)");
    }
    if (node.isNull()) {
      return null;
    }
    if (!node.isString() || !GROUP_ID.matcher(node.stringValue()).matches()) {
      throw CowatchException.invalidRequest("groupId must be a 24-character lowercase hex id");
    }
    return node.stringValue();
  }

  /**
   * 같이보기 번호 본문 — 두 칸 다 1~{@value #MAX_EPISODE_NUMBER} 정수. 두 키가 모두 있어야 한다.
   *
   * @param allowRevert 참이면 둘 다 JSON null(자동 번호로 되돌리기)을 받는다(#30)
   * @return 둘 다 null이면 null
   */
  static EpisodeNumber episodeNumberBody(
      JsonNode seasonNumber, JsonNode episodeNumber, boolean allowRevert) {
    if (seasonNumber == null || episodeNumber == null) {
      throw CowatchException.invalidRequest("seasonNumber and episodeNumber are required");
    }
    if (seasonNumber.isNull() && episodeNumber.isNull() && allowRevert) {
      return null;
    }
    return new EpisodeNumber(
        numberField(seasonNumber, "seasonNumber"), numberField(episodeNumber, "episodeNumber"));
  }

  private static int numberField(JsonNode node, String name) {
    if (!node.isIntegralNumber()
        || !node.canConvertToInt()
        || node.asInt() < 1
        || node.asInt() > MAX_EPISODE_NUMBER) {
      throw CowatchException.invalidRequest(
          "%s must be an integer between 1 and %d".formatted(name, MAX_EPISODE_NUMBER));
    }
    return node.asInt();
  }

  /** 없거나 null이면 null, 문자열은 {@code maxLength}자 이하. 공백뿐이면 null이다. */
  static String optionalTextBody(JsonNode node, String name, int maxLength) {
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
    return value.isBlank() ? null : value;
  }

  /** 없거나 null이면 null, 문자열은 실재하는 {@code YYYY-MM-DD}. */
  static LocalDate optionalDateBody(JsonNode node, String name) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isString() || !DATE.matcher(node.stringValue()).matches()) {
      throw CowatchException.invalidRequest(name + " must be a YYYY-MM-DD date or null");
    }
    try {
      return LocalDate.parse(node.stringValue());
    } catch (DateTimeParseException exception) {
      throw CowatchException.invalidRequest(name + " must be a real date");
    }
  }

  /**
   * 디스코드 초대 링크 본문 — 문자열 또는 JSON null. 앞뒤 공백을 지우고, 비면 null(링크 없음)이다. 키가 없으면 거절한다 — 고치다 만 본문이 링크를 조용히
   * 지우지 않게.
   */
  static String discordInviteUrlBody(JsonNode node) {
    if (node == null || !(node.isNull() || node.isString())) {
      throw CowatchException.invalidRequest("inviteUrl must be a string or null");
    }
    String value = node.isNull() ? "" : node.stringValue().strip();
    if (value.isEmpty()) {
      return null;
    }
    if (!DISCORD_INVITE.matcher(value).matches()) {
      throw CowatchException.invalidRequest("inviteUrl must be a Discord invite link");
    }
    return value;
  }

  /** 불리언 본문 칸 — 문자열 {@code "true"}도 거절한다. */
  static boolean booleanBody(JsonNode node, String name) {
    if (node == null || !node.isBoolean()) {
      throw CowatchException.invalidRequest(name + " must be a boolean");
    }
    return node.asBoolean();
  }

  private static CowatchException failure(boolean query, String detail) {
    return query ? CowatchException.invalidQuery(detail) : CowatchException.invalidRequest(detail);
  }
}
