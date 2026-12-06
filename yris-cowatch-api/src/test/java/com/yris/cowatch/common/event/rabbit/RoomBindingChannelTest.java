package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.AmqpTimeoutException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;

/** 방 바인딩의 브로커 호출 — 부른 쪽은 호출 상한까지만 기다리고, 상한을 넘긴 호출은 끝까지 가서 채널을 돌려준다. 채널은 가짜다. */
class RoomBindingChannelTest {

  private static final String ROOM = "r_1";
  private static final BridgeTopology TOPOLOGY = new BridgeTopology("cw-test00000000");

  private final Channel channel = mock(Channel.class);
  private final ExecutorService threads = Executors.newCachedThreadPool();
  private RoomBindingChannel bindings;

  @AfterEach
  void stop() {
    threads.shutdownNow();
    if (bindings != null) {
      bindings.destroy();
    }
  }

  private RoomBindingChannel bindings(Duration callTimeout, int threadCount, int queueCapacity) {
    ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
    Connection connection = mock(Connection.class);
    when(connectionFactory.createConnection()).thenReturn(connection);
    when(connection.createChannel(anyBoolean())).thenReturn(channel);
    when(channel.isOpen()).thenReturn(true);
    bindings =
        new RoomBindingChannel(
            connectionFactory,
            TOPOLOGY,
            mock(AmqpAdmin.class),
            callTimeout,
            threadCount,
            queueCapacity);
    return bindings;
  }

