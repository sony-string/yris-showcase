package com.yris.core.common.config;

import static com.yris.core.policy.PolicyFixtures.PRIVACY_POLICY;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.policy.controller.external.PolicyController;
import com.yris.core.policy.service.PolicyService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 전역 CORS 계약({@link WebMvcConfig#addCorsMappings}) — 배포 FE(yris.live)가 api 서브도메인을 교차 출처로 부르는 전제의 웹
 * 경계다.
 *
 * <p>호스트 컨트롤러로 정책 조회(비인증 공개 경로)를 쓴다 — 프리플라이트는 핸들러에 도달하지 않아 서비스 스텁이 필요 없고, CORS 처리만 남는다. 허용 오리진은
 * application.yaml 기본값(http://localhost:5173)이다.
 */
@WebMvcTest(PolicyController.class)
class WebMvcConfigCorsTest {

  private static final String ALLOWED_ORIGIN = "http://localhost:5173";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private PolicyService policyService;

  @Nested
  @DisplayName("허용 오리진")
  class AllowedOrigin {

    @Test
    @DisplayName("프리플라이트에 오리진 정확 일치·credentials 허용·요청 메서드를 돌려준다")
    void answersPreflightWithAllowHeaders() {
      MvcTestResult result =
          mvc.options()
              .uri("/v1/policies/{slug}", PRIVACY_POLICY)
              .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
              .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
              .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization")
              .exchange();

      assertThat(result).hasStatusOk();
      // credentials 모드에서는 와일드카드가 아니라 요청 오리진 그대로를 돌려줘야 브라우저가 통과시킨다.
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
          .isEqualTo(ALLOWED_ORIGIN);
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS))
          .isEqualTo("true");
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS))
          .contains("GET");
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS))
          .containsIgnoringCase("authorization");
    }

    @Test
    @DisplayName("케이스 46 — 진입 경로·모달을 연 곳·기록 거부 헤더를 사전 요청에서 허용한다")
    void allowsUsageEventHeaders() {
      MvcTestResult result =
          mvc.options()
              .uri("/v1/policies/{slug}", PRIVACY_POLICY)
              .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
              .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
              .header(
                  HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                  "x-yris-entry, x-yris-open-from, x-yris-no-track")
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS))
          .containsIgnoringCase("x-yris-entry")
          .containsIgnoringCase("x-yris-open-from")
          .containsIgnoringCase("x-yris-no-track");
    }

    @Test
    @DisplayName("SPEC-FDH-392-nickname-api 케이스 8 — 화면 표시 언어 헤더를 사전 요청에서 허용한다")
    void allowsDisplayLanguageHeader() {
      MvcTestResult result =
          mvc.options()
              .uri("/v1/policies/{slug}", PRIVACY_POLICY)
              .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
              .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
              .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "x-yris-display-language")
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS))
          .containsIgnoringCase("x-yris-display-language");
    }

    @Test
    @DisplayName("오류 응답에도 CORS 헤더가 실린다 — 브라우저가 ProblemDetail을 읽을 수 있어야 한다")
    void carriesCorsHeadersOnErrorResponses() {
      // lang 누락 → 400 invalid-request. 이 응답에 ACAO가 없으면 FE는 오류 바디를 읽지 못한다.
      MvcTestResult result =
          mvc.get()
              .uri("/v1/policies/{slug}", PRIVACY_POLICY)
              .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
              .exchange();

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
          .isEqualTo(ALLOWED_ORIGIN);
    }
  }

  @Nested
  @DisplayName("미허용 오리진")
  class DisallowedOrigin {

    @Test
    @DisplayName("프리플라이트를 403으로 거부하고 허용 헤더를 주지 않는다")
    void rejectsPreflightWithoutAllowHeaders() {
      MvcTestResult result =
          mvc.options()
              .uri("/v1/policies/{slug}", PRIVACY_POLICY)
              .header(HttpHeaders.ORIGIN, "https://evil.example")
              .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
              .exchange();

      assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
      assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
    }
  }
}
