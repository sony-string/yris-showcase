package com.yris.admin.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseCookie;

/**
 * 삭제 쿠키가 발급 쿠키와 같은 쿠키를 가리키는가.
 *
 * <p>이름·경로가 하나라도 다르면 브라우저는 지우는 대신 새 쿠키를 하나 더 만든다 — 그러면 원본 식별자가 그대로 살아남는다.
 */
class AdminSessionCookiesTest {

  private final AdminSessionCookies cookies =
      new AdminSessionCookies("ADMIN_SESSION", "/", true, "Strict");

  @Test
  @DisplayName("삭제 쿠키는 값이 비어 있고 Max-Age가 0이다")
  void expiredCookieHasNoValueAndZeroMaxAge() {
    ResponseCookie cookie = cookies.expired();

    assertThat(cookie.getName()).isEqualTo("ADMIN_SESSION");
    assertThat(cookie.getValue()).isEmpty();
    assertThat(cookie.getMaxAge()).isZero();
  }

  @Test
  @DisplayName("삭제 쿠키가 발급 속성을 그대로 되풀이한다")
  void expiredCookieRepeatsIssuedAttributes() {
    ResponseCookie cookie = cookies.expired();

    assertThat(cookie.getPath()).isEqualTo("/");
    assertThat(cookie.isSecure()).isTrue();
    assertThat(cookie.isHttpOnly()).isTrue();
    assertThat(cookie.getSameSite()).isEqualTo("Strict");
    // 도메인을 붙이지 않는다 — 붙는 순간 형제 서브도메인 요청에도 쿠키가 따라간다.
    assertThat(cookie.getDomain()).isNull();
  }
}
