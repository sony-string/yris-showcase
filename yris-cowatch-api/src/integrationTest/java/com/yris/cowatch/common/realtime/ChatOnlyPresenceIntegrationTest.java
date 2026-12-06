package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.JSON;
import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoomAs;
import static com.yris.cowatch.common.realtime.BridgeTestKit.subscribeRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topic;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.presence.service.TimerSweeper;
import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import tools.jackson.databind.JsonNode;

/**
 * 채팅 전용 연결의 접속 상태 — 웹 Origin으로 붙은 실제 연결이 채팅 전용으로 세지고, 방장 후보·방장 부재·빈 방 판정에서는 빠지는가.
 *
 * <p>기본 프로파일 서버 한 대를 직접 띄운다({@link BridgeServers}) — {@code stub}은 CORS 허용 목록이 {@code *}뿐이라 웹 주소가
 * 없어 모든 연결이 확장 연결로 세진다. 웹 연결은 핸드셰이크에 Origin {@code http://localhost:5173}을 싣는다 — 기본 설정이 실시간·CORS 두
 * 허용 목록에 모두 두는 값이다. 확장 연결은 시계 봇처럼 Origin 없이 붙는다.
 *
 * <p>통합 테스트 설정이 스윕 스케줄을 끄므로 60초 경과는 타이머 원소 점수를 지난 시각으로 옮겨 흉내 내고 스윕을 직접 부른다. 공유 컨테이너의 Redis를 비우지 않는
 * 대신 방·사용자를 테스트마다 새로 만든다.
 *
 * <p>표시 이름의 {@code FDH-344 케이스 n}은 {@code
 * yris-docs/story/fdh-344-확장-없이-채팅-참여/fdh-345-웹-연결-따로-세기/spec.md} §4 케이스 표 번호다.
 */
class ChatOnlyPresenceIntegrationTest {

  private static final String WEB_ORIGIN = "http://localhost:5173";

  private static ConfigurableApplicationContext server;

  private final UUID u1 = UUID.randomUUID();
  private final UUID u2 = UUID.randomUUID();
  private final UUID u3 = UUID.randomUUID();
  private final UUID u4 = UUID.randomUUID();
  private final List<StompTestClient> clients = new ArrayList<>();
  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeAll
  static void startServer() {
    server = BridgeServers.start();
    awaitConnected(server);
  }

  @AfterAll
  static void stopServer() {
    server.close();
    // 닫은 문맥을 정적 필드에 남기면 테스트 JVM이 끝날 때까지 힙에서 빠지지 않는다.
    server = null;
  }

  @AfterEach
  void closeClients() {
    clients.forEach(StompTestClient::close);
    clients.clear();
  }

  /** 웹 Origin으로 접속해 그 방 세 목적지를 구독한다 — 채팅 전용 연결이다. */
  private StompTestClient web(UUID user, String room) throws Exception {
    WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
    headers.add("Origin", WEB_ORIGIN);
    return subscribed(headers, user, room);
  }

  /** Origin 없이 접속해 그 방 세 목적지를 구독한다 — 확장 연결이다. */
  private StompTestClient extension(UUID user, String room) throws Exception {
    return subscribed(new WebSocketHttpHeaders(), user, room);
  }

  private StompTestClient subscribed(WebSocketHttpHeaders headers, UUID user, String room)
      throws Exception {
    StompTestClient client = StompTestClient.open(BridgeServers.port(server), headers);
    clients.add(client);
    assertThat(client.connect(TestTokens.access(user)).command()).isEqualTo("CONNECTED");
    subscribeRoom(client, room);
    return client;
  }

  private static StringRedisTemplate redis() {
    return server.getBean(StringRedisTemplate.class);
  }

  private static String roomKey(String room, String kind) {
    return "cowatch:presence:room:" + room + ":" + kind;
  }

