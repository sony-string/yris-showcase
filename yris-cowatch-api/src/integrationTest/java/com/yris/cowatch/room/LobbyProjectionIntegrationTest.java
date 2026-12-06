package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomBrief;
import com.yris.cowatch.common.room.RoomBriefs;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.common.syncstate.EpisodeChanged;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.lang.reflect.RecordComponent;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 로비 요약 투영 — 방장이 바뀌었다·회차가 바뀌었다는 사건 뒤 요약이 정본을 따르는지.
 *
 * <p>이 테스트는 리스너만 본다 — 회차 사건은 누가 내든 같은 모양이라 테스트가 직접 내고, 동기화 상태는 대역으로 바꾼다. 투영은 전용 스레드라 결과를 기다린다.
 */
class LobbyProjectionIntegrationTest extends LobbyIntegrationTestSupport {

  private static final Duration WAIT = Duration.ofSeconds(5);
  private static final EpisodeRef EP5 = new EpisodeRef(4131, 2, 5);
  private static final EpisodeRef EP6 = new EpisodeRef(4132, 2, 6);
  private static final EpisodeRef EP7 = new EpisodeRef(4133, 2, 7);

  @MockitoBean SyncStateProvider syncStates;
  @Autowired RoomLifecycle lifecycle;
  @Autowired ApplicationEventPublisher publisher;
  @Autowired RoomBriefs roomBriefs;

  private final AtomicReference<EpisodeRef> current = new AtomicReference<>();

  @BeforeEach
  void syncStateFollowsReference() {
    current.set(null);
    when(syncStates.current(org.mockito.ArgumentMatchers.anyString()))
        .thenAnswer(
            invocation ->
                Optional.ofNullable(current.get())
                    .map(episode -> new SyncState(episode, false, 0, Instant.EPOCH, 1, null)));
  }

  private JsonNode summaryOf(String roomId) {
    Object value = redis.opsForHash().get("cowatch:room:lobby:summary", roomId);
    return value == null ? null : JSON.readTree(value.toString());
  }

  private void publishEpisodeChanged(String roomId, EpisodeRef carried) {
    publisher.publishEvent(new EpisodeChanged(roomId, carried, 2, Instant.now()));
  }

  /**
   * 화면 불변 — 표시 이름의 {@code FDH-336 케이스 n}은 {@code
   * yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md} §4 케이스 표 번호다.
   */
  @Nested
  @DisplayName("봇이 연 방")
  class BotRoom {

    @Test
    @DisplayName("FDH-336 케이스 17 — 봇이 연 방이 있어도 로비 목록·방 조회 응답과 RoomBrief에는 createdBySystem 키가 없다")
    void keepsScreensUnchanged() throws Exception {
      UUID bot = UUID.randomUUID();
      String roomId = createA1BotRoom(bot);
      assertThat(summaryOf(roomId).get("createdBySystem").asBoolean()).as("요약에는 있다").isTrue();

      MvcTestResult list = lobby();
      assertThat(list).hasStatusOk();
      assertThat(roomIds(list)).contains(roomId);
      assertThat(list.getResponse().getContentAsString()).doesNotContain("createdBySystem");
      MvcTestResult single = get(bot, roomId);
      assertThat(single).hasStatusOk();
      assertThat(single.getResponse().getContentAsString()).doesNotContain("createdBySystem");
      RoomBrief brief = roomBriefs.find(roomId).orElseThrow();
      assertThat(brief.title()).isEqualTo("시계 봇 방");
      assertThat(JSON.writeValueAsString(brief)).doesNotContain("createdBySystem");
      assertThat(RoomBrief.class.getRecordComponents())
          .extracting(RecordComponent::getName)
          .doesNotContain("createdBySystem");
    }
  }

  @Nested
  @DisplayName("방장")
  class Host {

    @Test
    @DisplayName("방장이 바뀌면 요약 방장이 새 방장이 되고, 옛 사건이 늦게 도착해도 되돌아가지 않는다")
    void followsNewHost() {
      String roomId = seed(a1("위임 방").hostedBy(StubFixtures.U1));
      assertThat(join(StubFixtures.U2, roomId)).hasStatusOk();

      lifecycle.changeHost(roomId, StubFixtures.U2, "GRACE_EXPIRED", 0);

      Awaitility.await()
          .atMost(WAIT)
          .untilAsserted(
              () ->
                  assertThat(summaryOf(roomId).get("hostId").asString())
                      .isEqualTo(StubFixtures.U2.toString()));
      publisher.publishEvent(
          new HostChanged(roomId, StubFixtures.U1, 0, "GRACE_EXPIRED", Instant.now()));
      publisher.publishEvent(
          new HostChanged(roomId, StubFixtures.U2, 1, "GRACE_EXPIRED", Instant.now()));
      Awaitility.await()
          .during(Duration.ofMillis(300))
          .atMost(WAIT)
          .untilAsserted(
              () ->
                  assertThat(summaryOf(roomId).get("hostId").asString())
                      .isEqualTo(StubFixtures.U2.toString()));
      MvcTestResult lobby = lobby();
      assertThat(json(lobby).get("items").get(0).get("host").get("userId").asString())
          .isEqualTo(StubFixtures.U2.toString());
    }

