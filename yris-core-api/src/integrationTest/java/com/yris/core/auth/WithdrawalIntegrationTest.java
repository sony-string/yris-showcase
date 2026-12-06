package com.yris.core.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.security.AuthCookies;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.GoogleOAuthStub;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 탈퇴와 즉시 재가입 — 케이스 23~25 (FR-13 · ARCH §6 D-1). */
class WithdrawalIntegrationTest extends AuthIntegrationTestSupport {

  @Nested
  @DisplayName("탈퇴")
  class Withdraw {

    @Test
    @DisplayName("users.deleted_at 하나만 세팅하고 세션을 끊는다")
    void softDeletesAccountAndEndsSession() {
      Session session = authenticate(registeredSession());
      long userId = userId();

      MvcTestResult result = withdraw(session);

      assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
      assertThat(cookie(result, AuthCookies.REFRESH_TOKEN).getMaxAge()).isZero();
      assertThat(data.userRow(userId).get("deleted_at")).isNotNull();

      // 자식 행은 자체 상태 컬럼 없이 부모를 따른다 — 지우지도 표시하지도 않는다(§6 D-1 · 2026-07-25 개정).
      assertThat(data.credentialRow(userId)).isNotNull();
      assertThat(data.profileRow(userId)).isNotNull();
      // 그래서 활성 판정은 부모 조인이다 — 행은 남아 있어도 활성 자격 증명은 0이다.
      assertThat(data.countCredentials()).isEqualTo(1);
      assertThat(data.countActiveCredentials()).isZero();

      assertThat(refresh(session.refreshToken())).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("탈퇴 직후 잔여 AT로는 아무것도 조회할 수 없다")
    void rejectsRemainingAccessToken() {
      Session session = authenticate(registeredSession());
      withdraw(session);

      // 서명·만료로는 아직 유효한 AT다 — 막는 것은 인증 사용자 조회 공통 경로의 활성 검사다(ARCH §7 완화책).
      assertThat(
              mvc.get()
                  .uri("/v1/users/me")
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken()))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }
  }

  @Nested
  @DisplayName("즉시 재가입")
  class Rejoin {

    @Test
    @DisplayName("같은 소셜 계정이 신규 분기를 타고 새 users 행으로 가입된다")
    void createsBrandNewAccount() {
      String refreshToken = registeredSession();
      long previousUserId = userId();
      withdraw(authenticate(refreshToken));

      // 탈퇴 credential 행이 그대로 남아 있어도 신규 분기다 — (provider, provider_user_id) DB 유니크가
      // 없어(§6 D-1 · 2026-07-25 개정) 같은 쌍이 공존할 수 있고, 활성 계정 검사만 통과하면 INSERT가 선다.
      assertThat(data.countCredentials()).isEqualTo(1);
      MvcTestResult callback = callback();
      assertThat(location(callback)).isEqualTo("http://localhost:5173/?auth=consent_required");

      MvcTestResult signup =
          signup(cookieValue(callback, AuthCookies.TICKET), "privacy-policy=1", "terms=1");

      assertThat(signup).hasStatus(HttpStatus.NO_CONTENT);
      long newUserId = userId();
      assertThat(newUserId).isNotEqualTo(previousUserId);
      assertThat(data.countUsers()).isEqualTo(2);
      // 같은 소셜 계정의 자격 증명 행이 2벌 공존하고, 그중 활성은 새 계정 것 하나다.
      assertThat(data.countCredentials()).isEqualTo(2);
      assertThat(data.countActiveCredentials()).isEqualTo(1);
      // 이전 계정의 동의 이력·프로필과 이어지지 않는다 — 완전 신규다(US-6.3).
      assertThat(data.consentsOf(newUserId)).hasSize(2);
      assertThat(data.consentsOf(previousUserId)).hasSize(2);
      assertThat(data.profileRow(newUserId)).isNotNull();
      assertThat(data.profileRow(previousUserId)).isNotNull();
    }
  }

  private long userId() {
    return data.activeUserIdOf(GoogleOAuthStub.currentSub());
  }

  private MvcTestResult withdraw(Session session) {
    return mvc.delete()
        .uri("/auth/me")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
        .cookie(new Cookie(AuthCookies.REFRESH_TOKEN, session.refreshToken()))
        .exchange();
  }
}
