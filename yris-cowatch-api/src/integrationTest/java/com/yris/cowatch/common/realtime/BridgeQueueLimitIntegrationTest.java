package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.QUIET;
import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.counter;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.queueDepth;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topology;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.rabbit.BridgeListener;
import com.yris.cowatch.common.event.rabbit.BridgeTopology;
import com.yris.cowatch.common.realtime.BridgeProbes.CountingCommandHandler;
import com.yris.cowatch.common.realtime.BridgeProbes.ProbedChatDelivery;
import com.yris.cowatch.common.realtime.BridgeTestKit.QueueDepth;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 받는 서버가 밀릴 때 실시간 큐가 길이 상한·수명으로 버리고 버린 수가 세어지는가, 모양이 틀린 메시지가 버려지는가 — 서버 두 대(S1·S2).
 *
 * <p>S1이 내고 S2가 받는다. S2는 방을 직접 묶고 채팅 전달을 기록으로 바꿔, 받은 것을 순서대로 본다.
 */
class BridgeQueueLimitIntegrationTest {

  private static ConfigurableApplicationContext s1;
  private static ConfigurableApplicationContext s2;

  private String room;

  @BeforeAll
  static void startServers() {
    s1 = BridgeServers.start();
    s2 = BridgeServers.start();
    awaitConnected(s1);
    awaitConnected(s2);
  }

  @AfterAll
  static void stopServers() {
    s2.close();
    s1.close();
    // 닫은 문맥을 정적 필드에 남기면 테스트 JVM이 끝날 때까지 힙에서 빠지지 않는다.
    s2 = null;
    s1 = null;
  }

  @AfterEach
  void reset() {
    if (room != null) {
      s2.getBean(RoomBinding.class).release(room);
      room = null;
    }
    s2.getBean(ProbedChatDelivery.class).reset();
    s2.getBean(CountingCommandHandler.class).reset();
  }

  /** S2가 새 방을 묶고 채팅 전달을 그 방식으로 바꾼다. */
  private ProbedChatDelivery bound(ProbedChatDelivery.Mode mode) throws Exception {
    room = createRoom(s1);
    assertThat(s2.getBean(RoomBinding.class).acquire(room)).isEqualTo(BindStatus.CONFIRMED);
    ProbedChatDelivery delivery = s2.getBean(ProbedChatDelivery.class);
    delivery.mode = mode;
    return delivery;
  }

  private static SimpleMessageListenerContainer realtimeContainer() {
    return s2.getBean("bridgeRealtimeContainer", SimpleMessageListenerContainer.class);
  }

  private void publish(int n) {
    s1.getBean(RoomEventBus.class).publish(room, "chat", "chat.message", Map.of("i", "e" + n));
  }

  private static List<String> ids(ProbedChatDelivery delivery) {
    return delivery.recorded.stream()
        .map(delivered -> delivered.element().get("i").asString())
        .toList();
  }

  private static double dropped(String reason) {
    return counter(s2, "yris.bridge.dropped", "reason", reason);
  }