    @Test
    @DisplayName("위임받은 방장이 둘째 방을 만들면 방장 방 수 상한에 걸린다")
    void countsDelegatedRoomsTowardLimit() {
      endFixtureRooms(StubFixtures.R1_UID, StubFixtures.R2_UID);
      String roomId = createA1Room(StubFixtures.U1);
      assertThat(join(StubFixtures.U2, roomId)).hasStatusOk();

      lifecycle.changeHost(roomId, StubFixtures.U2, "GRACE_EXPIRED", 0);
      Awaitility.await()
          .atMost(WAIT)
          .untilAsserted(
              () ->
                  assertThat(summaryOf(roomId).get("hostId").asString())
                      .isEqualTo(StubFixtures.U2.toString()));

      MvcTestResult second = create(StubFixtures.U2, roomBody("둘째 방", 17, 4127, 4138));
      assertThat(second).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(second)).isEqualTo("host-room-limit-reached");
    }

    @Test
    @DisplayName("방 상태 hash가 없는 방의 방장 사건은 쓰지 않는다")
    void skipsRoomWithoutState() {
      String roomId = seed(a1("상태 없는 방").hostedBy(StubFixtures.U1));
      redis.delete(info(roomId));

      publisher.publishEvent(
          new HostChanged(roomId, StubFixtures.U2, 1, "GRACE_EXPIRED", Instant.now()));

      Awaitility.await()
          .during(Duration.ofMillis(300))
          .atMost(WAIT)
          .untilAsserted(
              () ->
                  assertThat(summaryOf(roomId).get("hostId").asString())
                      .isEqualTo(StubFixtures.U1.toString()));
    }
  }

  @Nested
  @DisplayName("회차")
  class Episode {

    @Test
    @DisplayName("회차가 바뀌면 지금 회차가 동기화 상태의 지금 회차가 된다 — 사건이 실어 온 회차가 아니다")
    void followsSyncState() {
      String roomId = seed(a1("정주행"));
      current.set(EP5);

      publishEpisodeChanged(roomId, EP7);

      Awaitility.await()
          .atMost(WAIT)
          .untilAsserted(
              () ->
                  assertThat(summaryOf(roomId).get("nowEpisode").get("episode").asInt())
                      .isEqualTo(5));
    }

    @Test
    @DisplayName("요약이 없는 방의 사건은 요약을 만들지 않는다")
    void skipsRoomWithoutSummary() {
      String roomId = seed(a1("요약 없는 방"));
      redis.opsForHash().delete("cowatch:room:lobby:summary", roomId);
      current.set(EP5);

      publishEpisodeChanged(roomId, EP5);

      Awaitility.await()
          .during(Duration.ofMillis(300))
          .atMost(WAIT)
          .untilAsserted(() -> assertThat(summaryOf(roomId)).isNull());
    }

    @Test
    @DisplayName("동기화 상태가 비어 있으면 지금 회차가 그대로다")
    void keepsEpisodeWithoutSyncState() {
      String roomId = seed(a1("정주행"));

      publishEpisodeChanged(roomId, EP7);

      Awaitility.await()
          .during(Duration.ofMillis(300))
          .atMost(WAIT)
          .untilAsserted(
              () ->
                  assertThat(summaryOf(roomId).get("nowEpisode").get("episode").asInt())
                      .isEqualTo(1));
    }

    @Test
    @DisplayName("회차 사건 두 건을 연달아 내면 나중 회차로 끝난다")
    void appliesInOrder() {
      String roomId = seed(a1("정주행"));

      current.set(EP6);
      publishEpisodeChanged(roomId, EP6);
      current.set(EP7);
      publishEpisodeChanged(roomId, EP7);

      Awaitility.await()
          .atMost(WAIT)
          .untilAsserted(
              () ->
                  assertThat(summaryOf(roomId).get("nowEpisode").get("episode").asInt())
                      .isEqualTo(7));
    }

    @Test
    @DisplayName("투영 뒤 항목의 회차는 회차 ID·시즌·화뿐이고 동기화 위치·OTT·방장 버전·참여 정보가 없다")
    void exposesEpisodeRefsOnly() {
      String roomId = seed(a1("정주행"));
      current.set(EP5);
      publishEpisodeChanged(roomId, EP5);
      Awaitility.await()
          .atMost(WAIT)
          .untilAsserted(
              () ->
                  assertThat(summaryOf(roomId).get("nowEpisode").get("episode").asInt())
                      .isEqualTo(5));

      JsonNode item = json(lobby()).get("items").get(0);

      for (JsonNode ref :
          List.of(
              item.get("nowEpisode"),
              item.get("episodeRange").get("start"),
              item.get("episodeRange").get("end"))) {
        assertThat(ref.propertyNames())
            .containsExactlyInAnyOrder("cowatchEpisodeId", "season", "episode");
        assertThat(ref.get("season").asInt()).isEqualTo(2);
        assertThat(ref.get("cowatchEpisodeId").asLong()).isBetween(4127L, 4138L);
      }
      assertThat(item.propertyNames())
          .doesNotContain("sync", "ott", "positionMs", "hostVersion", "me", "subscribe");
      assertThat(item.toString()).doesNotContain("positionMs").doesNotContain("netflix");
      assertThat(UUID.fromString(item.get("host").get("userId").asString())).isNotNull();
    }
  }
}
