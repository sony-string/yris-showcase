package com.yris.core.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.nimbusds.jwt.SignedJWT;
import com.yris.core.common.security.AuthCookies;
import com.yris.core.common.token.AccessTokenProvider;
import com.yris.core.common.token.RefreshTokenProvider;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.AuthTestData;
import com.yris.core.support.GoogleOAuthStub;
import jakarta.servlet.http.Cookie;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 세션 갱신 게이트·재동의·로그아웃·프로필 조회 — 케이스 13~22, 27, 28, 45 · SPEC-FDH-336-core-be 케이스 10·11(회원 불변). */
class SessionIntegrationTest extends AuthIntegrationTestSupport {

  @Nested
  @DisplayName("세션 갱신")
  class Refresh {

    @Test
    @DisplayName("RT를 회전하고 AT를 낸다")
    void rotatesAndIssuesAccessToken() {
      String refreshToken = registeredSession();

      MvcTestResult result = refresh(refreshToken);

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.accessToken").asString().isNotBlank();
      assertThat(cookieValue(result, AuthCookies.REFRESH_TOKEN))
          .isNotBlank()
          .isNotEqualTo(refreshToken);
    }

    @Test
    @DisplayName("회전된 구 RT를 다시 쓰면 거부한다")
    void rejectsRotatedToken() {
      String refreshToken = registeredSession();
      refresh(refreshToken);

      assertThat(refresh(refreshToken))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("refresh-rejected");
    }

    @Test
    @DisplayName("RT가 없으면 거부한다")
    void rejectsMissingToken() {
      assertThat(refresh(null)).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("탈퇴한 계정의 RT는 다른 기기 것이어도 거부한다")
    void rejectsWithdrawnAccount() {
      String refreshToken = registeredSession();
      data.withdraw(userId());

      assertThat(refresh(refreshToken))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("refresh-rejected");
    }

    @Test
    @DisplayName("토큰의 사용자 식별자는 내부 id가 아니라 uid다")
    void carriesUidAsSubject() {
      Session session = authenticate(registeredSession());
      UUID uid = data.uidOf(userId());

      // JWT payload는 누구나 디코드한다 — 내부 auto-increment id가 실리면 그대로 노출이다(§6 D-10).
      AccessTokenProvider verifier = new AccessTokenProvider(tokenProperties, Clock.systemUTC());
      assertThat(verifier.verify(session.accessToken())).contains(uid);
      RefreshTokenProvider rtVerifier =
          new RefreshTokenProvider(tokenProperties, Clock.systemUTC());
      assertThat(rtVerifier.verify(session.refreshToken()))
          .get()
          .extracting(claims -> claims.uid())
          .isEqualTo(uid);
    }

    @Test
    @DisplayName("FDH-339 케이스 10 — 회원 AT의 클레임은 sub·iat·exp 셋뿐이고 kind 칸이 없다")
    void keepsMemberAccessTokenClaims() throws ParseException {
      Session session = authenticate(registeredSession());

      // kind 클레임은 시스템 계정 AT에만 실린다 — 회원 AT는 바뀌지 않는다(ARCH-FDH-336 §5 ②).
      assertThat(SignedJWT.parse(session.accessToken()).getJWTClaimsSet().getClaims())
          .containsOnlyKeys("sub", "iat", "exp");
    }
  }

  @Nested
  @DisplayName("재동의 게이트")
  class ReconsentGate {

    @Test
    @DisplayName("FDH-339 케이스 11 — 동의가 미달이면 AT 대신 403과 회전 RT·재동의 티켓을 준다")
    void blocksRefreshWhenConsentIsStale() {
      String refreshToken = registeredSession();
      data.revise(AuthTestData.PRIVACY_POLICY, 2);

      MvcTestResult result = refresh(refreshToken);

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("reconsent-required");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.pendingPolicies[0].slug")
          .isEqualTo(AuthTestData.PRIVACY_POLICY);
      assertThat(result).bodyJson().doesNotHavePath("$.accessToken");
      assertThat(cookieValue(result, AuthCookies.REFRESH_TOKEN))
          .isNotBlank()
          .isNotEqualTo(refreshToken);
      assertThat(cookieValue(result, AuthCookies.TICKET)).isNotBlank();
    }

    @Test
    @DisplayName("개정분에 동의하면 이력을 쌓고 세션을 잇는다")
    void resumesSessionAfterReconsent() {
      String refreshToken = registeredSession();
      long userId = userId();
      data.revise(AuthTestData.PRIVACY_POLICY, 2);

      MvcTestResult blocked = refresh(refreshToken);
      String ticket = cookieValue(blocked, AuthCookies.TICKET);
      String rotated = cookieValue(blocked, AuthCookies.REFRESH_TOKEN);

      MvcTestResult result = reconsent(ticket, rotated, "privacy-policy=2");

      assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
      assertThat(cookieValue(result, AuthCookies.REFRESH_TOKEN)).isNotBlank();
      assertThat(cookie(result, AuthCookies.TICKET).getMaxAge()).isZero();
      // 개정분이 append-only로 쌓인다 — 이력에 표시 언어는 기록하지 않는다(ARCH §4 ⑦).
      assertThat(data.consentsOf(userId))
          .extracting(row -> row.get("slug"), row -> row.get("version"))
          .containsExactly(
              tuple("privacy-policy", 1), tuple("privacy-policy", 2), tuple("terms", 1));

      // 회전 의미론 — 동반된 구 RT는 등재돼 살아 있는 RT가 2장이 되지 않는다.
      assertThat(refresh(rotated)).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(refresh(cookieValue(result, AuthCookies.REFRESH_TOKEN))).hasStatusOk();
    }

