package com.yris.core.event.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;
import org.springframework.http.HttpHeaders;

/**
 * 같은 사람이 같은 이벤트에 30초 안에 댓글을 또 썼음 — 429 {@code rate-limited}.
 *
 * <p>레이트리밋 필터와 같은 슬러그·같은 {@code Retry-After} 헤더를 낸다. 화면이 두 출처를 가를 까닭이 없다. 필터가 아니라 서비스가 내는 것은 검증을
 * 통과한 쓰기만 세야 해서다 — 필터는 본문을 읽기 전에 토큰을 쓴다.
 */
public class EventCommentRateLimitedException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private final long retryAfterSeconds;

  public EventCommentRateLimitedException(long retryAfterSeconds) {
    super(ErrorCode.RATE_LIMITED, "댓글은 30초에 하나만 쓸 수 있습니다.");
    this.retryAfterSeconds = retryAfterSeconds;
  }

  @Override
  public HttpHeaders responseHeaders() {
    HttpHeaders headers = new HttpHeaders();
    headers.set(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
    return headers;
  }
}
