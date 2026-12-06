package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.room.service.LobbyReconciler;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;

/** 회차 완료 종료 — 끝 회차 비교, 중복·역순·두 출처, 빈 방과의 경합, 재시도, 발행 스레드 비차단. */
class EpisodeCompletionIntegrationTest extends RoomCloseIntegrationTestSupport {

  private static final String LOBBY_RECONCILE_LOCK = "cowatch:room:lobby:reconcile-lock";

  @Autowired LobbyReconciler lobbyReconciler;

  private void complete(String roomId, long cowatchEpisodeId) {
    eventPublisher.publishEvent(
        new EpisodeCompleted(roomId, new EpisodeRef(cowatchEpisodeId, 2, 12), 3, clock.instant()));
  }

  private double ended(String reason, String result) {
    return counter("yris.presence.room.ended", "reason", reason, "result", result);
  }

  private double result(String result) {
    return counter("yris.presence.episode-completed", "result", result);
  }

  @Nested
  @DisplayName("회차 비교")
  class Comparison {

    @Test
    @DisplayName("끝 회차 완료는 EPISODE_COMPLETED로 한 번 끝내고, 종료 명령 사유도 EPISODE_COMPLETED다")
    void endsOnLastEpisode() {
      double before = result("matched");

      complete(R1, 4138);
      awaitRoomClose();

      verify(lifecycle, times(1)).end(R1, "EPISODE_COMPLETED");
      assertThat(rdsState(R1)).contains("ENDED/EPISODE_COMPLETED");
      ArgumentCaptor<RoomEndedEnvelope> envelope = ArgumentCaptor.forClass(RoomEndedEnvelope.class);
      verify(control).publishEnd(eq(R1), envelope.capture());
      assertThat(envelope.getValue().reason()).isEqualTo("EPISODE_COMPLETED");
      assertThat(result("matched")).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("끝 회차 완료가 연달아 두 번 오면 두 번째는 끝난 방을 읽어 끝내지 않는다")
    void secondCompletionSeesEndedRoom() {
      complete(R1, 4138);
      awaitRoomClose();
      complete(R1, 4138);
      awaitRoomClose();

      verify(lifecycle, times(1)).end(R1, "EPISODE_COMPLETED");
      assertThat(ended.events).hasSize(1);
    }

    @Test
    @DisplayName("끝 회차 뒤에 앞 회차 완료가 와도 끝난 채이고 더 끝내지 않는다")
    void laterEarlierEpisodeKeepsEnded() {
      complete(R1, 4138);
      awaitRoomClose();
      complete(R1, 4137);
      awaitRoomClose();

      verify(lifecycle, times(1)).end(anyString(), anyString());
      assertThat(rdsState(R1)).contains("ENDED/EPISODE_COMPLETED");
    }

    @Test
    @DisplayName("작품이 지원 목록에서 빠져 회차 번호를 모르는 방도 같이보기 회차 ID가 끝 회차면 끝낸다")
    void endsRoomWhoseTitleLeftCatalog() {
      doReturn(Optional.empty()).when(catalog).findSupportedTitle(anyLong());
      RoomSnapshot room = roomAccess.find(R1).orElseThrow();
      assertThat(room.episodeRange().end().episode()).isNull();

      complete(R1, 4138);
      awaitRoomClose();

      assertThat(rdsState(R1)).contains("ENDED/EPISODE_COMPLETED");
    }

    @Test
    @DisplayName("끝난 방(1시간 전), 끝난 지 25시간 된 방, 없는 방의 완료는 끝내지 않고 DEBUG만 남긴다")
    void ignoresEndedOldOrMissingRooms() {
      String missing = "r_" + UUID.randomUUID().toString().replace("-", "");
      complete(R3, 4138);
      complete(missing, 4138);
      awaitRoomClose();
      clock.setMillis(T + Duration.ofHours(24).toMillis());
      complete(R3, 4138);
      awaitRoomClose();

      verify(lifecycle, never()).end(anyString(), anyString());
      assertThat(roomAccess.find(R3)).isEmpty();
    }
  }

  @Nested
  @DisplayName("재시도")
  class Retry {

