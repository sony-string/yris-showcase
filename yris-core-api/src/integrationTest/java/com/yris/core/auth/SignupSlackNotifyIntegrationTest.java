package com.yris.core.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.yris.core.auth.service.SignupNotifier;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.SlackWebhookStub;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 회원가입 Slack 알림(SPEC-FDH-300) — 실제 가입 경로에서 웹훅 본문까지. 웹훅은 인증 테스트 바탕이 등록한 {@link SlackWebhookStub}이
 * 받는다.
 */
class SignupSlackNotifyIntegrationTest extends AuthIntegrationTestSupport {

  /** 보내지 않았음을 확인할 때 기다리는 시간 — 발송은 별도 스레드라 바로 오지 않는다. */
  private static final Duration QUIET = Duration.ofMillis(500);

  @Autowired private SignupNotifier signupNotifier;

  @BeforeEach
  void switchOn() {
    SlackWebhookStub.reset();
    jdbcTemplate.update("UPDATE signup_slack_notify_config SET enabled = true WHERE id = 1");
    // 같은 컨텍스트의 다른 인증 테스트가 가입하며 꺼진 스위치를 읽어 두었을 수 있다 — 1분을 기다리는 대신 다음 알림이 다시 읽게 한다.
    // 이 쓰기는 가입 요청이 실행기에 넣는 작업보다 앞서므로 발송 스레드에 보인다.
    ReflectionTestUtils.setField(signupNotifier, "switchReadAt", null);
  }

  @AfterEach
  void switchOff() {
    jdbcTemplate.update("UPDATE signup_slack_notify_config SET enabled = false WHERE id = 1");
  }

  @Test
  @DisplayName("켜 두면 가입마다 가입 사실 한 줄이 가고, 개인정보는 싣지 않는다")
  void notifiesOnSignup() {
    assertThat(signup(signupTicket(), "privacy-policy=1", "terms=1"))
        .hasStatus(HttpStatus.NO_CONTENT);

    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(
            () ->
                assertThat(SlackWebhookStub.received())
                    .containsExactly("{\"text\":\"🎉 새 회원가입\"}"));
  }

  @Test
  @DisplayName("만 14세 미만으로 거부된 가입은 알리지 않는다")
  void skipsRejectedSignup() throws InterruptedException {
    assertThat(
            signupWithProfile(
                signupTicket(), "{\"birthDate\":\"2020-01-01\"}", "privacy-policy=1", "terms=1"))
        .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

    Thread.sleep(QUIET.toMillis());
    assertThat(SlackWebhookStub.received()).isEmpty();
  }
}
