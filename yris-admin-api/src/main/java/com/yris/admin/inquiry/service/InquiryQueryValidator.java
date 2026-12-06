package com.yris.admin.inquiry.service;

import com.yris.admin.crossdb.core.entity.InquiryStatus;
import com.yris.admin.inquiry.exception.InquiryException;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;

/**
 * 문의 조회·전환 파라미터 검증.
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다.</strong> 프레임워크가 만든 4xx 는 카탈로그 슬러그를 달지 못하고, 화면은 슬러그로 문구를 고른다 — 형제
 * 목록들과 같은 방식이다.
 *
 * <p>조회 파라미터 위반은 {@code invalid-query}, 요청 본문 위반은 {@code invalid-request}다. 화면이 두 실패를 다른 자리(필터 칩과
 * 처리 패널)에 표시한다.
 */
final class InquiryQueryValidator {

  static final int FIRST_PAGE = 1;
  static final int DEFAULT_PAGE_SIZE = 10;
  static final int MAX_PAGE_SIZE = 200;

  /** 종결 메모 상한 — 저장 열 길이와 같다. 넘치면 잘라 담지 않고 거절한다. */
  static final int MAX_NOTE_LENGTH = 500;

  private InquiryQueryValidator() {}

  /** 카테고리 필터 — 등록된 slug 만 받는다(숨긴 것 포함). 없는 값을 빈 결과로 흘리면 오타가 「문의 없음」으로 보인다. */
  static String category(String raw, Set<String> knownSlugs) {
    if (isAbsent(raw)) {
      return null;
    }
    String slug = raw.trim();
    if (!knownSlugs.contains(slug)) {
      throw InquiryException.invalidQuery(
          "category must be a registered slug, but was '%s'".formatted(raw));
    }
    return slug;
  }

  /** 상태 필터 — 어휘 밖이면 거절이다. */
  static InquiryStatus statusFilter(String raw) {
    if (isAbsent(raw)) {
      return null;
    }
    return InquiryStatus.tryFrom(raw.trim())
        .orElseThrow(
            () ->
                InquiryException.invalidQuery(
                    "status must be one of %s, but was '%s'".formatted(codes(), raw)));
  }

  /** 제출자 필터 — 대외 식별자(UUID) 형식만 본다. 없는 계정은 형식 위반이 아니라 빈 결과다. */
  static UUID submitterUid(String raw) {
    if (isAbsent(raw)) {
      return null;
    }
    try {
      return UUID.fromString(raw.trim());
    } catch (IllegalArgumentException e) {
      throw InquiryException.invalidQuery(
          "submitterUid must be a UUID, but was '%s'".formatted(raw));
    }
  }

  /** 페이지 번호 — 생략하면 첫 페이지다. 범위 밖 번호는 형식 위반이 아니라 빈 목록이다. */
  static int page(String raw) {
    if (isAbsent(raw)) {
      return FIRST_PAGE;
    }
    int page = integer(raw, "page");
    if (page < FIRST_PAGE) {
      throw InquiryException.invalidQuery(
          "page must be %d or greater, but was '%s'".formatted(FIRST_PAGE, raw));
    }
    return page;
  }

  /** 페이지 크기 — 생략하면 기본값이고 상한을 넘으면 거절이다(한 요청이 목록 전량을 만들지 않게). */
  static int size(String raw) {
    if (isAbsent(raw)) {
      return DEFAULT_PAGE_SIZE;
    }
    int size = integer(raw, "size");
    if (size < 1 || size > MAX_PAGE_SIZE) {
      throw InquiryException.invalidQuery(
          "size must be between 1 and %d, but was '%s'".formatted(MAX_PAGE_SIZE, raw));
    }
    return size;
  }

  /** 요청 상태 — 본문 값이라 위반은 {@code invalid-request}다. */
  static InquiryStatus requestedStatus(String raw) {
    if (isAbsent(raw)) {
      throw InquiryException.invalidRequest("status is required");
    }
    return InquiryStatus.tryFrom(raw.trim())
        .orElseThrow(
            () ->
                InquiryException.invalidRequest(
                    "status must be one of %s, but was '%s'".formatted(codes(), raw)));
  }

  /**
   * 종결 메모 — 앞뒤 공백을 걷고 비면 없는 것으로 본다.
   *
   * <p>종결이 아닌 전환에 메모가 실리면 거절한다. 조용히 버리면 어드민은 적어 둔 메모가 저장된 줄 알고, 그 메모는 어디에도 남지 않는다.
   */
  static String note(String raw, InquiryStatus requested) {
    String note = isAbsent(raw) ? null : raw.strip();
    if (note != null && !requested.isClosing()) {
      throw InquiryException.invalidRequest(
          "note is allowed only when closing an inquiry, but status was '%s'"
              .formatted(requested.code()));
    }
    if (note != null && note.length() > MAX_NOTE_LENGTH) {
      throw InquiryException.invalidRequest(
          "note must be %d characters or fewer, but was %d"
              .formatted(MAX_NOTE_LENGTH, note.length()));
    }
    return note;
  }

  private static boolean isAbsent(String raw) {
    return raw == null || raw.isBlank();
  }

  private static int integer(String raw, String parameter) {
    try {
      return Integer.parseInt(raw.trim());
    } catch (NumberFormatException e) {
      throw InquiryException.invalidQuery(
          "%s must be an integer, but was '%s'".formatted(parameter, raw));
    }
  }

  private static String codes() {
    return Arrays.stream(InquiryStatus.values()).map(InquiryStatus::code).toList().toString();
  }
}
