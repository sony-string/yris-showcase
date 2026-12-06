package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomState;
import com.yris.cowatch.room.service.LobbyReconciler;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.room.service.RoomRestorer;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 로비 대조 — 방장 재동기, 빠진 방 복구, 끝난 방·RDS에 없는 방·고아 청소, 잠금, 장애. 주기 실행은 꺼져 있어 직접 부른다.
 *
 * <p>대체 구현의 고정 방은 빼고 시작한다 — 대조는 RDS의 열린 방을 모두 되살리므로, 고정 방이 늘 때마다 기대 수가 흔들리지 않게.
 *
 * <p>경합은 스크립트 호출 앞뒤에 끼어드는 대역으로 만든다 — 요약을 읽은 뒤 RDS를 읽기 전, RDS를 읽은 뒤 복구 전, 요약을 만든 뒤 스크립트 전.
 */
class LobbyReconcilerIntegrationTest extends LobbyIntegrationTestSupport {

  private static final String SUMMARY = "cowatch:room:lobby:summary";
  private static final String ANIME_COUNT = "cowatch:room:lobby:anime-count";
  private static final String ANIME_TITLE = "cowatch:room:lobby:anime-title";
  private static final String LOCK = "cowatch:room:lobby:reconcile-lock";

  @MockitoSpyBean RoomRedisRepository roomRedis;
  @MockitoSpyBean RoomRestorer spiedRestorer;
  @Autowired LobbyReconciler reconciler;
  @Autowired RoomLifecycle lifecycle;

  @BeforeEach
  void withoutFixedRooms() {
    for (UUID uid : List.of(StubFixtures.R1_UID, StubFixtures.R2_UID, StubFixtures.R3_UID)) {
      deleteRow(uid);
    }
  }

  private static List<String> filterKeys(long titleId, String kind) {
    List<String> keys = new ArrayList<>();
    for (String scope : List.of("all", kind, "anime:" + titleId, "anime:" + titleId + ":" + kind)) {
      keys.add("cowatch:room:lobby:viewers:" + scope);
      keys.add("cowatch:room:lobby:created:" + scope);
    }
    return keys;
  }

  private double liveRooms(boolean botRoom) {
    return meters
        .find("yris.lobby.live.rooms")
        .tag("bot_room", String.valueOf(botRoom))
        .gauge()
        .value();
  }

  private JsonNode summaryOf(String roomId) {
    Object value = redis.opsForHash().get(SUMMARY, roomId);
    return value == null ? null : JSON.readTree(value.toString());
  }

  private void assertInEverySet(String roomId, long titleId, String kind, boolean present) {
    for (String key : filterKeys(titleId, kind)) {
      assertThat(redis.opsForZSet().score(key, roomId) != null).as(key).isEqualTo(present);
    }
  }

  private void endRow(String roomId, Duration ago) {
    jdbc.sql(
            """
            UPDATE room SET status = 'ENDED', end_reason = 'EMPTY_TIMEOUT',
                   ended_at = now() - make_interval(secs => :s), updated_at = now()
             WHERE room_uid = :uid
            """)
        .param("s", ago.toSeconds())
        .param("uid", uidOf(roomId))
        .update();
  }

  private void deleteRow(String roomId) {
    deleteRow(uidOf(roomId));
  }

  private void deleteRow(UUID roomUid) {
    jdbc.sql(
            "DELETE FROM room_participation WHERE room_id = (SELECT id FROM room WHERE room_uid ="
                + " :uid)")
        .param("uid", roomUid)
        .update();
    jdbc.sql("DELETE FROM room WHERE room_uid = :uid").param("uid", roomUid).update();
  }

  @Nested
  @DisplayName("방장 재동기")
  class HostResync {

    @Test
    @DisplayName("요약 방장이 방 상태와 다르면 방 상태의 방장으로 맞춘다")
    void resyncsHost() {
      String roomId = seed(a1("엇갈린 방").hostedBy(StubFixtures.U1));
      redis.opsForHash().put(info(roomId), "hostId", StubFixtures.U2.toString());

      assertThat(reconciler.reconcile()).isTrue();

      assertThat(summaryOf(roomId).get("hostId").asString()).isEqualTo(StubFixtures.U2.toString());
    }
  }

