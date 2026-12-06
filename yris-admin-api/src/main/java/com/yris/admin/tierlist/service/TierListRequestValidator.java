package com.yris.admin.tierlist.service;

import com.yris.admin.tierlist.exception.TierListException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * 쿼리·본문 칸의 선검증 — 쿼리 위반은 {@code invalid-query}, 본문 위반은 {@code invalid-request}다.
 *
 * <p>숫자 본문 칸은 {@link JsonNode}로 받아 여기서 본다. Jackson의 정수 변환에 맡기면 {@code 1.5}가 {@code 1}로, {@code
 * "12"}가 {@code 12}로 조용히 바뀐다.
 */
final class TierListRequestValidator {

  static final int DEFAULT_PAGE = 1;
  static final int DEFAULT_SIZE = 20;
  static final int MAX_SIZE = 200;

  /** 쪽 번호 상한 — (쪽 − 1) × 쪽 크기가 JDBC 오프셋(int)을 넘지 않게 묶는다. */
  static final int MAX_PAGE = 1_000_000;

  static final int MAX_QUERY_LENGTH = 100;

  /** 작품 제목 상한 — 표 칸이 {@code varchar(100)}이다. */
  static final int MAX_TITLE_LENGTH = 100;

  /** 티어표 제목 상한 — 표 칸이 {@code varchar(40)}이고 cowatch-api 주인 수정과 같다. */
  static final int MAX_BOARD_TITLE_LENGTH = 40;

  static final int MIN_FIRST_AIRED_YEAR = 1900;
  static final int MAX_FIRST_AIRED_YEAR = 2100;
  static final int MAX_FIRST_AIRED_QUARTER = 4;

  private TierListRequestValidator() {}

  static int page(String raw) {
    return raw == null || raw.isBlank()
        ? DEFAULT_PAGE
        : positiveIntQuery(raw.strip(), "page", MAX_PAGE);
  }

  static int size(String raw) {
    return raw == null || raw.isBlank()
        ? DEFAULT_SIZE
        : positiveIntQuery(raw.strip(), "size", MAX_SIZE);
  }

  /** 거르기용 검색어 — 앞뒤 공백을 뺀 뒤 비면 null(거르지 않음). */
  static String optionalSearch(String raw, String name) {
    String stripped = raw == null ? "" : raw.strip();
    if (stripped.length() > MAX_QUERY_LENGTH) {
      throw TierListException.invalidQuery(
          "%s must be at most %d characters".formatted(name, MAX_QUERY_LENGTH));
    }
    return stripped.isEmpty() ? null : stripped;
  }

  /** 반드시 있어야 하는 검색어 — 앞뒤 공백을 뺀 1~100자. */
  static String requiredSearch(String raw, String name) {
    String search = optionalSearch(raw, name);
    if (search == null) {
      throw TierListException.invalidQuery(name + " is required");
    }
    return search;
  }

  /** 대소문자 무시 부분 일치 패턴 — {@code %}·{@code _}·{@code \}는 글자 그대로 찾는다(질의가 {@code escape '\'}를 건다). */
  static String containsPattern(String search) {
    String escaped =
        search
            .toLowerCase(Locale.ROOT)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
    return "%" + escaped + "%";
  }

