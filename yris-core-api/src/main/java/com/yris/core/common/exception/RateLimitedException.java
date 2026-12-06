package com.yris.core.common.exception;

import java.io.Serial;
import org.springframework.http.HttpHeaders;

/**
 * 코드가 이름으로 세는 레이트리밋 규칙의 초과 — 429 {@code rate-limited} + {@code Retry-After}.
 *
 * <p>경로 규칙은 필터가 응답을 직접 쓴다. 이 예외는 어드바이스가 받아 필터와 <b>글자 단위로 같은 본문</b>({@link #PROBLEM_BODY})을 낸다 —
 * 클라이언트가 두 경로를 구별할 수 없어야 한다. 그래서 다른 오류 응답과 달리 {@code instance}(요청 경로)를 싣지 않는다.
 */
public class RateLimitedException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  /** 429 문구. */
  public static final String DETAIL = "요청이 너무 많습니다. 잠시 뒤 다시 시도해 주세요.";

  /** 429 본문 — 형식은 다른 실패 응답과 같은 RFC 9457 이고 {@code type} 은 카탈로그 슬러그다. 필터와 어드바이스가 이 문자열 하나를 쓴다. */
  public static final String PROBLEM_BODY =
      """
      {"type":"%s","title":"Too Many Requests","status":429,"detail":"%s"}"""
          .formatted(ErrorCode.RATE_LIMITED.getSlug(), DETAIL);

  private final long retryAfterSeconds;

  public RateLimitedException(long retryAfterSeconds) {
    super(ErrorCode.RATE_LIMITED, DETAIL);
    this.retryAfterSeconds = retryAfterSeconds;
  }

  @Override
  public HttpHeaders responseHeaders() {
    HttpHeaders headers = new HttpHeaders();
    headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
    return headers;
  }
}
