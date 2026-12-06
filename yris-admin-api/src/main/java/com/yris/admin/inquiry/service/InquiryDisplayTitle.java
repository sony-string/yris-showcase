package com.yris.admin.inquiry.service;

/**
 * 목록·상세가 한 줄로 보여 주는 제목 — 저장하지 않고 읽을 때 만든다.
 *
 * <p>규칙은 접수 서버(core-api)의 알림 요약과 <strong>같다</strong>: 제목 칸이 있으면 그것을, 작품 추가 요청이면 작품명을, 나머지는 내용의 첫 줄을
 * 쓰고 80자에서 자른다. 두 레포가 같은 규칙을 각자 구현하므로 <strong>같은 입력에 같은 결과</strong>를 내는지 양쪽 테스트가 확인한다 — 어긋나면 한 문의가
 * Slack 알림과 어드민 목록에서 다른 이름으로 불린다.
 */
final class InquiryDisplayTitle {

  private static final int MAX_LENGTH = 80;
  private static final String ELLIPSIS = "…";

  private InquiryDisplayTitle() {}

  static String of(String title, String requestedAnimeTitle, String content) {
    String source = firstPresent(title, requestedAnimeTitle, firstNonBlankLine(content));
    if (source == null) {
      return "";
    }
    return source.length() <= MAX_LENGTH ? source : source.substring(0, MAX_LENGTH) + ELLIPSIS;
  }

  private static String firstPresent(String... candidates) {
    for (String candidate : candidates) {
      if (candidate != null && !candidate.isBlank()) {
        return candidate.strip();
      }
    }
    return null;
  }

  private static String firstNonBlankLine(String content) {
    if (content == null) {
      return null;
    }
    return content.lines().filter(line -> !line.isBlank()).findFirst().orElse(null);
  }
}
