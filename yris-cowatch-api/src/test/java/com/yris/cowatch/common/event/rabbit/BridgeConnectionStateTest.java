package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.event.rabbit.BridgeConnectionState.Publish;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 브로커 연결 상태 — 두 연결의 전이, 연결 세대, 게이지, 옛 연결의 늦은 통지. */
class BridgeConnectionStateTest {

  private final MeterRegistry meters = new SimpleMeterRegistry();
  private final BridgeConnectionState state = new BridgeConnectionState(new BridgeMetrics(meters));
  private final Object consume = new Object();
  private final Object publish = new Object();

  private double connected(String connection) {
    return meters.get("yris.bridge.connected").tag("connection", connection).gauge().value();
  }

  @Test
  @DisplayName("둘 다 끊김에서 시작하고 게이지는 0이다")
  void startsDisconnected() {
    assertThat(state.consumeConnected()).isFalse();
    assertThat(state.publish()).isEqualTo(Publish.DISCONNECTED);
    assertThat(connected("consume")).isZero();
    assertThat(connected("publish")).isZero();
  }

  @Test
  @DisplayName("소비 연결이 생기거나 닫힐 때마다 세대가 오르고 게이지가 1·0으로 바뀐다")
  void bumpsGenerationOnConsumeOpenAndClose() {
    long start = state.generation();

    state.consumeOpened(consume);
    assertThat(state.generation()).isEqualTo(start + 1);
    assertThat(state.consumeConnected()).isTrue();
    assertThat(connected("consume")).isEqualTo(1);

    assertThat(state.consumeClosed(consume, "closed")).isTrue();
    assertThat(state.generation()).isEqualTo(start + 2);
    assertThat(state.consumeConnected()).isFalse();
    assertThat(connected("consume")).isZero();
  }

  @Test
  @DisplayName("같은 연결의 닫힘 통지가 두 번 와도(종료 신호와 닫기 통지) 세대는 한 번만 오른다")
  void ignoresDuplicateClose() {
    state.consumeOpened(consume);
    state.consumeClosed(consume, "320 CONNECTION_FORCED");
    long after = state.generation();

    assertThat(state.consumeClosed(consume, "closed")).isFalse();
    assertThat(state.generation()).isEqualTo(after);
  }

  @Test
  @DisplayName("이미 바뀐 옛 연결의 닫힘 통지가 늦게 와도 지금 연결은 연결 상태로 남는다")
  void ignoresLateCloseOfReplacedConnection() {
    Object old = new Object();
    state.consumeOpened(old);
    state.consumeClosed(old, "closed");
    state.consumeOpened(consume);
    long generation = state.generation();

    assertThat(state.consumeClosed(old, "ShutdownSignalException")).isFalse();
    assertThat(state.consumeConnected()).isTrue();
    assertThat(state.generation()).isEqualTo(generation);
  }

  @Test
  @DisplayName("발행 연결은 열림·차단·풀림·닫힘으로 바뀌고 세대는 그대로이며, 차단 중에도 게이지는 1이다")
  void tracksPublishStates() {
    long generation = state.generation();

    state.publishOpened(publish);
    assertThat(state.publish()).isEqualTo(Publish.CONNECTED);
    state.blocked(publish);
    assertThat(state.publish()).isEqualTo(Publish.BLOCKED);
    assertThat(connected("publish")).isEqualTo(1);
    state.unblocked(publish);
    assertThat(state.publish()).isEqualTo(Publish.CONNECTED);
    assertThat(state.publishClosed(publish, "closed")).isTrue();
    assertThat(state.publish()).isEqualTo(Publish.DISCONNECTED);
    assertThat(connected("publish")).isZero();
    assertThat(state.generation()).isEqualTo(generation);
  }

  @Test
  @DisplayName("소비 연결의 차단 통지는 발행 상태를 바꾸지 않는다")
  void ignoresBlockOnConsumeConnection() {
    state.consumeOpened(consume);
    state.publishOpened(publish);

    state.blocked(consume);

    assertThat(state.publish()).isEqualTo(Publish.CONNECTED);
  }

  @Test
  @DisplayName("차단된 채 닫힌 발행 연결은 끊김이고, 늦은 풀림 통지가 연결 상태로 되돌리지 않는다")
  void closedWhileBlockedStaysDisconnected() {
    state.publishOpened(publish);
    state.blocked(publish);
    state.publishClosed(publish, "closed");

    state.unblocked(publish);

    assertThat(state.publish()).isEqualTo(Publish.DISCONNECTED);
  }

  @Test
  @DisplayName("연결이 끊기면 어느 연결인지와 까닭을 WARN bridge.disconnected로 남긴다")
  void logsDisconnect() {
    try (CapturedLogs logs = CapturedLogs.of(BridgeConnectionState.class)) {
      state.consumeOpened(consume);
      state.consumeClosed(consume, "320 CONNECTION_FORCED");

      assertThat(logs.events())
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.level()).isEqualTo("WARN");
                assertThat(event.message()).isEqualTo("bridge.disconnected");
                assertThat(event.keyValues())
                    .containsEntry("connection", "consume")
                    .containsEntry("cause", "320 CONNECTION_FORCED");
              });
    }
  }
}