    @Test
    @DisplayName("방 조회가 처음 두 번 실패하면 0.2초·1초를 두고 조회부터 다시 해 셋째 시도에 끝낸다")
    void endsOnThirdAttempt() {
      List<Long> attempts = new CopyOnWriteArrayList<>();
      doAnswer(
              invocation -> {
                attempts.add(System.nanoTime());
                if (attempts.size() <= 2) {
                  throw new DataAccessResourceFailureException("rds down");
                }
                return invocation.callRealMethod();
              })
          .when(roomAccess)
          .find(R1);

      complete(R1, 4138);
      awaitRoomClose();

      verify(lifecycle, times(1)).end(R1, "EPISODE_COMPLETED");
      assertThat(attempts).hasSize(3);
      Duration first = Duration.ofNanos(attempts.get(1) - attempts.get(0));
      Duration second = Duration.ofNanos(attempts.get(2) - attempts.get(1));
      // 간격 순서(0.2초 → 1초)를 가린다 — 느린 기계의 늦음은 넉넉히 받되, 두 간격이 바뀌거나 같으면 깨진다.
      assertThat(first).isBetween(Duration.ofMillis(190), Duration.ofMillis(700));
      assertThat(second).isBetween(Duration.ofMillis(990), Duration.ofMillis(1_700));
    }
  }

  @Test
  @DisplayName("방 조회가 막혀 있어도 발행은 그 조회를 기다리지 않고 돌아오고, 리스너는 room-close- 스레드에서 돈다")
  void doesNotBlockPublisher() throws Exception {
    AtomicReference<String> thread = new AtomicReference<>();
    CountDownLatch hold = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              thread.set(Thread.currentThread().getName());
              hold.await(10, TimeUnit.SECONDS);
              return invocation.callRealMethod();
            })
        .when(roomAccess)
        .find(R1);

    long started = System.nanoTime();
    complete(R1, 4129);
    Duration took = Duration.ofNanos(System.nanoTime() - started);