  @Nested
  @DisplayName("빠진 방 복구")
  class Restore {

    @Test
    @DisplayName("Redis를 비운 뒤 대조하면 RDS 열린 방이 요약·집합·작품 집계째 돌아와 로비에 보이고, 빠진 작품의 방은 작품 정보 없이 보인다")
    void restoresAfterFlush() {
      String a1 = seed(a1("진격 방"));
      String a2 = seed(a1("예시 방").onA2().privateRoom());
      String unsupported = seed(a1("빠진 작품 방").onTitle(999));
      flushRedis();
      double before = counter("yris.room.restored", "trigger", "reconciler");

      reconciler.reconcile();

      assertThat(roomIds(lobby())).containsExactlyInAnyOrder(a1, a2, unsupported);
      assertThat(counter("yris.room.restored", "trigger", "reconciler") - before).isEqualTo(3);
      assertInEverySet(a2, StubFixtures.A2, "private", true);
      assertThat(redis.opsForHash().get(ANIME_COUNT, "17")).isEqualTo("1");
      assertThat(itemOf(lobby(), a1).get("anime").get("bannerAssetUrl").asString())
          .isEqualTo("https://asset.test/cowatch/titles/17/banner.jpg");
      JsonNode item = itemOf(lobby(), unsupported);
      assertThat(item.get("anime").get("cowatchTitleId").asLong()).isEqualTo(999);
      assertThat(item.get("anime").get("animeId").isNull()).isTrue();
      assertThat(item.get("anime").get("title").get("ko").isNull()).isTrue();
      assertThat(item.get("anime").get("title").get("en").isNull()).isTrue();
      assertThat(item.get("anime").get("coverAssetUrl").isNull()).isTrue();
      assertThat(item.get("anime").get("bannerAssetUrl").isNull()).isTrue();
      assertThat(item.get("episodeRange").get("start").get("cowatchEpisodeId").asLong())
          .isEqualTo(4127);
      assertThat(item.get("episodeRange").get("start").get("season").isNull()).isTrue();
      assertThat(item.get("episodeRange").get("start").get("episode").isNull()).isTrue();
      JsonNode animes = json(lobby()).get("facets").get("animes");
      assertThat(animes.findValues("cowatchTitleId").stream().map(JsonNode::asLong))
          .containsExactlyInAnyOrder(17L, 23L);
    }

    @Test
    @DisplayName("생성 10초가 안 된 방은 요약이 없어도 되살리지 않는다")
    void skipsNewRooms() {
      UUID roomUid = insertRow(a1("갓 생긴 방").createdAt(Instant.now().minusSeconds(5)));

      reconciler.reconcile();

      assertThat(redis.hasKey(info("r_" + roomUid.toString().replace("-", "")))).isFalse();
    }

    @Test
    @DisplayName("대조가 RDS를 읽은 뒤 복구 전에 방이 끝나면 방 키가 남지 않고 로비에도 없다")
    void doesNotReviveRoomEndedMidway() {
      String roomId = seed(a1("끝나는 방"));
      flushRedis();
      doAnswer(
              invocation -> {
                lifecycle.end(roomId, "EMPTY_TIMEOUT");
                return invocation.callRealMethod();
              })
          .when(spiedRestorer)
          .restore(any(), eq("reconciler"));

      reconciler.reconcile();

      assertThat(redis.hasKey(info(roomId))).isFalse();
      assertThat(summaryOf(roomId)).isNull();
      assertThat(roomIds(lobby())).doesNotContain(roomId);
    }

