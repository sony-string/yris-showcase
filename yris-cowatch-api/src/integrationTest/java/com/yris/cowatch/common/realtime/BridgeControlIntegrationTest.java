package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.QUIET;
import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.connect;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomEvents;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomKeys;
import static com.yris.cowatch.common.realtime.BridgeTestKit.subscribeRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.timerCount;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topic;
import static com.yris.cowatch.common.realtime.StompTestClient.roomNotice;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.SessionControl;
import com.yris.cowatch.common.event.rabbit.RabbitControlPublisher;
import com.yris.cowatch.common.event.rabbit.RabbitRoomBinding;
import com.yris.cowatch.common.realtime.BridgeProbes.CountingCommandHandler;
import com.yris.cowatch.common.realtime.BridgeProbes.ProbedChatDelivery;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 강퇴 회수와 방 종료가 브로커를 거쳐 다른 서버에서 집행되는가 — 서버 두 대(S1·S2).
 *
 * <p>회수는 구독 회수 요청({@code SessionControl.revoke})으로, 종료는 제어 발행({@code publishEnd})을 직접 불러 낸다.
 */
class BridgeControlIntegrationTest {

  private static ConfigurableApplicationContext s1;
  private static ConfigurableApplicationContext s2;

  private final List<StompTestClient> clients = new ArrayList<>();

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
    clients.forEach(StompTestClient::close);
    clients.clear();
    for (ConfigurableApplicationContext server : List.of(s1, s2)) {
      server.getBean(ProbedChatDelivery.class).reset();
      server.getBean(CountingCommandHandler.class).reset();
    }
  }

  private StompTestClient subscribed(
      ConfigurableApplicationContext server, UUID user, String... rooms) throws Exception {
    StompTestClient client = connect(server, user);
    clients.add(client);
    for (String room : rooms) {
      subscribeRoom(client, room);
    }
    return client;
  }

  private static RoomEndedEnvelope ended(String room) {
    Instant now = Instant.now();
    return new RoomEndedEnvelope(EventEnvelope.newEventId(now), room, now, "EMPTY_TIMEOUT");
  }

  private static List<String> endedEventIds(StompTestClient client, String room) {
    return roomEvents(client, room).stream()
        .map(BridgeTestKit.JSON::readTree)
        .filter(envelope -> "room.ended".equals(envelope.get("type").asString()))
        .map(envelope -> envelope.get("eventId").asString())
        .toList();
  }

  @Test
  @DisplayName(
      "S1에서 회수하면 브로커 확인(ack)을 받고(로컬 회수 포함 500ms 안), S2가 1초 안에 그 사용자의 그 방 "
          + "구독만 거두고 you-were-kicked를 한 번 보낸다 — 다른 방 구독과 연결은 남는다")
  void revokesOnOtherServer() throws Exception {
    String r1 = createRoom(s1, U3);
    String r2 = createRoom(s1, U3);
    StompTestClient onS1 = subscribed(s1, U3, r1, r2);
    StompTestClient onS2 = subscribed(s2, U3, r1, r2);

    long started = System.nanoTime();
    s1.getBean(SessionControl.class).revoke(r1, U3);
    long confirmedAfter = (System.nanoTime() - started) / 1_000_000;

    onS2.await(roomNotice("you-were-kicked"), Duration.ofSeconds(1));
    long executedAfter = (System.nanoTime() - started) / 1_000_000;
    // 반환까지는 확인 대기(상한 150ms)에 앞선 로컬 회수(Redis 스크립트)가 더해진다 — 확인 자체는 ack 타이머로 본다.
    assertThat(confirmedAfter).isLessThanOrEqualTo(500);
    assertThat(executedAfter).isLessThanOrEqualTo(1000);
    assertThat(timerCount(s1, "yris.bridge.control.confirm", "kind", "revoke", "result", "ack"))
        .isGreaterThanOrEqualTo(1);
    Awaitility.await()
        .atMost(Duration.ofSeconds(2))
        .until(() -> s2.getBean(LocalSessionRegistry.class).connectionsInRoom(r1).isEmpty());
    assertThat(s1.getBean(LocalSessionRegistry.class).connectionsInRoom(r1)).isEmpty();

    s1.getBean(RoomEventBus.class).publish(r1, "room", "after-revoke", Map.of());
    s1.getBean(RoomEventBus.class).publish(r2, "room", "other-room", Map.of());
    onS1.await(f -> f.is("MESSAGE") && f.body().contains("other-room"));
    onS2.await(f -> f.is("MESSAGE") && f.body().contains("other-room"));
    Thread.sleep(QUIET.toMillis());
    for (StompTestClient client : List.of(onS1, onS2)) {
      assertThat(client.count(roomNotice("you-were-kicked"))).isEqualTo(1);
      assertThat(roomEvents(client, r1)).isEmpty();
      assertThat(roomEvents(client, r2)).hasSize(1);
      assertThat(client.isOpen()).isTrue();
    }
  }

  @Test
  @DisplayName(
      "회수를 낸 서버는 되받은 자기 명령을 집행하지 않고, 다른 서버만 한 번 집행한다 — 낸 서버에 그 방 다른 구독자가 남아 바인딩이 유지돼도(자기 명령을 되받아도) 같다")
  void skipsOwnRevokeOnOriginServer() throws Exception {
    String room = createRoom(s1, U1, U2, U3);
    StompTestClient kicked = subscribed(s1, U3, room);
    // 로컬 회수가 U3 구독을 거둬도 U1이 남아 S1의 방 바인딩이 풀리지 않는다 — S1이 자기 회수 명령을 되받는다.
    StompTestClient stays = subscribed(s1, U1, room);
    subscribed(s2, U2, room);
    CountingCommandHandler onOrigin = s1.getBean(CountingCommandHandler.class);
    CountingCommandHandler onOther = s2.getBean(CountingCommandHandler.class);

    s1.getBean(SessionControl.class).revoke(room, U3);

    Awaitility.await().atMost(Duration.ofSeconds(2)).until(() -> onOther.revokes.size() == 1);
    Thread.sleep(QUIET.toMillis());
    assertThat(s1.getBean(RabbitRoomBinding.class).confirmed(room)).isTrue();
    // 낸 서버의 한 번은 발행 전의 로컬 집행이다.
    assertThat(onOrigin.revokes).containsExactly(room + " " + U3);
    assertThat(onOther.revokes).containsExactly(room + " " + U3);
    assertThat(kicked.count(roomNotice("you-were-kicked"))).isEqualTo(1);
    assertThat(stays.count(roomNotice("you-were-kicked"))).isZero();
  }

  @Test
  @DisplayName(
      "S1에서 종료를 내면 두 서버의 그 방 구독자가 같은 eventId의 room.ended를 한 번씩 받고, 그 뒤 그 방 구독이 전부 거둬져 참조 0·바인딩 해제다 — 다른 방 구독은 남는다")
  void endsRoomOnBothServers() throws Exception {
    String r1 = createRoom(s1, U1, U2, U3);
    String r2 = createRoom(s1, U3);
    StompTestClient u1 = subscribed(s1, U1, r1);
    StompTestClient u2 = subscribed(s2, U2, r1);
    StompTestClient u3 = subscribed(s2, U3, r1, r2);
    RoomEndedEnvelope envelope = ended(r1);

    s1.getBean(ControlPublisher.class).publishEnd(r1, envelope);

    for (StompTestClient client : List.of(u1, u2, u3)) {
      client.await(f -> f.is("MESSAGE") && f.body().contains("room.ended"));
    }
    for (ConfigurableApplicationContext server : List.of(s1, s2)) {
      Awaitility.await()
          .atMost(Duration.ofSeconds(3))
          .until(
              () ->
                  server.getBean(LocalSessionRegistry.class).connectionsInRoom(r1).isEmpty()
                      && !server.getBean(RabbitRoomBinding.class).tracked(r1));
      assertThat(server.getBean(RabbitRoomBinding.class).references(r1)).isZero();
      assertThat(roomKeys(server, r1)).isEmpty();
    }

    s1.getBean(RoomEventBus.class).publish(r1, "room", "after-end", Map.of());
    s1.getBean(RoomEventBus.class).publish(r2, "room", "other-room", Map.of());
    u3.await(f -> f.is("MESSAGE") && f.body().contains("other-room"));
    Thread.sleep(QUIET.toMillis());
    for (StompTestClient client : List.of(u1, u2, u3)) {
      assertThat(endedEventIds(client, r1)).containsExactly(envelope.eventId());
      assertThat(roomEvents(client, r1)).hasSize(1);
      assertThat(client.isOpen()).isTrue();
    }
    assertThat(roomEvents(u3, r2)).hasSize(1);
    assertThat(s2.getBean(RabbitRoomBinding.class).references(r2)).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "S1에서 방을 끝내면(방 수명의 종료) 종료 사건 리스너가 만든 봉투가 브리지로 나가, 두 서버의 그 방 구독자가 같은 eventId의 room.ended를 "
          + "한 번씩 받고 두 서버 모두 그 방 구독·바인딩이 풀린다 — 다른 방 구독은 남는다")
  void roomEndReachesBothServersThroughListener() throws Exception {
    assertThat(s1.getBean(ControlPublisher.class)).isInstanceOf(RabbitControlPublisher.class);
    String r1 = createRoom(s1, U1, U2, U3);
    String r2 = createRoom(s1, U3);
    StompTestClient u1 = subscribed(s1, U1, r1);
    StompTestClient u2 = subscribed(s2, U2, r1);
    StompTestClient u3 = subscribed(s2, U3, r1, r2);
    long acksBefore = timerCount(s1, "yris.bridge.control.confirm", "kind", "end", "result", "ack");

    s1.getBean(RoomLifecycle.class).end(r1, "EMPTY_TIMEOUT");

    for (StompTestClient client : List.of(u1, u2, u3)) {
      client.await(f -> f.is("MESSAGE") && f.body().contains("room.ended"));
    }
    for (ConfigurableApplicationContext server : List.of(s1, s2)) {
      Awaitility.await()
          .atMost(Duration.ofSeconds(3))
          .until(
              () ->
                  server.getBean(LocalSessionRegistry.class).connectionsInRoom(r1).isEmpty()
                      && !server.getBean(RabbitRoomBinding.class).tracked(r1));
      assertThat(roomKeys(server, r1)).isEmpty();
    }
    s1.getBean(RoomEventBus.class).publish(r2, "room", "other-room", Map.of());
    u3.await(f -> f.is("MESSAGE") && f.body().contains("other-room"));
    Thread.sleep(QUIET.toMillis());
    List<String> eventIds = endedEventIds(u1, r1);
    assertThat(eventIds).hasSize(1);
    for (StompTestClient client : List.of(u2, u3)) {
      assertThat(endedEventIds(client, r1)).isEqualTo(eventIds);
      assertThat(client.isOpen()).isTrue();
    }
    assertThat(s1.getBean(CountingCommandHandler.class).ends)
        .containsExactly(r1 + " " + eventIds.getFirst());
    assertThat(s2.getBean(CountingCommandHandler.class).ends)
        .containsExactly(r1 + " " + eventIds.getFirst());
    assertThat(timerCount(s1, "yris.bridge.control.confirm", "kind", "end", "result", "ack"))
        .isEqualTo(acksBefore + 1);
    assertThat(roomEvents(u3, r2)).hasSize(1);
  }

  @Test
  @DisplayName("종료를 내는 동안 같은 방 이벤트 50건이 이어져도, 세션마다 room.ended는 반드시 오고 그 뒤로 그 방 프레임이 없다")
  void nothingFollowsRoomEnded() throws Exception {
    String room = createRoom(s1, U1, U2, U3);
    List<StompTestClient> subscribers =
        List.of(subscribed(s1, U1, room), subscribed(s2, U2, room), subscribed(s2, U3, room));
    RoomEventBus bus = s1.getBean(RoomEventBus.class);

    CompletableFuture<Void> publishing =
        CompletableFuture.runAsync(
            () -> {
              for (int i = 1; i <= 50; i++) {
                bus.publish(room, "room", "burst-" + i, Map.of("n", i));
                try {
                  Thread.sleep(2);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                  return;
                }
              }
            });
    Thread.sleep(30);
    s1.getBean(ControlPublisher.class).publishEnd(room, ended(room));
    publishing.get();

    for (StompTestClient client : subscribers) {
      client.await(f -> f.is("MESSAGE") && f.body().contains("room.ended"));
    }
    Thread.sleep(QUIET.toMillis());
    for (StompTestClient client : subscribers) {
      List<String> frames = roomEvents(client, room);
      assertThat(frames).isNotEmpty();
      assertThat(frames.getLast()).contains("room.ended");
      assertThat(frames.stream().filter(body -> body.contains("room.ended"))).hasSize(1);
      assertThat(client.messages(topic(room, "sync"))).isEmpty();
    }
  }

  @Test
  @DisplayName(
      "종료 집행이 한 연결의 구독 거두기에서 0.8초 붙잡혀도, 그 사이 이어지는 방·채팅 이벤트는 세션마다 room.ended 뒤에 하나도 오지 않는다"
          + " — 채팅 묶음에 쌓여 있던 것은 알림 전에 나간다")
  void nothingFollowsRoomEndedWhileDetachIsHeld() throws Exception {
    String room = createRoom(s1, U1, U2, U3);
    String other = createRoom(s1, U2);
    StompTestClient u2 = subscribed(s2, U2, room);
    List<StompTestClient> subscribers =
        List.of(subscribed(s1, U1, room), u2, subscribed(s2, U3, room));
    BridgeProbes.HookedBindingChannel bindings =
        s2.getBean(BridgeProbes.HookedBindingChannel.class);
    RoomEventBus bus = s1.getBean(RoomEventBus.class);
    AtomicBoolean publishing = new AtomicBoolean(true);
    CompletableFuture<Void> events =
        CompletableFuture.runAsync(
            () -> {
              for (int i = 1; publishing.get(); i++) {
                bus.publish(room, "room", "burst-" + i, Map.of("n", i));
                bus.publish(room, "chat", "chat.message", Map.of("n", i));
                LockSupport.parkNanos(Duration.ofMillis(5).toNanos());
              }
            });
    try {
      Thread.sleep(300);
      // U2가 다른 방을 구독하면 S2 수신 스레드가 U2 연결 잠금을 쥔 채 바인드를 0.8초 기다린다 — 종료 집행의 U2 구독 거두기가 그만큼 밀린다.
      bindings.beforeBind.put(
          other, roomId -> LockSupport.parkNanos(Duration.ofMillis(800).toNanos()));
      u2.subscribe("other-room", topic(other, "room"), "r-other");
      Thread.sleep(100);
      s1.getBean(ControlPublisher.class).publishEnd(room, ended(room));
      for (StompTestClient client : subscribers) {
        client.await(f -> f.is("MESSAGE") && f.body().contains("room.ended"));
      }
      u2.awaitReceipt("r-other");
    } finally {
      publishing.set(false);
      events.get();
      bindings.beforeBind.remove(other);
    }
    Thread.sleep(QUIET.toMillis());

    String roomTopics = "/topic/rooms/" + room + "/";
    assertThat(u2.messages(topic(room, "chat"))).isNotEmpty();
    for (StompTestClient client : subscribers) {
      List<StompTestClient.Frame> frames = new ArrayList<>(client.frames);
      int endedAt = -1;
      for (int i = 0; i < frames.size(); i++) {
        if (frames.get(i).is("MESSAGE") && frames.get(i).body().contains("room.ended")) {
          endedAt = i;
          break;
        }
      }
      assertThat(frames.subList(endedAt + 1, frames.size()))
          .filteredOn(
              frame ->
                  frame.is("MESSAGE")
                      && frame.header("destination") != null
                      && frame.header("destination").startsWith(roomTopics))
          .isEmpty();
    }
  }

  @Test
  @DisplayName(
      "제어 소비가 멈춘 동안 낸 종료는 낸 서버에서도 집행되지 않고(로컬 선집행 없음), 소비를 다시 켜면 room.ended가 한 번 가고 구독이 거둬진다")
  void endIsExecutedOnlyThroughBroker() throws Exception {
    String room = createRoom(s1, U1);
    StompTestClient u1 = subscribed(s1, U1, room);
    SimpleMessageListenerContainer control =
        s1.getBean("bridgeControlContainer", SimpleMessageListenerContainer.class);

    control.stop();
    try {
      s1.getBean(ControlPublisher.class).publishEnd(room, ended(room));
      Thread.sleep(1000);
      assertThat(roomEvents(u1, room)).isEmpty();
      assertThat(s1.getBean(LocalSessionRegistry.class).connectionsInRoom(room)).hasSize(1);
    } finally {
      control.start();
    }

    u1.await(f -> f.is("MESSAGE") && f.body().contains("room.ended"));
    Awaitility.await()
        .atMost(Duration.ofSeconds(3))
        .until(() -> s1.getBean(LocalSessionRegistry.class).connectionsInRoom(room).isEmpty());
    Thread.sleep(QUIET.toMillis());
    assertThat(roomEvents(u1, room)).hasSize(1);
  }

  @Test
  @DisplayName("같은 종료 봉투를 두 번 내도 세션마다 room.ended는 한 번이고 예외가 없다")
  void duplicateEndIsHarmless() throws Exception {
    String room = createRoom(s1, U1, U2);
    StompTestClient u1 = subscribed(s1, U1, room);
    StompTestClient u2 = subscribed(s2, U2, room);
    RoomEndedEnvelope envelope = ended(room);
    ControlPublisher publisher = s1.getBean(ControlPublisher.class);

    assertThatCode(
            () -> {
              publisher.publishEnd(room, envelope);
              publisher.publishEnd(room, envelope);
            })
        .doesNotThrowAnyException();

    for (StompTestClient client : List.of(u1, u2)) {
      client.await(f -> f.is("MESSAGE") && f.body().contains("room.ended"));
    }
    Thread.sleep(QUIET.toMillis());
    for (StompTestClient client : List.of(u1, u2)) {
      assertThat(endedEventIds(client, room)).containsExactly(envelope.eventId());
    }
  }

  @Test
  @DisplayName(
      "제어 큐에는 길이·수명 제한이 없다 — S2의 제어 소비가 멈춘 10초 동안 고르게 낸 회수 6,000건이 소비를 다시 켜면 전부 집행된다(가장 오래된 것은 10초를 넘겼다)")
  void controlQueueKeepsEveryCommand() throws Exception {
    String room = createRoom(s1);
    RoomBinding binding = s2.getBean(RoomBinding.class);
    binding.acquire(room);
    SimpleMessageListenerContainer control =
        s2.getBean("bridgeControlContainer", SimpleMessageListenerContainer.class);
    CountingCommandHandler handler = s2.getBean(CountingCommandHandler.class);
    ControlPublisher publisher = s1.getBean(ControlPublisher.class);

    try {
      control.stop();
      try {
        // 10초에 고르게 나눠 낸다 — 실시간 큐 같은 수명(5초)이 붙어 있으면 앞의 절반이 버려진다.
        long started = System.nanoTime();
        long spread = Duration.ofSeconds(10).toNanos();
        for (int i = 0; i < 6000; i++) {
          LockSupport.parkNanos(started + spread * i / 6000 - System.nanoTime());
          publisher.publishRevoke(room, UUID.randomUUID());
        }
        LockSupport.parkNanos(started + spread - System.nanoTime());
        assertThat(handler.revokes).isEmpty();
      } finally {
        control.start();
      }

      Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> handler.revokes.size() == 6000);
    } finally {
      binding.release(room);
    }
  }

  @Test
  @DisplayName("실시간 큐에 4,000건이 밀려 있어도(건당 1ms 전달) 그 사이 낸 회수는 1초 안에 집행된다")
  void controlIsNotStuckBehindRealtimeBacklog() throws Exception {
    String room = createRoom(s1);
    RoomBinding binding = s2.getBean(RoomBinding.class);
    binding.acquire(room);
    ProbedChatDelivery delivery = s2.getBean(ProbedChatDelivery.class);
    delivery.mode = ProbedChatDelivery.Mode.SLOW;
    CountingCommandHandler handler = s2.getBean(CountingCommandHandler.class);
    RoomEventBus bus = s1.getBean(RoomEventBus.class);

    try {
      for (int i = 0; i < 4000; i++) {
        bus.publish(room, "chat", "chat.message", Map.of("i", "m_" + i));
      }
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> delivery.calls.get() > 100);

      long started = System.nanoTime();
      s1.getBean(ControlPublisher.class).publishRevoke(room, U3);
      Awaitility.await().atMost(Duration.ofSeconds(1)).until(() -> !handler.revokes.isEmpty());
      long executedAfter = (handler.revokeNanos.getFirst() - started) / 1_000_000;

      assertThat(executedAfter).isLessThanOrEqualTo(1000);
      assertThat(delivery.calls.get()).isLessThan(4000);
    } finally {
      delivery.mode = ProbedChatDelivery.Mode.RECORD;
      Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> delivery.calls.get() >= 4000);
      binding.release(room);
    }
  }
}
