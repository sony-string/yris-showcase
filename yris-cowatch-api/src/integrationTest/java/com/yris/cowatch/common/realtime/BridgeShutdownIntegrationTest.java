package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.connect;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomEvents;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topic;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.RabbitProxies;
import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.rabbit.BridgeConnectionState;
import com.yris.cowatch.common.realtime.BridgeProbes.CountingCommandHandler;
import com.yris.cowatch.common.realtime.BridgeProbes.ProbedChatDelivery;
import com.yris.cowatch.presence.service.RoomEndedListener;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.PublisherCallbackChannelImpl;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 서버 하나가 꺼지는 동안의 브리지 — 연결을 나눠 닫는 동안에도 받고, 다 닫은 뒤에야 소비를 멈추며, 멈춘 뒤에도 종료 명령과 마지막 이벤트를 낸다. S1을 끄고 S2가
 * 낸다.
 */
class BridgeShutdownIntegrationTest {

  private static final int SUBSCRIBERS = 10;
  private static final int LATE_EVENTS = 500;

  /** 빈 소멸 중에 넣는 이벤트 수 — 연결 팩토리가 수명 정지에서 연결을 닫던 때 남던 창(15~20ms)으로는 다 나갈 수 없는 양이다. */
  private static final int DESTROY_EVENTS = 4000;

  private static ConfigurableApplicationContext s2;

  private final List<StompTestClient> clients = new ArrayList<>();

  @BeforeAll
  static void startOtherServer() {
    s2 = BridgeServers.start();
    awaitConnected(s2);
  }

  @AfterAll
  static void stopOtherServer() {
    s2.close();
    // 닫은 문맥을 정적 필드에 남기면 테스트 JVM이 끝날 때까지 힙에서 빠지지 않는다.
    s2 = null;
  }

  @BeforeEach
  @AfterEach
  void reset() {
    ShutdownProbes.reset();
    BridgeShutdownProbes.reset();
    clients.forEach(StompTestClient::close);
    clients.clear();
    s2.getBean(ProbedChatDelivery.class).reset();
    s2.getBean(CountingCommandHandler.class).reset();
  }

  private static boolean isLate(ProbedChatDelivery.Delivered delivered, String prefix) {
    return delivered.element().has("i")
        && delivered.element().get("i").asString().startsWith(prefix);
  }

  private static long nanosOf(String name) {
    return ShutdownProbes.EVENTS.stream()
        .filter(event -> event.name().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError(name + " 없음: " + ShutdownProbes.EVENTS))
        .nanos();
  }