  /** 걸려 있는 타이머 원소의 마감을 지금부터 그만큼 뒤로 옮긴다 — 음수면 마감이 지났다(60초 경과 흉내). */
  private static void moveDeadline(TimerKind kind, String room, long millisFromNow) {
    assertThat(redis().opsForZSet().score(PresenceRedisKeys.TIMERS, kind.member(room))).isNotNull();
    redis()
        .opsForZSet()
        .add(
            PresenceRedisKeys.TIMERS,
            kind.member(room),
            System.currentTimeMillis() + millisFromNow);
  }

  private static void sweep() {
    server.getBean(TimerSweeper.class).sweepOnce();
  }

  /** 그 사용자가 확장 연결 집계(users)에서 빠질 때까지 기다린다 — 끊김 처리는 연결이 닫힌 뒤 따로 돈다. */
  private static void awaitExtensionGone(String room, UUID user) {
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> !redis().opsForHash().hasKey(roomKey(room, "users"), user.toString()));
  }

  /** 그 방 토픽으로 온 그 종류의 방 이벤트. */
  private static Predicate<StompTestClient.Frame> roomEvent(String room, String type) {
    return f ->
        f.is("MESSAGE")
            && topic(room, "room").equals(f.header("destination"))
            && type.equals(JSON.readTree(f.body()).path("type").asString());
  }

  /** 그 사용자로 읽은 방 스냅샷. */
  private JsonNode snapshot(String room, UUID user) throws Exception {
    HttpResponse<String> response =
        http.send(
            HttpRequest.newBuilder(
                    URI.create(
                        "http://localhost:" + BridgeServers.port(server) + "/v1/rooms/" + room))
                .header("Authorization", "Bearer " + TestTokens.access(user))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return JSON.readTree(response.body());
  }

  /** 참여자 목록을 「userId:방장 여부」로 편다. */
  private static List<String> memberFlags(JsonNode members) {
    List<String> flags = new ArrayList<>();
    for (JsonNode member : members) {
      flags.add(member.path("userId").asString() + ":" + member.path("isHost").asBoolean());
    }
    return flags;
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 18 — 웹 Origin 연결 U2는 web-users에, Origin 없는 연결 U3은 users에 세지고, 확인 발행의 room.viewer-count joined와"
          + " 방 스냅샷 참여자에 둘 다 있으며 시청자 수는 2다")
  void countsWebOriginAsChatOnly() throws Exception {
    String room = createRoomAs(server, u1, u2, u3);
    // 시청자 수 잠금을 미리 잡아 두 사람의 발행을 확인 발행 하나로 모은다.
    redis().opsForValue().set(roomKey(room, "viewer-count-lock"), "test", Duration.ofMinutes(1));
    StompTestClient u2Web = web(u2, room);
    StompTestClient u3Extension = extension(u3, room);

    assertThat(redis().opsForHash().keys(roomKey(room, "web-users")))
        .containsExactly(u2.toString());
    assertThat(redis().opsForHash().keys(roomKey(room, "users"))).containsExactly(u3.toString());

    redis().delete(roomKey(room, "viewer-count-lock"));
    moveDeadline(TimerKind.VC, room, -1);
    sweep();

    for (StompTestClient client : List.of(u2Web, u3Extension)) {
      JsonNode payload =
          JSON.readTree(client.await(roomEvent(room, "room.viewer-count")).body()).get("payload");
      assertThat(memberFlags(payload.get("joined")))
          .containsExactlyInAnyOrder(u2 + ":false", u3 + ":false");
      assertThat(payload.get("viewerCount").asLong()).isEqualTo(2);
    }
    JsonNode snapshot = snapshot(room, u2);
    assertThat(snapshot.get("viewerCount").asLong()).isEqualTo(2);
    assertThat(memberFlags(snapshot.get("members")))
        .containsExactlyInAnyOrder(u2 + ":false", u3 + ":false");
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 19 — 방장 U1의 확장 연결이 끊겨 유예가 지나면 채팅 전용 연결이 남아 있어도 위임되고, 먼저 들어온 채팅 전용 U2가 아니라 확장"
          + " U3이 방장이 되며 U1은 일반 참여자로 남는다")
  void delegatesPastChatOnly() throws Exception {
    String room = createRoomAs(server, u1, u2, u3);
    String joinOrder = PresenceRedisKeys.joinOrder(room);
    assertThat(redis().opsForZSet().score(joinOrder, u2.toString()))
        .isLessThan(redis().opsForZSet().score(joinOrder, u3.toString()));
    StompTestClient u1Extension = extension(u1, room);
    web(u1, room);
    web(u2, room);
    StompTestClient u3Extension = extension(u3, room);

    u1Extension.close();
    awaitExtensionGone(room, u1);
    moveDeadline(TimerKind.GRACE, room, -1);
    sweep();

    JsonNode changed =
        JSON.readTree(u3Extension.await(roomEvent(room, "room.host-changed")).body())
            .get("payload");
    assertThat(changed.get("host").get("userId").asString()).isEqualTo(u3.toString());
    assertThat(changed.get("reason").asString()).isEqualTo("GRACE_EXPIRED");
    JsonNode snapshot = snapshot(room, u1);
    assertThat(snapshot.get("host").get("userId").asString()).isEqualTo(u3.toString());
    assertThat(snapshot.get("me").get("isHost").asBoolean()).isFalse();
    // U1은 채팅 전용 연결로 여전히 접속이다 — U1·U2(채팅 전용)와 U3(확장).
    assertThat(snapshot.get("viewerCount").asLong()).isEqualTo(3);
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 20 — 확장 U1이 나가 채팅 전용 U2·U3만 남으면 60초 뒤 방이 EMPTY_TIMEOUT으로 끝나, U2·U3이 같은 방 토픽 room.ended를"
          + " 받고 채팅 전용 키와 서버 채팅 전용 색인의 그 방 원소가 지워진다")
  void endsRoomLeftToChatOnly() throws Exception {
    String room = createRoomAs(server, u1, u2, u3);
    StompTestClient u1Extension = extension(u1, room);
    StompTestClient u2Web = web(u2, room);
    StompTestClient u3Web = web(u3, room);

    u1Extension.close();
    awaitExtensionGone(room, u1);
    moveDeadline(TimerKind.EMPTY, room, -1);
    sweep();

    String ended = u2Web.await(roomEvent(room, "room.ended")).body();
    assertThat(u3Web.await(roomEvent(room, "room.ended")).body()).isEqualTo(ended);
    assertThat(JSON.readTree(ended).get("payload").get("reason").asString())
        .isEqualTo("EMPTY_TIMEOUT");
    String index =
        PresenceRedisKeys.instanceWebConns(server.getBean(LocalSessionRegistry.class).instanceId());
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(
            () -> {
              assertThat(redis().hasKey(roomKey(room, "web-users"))).isFalse();
              assertThat(redis().hasKey(roomKey(room, "web-conns"))).isFalse();
              assertThat(redis().opsForSet().members(index))
                  .noneMatch(pair -> pair.startsWith(room + "|"));
            });
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 21 — 채팅 전용 U2·U3만 남은 방에 50초 뒤(빈 방 마감 10초 전) U4가 확장으로 구독하면 empty: 원소가 지워지고 방은 LIVE로"
          + " 이어진다")
  void extensionJoinKeepsRoomLive() throws Exception {
    String room = createRoomAs(server, u1, u2, u3, u4);
    StompTestClient u1Extension = extension(u1, room);
    web(u2, room);
    web(u3, room);
    u1Extension.close();
    awaitExtensionGone(room, u1);
    moveDeadline(TimerKind.EMPTY, room, Duration.ofSeconds(10).toMillis());

    extension(u4, room);

    assertThat(redis().opsForZSet().score(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(room)))
        .isNull();
    JsonNode snapshot = snapshot(room, u4);
    assertThat(snapshot.get("status").asString()).isEqualTo("LIVE");
    assertThat(snapshot.get("viewerCount").asLong()).isEqualTo(3);
  }
}
