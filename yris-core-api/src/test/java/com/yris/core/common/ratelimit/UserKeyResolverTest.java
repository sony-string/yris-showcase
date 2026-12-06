package com.yris.core.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.security.AccessTokenAuthenticationFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** 계정 단위 규칙의 키 — 인증 필터가 심은 식별자를 읽고, 없으면 규칙을 건너뛴다. */
class UserKeyResolverTest {

  private final UserKeyResolver resolver = new UserKeyResolver();

  @Test
  @DisplayName("인증된 요청은 계정 식별자를 키로 쓴다")
  void usesAuthenticatedAccountId() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute(AccessTokenAuthenticationFilter.AUTHENTICATED_USER_ID, 42L);

    assertThat(resolver.resolve(request)).contains("42");
  }

  @Test
  @DisplayName("비로그인 요청은 키가 없어 규칙을 건너뛴다")
  void skipsAnonymousRequest() {
    // 익명 요청을 한 버킷으로 몰면 한 사람의 남용이 모두를 막는다.
    assertThat(resolver.resolve(new MockHttpServletRequest())).isEmpty();
  }
}
