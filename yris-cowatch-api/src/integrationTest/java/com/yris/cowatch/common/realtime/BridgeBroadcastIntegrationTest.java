package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.QUIET;
import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.connect;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomEvent;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomEvents;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomKeys;
import static com.yris.cowatch.common.realtime.BridgeTestKit.subscribeRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topic;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.realtime.BridgeProbes.ProbedChatDelivery;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * 방 이벤트가 브로커를 거쳐 방의 모든 서버에 닿는가 — 서버 두 대(S1·S2)가 같은 브로커에 붙는다.
 *
 * <p>발행은 늘 S1에서 한다. S1 접속자도 브로커에서 되받은 것만 받는다.
 */
class BridgeBroadcastIntegrationTest {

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
  void closeClients() {
    clients.forEach(StompTestClient::close);
    clients.clear();
    s1.getBean(ProbedChatDelivery.class).reset();
    s2.getBean(ProbedChatDelivery.class).reset();
  }

  private StompTestClient subscribed(
      ConfigurableApplicationContext server, java.util.UUID user, String roomId) throws Exception {
    StompTestClient client = connect(server, user);
    clients.add(client);
    subscribeRoom(client, roomId);
    return client;
  }

  private static RoomEventBus bus(ConfigurableApplicationContext server) {
    return server.getBean(RoomEventBus.class);
  }

  @Test
  @DisplayName("S1이 낸 room 이벤트를 S1·S2의 구독자가 한 프레임씩 받고, 두 프레임은 바이트가 같으며 domain·origin이 없다")
  void broadcastsRoomEventToBothServers() throws Exception {
    String room = createRoom(s1, U2, U3);
    StompTestClient onS1 = subscribed(s1, U2, room);
    StompTestClient onS2 = subscribed(s2, U3, room);

    bus(s1).publish(room, "room", "room.bridge-probe", Map.of("viewerCount", 3));

    String first = onS1.await(roomEvent(room)).body();
    String second = onS2.await(roomEvent(room)).body();
    Thread.sleep(QUIET.toMillis());
    assertThat(roomEvents(onS1, room)).hasSize(1);
    assertThat(roomEvents(onS2, room)).hasSize(1);
    assertThat(second).isEqualTo(first);
    JsonNode envelope = BridgeTestKit.JSON.readTree(first);
    assertThat(envelope.propertyNames())
        .containsExactly("eventId", "type", "roomId", "at", "payload");
    assertThat(envelope.get("eventId").asString()).matches("^e_[0-9a-f]{32}$");
    assertThat(envelope.get("type").asString()).isEqualTo("room.bridge-probe");
    assertThat(envelope.get("roomId").asString()).isEqualTo(room);
    assertThat(envelope.get("payload").get("viewerCount").asInt()).isEqualTo(3);
  }

  @Test
  @DisplayName("S1의 실시간 소비가 멈춘 동안 낸 이벤트는 S1 구독자에게 가지 않고(로컬 선전달 없음), 소비를 다시 켜면 정확히 한 번 간다")
  void deliversOnlyThroughBroker() throws Exception {
    String room = createRoom(s1, U2);
    StompTestClient onS1 = subscribed(s1, U2, room);
    SimpleMessageListenerContainer realtime =
        s1.getBean("bridgeRealtimeContainer", SimpleMessageListenerContainer.class);

    realtime.stop();
    try {
      bus(s1).publish(room, "room", "room.bridge-probe", Map.of("viewerCount", 1));
      Thread.sleep(1000);
      assertThat(roomEvents(onS1, room)).isEmpty();
    } finally {
      realtime.start();
    }

    onS1.await(roomEvent(room));
    Thread.sleep(QUIET.toMillis());
    assertThat(roomEvents(onS1, room)).hasSize(1);
  }

  @Test
  @DisplayName("sync 이벤트는 다른 서버 구독자의 sync 토픽으로 한 프레임 간다")
  void broadcastsSyncEvent() throws Exception {
    String room = createRoom(s1, U3);
    StompTestClient onS2 = subscribed(s2, U3, room);

    bus(s1).publish(room, "sync", "sync.state", Map.of("syncVersion", 7));

    onS2.await(f -> f.is("MESSAGE") && topic(room, "sync").equals(f.header("destination")));
    Thread.sleep(QUIET.toMillis());
    assertThat(onS2.messages(topic(room, "sync"))).hasSize(1);
    assertThat(roomEvents(onS2, room)).isEmpty();
  }

