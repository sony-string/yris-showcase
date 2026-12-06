package com.yris.admin.review.service;

import com.yris.admin.review.exception.ReviewException;
import java.util.ArrayList;
import java.util.List;

/**
 * 사실 목록 조회 파라미터의 검사 — 위반은 전부 {@code invalid-query}다.
 *
 * <p>파라미터를 문자열로 받아 여기서 검사하는 이유는 검수 목록과 같다 — 형식 위반을 프레임워크가 먼저 거르면 응답이 오류 카탈로그의 슬러그를 잃는다.
 */
final class FactQueryParams {

  private FactQueryParams() {}

  /** 경로의 작품 식별자 — 양수여야 한다(호출 조립의 잘못이라 요청 위반이다). */
  static long animeId(long animeId) {
    if (animeId <= 0) {
      throw ReviewException.invalidRequest(
          "animeId must be a positive integer: %d".formatted(animeId));
    }
    return animeId;
  }

  /** 선택 양의 정수 — 생략은 {@code null}. */
  static Integer optionalPositive(String raw, String field) {
    if (raw == null) {
      return null;
    }
    return requiredPositive(raw, field);
  }

  /** 필수 양의 정수. */
  static int requiredPositive(String raw, String field) {
    if (raw == null || raw.isBlank()) {
      throw ReviewException.invalidQuery("%s is required".formatted(field));
    }
    int value;
    try {
      value = Integer.parseInt(raw.trim());
    } catch (NumberFormatException exception) {
      throw ReviewException.invalidQuery("%s must be a positive integer: %s".formatted(field, raw));
    }
    if (value < 1) {
      throw ReviewException.invalidQuery("%s must be a positive integer: %s".formatted(field, raw));
    }
    return value;
  }

  /** 선택 문자열 — 생략은 {@code null}, 보냈는데 비었으면 위반이다. */
  static String optionalText(String raw, String field) {
    if (raw == null) {
      return null;
    }
    return requiredText(raw, field);
  }

  /** 필수 문자열 — 트림한 값. */
  static String requiredText(String raw, String field) {
    if (raw == null || raw.isBlank()) {
      throw ReviewException.invalidQuery("%s must not be blank".formatted(field));
    }
    return raw.trim();
  }

  /** 위험 거름 — 닫힌 여섯 값 중 하나. */
  static String risk(String raw) {
    String risk = optionalText(raw, "risk");
    if (risk != null && !FactPolicy.RISK_FILTERS.contains(risk)) {
      throw ReviewException.invalidQuery(
          "risk must be one of %s: %s".formatted(FactPolicy.RISK_FILTERS, raw));
    }
    return risk;
  }

  /** 쪽 크기 — 생략은 기본값, 범위 밖은 위반이다. */
  static int size(String raw) {
    if (raw == null) {
      return FactPolicy.DEFAULT_SIZE;
    }
    int size = requiredPositive(raw, "size");
    if (size > FactPolicy.MAX_SIZE) {
      throw ReviewException.invalidQuery(
          "size must be at most %d: %s".formatted(FactPolicy.MAX_SIZE, raw));
    }
    return size;
  }

  /** 대상 고르기 — 원소마다 비지 않은 값, 개수 상한. */
  static List<String> subjects(List<String> raw) {
    if (raw.size() > FactPolicy.MAX_SUBJECTS) {
      throw ReviewException.invalidQuery(
          "subject accepts at most %d values: %d".formatted(FactPolicy.MAX_SUBJECTS, raw.size()));
    }
    List<String> subjects = new ArrayList<>(raw.size());
    for (String value : raw) {
      subjects.add(requiredText(value, "subject"));
    }
    return subjects;
  }
}
