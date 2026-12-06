package com.yris.admin.blocklayout.service;

import com.yris.admin.blocklayout.exception.BlockLayoutException;

/**
 * 어드민 회차 목록의 조회 파라미터 검증.
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다.</strong> 프레임워크가 만든 4xx는 오류 카탈로그의 슬러그를 달지 못하고, 화면은 슬러그로 문구를 고르므로 그
 * 순간 사유 표시가 사라진다.
 *
 * <p>페이지 번호는 <strong>1부터</strong> 센다 — 어드민 목록 응답 봉투가 그 기준으로 서 있고, 목록마다 기준이 갈리면 화면이 목록 수만큼 다른 규칙을 읽게
 * 된다.
 *
 * <p>범위 밖 페이지는 여기서 막지 않는다. 전체 건수는 요청마다 달라지는 값이라 「없는 페이지」가 형식 위반이 아니고, 그 답은 빈 목록과 실제 전체 건수다. 같은 이유로
 * 그 작품에 없는 통산 번호도 형식 위반이 아니다.
 */
final class EpisodeListQueryValidator {

  /** 첫 페이지 번호. */
  static final int FIRST_PAGE = 1;

  /** 페이지 크기 기본값 — 화면이 크기를 싣지 않으면 이 값이다. */
  static final int DEFAULT_PAGE_SIZE = 100;

  /**
   * 페이지 크기 상한.
   *
   * <p>회차가 천 단위인 작품이 있어 상한이 없으면 한 요청이 목록 전량을 만든다. 화면의 「이전·다음 페이지」는 이 상한 안에서 돈다.
   */
  static final int MAX_PAGE_SIZE = 200;

  private EpisodeListQueryValidator() {}

  /** 페이지 번호 — 생략하면 첫 페이지다. */
  static int page(String raw) {
    if (isAbsent(raw)) {
      return FIRST_PAGE;
    }
    int page = positiveInt(raw, "page");
    if (page < FIRST_PAGE) {
      throw invalid("page", raw, "must be %d or greater".formatted(FIRST_PAGE));
    }
    return page;
  }

  /** 페이지 크기 — 생략하면 기본값이다. */
  static int size(String raw) {
    if (isAbsent(raw)) {
      return DEFAULT_PAGE_SIZE;
    }
    int size = positiveInt(raw, "size");
    if (size < 1 || size > MAX_PAGE_SIZE) {
      throw invalid("size", raw, "must be between 1 and %d".formatted(MAX_PAGE_SIZE));
    }
    return size;
  }

  /** 시즌 필터 — 생략하면 전 시즌이라 {@code null}이다. */
  static Integer season(String raw) {
    if (isAbsent(raw)) {
      return null;
    }
    int season = positiveInt(raw, "season");
    if (season < 1) {
      throw invalid("season", raw, "must be 1 or greater");
    }
    return season;
  }

  /** 이동할 통산 회차 번호 — 생략하면 번호 점프를 하지 않는다는 뜻이라 {@code null}이다. */
  static Integer startAbsolute(String raw) {
    if (isAbsent(raw)) {
      return null;
    }
    int startAbsolute = positiveInt(raw, "startAbsolute");
    if (startAbsolute < 1) {
      throw invalid("startAbsolute", raw, "must be 1 or greater");
    }
    return startAbsolute;
  }

  private static boolean isAbsent(String raw) {
    return raw == null || raw.isBlank();
  }

  private static int positiveInt(String raw, String parameter) {
    try {
      return Integer.parseInt(raw.trim());
    } catch (NumberFormatException e) {
      throw invalid(parameter, raw, "must be an integer");
    }
  }

  private static BlockLayoutException invalid(String parameter, String raw, String requirement) {
    return BlockLayoutException.invalidRequest(
        "%s %s, but was '%s'".formatted(parameter, requirement, raw));
  }
}