  /** 쿼리의 상태 값 — 비면 null(거르지 않음). 허용 목록 밖이면 거절한다. */
  static <E extends Enum<E>> E optionalStatusQuery(String raw, List<E> allowed) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    return allowed.stream()
        .filter(value -> value.name().equals(raw.strip()))
        .findFirst()
        .orElseThrow(() -> TierListException.invalidQuery("status must be one of " + allowed));
  }

  /** 제목 본문 칸 — 앞뒤 공백을 뺀 1~{@code max}자(코드 포인트). */
  static String title(String raw, int max) {
    String stripped = raw == null ? "" : raw.strip();
    int length = stripped.codePointCount(0, stripped.length());
    if (length == 0 || length > max) {
      throw TierListException.invalidRequest("title must be 1 to %d characters".formatted(max));
    }
    return stripped;
  }

  /** 본문의 1 이상 정수 칸 — 키가 없거나 JSON null이면 null. */
  static Long optionalPositiveLong(JsonNode node, String name) {
    return node == null || node.isNull() ? null : positiveLong(node, name);
  }

  /** 본문의 첫 방영 연도 칸 — 키가 없거나 JSON null이면 null. */
  static Integer optionalFirstAiredYear(JsonNode node) {
    return optionalIntInRange(node, "firstAiredYear", MIN_FIRST_AIRED_YEAR, MAX_FIRST_AIRED_YEAR);
  }

  /** 본문의 첫 방영 분기 칸 — 키가 없거나 JSON null이면 null. */
  static Integer optionalFirstAiredQuarter(JsonNode node) {
    return optionalIntInRange(node, "firstAiredQuarter", 1, MAX_FIRST_AIRED_QUARTER);
  }

  /** 본문의 인기도 칸 — 키가 없거나 JSON null이면 null. */
  static Integer optionalPopularity(JsonNode node) {
    return optionalIntInRange(node, "popularity", 0, Integer.MAX_VALUE);
  }

  /** 본문의 범위 있는 정수 칸 — 키가 없거나 JSON null이면 null. */
  private static Integer optionalIntInRange(JsonNode node, String name, int min, int max) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isIntegralNumber()
        || !node.canConvertToInt()
        || node.asInt() < min
        || node.asInt() > max) {
      throw TierListException.invalidRequest(
          "%s must be an integer between %d and %d".formatted(name, min, max));
    }
    return node.asInt();
  }

  /** 본문의 1 이상 정수 칸 — 없거나 null이면 거절한다. */
  static long positiveLong(JsonNode node, String name) {
    if (node == null
        || !node.isIntegralNumber()
        || !node.canConvertToLong()
        || node.asLong() <= 0) {
      throw TierListException.invalidRequest(name + " must be a positive integer");
    }
    return node.asLong();
  }

  /** 본문의 1 이상 정수 배열 칸. 빈 배열은 받는다. */
  static List<Long> positiveLongs(JsonNode node, String name) {
    if (node == null || !node.isArray()) {
      throw TierListException.invalidRequest(name + " must be an array of positive integers");
    }
    List<Long> values = new ArrayList<>(node.size());
    for (JsonNode element : node) {
      if (!element.isIntegralNumber() || !element.canConvertToLong() || element.asLong() <= 0) {
        throw TierListException.invalidRequest(name + " must be an array of positive integers");
      }
      values.add(element.asLong());
    }
    return values;
  }

  /**
   * 본문의 UUID 칸 — 없거나 모양이 틀리면 거절한다. {@link UUID#fromString}은 {@code 1-1-1-1-1}도 받아 표준 표기와 다시 맞춰 본다.
   */
  static UUID uuidBody(String raw, String name) {
    try {
      UUID parsed = UUID.fromString(raw == null ? "" : raw);
      if (parsed.toString().equalsIgnoreCase(raw)) {
        return parsed;
      }
    } catch (IllegalArgumentException exception) {
      // 아래 거절로 합친다.
    }
    throw TierListException.invalidRequest(name + " must be a UUID");
  }

  /** 본문의 고정 어휘 칸 — 없거나 목록 밖이면 거절한다. */
  static <E extends Enum<E>> E enumBody(String raw, Class<E> type, String name) {
    return Arrays.stream(type.getEnumConstants())
        .filter(value -> value.name().equals(raw))
        .findFirst()
        .orElseThrow(
            () ->
                TierListException.invalidRequest(
                    "%s must be one of %s"
                        .formatted(name, Arrays.toString(type.getEnumConstants()))));
  }

  private static int positiveIntQuery(String value, String name, int max) {
    if (!value.matches("\\d{1,10}")) {
      throw TierListException.invalidQuery(name + " must be a positive integer");
    }
    long parsed = Long.parseLong(value);
    if (parsed < 1 || parsed > max) {
      throw TierListException.invalidQuery("%s must be between 1 and %d".formatted(name, max));
    }
    return (int) parsed;
  }
}
