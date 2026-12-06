package com.yris.core.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.security.AuthCookies;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.AuthTestData;
import com.yris.core.support.GoogleOAuthStub;
import com.yris.core.testsupport.CapturedUsageEvents;
import com.yris.core.testsupport.CapturedUsageEvents.Event;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 계정 이용 사건 — 가입·로그인·재동의·재발급·로그아웃·탈퇴와 {@code /auth} 요청의 방문자 번호 헤더. */
class AccountUsageEventIntegrationTest extends AuthIntegrationTestSupport {

  private static final String VISITOR_HEADER = "X-Yris-Visitor-Id";
  private static final String NO_TRACK_HEADER = "X-Yris-No-Track";

  private CapturedUsageEvents events;

  @BeforeEach
  void startCapture() {
    events = CapturedUsageEvents.start();
  }

  @AfterEach
  void stopCapture() {
    events.close();
  }

  private MvcTestResult signupWithHeaders(String ticket, String visitorId) {
    MockMvcRequestBuilder request =
        mvc.post()
            .uri("/auth/signup")
            .contentType(MediaType.APPLICATION_JSON)
            .content(signupBody(MINIMAL_PROFILE, "privacy-policy=1", "terms=1"));
    if (ticket != null) {
      request = request.cookie(new Cookie(AuthCookies.TICKET, ticket));
    }
    if (visitorId != null) {
      request = request.header(VISITOR_HEADER, visitorId);
    }
    return request.exchange();
  }

  private MvcTestResult post(String uri, String refreshToken, String... headerPairs) {
    MockMvcRequestBuilder request = mvc.post().uri(uri);
    if (refreshToken != null) {
      request = request.cookie(new Cookie(AuthCookies.REFRESH_TOKEN, refreshToken));
    }
    for (int i = 0; i + 1 < headerPairs.length; i += 2) {
      request = request.header(headerPairs[i], headerPairs[i + 1]);
    }
    return request.exchange();
  }

  private Event single(String message) {
    List<Event> found = events.of(message);
    assertThat(found).as(message).hasSize(1);
    return found.getFirst();
  }

  @Nested
  @DisplayName("가입")
  class SignUp {

    @Test
    @DisplayName("케이스 15·22 — 가입 204는 provider=google·logged_in=true 한 건이고, 유효한 번호 헤더는 header로 싣는다")
    void recordsSignUpWithHeader() {
      String ticket = signupTicket();
      String visitorId = UUID.randomUUID().toString();

      MvcTestResult result = signupWithHeaders(ticket, visitorId);

      assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
      assertThat(single("account.sign_up").fields())
          .containsEntry("action", "account")
          .containsEntry("category", "sign_up")
          .containsEntry("provider", "google")
          .containsEntry("logged_in", true)
          .containsEntry("visitor_id", visitorId)
          .containsEntry("visitor_source", "header");
    }

    @Test
    @DisplayName("케이스 15 — 번호 헤더가 있어도 가입 응답은 헤더 없을 때와 같다")
    void keepsResponseRegardlessOfHeader() {
      MvcTestResult without = signupWithHeaders(signupTicket(), null);
      data.clean();
      data.seedRequiredPolicies();
      MvcTestResult with = signupWithHeaders(signupTicket(), UUID.randomUUID().toString());

      assertThat(with).hasStatus(without.getResponse().getStatus());
      assertThat(cookieValue(with, AuthCookies.REFRESH_TOKEN)).isNotBlank();
      assertThat(with.getResponse().getHeader(VISITOR_HEADER)).isNull();
    }

    @Test
    @DisplayName("케이스 16 — 번호 헤더가 틀리거나 없으면 visitor_id·visitor_source가 null이고 오류가 없다")
    void leavesVisitorEmptyWithoutValidHeader() {
      assertThat(signupWithHeaders(signupTicket(), "xyz")).hasStatus(HttpStatus.NO_CONTENT);
      data.clean();
      data.seedRequiredPolicies();
      assertThat(signupWithHeaders(signupTicket(), null)).hasStatus(HttpStatus.NO_CONTENT);

      assertThat(events.of("account.sign_up"))
          .hasSize(2)
          .allSatisfy(
              event ->
                  assertThat(event.fields())
                      .containsEntry("visitor_id", null)
                      .containsEntry("visitor_source", null));
    }