  @Test
  @DisplayName(
      "끄는 동안 나눠 닫히기 전의 구독자는 다른 서버의 이벤트를 계속 받고, 소비는 나눠 닫기가 끝난 뒤에 멈추며, 멈춘 뒤 낸 종료 명령은 확인을 받고, "
          + "브리지 정지 뒤 이벤트 500건과 빈 소멸 중 이벤트 4,000건은 발행 대기열 비우기 한도 안에 모두 나가 다른 서버에 닿는다 — "
          + "빈 소멸 중에도 발행 연결은 연결돼 있고 종료 명령이 확인을 받으며, 발행 확인 처리 ERROR가 없다")
  void drainsFirstThenStopsConsumingAndKeepsPublishing() throws Exception {
    ConfigurableApplicationContext s1 =
        BridgeServers.start(
            new Class<?>[] {BridgeShutdownProbes.class},
            "yris.realtime.drain.duration=2s",
            "yris.realtime.max-connections-per-user=100",
            // 보는 것은 「연결 공장이 먼저 닫혀 잃지 않는다」이지 1초 처리량이 아니다 — 느린 러너에서도 한도 안에 들게 늘린다.
            "yris.bridge.shutdown.publish-drain=3s",
            "yris.bridge.control.confirm-timeout=1s");
    awaitConnected(s1);
    String room = createRoom(s1, U1);
    String ending = createRoom(s1);
    String endingAtDestroy = createRoom(s1);
    RoomBinding onS2 = s2.getBean(RoomBinding.class);
    onS2.acquire(room);
    onS2.acquire(ending);
    onS2.acquire(endingAtDestroy);
    ProbedChatDelivery delivery = s2.getBean(ProbedChatDelivery.class);
    delivery.mode = ProbedChatDelivery.Mode.RECORD;
    Instant now = Instant.now();
    RoomEndedEnvelope envelope =
        new RoomEndedEnvelope(EventEnvelope.newEventId(now), ending, now, "EMPTY_TIMEOUT");
    BridgeShutdownProbes.endRoom = ending;
    BridgeShutdownProbes.endEnvelope = envelope;
    BridgeShutdownProbes.lateRoom = room;
    BridgeShutdownProbes.lateEvents = LATE_EVENTS;
    RoomEndedEnvelope envelopeAtDestroy =
        new RoomEndedEnvelope(EventEnvelope.newEventId(now), endingAtDestroy, now, "EMPTY_TIMEOUT");
    BridgeShutdownProbes.destroyEndRoom = endingAtDestroy;
    BridgeShutdownProbes.destroyEndEnvelope = envelopeAtDestroy;
    BridgeShutdownProbes.destroyEvents = DESTROY_EVENTS;
    for (int i = 0; i < SUBSCRIBERS; i++) {
      StompTestClient client = connect(s1, U1);
      clients.add(client);
      client.subscribeConfirmed("room", topic(room, "room"));
    }
    MeterRegistry s1Meters = s1.getBean(MeterRegistry.class);
    Map<Integer, Long> publishedAt = new ConcurrentHashMap<>();
    AtomicBoolean ticking = new AtomicBoolean(true);
    CompletableFuture<Void> ticker =
        CompletableFuture.runAsync(
            () -> {
              RoomEventBus bus = s2.getBean(RoomEventBus.class);
              for (int n = 1; ticking.get(); n++) {
                publishedAt.put(n, System.nanoTime());
                bus.publish(room, "room", "tick", Map.of("n", n));
                try {
                  Thread.sleep(20);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                  return;
                }
              }
            });

    List<String> confirmErrors;
    try (CapturedLogs confirms = CapturedLogs.of(PublisherCallbackChannelImpl.class)) {
      Thread.sleep(300);
      s1.close();
      confirmErrors = confirms.errors();
    } finally {
      ticking.set(false);
      ticker.get();
      try {
        onS2.release(room);
        onS2.release(ending);
        onS2.release(endingAtDestroy);
      } finally {
        if (s1.isActive()) {
          s1.close();
        }
      }
    }

    long beforeBridge = nanosOf("before-bridge");
    long afterBridge = nanosOf("after-bridge");
    for (StompTestClient client : clients) {
      // 닫힘 코드(1012)는 연결 나눠 닫기 테스트가 본다 — 이 클라이언트는 받은 코드를 바꿔 알린다.
      client.closeStatus(Duration.ofSeconds(5));
      long closedAt = client.closedNanos();
      assertThat(closedAt).isLessThan(beforeBridge);
      int lastTick =
          roomEvents(client, room).stream()
              .mapToInt(body -> BridgeTestKit.JSON.readTree(body).get("payload").get("n").asInt())
              .max()
              .orElseThrow();
      // 닫히기 직전까지 받았다 — 마지막으로 받은 것이 닫히기 0.5초 안에 낸 것이다.
      assertThat((closedAt - publishedAt.get(lastTick)) / 1_000_000).isLessThanOrEqualTo(500);
    }
    assertThat(BridgeShutdownProbes.runningBeforeBridge).isTrue();
    assertThat(BridgeShutdownProbes.runningAfterBridge).isFalse();
    assertThat(BridgeShutdownProbes.endFailure).isNull();
    assertThat(BridgeShutdownProbes.publishAtDestroy)
        .isEqualTo(BridgeConnectionState.Publish.CONNECTED);
    assertThat(BridgeShutdownProbes.destroyEndFailure).isNull();
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(
            () ->
                s2.getBean(CountingCommandHandler.class)
                    .ends
                    .contains(ending + " " + envelope.eventId()));
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(
            () ->
                s2.getBean(CountingCommandHandler.class)
                    .ends
                    .contains(endingAtDestroy + " " + envelopeAtDestroy.eventId()));
    // 소멸 중 이벤트는 닫기가 끝나기 전에 브로커 확인까지 받고 나갔다 — 다른 서버 큐에서 꺼내 뿌리기를 기다린다.
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(
            () ->
                delivery.recorded.stream()
                        .filter(delivered -> isLate(delivered, "destroy-"))
                        .count()
                    == DESTROY_EVENTS);
    assertThat(delivery.recorded)
        .filteredOn(delivered -> isLate(delivered, "late-"))
        .extracting(delivered -> delivered.element().get("i").asString())
        .containsExactlyElementsOf(
            IntStream.rangeClosed(1, LATE_EVENTS).mapToObj(i -> "late-" + i).toList());
    assertThat(delivery.recorded)
        .filteredOn(delivered -> isLate(delivered, "destroy-"))
        .extracting(delivered -> delivered.element().get("i").asString())
        .containsExactlyElementsOf(
            IntStream.rangeClosed(1, DESTROY_EVENTS).mapToObj(i -> "destroy-" + i).toList());
    assertThat(confirmErrors).isEmpty();
    // 비우기 한도를 넘겨 남은 것은 stale로 세어진다.
    assertThat(s1Meters.find("yris.bridge.publish.failed").tag("reason", "stale").counter().count())
        .isZero();
    assertThat(
            s1Meters
                .find("yris.bridge.publish.failed")
                .tag("reason", "disconnected")
                .counter()
                .count())
        .isZero();
  }

