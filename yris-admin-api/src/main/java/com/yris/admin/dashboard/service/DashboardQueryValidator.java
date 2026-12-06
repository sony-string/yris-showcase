package com.yris.admin.dashboard.service;

import com.yris.admin.dashboard.exception.DashboardException;

/**
 * 조회 파라미터 검증 — 페이지 번호·페이지 크기·검색어 셋.
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다.</strong> 프레임워크가 만든 4xx는 오류 카탈로그의 슬러그를 달지 못하고, 화면은 슬러그로 문구를 고르므로 그
 * 순간 사유 표시가 사라진다.
 *
 * <p>페이지 크기를 <strong>한 값만</strong> 받는다. 화면에 크기를 조절하는 수단이 없어 다른 값이 오는 것은 계약을 벗어난 호출이고, 나중에 넓히는 것은 가산
 * 변경이라 좁게 시작하는 쪽이 되돌리기 쉽다.
 *
 * <p>{@code detail} 문면은 진단용 영문이다 — 어긋난 파라미터와 사유를 적어 서버 로그와 개발자 도구에서 원인이 바로 읽히게 한다.
 */
final class DashboardQueryValidator {

  /** 화면이 크기를 조절하지 않으므로 이 값 하나만 받는다. 생략도 이 값으로 본다. */
  static final int PAGE_SIZE = 10;

  /** 첫 페이지 번호. 화면의 번호 페이지네이션과 같은 기준으로 1부터 센다. */
  static final int FIRST_PAGE = 1;

  /** 검색어 상한. 이보다 긴 값은 사람이 친 검색어가 아니라 실수로 붙여넣은 본문이다. */
  static final int MAX_QUERY_LENGTH = 100;

  private DashboardQueryValidator() {}

  /**
   * 페이지 번호 — 생략하면 첫 페이지다.
   *
   * <p>범위를 넘는 번호는 여기서 막지 않는다. 전체 건수는 요청마다 달라지는 값이라 «없는 페이지»가 형식 위반이 아니고, 그 답은 빈 목록과 실제 전체 건수다.
   */
  static int page(String raw) {
    if (raw == null || raw.isBlank()) {
      return FIRST_PAGE;
    }
    int page = parsePositiveInt(raw.trim());
    if (page < FIRST_PAGE) {
      throw DashboardException.invalidQuery(
          "page must be a positive integer, but was '%s'".formatted(raw));
    }
    return page;
  }

  /** 페이지 크기 — 생략하면 기본값이고, 다른 값은 받지 않는다. */
  static int size(String raw) {
    if (raw == null || raw.isBlank()) {
      return PAGE_SIZE;
    }
    if (!raw.trim().equals(String.valueOf(PAGE_SIZE))) {
      throw DashboardException.invalidQuery(
          "size must be %d, but was '%s'".formatted(PAGE_SIZE, raw));
    }
    return PAGE_SIZE;
  }

  /**
   * 검색어 — 트림한 뒤 길이를 본다.
   *
   * <p>공백만 든 검색어를 «검색어 없음»과 같게 다룬다. 둘 다 서버가 답할 수 있는 질문이 아니고, 화면이 붙일 문면도 같다.
   */
  static String searchText(String raw) {
    String trimmed = raw == null ? "" : raw.trim();
    if (trimmed.isEmpty() || trimmed.length() > MAX_QUERY_LENGTH) {
      throw DashboardException.invalidQuery(
          "query must be 1 to %d characters after trimming, but was %d"
              .formatted(MAX_QUERY_LENGTH, trimmed.length()));
    }
    return trimmed;
  }

  private static int parsePositiveInt(String raw) {
    try {
      return Integer.parseInt(raw);
    } catch (NumberFormatException e) {
      throw DashboardException.invalidQuery(
          "page must be a positive integer, but was '%s'".formatted(raw));
    }
  }
}
