package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.security.AccessTokenVerifier;
import com.yris.cowatch.common.security.VerifiedAccessToken;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 채팅 테스트 클라이언트가 기대는 서버 쪽 — 페이지 서빙, 토큰 발급, 방 조작 API와 그 이벤트·종료 코드. */
class ChatTestClientIntegrationTest extends ChatIntegrationTestSupport {

  private final HttpClient http = HttpClient.newHttpClient();

  @Autowired AccessTokenVerifier tokens;

  @Nested
  @DisplayName("페이지 서빙")
  class Serving {

    @Test
    @DisplayName("stub 프로파일에서 /stub/chat-test/는 페이지를, 스크립트·벤더 파일은 그대로 준다")
    void servesPage() throws Exception {
      HttpResponse<String> page = get("/stub/chat-test/");
      assertThat(page.statusCode()).isEqualTo(200);
      assertThat(page.body()).contains("<title>채팅 테스트 클라이언트</title>");
      assertThat(get("/stub/chat-test/app.js").statusCode()).isEqualTo(200);
      assertThat(get("/stub/chat-test/vendor/stomp.umd.min.js").body())
          .startsWith("/*! @stomp/stompjs 7.3.0 | Apache License 2.0");
    }

    @Test
    @DisplayName("페이지가 클린챗 스크립트를 싣고, 그 파일을 그대로 준다(FDH-240)")
    void servesCleanbotScript() throws Exception {
      assertThat(get("/stub/chat-test/").body()).contains("<script src=\"cleanbot.js\"></script>");
      assertThat(get("/stub/chat-test/cleanbot.js").statusCode()).isEqualTo(200);
    }
  }

  @Nested
  @DisplayName("토큰 발급")
  class Tokens {

    @Test
    @DisplayName("U1은 U1의 액세스 토큰을 받고, 그 토큰으로 접속·구독할 수 있다")
    void issuesAccessToken() throws Exception {
      HttpResponse<String> response = post("/stub/tokens", "{\"user\":\"U1\"}");

      assertThat(response.statusCode()).isEqualTo(200);
      JsonNode token = JSON.readTree(response.body());
      assertThat(tokens.verify(token.get("accessToken").asString()))
          .contains(VerifiedAccessToken.member(U1));
      assertThat(Instant.parse(token.get("expiresAt").asString())).isAfter(Instant.now());
      connectWithToken(token.get("accessToken").asString()).subscribeChat(R1);
    }

    @ParameterizedTest(name = "본문 {0}")
    @ValueSource(strings = {"{\"user\":\"U9\"}", "{}"})
    @DisplayName("고정 사용자가 아니면 400 invalid-request로 거부한다")
    void rejectsUnknownUser(String body) throws Exception {
      assertProblem(post("/stub/tokens", body), 400, "invalid-request");
    }
  }

  @Nested
  @DisplayName("방 조작")
  class RoomControl {

