package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.QUIET;
import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.connect;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoomAs;
import static com.yris.cowatch.common.realtime.BridgeTestKit.subscribeRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topic;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.presence.service.TimerSweeper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * 방장 위임이 서버 두 대에 걸쳐 알려지는가 — 방장이 S1에서 끊겨 유예가 지나면 S1이 위임하고, 방장 변경 알림이 브리지를 거쳐 두 서버의 구독자에게 간다.
 *
 * <p>방장 유예는 1초로 줄이고, 스윕은 주기로 돌지 않게 해 두었으므로(통합 테스트 설정) S1의 스윕을 직접 부른다.
 */
class BridgeHostDelegationIntegrationTest {

  private static ConfigurableApplicationContext s1;
  private static ConfigurableApplicationContext s2;

  private final List<StompTestClient> clients = new ArrayList<>();

  @BeforeAll
  static void startServers() {
    s1 = BridgeServers.start("yris.presence.grace-period=1s");
    s2 = BridgeServers.start("yris.presence.grace-period=1s");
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
  }

  private StompTestClient subscribed(ConfigurableApplicationContext server, UUID user, String room)
      throws Exception {
    StompTestClient client = connect(server, user);
    clients.add(client);
    subscribeRoom(client, room);
    return client;
  }

  private static List<JsonNode> hostChanges(StompTestClient client, String room) {
    return client.messages(topic(room, "room")).stream()
        .map(BridgeTestKit.JSON::readTree)
        .filter(envelope -> "room.host-changed".equals(envelope.get("type").asString()))
        .toList();
  }

  @Test
  @DisplayName(
      "방장이 S1에서 끊겨 유예가 지나면 S1이 위임하고, S1·S2의 그 방 구독자가 같은 방장 변경 알림을 한 번씩 받는다 — 새 방장은 남은 참여자다")
  void announcesDelegationOnBothServers() throws Exception {
    UUID host = UUID.randomUUID();
    String room = createRoomAs(s1, host, U2, U3);
    StompTestClient onHostServer = connect(s1, host);
    subscribeRoom(onHostServer, room);
    StompTestClient u2 = subscribed(s1, U2, room);
    StompTestClient u3 = subscribed(s2, U3, room);

    onHostServer.close();
    TimerSweeper sweeper = s1.getBean(TimerSweeper.class);
    Awaitility.await()
        .atMost(Duration.ofSeconds(15))
        .pollInterval(Duration.ofMillis(200))
        .until(
            () -> {
              sweeper.sweepOnce();
              return !hostChanges(u3, room).isEmpty() && !hostChanges(u2, room).isEmpty();
            });
    Thread.sleep(QUIET.toMillis());

    List<JsonNode> onS1 = hostChanges(u2, room);
    List<JsonNode> onS2 = hostChanges(u3, room);
    assertThat(onS1).hasSize(1);
    assertThat(onS2).hasSize(1);
    assertThat(onS2.getFirst().toString()).isEqualTo(onS1.getFirst().toString());
    JsonNode payload = onS2.getFirst().get("payload");
    assertThat(payload.get("reason").asString()).isEqualTo("GRACE_EXPIRED");
    assertThat(payload.get("host").get("userId").asString()).isIn(U2.toString(), U3.toString());
  }
}
