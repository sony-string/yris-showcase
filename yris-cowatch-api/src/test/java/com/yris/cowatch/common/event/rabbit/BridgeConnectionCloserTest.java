package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

/** 종료 때 끊기 — 소비 연결은 수명 정지에서, 발행 연결은 빈 소멸에서 닫기 한도로 끊는다. */
class BridgeConnectionCloserTest {

  private final BridgeConnectionState state =
      new BridgeConnectionState(new BridgeMetrics(new SimpleMeterRegistry()));
  private final RoomBindingChannel bindings = mock(RoomBindingChannel.class);
  private final BridgeConnectionCloser closer =
      new BridgeConnectionCloser(mock(ConnectionFactory.class), state, bindings);

  private static com.rabbitmq.client.Connection open() {
    com.rabbitmq.client.Connection connection = mock(com.rabbitmq.client.Connection.class);
    when(connection.isOpen()).thenReturn(true);
    return connection;
  }

  @Test
  @DisplayName("로깅 정리·연결 팩토리 정지 앞 단계에서 방 바인딩 호출을 막은 뒤 소비 연결만 닫기 한도로 끊는다")
  void abortsConsumeConnectionOnStop() {
    com.rabbitmq.client.Connection consume = open();
    com.rabbitmq.client.Connection publish = open();
    state.consumeOpened(consume);
    state.publishOpened(publish);

    closer.stop();

    assertThat(closer.getPhase()).isEqualTo(Integer.MIN_VALUE + 2);
    org.mockito.InOrder order = org.mockito.Mockito.inOrder(bindings, consume);
    order.verify(bindings).stopCalls();
    order.verify(consume).abort(BridgeConfig.CLOSE_TIMEOUT_MILLIS);
    verify(publish, never()).abort(org.mockito.ArgumentMatchers.anyInt());
  }

  @Test
  @DisplayName("빈 소멸에서 발행 연결을 닫기 한도로 끊는다 — 이미 닫혔거나 없으면 건드리지 않는다")
  void abortsPublishConnectionOnDestroy() {
    com.rabbitmq.client.Connection publish = open();
    state.publishOpened(publish);

    closer.destroy();
    verify(publish).abort(BridgeConfig.CLOSE_TIMEOUT_MILLIS);

    com.rabbitmq.client.Connection closed = mock(com.rabbitmq.client.Connection.class);
    state.publishOpened(closed);
    closer.destroy();
    verify(closed, never()).abort(org.mockito.ArgumentMatchers.anyInt());
  }
}
