package com.yris.admin.auth.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.ISSUED_AT;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.times;

import com.yris.admin.auth.dto.interdomain.command.LoginCommand;
import com.yris.admin.auth.dto.interdomain.result.LoginResult;
import com.yris.admin.auth.service.AdminAuthService;
import com.yris.admin.common.security.AdminSession;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 웹 경계의 계약 — 형식 검증·응답 스키마·세션 수명이 여기서 드러난다.
 *
 * <p>발급 시각 + 하루라는 만료 규칙이 응답 값과 실제 거부 시점 양쪽에 같은 모양으로 나타나는지를 본다.
 */
@WebMvcTest(AuthController.class)
@Import(AdminSessionTestSupport.class)
class AuthControllerTest {

  private static final Instant EXPIRES_AT = ISSUED_AT.plus(Duration.ofDays(1));
  private static final String PASSWORD = AdminAccountFixtures.KYP.password();

  @Autowired private MockMvcTester mvc;
  @Autowired private MutableClock clock;

  @MockitoBean private AdminAuthService adminAuthService;

  /** 시계 빈은 컨텍스트와 함께 살아남는다 — 앞으로 돌린 테스트가 다음 테스트의 기준 시각을 옮기지 않게 되돌린다. */
  @BeforeEach
  void resetClock() {
    clock.setInstant(ISSUED_AT);
  }

  @Nested
  @DisplayName("로그인")
  class Login {

    @Test
    @DisplayName("계정 ID와 만료 시각을 돌려준다")
    void returnsAccountIdAndExpiry() {
      given(adminAuthService.authenticate(new LoginCommand(ACCOUNT_ID, PASSWORD)))
          .willReturn(new LoginResult(ACCOUNT_ID));

      assertThat(login(ACCOUNT_ID, PASSWORD))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.accountId")
          .isEqualTo(ACCOUNT_ID);
    }

    @Test
    @DisplayName("만료 시각이 발급 시각의 정확히 하루 뒤다")
    void expiresExactlyOneDayAfterIssue() {
      given(adminAuthService.authenticate(new LoginCommand(ACCOUNT_ID, PASSWORD)))
          .willReturn(new LoginResult(ACCOUNT_ID));

      assertThat(login(ACCOUNT_ID, PASSWORD))
          .bodyJson()
          .extractingPath("$.expiresAt")
          .isEqualTo(EXPIRES_AT.toString());
    }

    @Test
    @DisplayName("세션에 계정 ID와 발급 시각을 담는다")
    void storesSessionAttributes() {
      given(adminAuthService.authenticate(new LoginCommand(ACCOUNT_ID, PASSWORD)))
          .willReturn(new LoginResult(ACCOUNT_ID));

      MvcTestResult result = login(ACCOUNT_ID, PASSWORD);

      var session = result.getRequest().getSession(false);
      assertThat(session).isNotNull();
      assertThat(session.getAttribute(AdminSession.ACCOUNT_ID)).isEqualTo(ACCOUNT_ID);
      assertThat(session.getAttribute(AdminSession.ISSUED_AT)).isEqualTo(ISSUED_AT);
    }

    @Test
    @DisplayName("아이디의 앞뒤 공백을 걷어 내고 대조한다")
    void trimsAccountId() {
      given(adminAuthService.authenticate(new LoginCommand(ACCOUNT_ID, PASSWORD)))
          .willReturn(new LoginResult(ACCOUNT_ID));

      assertThat(login("  " + ACCOUNT_ID + "  ", PASSWORD)).hasStatusOk();

      then(adminAuthService).should().authenticate(new LoginCommand(ACCOUNT_ID, PASSWORD));
    }
  }

  @Nested
  @DisplayName("형식 위반")
  class InvalidRequest {

    @Test
    @DisplayName("아이디가 비면 400 invalid-request로 거절한다")
    void rejectsBlankId() {
      assertBadRequest(login("", PASSWORD));
      assertBadRequest(login("   ", PASSWORD));
      assertBadRequest(exchangeLogin("{\"password\":\"" + PASSWORD + "\"}"));
    }

    @Test
    @DisplayName("비밀번호가 비면 400 invalid-request로 거절한다")
    void rejectsEmptyPassword() {
      assertBadRequest(login(ACCOUNT_ID, ""));
      assertBadRequest(exchangeLogin("{\"id\":\"" + ACCOUNT_ID + "\"}"));
    }

    @Test
    @DisplayName("공백만으로 이루어진 비밀번호는 유효하다 — 트림하지 않는다")
    void acceptsWhitespaceOnlyPassword() {
      given(adminAuthService.authenticate(new LoginCommand(ACCOUNT_ID, "   ")))
          .willReturn(new LoginResult(ACCOUNT_ID));

      assertThat(login(ACCOUNT_ID, "   ")).hasStatusOk();
    }

    @Test
    @DisplayName("비밀번호가 72바이트를 넘으면 400이다 — 한글 25자는 75바이트다")
    void rejectsPasswordBeyondSeventyTwoBytes() {
      assertBadRequest(login(ACCOUNT_ID, "가".repeat(25)));
    }

