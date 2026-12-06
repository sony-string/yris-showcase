package com.yris.admin.enrichment.service;

import com.yris.admin.enrichment.exception.EnrichmentException;

/**
 * 보강 후보 목록의 좁히기·쪽 파라미터 검증.
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다.</strong> 프레임워크가 만든 4xx는 오류 카탈로그의 슬러그를 달지 못하고, 화면은 슬러그로 문구를 고르므로 그
 * 순간 사유 표시가 사라진다(형제 목록 조회가 세운 방식).
 *
 * <p><strong>범위 밖 쪽은 여기서 막지 않는다.</strong> 전체 건수는 요청마다 달라지는 값이라 「없는 쪽」이 형식 위반이 아니고, 그 답은 빈 목록과 실제 전체
 * 건수다.
 *
 * <p><strong>쪽 크기 상한은 거부가 아니라 접기다.</strong> 상한을 넘겨 보낸 요청을 400으로 돌려주면 화면이 그 값을 고칠 자리가 없다 — 쪽 크기는 사람이
 * 손으로 정하는 값이 아니라 화면이 만들어 보내는 값이기 때문이다. 응답이 접힌 실효값을 함께 내리므로 화면의 마지막 쪽 계산이 서버를 따라간다.
 *
 * <p>{@code detail} 문면은 진단용 영문이다 — 어긋난 파라미터와 사유를 적어 서버 로그와 개발자 도구에서 원인이 바로 읽히게 한다.
 */
final class EnrichmentQueryValidator {

  /** 첫 쪽 번호. 어드민 목록 응답 봉투가 1부터 세는 기준으로 서 있다. */
  static final int FIRST_PAGE = 1;

  /** 쪽 크기 기본값 — 화면이 크기를 싣지 않으면 이 값이다. */
  static final int DEFAULT_PAGE_SIZE = 20;

  /**
   * 쪽 크기 상한.
   *
   * <p>형제 회차 목록의 100/200을 따르지 않는다. 저쪽 행은 회차 한 줄이고 이 탭의 행은 구조 본문 전량과 하네스 지적 전량을 싣는다 — 상한을 그만큼 올리면
   * 「응답 크기가 쪽 크기에 묶인다」는 서버 쪽 나누기의 근거가 상한 안에서 다시 무너진다.
   */
  static final int MAX_PAGE_SIZE = 50;

  private EnrichmentQueryValidator() {}

  /** 쪽 번호 — 생략하면 첫 쪽이다. */
  static int page(String raw) {
    if (isAbsent(raw)) {
      return FIRST_PAGE;
    }
    int page = integer(raw, "page");
    if (page < FIRST_PAGE) {
      throw invalid("page", raw, "must be %d or greater".formatted(FIRST_PAGE));
    }
    return page;
  }

  /** 쪽 크기 — 생략하면 기본값이고, 상한을 넘으면 거부가 아니라 상한으로 접는다. */
  static int size(String raw) {
    if (isAbsent(raw)) {
      return DEFAULT_PAGE_SIZE;
    }
    int size = integer(raw, "size");
    if (size < 1) {
      throw invalid("size", raw, "must be 1 or greater");
    }
    return Math.min(size, MAX_PAGE_SIZE);
  }

  /**
   * 회차 구간의 경계 하나 — 생략하면 그쪽 경계가 없다(열린 구간).
   *
   * @param field 어긋났을 때 {@code detail}에 적을 파라미터 이름
   */
  static Integer episodeBoundary(String raw, String field) {
    if (isAbsent(raw)) {
      return null;
    }
    int episode = integer(raw, field);
    if (episode < 1) {
      throw invalid(field, raw, "must be 1 or greater");
    }
    return episode;
  }

  /** 시작이 끝보다 뒤면 답할 수 있는 질문이 아니다. 한쪽만 실린 열린 구간은 검사 대상이 아니다. */
  static void requireOrderedEpisodes(Integer from, Integer to) {
    if (from != null && to != null && from > to) {
      throw EnrichmentException.invalidQuery(
          "episodeFrom must not exceed episodeTo, but was episodeFrom=%d episodeTo=%d"
              .formatted(from, to));
    }
  }

  /**
   * 블록 종류 — 앞뒤 공백을 걷어 빈 값이면 생략으로 접는다.
   *
   * <p><strong>닫힌 목록으로 검증하지 않는다.</strong> 계약이 종류를 하나 더해도 서버를 고치지 않고 필터가 서야 한다. 대가는 오타가 400이 아니라
   * 0건으로 도착하는 것이고, 화면이 드롭다운으로 값을 내므로 손으로 칠 자리가 없다는 것이 그 대가를 감당하는 근거다.
   */
  static String blockType(String raw) {
    if (raw == null) {
      return null;
    }
    String trimmed = raw.strip();
    return trimmed.isEmpty() ? null : trimmed;
  }

  /** 미통과 조건 — 생략하면 걸지 않는다. 슬러그 5종 밖은 거절한다. */
  static FailedCondition failedCondition(String raw) {
    if (isAbsent(raw)) {
      return null;
    }
    String slug = raw.strip();
    return FailedCondition.fromSlug(slug)
        .orElseThrow(
            () -> invalid("failedCondition", raw, "must be one of the five condition slugs"));
  }

  private static boolean isAbsent(String raw) {
    return raw == null || raw.isBlank();
  }

  private static int integer(String raw, String field) {
    try {
      return Integer.parseInt(raw.strip());
    } catch (NumberFormatException exception) {
      throw invalid(field, raw, "must be an integer");
    }
  }

  private static EnrichmentException invalid(String field, String raw, String requirement) {
    return EnrichmentException.invalidQuery(
        "%s %s, but was '%s'".formatted(field, requirement, raw));
  }
}
