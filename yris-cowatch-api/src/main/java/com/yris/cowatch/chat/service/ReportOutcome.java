package com.yris.cowatch.chat.service;

/**
 * 신고 처리 구분.
 *
 * <p>사용자 응답은 넷 모두 같은 200 빈 본문이다 — 구분은 서버 로그와 {@code stub} 프로파일의 응답 헤더에서만 보인다.
 */
public enum ReportOutcome {
  ACCEPTED("accepted"),
  DUPLICATE("duplicate"),
  RATE_LIMITED("rate-limited"),
  REJECTED("rejected");

  private final String value;

  ReportOutcome(String value) {
    this.value = value;
  }

  /** 로그·헤더에 싣는 값. */
  public String value() {
    return value;
  }
}
