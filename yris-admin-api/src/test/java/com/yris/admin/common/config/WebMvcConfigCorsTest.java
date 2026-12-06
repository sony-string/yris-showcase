package com.yris.admin.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.auth.controller.external.AuthController;
import com.yris.admin.auth.service.AdminAuthService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 다른 오리진에서 온 요청이 실제로 통하는가.
 *
 * <p>프리플라이트는 경로가 아니라 요청의 성질이라 인증 화이트리스트로는 잡히지 않는다. 여기서 막히면 브라우저가 본 요청을 보내기 전에 끊겨 <strong>로그인 자체가
 * 불가</strong>해진다.
 */
@WebMvcTest(AuthController.class)
@Import(AdminSessionTestSupport.class)
class WebMvcConfigCorsTest {

  private static final String ALLOWED_ORIGIN = "http://localhost:5173";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private AdminAuthService adminAuthService;

  @Nested
  @DisplayName("허용 오리진")
  class AllowedOrigin {

    @Test
    @DisplayName("보호 경로의 프리플라이트가 401이 아니라 통과한다")
    void answersPreflightOnProtectedPath() {
      MvcTestResult result = preflight(ALLOWED_ORIGIN, HttpMethod.GET, "/auth/session");

      assertThat(result).hasStatusOk();
      // credentials 모드에서는 와일드카드가 아니라 요청 오리진 그대로를 돌려줘야 브라우저가 통과시킨다.
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
          .isEqualTo(ALLOWED_ORIGIN);
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS))
          .isEqualTo("true");
    }

    @Test
    @DisplayName("로그인 프리플라이트가 Content-Type 헤더를 허용한다 — JSON 전송의 전제다")
    void allowsContentTypeHeaderOnLogin() {
      MvcTestResult result =
          mvc.options()
              .uri("/auth/login")
              .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
              .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, HttpMethod.POST.name())
              .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, HttpHeaders.CONTENT_TYPE)
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS))
          .containsIgnoringCase(HttpHeaders.CONTENT_TYPE);
    }

    @Test
    @DisplayName("401 응답에도 CORS 헤더가 실린다 — 브라우저가 오류 본문을 읽어야 만료를 알 수 있다")
    void carriesCorsHeadersOnRejection() {
      MvcTestResult result =
          mvc.get().uri("/auth/session").header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN).exchange();

      assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
          .isEqualTo(ALLOWED_ORIGIN);
    }
  }

  @Nested
  @DisplayName("미허용 오리진")
  class DisallowedOrigin {

    @Test
    @DisplayName("프리플라이트를 거절하고 허용 헤더를 주지 않는다")
    void rejectsPreflight() {
      MvcTestResult result = preflight("https://evil.example", HttpMethod.POST, "/auth/login");

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
    }
  }

  /**
   * 작품 등록(FDH-135)이 설정 갱신·삭제를, 티어리스트 설정(FDH-398)이 작품 고치기(PATCH)를 더했다.
   *
   * <p>프리플라이트를 거치는 메서드라 목록에 없으면 <strong>브라우저가 본요청을 아예 보내지 않는다</strong> — 서버 쪽에는 아무 오류도 남지 않고 화면만
   * 조용히 실패한다. 그래서 서버 코드가 아니라 여기서 잡는다.
   */
  @Test
  @DisplayName("설정 갱신·삭제·작품 고치기가 쓰는 PUT·DELETE·PATCH 프리플라이트가 통과한다")
  void answersPreflightForWriteMethods() {
    assertThat(preflight(ALLOWED_ORIGIN, HttpMethod.PUT, "/v1/anime/1/registration")).hasStatusOk();
    assertThat(preflight(ALLOWED_ORIGIN, HttpMethod.DELETE, "/v1/anime/1")).hasStatusOk();
    assertThat(preflight(ALLOWED_ORIGIN, HttpMethod.PATCH, "/v1/tier-list/items/1")).hasStatusOk();
  }

  @Test
  @DisplayName("어느 스토리도 쓰지 않는 메서드는 프리플라이트에서 막힌다")
  void rejectsUnusedMethod() {
    MvcTestResult result = preflight(ALLOWED_ORIGIN, HttpMethod.TRACE, "/auth/session");

    assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
  }

  private MvcTestResult preflight(String origin, HttpMethod requestMethod, String uri) {
    return mvc.options()
        .uri(uri)
        .header(HttpHeaders.ORIGIN, origin)
        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, requestMethod.name())
        .exchange();
  }
}