  @Test
  @DisplayName(
      "브리지가 소비를 멈춘 뒤·접속 상태가 멈추기 전에 방이 끝나면, 접속 상태 단계의 종료 실행기가 낸 종료 명령이 브리지로 나가 다른 서버에서 집행된다 — "
          + "접속 상태는 브리지 뒤에 멈춘다")
  void closesRoomBetweenBridgeAndPresenceStop() throws Exception {
    ConfigurableApplicationContext s1 =
        BridgeServers.start(
            new Class<?>[] {BridgeShutdownProbes.class}, "yris.realtime.drain.duration=1s");
    awaitConnected(s1);
    String ending = createRoom(s1, U2);
    StompTestClient onS2 = connect(s2, U2);
    clients.add(onS2);
    onS2.subscribeConfirmed("room", topic(ending, "room"));
    BridgeShutdownProbes.lifecycleEndRoom = ending;

    // 종료 명령 발행이 실패하면 리스너가 ERROR room.close.publish.failed를 남긴다 — 레지스트리는 닫히는 중이라 지표로는 보지 않는다.
    List<String> listenerErrors;
    try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
      try {
        s1.close();
      } finally {
        if (s1.isActive()) {
          s1.close();
        }
      }
      listenerErrors = logs.errors();
    }

    assertThat(BridgeShutdownProbes.lifecycleEndFailure).isNull();
    assertThat(BridgeShutdownProbes.runningAfterBridge).isFalse();
    assertThat(BridgeShutdownProbes.presenceRunningAfterBridge).isTrue();
    assertThat(BridgeShutdownProbes.presenceRunningAfterPresence).isFalse();
    assertThat(nanosOf("after-bridge")).isLessThan(nanosOf("after-presence"));
    onS2.await(f -> f.is("MESSAGE") && f.body().contains("room.ended"));
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(
            () ->
                s2.getBean(CountingCommandHandler.class).ends.stream()
                    .anyMatch(end -> end.startsWith(ending + " ")));
    assertThat(listenerErrors).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"events", "end"})
  @DisplayName(
      "브로커 확인이 늦게 오는 채로 끄면, 빈 소멸 중 낸 이벤트·종료 명령의 확인이 다 온 뒤에 연결 팩토리가 확인 처리 실행기를 닫아 발행 확인 처리 ERROR가 없다"
          + " — 종료 명령은 확인 마감(150ms)을 넘겨 늦게 확인된다")
  void closesFactoryOnlyAfterLateConfirms(String sent) throws Exception {
    ConfigurableApplicationContext s1 =
        BridgeServers.startThroughProxies(new Class<?>[] {BridgeShutdownProbes.class});
    List<CapturedLogs.Event> brokerErrors;
    try {
      awaitConnected(s1);
      String room = createRoom(s1);
      if (sent.equals("events")) {
        BridgeShutdownProbes.lateRoom = room;
        BridgeShutdownProbes.destroyEvents = 200;
      } else {
        Instant now = Instant.now();
        BridgeShutdownProbes.destroyEndRoom = room;
        BridgeShutdownProbes.destroyEndEnvelope =
            new RoomEndedEnvelope(EventEnvelope.newEventId(now), room, now, "EMPTY_TIMEOUT");
      }
      RabbitProxies.delayResponses(RabbitProxies.Link.PUBLISH, 200);
      try (CapturedLogs logs = CapturedLogs.root()) {
        s1.close();
        brokerErrors =
            logs.events().stream()
                .filter(event -> event.level().equals("ERROR"))
                .filter(
                    event ->
                        event.loggerName().startsWith("org.springframework.amqp")
                            || event.loggerName().startsWith("com.rabbitmq"))
                .toList();
      }
    } finally {
      RabbitProxies.restore(RabbitProxies.Link.PUBLISH);
      RabbitProxies.restore(RabbitProxies.Link.CONSUME);
      if (s1.isActive()) {
        s1.close();
      }
    }

    assertThat(BridgeShutdownProbes.publishAtDestroy)
        .isEqualTo(BridgeConnectionState.Publish.CONNECTED);
    assertThat(brokerErrors).isEmpty();
  }

  @ParameterizedTest(name = "브로커 {0}, 방 {1}개")
  @CsvSource({"delayed,0", "silent,0", "delayed,1", "silent,1", "delayed,8", "silent,8"})
  @DisplayName(
      "브로커가 응답을 9초씩 늦게 주거나 아예 주지 않는 채로 끄면, 방 바인딩 풀기가 진행 중이어도 바인딩 스레드가 새 연결을 열지 않고 전체 종료가 몇 초 안에 끝난다")
  void shutsDownQuicklyWithSlowBroker(String broker, int rooms) throws Exception {
    ConfigurableApplicationContext s1 = BridgeServers.startThroughProxies();
    long took;
    List<CapturedLogs.Event> opened;
    try {
      awaitConnected(s1);
      // 방마다 사용자 한 명이 접속·구독해 바인딩을 걸어 둔다(연결당 방 수 상한이 있어 연결을 나눈다) — 끄는 동안 구독이 거둬지며 바인딩 풀기가
      // 느린 브로커에서 바인딩 스레드를 붙잡는다.
      for (int i = 0; i < rooms; i++) {
        UUID user = UUID.randomUUID();
        StompTestClient client = connect(s1, user);
        clients.add(client);
        BridgeTestKit.subscribeRoom(client, createRoom(s1, user));
      }
      for (RabbitProxies.Link link : RabbitProxies.Link.values()) {
        if (broker.equals("delayed")) {
          RabbitProxies.delayResponses(link, 9000);
        } else {
          RabbitProxies.swallow(link);
        }
      }
      try (CapturedLogs logs = CapturedLogs.of(CachingConnectionFactory.class)) {
        long started = System.nanoTime();
        s1.close();
        took = (System.nanoTime() - started) / 1_000_000;
        opened =
            logs.events().stream()
                .filter(
                    event ->
                        event.message().startsWith("Attempting to connect")
                            || event.message().startsWith("Created new connection"))
                .toList();
      }
    } finally {
      RabbitProxies.restore(RabbitProxies.Link.PUBLISH);
      RabbitProxies.restore(RabbitProxies.Link.CONSUME);
      if (s1.isActive()) {
        s1.close();
      }
    }

    assertThat(opened).extracting(CapturedLogs.Event::threadName).isEmpty();
    assertThat(took).isLessThan(10_000L);
  }
}
