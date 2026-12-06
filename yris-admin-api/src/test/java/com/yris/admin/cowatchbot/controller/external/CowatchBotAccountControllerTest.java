package com.yris.admin.cowatchbot.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.cowatchbot.service.CowatchBotAccountService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 봇 계정 엔드포인트의 HTTP 경계 — 서비스에 닿기 전에 Spring 이 끊는 요청(SPEC-FDH-336-admin-be §3.2 ·
 * SPEC-FDH-307-admin-be §3.1).
 */
@WebMvcTest(CowatchBotAccountController.class)
@Import(AdminSessionTestSupport.class)
class CowatchBotAccountControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private CowatchBotAccountService accountService;

  private MvcTestResult create(MediaType type, String body) {
    return mvc.post()
        .uri("/v1/cowatch-bot-accounts")
        .session(authenticatedSession(ACCOUNT_ID, Instant.parse("2026-10-24T00:00:00Z")))
        .contentType(type)
        .content(body)
        .exchange();
  }

  @Test
  @DisplayName(
      "케이스 7 — text/plain 은 415, {\"nickname\": 와 빈 본문은 400 · 셋 다 type invalid-request · 서비스 0회")
  void rejectsBeforeService() {
    assertThat(create(MediaType.TEXT_PLAIN, "{\"nickname\":\"진격봇\"}"))
        .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    for (String body : new String[] {"{\"nickname\":", ""}) {
      assertThat(create(MediaType.APPLICATION_JSON, body))
          .as("[%s]", body)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
    verifyNoInteractions(accountService);
  }
}
