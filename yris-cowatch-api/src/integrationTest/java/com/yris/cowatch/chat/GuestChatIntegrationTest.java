package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.profile.GuestRoomNames;
import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import tools.jackson.databind.JsonNode;

/**
 * 비회원의 채팅 — 입장 알림·채팅 방송·최근 대화에 그 방에서 쓰는 비회원 이름과 식별 코드가 나온다. 이름은 방마다 다르고(입장 때 정한 방 이름), 토큰의 이름이 아니다.
 * 대체 프로파일이라 방 이름은 core 없이 짓는다.
 */
class GuestChatIntegrationTest extends ChatIntegrationTestSupport {

  private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-0000000000aa");
  private static final String NICKNAME = "졸린고양이";
  private static final String CODE = "004213";
  private static final String GUEST_TOKEN = TestTokens.guestAccess(GUEST, NICKNAME, CODE);

  private final HttpClient http = HttpClient.newHttpClient();

  @Autowired GuestRoomNames roomNames;

  /** 방 설정을 비운다 — 앞서 돈 다른 클래스가 R1의 입장 알림을 끈 행을 남겨도 이 시험들은 입장 알림이 켜진 방에서 돈다. */
  @BeforeEach
  void clearRoomSettings() {
    jdbc.update("DELETE FROM chat_room_setting");
  }

