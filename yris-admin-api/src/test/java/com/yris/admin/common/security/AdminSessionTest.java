package com.yris.admin.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;

/** 세션을 만들고 읽고 버리는 규칙. */
class AdminSessionTest {

  private static final Instant ISSUED_AT = Instant.parse("2026-08-16T00:00:00Z");

  @Nested
  @DisplayName("발급")
  class Issue {

    @Test
    @DisplayName("두 속성을 담은 세션을 만든다")
    void storesAccountIdAndIssuedAt() {
      MockHttpServletRequest request = new MockHttpServletRequest();

      AdminSession.issue(request, "admin-example", ISSUED_AT);

      assertThat(AdminSession.read(request))
          .contains(new AdminSessionState("admin-example", ISSUED_AT));
    }

    @Test
    @DisplayName("딸려 온 세션은 버리고 새 식별자로 발급한다")
    void replacesPreexistingSession() {
      MockHttpServletRequest request = new MockHttpServletRequest();
      MockHttpSession planted = new MockHttpSession();
      request.setSession(planted);

      AdminSession.issue(request, "admin-example", ISSUED_AT);

      HttpSession issued = request.getSession(false);
      assertThat(issued).isNotNull().isNotSameAs(planted);
      // 미리 심어 둔 세션이 로그인 뒤에도 살아 있으면 그 식별자를 아는 쪽이 남의 세션을 타고 들어온다.
      assertThat(planted.isInvalid()).isTrue();
    }
  }

  @Nested
  @DisplayName("읽기")
  class Read {

    @Test
    @DisplayName("세션이 없으면 비어 있다")
    void emptyWithoutSession() {
      assertThat(AdminSession.read(new MockHttpServletRequest())).isEmpty();
    }

    @Test
    @DisplayName("세션 조회가 세션을 만들지 않는다")
    void doesNotCreateSession() {
      MockHttpServletRequest request = new MockHttpServletRequest();

      AdminSession.read(request);

      assertThat(request.getSession(false)).isNull();
    }

    @Test
    @DisplayName("계정 ID가 없는 세션은 유효하지 않다")
    void requiresAccountId() {
      MockHttpServletRequest request = new MockHttpServletRequest();
      MockHttpSession session = new MockHttpSession();
      session.setAttribute(AdminSession.ISSUED_AT, ISSUED_AT);
      request.setSession(session);

      assertThat(AdminSession.read(request)).isEmpty();
    }

    @Test
    @DisplayName("발급 시각이 없는 세션은 유효하지 않다")
    void requiresIssuedAt() {
      MockHttpServletRequest request = new MockHttpServletRequest();
      MockHttpSession session = new MockHttpSession();
      session.setAttribute(AdminSession.ACCOUNT_ID, "admin-example");
      request.setSession(session);

      assertThat(AdminSession.read(request)).isEmpty();
    }

    @Test
    @DisplayName("계정 ID가 빈 문자열이면 유효하지 않다 — 행위자 이름이 빌 수 없다")
    void rejectsBlankAccountId() {
      MockHttpServletRequest request = new MockHttpServletRequest();
      MockHttpSession session = new MockHttpSession();
      session.setAttribute(AdminSession.ACCOUNT_ID, "");
      session.setAttribute(AdminSession.ISSUED_AT, ISSUED_AT);
      request.setSession(session);

      assertThat(AdminSession.read(request)).isEmpty();
    }
  }

  @Nested
  @DisplayName("폐기")
  class Discard {

    @Test
    @DisplayName("세션이 있으면 없앤다")
    void invalidatesExistingSession() {
      MockHttpServletRequest request = new MockHttpServletRequest();
      MockHttpSession session = new MockHttpSession();
      request.setSession(session);

      AdminSession.discard(request);

      assertThat(session.isInvalid()).isTrue();
      assertThat(request.getSession(false)).isNull();
    }

    @Test
    @DisplayName("세션이 없어도 조용히 끝난다 — 로그아웃의 멱등이 여기서 나온다")
    void isNoOpWithoutSession() {
      MockHttpServletRequest request = new MockHttpServletRequest();

      AdminSession.discard(request);

      assertThat(request.getSession(false)).isNull();
    }
  }

  @Test
  @DisplayName("만료 시각은 발급 시각에 수명을 더한 값이다")
  void expiresAtIsIssuedAtPlusTtl() {
    AdminSessionState state = new AdminSessionState("admin-example", ISSUED_AT);

    assertThat(state.expiresAt(Duration.ofDays(1)))
        .isEqualTo(Instant.parse("2026-08-17T00:00:00Z"));
  }
}
