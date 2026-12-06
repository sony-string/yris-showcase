package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.realtime.StompTestClient.Frame;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.testsupport.TestTokens;
import com.yris.cowatch.tierlist.service.TierViewerCounter;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import tools.jackson.databind.JsonNode;

/**
 * 티어표 실시간 — 전용 엔드포인트 {@code /v1/tier-ws}의 접속·목적지 판정·구독 상한과 이동·드래그·보는 사람 수, REST 쓰기가 내는 이벤트를 실제
 * WebSocket으로 본다.
 */
class TierRealtimeIntegrationTest extends RealtimeTestSupport {

  static final String TIER_PATH = "/v1/tier-ws";

  @Autowired JdbcTemplate jdbc;
  @Autowired TierViewerCounter viewerCounter;
  @Autowired TierSessions tierSessions;

  private int sortOrder;

  @BeforeEach
  void clearTierTables() {
    jdbc.update(
        "TRUNCATE tier_chat_report, tier_comment_report, tier_comment, tier_board_like,"
            + " tier_placement, tier_board, tier_item RESTART IDENTITY CASCADE");
  }

  // ---- 준비 ----

  long item(String title, String status) {
    return jdbc.queryForObject(
        "INSERT INTO tier_item (title, poster_asset_key, status, sort_order) VALUES (?, ?, ?, ?)"
            + " RETURNING id",
        Long.class,
        title,
        "posters/" + title + ".jpg",
        status,
        ++sortOrder);
  }

