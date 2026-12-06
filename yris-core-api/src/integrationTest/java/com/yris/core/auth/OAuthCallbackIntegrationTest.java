package com.yris.core.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.security.AuthCookies;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.AuthTestData;
import com.yris.core.support.GoogleOAuthStub;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** OAuth 시작과 콜백 3분기 — 케이스 1~6 (ARCH §9 ①). */
class OAuthCallbackIntegrationTest extends AuthIntegrationTestSupport {

  @Nested
  @DisplayName("OAuth 시작")
  class Start {

    @Test
    @DisplayName("Google 인가 URL로 보내고 state 쿠키를 심는다")
    void redirectsToProviderWithState() {
      MvcTestResult result = mvc.get().uri("/auth/oauth/google").exchange();

      assertThat(result).hasStatus(HttpStatus.FOUND);
      assertThat(location(result)).startsWith("https://accounts.google.com/o/oauth2/v2/auth");

      Cookie state = cookie(result, AuthCookies.OAUTH_STATE);
      assertThat(state).isNotNull();
      assertThat(state.getValue()).isNotBlank();
      assertThat(state.isHttpOnly()).isTrue();
      assertThat(state.getPath()).isEqualTo("/auth");
      // 인가 URL의 state와 쿠키가 같은 값이어야 콜백 대조가 성립한다.
      assertThat(location(result)).contains("state=" + state.getValue());
    }

    @Test
    @DisplayName("1차에 열려 있지 않은 provider는 400 invalid-request다")
    void rejectsInactiveProvider() {
      assertThat(mvc.get().uri("/auth/oauth/kakao"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
  }

  @Nested
  @DisplayName("콜백 ⓐ 즉시 로그인")
  class ImmediateLogin {

    @Test
    @DisplayName("활성 계정·동의 최신이면 RT를 심고 쿼리 없이 착지시킨다")
    void issuesRefreshTokenAndLandsWithoutQuery() {
      long userId = data.activeMember(GoogleOAuthStub.currentSub());

      MvcTestResult result = callback();

      assertThat(result).hasStatus(HttpStatus.FOUND);
      assertThat(location(result)).isEqualTo("http://localhost:5173/");
      assertThat(cookieValue(result, AuthCookies.REFRESH_TOKEN)).isNotBlank();
      assertThat(cookie(result, AuthCookies.TICKET)).isNull();
      // 프로필 3종은 재로그인 시점 upsert로 갱신된다(auth.md 팀 결정 2026-07-15). 이메일은 이메일 행이 원천이다.
      assertThat(data.userRow(userId)).containsEntry("name", "김영표");
      assertThat(data.currentEmailRow(userId)).containsEntry("email", "member@example.com");
    }
  }

  @Nested
  @DisplayName("콜백 ⓑ 신규")
  class NewAccount {

    @Test
    @DisplayName("계정도 토큰도 만들지 않고 가입 티켓만 심는다")
    void issuesSignupTicketWithoutCreatingAccount() {
      MvcTestResult result = callback();

      assertThat(result).hasStatus(HttpStatus.FOUND);
      assertThat(location(result)).isEqualTo("http://localhost:5173/?auth=consent_required");
      assertThat(cookieValue(result, AuthCookies.TICKET)).isNotBlank();
      assertThat(cookie(result, AuthCookies.REFRESH_TOKEN)).isNull();
      assertThat(data.countUsers()).isZero();
      assertThat(data.countActiveCredentials()).isZero();
      // 프로필도 가입 확정 트랜잭션의 몫이다 — 콜백 단계에서는 아직 아무것도 만들지 않는다(FR-18).
      assertThat(countProfiles()).isZero();
    }
  }

  @Nested
  @DisplayName("콜백 ⓒ 재동의")
  class ReconsentRequired {

    @Test
    @DisplayName("개정된 정책만 쿼리에 실어 재동의 티켓과 함께 착지시킨다")
    void carriesOnlyRevisedPolicies() {
      data.activeMember(GoogleOAuthStub.currentSub());
      data.revise(AuthTestData.PRIVACY_POLICY, 2);

      MvcTestResult result = callback();

      assertThat(result).hasStatus(HttpStatus.FOUND);
      assertThat(location(result))
          .isEqualTo("http://localhost:5173/?auth=reconsent_required&policies=privacy-policy");
      assertThat(cookieValue(result, AuthCookies.TICKET)).isNotBlank();
      assertThat(cookie(result, AuthCookies.REFRESH_TOKEN)).isNull();
    }
  }

  @Nested
  @DisplayName("콜백 실패")
  class Failure {

    @Test
    @DisplayName("state가 어긋나면 부수효과 없이 error로 착지시킨다")
    void rejectsStateMismatch() {
      data.activeMember(GoogleOAuthStub.currentSub());

      MvcTestResult result =
          mvc.get()
              .uri(CALLBACK)
              .param("code", "stub-authorization-code")
              .param("state", STATE)
              .cookie(new Cookie(AuthCookies.OAUTH_STATE, "another-state"))
              .exchange();

      assertThat(result).hasStatus(HttpStatus.FOUND);
      assertThat(location(result)).isEqualTo("http://localhost:5173/?auth=error");
      assertThat(cookie(result, AuthCookies.REFRESH_TOKEN)).isNull();
      assertThat(cookie(result, AuthCookies.TICKET)).isNull();
    }

    @Test
    @DisplayName("코드 교환이 실패해도 계정·토큰·티켓을 만들지 않는다")
    void rejectsFailedCodeExchange() {
      GoogleOAuthStub.failTokenExchange();

      MvcTestResult result = callback();

      assertThat(result).hasStatus(HttpStatus.FOUND);
      assertThat(location(result)).isEqualTo("http://localhost:5173/?auth=error");
      assertThat(cookie(result, AuthCookies.REFRESH_TOKEN)).isNull();
      assertThat(cookie(result, AuthCookies.TICKET)).isNull();
      assertThat(data.countUsers()).isZero();
    }
  }

  /** {@code user_profiles} 행 수 — 픽스처에 없는 조회라 여기서 센다(부수효과 없음 확인용). */
  private int countProfiles() {
    return jdbcTemplate.queryForObject("select count(*) from user_profiles", Integer.class);
  }
}
