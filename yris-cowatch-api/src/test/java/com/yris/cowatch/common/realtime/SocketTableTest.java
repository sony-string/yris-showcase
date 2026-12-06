package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.websocket.CloseReason;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.SendHandler;
import jakarta.websocket.SendResult;
import jakarta.websocket.Session;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.util.unit.DataSize;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.standard.StandardWebSocketSession;

/** 소켓 표의 비동기 쓰기 실패 분류 — 송신 한도(쓰기 시간)를 넘긴 실패만 send-limit이고, 끊긴·닫힌 세션의 실패는 닫힘 코드대로 센다. */
class SocketTableTest {

  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final SocketTable sockets = new SocketTable(new RealtimeMetrics(meters), properties());
  private final Session container = mock(Session.class);
  private final RemoteEndpoint.Async remote = mock(RemoteEndpoint.Async.class);
  private final WebSocketHandler delegate = mock(WebSocketHandler.class);
  private final WebSocketHandler handler = sockets.decorate(delegate);
  private StandardWebSocketSession session;

  @BeforeEach
  void openSocket() throws Exception {
    when(container.getId()).thenReturn("s-1");
    when(container.isOpen()).thenReturn(true);
    when(container.getUserProperties()).thenReturn(new HashMap<>());
    when(container.getAsyncRemote()).thenReturn(remote);
    session = new StandardWebSocketSession(new HttpHeaders(), new HashMap<>(), null, null);
    session.initializeNativeSession(container);
    handler.afterConnectionEstablished(session);
  }

  /** 스프링이 쓰는 세션 — 소켓 표가 비동기 쓰기로 감싼 것. */
  private WebSocketSession springSide() throws Exception {
    ArgumentCaptor<WebSocketSession> captor = ArgumentCaptor.forClass(WebSocketSession.class);
    verify(delegate).afterConnectionEstablished(captor.capture());
    return captor.getValue();
  }

  /** 다음 비동기 쓰기가 그 자리에서 이 예외로 실패한다. */
  private void failWritesWith(Throwable failure) {
    doAnswer(
            invocation -> {
              ((SendHandler) invocation.getArgument(1))
                  .onResult(new SendResult(container, failure));
              return null;
            })
        .when(remote)
        .sendText(anyString(), any(SendHandler.class));
  }

  private int closedCode() throws Exception {
    ArgumentCaptor<CloseReason> reason = ArgumentCaptor.forClass(CloseReason.class);
    verify(container).close(reason.capture());
    return reason.getValue().getCloseCode().getCode();
  }

  private double closed(String reason) {
    Counter counter = meters.find("yris.realtime.closed").tag("reason", reason).counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  @DisplayName("끊긴 소켓의 쓰기 실패는 1011로 닫고 send-limit이 아닌 닫힘 코드(1006 → other)로 센다")
  void writeFailureIsNotSendLimit() throws Exception {
    failWritesWith(new IOException("Connection reset by peer"));

    springSide().sendMessage(new TextMessage("MESSAGE\n\n{}\0"));
    handler.afterConnectionClosed(session, new CloseStatus(1006));

    assertThat(closedCode()).isEqualTo(CloseStatus.SERVER_ERROR.getCode());
    assertThat(closed(SocketTable.SEND_LIMIT)).isZero();
    assertThat(closed("other")).isEqualTo(1);
  }

  @Test
  @DisplayName("컨테이너가 쓰기를 받지 않으면(닫힌 세션) 1011로 닫고 send-limit으로 세지 않는다")
  void refusedWriteIsNotSendLimit() throws Exception {
    doThrow(new IllegalStateException("The WebSocket session has been closed"))
        .when(remote)
        .sendText(anyString(), any(SendHandler.class));

    springSide().sendMessage(new TextMessage("MESSAGE\n\n{}\0"));
    handler.afterConnectionClosed(session, new CloseStatus(1006));

    assertThat(closedCode()).isEqualTo(CloseStatus.SERVER_ERROR.getCode());
    assertThat(closed(SocketTable.SEND_LIMIT)).isZero();
    assertThat(closed("other")).isEqualTo(1);
  }

  @Test
  @DisplayName("컨테이너 비동기 송신 제한을 넘긴 실패는 4500으로 닫고 send-limit으로 센다")
  void sendTimeoutIsSendLimit() throws Exception {
    failWritesWith(new IOException(new SocketTimeoutException("send timeout")));

    springSide().sendMessage(new TextMessage("MESSAGE\n\n{}\0"));
    handler.afterConnectionClosed(session, new CloseStatus(1006));

    assertThat(closedCode()).isEqualTo(CloseStatus.SESSION_NOT_RELIABLE.getCode());
    assertThat(closed(SocketTable.SEND_LIMIT)).isEqualTo(1);
    assertThat(closed("other")).isZero();
  }

  private static RealtimeProperties properties() {
    return new RealtimeProperties(
        List.of("*"),
        2000,
        150,
        16,
        8,
        Duration.ofSeconds(10),
        DataSize.ofKilobytes(256),
        Duration.ofSeconds(10),
        Duration.ofSeconds(1),
        10_000,
        5,
        0, // [비공개] 운영 값은 공개 저장소에서 제외
        new RealtimeProperties.Rate(30, 60, Duration.ZERO, 0), // [비공개] 운영 값은 공개 저장소에서 제외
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
}
