package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.event.ControlPublishException;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import tools.jackson.databind.json.JsonMapper;

/** 제어 발행이 브로커를 건드리기 전에 끝나는 경우와 확인을 못 받은 경우 — 브로커 연결은 가짜다. */
class RabbitControlPublisherTest {

  private static final String R1 = "r_00000000000070008000000000000101";
  private static final UUID U3 = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final Instant NOW = Instant.parse("2026-09-19T12:00:03.120Z");

  private final MeterRegistry meters = new SimpleMeterRegistry();
  private final BridgeMetrics metrics = new BridgeMetrics(meters);
  private final BridgeConnectionState state = new BridgeConnectionState(metrics);
  private final ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
  private final Object connection = new Object();
  private final RabbitControlPublisher publisher =
      new RabbitControlPublisher(
          connectionFactory,
          state,
          metrics,
          new BridgeTopology("cw-selfselfself"),
          new BridgeProperties(
              new BridgeProperties.Publish(10, Duration.ofSeconds(5)),
              new BridgeProperties.Control(Duration.ofMillis(150)),
              new BridgeProperties.Rebind(Duration.ofSeconds(1)),
              Duration.ofSeconds(5),
              new BridgeProperties.Shutdown(Duration.ofSeconds(1)),
              Duration.ofSeconds(3)),
          JsonMapper.builder().build(),
          Clock.fixed(NOW, ZoneOffset.UTC));

  @AfterEach
  void close() {
    publisher.destroy();
  }

  private long confirms(String kind, String result) {
    var timer =
        meters.find("yris.bridge.control.confirm").tags("kind", kind, "result", result).timer();
    return timer == null ? 0 : timer.count();
  }

  @Test
  @DisplayName("발행 연결이 끊긴 상태의 회수 발행은 브로커를 건드리지 않고 10ms 안에 예외다 — result=disconnected")
  void failsFastWhenDisconnected() {
    // 첫 호출은 JSON 직렬화기를 처음 만드는 시간이 섞인다 — 재는 것은 그 뒤 호출이다.
    catchThrowableOfType(ControlPublishException.class, () -> publisher.publishRevoke(R1, U3));

    long started = System.nanoTime();
    ControlPublishException failure =
        catchThrowableOfType(ControlPublishException.class, () -> publisher.publishRevoke(R1, U3));
    long took = (System.nanoTime() - started) / 1_000_000;

    assertThat(failure).isNotNull();
    assertThat(failure.kind()).isEqualTo("revoke");
    assertThat(failure.result()).isEqualTo("disconnected");
    assertThat(took).isLessThanOrEqualTo(10);
    assertThat(confirms("revoke", "disconnected")).isEqualTo(2);
    verify(connectionFactory, never()).createConnection();
  }

  @Test
  @DisplayName("브로커가 발행을 막은 상태의 발행은 브로커를 건드리지 않고 10ms 안에 예외다 — result=blocked")
  void failsFastWhenBlocked() {
    state.publishOpened(connection);
    state.blocked(connection);
    RoomEndedEnvelope ended = new RoomEndedEnvelope("e_X", R1, NOW, "EMPTY_TIMEOUT");
    // 첫 호출은 JSON 직렬화기를 처음 만드는 시간이 섞인다 — 재는 것은 그 뒤 호출이다.
    catchThrowableOfType(ControlPublishException.class, () -> publisher.publishEnd(R1, ended));

    long started = System.nanoTime();
    ControlPublishException failure =
        catchThrowableOfType(ControlPublishException.class, () -> publisher.publishEnd(R1, ended));
    long took = (System.nanoTime() - started) / 1_000_000;

    assertThat(failure.kind()).isEqualTo("end");
    assertThat(failure.result()).isEqualTo("blocked");
    assertThat(took).isLessThanOrEqualTo(10);
    assertThat(confirms("end", "blocked")).isEqualTo(2);
    verify(connectionFactory, never()).createConnection();
  }

  @Test
  @DisplayName("발행 실패는 방·종류·결과를 ERROR bridge.control.publish-failed로 남긴다")
  void logsFailure() {
    try (CapturedLogs logs = CapturedLogs.of(RabbitControlPublisher.class)) {
      catchThrowableOfType(ControlPublishException.class, () -> publisher.publishRevoke(R1, U3));

      assertThat(logs.events())
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.level()).isEqualTo("ERROR");
                assertThat(event.message()).isEqualTo("bridge.control.publish-failed");
                assertThat(event.keyValues())
                    .containsEntry("roomId", R1)
                    .containsEntry("kind", "revoke")
                    .containsEntry("result", "disconnected");
              });
    }
  }

  @Test
  @DisplayName("채널을 얻지 못하는 등 보내다 예외가 나면 result=error로 예외다")
  void reportsSendFailureAsError() {
    state.publishOpened(connection);
    when(connectionFactory.getPublisherConnectionFactory()).thenReturn(null);
    when(connectionFactory.createConnection())
        .thenThrow(new AmqpConnectException(new java.net.ConnectException("refused")));

    ControlPublishException failure =
        catchThrowableOfType(ControlPublishException.class, () -> publisher.publishRevoke(R1, U3));

    assertThat(failure.result()).isEqualTo("error");
    assertThat(confirms("revoke", "error")).isEqualTo(1);
  }

  @Test
  @DisplayName("브로커가 확인 시간(150ms) 안에 답하지 않으면 부른 스레드는 200ms 안에 result=timeout 예외로 돌아온다")
  void timesOutWithinBudget() {
    state.publishOpened(connection);
    when(connectionFactory.getPublisherConnectionFactory()).thenReturn(null);
    when(connectionFactory.createConnection())
        .thenAnswer(
            invocation -> {
              Thread.sleep(600);
              throw new AmqpConnectException(new java.net.ConnectException("slow"));
            });

    long started = System.nanoTime();
    ControlPublishException failure =
        catchThrowableOfType(ControlPublishException.class, () -> publisher.publishRevoke(R1, U3));
    long took = (System.nanoTime() - started) / 1_000_000;

    assertThat(failure.result()).isEqualTo("timeout");
    assertThat(confirms("revoke", "timeout")).isEqualTo(1);
    // 예산은 부른 스레드가 확인을 기다린 시간이다 — 발행기가 잰 값(실패 로그를 쓰기 전)으로 본다. 벽시계는 로그 출력이 부하에 따라 늘어난다.
    Timer confirm =
        meters
            .find("yris.bridge.control.confirm")
            .tags("kind", "revoke", "result", "timeout")
            .timer();
    assertThat(confirm.max(TimeUnit.MILLISECONDS)).isBetween(150.0, 200.0);
    // 부른 스레드는 느린 발행(600ms)이 끝나기를 기다리지 않았다.
    assertThat(took).isGreaterThanOrEqualTo(150L).isLessThan(600L);
  }
}