  private HttpResponse<String> guestJoin(String roomId) throws Exception {
    return http.send(
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/v1/rooms/" + roomId + "/join"))
            .header("Authorization", "Bearer " + GUEST_TOKEN)
            .POST(HttpRequest.BodyPublishers.noBody())
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> guestJoinPrivate(String roomId, String joinCode) throws Exception {
    return http.send(
        HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/v1/rooms/" + roomId + "/join"))
            .header("Authorization", "Bearer " + GUEST_TOKEN)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"joinCode\":\"" + joinCode + "\"}"))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  /** 그 방에서 쓰는 비회원 이름 — 입장 때 정해 둔 것이다. */
  private com.yris.cowatch.common.profile.DisplayName roomName(String roomId) {
    return roomNames.names(roomId, List.of(GUEST)).get(GUEST);
  }

  private static void assertName(
      JsonNode element,
      String nickname,
      String code,
      com.yris.cowatch.common.profile.DisplayName name) {
    assertThat(element.get(nickname).asString()).isEqualTo(name.nickname());
    assertThat(element.get(code).asString()).isEqualTo(name.nicknameCode());
  }

  private JsonNode historyMessage(String roomId, String text) throws Exception {
    HttpResponse<String> history = getMessages(roomId, U1);
    assertThat(history.statusCode()).isEqualTo(200);
    return StreamSupport.stream(JSON.readTree(history.body()).get("messages").spliterator(), false)
        .filter(message -> message.get("text").isString())
        .filter(message -> text.equals(message.get("text").asString()))
        .findFirst()
        .orElseThrow();
  }

  @Test
  @DisplayName("비회원이 들어오면 입장 알림이 토큰의 이름이 아니라 그 방 이름·식별 코드로 방송된다")
  void joinNoticeCarriesGuestName() throws Exception {
    Client u1 = connect(U1).subscribeChat(R1);

    assertThat(guestJoin(R1).statusCode()).isEqualTo(200);

    com.yris.cowatch.common.profile.DisplayName name = roomName(R1);
    assertThat(name).isNotNull();
    assertThat(name.nickname()).isNotEqualTo(NICKNAME);
    JsonNode element = u1.nextChat();
    assertThat(element).isNotNull();
    assertThat(element.get("t").asString()).isEqualTo("join");
    assertThat(element.get("u").asString()).isEqualTo(GUEST.toString());
    assertName(element, "n", "k", name);
  }

  @Test
  @DisplayName("같은 비회원이 방 A와 방 B에서 이름이 다르고, A에 다시 들어오면 같은 이름이며 A의 지난 메시지·방 B의 입장 알림도 각 방 이름 그대로다")
  void namesDifferPerRoomAndStayInRoom() throws Exception {
    Client u1 = connect(U1).subscribeChat(R1);
    assertThat(guestJoin(R1).statusCode()).isEqualTo(200);
    assertThat(u1.nextChat().get("t").asString()).isEqualTo("join");
    com.yris.cowatch.common.profile.DisplayName inA = roomName(R1);
    Client guest = connectWithToken(GUEST_TOKEN).subscribeChat(R1);
    guest.sendText(R1, "guestA01", "방 A의 글");
    u1.nextChat();

    assertThat(
            guestJoinPrivate(R2, com.yris.cowatch.common.stub.StubFixtures.R2_JOIN_CODE)
                .statusCode())
        .isEqualTo(200);
    com.yris.cowatch.common.profile.DisplayName inB = roomName(R2);
    assertThat(guestJoin(R1).statusCode()).isEqualTo(200);

    assertThat(inB).isNotNull().isNotEqualTo(inA);
    assertThat(roomName(R1)).isEqualTo(inA);
    JsonNode sender = historyMessage(R1, "방 A의 글").get("sender");
    assertThat(sender.get("nickname").asString()).isEqualTo(inA.nickname());
    assertThat(sender.get("nicknameCode").asString()).isEqualTo(inA.nicknameCode());
  }

  @Test
  @DisplayName("비회원이 보낸 채팅은 방 사람들에게 그 방 이름·식별 코드로 방송되고 최근 대화에도 그 이름으로 나온다")
  void chatAndHistoryCarryGuestName() throws Exception {
    Client u1 = connect(U1).subscribeChat(R1);
    assertThat(guestJoin(R1).statusCode()).isEqualTo(200);
    // 입장 알림은 입장 뒤 따로 방송된다 — 그것이 닿은 다음에 비회원이 구독해야 비회원의 첫 원소가 자기 채팅이다.
    assertThat(u1.nextChat().get("t").asString()).isEqualTo("join");
    Client guest = connectWithToken(GUEST_TOKEN).subscribeChat(R1);

    guest.sendText(R1, "guest001", "안녕하세요");

    com.yris.cowatch.common.profile.DisplayName name = roomName(R1);
    for (Client receiver : List.of(u1, guest)) {
      JsonNode element = receiver.nextChat();
      assertThat(element).isNotNull();
      assertThat(element.get("u").asString()).isEqualTo(GUEST.toString());
      assertName(element, "n", "k", name);
      assertThat(element.get("b").asString()).isEqualTo("안녕하세요");
    }

    JsonNode sent = historyMessage(R1, "안녕하세요");
    assertThat(sent.get("sender").get("userId").asString()).isEqualTo(GUEST.toString());
    assertThat(sent.get("sender").get("nickname").asString()).isEqualTo(name.nickname());
    assertThat(sent.get("sender").get("nicknameCode").asString()).isEqualTo(name.nicknameCode());
  }

  @Test
  @DisplayName("회원·비회원이 쓴 채팅과 입장 항목 모두에 expiresAt(저장 시각 + 90일, 숫자)을 싣는다")
  void storesExpiryOnEveryItem() throws Exception {
    Client u1 = connect(U1).subscribeChat(R1);
    // 입장 항목도 재므로 기준 시각을 입장 앞에서 잡는다 — 뒤에서 잡으면 초 경계에서 입장 항목이 범위 밖으로 떨어진다.
    long before = Instant.now().plus(Duration.ofDays(90)).getEpochSecond();
    assertThat(guestJoin(R1).statusCode()).isEqualTo(200);
    assertThat(u1.nextChat().get("t").asString()).isEqualTo("join");
    Client guest = connectWithToken(GUEST_TOKEN).subscribeChat(R1);

    guest.sendText(R1, "guest002", "비회원 글");
    u1.nextChat();
    u1.sendText(R1, "member01", "회원 글");
    u1.nextChat();

    long after = Instant.now().plus(Duration.ofDays(90)).getEpochSecond();
    List<Map<String, AttributeValue>> items = items(R1);
    assertThat(items).hasSize(3);
    assertThat(items)
        .allSatisfy(
            item -> assertThat(Long.parseLong(item.get("expiresAt").n())).isBetween(before, after));
    assertThat(items)
        .extracting(item -> item.get("userId").s())
        .containsExactlyInAnyOrder(GUEST.toString(), GUEST.toString(), U1.toString());
  }

  @Test
  @DisplayName("만료 칸이 있어도 최근 대화와 신고는 그대로 된다")
  void expiryDoesNotAffectReadersOrReports() throws Exception {
    assertThat(guestJoin(R1).statusCode()).isEqualTo(200);
    Client u1 = connect(U1).subscribeChat(R1);
    Client guest = connectWithToken(GUEST_TOKEN).subscribeChat(R1);
    guest.sendText(R1, "guest003", "신고할 글");
    String messageId = null;
    for (int i = 0; i < 3 && messageId == null; i++) {
      // 입장 알림이 비회원 글보다 먼저 닿을 수 있다 — 요청 ID로 비회원 글을 고른다.
      JsonNode element = u1.nextChat();
      if (element != null && "guest003".equals(textOf(element, "c"))) {
        messageId = element.get("i").asString();
      }
    }
    assertThat(messageId).isNotNull();

    JsonNode messages = JSON.readTree(getMessages(R1, U1).body()).get("messages");
    assertThat(
            StreamSupport.stream(messages.spliterator(), false)
                .map(m -> m.get("messageId").asString()))
        .contains(messageId);
    HttpResponse<String> report =
        http.send(
            HttpRequest.newBuilder(
                    URI.create(
                        "http://localhost:"
                            + port
                            + "/v1/rooms/"
                            + R1
                            + "/messages/"
                            + messageId
                            + "/reports"))
                .header("Authorization", "Bearer " + TestTokens.access(U1))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"reason\":\"ADVERTISING\"}"))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(report.statusCode()).as(report.body()).isBetween(200, 299);
  }

  private static String textOf(JsonNode element, String field) {
    JsonNode value = element.get(field);
    return value == null || !value.isString() ? null : value.asString();
  }
}