    @Test
    @DisplayName("대조가 요약을 읽은 뒤 RDS를 읽기 전에 생긴 방은 키·요약·집합이 그대로이고 로비에 보인다")
    void keepsRoomCreatedBetweenReads() {
      String[] created = new String[1];
      doAnswer(
              invocation -> {
                Object summarized = invocation.callRealMethod();
                created[0] = createA1Room(StubFixtures.U3);
                return summarized;
              })
          .doCallRealMethod()
          .when(roomRedis)
          .summaryRoomIds();

      reconciler.reconcile();

      assertThat(redis.hasKey(info(created[0]))).isTrue();
      assertThat(summaryOf(created[0])).isNotNull();
      assertInEverySet(created[0], StubFixtures.A1, "public", true);
      assertThat(roomIds(lobby())).contains(created[0]);
    }

    @Test
    @DisplayName("생성 스크립트가 실패해 요약 없이 남은 열린 방은 10초가 지나면 대조가 되살려 로비에 보인다")
    void restoresRoomWhoseCreateScriptFailed() {
      doThrow(new RedisSystemException("script failed", new IllegalStateException()))
          .when(roomRedis)
          .create(any(), any(), any());
      UUID creator = UUID.randomUUID();
      assertThat(create(creator, roomBody("반쯤 생긴 방", 17, 4127, 4138)).getResponse().getStatus())
          .isGreaterThanOrEqualTo(500);
      doCallRealMethod().when(roomRedis).create(any(), any(), any());
      UUID roomUid =
          jdbc.sql("SELECT room_uid FROM room WHERE created_by = :u")
              .param("u", creator)
              .query(UUID.class)
              .single();
      jdbc.sql("UPDATE room SET created_at = now() - interval '20 seconds' WHERE room_uid = :uid")
          .param("uid", roomUid)
          .update();

      reconciler.reconcile();

      assertThat(roomIds(lobby())).contains("r_" + roomUid.toString().replace("-", ""));
    }

    private JsonNode itemOf(MvcTestResult result, String roomId) {
      for (JsonNode item : json(result).get("items")) {
        if (item.get("roomId").asString().equals(roomId)) {
          return item;
        }
      }
      throw new AssertionError("no item " + roomId);
    }
  }

  @Nested
  @DisplayName("요약만 빠진 방")
  class SummaryOnly {

    private String withoutSummary() {
      String roomId = seed(a1("요약만 빠진 방").onA2().privateRoom());
      redis.opsForHash().delete(SUMMARY, roomId);
      redis.opsForHash().delete(ANIME_COUNT, "23");
      redis.opsForHash().delete(ANIME_TITLE, "23");
      for (String key : filterKeys(StubFixtures.A2, "private")) {
        redis.opsForZSet().remove(key, roomId);
      }
      return roomId;
    }

    @Test
    @DisplayName("방 상태는 있는데 요약이 없으면 요약·집합·작품 집계를 되살리고 ERROR를 남기며, 요약에 비밀번호 해시가 없다")
    void restoresSummary() {
      String roomId = withoutSummary();

      try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
        reconciler.reconcile();

        assertThat(logs.errors()).anyMatch(message -> message.contains(roomId));
      }

      assertThat(summaryOf(roomId).get("hostId")).isNotNull();
      assertThat(redis.opsForHash().get(SUMMARY, roomId).toString())
          .doesNotContain("hash")
          .doesNotContain("joinCode")
          .doesNotContain(LobbySeeds.JOIN_CODE_HASH);
      assertInEverySet(roomId, StubFixtures.A2, "private", true);
      assertThat(redis.opsForHash().get(ANIME_COUNT, "23")).isEqualTo("1");
      assertThat(redis.opsForHash().get(ANIME_TITLE, "23")).isNotNull();
      assertThat(roomIds(lobby())).contains(roomId);
    }

