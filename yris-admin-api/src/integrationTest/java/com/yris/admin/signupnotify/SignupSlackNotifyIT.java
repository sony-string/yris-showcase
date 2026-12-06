package com.yris.admin.signupnotify;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 회원가입 Slack 알림 스위치 조회·변경(SPEC-FDH-300 §4 케이스 17·18). 표는 형제 core-api 마이그레이션이 만든 것이다.
 *
 * <p>어드민의 정리({@code DatabaseCleaner})가 core DB를 통째로 비워 마이그레이션이 심은 행도 사라진다 — 그래서 매 테스트 앞에서 같은 행(id
 * 1, 꺼짐)을 다시 심는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class SignupSlackNotifyIT {

  private static final String PATH = "/v1/core-settings/signup-slack-notify";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @BeforeEach
  void seedSwitchRow() {
    clearCore();
    JdbcClient.create(coreDataSource)
        .sql("INSERT INTO signup_slack_notify_config (id, enabled) VALUES (1, false)")
        .update();
  }

  @AfterEach
  void clear() {
    clearCore();
  }

  @Test
  @DisplayName(
      "케이스 17 — GET → PUT {\"enabled\":true} → GET이면 PUT 응답과 두 번째 GET이 true다, 끄면 다시 false다")
  void turnsOnAndOff() {
    assertEnabled(get(), false);

    assertEnabled(put("{\"enabled\": true}"), true);
    assertEnabled(get(), true);

    assertEnabled(put("{\"enabled\": false}"), false);
    assertEnabled(get(), false);
  }

  @Test
  @DisplayName("케이스 18 — PUT {}·\"yes\"·\"true\"는 400 invalid-request이고 값은 그대로다")
  void rejectsNonBooleanBodies() {
    for (String body : List.of("{}", "{\"enabled\": \"yes\"}", "{\"enabled\": \"true\"}")) {
      MvcTestResult result = put(body);

      assertThat(result)
          .as(body)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(result)
          .as(body)
          .bodyJson()
          .extractingPath("$.detail")
          .isEqualTo("enabled must be a boolean");
    }
    assertEnabled(get(), false);
  }

  private MvcTestResult get() {
    return mvc.get().uri(PATH).session(session()).exchange();
  }

  private MvcTestResult put(String body) {
    return mvc.put()
        .uri(PATH)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private void clearCore() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  private static void assertEnabled(MvcTestResult result, boolean enabled) {
    assertThat(result).hasStatusOk().bodyJson().extractingPath("$.enabled").isEqualTo(enabled);
  }
}
