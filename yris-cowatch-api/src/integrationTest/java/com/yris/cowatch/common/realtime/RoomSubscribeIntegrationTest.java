package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.StompTestClient.errorOfType;
import static com.yris.cowatch.common.realtime.StompTestClient.receipt;
import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** 방 구독·해제·전송 판정 — 목적지 셋이 한 짝, 방 수 상한, 개인 큐, 첫 확인 실패, 목적지 규칙, 바인딩 미확인, 예약 목적지, 구독 안 한 방 SEND. */
class RoomSubscribeIntegrationTest extends RealtimeTestSupport {

  private static final List<String> DOMAINS = List.of("room", "sync", "chat");

  /** 한 방의 목적지 셋을 구독 id {@code <prefix>-<도메인>}으로 구독하고 RECEIPT를 기다린다. */
  private static void subscribeRoom(StompTestClient client, String roomId, String prefix)
      throws Exception {
    for (String domain : DOMAINS) {
      client.subscribeConfirmed(prefix + "-" + domain, topic(roomId, domain));
    }
  }

  private static JsonNode errorBody(StompTestClient client, String type) throws Exception {
    return json(client.await(errorOfType(type)).body());
  }

  @Test
  @DisplayName(
      "다섯 방을 구독한 연결의 여섯째 방 SUBSCRIBE는 connection-room-limit-reached(409)로 거절하고 RECEIPT가 없으며 "
          + "다섯 방 수신은 이어진다. 한 방의 목적지 셋을 풀면 같은 요청이 RECEIPT를 받는다")
  void rejectsSixthRoom() throws Exception {
    List<String> rooms = new ArrayList<>(List.of(R1));
    for (int i = 0; i < 4; i++) {
      rooms.add(createRoomWithU1U2());
    }
    String sixth = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    for (int i = 0; i < rooms.size(); i++) {
      subscribeRoom(u1, rooms.get(i), "room" + i);
    }

    u1.subscribe("sixth", topic(sixth, "room"), "r-6");

    JsonNode error = errorBody(u1, "connection-room-limit-reached");
    assertThat(error.get("status").asInt()).isEqualTo(409);
    assertThat(error.get("destination").asString()).isEqualTo(topic(sixth, "room"));
    Thread.sleep(QUIET.toMillis());
    assertThat(u1.count(receipt("r-6"))).isZero();
    assertThat(u1.isOpen()).isTrue();
    for (String room : rooms) {
      roomEvents.publish(room, "room", "room.viewer-count", Map.of("count", 1));
      u1.await(f -> f.is("MESSAGE") && topic(room, "room").equals(f.header("destination")));
    }
    for (String domain : DOMAINS) {
      u1.unsubscribe("room3-" + domain);
    }
    u1.subscribe("sixth", topic(sixth, "room"), "r-7");
    u1.awaitReceipt("r-7");
  }

  @Test
  @DisplayName("한 방의 room·sync·chat을 차례로 구독하면 참여 검사는 첫 목적지의 확인·재확인 2회, 구독 훅·바인딩은 1회, RECEIPT는 3회다")
  void pairsThreeDestinations() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u1 = connected(U1);
    int before = rooms.requireMemberCalls.get();

    subscribeRoom(u1, room, "a");