    @Test
    @DisplayName("케이스 23 — 무효 티켓·만 14세 미만·프로필 누락이면 사건이 없다")
    void recordsNothingOnFailedSignUp() {
      assertThat(signupWithHeaders("not-a-ticket", null)).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(
              signupWithProfile(
                  signupTicket(), "{\"birthDate\":\"2020-01-01\"}", "privacy-policy=1", "terms=1"))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(signupWithProfile(signupTicket(), null, "privacy-policy=1", "terms=1"))
          .hasStatus(HttpStatus.BAD_REQUEST);

      assertThat(events.of("account.sign_up")).isEmpty();
    }
  }

  @Nested
  @DisplayName("로그인")
  class Login {

    @Test
    @DisplayName("케이스 24 — 콜백 즉시 로그인은 provider=google·visitor_id=null·logged_in=true 한 건이다")
    void recordsLogin() {
      registeredSession();
      events.clear();

      assertThat(callback()).hasStatus(HttpStatus.FOUND);

      assertThat(single("account.login").fields())
          .containsEntry("provider", "google")
          .containsEntry("visitor_id", null)
          .containsEntry("logged_in", true);
    }

    @Test
    @DisplayName("케이스 25 — 신규·재동의·실패 분기는 로그인 사건이 없다")
    void recordsNothingWithoutLogin() {
      callback();
      registeredSession();
      data.revise(AuthTestData.PRIVACY_POLICY, 2);
      callback();
      mvc.get()
          .uri(CALLBACK)
          .param("code", "stub-authorization-code")
          .param("state", "other-state")
          .cookie(new Cookie(AuthCookies.OAUTH_STATE, STATE))
          .exchange();

      assertThat(events.of("account.login")).isEmpty();
    }
  }

  @Nested
  @DisplayName("재동의")
  class Reconsent {

    @Test
    @DisplayName("케이스 26 — 재동의 204는 칸 없이 logged_in=true·visitor_source=header 한 건이다")
    void recordsReconsent() {
      String refreshToken = registeredSession();
      data.revise(AuthTestData.PRIVACY_POLICY, 2);
      MvcTestResult blocked = refresh(refreshToken);
      String visitorId = UUID.randomUUID().toString();
      events.clear();

      MvcTestResult result =
          mvc.post()
              .uri("/auth/reconsent")
              .contentType(MediaType.APPLICATION_JSON)
              .content(consentsBody("privacy-policy=2"))
              .cookie(new Cookie(AuthCookies.TICKET, cookieValue(blocked, AuthCookies.TICKET)))
              .cookie(
                  new Cookie(
                      AuthCookies.REFRESH_TOKEN, cookieValue(blocked, AuthCookies.REFRESH_TOKEN)))
              .header(VISITOR_HEADER, visitorId)
              .exchange();

      assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
      Event event = single("account.reconsent");
      assertThat(event.fields().keySet())
          .containsExactly(
              "event_id",
              "action",
              "category",
              "visitor_id",
              "visitor_source",
              "logged_in",
              "client");
      assertThat(event.fields())
          .containsEntry("logged_in", true)
          .containsEntry("visitor_id", visitorId)
          .containsEntry("visitor_source", "header");
    }

    @Test
    @DisplayName("케이스 27 — 동의 미달 403·무효 티켓이면 재동의 사건이 없다")
    void recordsNothingOnFailedReconsent() {
      String refreshToken = registeredSession();
      data.revise(AuthTestData.PRIVACY_POLICY, 2);
      MvcTestResult blocked = refresh(refreshToken);
      String ticket = cookieValue(blocked, AuthCookies.TICKET);
      data.revise(AuthTestData.TERMS, 2);

      assertThat(reconsent(ticket, null, "privacy-policy=2")).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(reconsent("not-a-ticket", null, "privacy-policy=2"))
          .hasStatus(HttpStatus.UNAUTHORIZED);

      assertThat(events.of("account.reconsent")).isEmpty();
    }
  }

  @Nested
  @DisplayName("재발급")
  class Refresh {

    @Test
    @DisplayName("케이스 28 — 유효 RT는 outcome=ok·logged_in=true 한 건이다")
    void recordsOk() {
      String refreshToken = registeredSession();
      events.clear();

      assertThat(refresh(refreshToken)).hasStatusOk();

      assertThat(single("account.session_refresh").fields())
          .containsEntry("outcome", "ok")
          .containsEntry("logged_in", true);
    }

    @Test
    @DisplayName("케이스 29 — 무효·등재·비활성 RT는 각각 outcome=rejected·logged_in=false이고 401은 그대로다")
    void recordsRejections() {
      String refreshToken = registeredSession();
      refresh(refreshToken);
      String inactive = registeredSessionOfAnotherAccount();
      data.withdraw(data.activeUserIdOf("google-sub-inactive"));
      events.clear();

      for (String token : new String[] {"not-a-token", refreshToken, inactive}) {
        assertThat(refresh(token))
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("refresh-rejected");
      }

      assertThat(events.of("account.session_refresh"))
          .hasSize(3)
          .allSatisfy(
              event ->
                  assertThat(event.fields())
                      .containsEntry("outcome", "rejected")
                      .containsEntry("logged_in", false));
    }