    @Test
    @DisplayName("제출 사이에 또 개정되면 갱신된 티켓과 함께 다시 막는다")
    void rejudgesAtSubmissionTime() {
      String refreshToken = registeredSession();
      data.revise(AuthTestData.PRIVACY_POLICY, 2);

      MvcTestResult blocked = refresh(refreshToken);
      String ticket = cookieValue(blocked, AuthCookies.TICKET);
      data.revise(AuthTestData.TERMS, 2);

      MvcTestResult result = reconsent(ticket, null, "privacy-policy=2");

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.pendingPolicies[0].slug")
          .isEqualTo(AuthTestData.TERMS);
      assertThat(cookieValue(result, AuthCookies.TICKET)).isNotBlank();
    }

    @Test
    @DisplayName("가입 티켓이나 쓰레기 값으로는 재동의를 확정할 수 없다")
    void rejectsInvalidReconsentTicket() {
      registeredSession();
      data.revise(AuthTestData.PRIVACY_POLICY, 2);

      assertThat(reconsent(signupTicketOfAnotherAccount(), null, "privacy-policy=2"))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("onboarding-ticket-invalid");
      assertThat(reconsent("not-a-ticket", null, "privacy-policy=2"))
          .hasStatus(HttpStatus.UNAUTHORIZED);
    }
  }

  @Nested
  @DisplayName("로그아웃")
  class Logout {

    @Test
    @DisplayName("RT를 무효화하고 쿠키를 지운다")
    void endsSession() {
      String refreshToken = registeredSession();

      MvcTestResult result = logout(refreshToken);

      assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
      assertThat(cookie(result, AuthCookies.REFRESH_TOKEN).getMaxAge()).isZero();
      assertThat(refresh(refreshToken)).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("RT가 없거나 무효여도 204다")
    void isIdempotent() {
      assertThat(logout(null)).hasStatus(HttpStatus.NO_CONTENT);
      assertThat(logout("not-a-token")).hasStatus(HttpStatus.NO_CONTENT);

      String refreshToken = registeredSession();
      logout(refreshToken);
      assertThat(logout(refreshToken)).hasStatus(HttpStatus.NO_CONTENT);
    }
  }

  @Nested
  @DisplayName("프로필 조회")
  class Profile {

    @Test
    @DisplayName("유효한 AT면 닉네임·식별 코드·이메일만 준다")
    void returnsThreeFields() {
      MvcTestResult result = getMe(authenticate(registeredSession()).accessToken());

      assertThat(result).hasStatusOk();
      // 값은 가입 트랜잭션이 발급한 이름·코드와 현재 이메일 행이다.
      assertThat(result).bodyJson().extractingPath("$.nickname").asString().isNotBlank();
      assertThat(result).bodyJson().extractingPath("$.nicknameCode").asString().matches("^\\d{6}$");
      assertThat(result).bodyJson().extractingPath("$.email").isEqualTo("member@example.com");
      // 계약에 없는 필드가 새어 나오지 않는지 — 응답 키가 정확히 3개다. OAuth 이름·사진은 없다.
      assertThat(result).bodyJson().extractingPath("$").asMap().hasSize(3);
    }

    @Test
    @DisplayName("AT가 없거나 만료됐으면 401이다")
    void rejectsMissingOrExpiredToken() {
      registeredSession();

      assertThat(mvc.get().uri("/v1/users/me"))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
      assertThat(getMe(expiredAccessToken(data.uidOf(userId()))))
          .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("티켓을 Bearer로 내밀어도 인증되지 않는다")
    void rejectsTicketAsBearer() {
      String ticket = signupTicketOfAnotherAccount();

      assertThat(getMe(ticket))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }

    @Test
    @DisplayName("케이스 45 — RT를 Bearer로 내밀어도 인증되지 않는다(로그아웃한 RT 포함)")
    void rejectsRefreshTokenAsBearer() {
      String refreshToken = registeredSession();

      assertThat(getMe(refreshToken))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");

      // 블랙리스트는 재발급 경로에서만 조회한다 — 막는 것은 서명 키가 다르다는 사실뿐이다.
      logout(refreshToken);
      assertThat(getMe(refreshToken)).hasStatus(HttpStatus.UNAUTHORIZED);
    }
  }

  private MvcTestResult logout(String refreshToken) {
    var request = mvc.post().uri("/auth/logout");
    if (refreshToken != null) {
      request = request.cookie(new Cookie(AuthCookies.REFRESH_TOKEN, refreshToken));
    }
    return request.exchange();
  }

  private MvcTestResult getMe(String accessToken) {
    return mvc.get()
        .uri("/v1/users/me")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
        .exchange();
  }

  /** 같은 서명 키로 만료된 AT를 만든다 — 시각만 과거로 옮긴 진짜 토큰이라 서명은 유효하다. */
  private String expiredAccessToken(UUID uid) {
    Clock past = Clock.fixed(Instant.now().minus(Duration.ofHours(1)), ZoneOffset.UTC);
    return new AccessTokenProvider(tokenProperties, past).issue(uid);
  }

  /** 아직 가입하지 않은 소셜 계정의 가입 티켓 — 일반 API 인증에 쓰이지 않는지 보는 재료다. */
  private String signupTicketOfAnotherAccount() {
    GoogleOAuthStub.profile("google-sub-other", "다른사람", "other@yris.live", null);
    String ticket = signupTicket();
    GoogleOAuthStub.reset();
    return ticket;
  }

  private long userId() {
    return data.activeUserIdOf(GoogleOAuthStub.currentSub());
  }
}
