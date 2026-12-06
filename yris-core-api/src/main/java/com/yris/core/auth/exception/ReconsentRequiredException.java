package com.yris.core.auth.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

/**
 * 세션 갱신·재동의 제출 시점에 동의 버전이 미달이다 — 403 {@code reconsent-required} (ARCH §6 D-2).
 *
 * <p>본문의 {@code pendingPolicies}뿐 아니라 <b>재동의 티켓 쿠키까지</b> 함께 실어야 FE가 모달을 띄우고 {@code POST
 * /auth/reconsent}로 해소할 수 있다 — 그래서 이 예외가 응답 헤더를 들고 온다({@link YrisException#responseHeaders()}).
 *
 * <p>refresh 미달(케이스 17)과 재동의 재판정 미달(케이스 19)이 같은 예외로 모인다 — "새 메커니즘이 늘지 않는다"는 §6 D-2의 요점이 코드에서도 한 자리로
 * 나타난다.
 */
public class ReconsentRequiredException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private final transient List<PendingPolicy> pendingPolicies;
  private final transient HttpHeaders headers;

  public ReconsentRequiredException(
      List<PendingPolicy> pendingPolicies, ResponseCookie... cookies) {
    super(ErrorCode.RECONSENT_REQUIRED, "개정된 정책에 대한 동의가 필요합니다.");
    this.pendingPolicies = List.copyOf(pendingPolicies);
    this.headers = new HttpHeaders();
    for (ResponseCookie cookie : cookies) {
      headers.add(HttpHeaders.SET_COOKIE, cookie.toString());
    }
  }

  @Override
  public Map<String, Object> extensions() {
    return Map.of("pendingPolicies", pendingPolicies);
  }

  @Override
  public HttpHeaders responseHeaders() {
    return headers;
  }
}