    assertThat(rooms.requireMemberCalls.get() - before).isEqualTo(2);
    assertThat(lifecycle.count("subscribed")).isEqualTo(1);
    assertThat(binding.acquired(room)).isEqualTo(1);
    assertThat(u1.count(f -> f.is("RECEIPT"))).isEqualTo(3);
  }

  @Test
  @DisplayName("RECEIPT를 받자마자 다른 스레드가 채팅 토픽에 발행해도 100번 모두 그 구독으로 받고, RECEIPT는 구독마다 한 번이다")
  void deliversRightAfterReceipt() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = connected(U2);
    try (ExecutorService publisher = Executors.newSingleThreadExecutor()) {
      for (int i = 0; i < 100; i++) {
        String subscriptionId = "chat-" + i;
        String marker = "\"marker\":" + i + "}";
        int round = i;
        u2.subscribe(subscriptionId, topic(room, "chat"), "r-" + i);
        u2.awaitReceipt("r-" + i);

        publisher
            .submit(
                () ->
                    messaging.convertAndSend(topic(room, "chat"), (Object) Map.of("marker", round)))
            .get();

        u2.await(
            f ->
                f.is("MESSAGE")
                    && subscriptionId.equals(f.header("subscription"))
                    && f.body().endsWith(marker));
        u2.unsubscribe(subscriptionId);
        // 한 바퀴에 프레임 둘 — 수신 속도 한도 안에 머물게 쉰다.
        Thread.sleep(120);
      }
    }
    for (int i = 0; i < 100; i++) {
      assertThat(u2.count(receipt("r-" + i))).as("r-" + i).isEqualTo(1);
    }
  }

  @Test
  @DisplayName("개인 큐 errors·room 구독은 각각 RECEIPT를 받고, 이어진 거부 통지는 errors로 온다")
  void subscribesUserQueues() throws Exception {
    StompTestClient u1 = connected(U1);

    u1.subscribe("errors", Destinations.USER_ERRORS, "r-0");
    u1.subscribe("notices", Destinations.USER_ROOM, "r-00");
    u1.awaitReceipt("r-0");
    u1.awaitReceipt("r-00");
    u1.sendTo("/topic/foo", "q-1", "{}");

    assertThat(errorBody(u1, "invalid-destination").get("requestId").asString()).isEqualTo("q-1");
  }

  static Stream<Arguments> firstCheckFailures() {
    return Stream.of(
        Arguments.of("강퇴자", U4, R1, "kicked", 403),
        Arguments.of("비참여", U1, R2, "not-a-member", 403),
        Arguments.of("종료", U1, R3, "room-ended", 409),
        Arguments.of("없는 방", U1, "r_0000000000007000800000000000ffff", "room-not-found", 404));
  }

  @ParameterizedTest(name = "{0}이면 {3}({4})")
  @MethodSource("firstCheckFailures")
  @DisplayName("첫 참여 검사에 걸린 구독은 그 오류로 통지하고 연결을 남기며, 훅·재시도 대기가 없다")
  void rejectsOnFirstCheck(String label, UUID user, String roomId, String type, int status)
      throws Exception {
    StompTestClient client = ready(user);

    client.subscribe("r", topic(roomId, "room"), "r-1");

    JsonNode error = errorBody(client, type);
    assertThat(error.get("status").asInt()).isEqualTo(status);
    assertThat(error.get("destination").asString()).isEqualTo(topic(roomId, "room"));
    Thread.sleep(QUIET.toMillis());
    assertThat(client.isOpen()).isTrue();
    assertThat(client.count(receipt("r-1"))).isZero();
    assertThat(lifecycle.calls).isEmpty();
    assertThat(meters.get("yris.realtime.subscribe.retry.pending").gauge().value()).isZero();
  }

  static Stream<Arguments> invalidFrames() {
    return Stream.of(
        Arguments.of("SUBSCRIBE", "/topic/rooms/" + R1 + "/other"),
        Arguments.of("SUBSCRIBE", "/topic/foo"),
        Arguments.of("SUBSCRIBE", "/user/queue/other"),
        Arguments.of("SUBSCRIBE", "/topic/rooms/r_XYZ/room"),
        Arguments.of("SEND", "/topic/rooms/" + R1 + "/chat"),
        Arguments.of("SEND", "/queue/x"),
        Arguments.of("ACK", null));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("invalidFrames")
  @DisplayName("규칙 밖 목적지 SUBSCRIBE·SEND와 ACK는 invalid-destination으로 통지하고 핸들러에 닿지 않으며 연결은 남는다")
  void rejectsInvalidDestination(String command, String destination) throws Exception {
    StompTestClient u1 = ready(U1);

    try (HandlerLog log = recordHandling()) {
      if (command.equals("SUBSCRIBE")) {
        u1.subscribe("bad", destination, null);
      } else if (command.equals("SEND")) {
        u1.sendTo(destination, "bad-1", "{}");
      } else {
        u1.send("ACK", Map.of("id", "m-1"), null);
      }

      JsonNode error = errorBody(u1, "invalid-destination");
      if (destination == null) {
        assertThat(error.get("destination").isNull()).isTrue();
        assertThat(log.handled).noneMatch(line -> line.contains(" OTHER "));
      } else {
        assertThat(error.get("destination").asString()).isEqualTo(destination);
        assertThat(log.reached(destination)).isZero();
      }
    }
    assertThat(u1.isOpen()).isTrue();
  }

  @Test
  @DisplayName("남의 세션 개인 큐(/queue/room-user{세션})를 직접 구독하면 invalid-destination이고 그 세션 알림을 받지 않는다")
  void rejectsOtherSessionQueue() throws Exception {
    StompTestClient owner = ready(U2);
    String ownerQueue = "/queue/room-user" + connectionIdOf(U2);
    StompTestClient intruder = ready(U1);

    intruder.subscribe("steal", ownerQueue, null);
    intruder.await(errorOfType("invalid-destination"));
    owner.sendTo("/topic/foo", "own-1", "{}");

    owner.await(errorOfType("invalid-destination"));
    Thread.sleep(QUIET.toMillis());
    assertThat(intruder.count(f -> "steal".equals(f.header("subscription")))).isZero();
    assertThat(brokerSubscribers(ownerQueue)).doesNotContainKey(connectionIdOf(U1));
  }

  @Test
  @DisplayName("바인딩이 미확인을 돌려줘도 구독 훅을 부르고 RECEIPT를 보내며 연결을 남기고, binding.unconfirmed를 센다")
  void acceptsUnconfirmedBinding() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u1 = connected(U1);
    double before = counter("yris.realtime.binding.unconfirmed");
    binding.onAcquire.add(() -> BindStatus.UNCONFIRMED);

    u1.subscribeConfirmed("room", topic(room, "room"));

    assertThat(lifecycle.count("subscribed")).isEqualTo(1);
    assertThat(u1.isOpen()).isTrue();
    assertThat(counter("yris.realtime.binding.unconfirmed")).isEqualTo(before + 1);
  }

  @Test
  @DisplayName("목적지 셋 중 room·sync만 풀면 훅이 없고, 마지막 chat을 풀면 해제 훅·release가 한 번이며, 모르는 구독 id는 무동작·무통지다")
  void releasesOnLastDestination() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    subscribeRoom(u1, room, "a");

    u1.unsubscribe("a-room");
    u1.unsubscribe("a-sync");
    fence(u1, "fence-1");
    assertThat(lifecycle.count("released")).isZero();
    assertThat(binding.released(room)).isZero();

    u1.unsubscribe("a-chat");
    fence(u1, "fence-2");
    assertThat(lifecycle.count("released")).isEqualTo(1);
    assertThat(binding.released(room)).isEqualTo(1);

    u1.unsubscribe("unknown");
    fence(u1, "fence-3");
    assertThat(lifecycle.count("released")).isEqualTo(1);
    // 방을 만들 때 U1·U2 입장의 입장 알림(FDH-352)은 비동기 방송이라 a-chat 구독 중에 늦게 닿을 수 있다 — 그것만 빼고 센다.
    assertThat(u1.count(f -> (f.is("MESSAGE") && !isJoinNoticeOnChat(f)) || f.is("ERROR")))
        .isZero();
    assertThat(u1.isOpen()).isTrue();
  }

  private static boolean isJoinNoticeOnChat(StompTestClient.Frame frame) {
    return "a-chat".equals(frame.header("subscription")) && frame.body().contains("\"t\":\"join\"");
  }

  @Test
  @DisplayName("구독 중인 방의 예약 목적지(room)로 SEND 해도 통지 없이 연결이 남는다")
  void acceptsReservedDestinationSend() throws Exception {
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("room", topic(R1, "room"));

    u1.sendTo(app(R1, "room"), "reserved-1", "{\"text\": \"a\", \"n\": 1}");

    Thread.sleep(QUIET.toMillis());
    assertThat(u1.count(f -> f.is("MESSAGE") || f.is("ERROR"))).isZero();
    assertThat(u1.isOpen()).isTrue();
  }

  @Test
  @DisplayName("구독하지 않은 방으로 SEND 하면 not-a-member(requestId·destination 되돌림)로 통지하고 핸들러에 닿지 않는다")
  void rejectsSendToUnsubscribedRoom() throws Exception {
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("room", topic(R1, "room"));

    try (HandlerLog log = recordHandling()) {
      u1.sendTo(app(R3, "chat"), "c9f2", "{}");

      JsonNode error = errorBody(u1, "not-a-member");
      assertThat(error.get("requestId").asString()).isEqualTo("c9f2");
      assertThat(error.get("destination").asString()).isEqualTo(app(R3, "chat"));
      assertThat(log.reached(app(R3, "chat"))).isZero();
    }
  }

  @Test
  @DisplayName("구독 중인 방 목적지를 다른 구독 id로 다시 구독하면 버리고 invalid-destination으로 알리며 연결이 남고, 방송은 한 번만 온다")
  void rejectsSameRoomDestinationWithAnotherId() throws Exception {
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("s-1", topic(R1, "room"));

    u1.subscribe("s-2", topic(R1, "room"), "r-s-2");

    u1.await(errorOfType("invalid-destination"));
    roomEvents.publish(R1, "room", "room.viewer-count", Map.of("count", 7));
    u1.await(f -> f.is("MESSAGE") && topic(R1, "room").equals(f.header("destination")));
    Thread.sleep(QUIET.toMillis());
    assertThat(u1.messages(topic(R1, "room"))).hasSize(1);
    assertThat(u1.count(receipt("r-s-2"))).isZero();
    assertThat(brokerSubscribers(topic(R1, "room")).get(connectionIdOf(U1))).containsExactly("s-1");
    assertThat(u1.isOpen()).isTrue();
  }

  @Test
  @DisplayName("구독 중인 개인 큐를 다른 구독 id로 다시 구독하면 버리고 invalid-destination으로 알리며 연결이 남는다")
  void rejectsSameUserQueueWithAnotherId() throws Exception {
    StompTestClient u1 = ready(U1);

    u1.subscribe("errors-2", Destinations.USER_ERRORS, "r-errors-2");

    u1.await(errorOfType("invalid-destination"));
    Thread.sleep(QUIET.toMillis());
    assertThat(u1.count(receipt("r-errors-2"))).isZero();
    assertThat(u1.count(errorOfType("invalid-destination"))).isEqualTo(1);
    assertThat(u1.isOpen()).isTrue();
  }

  @Test
  @DisplayName("같은 구독 id로 같은 방 목적지를 다시 구독하면 기존 구독을 대체해 중복 없이 방송을 한 번 받는다")
  void replacesSubscriptionWithSameId() throws Exception {
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("s-1", topic(R1, "room"));

    u1.subscribe("s-1", topic(R1, "room"), "r-again");
    u1.awaitReceipt("r-again");

    roomEvents.publish(R1, "room", "room.viewer-count", Map.of("count", 8));
    u1.await(f -> f.is("MESSAGE") && topic(R1, "room").equals(f.header("destination")));
    Thread.sleep(QUIET.toMillis());
    assertThat(u1.messages(topic(R1, "room"))).hasSize(1);
    assertThat(brokerSubscribers(topic(R1, "room")).get(connectionIdOf(U1))).containsExactly("s-1");
    assertThat(u1.count(errorOfType("invalid-destination"))).isZero();
  }

  @Test
  @DisplayName(
      "짝이 있는 방에서 쓰고 있는 구독 id로 같은 방의 다른 목적지(chat)를 구독하면 버리고 invalid-destination으로 알리며, 그 목적지 방송은 이 연결에 가지 않는다")
  void rejectsInUseIdForAnotherDestinationOfSameRoom() throws Exception {
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("s-1", topic(R1, "room"));

    u1.subscribe("s-1", topic(R1, "chat"), "r-chat");

    u1.await(errorOfType("invalid-destination"));
    roomEvents.publish(R1, "chat", "chat.message", Map.of("i", "m-1"));
    roomEvents.publish(R1, "room", "room.viewer-count", Map.of("count", 9));
    u1.await(f -> f.is("MESSAGE") && topic(R1, "room").equals(f.header("destination")));
    Thread.sleep(QUIET.toMillis());
    assertThat(u1.messages(topic(R1, "chat"))).isEmpty();
    assertThat(u1.messages(topic(R1, "room"))).hasSize(1);
    assertThat(u1.count(receipt("r-chat"))).isZero();
    assertThat(brokerSubscribers(topic(R1, "chat")).get(connectionIdOf(U1))).isNull();
    assertThat(u1.isOpen()).isTrue();
  }

  @Test
  @DisplayName("쓰고 있는 구독 id로 다른 방을 구독하면 버리고 invalid-destination으로 알리며, 원래 방 짝은 남고 새 방은 묶지 않는다")
  void rejectsInUseIdForAnotherRoom() throws Exception {
    String other = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("s-1", topic(R1, "room"));
    String connectionId = connectionIdOf(U1);

    u1.subscribe("s-1", topic(other, "room"), "r-other");

    u1.await(errorOfType("invalid-destination"));
    Thread.sleep(QUIET.toMillis());
    assertThat(u1.count(receipt("r-other"))).isZero();
    assertThat(registry.hasPair(connectionId, R1)).isTrue();
    assertThat(registry.hasPair(connectionId, other)).isFalse();
    assertThat(binding.acquired(other)).isZero();
    assertThat(brokerSubscribers(topic(R1, "room")).get(connectionId)).containsExactly("s-1");
    assertThat(brokerSubscribers(topic(other, "room")).get(connectionId)).isNull();
    assertThat(u1.isOpen()).isTrue();
  }

  @Test
  @DisplayName("개인 큐 하나에 쓰고 있는 구독 id로 다른 개인 큐를 구독하면 버리고 RECEIPT를 보내지 않으며 연결이 남는다")
  void rejectsInUseIdForAnotherUserQueue() throws Exception {
    StompTestClient u1 = connected(U1);
    u1.subscribeConfirmed("q", Destinations.USER_ROOM);
    double droppedBefore = counter("yris.realtime.frames.dropped", "reason", "destination");

    u1.subscribe("q", Destinations.USER_ERRORS, "r-q-errors");

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(
            () ->
                counter("yris.realtime.frames.dropped", "reason", "destination")
                    == droppedBefore + 1);
    Thread.sleep(QUIET.toMillis());
    assertThat(u1.count(receipt("r-q-errors"))).isZero();
    String connectionId = connectionIdOf(U1);
    assertThat(brokerSubscribers("/queue/errors-user" + connectionId)).isEmpty();
    assertThat(brokerSubscribers("/queue/room-user" + connectionId).get(connectionId))
        .containsExactly("q");
    assertThat(u1.isOpen()).isTrue();
  }

  @Test
  @DisplayName(
      "쓰고 있는 구독 id를 다른 목적지로 다시 쓰는 거부를 15번 되풀이한 뒤 구독을 풀고 연결을 닫으면, 단순 브로커의 목적지 캐시에 이 연결의 구독이 하나도 남지 않는다")
  void leavesNothingInBrokerCacheAfterRepeatedRejections() throws Exception {
    String other = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("keep", topic(R1, "sync"));
    String connectionId = connectionIdOf(U1);
    // 캐시에 목적지를 먼저 올린다 — 새어 나간 항목은 캐시에 올라 있는 목적지에 남는다.
    roomEvents.publish(R1, "chat", "chat.message", Map.of("i", "warm-up"));
    roomEvents.publish(other, "room", "room.viewer-count", Map.of("count", 1));

    for (int i = 0; i < 15; i++) {
      u1.subscribe("x" + i, topic(R1, "room"), "r-x" + i);
      u1.awaitReceipt("r-x" + i);
      u1.subscribe("x" + i, topic(R1, "chat"), null);
      u1.subscribe("x" + i, topic(other, "room"), null);
      u1.unsubscribe("x" + i);
      // 개인 큐에 쓰고 있는 구독 id로 방 목적지를 구독한다.
      u1.subscribe("notices", topic(R1, "chat"), null);
      Thread.sleep(250);
    }
    roomEvents.publish(R1, "chat", "chat.message", Map.of("i", "after"));
    Thread.sleep(QUIET.toMillis());
    assertThat(u1.messages(topic(R1, "chat"))).isEmpty();
    assertThat(u1.count(errorOfType("invalid-destination"))).isEqualTo(45);

    u1.unsubscribe("keep");
    u1.close();
    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> sockets.openCount() == 0);

    for (String destination :
        List.of(
            topic(R1, "room"),
            topic(R1, "sync"),
            topic(R1, "chat"),
            topic(other, "room"),
            "/queue/errors-user" + connectionId,
            "/queue/room-user" + connectionId)) {
      assertThat(brokerSubscribers(destination).get(connectionId)).as(destination).isNull();
    }
  }

  /** 앞서 보낸 프레임이 모두 처리됐음을 확인하는 울타리 — 개인 큐를 같은 구독 id로 다시 구독하고 RECEIPT를 기다린다. */
  private static void fence(StompTestClient client, String receipt) throws Exception {
    client.subscribe("errors", Destinations.USER_ERRORS, receipt);
    client.awaitReceipt(receipt);
  }
}