    @Test
    @DisplayName("케이스 30 — 동의 미달은 outcome=reconsent_required이고 403은 그대로다")
    void recordsReconsentRequired() {
      String refreshToken = registeredSession();
      data.revise(AuthTestData.PRIVACY_POLICY, 2);
      events.clear();

      assertThat(refresh(refreshToken)).hasStatus(HttpStatus.FORBIDDEN);

      assertThat(single("account.session_refresh").fields())
          .containsEntry("outcome", "reconsent_required")
          .containsEntry("logged_in", false);
    }

    @Test
    @DisplayName("케이스 18 — 번호 헤더와 함께 X-Yris-No-Track: 1이 오면 번호 없이 opted_out이다")
    void dropsVisitorIdWhenNoTrack() {
      String refreshToken = registeredSession();
      events.clear();

      MvcTestResult result =
          post(
              "/auth/refresh",
              refreshToken,
              VISITOR_HEADER,
              UUID.randomUUID().toString(),
              NO_TRACK_HEADER,
              "1");

      assertThat(result).hasStatusOk();
      assertThat(single("account.session_refresh").fields())
          .containsEntry("visitor_id", null)
          .containsEntry("visitor_source", "opted_out");
    }

    @Test
    @DisplayName("케이스 19 — 거부 헤더 값이 1이 아니면 번호가 그대로 실린다")
    void keepsVisitorIdForOtherValues() {
      String refreshToken = registeredSession();
      String visitorId = UUID.randomUUID().toString();
      events.clear();

      post(
          "/auth/refresh",
          refreshToken,
          VISITOR_HEADER,
          visitorId,
          NO_TRACK_HEADER,
          "yes",
          "Sec-GPC",
          "0");

      assertThat(single("account.session_refresh").fields())
          .containsEntry("visitor_id", visitorId)
          .containsEntry("visitor_source", "header");
    }
  }

  @Nested
  @DisplayName("로그아웃·탈퇴")
  class SessionEnd {

    @Test
    @DisplayName("케이스 33 — 유효·무효·없는 RT 로그아웃마다 logged_in=false 한 건이고, 유효한 번호 헤더는 header로 싣는다")
    void recordsEveryLogout() {
      String refreshToken = registeredSession();
      String visitorId = UUID.randomUUID().toString();
      events.clear();

      assertThat(post("/auth/logout", refreshToken, VISITOR_HEADER, visitorId))
          .hasStatus(HttpStatus.NO_CONTENT);
      assertThat(post("/auth/logout", "not-a-token")).hasStatus(HttpStatus.NO_CONTENT);
      assertThat(post("/auth/logout", null)).hasStatus(HttpStatus.NO_CONTENT);

      List<Event> logouts = events.of("account.logout");
      assertThat(logouts)
          .hasSize(3)
          .allSatisfy(event -> assertThat(event.fields()).containsEntry("logged_in", false));
      assertThat(logouts.getFirst().fields())
          .containsEntry("visitor_id", visitorId)
          .containsEntry("visitor_source", "header");
      assertThat(logouts.get(1).fields()).containsEntry("visitor_source", null);
    }

    @Test
    @DisplayName("케이스 34 — 탈퇴 204는 logged_in=true, 번호는 헤더 값인 한 건이다")
    void recordsDelete() {
      Session session = authenticate(registeredSession());
      String visitorId = UUID.randomUUID().toString();
      events.clear();

      MvcTestResult result =
          mvc.delete()
              .uri("/auth/me")
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
              .header(VISITOR_HEADER, visitorId)
              .cookie(new Cookie(AuthCookies.REFRESH_TOKEN, session.refreshToken()))
              .exchange();

      assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
      assertThat(single("account.delete").fields())
          .containsEntry("logged_in", true)
          .containsEntry("visitor_id", visitorId)
          .containsEntry("visitor_source", "header");
    }
  }

  /** 다른 소셜 계정으로 가입한 세션 — 비활성 계정 케이스의 재료다. */
  private String registeredSessionOfAnotherAccount() {
    GoogleOAuthStub.profile("google-sub-inactive", "다른사람", "inactive@yris.live", null);
    String refreshToken = registeredSession();
    GoogleOAuthStub.reset();
    return refreshToken;
  }
}
