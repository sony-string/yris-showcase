package com.yris.admin.activity.service;

import com.yris.admin.activity.exception.ActivityException;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * 활동 기록 조회 파라미터 검증 — 갈래·적재자·기간·페이지 번호·페이지 크기(SPEC-FDH-144-commands §3).
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다.</strong> 프레임워크가 만든 400은 오류 카탈로그의 {@code detail}을 달지 못하고, 화면은 슬러그로
 * 문구를 고르므로 그 순간 사유 표시가 사라진다 — 대시보드 조회와 같은 방식이다.
 *
 * <p>페이지 크기를 <strong>한 값만</strong> 받는다. 화면에 크기를 조절하는 수단이 없어 다른 값이 오는 것은 계약을 벗어난 호출이고, 나중에 넓히는 것은 가산
 * 변경이라 좁게 시작하는 쪽이 되돌리기 쉽다.
 *
 * <p>{@code detail} 문면은 진단용 영문이다 — 어긋난 파라미터와 사유를 적어 서버 로그와 개발자 도구에서 원인이 바로 읽히게 한다.
 */
final class ActivityQueryValidator {

  /** 화면이 크기를 조절하지 않으므로 이 값 하나만 받는다. 생략도 이 값으로 본다. 화면의 쪽 나누기와 같은 값이다. */
  static final int PAGE_SIZE = 20;

  /** 첫 페이지 번호. 화면의 번호 페이지네이션과 같은 기준으로 1부터 센다. */
  static final int FIRST_PAGE = 1;

  private ActivityQueryValidator() {}

  /**
   * 경로 식별자가 양수인가.
   *
   * <p>«없는 작품»으로 접지 않는다. 실제 원인이 호출 조립이면 화면이 목록을 다시 받아도 아무것도 고쳐지지 않는다.
   */
  static long animeId(long raw) {
    if (raw <= 0) {
      throw ActivityException.invalidRequest(
          "animeId must be a positive integer, but was %d".formatted(raw));
    }
    return raw;
  }

  /** 명령 갈래 — 생략하면 걸지 않는다. 표에 없는 슬러그는 거절한다. */
  static CommandGroup group(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    String slug = raw.trim();
    return CommandGroup.fromSlug(slug)
        .orElseThrow(
            () ->
                ActivityException.invalidRequest(
                    "group must be one of the command groups, but was '%s'".formatted(raw)));
  }

  /** 전이 갈래 — 생략하면 걸지 않는다. 슬러그 4값 밖은 거절한다(SPEC-FDH-144-transitions §3). */
  static TransitionGroup transitionGroup(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    String slug = raw.trim();
    return TransitionGroup.fromSlug(slug)
        .orElseThrow(
            () ->
                ActivityException.invalidRequest(
                    "group must be one of the transition groups, but was '%s'".formatted(raw)));
  }

  /** 적재자 이름 — 앞뒤 공백을 걷고, 비면 조건이 없는 것으로 본다. */
  static String actor(String raw) {
    if (raw == null) {
      return null;
    }
    String trimmed = raw.strip();
    return trimmed.isEmpty() ? null : trimmed;
  }

  /**
   * 기간 경계 하나 — ISO-8601 시각. 생략하면 그 쪽 경계가 없다.
   *
   * <p>{@code Instant.parse}가 받는 형태({@code 2026-08-01T15:00:00Z}, 오프셋 표기 포함)만 받는다. 날짜만 온 값은 어느 시각인지
   * 화면과 서버가 다르게 읽을 수 있어 거절한다 — 프리셋과 직접 구간을 시각으로 바꾸는 것은 화면 몫이다.
   */
  static Instant instant(String raw, String field) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return Instant.parse(raw.trim());
    } catch (DateTimeParseException exception) {
      throw ActivityException.invalidRequest(
          "%s must be an ISO-8601 instant, but was '%s'".formatted(field, raw));
    }
  }

  /** 시작이 끝과 같거나 뒤면 빈 구간이거나 뒤집힌 구간이다 — 둘 다 답할 수 있는 질문이 아니다. */
  static void requireOrdered(Instant from, Instant to) {
    if (from != null && to != null && !from.isBefore(to)) {
      throw ActivityException.invalidRequest(
          "from must be before to, but was from=%s to=%s".formatted(from, to));
    }
  }

  /**
   * 페이지 번호 — 생략하면 첫 페이지다.
   *
   * <p>범위를 넘는 번호는 여기서 막지 않는다. 전체 건수는 요청마다 달라지는 값이라 «없는 페이지»가 형식 위반이 아니고, 그 답은 빈 목록과 실제 전체 건수다.
   */
  static int page(String raw) {
    if (raw == null || raw.isBlank()) {
      return FIRST_PAGE;
    }
    int page;
    try {
      page = Integer.parseInt(raw.trim());
    } catch (NumberFormatException exception) {
      throw invalidPage(raw);
    }
    if (page < FIRST_PAGE) {
      throw invalidPage(raw);
    }
    return page;
  }

  /**
   * 그 쪽이 건너뛸 행 수가 데이터 접근 계층의 오프셋(int) 범위를 넘는가.
   *
   * <p>넘는 쪽은 조회하지 않고 빈 목록과 전체 수로 답한다 — 그대로 넘기면 오프셋이 넘쳐 장애로 접힌다. 범위 밖 쪽은 형식 위반이 아니라는 규칙({@link
   * #page})은 그대로다.
   */
  static boolean offsetOverflows(int page, int size) {
    return (long) (page - FIRST_PAGE) * size > Integer.MAX_VALUE;
  }

  /** 페이지 크기 — 생략하면 기본값이고, 다른 값은 받지 않는다. */
  static int size(String raw) {
    if (raw == null || raw.isBlank()) {
      return PAGE_SIZE;
    }
    if (!raw.trim().equals(String.valueOf(PAGE_SIZE))) {
      throw ActivityException.invalidRequest(
          "size must be %d, but was '%s'".formatted(PAGE_SIZE, raw));
    }
    return PAGE_SIZE;
  }

  private static ActivityException invalidPage(String raw) {
    return ActivityException.invalidRequest(
        "page must be a positive integer, but was '%s'".formatted(raw));
  }
}
