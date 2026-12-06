package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 채팅 방 설정 REST {@code GET}·{@code PUT /v1/rooms/{roomId}/chat-settings} — SPEC-FDH-237-join-api §4
 * 케이스 17~20. 고정 방 R1의 방장은 U1, 참여는 U1·U2·U3이다.
 */
class ChatRoomSettingIntegrationTest extends ChatIntegrationTestSupport {

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void clearSettings() {
    jdbc.update("DELETE FROM chat_room_setting");
  }

  @Test
  @DisplayName("케이스 17 — 행이 없으면 참여자에게 {\"joinNotice\":true}를 주고 캐시를 막는다")
  void defaultsToOn() throws Exception {
    HttpResponse<String> response = get(U2, R1);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree("{\"joinNotice\":true}"));
    assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
  }

  @Test
  @DisplayName("케이스 17 — 행이 false면 false를 준다")
  void readsStoredValue() throws Exception {
    jdbc.update(
        "INSERT INTO chat_room_setting (room_id, join_notice_enabled, updated_at) VALUES (?, false, now())",
        R1);

    assertThat(JSON.readTree(get(U2, R1).body()).get("joinNotice").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("케이스 18 — 방장이 false를 두 번 PUT해도 둘 다 200이고 행은 하나다")
  void hostPutIsIdempotent() throws Exception {
    HttpResponse<String> first = put(U1, R1, "{\"joinNotice\":false}");
    HttpResponse<String> second = put(U1, R1, "{\"joinNotice\":false}");

    for (HttpResponse<String> response : java.util.List.of(first, second)) {
      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree("{\"joinNotice\":false}"));
      assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    }
    assertThat(rowCount()).isEqualTo(1);
    assertThat(JSON.readTree(get(U2, R1).body()).get("joinNotice").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("케이스 19 — 방장이 아닌 참가자의 PUT은 403 not-host이고 행을 바꾸지 않는다")
  void rejectsNonHost() throws Exception {
    assertProblem(put(U2, R1, "{\"joinNotice\":false}"), 403, "not-host");

    assertThat(rowCount()).isZero();
  }

  @Test
  @DisplayName("케이스 20 — 위임받은 새 방장은 PUT할 수 있고 옛 방장은 not-host다")
  void followsHostChange() throws Exception {
    assertThat(post("/stub/rooms/" + R1 + "/host", "{\"userId\":\"" + U2 + "\"}").statusCode())
        .isEqualTo(200);

    assertThat(put(U2, R1, "{\"joinNotice\":false}").statusCode()).isEqualTo(200);
    assertProblem(put(U1, R1, "{\"joinNotice\":true}"), 403, "not-host");
  }

  static Stream<Arguments> deniedRooms() {
    return Stream.of(
        Arguments.of("비참여", R2, U1, 403, "not-a-member"),
        Arguments.of("종료된 방", R3, U1, 409, "room-ended"),
        Arguments.of("없는 방", "r_ffffffffffff7fff8fffffffffffffff", U1, 404, "room-not-found"));
  }

  @ParameterizedTest(name = "{0}이면 GET {3} {4}")
  @MethodSource("deniedRooms")
  @DisplayName("참여 확인에 걸린 GET은 그 슬러그로 거부한다")
  void rejectsGetByRoomAccess(String label, String roomId, UUID userId, int status, String type)
      throws Exception {
    assertProblem(get(userId, roomId), status, type);
  }

  @ParameterizedTest(name = "{0}이면 PUT {3} {4}")
  @MethodSource("deniedRooms")
  @DisplayName("참여 확인에 걸린 PUT은 방장 확인 전에 GET과 같은 슬러그로 거부하고 행을 쓰지 않는다")
  void rejectsPutByRoomAccess(String label, String roomId, UUID userId, int status, String type)
      throws Exception {
    assertProblem(put(userId, roomId, "{\"joinNotice\":false}"), status, type);

    assertThat(rowCount()).isZero();
  }

  @ParameterizedTest(name = "본문 {0}")
  @ValueSource(
      strings = {
        "{}",
        "{\"joinNotice\":null}",
        "{\"joinNotice\":\"false\"}",
        "{\"joinNotice\":0}",
        "hello"
      })
  @DisplayName("joinNotice가 JSON 불리언이 아니면 400 invalid-request이고 행을 만들지 않는다")
  void rejectsNonBoolean(String body) throws Exception {
    assertProblem(put(U1, R1, body), 400, "invalid-request");

    assertThat(rowCount()).isZero();
  }

  private void assertProblem(HttpResponse<String> response, int status, String type) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
    assertThat(JSON.readTree(response.body()).get("type").asString()).isEqualTo(type);
  }

  private int rowCount() {
    return jdbc.queryForObject("SELECT count(*) FROM chat_room_setting", Integer.class);
  }

  private HttpResponse<String> get(UUID userId, String roomId) throws Exception {
    return http.send(
        HttpRequest.newBuilder(uri(roomId))
            .header("Authorization", "Bearer " + TestTokens.access(userId))
            .GET()
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> put(UUID userId, String roomId, String body) throws Exception {
    return http.send(
        HttpRequest.newBuilder(uri(roomId))
            .header("Authorization", "Bearer " + TestTokens.access(userId))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private URI uri(String roomId) {
    return URI.create("http://localhost:" + port + "/v1/rooms/" + roomId + "/chat-settings");
  }
}
