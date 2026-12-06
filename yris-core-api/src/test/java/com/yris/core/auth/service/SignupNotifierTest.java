package com.yris.core.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import com.yris.core.auth.entity.SignupSlackNotifyConfig;
import com.yris.core.auth.repository.SignupSlackNotifyConfigRepository;
import com.yris.core.testsupport.CapturedLogs;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 회원가입 Slack 알림 — 본문 한 줄, 스위치, URL이 비면 건너뜀, 실패는 다시 보내지 않고 WARN. 웹훅은 로컬 HTTP 서버가 받고 RDS는 흉내 내며 실행기는
 * 호출 스레드에서 바로 돈다.
 */
class SignupNotifierTest {

  private static final String BODY = "{\"text\":\"🎉 새 회원가입\"}";

  private final SignupSlackNotifyConfigRepository repository =
      mock(SignupSlackNotifyConfigRepository.class);
  private final DataSource dataSource = mock(DataSource.class);
  private final MutableClock clock = new MutableClock(Instant.parse("2026-10-16T00:00:00Z"));

  private final List<String> received = new CopyOnWriteArrayList<>();
  private final AtomicInteger status = new AtomicInteger(200);
  private HttpServer server;
  private String webhook;

  @BeforeEach
  void setUp() throws Exception {
    when(dataSource.getConnection()).thenReturn(mock(Connection.class));
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/hook",
        exchange -> {
          received.add(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          exchange.sendResponseHeaders(status.get(), -1);
          exchange.close();
        });
    server.start();
    webhook = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
  }

  @AfterEach
  void tearDown() {
    server.stop(0);
  }

  @Test
  @DisplayName("켜져 있으면 가입 사실만 한 줄로 한 번 보낸다")
  void sendsSignupLine() {
    givenSwitch(true);

    notifier(webhook).signedUp();

    assertThat(received).containsExactly(BODY);
  }

  @Test
  @DisplayName("꺼져 있으면 보내지 않는다")
  void skipsWhenOff() {
    givenSwitch(false);

    notifier(webhook).signedUp();

    assertThat(received).isEmpty();
  }

  @Test
  @DisplayName("웹훅 URL이 비면 스위치도 읽지 않고 보내지 않는다")
  void skipsWithoutWebhook() {
    notifier(" ").signedUp();

    verify(repository, never()).findById(any());
    assertThat(received).isEmpty();
  }

  @Test
  @DisplayName("웹훅이 2xx가 아니면 다시 보내지 않고 WARN 한 줄을 남긴다 — URL은 남기지 않고 예외도 밖으로 내지 않는다")
  void logsFailureWithoutRetry() {
    givenSwitch(true);
    status.set(500);

    try (CapturedLogs logs = CapturedLogs.of(SignupNotifier.class)) {
      assertThatCode(() -> notifier(webhook).signedUp()).doesNotThrowAnyException();

      assertThat(logs.warnings())
          .singleElement()
          .asString()
          .contains("signup.slack.notify.failed")
          .doesNotContain(webhook);
    }
    assertThat(received).hasSize(1);
  }

  @Nested
  @DisplayName("스위치")
  class Switch {

    @Test
    @DisplayName("마지막으로 읽은 지 1분이 지나야 다시 읽는다 — 켠 값은 그 뒤 알림부터 따른다")
    void rereadsAfterTtl() {
      SignupNotifier notifier = notifier(webhook);
      givenSwitch(false);
      notifier.signedUp();

      givenSwitch(true);
      clock.advance(SignupNotifier.SWITCH_TTL.minusSeconds(1));
      notifier.signedUp();
      assertThat(received).isEmpty();

      clock.advance(Duration.ofSeconds(1));
      notifier.signedUp();
      assertThat(received).hasSize(1);
    }

    @Test
    @DisplayName("다시 읽기가 실패하면 직전 값을 쓰고 WARN을 남긴다")
    void keepsLastValueWhenReadFails() {
      SignupNotifier notifier = notifier(webhook);
      givenSwitch(true);
      notifier.signedUp();

      when(repository.findById(SignupSlackNotifyConfig.ID))
          .thenThrow(new DataAccessResourceFailureException("rds down"));
      clock.advance(SignupNotifier.SWITCH_TTL);
      try (CapturedLogs logs = CapturedLogs.of(SignupNotifier.class)) {
        notifier.signedUp();

        assertThat(logs.warnings())
            .singleElement()
            .asString()
            .contains("signup slack notify switch read failed");
      }
      assertThat(received).hasSize(2);
    }

    @Test
    @DisplayName("한 번도 읽지 못했으면 꺼진 것으로 본다")
    void offUntilFirstRead() {
      when(repository.findById(SignupSlackNotifyConfig.ID)).thenReturn(Optional.empty());

      notifier(webhook).signedUp();

      assertThat(received).isEmpty();
    }
  }

  private SignupNotifier notifier(String webhookUrl) {
    return new SignupNotifier(
        WebClient.create(),
        webhookUrl,
        Runnable::run,
        repository,
        mock(PlatformTransactionManager.class),
        dataSource,
        clock);
  }

  private void givenSwitch(boolean enabled) {
    SignupSlackNotifyConfig config = mock(SignupSlackNotifyConfig.class);
    when(config.isEnabled()).thenReturn(enabled);
    when(repository.findById(SignupSlackNotifyConfig.ID)).thenReturn(Optional.of(config));
  }

  private static final class MutableClock extends Clock {

    private Instant now;

    MutableClock(Instant now) {
      this.now = now;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