  HttpResponse<String> tierRequest(String method, String path, String json, UUID visitor)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .method(
                method,
                json == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json));
    if (visitor != null) {
      request.header("X-Yris-Visitor-Id", visitor.toString());
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  String createBoard(UUID owner) throws Exception {
    HttpResponse<String> created =
        tierRequest("POST", "/v1/tier-boards", "{\"title\":\"가을 신작\"}", owner);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
    return json(created.body()).get("boardId").asString();
  }

  StompTestClient openTier(WebSocketHttpHeaders headers) throws Exception {
    StompTestClient client = StompTestClient.open(port, TIER_PATH, headers);
    clients.add(client);
    return client;
  }

  Frame connectTier(StompTestClient client, UUID visitor, String displayName) throws Exception {
    Map<String, String> headers = new LinkedHashMap<>();
    if (visitor != null) {
      headers.put("X-Yris-Visitor-Id", visitor.toString());
    }
    if (displayName != null) {
      headers.put("x-display-name", displayName);
    }
    return client.connectWithHeaders(null, "10000,10000", headers);
  }

  /** 티어표 세션으로 접속하고 오류 큐와 그 티어표 토픽을 구독한다. */
  StompTestClient watching(String boardId, UUID visitor, String displayName) throws Exception {
    StompTestClient client = openTier(new WebSocketHttpHeaders());
    assertThat(connectTier(client, visitor, displayName).command()).isEqualTo("CONNECTED");
    client.subscribeConfirmed("errors", Destinations.USER_ERRORS);
    client.subscribeConfirmed("board", Destinations.tierTopic(boardId));
    return client;
  }

  static String move(String boardId) {
    return "/app/tier-boards/" + boardId + "/move";
  }

  static String drag(String boardId) {
    return "/app/tier-boards/" + boardId + "/drag";
  }

  static String chat(String boardId) {
    return "/app/tier-boards/" + boardId + "/chat";
  }

  static Predicate<JsonNode> chatOf(String text) {
    return node ->
        "chat".equals(node.get("t").asString()) && text.equals(node.get("text").asString());
  }

  HttpResponse<String> reportChat(String boardId, String messageId, String json, UUID visitor)
      throws Exception {
    return tierRequest(
        "POST", "/v1/tier-boards/" + boardId + "/chat/" + messageId + "/reports", json, visitor);
  }

  int chatReports() {
    return jdbc.queryForObject("SELECT count(*) FROM tier_chat_report", Integer.class);
  }

  static JsonNode awaitEvent(StompTestClient client, String boardId, Predicate<JsonNode> matcher)
      throws Exception {
    Frame frame =
        client.await(
            f ->
                f.is("MESSAGE")
                    && Destinations.tierTopic(boardId).equals(f.header("destination"))
                    && matcher.test(json(f.body())));
    return json(frame.body());
  }

  static Predicate<JsonNode> event(String type, long itemId) {
    return node -> type.equals(node.get("t").asString()) && node.get("itemId").asLong() == itemId;
  }

  static JsonNode awaitError(StompTestClient client, String type) throws Exception {
    return json(client.await(StompTestClient.errorOfType(type)).body());
  }

  @Nested
  @DisplayName("접속")
  class Connect {

    @Test
    @DisplayName("방문자 번호·하트비트 10000이면 토큰 없이 CONNECTED이고 user-name은 tier-로 시작한다")
    void connectsWithoutToken() throws Exception {
      Frame connected = connectTier(openTier(new WebSocketHttpHeaders()), UUID.randomUUID(), null);

      assertThat(connected.command()).isEqualTo("CONNECTED");
      assertThat(connected.header("user-name")).startsWith("tier-").hasSize(5 + 32);
    }

    @Test
    @DisplayName("토큰만 실은 CONNECT는 visitor-id-required로 거부한다")
    void rejectsTokenOnly() throws Exception {
      Frame error =
          openTier(new WebSocketHttpHeaders())
              .connect("Bearer " + TestTokens.access(StubFixtures.U1), "10000,10000", null);

      assertThat(error.command()).isEqualTo("ERROR");
      assertThat(error.header("message")).isEqualTo("visitor-id-required");
    }

    @Test
    @DisplayName("클라이언트 하트비트가 없으면 방 세션과 같이 heartbeat-required다")
    void requiresHeartbeat() throws Exception {
      Frame error =
          openTier(new WebSocketHttpHeaders())
              .connectWithHeaders(
                  null, "0,10000", Map.of("X-Yris-Visitor-Id", UUID.randomUUID().toString()));

      assertThat(error.header("message")).isEqualTo("heartbeat-required");
    }

    @Test
    @DisplayName("같은 IP의 티어표 세션이 20개면 새 연결을 too-many-connections로 거부하고 앞 연결은 그대로 둔다")
    void capsSessionsPerIp() throws Exception {
      WebSocketHttpHeaders sameIp = new WebSocketHttpHeaders();
      sameIp.add("X-Forwarded-For", "203.0.113.7");
      StompTestClient first = null;
      for (int i = 0; i < 20; i++) {
        StompTestClient client = openTier(sameIp);
        assertThat(connectTier(client, UUID.randomUUID(), null).command()).isEqualTo("CONNECTED");
        first = first == null ? client : first;
      }

      Frame error = connectTier(openTier(sameIp), UUID.randomUUID(), null);
      WebSocketHttpHeaders otherIp = new WebSocketHttpHeaders();
      otherIp.add("X-Forwarded-For", "203.0.113.8");

      assertThat(error.header("message")).isEqualTo("too-many-connections");
      assertThat(first.isOpen()).isTrue();
      assertThat(connectTier(openTier(otherIp), UUID.randomUUID(), null).command())
          .isEqualTo("CONNECTED");
    }
  }

  @Nested
  @DisplayName("목적지")
  class Routing {

    @Test
    @DisplayName("티어표 세션의 방 목적지 구독·전송은 invalid-destination이고 방 훅을 부르지 않는다")
    void tierSessionCannotUseRooms() throws Exception {
      StompTestClient client = openTier(new WebSocketHttpHeaders());
      connectTier(client, UUID.randomUUID(), null);
      client.subscribeConfirmed("errors", Destinations.USER_ERRORS);

      client.subscribe("room", topic(StubFixtures.R1, "room"), null);
      awaitError(client, "invalid-destination");
      client.sendTo(app(StubFixtures.R1, "chat"), "q-1", "{\"text\":\"안녕\"}");

      Awaitility.await()
          .until(() -> client.count(StompTestClient.errorOfType("invalid-destination")) == 2);
      assertThat(lifecycle.calls).isEmpty();
      assertThat(client.isOpen()).isTrue();
    }

    @Test
    @DisplayName("방 세션의 티어표 목적지 구독·이동 전송은 invalid-destination이다")
    void roomSessionCannotUseTierBoards() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      StompTestClient member = ready(StubFixtures.U1);

      member.subscribe("tier", Destinations.tierTopic(boardId), null);
      awaitError(member, "invalid-destination");
      member.sendTo(move(boardId), null, "{\"itemId\":1,\"tier\":\"S\",\"key\":\"a0\"}");

      Awaitility.await()
          .until(() -> member.count(StompTestClient.errorOfType("invalid-destination")) == 2);
      assertThat(binding.acquired(boardId)).isZero();
    }

    @Test
    @DisplayName("오류 큐 + 티어표 하나를 구독한 뒤 둘째 티어표는 connection-subscription-limit-reached다")
    void limitsSubscriptions() throws Exception {
      String first = createBoard(UUID.randomUUID());
      String second = createBoard(UUID.randomUUID());
      StompTestClient client = watching(first, UUID.randomUUID(), null);

      client.subscribe("second", Destinations.tierTopic(second), "r-second");

      awaitError(client, "connection-subscription-limit-reached");
      assertThat(client.isOpen()).isTrue();
      assertThat(binding.acquired(second)).isZero();
    }

    @Test
    @DisplayName("티어표 토픽 구독은 바인딩 참조를 하나 잡고 구독 해제 때 놓는다")
    void bindsWhileSubscribed() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);

      assertThat(binding.acquired(boardId)).isEqualTo(1);
      client.unsubscribe("board");

      Awaitility.await().until(() -> binding.released(boardId) == 1);
    }
  }

  @Nested
  @DisplayName("이동")
  class Moves {

    @Test
    @DisplayName("한쪽이 옮기면 구독한 둘 다 같은 move(seq·epoch·by)를 받는다")
    void broadcastsMove() throws Exception {
      long frieren = item("프리렌", "ACTIVE");
      String boardId = createBoard(UUID.randomUUID());
      StompTestClient mover = watching(boardId, UUID.randomUUID(), "용감한펭귄");
      StompTestClient viewer = watching(boardId, UUID.randomUUID(), null);

      mover.sendTo(
          move(boardId), null, "{\"itemId\":" + frieren + ",\"tier\":\"A\",\"key\":\"a0\"}");

      JsonNode seen = awaitEvent(viewer, boardId, event("move", frieren));
      assertThat(awaitEvent(mover, boardId, event("move", frieren))).isEqualTo(seen);
      assertThat(seen.get("tier").asString()).isEqualTo("A");
      assertThat(seen.get("key").asString()).isEqualTo("a0");
      assertThat(seen.get("seq").asLong()).isEqualTo(1);
      assertThat(seen.get("epoch").asString()).matches("[0-9a-f]{8}");
      assertThat(seen.get("by").asString()).isEqualTo("용감한펭귄");
      assertThat(lifecycle.calls).isEmpty();
    }

    @Test
    @DisplayName("같은 줄 같은 키면 4글자 꼬리를 붙이고, 미선정은 key: null이다")
    void tieSuffixAndUnranked() throws Exception {
      long first = item("하나", "ACTIVE");
      long second = item("둘", "ACTIVE");
      String boardId = createBoard(UUID.randomUUID());
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);

      client.sendTo(
          move(boardId), null, "{\"itemId\":" + first + ",\"tier\":\"B\",\"key\":\"a0\"}");
      awaitEvent(client, boardId, event("move", first));
      client.sendTo(
          move(boardId), null, "{\"itemId\":" + second + ",\"tier\":\"B\",\"key\":\"a0\"}");
      JsonNode tied = awaitEvent(client, boardId, event("move", second));
      client.sendTo(
          move(boardId), null, "{\"itemId\":" + first + ",\"tier\":\"U\",\"key\":\"zz\"}");
      JsonNode unranked =
          awaitEvent(
              client,
              boardId,
              node -> event("move", first).test(node) && "U".equals(node.get("tier").asString()));

      assertThat(tied.get("key").asString()).matches("a0[0-9A-Za-z]{3}[1-9A-Za-z]");
      assertThat(unranked.get("key").isNull()).isTrue();
      JsonNode snapshot = json(tierRequest("GET", "/v1/tier-boards/" + boardId, null, null).body());
      assertThat(snapshot.get("placements")).hasSize(1);
      assertThat(snapshot.get("placements").get(0).get("itemId").asLong()).isEqualTo(second);
    }

    @Test
    @DisplayName("형식이 틀린 이동은 invalid-request·sort-key-too-long으로 보낸 세션에만 알린다")
    void rejectsMalformedMoves() throws Exception {
      long frieren = item("프리렌", "ACTIVE");
      String boardId = createBoard(UUID.randomUUID());
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);

      client.sendTo(
          move(boardId), null, "{\"itemId\":" + frieren + ",\"tier\":\"X\",\"key\":\"a0\"}");
      JsonNode invalid = awaitError(client, "invalid-request");
      client.sendTo(
          move(boardId),
          null,
          "{\"itemId\":" + frieren + ",\"tier\":\"S\",\"key\":\"a" + "0".repeat(60) + "\"}");
      JsonNode tooLong = awaitError(client, "sort-key-too-long");
      client.sendTo(move(boardId), null, "not json");

      Awaitility.await()
          .until(() -> client.count(StompTestClient.errorOfType("invalid-request")) == 2);
      assertThat(invalid.properties()).hasSize(2);
      assertThat(invalid.get("itemId").asLong()).isEqualTo(frieren);
      assertThat(tooLong.get("itemId").asLong()).isEqualTo(frieren);
      assertThat(client.messages(Destinations.tierTopic(boardId))).isEmpty();
    }

    @Test
    @DisplayName("삭제·없는 작품과 미선정에서 꺼내는 보관 작품은 item-not-found, 놓인 보관 작품은 옮길 수 있다")
    void itemRules() throws Exception {
      long deleted = item("삭제", "DELETED");
      long archivedPlaced = item("보관됨", "ARCHIVED");
      long archivedFree = item("보관안됨", "ARCHIVED");
      String boardId = createBoard(UUID.randomUUID());
      jdbc.update(
          "INSERT INTO tier_placement (board_id, item_id, tier, sort_key, seq)"
              + " SELECT id, ?, 'S', 'a0', 1 FROM tier_board WHERE board_uid = ?",
          archivedPlaced,
          boardId);
      jdbc.update("UPDATE tier_board SET seq = 1 WHERE board_uid = ?", boardId);
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);

      client.sendTo(
          move(boardId), null, "{\"itemId\":" + deleted + ",\"tier\":\"S\",\"key\":\"b0\"}");
      client.sendTo(move(boardId), null, "{\"itemId\":999999,\"tier\":\"S\",\"key\":\"b0\"}");
      client.sendTo(
          move(boardId), null, "{\"itemId\":" + archivedFree + ",\"tier\":\"S\",\"key\":\"b0\"}");
      client.sendTo(
          move(boardId), null, "{\"itemId\":" + archivedPlaced + ",\"tier\":\"A\",\"key\":\"b0\"}");

      JsonNode moved = awaitEvent(client, boardId, event("move", archivedPlaced));
      Awaitility.await()
          .until(() -> client.count(StompTestClient.errorOfType("item-not-found")) == 3);
      assertThat(moved.get("seq").asLong()).isEqualTo(2);
    }

    @Test
    @DisplayName("주인이 잠그면 settings가 나가고, 주인의 이동도 board-locked로 거절한다")
    void lockedBoardRejectsOwner() throws Exception {
      long frieren = item("프리렌", "ACTIVE");
      UUID owner = UUID.randomUUID();
      String boardId = createBoard(owner);
      StompTestClient client = watching(boardId, owner, null);

      HttpResponse<String> locked =
          tierRequest(
              "PATCH", "/v1/tier-boards/" + boardId + "/settings", "{\"isLocked\":true}", owner);

      assertThat(locked.statusCode()).as(locked.body()).isEqualTo(200);
      JsonNode settings =
          awaitEvent(client, boardId, node -> "settings".equals(node.get("t").asString()));
      assertThat(settings.get("isLocked").asBoolean()).isTrue();
      assertThat(settings.get("isPrivate").asBoolean()).isFalse();

      client.sendTo(
          move(boardId), null, "{\"itemId\":" + frieren + ",\"tier\":\"S\",\"key\":\"a0\"}");

      assertThat(awaitError(client, "board-locked").get("itemId").asLong()).isEqualTo(frieren);
      JsonNode snapshot = json(tierRequest("GET", "/v1/tier-boards/" + boardId, null, null).body());
      assertThat(snapshot.get("seq").asLong()).isZero();
    }

    @Test
    @DisplayName("Redis에 없는 티어표는 RDS 반영본을 올린 뒤 이동하고 새 epoch를 쓴다")
    void loadsFromRds() throws Exception {
      long frieren = item("프리렌", "ACTIVE");
      long dandadan = item("단다단", "ACTIVE");
      String boardId = createBoard(UUID.randomUUID());
      jdbc.update(
          "INSERT INTO tier_placement (board_id, item_id, tier, sort_key, seq)"
              + " SELECT id, ?, 'S', 'a0', 5 FROM tier_board WHERE board_uid = ?",
          dandadan,
          boardId);
      jdbc.update("UPDATE tier_board SET seq = 5 WHERE board_uid = ?", boardId);
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);

      client.sendTo(
          move(boardId), null, "{\"itemId\":" + frieren + ",\"tier\":\"S\",\"key\":\"a0\"}");

      JsonNode moved = awaitEvent(client, boardId, event("move", frieren));
      assertThat(moved.get("seq").asLong()).isEqualTo(6);
      assertThat(moved.get("key").asString()).startsWith("a0").hasSize(6);
      JsonNode snapshot = json(tierRequest("GET", "/v1/tier-boards/" + boardId, null, null).body());
      assertThat(snapshot.get("epoch").asString()).isEqualTo(moved.get("epoch").asString());
      assertThat(snapshot.get("placements")).hasSize(2);
    }

    @Test
    @DisplayName("지운 티어표는 Redis에 없으면 올리지 않고 board-not-found로 거절한다")
    void rejectsMoveOnDeletedBoard() throws Exception {
      long frieren = item("프리렌", "ACTIVE");
      String boardId = createBoard(UUID.randomUUID());
      jdbc.update("UPDATE tier_board SET deleted_at = now() WHERE board_uid = ?", boardId);
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);

      client.sendTo(
          move(boardId), null, "{\"itemId\":" + frieren + ",\"tier\":\"S\",\"key\":\"a0\"}");

      assertThat(awaitError(client, "board-not-found").get("itemId").asLong()).isEqualTo(frieren);
    }
  }

  @Nested
  @DisplayName("채팅")
  class Chat {

    @Test
    @DisplayName("보낸 글을 보는 사람 모두가 받고, 방문자 번호는 싣지 않는다")
    void broadcastsChat() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      UUID visitor = UUID.randomUUID();
      StompTestClient sender = watching(boardId, visitor, "용감한펭귄");
      StompTestClient viewer = watching(boardId, UUID.randomUUID(), null);

      sender.sendTo(chat(boardId), null, "{\"text\":\"  던전밥은 S죠 \",\"nonce\":\"n-1\"}");

      JsonNode seen = awaitEvent(viewer, boardId, chatOf("던전밥은 S죠"));
      assertThat(awaitEvent(sender, boardId, chatOf("던전밥은 S죠"))).isEqualTo(seen);
      assertThat(seen.get("by").asString()).isEqualTo("용감한펭귄");
      assertThat(seen.get("nonce").asString()).isEqualTo("n-1");
      assertThat(seen.get("id").asString()).isNotBlank();
      assertThat(seen.get("sender").asString()).matches("[0-9a-f]{16}");
      assertThat(seen.toString()).doesNotContain(visitor.toString());
    }

    @Test
    @DisplayName("보내는 사람 값은 다시 접속해도 같아 차단이 풀리지 않고, 사람이 다르면 다르다")
    void keepsSenderAcrossConnections() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      UUID visitor = UUID.randomUUID();
      StompTestClient viewer = watching(boardId, UUID.randomUUID(), null);

      watching(boardId, visitor, null).sendTo(chat(boardId), null, "{\"text\":\"첫 연결\"}");
      watching(boardId, visitor, null).sendTo(chat(boardId), null, "{\"text\":\"둘째 연결\"}");
      watching(boardId, UUID.randomUUID(), null)
          .sendTo(chat(boardId), null, "{\"text\":\"다른 사람\"}");

      String first = awaitEvent(viewer, boardId, chatOf("첫 연결")).get("sender").asString();
      String second = awaitEvent(viewer, boardId, chatOf("둘째 연결")).get("sender").asString();
      String other = awaitEvent(viewer, boardId, chatOf("다른 사람")).get("sender").asString();
      assertThat(second).isEqualTo(first);
      assertThat(other).isNotEqualTo(first);
    }

    @Test
    @DisplayName("빈 글·200자 초과·문자열이 아닌 글·JSON이 아닌 본문은 chat-invalid로 거절한다")
    void rejectsMalformedChat() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);

      client.sendTo(chat(boardId), null, "{\"text\":\"   \"}");
      client.sendTo(chat(boardId), null, "{\"text\":\"" + "가".repeat(201) + "\"}");
      client.sendTo(chat(boardId), null, "{\"text\":1}");
      client.sendTo(chat(boardId), null, "{");

      Awaitility.await()
          .until(() -> client.count(StompTestClient.errorOfType("chat-invalid")) == 4);
      assertThat(client.messages(Destinations.tierTopic(boardId))).isEmpty();
    }

    @Test
    @DisplayName("지운 티어표에는 보낼 수 없다")
    void rejectsChatOnDeletedBoard() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      jdbc.update("UPDATE tier_board SET deleted_at = now() WHERE board_uid = ?", boardId);
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);

      client.sendTo(chat(boardId), null, "{\"text\":\"안녕\"}");

      awaitError(client, "chat-board-not-found");
    }

    @Test
    @DisplayName("메시지는 24시간 뒤 사라지게 Redis에 둔다")
    void keepsMessageForADay() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);

      client.sendTo(chat(boardId), null, "{\"text\":\"보관\"}");

      String id = awaitEvent(client, boardId, chatOf("보관")).get("id").asString();
      assertThat(redis.getExpire("cowatch:tier:chat:" + id)).isBetween(86_000L, 86_400L);
    }

    @Test
    @DisplayName("신고는 서버가 가진 원문을 복사해 남기고, 같은 사람의 두 번째 신고와 자기 글 신고는 행이 없다")
    void reportsWithServerCopy() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      UUID writer = UUID.randomUUID();
      UUID reporter = UUID.randomUUID();
      StompTestClient client = watching(boardId, writer, "용감한펭귄");
      client.sendTo(chat(boardId), null, "{\"text\":\"신고 대상\"}");
      String id = awaitEvent(client, boardId, chatOf("신고 대상")).get("id").asString();

      assertThat(reportChat(boardId, id, "{\"reason\":\"ABUSE\"}", reporter).statusCode())
          .isEqualTo(200);
      assertThat(reportChat(boardId, id, "{\"reason\":\"FLOOD\"}", reporter).statusCode())
          .isEqualTo(200);
      assertThat(reportChat(boardId, id, "{\"reason\":\"ABUSE\"}", writer).statusCode())
          .isEqualTo(200);

      Map<String, Object> row = jdbc.queryForMap("SELECT * FROM tier_chat_report");
      assertThat(chatReports()).isEqualTo(1);
      assertThat(row.get("body")).isEqualTo("신고 대상");
      assertThat(row.get("author_name")).isEqualTo("용감한펭귄");
      assertThat(row.get("author_key")).isEqualTo("visitor:" + writer);
      assertThat(row.get("reporter_key")).isEqualTo("visitor:" + reporter);
      assertThat(row.get("reason")).isEqualTo("ABUSE");
      assertThat(row.get("status")).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("없거나 다른 티어표의 메시지 신고도 같은 200이고 행이 없다")
    void ignoresUnknownMessageReports() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      String otherBoard = createBoard(UUID.randomUUID());
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);
      client.sendTo(chat(boardId), null, "{\"text\":\"여기 글\"}");
      String id = awaitEvent(client, boardId, chatOf("여기 글")).get("id").asString();
      UUID reporter = UUID.randomUUID();

      assertThat(
              reportChat(boardId, UUID.randomUUID().toString(), "{\"reason\":\"ABUSE\"}", reporter)
                  .statusCode())
          .isEqualTo(200);
      assertThat(reportChat(otherBoard, id, "{\"reason\":\"ABUSE\"}", reporter).statusCode())
          .isEqualTo(200);

      assertThat(chatReports()).isZero();
    }

    @Test
    @DisplayName("사유가 틀리면 400, 방문자 번호가 없으면 400이다")
    void rejectsBadReports() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      String id = UUID.randomUUID().toString();

      assertThat(reportChat(boardId, id, "{\"reason\":\"abuse\"}", UUID.randomUUID()).statusCode())
          .isEqualTo(400);
      assertThat(reportChat(boardId, id, "{\"reason\":\"ABUSE\"}", null).statusCode())
          .isEqualTo(400);
    }
  }

  @Nested
  @DisplayName("드래그·보는 사람·REST 이벤트")
  class Signals {

    @Test
    @DisplayName("drag는 저장 없이 sid와 함께 보낸 세션까지 모두에게 가고, itemId가 틀리면 버린다")
    void broadcastsDrag() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      StompTestClient dragger = watching(boardId, UUID.randomUUID(), "끄는사람");
      StompTestClient viewer = watching(boardId, UUID.randomUUID(), null);

      dragger.sendTo(drag(boardId), null, "{\"itemId\":12}");
      JsonNode held = awaitEvent(viewer, boardId, event("drag", 12));
      dragger.sendTo(drag(boardId), null, "{\"itemId\":\"x\"}");
      dragger.sendTo(drag(boardId), null, "{\"itemId\":null}");
      JsonNode released =
          awaitEvent(
              viewer,
              boardId,
              node -> "drag".equals(node.get("t").asString()) && node.get("itemId").isNull());

      assertThat(held.get("sid").asString()).matches("[0-9a-f]{8}");
      assertThat(held.get("by").asString()).isEqualTo("끄는사람");
      assertThat(released.get("sid").asString()).isEqualTo(held.get("sid").asString());
      awaitEvent(dragger, boardId, event("drag", 12));
      Thread.sleep(QUIET.toMillis());
      assertThat(viewer.messages(Destinations.tierTopic(boardId))).hasSize(2);
    }

    @Test
    @DisplayName("보는 사람 수 갱신은 이 서버 구독자에게 viewers를 보내고 스냅샷 수와 같다")
    void countsViewers() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      StompTestClient one = watching(boardId, UUID.randomUUID(), null);
      StompTestClient two = watching(boardId, UUID.randomUUID(), null);

      viewerCounter.refreshOnce();

      Predicate<JsonNode> viewers =
          node -> "viewers".equals(node.get("t").asString()) && node.get("count").asLong() == 2;
      awaitEvent(one, boardId, viewers);
      awaitEvent(two, boardId, viewers);
      JsonNode snapshot = json(tierRequest("GET", "/v1/tier-boards/" + boardId, null, null).body());
      assertThat(snapshot.get("viewerCount").asLong()).isEqualTo(2);
    }

    @Test
    @DisplayName("보는 사람 수 갱신은 센 값을 viewer_count에 쓰고, 모두 떠나면 0을 쓴다")
    void copiesViewerCount() throws Exception {
      String boardId = createBoard(UUID.randomUUID());
      StompTestClient one = watching(boardId, UUID.randomUUID(), null);
      StompTestClient two = watching(boardId, UUID.randomUUID(), null);
      String copied = "SELECT viewer_count FROM tier_board WHERE board_uid = ?";

      viewerCounter.refreshOnce();
      assertThat(jdbc.queryForObject(copied, Integer.class, boardId)).isEqualTo(2);

      one.close();
      two.close();
      Awaitility.await().until(() -> tierSessions.count() == 0);
      viewerCounter.refreshOnce();

      assertThat(jdbc.queryForObject(copied, Integer.class, boardId)).isZero();
    }

    @Test
    @DisplayName("주인이 제목을 바꾸면 title, 댓글을 쓰면 comment 이벤트가 나간다")
    void restWritesPublishEvents() throws Exception {
      UUID owner = UUID.randomUUID();
      String boardId = createBoard(owner);
      StompTestClient client = watching(boardId, UUID.randomUUID(), null);

      HttpResponse<String> renamed =
          tierRequest("PATCH", "/v1/tier-boards/" + boardId, "{\"title\":\"새 제목\"}", owner);
      HttpResponse<String> written =
          tierRequest(
              "POST",
              "/v1/tier-boards/" + boardId + "/comments",
              "{\"body\":\"좋아요\",\"guestName\":\"손님\",\"password\":\"1234\"}",
              null);

      assertThat(renamed.statusCode()).isEqualTo(200);
      assertThat(written.statusCode()).as(written.body()).isEqualTo(200);
      long commentId = json(written.body()).get("id").asLong();
      JsonNode title =
          awaitEvent(client, boardId, node -> "title".equals(node.get("t").asString()));
      JsonNode comment =
          awaitEvent(client, boardId, node -> "comment".equals(node.get("t").asString()));
      assertThat(title.get("title").asString()).isEqualTo("새 제목");
      assertThat(comment.get("id").asLong()).isEqualTo(commentId);
      assertThat(comment.get("parentId").isNull()).isTrue();
    }
  }

  @Test
  @DisplayName("끊긴 티어표 세션은 IP 자리와 바인딩 참조를 돌려준다")
  void disconnectReleases() throws Exception {
    String boardId = createBoard(UUID.randomUUID());
    StompTestClient client = watching(boardId, UUID.randomUUID(), null);

    client.close();

    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> binding.released(boardId) == 1);
    assertThat(tierSessions.count()).isZero();
    assertThat(lifecycle.calls).isEmpty();
  }
}