    @Test
    @DisplayName("요약을 만든 뒤 스크립트 전에 방이 끝나면 요약·집합·작품 집계를 쓰지 않는다")
    void skipsWhenEndedBeforeScript() {
      String roomId = withoutSummary();
      doAnswer(
              invocation -> {
                RoomState state = invocation.getArgument(0);
                lifecycle.end(state.roomId(), "EMPTY_TIMEOUT");
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .restoreSummary(any(), any());

      reconciler.reconcile();

      assertThat(summaryOf(roomId)).isNull();
      assertInEverySet(roomId, StubFixtures.A2, "private", false);
      assertThat(redis.opsForHash().get(ANIME_COUNT, "23")).isNull();
    }
  }

  @Nested
  @DisplayName("청소")
  class Cleanup {

    @Test
    @DisplayName("끝난 지 1분이 지난 방의 남은 요약은 키를 지우고 종료 사건을 한 번 다시 내며 끝난 방 청소로 센다")
    void sweepsEndedRooms() {
      String roomId = seed(a1("끝난 방"));
      endRow(roomId, Duration.ofMinutes(2));
      double before = counter("yris.lobby.reconcile.cleaned", "kind", "ended");

      reconciler.reconcile();

      assertThat(redis.hasKey(info(roomId))).isFalse();
      assertThat(summaryOf(roomId)).isNull();
      assertThat(events.of(RoomEnded.class)).extracting(RoomEnded::roomId).containsExactly(roomId);
      assertThat(counter("yris.lobby.reconcile.cleaned", "kind", "ended") - before).isEqualTo(1);
    }

    @Test
    @DisplayName("끝난 지 1분이 안 된 방은 그대로 둔다")
    void keepsRecentlyEndedRooms() {
      String roomId = seed(a1("막 끝난 방"));
      endRow(roomId, Duration.ofSeconds(30));

      reconciler.reconcile();

      assertThat(summaryOf(roomId)).isNotNull();
      assertThat(events.of(RoomEnded.class)).isEmpty();
    }

    @Test
    @DisplayName("RDS에 행이 없는 방은 요약·집합·작품 집계·방 키를 지우고 사건은 내지 않는다")
    void removesRoomsMissingFromDatabase() {
      String roomId = seed(a1("행 없는 방").onA2());
      deleteRow(roomId);
      double before = counter("yris.lobby.reconcile.cleaned", "kind", "missing-row");

      reconciler.reconcile();

      assertThat(summaryOf(roomId)).isNull();
      assertInEverySet(roomId, StubFixtures.A2, "public", false);
      assertThat(redis.opsForHash().get(ANIME_COUNT, "23")).isNull();
      assertThat(redis.opsForHash().get(ANIME_TITLE, "23")).isNull();
      for (String key : List.of(info(roomId), members(roomId), kicked(roomId), joinOrder(roomId))) {
        assertThat(redis.hasKey(key)).as(key).isFalse();
      }
      assertThat(events.of(RoomEnded.class)).isEmpty();
      assertThat(counter("yris.lobby.reconcile.cleaned", "kind", "missing-row") - before)
          .isEqualTo(1);
    }

    @Test
    @DisplayName("여덟 집합에 모두 넣은 고아 한 방은 전부 사라지고 고아 청소로 한 방을 센다")
    void sweepsOrphans() {
      String live = seed(a1("멀쩡한 방"));
      String orphan = "r_" + UUID.randomUUID().toString().replace("-", "");
      for (String key : filterKeys(StubFixtures.A1, "public")) {
        redis.opsForZSet().add(key, orphan, 1);
      }
      double before = counter("yris.lobby.reconcile.cleaned", "kind", "orphan");

      reconciler.reconcile();

      assertInEverySet(orphan, StubFixtures.A1, "public", false);
      assertInEverySet(live, StubFixtures.A1, "public", true);
      assertThat(counter("yris.lobby.reconcile.cleaned", "kind", "orphan") - before).isEqualTo(1);
    }

    @Test
    @DisplayName("고아를 청소하는 중에 생긴 방의 멤버는 남는다")
    void keepsRoomCreatedDuringSweep() {
      String[] created = new String[1];
      doAnswer(
              invocation -> {
                created[0] = createA1Room(StubFixtures.U3);
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .sweepOrphans();

      reconciler.reconcile();

      assertInEverySet(created[0], StubFixtures.A1, "public", true);
    }
  }

  @Nested
  @DisplayName("잠금과 장애")
  class LockAndFailure {

    @Test
    @DisplayName("대조 둘이 겹치면 하나만 돈다")
    void runsOnce() throws Exception {
      CountDownLatch holding = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                holding.countDown();
                release.await(5, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .doCallRealMethod()
          .when(roomRedis)
          .summaryRoomIds();

      CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(reconciler::reconcile);
      assertThat(holding.await(5, TimeUnit.SECONDS)).isTrue();
      boolean second = reconciler.reconcile();
      release.countDown();

      assertThat(second).isFalse();
      assertThat(first.get(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("잠금 주인이 죽으면 수명이 지난 뒤 다른 인스턴스가 이어받는다")
    void takesOverExpiredLock() {
      redis.opsForValue().set(LOCK, "dead-owner", Duration.ofMillis(800));

      assertThat(reconciler.reconcile()).isFalse();
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(reconciler.reconcile()).isTrue());
    }

    @Test
    @DisplayName("성공한 회차는 잠금을 주기만큼 쥐고 있어 곧바로 온 다른 회차는 건너뛴다")
    void keepsLockAfterSuccess() {
      assertThat(reconciler.reconcile()).isTrue();

      assertThat(reconciler.reconcile()).isFalse();
      assertThat(redis.getExpire(LOCK, TimeUnit.MILLISECONDS)).isBetween(1L, 30_000L);
    }

    @Test
    @DisplayName("Redis가 실패한 회차는 ERROR를 남기고 잠금을 풀어, 곧바로 온 다음 회차가 이어받아 다시 한다")
    void retriesAfterFailure() {
      String roomId = seed(a1("다시 할 방").hostedBy(StubFixtures.U1));
      redis.opsForHash().put(info(roomId), "hostId", StubFixtures.U2.toString());
      RedisSystemException down =
          new RedisSystemException("redis down", new IllegalStateException());
      doThrow(down).doThrow(down).doCallRealMethod().when(roomRedis).summaryRoomIds();

      try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
        assertThat(reconciler.reconcile()).isTrue();
        assertThat(logs.errors()).hasSize(2).allMatch(message -> message.contains("stage="));
      }
      assertThat(redis.hasKey(LOCK)).isFalse();
      assertThat(summaryOf(roomId).get("hostId").asString()).isEqualTo(StubFixtures.U1.toString());

      assertThat(reconciler.reconcile()).isTrue();
      assertThat(summaryOf(roomId).get("hostId").asString()).isEqualTo(StubFixtures.U2.toString());
    }

    @Test
    @DisplayName("복구가 방마다 계속 실패해도 청소·고아 청소·방장 재동기·열린 방 수는 돌고, 실패한 방만 ERROR로 남는다")
    void isolatesFailingRooms() {
      String resynced = seed(a1("엇갈린 방").hostedBy(StubFixtures.U1));
      redis.opsForHash().put(info(resynced), "hostId", StubFixtures.U2.toString());
      String ended = seed(a1("끝난 방"));
      endRow(ended, Duration.ofMinutes(2));
      String missing = "r_" + insertRow(a1("되살릴 방")).toString().replace("-", "");
      String orphan = "r_" + UUID.randomUUID().toString().replace("-", "");
      filterKeys(StubFixtures.A1, "public").forEach(key -> redis.opsForZSet().add(key, orphan, 1));
      doThrow(new IllegalStateException("restore broken"))
          .when(spiedRestorer)
          .restore(any(), eq("reconciler"));

      try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
        assertThat(reconciler.reconcile()).isTrue();

        assertThat(logs.errors()).singleElement().asString().contains(missing);
      }
      assertThat(summaryOf(ended)).isNull();
      assertInEverySet(orphan, StubFixtures.A1, "public", false);
      assertThat(summaryOf(resynced).get("hostId").asString())
          .isEqualTo(StubFixtures.U2.toString());
      // 열린 방 수는 RDS 열린 방 행으로 센다 — 복구가 실패해 요약이 없는 열린 방(missing)도 든다(FDH-336).
      assertThat(liveRooms(false)).isEqualTo(2);
      assertThat(liveRooms(true)).isZero();
      assertThat(redis.hasKey(LOCK)).isTrue();
    }

    @Test
    @DisplayName("대조 한 번마다 INFO 한 줄을 남기고 열린 방 수를 잰다")
    void reportsEachRound() {
      seedMany(3, i -> a1("방 " + i));

      try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
        reconciler.reconcile();

        assertThat(logs.infos()).singleElement().asString().contains("lobby reconciled");
      }
      assertThat(liveRooms(false)).isEqualTo(3);
      assertThat(liveRooms(true)).isZero();
    }
  }

  /**
   * 봇이 연 방 — 표시 이름의 {@code FDH-336 케이스 n}은 {@code
   * yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md} §4 케이스 표 번호다. 「10의 방」은 시스템
   * 토큰으로, 「11의 방」은 회원 토큰으로 만든 공개방이다.
   */
  @Nested
  @DisplayName("봇이 연 방")
  class BotRooms {

    /** REST로 만든 방을 생성 유예(10초) 밖으로 옮긴다 — 대조는 갓 생긴 방을 되살리지 않는다. */
    private void createdLongAgo(String roomId) {
      jdbc.sql("UPDATE room SET created_at = now() - interval '20 seconds' WHERE room_uid = :uid")
          .param("uid", uidOf(roomId))
          .update();
    }

    @Test
    @DisplayName(
        "FDH-336 케이스 14 — 10의 방의 Redis 방 키·요약이 빠진 뒤 대조 한 번이 방을 되살리면 요약의 createdBySystem은 참이다")
    void restoresBotRoomFromRow() {
      String botRoom = createA1BotRoom(UUID.randomUUID());
      createdLongAgo(botRoom);
      flushRedis();

      reconciler.reconcile();

      assertThat(redis.hasKey(info(botRoom))).isTrue();
      assertThat(summaryOf(botRoom).get("createdBySystem").isBoolean()).isTrue();
      assertThat(summaryOf(botRoom).get("createdBySystem").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("FDH-336 케이스 15 — 10의 방·11의 방의 요약만 빠진 뒤 대조 한 번이 요약을 되살리면 10의 방은 참, 11의 방은 거짓이다")
    void restoresSummaryFromRow() {
      String botRoom = createA1BotRoom(UUID.randomUUID());
      String memberRoom = createA1Room(UUID.randomUUID());
      createdLongAgo(botRoom);
      createdLongAgo(memberRoom);
      redis.opsForHash().delete(SUMMARY, botRoom, memberRoom);

      reconciler.reconcile();

      assertThat(redis.hasKey(info(botRoom))).as("방 상태는 그대로 — 요약만 되살린다").isTrue();
      assertThat(summaryOf(botRoom).get("createdBySystem").asBoolean()).isTrue();
      assertThat(summaryOf(memberRoom).get("createdBySystem").isBoolean()).isTrue();
      assertThat(summaryOf(memberRoom).get("createdBySystem").asBoolean()).isFalse();
    }

    @Test
    @DisplayName(
        "FDH-336 케이스 35 — 열린 방이 봇 1·회원 2이고 끝난 봇 방이 1이면 대조 한 번 뒤 열린 방 수는 bot_room=true 1·false 2,"
            + " 합 3이다")
    void splitsLiveRoomGauge() {
      createA1BotRoom(UUID.randomUUID());
      String endedBotRoom = createA1BotRoom(UUID.randomUUID());
      lifecycle.end(endedBotRoom, "EMPTY_TIMEOUT");
      createA1Room(UUID.randomUUID());
      createA1Room(UUID.randomUUID());

      reconciler.reconcile();

      assertThat(liveRooms(true)).isEqualTo(1);
      assertThat(liveRooms(false)).isEqualTo(2);
      assertThat(liveRooms(true) + liveRooms(false)).isEqualTo(3);
    }

    @Test
    @DisplayName("FDH-336 케이스 36① — 열린 방이 회원 방 2뿐이면 bot_room=true 0·false 2다")
    void zeroBotRoomsWithoutBotGroup() {
      createA1BotRoom(UUID.randomUUID());
      reconciler.reconcile();
      assertThat(liveRooms(true)).as("앞 회차에 봇 방 하나").isEqualTo(1);
      jdbc.sql("UPDATE room SET status = 'ENDED', end_reason = 'EMPTY_TIMEOUT', ended_at = now()")
          .update();
      createA1Room(UUID.randomUUID());
      createA1Room(UUID.randomUUID());

      reconciler.reconcile();

      assertThat(liveRooms(true)).isZero();
      assertThat(liveRooms(false)).isEqualTo(2);
    }

    @Test
    @DisplayName("FDH-336 케이스 36② — 열린 방이 없으면 두 값 모두 0이다")
    void zeroBothWithoutLiveRooms() {
      createA1BotRoom(UUID.randomUUID());
      createA1Room(UUID.randomUUID());
      reconciler.reconcile();
      assertThat(liveRooms(true) + liveRooms(false)).as("앞 회차에 둘").isEqualTo(2);
      jdbc.sql("UPDATE room SET status = 'ENDED', end_reason = 'EMPTY_TIMEOUT', ended_at = now()")
          .update();

      reconciler.reconcile();

      assertThat(liveRooms(true)).isZero();
      assertThat(liveRooms(false)).isZero();
    }
  }

  @Nested
  @DisplayName("복구 경로의 작품 후보 animeId")
  class AnimeIdOnRestore {

    private String a1Room;
    private String a2Room;

    @BeforeEach
    void openA1AndA2() {
      a1Room = seed(a1("진격"));
      a2Room = seed(a1("예시").onA2());
    }

    private void assertAnimeIds() {
      JsonNode animes = json(lobby()).get("facets").get("animes");
      assertThat(animes).hasSize(2);
      for (JsonNode anime : animes) {
        if (anime.get("cowatchTitleId").asLong() == StubFixtures.A1) {
          assertThat(anime.get("animeId").asLong()).isEqualTo(9);
        } else {
          assertThat(anime.get("cowatchTitleId").asLong()).isEqualTo(StubFixtures.A2);
          assertThat(anime.get("animeId").isNull()).isTrue();
        }
      }
      assertThat(redis.opsForHash().get(ANIME_TITLE, "17"))
          .isEqualTo("{\"animeId\":9,\"title\":{\"ko\":\"진격의 거인\",\"en\":\"Attack on Titan\"}}");
      assertThat(redis.opsForHash().get(ANIME_TITLE, "23"))
          .isEqualTo("{\"animeId\":null,\"title\":{\"ko\":\"예시 작품\",\"en\":null}}");
    }

    @Test
    @DisplayName("Redis를 비운 뒤 대조하면(방 복구 경로) 작품 후보 animeId가 A1 9·A2 null이다")
    void afterFlush() {
      flushRedis();

      reconciler.reconcile();

      assertThat(roomIds(lobby())).containsExactlyInAnyOrder(a1Room, a2Room);
      assertAnimeIds();
    }

    @Test
    @DisplayName("방 상태는 두고 요약과 작품 집계의 17·23만 지운 뒤 대조하면(요약 복원 경로) 작품 후보 animeId가 A1 9·A2 null이다")
    void afterSummaryLoss() {
      redis.opsForHash().delete(SUMMARY, a1Room, a2Room);
      redis.opsForHash().delete(ANIME_COUNT, "17", "23");
      redis.opsForHash().delete(ANIME_TITLE, "17", "23");
      clearInvocations(roomRedis);

      reconciler.reconcile();

      verify(roomRedis, times(2)).restoreSummary(any(), any());
      assertAnimeIds();
    }
  }
}
