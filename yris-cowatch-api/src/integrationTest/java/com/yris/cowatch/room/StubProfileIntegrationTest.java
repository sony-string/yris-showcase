package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.yris.cowatch.common.event.MemberKicked;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.room.repository.RoomRowRepository;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** 대체 구현(stub 프로파일)의 조작 흐름 — 토큰 발급·조회·종료·초기화. */
class StubProfileIntegrationTest extends RoomIntegrationTestSupport {

  @MockitoSpyBean RoomRowRepository rows;

  @Test
  @DisplayName(
      "발급한 토큰으로 R1을 조회하면 복구 경로로 200이고, 종료는 사건을 내며, 초기화는 열린 방을 RESET으로 끝낸 뒤 R1·R3를 처음 상태로 되돌린다")
  void operatesStubFlow() {
    MvcTestResult issued = post("/stub/tokens", "{\"user\":\"U1\"}");
    assertThat(issued).hasStatusOk();
    String token = json(issued).get("accessToken").asString();

    double restoredBefore = counter("yris.room.restored", "trigger", "get");
    MvcTestResult room =
        mvc.get()
            .uri("/v1/rooms/{roomId}", R1)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .exchange();
    assertThat(room).hasStatusOk();
    assertThat(json(room).get("me").get("userId").asString()).isEqualTo(U1.toString());
    assertThat(counter("yris.room.restored", "trigger", "get")).isEqualTo(restoredBefore + 1);

    assertThat(post("/stub/rooms/" + R1 + "/end", "{\"reason\":\"EMPTY_TIMEOUT\"}")).hasStatusOk();
    assertThat(events.of(RoomEnded.class))
        .singleElement()
        .extracting(RoomEnded::reason)
        .isEqualTo("EMPTY_TIMEOUT");

    String other = createA1Room(U3);
    events.clear();
    assertThat(post("/stub/reset", "")).hasStatusOk();

    assertThat(events.of(RoomEnded.class))
        .extracting(RoomEnded::roomId, RoomEnded::reason)
        .containsExactlyInAnyOrder(tuple(other, "RESET"), tuple(R2, "RESET"));
    JsonNode r1 = json(get(U1, R1));
    assertThat(r1.get("status").asString()).isEqualTo("LIVE");
    assertThat(r1.get("hostVersion").asLong()).isZero();
    assertThat(json(get(U1, R3)).get("status").asString()).isEqualTo("ENDED");
  }

  @Test
  @DisplayName("초기화 뒤 R2는 방장 U2만 참여한 열린 비번방이고, 입장 코드 해시가 되살아난다")
  void resetRestoresPrivateRoom() {
    assertThat(post("/stub/reset", "")).hasStatusOk();

    JsonNode room = json(get(U2, R2));
    assertThat(room.get("visibility").asString()).isEqualTo("PRIVATE");
    assertThat(room.get("host").get("userId").asString()).isEqualTo(U2.toString());
    assertThat(redis.opsForSet().members(members(R2))).containsExactly(U2.toString());
    assertThat(redis.opsForHash().get(info(R2), "joinCodeHash")).asString().startsWith("$2a$10$");
  }

  @Test
  @DisplayName("발급한 U3 토큰으로 R2에 482913이면 200이다")
  void joinsFixturePrivateRoom() {
    assertThat(joinR2(issuedToken("U3"), "482913")).hasStatusOk();
  }

  @Test
  @DisplayName("발급한 토큰으로 R2에 틀린 코드면 403이다")
  void rejectsWrongCodeOnFixturePrivateRoom() {
    assertThat(joinR2(issuedToken("U3"), "000000").getResponse().getStatus()).isEqualTo(403);
  }

  @Test
  @DisplayName("U3가 R2에 들어간 뒤 초기화하면 R2는 U2만 참여한 처음 상태로 돌아간다")
  void resetRemovesJoinedMember() {
    assertThat(joinR2(issuedToken("U3"), "482913")).hasStatusOk();

    assertThat(post("/stub/reset", "")).hasStatusOk();

    get(U2, R2);
    assertThat(redis.opsForSet().members(members(R2))).containsExactly(U2.toString());
  }

  private String issuedToken(String user) {
    return json(post("/stub/tokens", "{\"user\":\"" + user + "\"}")).get("accessToken").asString();
  }

