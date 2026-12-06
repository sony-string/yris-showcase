package com.yris.core.common.ratelimit;

import com.yris.core.common.security.AccessTokenAuthenticationFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 인증된 계정 — 인증 필터가 심어 둔 식별자를 읽는다.
 *
 * <p>그래서 레이트리밋 필터는 인증 필터 <b>뒤</b>에 서야 한다. 앞에 서면 속성이 아직 없어 모든 요청이 규칙을 건너뛰고, 그 사실이 조용히 지나간다.
 *
 * <p>비로그인 요청은 빈 값이라 규칙을 건너뛴다 — 계정 단위 규칙에 익명 요청을 한 버킷으로 몰면 한 사람의 남용이 모두를 막는다.
 */
@Component
public class UserKeyResolver implements RateLimitKeyResolver {

  @Override
  public String key() {
    return "user";
  }

  @Override
  public Optional<String> resolve(HttpServletRequest request) {
    Object userId = request.getAttribute(AccessTokenAuthenticationFilter.AUTHENTICATED_USER_ID);
    return Optional.ofNullable(userId).map(String::valueOf);
  }
}