    @Test
    @DisplayName("정확히 72바이트면 대조까지 진행한다")
    void acceptsPasswordAtSeventyTwoBytes() {
      String password = "가".repeat(24);
      given(adminAuthService.authenticate(new LoginCommand(ACCOUNT_ID, password)))
          .willReturn(new LoginResult(ACCOUNT_ID));

      assertThat(login(ACCOUNT_ID, password)).hasStatusOk();
    }

    @Test
    @DisplayName("형식 위반이면 계정을 조회하지 않는다 — 400 응답이 아이디의 실존을 나르지 않는다")
    void doesNotReachAccountLookup() {
      assertBadRequest(login(ACCOUNT_ID, "가".repeat(25)));
      assertBadRequest(login("nobody", "가".repeat(25)));

      then(adminAuthService).should(times(0)).authenticate(any());
    }

    @Test
    @DisplayName("실패 응답에 입력 평문이 실리지 않는다")
    void neverEchoesPassword() {
      String password = "가".repeat(25);

      assertThat(login(ACCOUNT_ID, password)).bodyText().doesNotContain(password);
    }

    @Test
    @DisplayName("메서드가 다르면 405이고 슬러그는 invalid-request다")
    void rejectsWrongMethod() {
      assertThat(mvc.get().uri("/auth/login").exchange())
          .hasStatus(HttpStatus.METHOD_NOT_ALLOWED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    @Test
    @DisplayName("JSON이 아니면 415다 — 폼 전송이 닿을 수 있는 유일한 차단선이다")
    void rejectsNonJsonContentType() {
      assertThat(
              mvc.post()
                  .uri("/auth/login")
                  .contentType(MediaType.TEXT_PLAIN)
                  .content("id=admin-example&password=x")
                  .exchange())
          .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
  }

  @Nested
  @DisplayName("세션 조회")
  class Session {

    @Test
    @DisplayName("계정 ID와 만료 시각을 돌려준다")
    void returnsAccountIdAndExpiry() {
      assertThat(mvc.get().uri("/auth/session").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.accountId")
          .isEqualTo(ACCOUNT_ID);
    }

    @Test
    @DisplayName("조회해도 만료가 밀리지 않는다")
    void doesNotSlideExpiry() {
      var session = authenticatedSession();

      assertExpiresAt(mvc.get().uri("/auth/session").session(session).exchange());
      clock.advance(Duration.ofHours(3));
      assertExpiresAt(mvc.get().uri("/auth/session").session(session).exchange());
    }

    @Test
    @DisplayName("계정 ID는 세션에서 온다 — 클라이언트가 보낸 값은 무시된다")
    void ignoresClientSuppliedAccountId() {
      assertThat(
              mvc.get()
                  .uri("/auth/session")
                  .param("accountId", "someone-else")
                  .session(authenticatedSession())
                  .exchange())
          .bodyJson()
          .extractingPath("$.accountId")
          .isEqualTo(ACCOUNT_ID);
    }

    @Test
    @DisplayName("세션 없이 오면 401 unauthenticated다")
    void rejectsWithoutSession() {
      assertThat(mvc.get().uri("/auth/session").exchange())
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }

    @Test
    @DisplayName("401 응답에 세션 삭제 쿠키가 함께 나간다")
    void carriesExpiredCookieOnRejection() {
      MvcTestResult result = mvc.get().uri("/auth/session").exchange();

      assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE))
          .contains("ADMIN_SESSION=")
          .contains("Max-Age=0");
    }
  }

  @Nested
  @DisplayName("로그아웃")
  class Logout {

    @Test
    @DisplayName("세션을 없애고 삭제 쿠키를 내린다")
    void discardsSessionAndClearsCookie() {
      var session = authenticatedSession();

      MvcTestResult result = mvc.post().uri("/auth/logout").session(session).exchange();

      assertThat(result).hasStatusOk();
      assertThat(session.isInvalid()).isTrue();
      assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");
    }

    @Test
    @DisplayName("바디 없는 요청은 그대로 통과한다 — 로그아웃은 보낼 값이 없다")
    void acceptsRequestWithoutBody() {
      assertThat(mvc.post().uri("/auth/logout").exchange()).hasStatusOk();
    }

    @Test
    @DisplayName("폼 전송은 415로 끊긴다 — 다른 사이트가 이 경로를 직접 때릴 수 있다")
    void rejectsFormSubmission() {
      assertThat(
              mvc.post()
                  .uri("/auth/logout")
                  .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                  .content("x=1")
                  .exchange())
          .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    @Test
    @DisplayName("세션이 없어도 같은 200과 같은 삭제 쿠키다")
    void isIdempotentWithoutSession() {
      MvcTestResult result = mvc.post().uri("/auth/logout").exchange();

      assertThat(result).hasStatusOk().bodyText().isEmpty();
      assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");
    }
  }

  private MvcTestResult login(String id, String password) {
    return exchangeLogin("{\"id\":%s,\"password\":%s}".formatted(quote(id), quote(password)));
  }

  private MvcTestResult exchangeLogin(String body) {
    return mvc.post()
        .uri("/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static String quote(String value) {
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  private static void assertExpiresAt(MvcTestResult result) {
    assertThat(result)
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.expiresAt")
        .isEqualTo(EXPIRES_AT.toString());
  }

  private static void assertBadRequest(MvcTestResult result) {
    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
  }
}
