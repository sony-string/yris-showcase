package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.arguments;
import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.channelsByConnection;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomKeys;
import static com.yris.cowatch.common.realtime.BridgeTestKit.rows;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topology;
import static org.assertj.core.api.Assertions.assertThat;

import com.rabbitmq.client.Channel;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.rabbit.BridgeTopology;
import com.yris.cowatch.common.event.rabbit.RabbitRoomBinding;
import com.yris.cowatch.common.realtime.BridgeProbes.HookedBindingChannel;
import com.yris.cowatch.common.realtime.BridgeProbes.ProbedChatDelivery;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpTimeoutException;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * 방 바인딩이 실제 브로커에서 참조 수대로 묶이고 풀리는가, 브로커 자원과 연결·채널이 정한 모양인가 — 서버 두 대(S1·S2).
 *
 * <p>묶기·풀기는 S2의 방 바인딩을 직접 부른다(구독 경로를 거치지 않는다). 방 ID는 브로커 쪽에서 라우팅 키일 뿐이라 만들지 않은 방도 묶인다.
 */
class BridgeBindingIntegrationTest {

  private static ConfigurableApplicationContext s1;
  private static ConfigurableApplicationContext s2;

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
    s2.getBean(HookedBindingChannel.class).reset();
    s2.getBean(ProbedChatDelivery.class).reset();
  }

  private static RabbitRoomBinding binding() {
    return s2.getBean(RabbitRoomBinding.class);
  }

  private static HookedBindingChannel channel() {
    return s2.getBean(HookedBindingChannel.class);
  }

  private static String newRoomId() {
    return "bind-" + UUID.randomUUID();
  }

  private static List<String> bothKeys(String room) {
    return List.of("control:control.room." + room, "realtime:room." + room);
  }

  @Test
  @DisplayName("같은 방을 두 번 묶으면 브로커 바인드는 처음 한 번(큐 둘)뿐이고, 첫 풀기는 브로커를 건드리지 않으며, 둘째 풀기가 둘을 풀고 방 상태를 지운다")
  void bindsOnFirstAcquireAndUnbindsOnLastRelease() {
    String room = newRoomId();

    assertThat(binding().acquire(room)).isEqualTo(BindStatus.CONFIRMED);
    assertThat(binding().acquire(room)).isEqualTo(BindStatus.CONFIRMED);
    assertThat(channel().binds(room)).isEqualTo(1);
    assertThat(roomKeys(s2, room)).containsExactlyElementsOf(bothKeys(room));

    binding().release(room);
    assertThat(channel().unbinds(room)).isZero();
    assertThat(binding().references(room)).isEqualTo(1);
    assertThat(roomKeys(s2, room)).containsExactlyElementsOf(bothKeys(room));

    binding().release(room);
    assertThat(channel().unbinds(room)).isEqualTo(1);
    assertThat(binding().tracked(room)).isFalse();
    assertThat(roomKeys(s2, room)).isEmpty();
  }

  @Test
  @DisplayName("묶고 풀고 다시 묶으면(구독 되돌리기 뒤 재시도) 참조 1에 바인딩 둘이 있다")
  void rebindsAfterRollback() {
    String room = newRoomId();

    binding().acquire(room);
    binding().release(room);
    BindStatus again = binding().acquire(room);
    try {
      assertThat(again).isEqualTo(BindStatus.CONFIRMED);
      assertThat(binding().references(room)).isEqualTo(1);
      assertThat(roomKeys(s2, room)).containsExactlyElementsOf(bothKeys(room));
    } finally {
      binding().release(room);
    }
  }

  @Test
  @DisplayName("같은 방에서 마지막 풀기와 새 묶기를 100번 겹쳐도 참조 1에 바인딩 둘이 남고, 마지막 묶기가 돌아온 뒤 낸 이벤트가 빠지지 않는다")
  void serializesReleaseAndAcquireOfOneRoom() throws Exception {
    String room = createRoom(s1);
    ProbedChatDelivery delivery = s2.getBean(ProbedChatDelivery.class);
    delivery.mode = ProbedChatDelivery.Mode.RECORD;
    ExecutorService pool = Executors.newFixedThreadPool(2);
    BindStatus last = binding().acquire(room);

    try (CapturedLogs logs = CapturedLogs.of(RabbitRoomBinding.class)) {
      for (int i = 0; i < 100; i++) {
        CyclicBarrier together = new CyclicBarrier(2);
        Future<?> releasing =
            pool.submit(
                () -> {
                  together.await();
                  binding().release(room);
                  return null;
                });
        Future<BindStatus> acquiring =
            pool.submit(
                () -> {
                  together.await();
                  return binding().acquire(room);
                });
        releasing.get(5, TimeUnit.SECONDS);
        last = acquiring.get(5, TimeUnit.SECONDS);
      }
      s1.getBean(RoomEventBus.class)
          .publish(room, "chat", "chat.message", Map.of("i", "after-last-acquire"));

      assertThat(last).isEqualTo(BindStatus.CONFIRMED);
      assertThat(binding().references(room)).isEqualTo(1);
      assertThat(roomKeys(s2, room)).containsExactlyElementsOf(bothKeys(room));
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !delivery.recorded.isEmpty());
      assertThat(delivery.recorded.getFirst().element().get("i").asString())
          .isEqualTo("after-last-acquire");
      // 참조가 0 아래로 내려간 풀기는 짝 없는 풀기로 남는다.
      assertThat(logs.warnings()).doesNotContain("bridge.bind.unpaired-release");
    } finally {
      pool.shutdownNow();
      binding().release(room);
    }
  }

  @Test
  @DisplayName(
      "방 50개를 16스레드로 한꺼번에 묶고 제어 발행 20건이 겹쳐도 서버의 브로커 연결은 소비·발행 둘뿐이고, 연결마다 채널은 8개를 넘지 않는다(서버당 16 이하)")
  void keepsTwoConnectionsAndChannelCap() throws Exception {
    List<String> rooms = IntStream.range(0, 50).mapToObj(i -> newRoomId()).toList();
    ExecutorService pool = Executors.newFixedThreadPool(16);
    ExecutorService control = Executors.newFixedThreadPool(20);
    AtomicBoolean running = new AtomicBoolean(true);
    List<Map<String, Integer>> samples = new ArrayList<>();

    try {
      // 표본을 뜨는 동안 부하가 이어지게 묶기·풀기와 제어 발행을 되풀이한다.
      Future<?> load =
          CompletableFuture.runAsync(
              () -> {
                while (running.get()) {
                  await(rooms.stream().map(room -> pool.submit(() -> binding().acquire(room))));
                  await(
                      IntStream.range(0, 20)
                          .mapToObj(i -> control.submit(() -> revokeQuietly(rooms.get(i)))));
                  await(rooms.stream().map(room -> pool.submit(() -> binding().release(room))));
                }
              });
      for (int i = 0; i < 3; i++) {
        samples.add(channelsByConnection());
      }
      running.set(false);
      load.get(30, TimeUnit.SECONDS);
      samples.add(channelsByConnection());
    } finally {
      running.set(false);
      pool.shutdownNow();
      control.shutdownNow();
    }

    for (ConfigurableApplicationContext server : List.of(s1, s2)) {
      String consume = "cowatch-api-" + topology(server).instanceId();
      String publish = consume + ".publisher";
      for (Map<String, Integer> sample : samples) {
        assertThat(sample.keySet().stream().filter(name -> name.startsWith(consume)))
            .containsExactlyInAnyOrder(consume, publish);
        assertThat(sample.get(consume)).isBetween(3, 8);
        assertThat(sample.get(publish)).isLessThanOrEqualTo(8);
        assertThat(sample.get(consume) + sample.get(publish)).isLessThanOrEqualTo(16);
      }
    }
    // 채널이 모자라 미확인으로 남았던 방과 풀기 대기 방은 재시도가 맞춘다.
    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> rooms.stream().noneMatch(binding()::tracked));
  }

  @Test
  @DisplayName("소비 연결의 채널이 다 쓰인 동안 새 방을 묶으면 채널 대기(100ms) 뒤 예외 없이 미확인으로 돌아오고, 채널이 풀리면 다음 재시도에 확인된다")
  void returnsUnconfirmedWhenChannelsAreExhausted() throws Exception {
    String room = newRoomId();
    Connection consume = s2.getBean(ConnectionFactory.class).createConnection();
    List<Channel> held = new ArrayList<>();
    try {
      // 소비자 셋이 쥔 것 말고 남은 채널을 전부 가져간다.
      while (true) {
        held.add(consume.createChannel(false));
      }
    } catch (AmqpTimeoutException e) {
      assertThat(held).hasSize(5);
    }

    try {
      long started = System.nanoTime();
      BindStatus status = binding().acquire(room);
      long took = (System.nanoTime() - started) / 1_000_000;

      assertThat(status).isEqualTo(BindStatus.UNCONFIRMED);
      assertThat(took).isBetween(100L, 300L);
      assertThat(binding().references(room)).isEqualTo(1);
      assertThat(roomKeys(s2, room)).isEmpty();

      for (Channel channel : held) {
        channel.close();
      }
      held.clear();

      Awaitility.await().atMost(Duration.ofMillis(1500)).until(() -> binding().confirmed(room));
      assertThat(roomKeys(s2, room)).containsExactlyElementsOf(bothKeys(room));
    } finally {
      for (Channel channel : held) {
        channel.close();
      }
      binding().release(room);
    }
  }

  @Test
  @DisplayName(
      "기동하면 익스체인지 둘(내구)과 서버별 큐 셋(배타·비내구·자동 삭제 없음·classic)이 정한 인수로 선언돼 있고, 폐기 큐는 서버 식별자 키로 폐기 익스체인지에 묶여 있다")
  void declaresBrokerResources() {
    BridgeTopology topology = topology(s2);
    String id = topology.instanceId();

    assertThat(rows("list_exchanges", "name", "type", "durable", "auto_delete"))
        .filteredOn(row -> row.get("name").asString().startsWith("cowatch."))
        .extracting(JsonNode::toString)
        .containsExactlyInAnyOrder(
            "{\"name\":\"cowatch.bridge.dropped\",\"type\":\"direct\",\"durable\":true,\"auto_delete\":false}",
            "{\"name\":\"cowatch.rooms\",\"type\":\"topic\",\"durable\":true,\"auto_delete\":false}");

    JsonNode queues =
        rows("list_queues", "name", "durable", "auto_delete", "exclusive", "type", "arguments");
    assertThat(queues)
        .filteredOn(row -> row.get("name").asString().startsWith("cowatch."))
        .allSatisfy(
            row -> {
              assertThat(row.get("durable").asBoolean()).isFalse();
              assertThat(row.get("auto_delete").asBoolean()).isFalse();
              assertThat(row.get("exclusive").asBoolean()).isTrue();
              assertThat(row.get("type").asString()).isEqualTo("classic");
            });
    assertThat(queues)
        .filteredOn(row -> row.get("name").asString().contains(id))
        .extracting(row -> row.get("name").asString())
        .containsExactlyInAnyOrder(
            "cowatch.bridge." + id + ".realtime",
            "cowatch.bridge." + id + ".control",
            "cowatch.bridge." + id + ".dropped");
    assertThat(queueArguments(queues, topology.realtimeQueue()))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "x-queue-type",
                "classic",
                "x-max-length",
                5000L,
                "x-overflow",
                "drop-head",
                "x-message-ttl",
                5000L,
                "x-dead-letter-exchange",
                "cowatch.bridge.dropped",
                "x-dead-letter-routing-key",
                id));
    assertThat(queueArguments(queues, topology.controlQueue()))
        .containsExactlyInAnyOrderEntriesOf(Map.of("x-queue-type", "classic"));
    assertThat(queueArguments(queues, topology.droppedQueue()))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of("x-queue-type", "classic", "x-max-length", 1000L, "x-overflow", "drop-head"));
    assertThat(BridgeTestKit.bindings())
        .filteredOn(binding -> binding.destination().equals(topology.droppedQueue()))
        .extracting(binding -> binding.source() + " " + binding.routingKey())
        .containsExactly("cowatch.bridge.dropped " + id);
  }

  /** 채널이 모자라 실패한 발행은 이 테스트가 보는 것이 아니다. */
  private static void revokeQuietly(String room) {
    try {
      s2.getBean(ControlPublisher.class).publishRevoke(room, UUID.randomUUID());
    } catch (RuntimeException e) {
      // 확인 실패 — 채널 수만 본다.
    }
  }

  private static Map<String, Object> queueArguments(JsonNode queues, String name) {
    for (JsonNode row : queues) {
      if (name.equals(row.get("name").asString())) {
        return arguments(row);
      }
    }
    throw new AssertionError("큐 없음: " + name);
  }

  private static void await(java.util.stream.Stream<? extends Future<?>> futures) {
    futures
        .toList()
        .forEach(
            future -> {
              try {
                future.get(10, TimeUnit.SECONDS);
              } catch (Exception e) {
                throw new IllegalStateException(e);
              }
            });
  }
}
