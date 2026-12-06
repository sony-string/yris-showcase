package com.yris.admin.cowatchbot.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.cowatchbot.service.CowatchBotService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 봇 관리 엔드포인트의 HTTP 경계 — 서비스에 닿기 전에 Spring 이 끊는 요청(SPEC-FDH-307-admin-be §3.1). */
@WebMvcTest(CowatchBotController.class)
@Import(AdminSessionTestSupport.class)
class CowatchBotControllerTest {

  private static final String BOT = "5f0c2b1e-0000-7000-8000-00000000000f";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private CowatchBotService cowatchBotService;

  private MvcTestResult send(HttpMethod method, String uri, MediaType type, String body) {
    return mvc.method(method)
        .uri(uri)
        .session(authenticatedSession(ACCOUNT_ID, Instant.parse("2026-08-16T00:00:00Z")))
        .contentType(type)
        .content(body)
        .exchange();
  }

  @Test
  @DisplayName("케이스 123 — JSON 이 아닌 본문은 네 경로 모두 415 invalid-request · 서비스 0회")
  void rejectsNonJson() {
    Object[][] routes = {
      {HttpMethod.POST, "/v1/cowatch-bots"},
      {HttpMethod.POST, "/v1/cowatch-bots/" + BOT + "/run"},
      {HttpMethod.POST, "/v1/cowatch-bots/" + BOT + "/stop"},
      {HttpMethod.PUT, "/v1/cowatch-bots/" + BOT + "/settings"}
    };
    for (Object[] route : routes) {
      assertThat(send((HttpMethod) route[0], (String) route[1], MediaType.TEXT_PLAIN, "{}"))
          .as("%s %s", route[0], route[1])
          .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
    verifyNoInteractions(cowatchBotService);
  }

  @Test
  @DisplayName("케이스 124 — 깨진 JSON·빈 본문은 400 invalid-request · 서비스 0회")
  void rejectsBrokenJson() {
    Object[][] routes = {
      {HttpMethod.POST, "/v1/cowatch-bots"},
      {HttpMethod.POST, "/v1/cowatch-bots/" + BOT + "/run"},
      {HttpMethod.PUT, "/v1/cowatch-bots/" + BOT + "/settings"}
    };
    for (Object[] route : routes) {
      for (String body : new String[] {"{\"settings\":", ""}) {
        assertThat(send((HttpMethod) route[0], (String) route[1], MediaType.APPLICATION_JSON, body))
            .as("%s %s [%s]", route[0], route[1], body)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
    }
    verifyNoInteractions(cowatchBotService);
  }
}