    @Test
    @DisplayName("방장 변경은 방 알림 목적지로 room.host-changed 봉투를 보내고 방장 버전을 올린다")
    void announcesHostChange() throws Exception {
      BlockingQueue<JsonNode> events = roomEvents(connect(U3), R1);

      assertThat(post("/stub/rooms/" + R1 + "/host", userBody(U2)).statusCode()).isEqualTo(200);

      JsonNode event = events.poll(5, TimeUnit.SECONDS);
      assertThat(event.get("type").asString()).isEqualTo("room.host-changed");
      assertThat(event.get("roomId").asString()).isEqualTo(R1);
      assertThat(event.get("eventId").asString()).startsWith("e_");
      assertThat(Instant.parse(event.get("at").asString())).isBeforeOrEqualTo(Instant.now());
      JsonNode payload = event.get("payload");
      assertThat(payload.get("host").get("userId").asString()).isEqualTo(U2.toString());
      assertThat(payload.get("host").get("nickname").asString()).isEqualTo("영표");
      assertThat(payload.get("host").get("nicknameCode").asString()).isEqualTo("000412");
      assertThat(payload.get("reason").asString()).isEqualTo("GRACE_EXPIRED");
      assertThat(payload.get("hostVersion").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("참여자가 아닌 사용자를 방장으로 지정하면 403 not-a-member로 거부하고 이벤트를 보내지 않는다")
    void rejectsNonMemberHost() throws Exception {
      BlockingQueue<JsonNode> events = roomEvents(connect(U2), R2);

      HttpResponse<String> response = post("/stub/rooms/" + R2 + "/host", userBody(U1));

      assertThat(response.statusCode()).isEqualTo(403);
      assertThat(JSON.readTree(response.body()).get("type").asString()).isEqualTo("not-a-member");
      assertThat(events.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    @DisplayName("방을 끝내면 방 알림 목적지로 room.ended를 보내고 연결은 남기며 이후 조회를 409로 거부한다")
    void endsRoom() throws Exception {
      Client u1 = connect(U1);
      BlockingQueue<JsonNode> events = roomEvents(u1, R1);
      u1.subscribeChat(R1);

      assertThat(post("/stub/rooms/" + R1 + "/end", "").statusCode()).isEqualTo(200);

      JsonNode event = events.poll(5, TimeUnit.SECONDS);
      assertThat(event.get("type").asString()).isEqualTo("room.ended");
      assertThat(event.get("payload").get("reason").asString()).isEqualTo("EPISODE_COMPLETED");
      u1.assertStaysOpen();
      assertThat(getMessages(R1, U1).statusCode()).isEqualTo(409);
    }

    @Test
    @DisplayName("초기화는 진행 중인 방마다 사유 RESET으로 끝내 room.ended를 보내고 연결은 남긴다")
    void resetsRooms() throws Exception {
      Client u1 = connect(U1);
      BlockingQueue<JsonNode> r1Events = roomEvents(u1, R1);
      Client u2 = connect(U2);
      BlockingQueue<JsonNode> r2Events = roomEvents(u2, R2);

      assertThat(post("/stub/reset", "").statusCode()).isEqualTo(200);

      for (BlockingQueue<JsonNode> events : List.of(r1Events, r2Events)) {
        assertThat(events.poll(5, TimeUnit.SECONDS).get("payload").get("reason").asString())
            .isEqualTo("RESET");
      }
      u1.assertStaysOpen();
      u2.assertStaysOpen();
    }

    @Test
    @DisplayName("초기화는 끝난 방을 다시 열어 조회할 수 있게 한다")
    void reopensEndedRooms() throws Exception {
      assertThat(post("/stub/rooms/" + R1 + "/end", "").statusCode()).isEqualTo(200);

      assertThat(post("/stub/reset", "").statusCode()).isEqualTo(200);

      assertThat(getMessages(R1, U1).statusCode()).isEqualTo(200);
    }

    static Stream<Arguments> invalidControls() {
      return Stream.of(
          Arguments.of("강퇴 대상 없음", "/stub/rooms/" + R1 + "/kick", "{}", 400, "invalid-request"),
          Arguments.of("방장 대상 없음", "/stub/rooms/" + R1 + "/host", "{}", 400, "invalid-request"),
          Arguments.of(
              "없는 방",
              "/stub/rooms/r_ffffffffffff7fff8fffffffffffffff/host",
              userBody(U2),
              404,
              "room-not-found"),
          Arguments.of(
              "없는 방 강퇴",
              "/stub/rooms/r_ffffffffffff7fff8fffffffffffffff/kick",
              userBody(U2),
              404,
              "room-not-found"),
          Arguments.of("끝난 방", "/stub/rooms/" + R3 + "/host", userBody(U2), 409, "room-ended"),
          Arguments.of("끝난 방 강퇴", "/stub/rooms/" + R3 + "/kick", userBody(U2), 409, "room-ended"),
          Arguments.of("비참여 대상", "/stub/rooms/" + R2 + "/kick", userBody(U1), 403, "not-a-member"));
    }

    @ParameterizedTest(name = "{0}이면 {3} {4}로 거부한다")
    @MethodSource("invalidControls")
    @DisplayName("대상이 없거나 맞지 않는 조작은 거부한다")
    void rejectsInvalidControl(String label, String path, String body, int status, String type)
        throws Exception {
      assertProblem(post(path, body), status, type);
    }

    @Test
    @DisplayName("구독하지 않은 끝난 방으로 보낸 메시지는 not-a-member로 거절한다 — 전송 검사는 로컬 구독 표만 본다")
    void rejectsSendToEndedRoom() throws Exception {
      Client u1 = connect(U1);

      u1.sendText(R3, "ended123", "끝난 방");

      JsonNode error = u1.nextError();
      assertThat(error.get("type").asString()).isEqualTo("not-a-member");
      assertThat(error.get("status").asInt()).isEqualTo(403);
      assertThat(error.get("requestId").asString()).isEqualTo("ended123");
    }

    @Test
    @DisplayName("비참여자의 채팅 구독은 not-a-member로 통지하고 연결은 남긴다")
    void closesRejectedSubscription() throws Exception {
      Client outsider = connect(U1);

      outsider.subscribeChatWithoutReceipt(R2);

      JsonNode error = outsider.nextError();
      assertThat(error.get("type").asString()).isEqualTo("not-a-member");
      assertThat(error.get("destination").asString()).isEqualTo("/topic/rooms/" + R2 + "/chat");
      outsider.assertStaysOpen();
    }
  }

  /** 방 알림 목적지를 구독하고 받은 봉투를 쌓을 큐를 돌려준다. 접속 상태가 구독마다 내는 시청자 수 이벤트는 거른다 — 이 테스트가 보는 방 조작 이벤트만 남긴다. */
  private BlockingQueue<JsonNode> roomEvents(Client client, String roomId)
      throws InterruptedException {
    BlockingQueue<JsonNode> events =
        new LinkedBlockingQueue<>() {
          @Override
          public boolean add(JsonNode event) {
            return "room.viewer-count".equals(event.path("type").asString()) || super.add(event);
          }
        };
    client.subscribe("/topic/rooms/" + roomId + "/room", events);
    return events;
  }

  private static void assertProblem(HttpResponse<String> response, int status, String type) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(JSON.readTree(response.body()).get("type").asString()).isEqualTo(type);
  }

  private static String userBody(UUID userId) {
    return "{\"userId\":\"" + userId + "\"}";
  }

  private HttpResponse<String> get(String path) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
        HttpResponse.BodyHandlers.ofString());
  }
}
