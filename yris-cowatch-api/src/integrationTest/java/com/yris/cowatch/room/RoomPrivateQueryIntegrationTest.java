package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.R2_JOIN_CODE;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.OttRef;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

/**
 * 비번방 단건·내 참여 방 — 비참여자에게 방 안 정보를 가리는지, 어디에도 입장 코드 해시가 없는지.
 *
 * <p>R2의 동기화 상태는 테스트가 2화 재생 중으로 대신 준다(대체 구현은 R2에 동기화 상태가 없다).
 */
class RoomPrivateQueryIntegrationTest extends RoomIntegrationTestSupport {

  private static final List<String> MASKED =
      List.of("hostVersion", "me", "sync", "subscribe", "members", "memberVersion");
  private static final List<String> FILLED =
      List.of(
          "roomId",
          "title",
          "status",
          "visibility",
          "anime",
          "episodeRange",
          "host",
          "viewerCount",
          "createdAt");

  @MockitoSpyBean SyncStateProvider syncStates;
  @Autowired RoomAccess access;
  @Autowired RoomLifecycle lifecycle;

  @BeforeEach
  void playEpisodeTwo() {
    doReturn(
            Optional.of(
                new SyncState(
                    new EpisodeRef(2302, 1, 2),
                    true,
                    120_000,
                    Instant.parse("2026-09-30T00:00:00Z"),
                    3,
                    new OttRef(
                        "NETFLIX", "80000002", "https://www.netflix.com/watch/80000002", "OK"))))
        .when(syncStates)
        .current(R2);
  }

  void joinR2(UUID user) {
    assertThat(
            mvc.post()
                .uri("/v1/rooms/{roomId}/join", R2)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"joinCode\": \"" + R2_JOIN_CODE + "\"}")
                .exchange())
        .hasStatusOk();
  }

  void kickFromR2(UUID target) {
    assertThat(
            mvc.post()
                .uri("/v1/rooms/{roomId}/kick", R2)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(U2))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\": \"" + target + "\"}")
                .exchange())
        .hasStatusOk();
  }

  static void assertMasked(JsonNode room) {
    for (String field : MASKED) {
      assertThat(room.get(field).isNull()).as(field).isTrue();
    }
    for (String field : FILLED) {
      assertThat(room.get(field).isNull()).as(field).isFalse();
    }
  }

  @Nested
  @DisplayName("단건 가림")
  class Single {

    @Test
    @DisplayName("참여자 U2는 전체 스냅샷을 받고 sync에 2화 재생 중이 실린다")
    void memberGetsEverything() {
      JsonNode room = json(get(U2, R2));

      assertThat(room.get("hostVersion").isNull()).isFalse();
      assertThat(room.get("me").get("userId").asString()).isEqualTo(U2.toString());
      assertThat(room.get("subscribe")).hasSize(3);
      assertThat(room.get("sync").get("episode").get("episode").asInt()).isEqualTo(2);
      assertThat(room.get("sync").get("playing").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("비참여자 U3에게는 방 안 정보 여섯 칸을 null로 가리고 로비 카드 수준의 칸은 채운다")
    void outsiderGetsMasked() {
      assertMasked(json(get(U3, R2)));
    }

    @Test
    @DisplayName("강퇴자도 비참여자와 같이 가린다")
    void kickedGetsMasked() {
      joinR2(U3);
      kickFromR2(U3);

      assertMasked(json(get(U3, R2)));
    }

    @Test
    @DisplayName("끝난 R2는 비참여자에게 가리고 status는 ENDED다")
    void endedRoomMaskedForOutsider() {
      lifecycle.end(R2, "EMPTY_TIMEOUT");

      assertEndedAndMasked(json(get(U3, R2)));
    }

    @Test
    @DisplayName("끝난 R2는 옛 참여자 U2에게도 가리고 status는 ENDED다")
    void endedRoomMaskedForFormerMember() {
      lifecycle.end(R2, "EMPTY_TIMEOUT");

      assertEndedAndMasked(json(get(U2, R2)));
    }

    private void assertEndedAndMasked(JsonNode room) {
      assertMasked(room);
      assertThat(room.get("status").asString()).isEqualTo("ENDED");
      assertThat(room.get("endedAt").isNull()).isFalse();
    }
  }

  @Nested
  @DisplayName("내 참여 방·해시 비노출")
  class ParticipationsAndHash {

    @Test
    @DisplayName("U2의 내 참여 방에는 R2 전체 스냅샷(방장 버전·me·subscribe·2화 재생 중)이 실린다")
    void participationsCarryFullSnapshot() {
      get(U2, R2);

      JsonNode item = null;
      for (JsonNode candidate : json(participations(U2)).get("items")) {
        if (R2.equals(candidate.get("roomId").asString())) {
          item = candidate;
        }
      }
      assertThat(item).isNotNull();
      assertThat(item.get("hostVersion").isNull()).isFalse();
      assertThat(item.get("me").get("userId").asString()).isEqualTo(U2.toString());
      assertThat(item.get("subscribe")).hasSize(3);
      assertThat(item.get("sync").get("episode").get("episode").asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("RoomAccess.find·로비 요약·단건·내 참여 방 어디에도 입장 코드와 해시가 없다")
    void hashNeverLeaves() throws Exception {
      String participation = participations(U2).getResponse().getContentAsString();
      String member = get(U2, R2).getResponse().getContentAsString();
      String outsider = get(U3, R2).getResponse().getContentAsString();
      String hash = String.valueOf(redis.opsForHash().get(info(R2), "joinCodeHash"));
      String summary = String.valueOf(redis.opsForHash().get("cowatch:room:lobby:summary", R2));
      String internal = String.valueOf(access.find(R2).orElseThrow());

      assertThat(hash).startsWith("$2a$10$");
      for (String text : List.of(participation, member, outsider, summary, internal)) {
        assertThat(text)
            .doesNotContain(hash)
            .doesNotContain(R2_JOIN_CODE)
            .doesNotContain("joinCode");
      }
    }
  }
}