  @Test
  @DisplayName(
      "S2의 실시간 소비가 멈춘 동안 5,001건이 오면 큐에는 5,000건만 남고 dropped{overflow}가 1 오르며, 소비를 다시 켜면 둘째 것부터 받는다")
  void dropsOldestBeyondMaxLength() throws Exception {
    ProbedChatDelivery delivery = bound(ProbedChatDelivery.Mode.RECORD);
    double overflowBefore = dropped("overflow");
    SimpleMessageListenerContainer realtime = realtimeContainer();

    realtime.stop();
    long ready;
    try {
      for (int i = 1; i <= 5001; i++) {
        publish(i);
      }
      Awaitility.await()
          .atMost(Duration.ofSeconds(4))
          .until(() -> dropped("overflow") == overflowBefore + 1);
      // 큐에는 수명 5초가 있다 — 깊이는 rabbitmqctl(실행 한 번에 1초 가까이) 대신 S2의 연결로 바로 묻는다(배타 큐라 주인 연결만 된다).
      ready =
          s2.getBean(AmqpAdmin.class).getQueueInfo(topology(s2).realtimeQueue()).getMessageCount();
    } finally {
      realtime.start();
    }

    Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> delivery.calls.get() == 5000);
    Thread.sleep(QUIET.toMillis());
    assertThat(ready).isEqualTo(5000);
    assertThat(dropped("overflow")).isEqualTo(overflowBefore + 1);
    assertThat(ids(delivery))
        .containsExactlyElementsOf(IntStream.rangeClosed(2, 5001).mapToObj(i -> "e" + i).toList());
  }

  @Test
  @DisplayName(
      "S2의 소비가 멈추지 않고 느리기만 해도(건당 5ms) 8,000건이 몰리면 큐는 5,000건을 넘지 않고, "
          + "넘친 것은 overflow로·5초를 넘긴 것은 ttl로 세어지며 받은 수와 버린 수의 합이 낸 수와 같다")
  void boundsBacklogOfSlowConsumer() throws Exception {
    ProbedChatDelivery delivery = bound(ProbedChatDelivery.Mode.VERY_SLOW);
    double overflowBefore = dropped("overflow");
    double ttlBefore = dropped("ttl");

    for (int i = 1; i <= 8000; i++) {
      publish(i);
    }
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> dropped("overflow") > overflowBefore);
    QueueDepth depth = queueDepth(topology(s2).realtimeQueue());

    Awaitility.await()
        .atMost(Duration.ofSeconds(30))
        .until(
            () ->
                delivery.calls.get()
                        + (dropped("overflow") - overflowBefore)
                        + (dropped("ttl") - ttlBefore)
                    == 8000);
    Thread.sleep(QUIET.toMillis());
    assertThat(depth.ready()).isBetween(1L, 5000L);
    // 확인을 기다리는 것은 미리 가져오는 수까지만 서버로 나온다 — 나머지는 큐에 남아 상한과 수명으로 걸러진다.
    assertThat(depth.unacknowledged()).isBetween(1L, 250L);
    assertThat(dropped("overflow") - overflowBefore).isGreaterThan(0);
    assertThat(dropped("ttl") - ttlBefore).isGreaterThan(0);
    assertThat(delivery.calls.get()).isLessThan(8000);
    assertThat(
            delivery.calls.get()
                + (dropped("overflow") - overflowBefore)
                + (dropped("ttl") - ttlBefore))
        .isEqualTo(8000);
    // 넘쳐 버려지는 것은 가장 오래된 쪽이다 — 받은 것은 낸 순서를 지킨다.
    List<Integer> received =
        ids(delivery).stream().map(id -> Integer.parseInt(id.substring(1))).toList();
    assertThat(received).isSorted();
  }

  @Test
  @DisplayName(
      "모양이 틀린 메시지 여섯 건(실시간 넷·제어 둘)은 버려져 WARN 한 줄씩과 invalid 집계를 남기고 다시 오지 않으며, 그 뒤의 정상 메시지는 처리된다")
  void discardsMalformedMessages() throws Exception {
    ProbedChatDelivery delivery = bound(ProbedChatDelivery.Mode.RECORD);
    CountingCommandHandler handler = s2.getBean(CountingCommandHandler.class);
    double realtimeBefore = counter(s2, "yris.bridge.invalid", "queue", "realtime");
    double controlBefore = counter(s2, "yris.bridge.invalid", "queue", "control");
    String realtimeKey = BridgeTopology.realtimeKey(room);
    String controlKey = BridgeTopology.controlKey(room);
    String envelope =
        "{\"eventId\":\"e_1\",\"domain\":\"%s\",\"type\":\"t\",%s"
            + "\"at\":\"2026-01-01T00:00:00.000Z\",\"origin\":\"cw-000000000000\",\"payload\":{}}";

    try (CapturedLogs logs = CapturedLogs.of(BridgeListener.class)) {
      try (Connection connection = rawConnection();
          Channel channel = connection.createChannel()) {
        send(channel, realtimeKey, "not-json");
        send(channel, realtimeKey, envelope.formatted("foo", "\"roomId\":\"" + room + "\","));
        send(channel, realtimeKey, envelope.formatted("room", ""));
        send(channel, realtimeKey, envelope.formatted("room", "\"roomId\":\"other-room\","));
        send(channel, controlKey, "{\"kind\":\"X\",\"roomId\":\"" + room + "\"}");
        send(
            channel,
            controlKey,
            "{\"kind\":\"REVOKE\",\"roomId\":\""
                + room
                + "\",\"origin\":\"cw-000000000000\",\"at\":\"2026-01-01T00:00:00.000Z\"}");
      }
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(
              () ->
                  counter(s2, "yris.bridge.invalid", "queue", "realtime") == realtimeBefore + 4
                      && counter(s2, "yris.bridge.invalid", "queue", "control")
                          == controlBefore + 2);

      publish(1);
      s1.getBean(ControlPublisher.class).publishRevoke(room, U3);

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> !delivery.recorded.isEmpty() && !handler.revokes.isEmpty());
      Thread.sleep(QUIET.toMillis());
      assertThat(logs.warnings()).filteredOn("bridge.message.invalid"::equals).hasSize(6);
      assertThat(logs.fullTexts()).noneMatch(text -> text.contains("not-json"));
    }
    assertThat(counter(s2, "yris.bridge.invalid", "queue", "realtime"))
        .isEqualTo(realtimeBefore + 4);
    assertThat(counter(s2, "yris.bridge.invalid", "queue", "control")).isEqualTo(controlBefore + 2);
    assertThat(ids(delivery)).containsExactly("e1");
    assertThat(handler.revokes).containsExactly(room + " " + U3);
  }

  private static Connection rawConnection() throws Exception {
    ConnectionFactory factory = new ConnectionFactory();
    factory.setHost(TestcontainersConfiguration.rabbitHost());
    factory.setPort(TestcontainersConfiguration.rabbitPort());
    factory.setUsername(TestcontainersConfiguration.rabbitUsername());
    factory.setPassword(TestcontainersConfiguration.rabbitPassword());
    return factory.newConnection("bridge-test-raw");
  }

  private static void send(Channel channel, String routingKey, String body) throws Exception {
    channel.basicPublish(
        BridgeTopology.ROOMS_EXCHANGE, routingKey, null, body.getBytes(StandardCharsets.UTF_8));
  }
}