  /** 첫 바인드가 래치가 풀릴 때까지 돌아오지 않게 한다. */
  private CountDownLatch holdFirstBind() throws IOException {
    CountDownLatch release = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              release.await();
              return null;
            })
        .when(channel)
        .queueBind(TOPOLOGY.realtimeQueue(), BridgeTopology.ROOMS_EXCHANGE, "room." + ROOM);
    return release;
  }

  @Test
  @DisplayName("묶기는 채널 하나에서 실시간 큐·제어 큐 바인드를 차례로 하고 채널을 돌려준다")
  void bindsBothQueuesOnOneChannel() throws Exception {
    bindings(Duration.ofMillis(900), 4, 64).bind(ROOM);

    InOrder order = inOrder(channel);
    order
        .verify(channel)
        .queueBind(TOPOLOGY.realtimeQueue(), BridgeTopology.ROOMS_EXCHANGE, "room." + ROOM);
    order
        .verify(channel)
        .queueBind(TOPOLOGY.controlQueue(), BridgeTopology.ROOMS_EXCHANGE, "control.room." + ROOM);
    order.verify(channel).close();
    verify(channel, never()).abort();
  }

  @Test
  @DisplayName("풀기는 채널 하나에서 두 바인딩을 차례로 푼다")
  void unbindsBothQueues() throws Exception {
    bindings(Duration.ofMillis(900), 4, 64).unbind(ROOM);

    InOrder order = inOrder(channel);
    order
        .verify(channel)
        .queueUnbind(TOPOLOGY.realtimeQueue(), BridgeTopology.ROOMS_EXCHANGE, "room." + ROOM);
    order
        .verify(channel)
        .queueUnbind(
            TOPOLOGY.controlQueue(), BridgeTopology.ROOMS_EXCHANGE, "control.room." + ROOM);
  }

  @Test
  @DisplayName(
      "브로커 응답이 호출 상한(900ms)을 넘기면 부른 쪽은 상한에서 예외로 돌아오고, 늦은 호출은 끝까지 가서 둘째 바인드까지 하고 채널을 닫지 않고 돌려준다")
  void callerReturnsAtTimeoutAndLateCallFinishes() throws Exception {
    RoomBindingChannel target = bindings(Duration.ofMillis(900), 4, 64);
    CountDownLatch release = holdFirstBind();

    long started = System.nanoTime();
    assertThatThrownBy(() -> target.bind(ROOM)).isInstanceOf(AmqpTimeoutException.class);
    long took = (System.nanoTime() - started) / 1_000_000;

    assertThat(took).isBetween(900L, 1000L);
    verify(channel, never())
        .queueBind(TOPOLOGY.controlQueue(), BridgeTopology.ROOMS_EXCHANGE, "control.room." + ROOM);
    release.countDown();
    verify(channel, timeout(2000))
        .queueBind(TOPOLOGY.controlQueue(), BridgeTopology.ROOMS_EXCHANGE, "control.room." + ROOM);
    verify(channel, timeout(2000)).close();
    verify(channel, never()).abort();
  }

  @Test
  @DisplayName("브로커가 거부하면 그 예외를 그대로 던지고 채널을 닫는다")
  void rejectedCallAbortsChannel() throws Exception {
    RoomBindingChannel target = bindings(Duration.ofMillis(900), 4, 64);
    doAnswer(
            invocation -> {
              throw new IOException("refused");
            })
        .when(channel)
        .queueBind(anyString(), anyString(), anyString());

    assertThatThrownBy(() -> target.bind(ROOM)).isInstanceOf(AmqpIOException.class);

    verify(channel).abort();
  }

  @Test
  @DisplayName(
      "스레드가 모두 늦은 호출에 묶이고 대기열까지 차면 다음 호출은 기다리지 않고 곧바로 실패한다 — 시작하지 못하고 상한을 넘긴 호출은 브로커를 부르지 않는다")
  void failsAtOnceWhenQueueIsFull() throws Exception {
    RoomBindingChannel target = bindings(Duration.ofMillis(300), 1, 1);
    CountDownLatch release = holdFirstBind();
    List<Future<?>> waiting = new ArrayList<>();
    // 하나는 스레드를 쥐고, 하나는 대기열에 선다.
    waiting.add(threads.submit(() -> target.bind(ROOM)));
    verify(channel, timeout(2000))
        .queueBind(TOPOLOGY.realtimeQueue(), BridgeTopology.ROOMS_EXCHANGE, "room." + ROOM);
    waiting.add(threads.submit(() -> target.bind("queued")));
    Thread.sleep(50);

    long started = System.nanoTime();
    assertThatThrownBy(() -> target.bind("overflow")).isInstanceOf(AmqpTimeoutException.class);
    long took = (System.nanoTime() - started) / 1_000_000;

    assertThat(took).isLessThan(50);
    for (Future<?> future : waiting) {
      assertThatCode(() -> future.get(2, TimeUnit.SECONDS))
          .hasCauseInstanceOf(AmqpTimeoutException.class);
    }
    release.countDown();
    verify(channel, timeout(2000)).close();
    verify(channel, never())
        .queueBind(TOPOLOGY.realtimeQueue(), BridgeTopology.ROOMS_EXCHANGE, "room.queued");
    verify(channel, never())
        .queueBind(TOPOLOGY.realtimeQueue(), BridgeTopology.ROOMS_EXCHANGE, "room.overflow");
  }

  @Test
  @DisplayName("호출을 멈추면 대기열에서 기다리던 호출은 호출 상한을 기다리지 않고 곧바로 실패하고, 멈춘 뒤 새 호출도 곧바로 실패한다")
  void stopFailsWaitingAndNewCallsAtOnce() throws Exception {
    RoomBindingChannel target = bindings(Duration.ofSeconds(5), 1, 4);
    CountDownLatch release = holdFirstBind();
    threads.submit(() -> target.bind(ROOM));
    verify(channel, timeout(2000))
        .queueBind(TOPOLOGY.realtimeQueue(), BridgeTopology.ROOMS_EXCHANGE, "room." + ROOM);
    Future<?> waiting = threads.submit(() -> target.bind("queued"));
    Thread.sleep(50);

    long started = System.nanoTime();
    target.stopCalls();
    assertThatCode(() -> waiting.get(2, TimeUnit.SECONDS))
        .hasCauseExactlyInstanceOf(AmqpException.class);
    long waited = (System.nanoTime() - started) / 1_000_000;
    started = System.nanoTime();
    assertThatThrownBy(() -> target.bind("after")).isExactlyInstanceOf(AmqpException.class);
    long refused = (System.nanoTime() - started) / 1_000_000;

    assertThat(waited).isLessThan(500);
    assertThat(refused).isLessThan(50);
    release.countDown();
    verify(channel, never())
        .queueBind(TOPOLOGY.realtimeQueue(), BridgeTopology.ROOMS_EXCHANGE, "room.queued");
    verify(channel, never())
        .queueBind(TOPOLOGY.realtimeQueue(), BridgeTopology.ROOMS_EXCHANGE, "room.after");
  }

  @Test
  @DisplayName("브리지 연결 끊기가 멈췄다가 다시 시작되면 방 바인딩 호출을 다시 받는다")
  void acceptsCallsAgainAfterCloserRestarts() throws Exception {
    RoomBindingChannel target = bindings(Duration.ofSeconds(1), 1, 1);
    BridgeConnectionCloser closer =
        new BridgeConnectionCloser(
            mock(ConnectionFactory.class),
            new BridgeConnectionState(new BridgeMetrics(new SimpleMeterRegistry())),
            target);

    closer.start();
    closer.stop();
    assertThatThrownBy(() -> target.bind(ROOM)).isExactlyInstanceOf(AmqpException.class);
    closer.start();
    target.bind(ROOM);

    verify(channel)
        .queueBind(TOPOLOGY.realtimeQueue(), BridgeTopology.ROOMS_EXCHANGE, "room." + ROOM);
  }
}
