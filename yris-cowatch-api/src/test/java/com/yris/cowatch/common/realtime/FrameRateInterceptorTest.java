package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.web.StompErrors;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.util.unit.DataSize;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

/** 수신 속도 인터셉터가 세지 않는 프레임 — 버킷 용량을 1로 줄여 한 프레임으로 비운 뒤 본다. */
class FrameRateInterceptorTest {

  private static final String SESSION = "s-1";

  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final AtomicLong now = new AtomicLong();
  private final SocketTable sockets = new SocketTable(new RealtimeMetrics(meters), properties());
  private final SessionCloser closer = mock(SessionCloser.class);
  private final StompErrors errors = mock(StompErrors.class);
  private final FrameRateInterceptor interceptor =
      new FrameRateInterceptor(
          sockets, closer, errors, new RealtimeMetrics(meters), properties(), now::get);

  /** 수신 속도 상태는 소켓 표의 소켓에 붙는다 — 소켓을 먼저 연다. */
  @BeforeEach
  void openSocket() throws Exception {
    WebSocketSession session = mock(WebSocketSession.class);
    when(session.getId()).thenReturn(SESSION);
    sockets.decorate(mock(WebSocketHandler.class)).afterConnectionEstablished(session);
  }

  private static RealtimeProperties properties() {
    return new RealtimeProperties(
        List.of("*"),
        2000,
        150,
        16,
        8,
        Duration.ofSeconds(10),
        DataSize.ofKilobytes(512),
        Duration.ofSeconds(10),
        Duration.ofSeconds(1),
        10_000,
        5,
        0, // [비공개] 운영 값은 공개 저장소에서 제외
        new RealtimeProperties.Rate(1, 1, Duration.ZERO, 0), // [비공개] 운영 값은 공개 저장소에서 제외
        new RealtimeProperties.SubscribeRetry(
            List.of(Duration.ofMillis(500)),
            Duration.ofSeconds(10),
            0.2,
            15,
            1000,
            2,
            100,
            Duration.ofSeconds(1)),
        new RealtimeProperties.Audit(Duration.ofSeconds(10)),
        new RealtimeProperties.Drain(Duration.ofSeconds(10), Duration.ofMillis(100)),
        new RealtimeProperties.Metrics(new RealtimeProperties.CloudWatch(false, null)));
  }

  private static Message<byte[]> frame(SimpMessageType type) {
    SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(type);
    headers.setSessionId(SESSION);
    headers.setDestination("/app/rooms/r_00000000000070008000000000000101/sync");
    return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
  }

  private void emptyBucket() {
    assertThat(interceptor.preSend(frame(SimpMessageType.MESSAGE), null)).isNotNull();
    assertThat(interceptor.preSend(frame(SimpMessageType.MESSAGE), null)).isNull();
  }

  @Test
  @DisplayName("재투입 표시가 붙은 프레임은 버킷을 쓰지 않아 빈 버킷에서도 통과한다")
  void passesRetriedFrames() {
    emptyBucket();
    Message<byte[]> retry =
        MessageBuilder.fromMessage(frame(SimpMessageType.SUBSCRIBE))
            .setHeader(SubscribeRetries.TOKEN, "t-1")
            .build();

    assertThat(interceptor.preSend(retry, null)).isSameAs(retry);
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(
      value = SimpMessageType.class,
      names = {"CONNECT", "DISCONNECT"})
  @DisplayName("CONNECT·DISCONNECT는 빈 버킷에서도 세지도 버리지도 않는다")
  void passesControlFrames(SimpMessageType type) {
    emptyBucket();
    Message<byte[]> control = frame(type);

    assertThat(interceptor.preSend(control, null)).isSameAs(control);
  }

  @Test
  @DisplayName("하트비트도 버킷을 쓰고, 빈 버킷이면 통지 없이 rate로 버린다")
  void countsHeartbeatsAndDropsSilently() {
    Message<byte[]> first = frame(SimpMessageType.HEARTBEAT);

    assertThat(interceptor.preSend(first, null)).isSameAs(first);
    assertThat(interceptor.preSend(frame(SimpMessageType.HEARTBEAT), null)).isNull();
    assertThat(interceptor.preSend(frame(SimpMessageType.MESSAGE), null)).isNull();

    assertThat(meters.counter("yris.realtime.frames.dropped", "reason", "rate").count())
        .isEqualTo(2);
    verify(errors, times(1)).sendToSession(anyString(), any(), anyString(), any());
  }

  @Test
  @DisplayName("정상 간격(10초) 하트비트는 5분 동안 버림 없이 모두 통과한다")
  void passesHeartbeatsAtNegotiatedInterval() {
    for (int i = 0; i <= 30; i++) {
      now.set(TimeUnit.SECONDS.toNanos(10L * i));
      Message<byte[]> heartbeat = frame(SimpMessageType.HEARTBEAT);
      assertThat(interceptor.preSend(heartbeat, null)).isSameAs(heartbeat);
    }

    assertThat(meters.counter("yris.realtime.frames.dropped", "reason", "rate").count()).isZero();
    verify(closer, never()).close(anyString(), any(), anyString());
  }

  @Test
  @DisplayName("소켓 표에 없는 세션의 프레임은 수신 속도 상태를 새로 만들지 않고 버린다")
  void dropsFramesOfUnknownSockets() {
    SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
    headers.setSessionId("gone");
    headers.setDestination("/app/rooms/r_00000000000070008000000000000101/sync");

    Message<?> result =
        interceptor.preSend(
            MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders()), null);

    assertThat(result).isNull();
    assertThat(sockets.frameRateCount()).isZero();
    assertThat(meters.counter("yris.realtime.frames.dropped", "reason", "closing").count())
        .isEqualTo(1);
  }
}
