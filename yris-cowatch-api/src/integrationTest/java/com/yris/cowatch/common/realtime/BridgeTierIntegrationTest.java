package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.QUIET;
import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomKeys;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.realtime.StompTestClient.Frame;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;

/** 티어표 이벤트가 서버 간 브리지(라우팅 키 {@code tier.{boardId}})로 다른 서버 구독자에게 한 번 가는가 — 서버 두 대(S1·S2). */
class BridgeTierIntegrationTest {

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
    s2 = null;
    s1 = null;
  }

  @AfterEach
  void closeClients() {
    clients.forEach(StompTestClient::close);
    clients.clear();
  }

  /** 그 서버에 티어표 세션으로 접속하고 오류 큐와 티어표 토픽을 구독한다. */
  StompTestClient watching(ConfigurableApplicationContext server, String boardId) throws Exception {
    StompTestClient client =
        StompTestClient.open(BridgeServers.port(server), "/v1/tier-ws", new WebSocketHttpHeaders());
    clients.add(client);
    assertThat(
            client
                .connectWithHeaders(
                    null, "10000,10000", Map.of("X-Yris-Visitor-Id", UUID.randomUUID().toString()))
                .command())
        .isEqualTo("CONNECTED");
    client.subscribeConfirmed("errors", Destinations.USER_ERRORS);
    client.subscribeConfirmed("board", Destinations.tierTopic(boardId));
    return client;
  }

  @Test
  @DisplayName("S2에서 낸 이동이 S1 구독자에게 한 번 가고, S1의 tier.{boardId} 바인딩은 구독하는 동안만 있다")
  void deliversAcrossServers() throws Exception {
    JdbcTemplate jdbc = s1.getBean(JdbcTemplate.class);
    long itemId =
        jdbc.queryForObject(
            "INSERT INTO tier_item (title, status, sort_order) VALUES ('브리지', 'ACTIVE', 1)"
                + " RETURNING id",
            Long.class);
    String boardId = "t_" + UUID.randomUUID().toString().replace("-", "");
    jdbc.update(
        "INSERT INTO tier_board (board_uid, owner_visitor_id, title) VALUES (?, ?, '브리지')",
        boardId,
        UUID.randomUUID());
    StompTestClient remote = watching(s1, boardId);
    StompTestClient mover = watching(s2, boardId);

    assertThat(roomKeys(s1, boardId)).containsExactly("realtime:tier." + boardId);
    mover.sendTo(
        "/app/tier-boards/" + boardId + "/move",
        null,
        "{\"itemId\":" + itemId + ",\"tier\":\"A\",\"key\":\"a0\"}");

    Predicate<Frame> moved =
        f ->
            f.is("MESSAGE")
                && Destinations.tierTopic(boardId).equals(f.header("destination"))
                && f.body().contains("\"t\":\"move\"");
    Frame frame = remote.await(moved, Duration.ofSeconds(5));
    Thread.sleep(QUIET.toMillis());
    assertThat(remote.count(moved)).isEqualTo(1);
    assertThat(frame.body()).contains("\"itemId\":" + itemId).contains("\"seq\":1");
    assertThat(mover.count(moved)).isEqualTo(1);

    remote.unsubscribe("board");

    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> roomKeys(s1, boardId).isEmpty());
  }
}
