package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 실시간 발행의 대기열 규칙 — 부른 스레드가 하는 일(검증·직렬화·넣기)과 발행 스레드가 하는 일(순서대로 보내기·오래된 것 버리기). 브로커는 가짜 전송 자리로 대신한다.
 */
class RabbitRoomEventBusTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String SELF = "cw-selfselfself";
  private static final String R1 = "r_00000000000070008000000000000101";
  private static final Instant NOW = Instant.parse("2026-09-19T12:00:03.120Z");

  private final MeterRegistry meters = new SimpleMeterRegistry();
  private final BridgeMetrics metrics = new BridgeMetrics(meters);
  private final BridgeConnectionState state = new BridgeConnectionState(metrics);
  private final Object connection = new Object();
  private final RabbitOperations operations = mock(RabbitOperations.class);
  private final ExecutorService pumpThread = Executors.newSingleThreadExecutor();
  private final RabbitRoomEventBus bus = bus(5, Duration.ofSeconds(5), Duration.ofMillis(200));

  private RabbitRoomEventBus bus(int capacity, Duration maxAge, Duration drain) {
    return new RabbitRoomEventBus(
        mock(ConnectionFactory.class),
        state,
        metrics,
        new BridgeTopology(SELF),
        new BridgeProperties(
            new BridgeProperties.Publish(capacity, maxAge),
            new BridgeProperties.Control(Duration.ofMillis(150)),
            new BridgeProperties.Rebind(Duration.ofSeconds(1)),
            Duration.ofSeconds(5),
            new BridgeProperties.Shutdown(drain),
            Duration.ofSeconds(3)),
        JSON,
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @AfterEach
  void stopPump() {
    state.publishClosed(connection, "test end");
    pumpThread.shutdownNow();
  }

  private double failed(String reason) {
    var counter = meters.find("yris.bridge.publish.failed").tag("reason", reason).counter();
    return counter == null ? 0 : counter.count();
  }

  private double queued() {
    return meters.get("yris.bridge.publish.queue").gauge().value();
  }

  private Future<?> startPump(RabbitRoomEventBus target) {
    return pumpThread.submit(() -> target.pump(operations));
  }

  @Test
  @DisplayName("room·sync·chat 밖의 도메인은 IllegalArgumentException이다")
  void rejectsUnknownDomain() {
    state.publishOpened(connection);

    assertThatThrownBy(() -> bus.publish(R1, "other", "x", Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(queued()).isZero();
  }

  @Test
  @DisplayName("발행 연결이 끊긴 동안은 대기열에 넣지 않고 버리며 disconnected로 센다 — 예외는 없다")
  void dropsWhileDisconnected() {
    for (int i = 0; i < 3; i++) {
      bus.publish(R1, "room", "room.viewer-count", Map.of("viewerCount", i));
    }

    assertThat(failed("disconnected")).isEqualTo(3);
    assertThat(queued()).isZero();
  }

  @Test
  @DisplayName("브로커가 발행을 막은 동안은 대기열에 쌓는다")
  void queuesWhileBlocked() {
    state.publishOpened(connection);
    state.blocked(connection);

    bus.publish(R1, "room", "room.viewer-count", Map.of());

    assertThat(queued()).isEqualTo(1);
    assertThat(failed("disconnected")).isZero();
  }

  @Test
  @DisplayName("대기열이 가득 차면 새 것을 버리고 queue-full로 세며, 길이는 상한을 넘지 않는다")
  void dropsNewestWhenQueueIsFull() {
    state.publishOpened(connection);
    state.blocked(connection);

    for (int i = 0; i < 6; i++) {
      bus.publish(R1, "room", "room.viewer-count", Map.of("viewerCount", i));
    }

    assertThat(failed("queue-full")).isEqualTo(1);
    assertThat(queued()).isEqualTo(5);
  }

  /** 직렬화하다 터지는 본문. */
  static class Exploding {

    public String getValue() {
      throw new IllegalStateException("cannot serialize");
    }
  }

  @Test
  @DisplayName("본문을 직렬화하지 못하면 예외 없이 error로 세고 ERROR 한 줄을 남긴다")
  void countsSerializationFailure() {
    state.publishOpened(connection);

    try (CapturedLogs logs = CapturedLogs.of(RabbitRoomEventBus.class)) {
      assertThatCode(() -> bus.publish(R1, "room", "room.viewer-count", new Exploding()))
          .doesNotThrowAnyException();

      assertThat(logs.errors()).containsExactly("bridge.publish.unserializable");
    }
    assertThat(failed("error")).isEqualTo(1);
    assertThat(queued()).isZero();
  }

  @Test
  @DisplayName(
      "보내는 메시지는 cowatch.rooms의 room.{방} 키로, JSON·비영속이고, 봉투에 새 eventId·주입된 시계의 at·이 서버의 origin이 실린다")
  void sendsEnvelopeToRoomKey() throws Exception {
    state.publishOpened(connection);
    bus.publish(R1, "room", "room.viewer-count", Map.of("viewerCount", 3));

    Future<?> pump = startPump(bus);
    ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
    verify(operations, timeout(2000))
        .send(
            org.mockito.ArgumentMatchers.eq("cowatch.rooms"),
            org.mockito.ArgumentMatchers.eq("room." + R1),
            sent.capture());
    state.publishClosed(connection, "done");
    pump.get(2, TimeUnit.SECONDS);

    Message message = sent.getValue();
    assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
    assertThat(message.getMessageProperties().getDeliveryMode())
        .isEqualTo(MessageDeliveryMode.NON_PERSISTENT);
    JsonNode envelope = JSON.readTree(message.getBody());
    assertThat(envelope.propertyNames())
        .containsExactly("eventId", "domain", "type", "roomId", "at", "origin", "payload");
    assertThat(envelope.get("eventId").asString()).matches("^e_[0-9a-f]{32}$");
    assertThat(envelope.get("domain").asString()).isEqualTo("room");
    assertThat(envelope.get("type").asString()).isEqualTo("room.viewer-count");
    assertThat(envelope.get("roomId").asString()).isEqualTo(R1);
    assertThat(envelope.get("at").asString()).isEqualTo("2026-09-19T12:00:03.120Z");
    assertThat(envelope.get("origin").asString()).isEqualTo(SELF);
    assertThat(envelope.get("payload").get("viewerCount").asInt()).isEqualTo(3);
  }

  @Test
  @DisplayName("넣은 순서대로 보낸다")
  void sendsInOrder() throws Exception {
    state.publishOpened(connection);
    for (int i = 1; i <= 5; i++) {
      bus.publish(R1, "room", "e" + i, Map.of());
    }

    Future<?> pump = startPump(bus);
    ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
    verify(operations, timeout(2000).times(5)).send(anyString(), anyString(), sent.capture());
    state.publishClosed(connection, "done");
    pump.get(2, TimeUnit.SECONDS);

    List<String> types =
        sent.getAllValues().stream()
            .map(message -> JSON.readTree(message.getBody()).get("type").asString())
            .toList();
    assertThat(types).containsExactly("e1", "e2", "e3", "e4", "e5");
    assertThat(queued()).isZero();
  }

  @Test
  @DisplayName("넣은 지 한도를 넘은 항목은 보내지 않고 stale로 센다")
  void dropsStaleItems() throws Exception {
    RabbitRoomEventBus shortLived = bus(5, Duration.ofMillis(80), Duration.ofMillis(200));
    state.publishOpened(connection);
    shortLived.publish(R1, "room", "old", Map.of());
    Thread.sleep(150);
    shortLived.publish(R1, "room", "fresh", Map.of());

    Future<?> pump = pumpThread.submit(() -> shortLived.pump(operations));
    ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
    verify(operations, timeout(2000)).send(anyString(), anyString(), sent.capture());
    state.publishClosed(connection, "done");
    pump.get(2, TimeUnit.SECONDS);

    assertThat(JSON.readTree(sent.getValue().getBody()).get("type").asString()).isEqualTo("fresh");
    assertThat(failed("stale")).isEqualTo(1);
  }

  @Test
  @DisplayName("보내다 예외가 나면 그 항목을 error로 세고 채널을 놓는다 — 남은 항목은 새 채널에서 이어 보낸다")
  void countsSendFailureAndContinuesOnNewChannel() throws Exception {
    state.publishOpened(connection);
    bus.publish(R1, "room", "e1", Map.of());
    bus.publish(R1, "room", "e2", Map.of());
    doThrow(new AmqpIOException(new java.io.IOException("channel closed")))
        .doNothing()
        .when(operations)
        .send(anyString(), anyString(), any(Message.class));

    assertThatThrownBy(() -> bus.pump(operations)).isInstanceOf(AmqpIOException.class);
    assertThat(failed("error")).isEqualTo(1);
    assertThat(queued()).isEqualTo(1);

    doNothing().when(operations).send(anyString(), anyString(), any(Message.class));
    Future<?> pump = startPump(bus);
    verify(operations, timeout(2000).times(2)).send(anyString(), anyString(), any(Message.class));
    state.publishClosed(connection, "done");
    pump.get(2, TimeUnit.SECONDS);
    assertThat(queued()).isZero();
  }

  @Test
  @DisplayName("보낼 수 없는 상태(차단)가 되면 채널을 놓고 돌아가며 대기열은 그대로 둔다")
  void stopsPumpingWhenBlocked() throws Exception {
    state.publishOpened(connection);
    Future<?> pump = startPump(bus);
    state.blocked(connection);
    pump.get(2, TimeUnit.SECONDS);

    bus.publish(R1, "room", "held", Map.of());

    assertThat(queued()).isEqualTo(1);
    verify(operations, never()).send(anyString(), anyString(), any(Message.class));
  }

  @Test
  @DisplayName("대기열을 기다리는 사이에 막히면 그때 꺼낸 항목을 보내지 않고 맨 앞에 되돌리고, 풀리면 먼저 보낸다")
  void holdsItemTakenWhileBlocking() throws Exception {
    state.publishOpened(connection);
    Future<?> pump = startPump(bus);
    Thread.sleep(30);
    // 발행 스레드는 빈 대기열을 기다리는 중이다 — 막힌 직후 넣은 것을 곧바로 꺼낸다.
    state.blocked(connection);
    bus.publish(R1, "room", "taken-while-blocking", Map.of());
    pump.get(2, TimeUnit.SECONDS);
    bus.publish(R1, "room", "after", Map.of());

    verify(operations, never()).send(anyString(), anyString(), any(Message.class));

    state.unblocked(connection);
    Future<?> resumed = startPump(bus);
    ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
    verify(operations, timeout(2000).times(2)).send(anyString(), anyString(), sent.capture());
    state.publishClosed(connection, "done");
    resumed.get(2, TimeUnit.SECONDS);

    assertThat(sent.getAllValues())
        .extracting(message -> JSON.readTree(message.getBody()).get("type").asString())
        .containsExactly("taken-while-blocking", "after");
  }

  @Test
  @DisplayName("되돌린 항목도 대기열 상한 안에 든다 — 그 뒤 넣는 것이 상한을 넘으면 queue-full로 버리고, 풀리면 되돌린 것부터 보낸다")
  void putBackKeepsCapacity() throws Exception {
    state.publishOpened(connection);
    Future<?> pump = startPump(bus);
    Thread.sleep(30);
    state.blocked(connection);
    bus.publish(R1, "room", "taken-while-blocking", Map.of());
    pump.get(2, TimeUnit.SECONDS);
    for (int i = 1; i <= 5; i++) {
      bus.publish(R1, "room", "e" + i, Map.of());
    }

    assertThat(queued()).isEqualTo(5);
    assertThat(failed("queue-full")).isEqualTo(1);
    state.unblocked(connection);
    Future<?> resumed = startPump(bus);
    ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
    verify(operations, timeout(2000).times(5)).send(anyString(), anyString(), sent.capture());
    state.publishClosed(connection, "done");
    resumed.get(2, TimeUnit.SECONDS);
    assertThat(sent.getAllValues())
        .extracting(message -> JSON.readTree(message.getBody()).get("type").asString())
        .containsExactly("taken-while-blocking", "e1", "e2", "e3", "e4");
  }

  @Test
  @DisplayName("빈이 없어질 때 보내지 못하고 남은 항목은 stale로 세고, 비우기 한도 안에 끝난다")
  void countsLeftoverAsStaleOnDestroy() {
    state.publishOpened(connection);
    state.blocked(connection);
    bus.publish(R1, "room", "e1", Map.of());
    bus.publish(R1, "room", "e2", Map.of());
    bus.afterPropertiesSet();

    long started = System.nanoTime();
    bus.destroy();
    long took = (System.nanoTime() - started) / 1_000_000;

    assertThat(took).isLessThanOrEqualTo(1000);
    assertThat(failed("stale")).isEqualTo(2);
    assertThat(queued()).isZero();
  }
}
