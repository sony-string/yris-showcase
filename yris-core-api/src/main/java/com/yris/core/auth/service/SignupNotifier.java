package com.yris.core.auth.service;

import com.yris.core.auth.entity.SignupSlackNotifyConfig;
import com.yris.core.auth.repository.SignupSlackNotifyConfigRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 회원가입 Slack 알림(SPEC-FDH-300) — 가입이 끝날 때마다 그 사실만 보낸다. 제품 초기 사용 현황을 보는 임시 모니터링 도구다.
 *
 * <p>개인정보는 싣지 않는다 — 이메일·이름·uid는 물론 국가·생년월일도 없다. 가입 시각은 Slack 메시지 시각으로 본다.
 *
 * <p>가입 경로는 실행기에 넣기만 하고 돌아간다. 스위치 읽기와 발송은 전용 실행기({@code signupNotificationExecutor}, 스레드 하나)가 하고, 그
 * 결과는 가입 응답에 영향을 주지 않는다. 실패는 다시 보내지 않는다 — 놓친 알림의 대안은 가입 수 집계다.
 *
 * <p>스위치는 RDS {@code signup_slack_notify_config} 한 행이고 어드민이 바꾼다. 발송 스레드가 알림을 꺼낼 때 마지막으로 읽은 지 1분이
 * 지났으면 다시 읽는다 — 끈 뒤에도 최대 1분 동안은 더 나간다. 첫 읽기 전과 읽기가 실패하는 동안은 직전 값(처음엔 꺼짐)을 쓴다.
 */
@Slf4j
@Component
public class SignupNotifier {

  /** 실패 로그의 이름 — 관측 도구가 이 문자열로 찾는다. */
  private static final String FAILURE_EVENT = "signup.slack.notify.failed";

  static final String TEXT = "🎉 새 회원가입";
  static final Duration SWITCH_TTL = Duration.ofMinutes(1);

  /** 스위치 행 읽기의 소켓 제한 시간 — 읽기가 멈추면 발송 스레드가 통째로 멈춘다. */
  static final Duration RDS_READ_TIMEOUT = Duration.ofSeconds(5);

  private final WebClient webClient;
  private final String webhookUrl;
  private final Executor executor;
  private final SignupSlackNotifyConfigRepository repository;
  private final TransactionTemplate readOnly;
  private final DataSource dataSource;
  private final Clock clock;

  // 발송 스레드만 읽고 쓴다(실행기 스레드가 하나다).
  private boolean enabled;
  private Instant switchReadAt;

  public SignupNotifier(
      WebClient webClient,
      @Value("${yris.signup.slack-webhook-url:}") String webhookUrl,
      @Qualifier("signupNotificationExecutor") Executor executor,
      SignupSlackNotifyConfigRepository repository,
      PlatformTransactionManager transactionManager,
      DataSource dataSource,
      Clock clock) {
    this.webClient = webClient;
    this.webhookUrl = webhookUrl.strip();
    this.executor = executor;
    this.repository = repository;
    this.readOnly = new TransactionTemplate(transactionManager);
    this.readOnly.setReadOnly(true);
    this.dataSource = dataSource;
    this.clock = clock;
  }

  /** 가입 하나를 알린다. 기다리지 않고 돌아가며 예외를 내지 않는다. 웹훅 URL이 비면(로컬·테스트) 대기열에 넣지도 않는다. */
  public void signedUp() {
    if (!StringUtils.hasText(webhookUrl)) {
      return;
    }
    executor.execute(this::process);
  }

  /** 발송 스레드에서 알림 하나를 처리한다. */
  void process() {
    if (switchOn()) {
      send();
    }
  }

  private boolean switchOn() {
    Instant now = clock.instant();
    if (switchReadAt == null || !now.isBefore(switchReadAt.plus(SWITCH_TTL))) {
      switchReadAt = now;
      try {
        Optional<SignupSlackNotifyConfig> row = readRow();
        if (row.isPresent()) {
          enabled = row.get().isEnabled();
        } else {
          log.warn("signup slack notify switch row missing — keeping enabled={}", enabled);
        }
      } catch (RuntimeException e) {
        log.warn(
            "signup slack notify switch read failed — keeping enabled={} cause={}",
            enabled,
            e.toString());
      }
    }
    return enabled;
  }

  /** 트랜잭션이 잡은 커넥션에 소켓 제한 시간을 건 뒤 같은 트랜잭션에서 행을 읽는다. 커넥션 풀이 반납 때 원래 값으로 되돌린다. */
  private Optional<SignupSlackNotifyConfig> readRow() {
    return readOnly.execute(
        status -> {
          Connection connection = DataSourceUtils.getConnection(dataSource);
          try {
            connection.setNetworkTimeout(Runnable::run, (int) RDS_READ_TIMEOUT.toMillis());
            return repository.findById(SignupSlackNotifyConfig.ID);
          } catch (SQLException e) {
            throw new IllegalStateException("cannot set network timeout", e);
          } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
          }
        });
  }

  private void send() {
    try {
      webClient
          .post()
          .uri(webhookUrl)
          .bodyValue(Map.of("text", TEXT))
          .retrieve()
          .toBodilessEntity()
          .block();
    } catch (RuntimeException e) {
      // URL은 발송 권한이라 남기지 않는다.
      log.warn("{} — error={}", FAILURE_EVENT, e.getClass().getSimpleName());
    }
  }
}