  private MvcTestResult joinR2(String token, String code) {
    return mvc.post()
        .uri("/v1/rooms/{roomId}/join", R2)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"joinCode\": \"" + code + "\"}")
        .exchange();
  }

  @Test
  @DisplayName("고정 사용자가 아닌 이름에는 토큰을 주지 않는다")
  void rejectsUnknownUser() {
    MvcTestResult result = post("/stub/tokens", "{\"user\":\"U5\"}");

    assertThat(result.getResponse().getStatus()).isEqualTo(400);
    assertThat(problemType(result)).isEqualTo("invalid-request");
  }

  @Test
  @DisplayName("기동 직후처럼 Redis가 비어 있어도 대체 강퇴는 되살린 방의 방장 U1을 요청자로 200이고, 방장 지정은 422다")
  void kicksAsCurrentHost() {
    assertThat(redis.keys("cowatch:room:*")).isEmpty();

    assertThat(post("/stub/rooms/" + R1 + "/kick", "{\"userId\":\"" + U2 + "\"}")).hasStatusOk();

    assertThat(events.of(MemberKicked.class))
        .singleElement()
        .satisfies(
            kicked -> {
              assertThat(kicked.userId()).isEqualTo(U2);
              assertThat(kicked.kickedBy()).isEqualTo(U1);
            });
    MvcTestResult self = post("/stub/rooms/" + R1 + "/kick", "{\"userId\":\"" + U1 + "\"}");
    assertThat(self.getResponse().getStatus()).isEqualTo(422);
    assertThat(problemType(self)).isEqualTo("cannot-kick-self");
  }

  @Test
  @DisplayName("강퇴 기록 쓰기가 늦어도 강퇴 직후 초기화는 기록을 기다린 뒤 되돌려, 되살린 R1에서 U2는 참여자이고 U4만 강퇴돼 있다")
  void resetOutlivesLateKickRecord() throws InterruptedException {
    CountDownLatch lateWriteDone = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              Thread.sleep(1_000);
              try {
                return invocation.callRealMethod();
              } finally {
                lateWriteDone.countDown();
              }
            })
        .when(rows)
        .kickParticipation(any(), any(), any(), any());

    assertThat(post("/stub/rooms/" + R1 + "/kick", "{\"userId\":\"" + U2 + "\"}")).hasStatusOk();
    assertThat(post("/stub/reset", "")).hasStatusOk();
    // 늦은 기록이 끝난 뒤의 상태를 본다 — 초기화가 기다리지 않았다면 이 기록이 다시 넣은 행에 강퇴를 찍는다.
    assertThat(lateWriteDone.await(5, TimeUnit.SECONDS)).isTrue();
    flushRedis();
    assertThat(get(U1, R1)).hasStatusOk();

    assertThat(redis.opsForSet().members(members(R1))).contains(U2.toString());
    assertThat(redis.opsForSet().members(kicked(R1))).containsExactly(U4.toString());
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM room_participation p JOIN room r ON r.id = p.room_id"
                        + " WHERE r.room_uid = :uid AND p.user_uid = :u AND p.kicked_at IS NOT NULL")
                .param("uid", uidOf(R1))
                .param("u", U2)
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  @DisplayName("초기화는 보류 목록에서 고정 방의 항목을 종류와 무관하게 전부 지우고 다른 방의 항목은 둔다")
  void resetDiscardsPendingOfFixtureRooms() {
    String pending = "cowatch:room:record-pending";
    String other = "{\"type\":\"JOIN\",\"roomId\":\"r_ffffffffffff7fff8fffffffffffffff\"}";
    redis.opsForList().rightPush(pending, "{\"type\":\"JOIN\",\"roomId\":\"" + R1 + "\"}");
    redis.opsForList().rightPush(pending, "{\"type\":\"KICK\",\"roomId\":\"" + R1 + "\"}");
    redis.opsForList().rightPush(pending, "{\"type\":\"TEST\",\"roomId\":\"" + R3 + "\"}");
    redis.opsForList().rightPush(pending, other);

    assertThat(post("/stub/reset", "")).hasStatusOk();

    assertThat(redis.opsForList().range(pending, 0, -1)).containsExactly(other);
  }

  private MvcTestResult post(String path, String body) {
    return mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
  }
}
