package com.yris.admin.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.UnauthenticatedException;
import com.yris.admin.testsupport.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;

/**
 * 절대 만료 판정과 프리플라이트 통과.
 *
 * <p>만료 경계를 실제 시간으로 확인할 수 없어 시계를 앞으로 돌린다.
 */
class SessionAuthenticationInterceptorTest {

  private static final Instant ISSUED_AT = Instant.parse("2026-08-16T00:00:00Z");
  private static final Duration TTL = Duration.ofDays(1);

  private final MutableClock clock = new MutableClock(ISSUED_AT);
  private final SessionAuthenticationInterceptor interceptor =
      new SessionAuthenticationInterceptor(clock, TTL);

  private final MockHttpServletResponse response = new MockHttpServletResponse();

  @Nested
  @DisplayName("유효한 세션")
  class ValidSession {

    @Test
    @DisplayName("통과시키고 계정 ID를 요청에 심는다")
    void passesAndMarksAccountId() {
      MockHttpServletRequest request = requestWithSession("admin-example", ISSUED_AT);

      assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
      assertThat(request.getAttribute(AdminSession.AUTHENTICATED_ACCOUNT_ID))
          .isEqualTo("admin-example");
    }

    @Test
    @DisplayName("요청을 처리해도 발급 시각이 밀리지 않는다")
    void doesNotSlideIssuedAt() {
      MockHttpServletRequest request = requestWithSession("admin-example", ISSUED_AT);

      interceptor.preHandle(request, response, new Object());
      clock.advance(Duration.ofHours(12));
      interceptor.preHandle(request, response, new Object());

      assertThat(AdminSession.read(request))
          .contains(new AdminSessionState("admin-example", ISSUED_AT));
    }
  }

  @Nested
  @DisplayName("만료 경계")
  class Expiry {

    @Test
    @DisplayName("만료 1초 전은 통과한다")
    void passesOneSecondBeforeExpiry() {
      MockHttpServletRequest request = requestWithSession("admin-example", ISSUED_AT);
      clock.setInstant(ISSUED_AT.plus(TTL).minusSeconds(1));

      assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
    }

    @Test
    @DisplayName("만료 시각 그 자체는 거부한다 — 내려준 값과 거부가 시작되는 시점이 같다")
    void rejectsAtExactExpiry() {
      MockHttpServletRequest request = requestWithSession("admin-example", ISSUED_AT);
      clock.setInstant(ISSUED_AT.plus(TTL));

      assertThatThrownBy(() -> interceptor.preHandle(request, response, new Object()))
          .isInstanceOf(UnauthenticatedException.class);
    }

    @Test
    @DisplayName("만료된 세션은 버려져 되살아나지 않는다")
    void discardsExpiredSession() {
      MockHttpServletRequest request = requestWithSession("admin-example", ISSUED_AT);
      clock.setInstant(ISSUED_AT.plus(TTL).plusSeconds(1));

      assertThatThrownBy(() -> interceptor.preHandle(request, response, new Object()))
          .isInstanceOf(UnauthenticatedException.class);
      assertThat(request.getSession(false)).isNull();
    }
  }

  @Nested
  @DisplayName("세션이 없거나 성립하지 않는다")
  class NoSession {

    @Test
    @DisplayName("세션이 없으면 거부한다")
    void rejectsWithoutSession() {
      assertThatThrownBy(
              () -> interceptor.preHandle(new MockHttpServletRequest(), response, new Object()))
          .isInstanceOf(UnauthenticatedException.class);
    }

    @Test
    @DisplayName("두 속성 중 하나라도 비면 거부한다")
    void rejectsIncompleteSession() {
      MockHttpServletRequest request = new MockHttpServletRequest();
      MockHttpSession session = new MockHttpSession();
      session.setAttribute(AdminSession.ISSUED_AT, ISSUED_AT);
      request.setSession(session);

      assertThatThrownBy(() -> interceptor.preHandle(request, response, new Object()))
          .isInstanceOf(UnauthenticatedException.class);
    }
  }

  @Test
  @DisplayName("프리플라이트는 검사를 비켜 간다 — 막으면 로그인 자체가 불가해진다")
  void skipsPreflight() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setMethod(HttpMethod.OPTIONS.name());
    request.addHeader(HttpHeaders.ORIGIN, "https://admin.example.com");
    request.addHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, HttpMethod.POST.name());

    assertThatCode(() -> interceptor.preHandle(request, response, new Object()))
        .doesNotThrowAnyException();
    assertThat(request.getSession(false)).isNull();
  }

  private MockHttpServletRequest requestWithSession(String accountId, Instant issuedAt) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    MockHttpSession session = new MockHttpSession();
    session.setAttribute(AdminSession.ACCOUNT_ID, accountId);
    session.setAttribute(AdminSession.ISSUED_AT, issuedAt);
    request.setSession(session);
    return request;
  }
}
