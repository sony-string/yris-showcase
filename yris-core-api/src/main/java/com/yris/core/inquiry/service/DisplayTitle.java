package com.yris.core.inquiry.service;

/**
 * 목록·알림이 한 줄로 보여 주는 제목 — 저장하지 않고 읽을 때 만든다.
 *
 * <p>제목 칸이 있는 폼은 그것을, 작품 추가 요청은 작품명을, 나머지는 내용의 첫 줄을 쓴다. 저장하지 않는 이유는 원본이 바뀌면 같이 바뀌어야 하는 파생값이기 때문이고,
 * 어드민과 알림이 같은 규칙을 공유해야 한 문의가 두 화면에서 다른 이름으로 보이지 않는다.
 */
final class DisplayTitle {

  /** 한 줄에 들어가는 길이. 넘으면 자르고 말줄임표를 붙인다. */
  private static final int MAX_LENGTH = 80;

  private static final String ELLIPSIS = "…";

  private DisplayTitle() {}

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

  /** 내용은 여러 줄일 수 있다 — 빈 줄로 시작하는 본문에서 빈 제목이 나오지 않게 첫 「내용 있는」 줄을 고른다. */
  private static String firstNonBlankLine(String content) {
    if (content == null) {
      return null;
    }
    return content.lines().filter(line -> !line.isBlank()).findFirst().orElse(null);
  }
}