    // 조회가 아직 붙잡혀 있는데 발행이 돌아왔다 — 시간 대신 사건으로 본다(느린 러너의 첫 발행 비용에 흔들리지 않게).
    assertThat(hold.getCount()).isEqualTo(1);
    assertThat(took).isLessThan(Duration.ofSeconds(1));
    hold.countDown();
    awaitRoomClose();
    assertThat(thread.get()).startsWith("room-close-");
  }

  @Nested
  @DisplayName("경합")
  class Races {

    @Test
    @DisplayName("두 출처가 같은 끝 회차 완료를 함께 내 둘 다 LIVE를 읽어도, 조건부 종료는 한 번만 반영되고 사유는 하나다")
    void twoSourcesEndOnce() throws Exception {
      List<Integer> updated = countEndUpdates();
      CountDownLatch bothRead = new CountDownLatch(2);
      doAnswer(
              invocation -> {
                Object room = invocation.callRealMethod();
                bothRead.countDown();
                bothRead.await(5, TimeUnit.SECONDS);
                return room;
              })
          .when(roomAccess)
          .find(R1);

      double matched = result("matched");
      double ok = ended("EPISODE_COMPLETED", "ok");
      double already = ended("EPISODE_COMPLETED", "already-ended");

      try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
        complete(R1, 4138);
        complete(R1, 4138);
        awaitRoomClose();

        assertThat(logs.infos()).containsExactly("room.close");
      }

      assertThat(result("matched")).isEqualTo(matched + 1);
      assertThat(ended("EPISODE_COMPLETED", "ok")).isEqualTo(ok + 1);
      assertThat(ended("EPISODE_COMPLETED", "already-ended")).isEqualTo(already + 1);
      assertThat(bothRead.getCount()).isZero();
      verify(lifecycle, times(2)).end(R1, "EPISODE_COMPLETED");
      assertThat(rdsState(R1)).contains("ENDED/EPISODE_COMPLETED");
      assertThat(updated).containsExactlyInAnyOrder(1, 0);
      assertThat(ended.events).hasSizeBetween(1, 2);
      assertThat(ended.events)
          .allSatisfy(e -> assertThat(e.reason()).isEqualTo("EPISODE_COMPLETED"));
      verify(control, atMost(2)).publishEnd(eq(R1), any());
    }

    @Test
    @DisplayName("빈 방 마감과 끝 회차 완료가 겹쳐 두 끝내기가 함께 들어가도 종료는 한 번이고, 사유는 먼저 커밋한 쪽이며 늦은 끝내기도 성공한다")
    void emptyAndEpisodeRaceEndsOnce() throws Exception {
      List<Integer> updated = countEndUpdates();
      subscribe("c2", U2, R1);
      disconnect("c2", U2, R1);
      clock.setMillis(T + PERIOD);
      CountDownLatch bothEnding = new CountDownLatch(2);
      doAnswer(
              invocation -> {
                bothEnding.countDown();
                bothEnding.await(5, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .when(lifecycle)
          .end(eq(R1), anyString());

      double error = result("error");
      double emptyOk = ended("EMPTY_TIMEOUT", "ok");
      double episodeOk = ended("EPISODE_COMPLETED", "ok");
      double emptyAlready = ended("EMPTY_TIMEOUT", "already-ended");
      double episodeAlready = ended("EPISODE_COMPLETED", "already-ended");
      List<CapturedLogs.Event> closeLogs = new ArrayList<>();

      try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
        complete(R1, 4138);
        sweeper.sweepOnce();
        awaitRoomClose();

        logs.events().stream()
            .filter(e -> e.level().equals("INFO") && e.message().equals("room.close"))
            .forEach(closeLogs::add);
      }

      assertThat(bothEnding.getCount()).isZero();
      verify(lifecycle).end(R1, "EMPTY_TIMEOUT");
      verify(lifecycle).end(R1, "EPISODE_COMPLETED");
      assertThat(updated).containsExactlyInAnyOrder(1, 0);
      String reason = rdsState(R1).orElseThrow().substring("ENDED/".length());
      assertThat(reason).isIn("EMPTY_TIMEOUT", "EPISODE_COMPLETED");
      assertThat(ended.events)
          .isNotEmpty()
          .allSatisfy(e -> assertThat(e.reason()).isEqualTo(reason));
      assertThat(closeLogs)
          .singleElement()
          .satisfies(e -> assertThat(e.keyValues()).containsEntry("reason", reason));
      String loser = reason.equals("EMPTY_TIMEOUT") ? "EPISODE_COMPLETED" : "EMPTY_TIMEOUT";
      assertThat(ended(reason, "ok"))
          .isEqualTo((reason.equals("EMPTY_TIMEOUT") ? emptyOk : episodeOk) + 1);
      assertThat(ended(loser, "ok")).isEqualTo(loser.equals("EMPTY_TIMEOUT") ? emptyOk : episodeOk);
      // 방 상태를 지운 쪽이 RDS 사유로 성공을 남기고, 다른 쪽은 자기 사유로 already-ended를 남긴다 — RDS를 먼저 끝낸 쪽이 늘 이기지는 않는다.
      assertThat(
              ended("EMPTY_TIMEOUT", "already-ended") + ended("EPISODE_COMPLETED", "already-ended"))
          .isEqualTo(emptyAlready + episodeAlready + 1);
      assertThat(result("error")).isEqualTo(error);
    }

    /** 종료 스크립트의 첫 호출만 Redis 연결 오류로 실패하게 한다 — RDS는 이미 끝낸 뒤다. 실패했음을 알리는 래치를 돌려준다. */
    private CountDownLatch failFirstRedisEnd() {
      CountDownLatch failed = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                failed.countDown();
                throw new RedisConnectionFailureException("redis down");
              })
          .doCallRealMethod()
          .when(roomRedis)
          .end(eq(R1), anyLong(), any());
      return failed;
    }

    /** 이번에 남은 종료 성공 기록 — room.close INFO 줄과 사유별 ok 증가분. */
    private record Recorded(List<String> infoReasons, double emptyOk, double episodeOk) {}

    private Recorded recordDuring(ThrowingRunnable action) throws Exception {
      double emptyOk = ended("EMPTY_TIMEOUT", "ok");
      double episodeOk = ended("EPISODE_COMPLETED", "ok");
      List<String> reasons = new ArrayList<>();
      try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
        action.run();
        logs.events().stream()
            .filter(e -> e.level().equals("INFO") && e.message().equals("room.close"))
            .forEach(e -> reasons.add(String.valueOf(e.keyValues().get("reason"))));
      }
      return new Recorded(
          reasons,
          ended("EMPTY_TIMEOUT", "ok") - emptyOk,
          ended("EPISODE_COMPLETED", "ok") - episodeOk);
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
      void run() throws Exception;
    }

    @Test
    @DisplayName("빈 방 종료가 RDS를 끝낸 뒤 Redis 종료에서 실패하면 5초 뒤 다시 부른 호출이 성공을 한 번 기록한다")
    void emptyPartialFailureThenRetry() throws Exception {
      subscribe("c2", U2, R1);
      disconnect("c2", U2, R1);
      clock.setMillis(T + PERIOD);
      failFirstRedisEnd();

      Recorded recorded =
          recordDuring(
              () -> {
                sweeper.sweepOnce();
                assertThat(rdsState(R1)).contains("ENDED/EMPTY_TIMEOUT");
                clock.setMillis(T + PERIOD + 5_000);
                sweeper.sweepOnce();
                awaitRoomClose();
              });

      assertThat(recorded.infoReasons()).containsExactly("EMPTY_TIMEOUT");
      assertThat(recorded.emptyOk()).isEqualTo(1);
      assertThat(recorded.episodeOk()).isZero();
      assertThat(redis.hasKey("cowatch:room:room:" + R1 + ":info")).isFalse();
    }

    @Test
    @DisplayName("회차 완료 종료가 RDS를 끝낸 뒤 Redis 종료에서 실패하면 0.2초 뒤 다시 한 호출이 성공을 한 번 기록한다")
    void episodePartialFailureThenRetry() throws Exception {
      failFirstRedisEnd();
      double matched = result("matched");

      Recorded recorded =
          recordDuring(
              () -> {
                complete(R1, 4138);
                awaitRoomClose();
              });

      assertThat(recorded.infoReasons()).containsExactly("EPISODE_COMPLETED");
      assertThat(recorded.episodeOk()).isEqualTo(1);
      assertThat(recorded.emptyOk()).isZero();
      assertThat(result("matched")).isEqualTo(matched + 1);
      assertThat(rdsState(R1)).contains("ENDED/EPISODE_COMPLETED");
    }

    @Test
    @DisplayName(
        "회차 완료가 RDS를 끝낸 뒤 Redis에서 실패하고, 빈 방 스윕이 방 상태를 지운 뒤 회차 완료가 다시 해도 성공은 한 번이며 사유는 RDS의 회차 완료다")
    void bothPathsPartialFailure() throws Exception {
      subscribe("c2", U2, R1);
      disconnect("c2", U2, R1);
      clock.setMillis(T + PERIOD);
      CountDownLatch failed = failFirstRedisEnd();

      Recorded recorded =
          recordDuring(
              () -> {
                complete(R1, 4138);
                await(failed);
                sweeper.sweepOnce();
                awaitRoomClose();
              });

      assertThat(recorded.infoReasons()).containsExactly("EPISODE_COMPLETED");
      assertThat(recorded.episodeOk() + recorded.emptyOk()).isEqualTo(1);
      assertThat(recorded.episodeOk()).isEqualTo(1);
      assertThat(rdsState(R1)).contains("ENDED/EPISODE_COMPLETED");
      assertThat(redis.hasKey("cowatch:room:room:" + R1 + ":info")).isFalse();
    }

    @Test
    @DisplayName(
        "회차 완료가 RDS를 끝낸 뒤 Redis에서 재시도까지 모두 실패해 포기하면, 1분 뒤 로비 대조가 끝난 방을 청소하며 방 상태를 지운 호출이 성공을 한 번 기록한다")
    void lobbyCleanupFinishesAfterEpisodeGaveUp() throws Exception {
      AtomicBoolean redisDown = new AtomicBoolean(true);
      doAnswer(
              invocation -> {
                if (redisDown.get()) {
                  throw new RedisConnectionFailureException("redis down");
                }
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .end(eq(R1), anyLong(), any());
      double error = ended("EPISODE_COMPLETED", "error");
      double emptyAlready = ended("EMPTY_TIMEOUT", "already-ended");

      Recorded recorded =
          recordDuring(
              () -> {
                complete(R1, 4138);
                awaitRoomClose();
                assertThat(ended("EPISODE_COMPLETED", "error")).isEqualTo(error + 1);
                assertThat(rdsState(R1)).contains("ENDED/EPISODE_COMPLETED");
                assertThat(redis.hasKey("cowatch:room:room:" + R1 + ":info")).isTrue();

                redisDown.set(false);
                clock.setMillis(clock.millis() + 61_000);
                redis.delete(LOBBY_RECONCILE_LOCK);
                try {
                  assertThat(lobbyReconciler.reconcile()).isTrue();
                } finally {
                  redis.delete(LOBBY_RECONCILE_LOCK);
                }
                assertThat(closer.onEmptyExpired(R1)).isEqualTo(EmptyRoomOutcome.ENDED);
                awaitRoomClose();
              });

      assertThat(recorded.infoReasons()).containsExactly("EPISODE_COMPLETED");
      assertThat(recorded.episodeOk()).isEqualTo(1);
      assertThat(recorded.emptyOk()).isZero();
      assertThat(ended("EMPTY_TIMEOUT", "already-ended")).isEqualTo(emptyAlready + 1);
      assertThat(redis.hasKey("cowatch:room:room:" + R1 + ":info")).isFalse();
    }

    /** 조건부 종료 UPDATE가 바꾼 행 수를 모은다. */
    private List<Integer> countEndUpdates() {
      List<Integer> updated = new CopyOnWriteArrayList<>();
      doAnswer(
              invocation -> {
                int count = (int) invocation.callRealMethod();
                updated.add(count);
                return count;
              })
          .when(rows)
          .endIfLive(any(), anyString(), any());
      return updated;
    }
  }

  @Test
  @DisplayName("완료 사건은 스냅샷의 끝 회차만 본다 — 동기화 버전이 달라도 결과가 같다")
  void ignoresSyncVersion() {
    eventPublisher.publishEvent(
        new EpisodeCompleted(R1, new EpisodeRef(4138, null, null), 999, clock.instant()));
    awaitRoomClose();

    assertThat(rdsState(R1)).contains("ENDED/EPISODE_COMPLETED");
    verify(lifecycle).end(R1, "EPISODE_COMPLETED");
  }
}
