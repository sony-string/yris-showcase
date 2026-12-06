package com.yris.cowatch.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.CapturedLogs;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

/** 요청 파라미터 해석 실패 — 400으로 답하고, 예외 메시지에 든 파라미터 이름·값을 응답과 로그에 싣지 않는다. */
class GlobalExceptionHandlerUnparsableParametersTest {

  private static final String MESSAGE =
      "Character decoding failed. Parameter [secretName] with value [secretValue%zz] has been"
          + " ignored.";

  private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

  @Test
  @DisplayName("400 invalid-request이고 detail은 고정 문구다")
  void answersInvalidRequestWithFixedDetail() {
    ResponseEntity<Object> response =
        handler.handleUnparsableParameters(
            new InvalidParameterException(MESSAGE),
            new ServletWebRequest(new MockHttpServletRequest("GET", "/v1/anything")));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(response.getBody()).isInstanceOf(ProblemDetail.class);
    ProblemDetail body = (ProblemDetail) response.getBody();
    assertThat(body.getType()).hasToString("invalid-request");
    assertThat(body.getDetail()).isEqualTo(GlobalExceptionHandler.UNPARSABLE_PARAMETERS_DETAIL);
    assertThat(body.toString()).doesNotContain("secretName").doesNotContain("secretValue");
  }

  @Test
  @DisplayName("로그에는 예외 종류만 남기고 메시지를 싣지 않는다")
  void logsExceptionTypeOnly() {
    try (CapturedLogs logs = CapturedLogs.of(GlobalExceptionHandler.class)) {
      handler.handleUnparsableParameters(
          new InvalidParameterException(MESSAGE),
          new ServletWebRequest(new MockHttpServletRequest("GET", "/v1/anything")));

      assertThat(logs.errors()).isEmpty();
      assertThat(logs.warnings())
          .singleElement()
          .satisfies(
              warning ->
                  assertThat(warning)
                      .contains(InvalidParameterException.class.getName())
                      .doesNotContain("secretName")
                      .doesNotContain("secretValue"));
    }
  }
}
