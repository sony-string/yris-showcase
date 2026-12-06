package com.yris.cowatch.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.security.AuthenticatedUser;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 웹 계층 배선 — 토큰 인증 필터·{@code @AuthenticatedUser} 해석기·CORS를 테스트 전용 컨트롤러 하나로 확인한다.
 *
 * <p>운영 CORS 허용 목록(운영 웹 오리진)을 속성으로 준다. 기본값은 로컬 웹 개발 서버 주소다.
 */
@WebMvcTest(
    controllers = WebConfigTest.ProbeController.class,
    properties = "yris.cors.allowed-origins=https://yris.live")
@Import(WebConfigTest.ProbeController.class)
class WebConfigTest {

  private static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");

  @Autowired private MockMvcTester mockMvc;

  /** 인증된 사용자를 그대로 돌려준다. */
  @RestController
  static class ProbeController {

    @GetMapping("/test/me")
    String me(@AuthenticatedUser UUID userId) {
      return userId.toString();
    }

    @GetMapping("/test/open")
    String open() {
      return "open";
    }

    @GetMapping("/test/maybe")
    String maybe(@AuthenticatedUser(required = false) UUID userId) {
      return userId == null ? "guest" : userId.toString();
    }
  }

  @Nested
  @DisplayName("토큰 인증")
  class Authentication {

    @Test
    @DisplayName("core 방식으로 서명한 액세스 토큰이면 인자로 사용자를 받는다")
    void acceptsAccessToken() {
      assertThat(
              mockMvc
                  .get()
                  .uri("/test/me")
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(U1)))
          .hasStatusOk()
          .bodyText()
          .isEqualTo(U1.toString());
    }

    @Test
    @DisplayName("리프레시 토큰(jti)은 401 unauthenticated다")
    void rejectsRefreshToken() {
      String refresh =
          TestTokens.sign(
              TestTokens.LOCAL_SECRET,
              TestTokens.accessClaims(U1.toString(), Duration.ofMinutes(10))
                  .jwtID("refresh")
                  .build());

      assertUnauthenticated(refresh);
    }

    @Test
    @DisplayName("가입 티켓 모양(purpose)은 401 unauthenticated다")
    void rejectsTicket() {
      String ticket =
          TestTokens.sign(
              TestTokens.LOCAL_SECRET,
              TestTokens.accessClaims(U1.toString(), Duration.ofMinutes(10))
                  .claim("purpose", "SIGNUP")
                  .build());

      assertUnauthenticated(ticket);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"만료", "다른 서명", "sub가 UUID 아님"})
    @DisplayName("규칙을 어긴 토큰은 401 unauthenticated다")
    void rejectsViolations(String violation) {
      String token =
          switch (violation) {
            case "만료" ->
                TestTokens.sign(
                    TestTokens.LOCAL_SECRET,
                    TestTokens.accessClaims(U1.toString(), Duration.ofSeconds(-1)).build());
            case "다른 서명" ->
                TestTokens.sign(
                    "another-secret",
                    TestTokens.accessClaims(U1.toString(), Duration.ofMinutes(10)).build());
            default ->
                TestTokens.sign(
                    TestTokens.LOCAL_SECRET,
                    TestTokens.accessClaims("user-1", Duration.ofMinutes(10)).build());
          };

      assertUnauthenticated(token);
    }

    @Test
    @DisplayName("토큰이 없으면 401 unauthenticated다")
    void rejectsMissingToken() {
      assertThat(mockMvc.get().uri("/test/me"))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }

    @Test
    @DisplayName("무효 토큰이 딸려 와도 인증 인자가 없는 경로는 막지 않는다")
    void invalidTokenDoesNotBlockOpenPath() {
      assertThat(mockMvc.get().uri("/test/open").header(HttpHeaders.AUTHORIZATION, "Bearer broken"))
          .hasStatusOk();
    }

    @Test
    @DisplayName("선택 인자는 토큰이 없으면 null(비회원)이다")
    void optionalArgumentIsNullWithoutToken() {
      assertThat(mockMvc.get().uri("/test/maybe")).hasStatusOk().bodyText().isEqualTo("guest");
    }

    @Test
    @DisplayName("선택 인자도 유효 토큰이면 사용자를 받는다")
    void optionalArgumentAcceptsToken() {
      assertThat(
              mockMvc
                  .get()
                  .uri("/test/maybe")
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(U1)))
          .hasStatusOk()
          .bodyText()
          .isEqualTo(U1.toString());
    }

    @Test
    @DisplayName("선택 인자라도 토큰이 왔는데 무효면 401 unauthenticated다")
    void optionalArgumentRejectsBrokenToken() {
      assertThat(
              mockMvc.get().uri("/test/maybe").header(HttpHeaders.AUTHORIZATION, "Bearer broken"))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }

    private void assertUnauthenticated(String token) {
      assertThat(mockMvc.get().uri("/test/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }
  }

  @Nested
  @DisplayName("CORS")
  class Cors {

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"GET", "POST", "PUT", "PATCH", "DELETE"})
    @DisplayName("운영 웹 오리진의 사전 요청은 허용하고 자격 증명 허용 헤더를 싣지 않는다")
    void allowsWebOrigin(String method) {
      assertThat(
              mockMvc
                  .options()
                  .uri("/test/me")
                  .header(HttpHeaders.ORIGIN, "https://yris.live")
                  .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method)
                  .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,traceparent"))
          .hasStatusOk()
          .headers()
          .hasValue(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://yris.live")
          .hasValue(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET,POST,PUT,PATCH,DELETE")
          .doesNotContainHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS);
    }

    @Test
    @DisplayName("방문자 번호·기록 거부 표시 헤더를 실은 사전 요청을 허용한다")
    void allowsUsageHeaders() {
      assertThat(
              mockMvc
                  .options()
                  .uri("/test/me")
                  .header(HttpHeaders.ORIGIN, "https://yris.live")
                  .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                  .header(
                      HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                      "authorization,x-yris-visitor-id,x-yris-no-track"))
          .hasStatusOk()
          .headers()
          .hasValue(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://yris.live")
          .hasValue(
              HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS,
              "authorization, x-yris-visitor-id, x-yris-no-track")
          .doesNotContainHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS);
    }

    @Test
    @DisplayName("다른 오리진의 사전 요청은 거부한다")
    void rejectsOtherOrigin() {
      assertThat(
              mockMvc
                  .options()
                  .uri("/test/me")
                  .header(HttpHeaders.ORIGIN, "https://evil.example")
                  .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
          .hasStatus(HttpStatus.FORBIDDEN)
          .headers()
          .doesNotContainHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }

    @Test
    @DisplayName("허용하지 않은 메서드(TRACE)의 사전 요청은 거부한다")
    void rejectsOtherMethod() {
      assertThat(
              mockMvc
                  .options()
                  .uri("/test/me")
                  .header(HttpHeaders.ORIGIN, "https://yris.live")
                  .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "TRACE"))
          .hasStatus(HttpStatus.FORBIDDEN);
    }
  }
}
