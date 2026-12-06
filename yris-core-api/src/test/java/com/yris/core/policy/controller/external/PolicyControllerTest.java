package com.yris.core.policy.controller.external;

import static com.yris.core.policy.PolicyFixtures.PRIVACY_POLICY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;

import com.yris.core.common.Language;
import com.yris.core.policy.dto.interdomain.result.PolicyDocumentResult;
import com.yris.core.policy.exception.PolicyNotFoundException;
import com.yris.core.policy.service.PolicyService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 정책 문서 조회의 웹 경계 — 오류 카탈로그 슬러그가 실제로 실리는지가 요점이다(케이스 31·32). */
@WebMvcTest(PolicyController.class)
class PolicyControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private PolicyService policyService;

  @Nested
  @DisplayName("정상 조회")
  class Success {

    @Test
    @DisplayName("최신 버전의 본문·버전·발행일을 소문자 언어 코드와 함께 준다")
    void returnsLatestDocument() {
      given(policyService.findLatestDocument(any()))
          .willReturn(
              new PolicyDocumentResult(
                  PRIVACY_POLICY,
                  2,
                  Instant.parse("2026-07-01T00:00:00Z"),
                  Language.EN,
                  "Privacy Policy"));

      MvcTestResult result =
          mvc.get().uri("/v1/policies/{slug}", PRIVACY_POLICY).param("lang", "en").exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.slug").isEqualTo(PRIVACY_POLICY);
      assertThat(result).bodyJson().extractingPath("$.version").isEqualTo(2);
      assertThat(result).bodyJson().extractingPath("$.body").isEqualTo("Privacy Policy");
      // 언어는 소문자 문자열, 시각은 ISO-8601 UTC (backend/api.md · conventions.md enum 표현)
      assertThat(result).bodyJson().extractingPath("$.lang").isEqualTo("en");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.publishedAt")
          .isEqualTo("2026-07-01T00:00:00Z");
    }
  }

  @Nested
  @DisplayName("미존재 슬러그")
  class UnknownSlug {

    @Test
    @DisplayName("404 policy-not-found로 거부한다")
    void rejectsWithPolicyNotFound() {
      willThrow(new PolicyNotFoundException("없는 정책입니다"))
          .given(policyService)
          .findLatestDocument(any());

      assertThat(mvc.get().uri("/v1/policies/{slug}", "unknown").param("lang", "ko"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("policy-not-found");
    }
  }

  @Nested
  @DisplayName("lang 위반")
  class InvalidLanguage {

    @Test
    @DisplayName("대상 밖 언어면 400 invalid-request로 거부한다")
    void rejectsUnsupportedLanguage() {
      assertThat(mvc.get().uri("/v1/policies/{slug}", PRIVACY_POLICY).param("lang", "jp"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    @Test
    @DisplayName("lang이 없으면 400 invalid-request로 거부한다")
    void rejectsMissingLanguage() {
      assertThat(mvc.get().uri("/v1/policies/{slug}", PRIVACY_POLICY))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
  }
}
