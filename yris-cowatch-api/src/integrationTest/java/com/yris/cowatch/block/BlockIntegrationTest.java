package com.yris.cowatch.block;

import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.profile.GuestRoomNames;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.service.StubRoomFixtures;
import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 차단 REST 네 개 — SPEC-FDH-243-block-api §4 통합 케이스 1~12와 SPEC-FDH-243-block-list §4 통합 케이스 1~9. stub
 * 프로파일(테스트 액세스 토큰 · 고정 닉네임) + Testcontainers PostgreSQL에 실제 HTTP로 요청한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("stub")
@Import(TestcontainersConfiguration.class)
class BlockIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  @LocalServerPort int port;
  @Autowired JdbcTemplate jdbc;
  @Autowired DatabaseCleaner databaseCleaner;
  @Autowired StubRoomFixtures fixtures;
  @Autowired GuestRoomNames roomNames;

  private final HttpClient http = HttpClient.newHttpClient();

  @AfterEach
  void clearTables() {
    databaseCleaner.clear();
  }

  @Nested
  @DisplayName("차단")
  class Block {

    @Test
    @DisplayName("1 — 차단하면 본문 없는 200이고 행 하나가 생긴다")
    void blocks() throws Exception {
      HttpResponse<String> response = put(U1, U2.toString());

      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(response.body()).isEmpty();
      assertThat(
              jdbc.queryForMap(
                  "SELECT blocker_user_id, blocked_user_id, created_at IS NOT NULL AS stamped"
                      + " FROM user_block"))
          .containsEntry("blocker_user_id", U1)
          .containsEntry("blocked_user_id", U2)
          .containsEntry("stamped", true);
    }

    @Test
    @DisplayName("2 — 다른 기기에서 같은 대상을 다시 차단해도 200이고 행은 하나, 목록에 있다")
    void blocksAgainFromAnotherDevice() throws Exception {
      assertThat(put(U3, U1.toString()).statusCode()).isEqualTo(200);
      assertThat(put(U3, U1.toString()).statusCode()).isEqualTo(200);

      assertThat(rowCount()).isEqualTo(1);
      assertThat(listOf(U3)).containsExactly(U1.toString());
    }

    @Test
    @DisplayName("3 — 같은 대상을 동시에 10번 차단하면 모두 200이고 행은 하나다")
    void blocksConcurrently() throws Exception {
      CountDownLatch start = new CountDownLatch(1);
      List<CompletableFuture<Integer>> requests = new ArrayList<>();
      try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
        for (int i = 0; i < 10; i++) {
          requests.add(
              CompletableFuture.supplyAsync(
                  () -> {
                    try {
                      start.await();
                      return put(U1, U2.toString()).statusCode();
                    } catch (Exception e) {
                      throw new IllegalStateException(e);
                    }
                  },
                  pool));
        }
        start.countDown();
        assertThat(requests.stream().map(CompletableFuture::join)).containsOnly(200);
      }
      assertThat(rowCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("4 — 자기 자신은 400 chat-block-self로 거부하고 행을 만들지 않는다")
    void rejectsSelf() throws Exception {
      assertProblem(put(U1, U1.toString()), 400, "chat-block-self");
      assertThat(rowCount()).isZero();
    }

    @Test
    @DisplayName("5 — 대상이 UUID가 아니면 400 invalid-request이고 행을 만들지 않는다")
    void rejectsNonUuid() throws Exception {
      assertProblem(put(U1, "abc"), 400, "invalid-request");
      assertThat(rowCount()).isZero();
    }

    @Test
    @DisplayName("12 — 방 참여가 없는 사용자도 차단하고 목록을 받는다")
    void ignoresRoomMembership() throws Exception {
      assertThat(put(U4, U1.toString()).statusCode()).isEqualTo(200);
      assertThat(listOf(U4)).containsExactly(U1.toString());
    }
  }

  /** 비회원 차단의 목록 이름 — 차단한 방에서 보이던 그 방의 비회원 이름으로 보인다. 방은 대상이 그 방의 비회원이고 둘 다 그 방 참여자일 때만 남는다. */
  @Nested
  @DisplayName("비회원 차단의 방 이름")
  class GuestRoomName {

    private final UUID guest = UUID.fromString("00000000-0000-7000-8000-0000000000b1");

    @BeforeEach
    void guestJoinsR1() throws Exception {
      fixtures.reset();
      assertThat(join(TestTokens.access(U1), StubFixtures.R1).statusCode()).isEqualTo(200);
      assertThat(join(TestTokens.access(U2), StubFixtures.R1).statusCode()).isEqualTo(200);
      assertThat(
              join(TestTokens.guestAccess(guest, "졸린고양이", "004213"), StubFixtures.R1).statusCode())
          .isEqualTo(200);
    }

    private HttpResponse<String> join(String token, String roomId) throws Exception {
      return send(
          HttpRequest.newBuilder(uri("/v1/rooms/" + roomId + "/join"))
              .header("Authorization", "Bearer " + token)
              .POST(HttpRequest.BodyPublishers.noBody()));
    }

    private HttpResponse<String> putInRoom(UUID user, UUID target, String roomId) throws Exception {
      return send(
          authorized(user, "/v1/blocked-users/" + target)
              .header("Content-Type", "application/json")
              .PUT(HttpRequest.BodyPublishers.ofString("{\"roomId\":\"" + roomId + "\"}")));
    }

    private String storedRoom(UUID target) {
      return jdbc.queryForObject(
          "SELECT room_id FROM user_block WHERE blocked_user_id = ?", String.class, target);
    }

    private JsonNode profileOf(UUID user, UUID target) throws Exception {
      for (JsonNode item : JSON.readTree(getProfiles(user).body()).get("items")) {
        if (item.get("userId").asString().equals(target.toString())) {
          return item;
        }
      }
      throw new AssertionError("no profile for " + target);
    }

    @Test
    @DisplayName("같은 방의 비회원을 그 방에서 차단하면 방을 남기고, 목록에 그 방의 비회원 이름이 나온다")
    void listsGuestByRoomName() throws Exception {
      assertThat(putInRoom(U1, guest, StubFixtures.R1).statusCode()).isEqualTo(200);

      com.yris.cowatch.common.profile.DisplayName name =
          roomNames.names(StubFixtures.R1, List.of(guest)).get(guest);
      assertThat(storedRoom(guest)).isEqualTo(StubFixtures.R1);
      JsonNode profile = profileOf(U1, guest);
      assertThat(profile.get("nickname").asString()).isEqualTo(name.nickname());
      assertThat(profile.get("nicknameCode").asString()).isEqualTo(name.nicknameCode());
      assertThat(name.nickname()).isNotEqualTo("졸린고양이");
    }

    @Test
    @DisplayName("차단한 회원이 참여하지 않은 방 번호면 방을 남기지 않고 이름이 없다")
    void dropsRoomTheBlockerIsNotIn() throws Exception {
      UUID outsider = UUID.randomUUID();

      assertThat(putInRoom(outsider, guest, StubFixtures.R1).statusCode()).isEqualTo(200);

      assertThat(storedRoom(guest)).isNull();
      JsonNode profile = profileOf(outsider, guest);
      assertThat(profile.get("nickname").isNull()).isTrue();
      assertThat(profile.get("nicknameCode").isNull()).isTrue();
    }

    @Test
    @DisplayName("roomId 없이 비회원을 차단해도 되고, 이름은 없다 — 명부·토큰의 이름으로 대신하지 않는다")
    void blocksGuestWithoutRoom() throws Exception {
      assertThat(put(U1, guest.toString()).statusCode()).isEqualTo(200);

      assertThat(storedRoom(guest)).isNull();
      assertThat(profileOf(U1, guest).get("nickname").isNull()).isTrue();
    }

    @Test
    @DisplayName("회원을 같은 방에서 차단하면 방을 남기지 않고 이름은 회원 이름 그대로다")
    void keepsNoRoomForMember() throws Exception {
      assertThat(putInRoom(U1, U2, StubFixtures.R1).statusCode()).isEqualTo(200);

      assertThat(storedRoom(U2)).isNull();
      assertThat(profileOf(U1, U2).get("nickname").asString()).isEqualTo("영표");
    }
  }

  @Nested
  @DisplayName("목록")
  class Listing {

    @Test
    @DisplayName("10 — 차단이 없으면 빈 배열이고 캐시를 막는다")
    void emptyList() throws Exception {
      HttpResponse<String> response = get(U1);

      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(response.body()).isEqualTo("{\"userIds\":[]}");
      assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    }

    @Test
    @DisplayName("11 — 각자 자기가 차단한 목록만 받는다")
    void ownListOnly() throws Exception {
      put(U1, U2.toString());
      put(U1, U3.toString());
      put(U2, U1.toString());

      assertThat(listOf(U1)).containsExactlyInAnyOrder(U2.toString(), U3.toString());
      assertThat(listOf(U2)).containsExactly(U1.toString());
    }
  }

  @Nested
  @DisplayName("해제 — block-list")
  class Unblock {

    @Test
    @DisplayName("block-list 1 — 해제하면 본문 없는 200이고 행이 지워져 목록에서 빠진다")
    void unblocks() throws Exception {
      put(U1, U2.toString());

      HttpResponse<String> response = delete(U1, U2.toString());

      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(response.body()).isEmpty();
      assertThat(rowCount()).isZero();
      assertThat(listOf(U1)).isEmpty();
    }

    @Test
    @DisplayName("block-list 2 — 지울 행이 없는 해제(차단한 적 없음 · 다시 해제 · 자기 자신)도 200이다")
    void unblocksNothing() throws Exception {
      assertThat(delete(U1, U2.toString()).statusCode()).isEqualTo(200);
      assertThat(delete(U1, U2.toString()).statusCode()).isEqualTo(200);
      assertThat(delete(U1, U1.toString()).statusCode()).isEqualTo(200);

      assertThat(rowCount()).isZero();
    }

    @Test
    @DisplayName("block-list 3 — 대상이 UUID가 아니면 400 invalid-request")
    void rejectsNonUuid() throws Exception {
      assertProblem(delete(U1, "abc"), 400, "invalid-request");
    }

    @Test
    @DisplayName("block-list 5 — 다른 사용자가 같은 대상을 차단한 행은 지우지 않는다")
    void keepsOthersBlock() throws Exception {
      put(U1, U2.toString());
      put(U3, U2.toString());

      assertThat(delete(U1, U2.toString()).statusCode()).isEqualTo(200);

      assertThat(rowCount()).isEqualTo(1);
      assertThat(listOf(U3)).containsExactly(U2.toString());
    }
  }

  @Nested
  @DisplayName("닉네임을 붙인 목록 — block-list")
  class Profiles {

    @Test
    @DisplayName("block-list 7 — 나중에 차단한 사람이 앞이고 닉네임 · 식별 코드가 붙으며 캐시를 막는다")
    void latestFirstWithNicknames() throws Exception {
      put(U1, U2.toString());
      put(U1, U3.toString());
      put(U1, U4.toString());

      HttpResponse<String> response = getProfiles(U1);

      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
      assertThat(JSON.readTree(response.body()))
          .isEqualTo(
              JSON.readTree(
                  """
                  {"items": [
                    {"userId": "%s", "nickname": "방문자", "nicknameCode": "009000"},
                    {"userId": "%s", "nickname": "의현", "nicknameCode": "007781"},
                    {"userId": "%s", "nickname": "영표", "nicknameCode": "000412"}
                  ]}
                  """
                      .formatted(U4, U3, U2)));
    }

    @Test
    @DisplayName("block-list 8 — 닉네임이 없는 사용자도 행으로 남고 닉네임 · 식별 코드가 null이다")
    void unknownUserStaysWithNulls() throws Exception {
      UUID stranger = UUID.randomUUID();
      put(U1, stranger.toString());

      assertThat(JSON.readTree(getProfiles(U1).body()))
          .isEqualTo(
              JSON.readTree(
                  "{\"items\":[{\"userId\":\"%s\",\"nickname\":null,\"nicknameCode\":null}]}"
                      .formatted(stranger)));
    }

    @Test
    @DisplayName("block-list 9 — 차단이 없으면 빈 배열이다")
    void emptyProfiles() throws Exception {
      HttpResponse<String> response = getProfiles(U1);

      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(response.body()).isEqualTo("{\"items\":[]}");
    }
  }

  @Test
  @DisplayName("block-list 4 — 토큰이 없으면 해제와 닉네임을 붙인 목록도 401 unauthenticated")
  void rejectsMissingTokenOnUnblockAndProfiles() throws Exception {
    assertProblem(
        send(HttpRequest.newBuilder(uri("/v1/blocked-users/" + U2)).DELETE()),
        401,
        "unauthenticated");
    assertProblem(
        send(HttpRequest.newBuilder(uri("/v1/blocked-users/profiles")).GET()),
        401,
        "unauthenticated");
  }

  @Test
  @DisplayName("6 — 토큰이 없으면 두 경로 모두 401 unauthenticated")
  void rejectsMissingToken() throws Exception {
    assertProblem(
        send(HttpRequest.newBuilder(uri("/v1/blocked-users")).GET()), 401, "unauthenticated");
    assertProblem(
        send(
            HttpRequest.newBuilder(uri("/v1/blocked-users/" + U2))
                .PUT(HttpRequest.BodyPublishers.noBody())),
        401,
        "unauthenticated");
  }

  private long rowCount() {
    return jdbc.queryForObject("SELECT count(*) FROM user_block", Long.class);
  }

  private List<String> listOf(UUID user) throws Exception {
    HttpResponse<String> response = get(user);
    assertThat(response.statusCode()).isEqualTo(200);
    List<String> ids = new ArrayList<>();
    JSON.readTree(response.body()).get("userIds").forEach(id -> ids.add(id.asString()));
    return ids;
  }

  private HttpResponse<String> get(UUID user) throws Exception {
    return send(authorized(user, "/v1/blocked-users").GET());
  }

  private HttpResponse<String> put(UUID user, String target) throws Exception {
    return send(
        authorized(user, "/v1/blocked-users/" + target).PUT(HttpRequest.BodyPublishers.noBody()));
  }

  private HttpResponse<String> delete(UUID user, String target) throws Exception {
    return send(authorized(user, "/v1/blocked-users/" + target).DELETE());
  }

  private HttpResponse<String> getProfiles(UUID user) throws Exception {
    return send(authorized(user, "/v1/blocked-users/profiles").GET());
  }

  private HttpRequest.Builder authorized(UUID user, String path) {
    return HttpRequest.newBuilder(uri(path))
        .header("Authorization", "Bearer " + TestTokens.access(user));
  }

  private URI uri(String path) {
    return URI.create("http://localhost:" + port + path);
  }

  private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static void assertProblem(HttpResponse<String> response, int status, String type) {
    assertThat(response.statusCode()).isEqualTo(status);
    JsonNode body = JSON.readTree(response.body());
    assertThat(body.get("type").asString()).isEqualTo(type);
  }
}