  @Test
  @DisplayName("chat 이벤트는 받는 서버에서 봉투를 벗긴 원소로 채팅 전달을 한 번 부른다")
  void handsChatElementToDeliveryOnReceivingServer() throws Exception {
    String room = createRoom(s1, U3);
    subscribed(s2, U3, room);
    ProbedChatDelivery delivery = s2.getBean(ProbedChatDelivery.class);
    delivery.mode = ProbedChatDelivery.Mode.RECORD;
    Map<String, Object> element = new LinkedHashMap<>();
    element.put("i", "m_1");
    element.put("u", U1.toString());
    element.put("b", "hi");

    bus(s1).publish(room, "chat", "chat.message", element);

    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !delivery.recorded.isEmpty());
    Thread.sleep(QUIET.toMillis());
    assertThat(delivery.recorded).hasSize(1);
    assertThat(delivery.recorded.getFirst().roomId()).isEqualTo(room);
    assertThat(delivery.recorded.getFirst().element().toString())
        .isEqualTo("{\"i\":\"m_1\",\"u\":\"" + U1 + "\",\"b\":\"hi\"}");
  }

  @Test
  @DisplayName("채팅 구현(묶음)을 거치면 다른 서버 구독자가 chat 토픽에서 봉투 없는 원소 배열 한 프레임을 받는다")
  void deliversChatAsBareArrayOnOtherServer() throws Exception {
    String room = createRoom(s1, U3);
    StompTestClient onS2 = subscribed(s2, U3, room);
    Map<String, Object> element = new LinkedHashMap<>();
    element.put("i", "m_1");
    element.put("u", U1.toString());
    element.put("b", "hi");

    bus(s1).publish(room, "chat", "chat.message", element);

    String body =
        onS2.await(f -> f.is("MESSAGE") && topic(room, "chat").equals(f.header("destination")))
            .body();
    Thread.sleep(QUIET.toMillis());
    assertThat(body).isEqualTo("[{\"i\":\"m_1\",\"u\":\"" + U1 + "\",\"b\":\"hi\"}]");
    assertThat(onS2.messages(topic(room, "chat"))).hasSize(1);
  }

  @Test
  @DisplayName("한 스레드가 이어 낸 이벤트 200개는 다른 서버 구독자에게 낸 순서 그대로 간다")
  void keepsOrderFromOneServer() throws Exception {
    String room = createRoom(s1, U3);
    StompTestClient onS2 = subscribed(s2, U3, room);

    for (int i = 1; i <= 200; i++) {
      bus(s1).publish(room, "room", "e" + i, Map.of("n", i));
    }

    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> roomEvents(onS2, room).size() == 200);
    assertThat(roomEvents(onS2, room))
        .extracting(body -> BridgeTestKit.JSON.readTree(body).get("type").asString())
        .containsExactlyElementsOf(IntStream.rangeClosed(1, 200).mapToObj(i -> "e" + i).toList());
  }

  @Test
  @DisplayName("방장 변경 이벤트는 S1·S2의 그 방 구독자 전원이 한 번씩 받는다")
  void broadcastsHostChangedOnce() throws Exception {
    String room = createRoom(s1, U1, U2, U3);
    List<StompTestClient> subscribers =
        List.of(subscribed(s1, U1, room), subscribed(s1, U2, room), subscribed(s2, U3, room));
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("host", Map.of("userId", U2.toString()));
    payload.put("reason", "GRACE_EXPIRED");
    payload.put("hostVersion", 4);

    bus(s1).publish(room, "room", "room.host-changed", payload);

    for (StompTestClient client : subscribers) {
      client.await(f -> f.is("MESSAGE") && f.body().contains("room.host-changed"));
    }
    Thread.sleep(QUIET.toMillis());
    for (StompTestClient client : subscribers) {
      assertThat(roomEvents(client, room))
          .singleElement()
          .satisfies(
              body ->
                  assertThat(
                          BridgeTestKit.JSON
                              .readTree(body)
                              .get("payload")
                              .get("hostVersion")
                              .asInt())
                      .isEqualTo(4));
    }
  }

  @Test
  @DisplayName("접속자가 없던 서버에서 방을 묶으면 돌아온 시점에 실시간·제어 바인딩이 브로커에 있고, 직후 발행분이 빠지지 않는다")
  void bindsBeforeAcquireReturns() throws Exception {
    String room = createRoom(s1, U3);
    ProbedChatDelivery delivery = s2.getBean(ProbedChatDelivery.class);
    delivery.mode = ProbedChatDelivery.Mode.RECORD;
    assertThat(roomKeys(s2, room)).isEmpty();
    RoomBinding binding = s2.getBean(RoomBinding.class);

    BindStatus status = binding.acquire(room);
    try {
      bus(s1).publish(room, "chat", "chat.message", Map.of("i", "right-after-acquire"));

      assertThat(status).isEqualTo(BindStatus.CONFIRMED);
      assertThat(roomKeys(s2, room))
          .containsExactly("control:control.room." + room, "realtime:room." + room);
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !delivery.recorded.isEmpty());
      assertThat(delivery.recorded.getFirst().element().get("i").asString())
          .isEqualTo("right-after-acquire");
    } finally {
      binding.release(room);
    }
    assertThat(roomKeys(s2, room)).isEmpty();
  }
}
