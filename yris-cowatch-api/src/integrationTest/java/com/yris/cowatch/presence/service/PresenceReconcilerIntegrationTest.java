package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.presence.config.RoomCloseProperties;
import com.yris.cowatch.presence.repository.EnsureResult;
import com.yris.cowatch.presence.repository.OrphanResult;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.room.dto.interdomain.command.CreateRoomCommand;
import com.yris.cowatch.room.service.LobbyReconciler;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.RedisSystemException;

/** 1분 대조 — 끝난 방 청소, 열린 방의 주인 없는 쌍 정리·타이머·로비 시청자 수, 읽기 순서, 잠금, 방별 실패 격리. */
class PresenceReconcilerIntegrationTest extends RoomCloseIntegrationTestSupport {

  private static final String LOBBY_ALL = "cowatch:room:lobby:viewers:all";

  @Autowired PresenceReconciler reconciler;
  @Autowired LobbyReconciler lobbyReconciler;
  @Autowired RoomCommandService commands;
  @Autowired RoomCloseMetrics roomCloseMetrics;
  @Autowired PresenceMetrics presenceMetrics;

  /** 성공한 회차는 잠금을 풀지 않는다(수명 60초) — 공유 Redis에 남겨 뒤 클래스의 대조를 막지 않게 지운다. */
  @AfterEach
  void releaseReconcileLock() {
    redis.delete(PresenceRedisKeys.RECONCILE_LOCK);
  }

  private double fixed(String kind) {
    return counter("yris.presence.reconcile.fixed", "kind", kind);
  }

  /** 새 공개방 — 방장은 새 사용자. 생성 시각은 지금 시계. */
  private String createRoom(UUID host) {
    return commands
        .create(
            new CreateRoomCommand(
                host, "대조", RoomVisibility.PUBLIC, 17, 4127, 4138, null, UsageContext.NONE))
        .roomId();
  }

  /** 잠금 수명이 성공한 회차 뒤 다음 회차를 막으므로, 60초가 지난 것처럼 잠금을 지운다. */
  private void lockExpired() {
    redis.delete(PresenceRedisKeys.RECONCILE_LOCK);
  }

  private PresenceReconciler otherServer(Duration lockTtl) {
    RoomCloseProperties.Reconcile base = roomCloseProperties.reconcile();
    RoomCloseProperties properties =
        new RoomCloseProperties(
            new RoomCloseProperties.Reconcile(
                false,
                base.interval(),
                base.initialDelay(),
                lockTtl,
                base.newRoomGrace(),
                base.statusBatch()),
            roomCloseProperties.roomClose(),
            roomCloseProperties.episodeCompleted());
    return new PresenceReconciler(
        repository, roomQueries, lobby, roomCloseMetrics, presenceMetrics, properties, clock);
  }

  private void seedPresence(String roomId) {
    redis.opsForHash().put(roomKey(roomId, "users"), U2.toString(), "1");
    redis.opsForHash().put(roomKey(roomId, "conns"), "c9", U2 + "|i9");
    redis.opsForSet().add(PresenceRedisKeys.instanceConns("i9"), roomId + "|c9");
    redis.opsForSet().add(PresenceRedisKeys.ROOMS, roomId);
    redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(roomId), T + PERIOD);
  }

  @Nested
  @DisplayName("열린 방 타이머")
  class Timers {

    @Test
    @DisplayName(
        "생성 리스너가 Redis 오류로 타이머를 못 걸면 ERROR·지표를 남기고, 30초 뒤 대조가 빈 방·유예를 대조 시각 + 60초로 걸어 그 뒤 끝난다")
    void recoversFailedCreateListener() {
      doThrow(new RedisSystemException("down", new IllegalStateException()))
          .doCallRealMethod()
          .when(repository)
          .ensureTimersForCreatedRoom(anyString(), any());
      double before = counter("yris.presence.room-created.timer.failed");
      String room;
      try (CapturedLogs logs = CapturedLogs.of(RoomTimerListener.class)) {
        room = createRoom(UUID.randomUUID());

        assertThat(logs.errors()).containsExactly("room.created.timer.failed");
      }
      assertThat(counter("yris.presence.room-created.timer.failed")).isEqualTo(before + 1);
      assertThat(timer(TimerKind.EMPTY, room)).isNull();

      clock.setMillis(T + 30_000);
      reconciler.reconcileOnce();

      assertThat(timer(TimerKind.EMPTY, room)).isEqualTo((double) (T + 30_000 + PERIOD));
      assertThat(timer(TimerKind.GRACE, room)).isEqualTo((double) (T + 30_000 + PERIOD));
      clock.setMillis(T + 30_000 + PERIOD);
      sweeper.sweepOnce();
      verify(lifecycle).end(room, "EMPTY_TIMEOUT");
      assertThat(rdsState(room)).contains("ENDED/EMPTY_TIMEOUT");
    }

    @Test
    @DisplayName(
        "RDS에 열려 있지만 방 상태가 없는 방은 로비 대조가 복구하기 전 회차엔 건너뛰고(로비 갱신 0), 복구 뒤 회차가 빈 방·유예를 걸어 60초 뒤 끝난다")
    void armsAfterLobbyRestores() {
      assertThat(redis.hasKey(PresenceRedisKeys.roomInfo(R2))).isFalse();
      List<Object> results = new CopyOnWriteArrayList<>();
      doAnswer(
              invocation -> {
                Object result = invocation.callRealMethod();
                results.add(result);
                return result;
              })
          .when(repository)
          .removeOrphanConns(eq(R2), any());
      doAnswer(
              invocation -> {
                Object result = invocation.callRealMethod();
                results.add(result);
                return result;
              })
          .when(repository)
          .ensureTimers(eq(R2), any());

      try (CapturedLogs logs = CapturedLogs.of(PresenceReconciler.class)) {
        assertThat(reconciler.reconcileOnce()).isTrue();

        assertThat(logs.errors()).isEmpty();
        assertThat(logs.events())
            .filteredOn(e -> e.message().equals("room.close.reconcile"))
            .singleElement()
            .satisfies(e -> assertThat(e.keyValues()).containsEntry("failed", 0));
      }

      assertThat(results)
          .containsExactly(new OrphanResult(true, 0), new EnsureResult(true, false, false));
      assertThat(timer(TimerKind.EMPTY, R2)).isNull();
      verify(lobby, never()).update(eq(R2), anyLong());
      lobbyReconciler.reconcile();
      assertThat(redis.hasKey(PresenceRedisKeys.roomInfo(R2))).isTrue();
      lockExpired();
      clock.setMillis(T + 60_000);

      reconciler.reconcileOnce();

      assertThat(timer(TimerKind.EMPTY, R2)).isEqualTo((double) (T + 60_000 + PERIOD));
      assertThat(timer(TimerKind.GRACE, R2)).isEqualTo((double) (T + 60_000 + PERIOD));
      clock.setMillis(T + 60_000 + PERIOD);
      sweeper.sweepOnce();
      assertThat(rdsState(R2)).contains("ENDED/EMPTY_TIMEOUT");
    }

    @Test
    @DisplayName("생성 5초 된 방은 타이머가 없어도 맞추지 않는다")
    void leavesNewRoomAlone() {
      doReturn(new EnsureResult(false, false, false))
          .doCallRealMethod()
          .when(repository)
          .ensureTimersForCreatedRoom(anyString(), any());
      String room = createRoom(UUID.randomUUID());
      clock.setMillis(T + 5_000);
      clearInvocations(repository);

      reconciler.reconcileOnce();

      verify(repository, never()).removeOrphanConns(eq(room), any());
      verify(repository, never()).ensureTimers(eq(room), any());
      assertThat(timer(TimerKind.EMPTY, room)).isNull();
    }

    @Test
    @DisplayName("방장 연결이 없고 다른 사람만 있으며 유예·보류·빈 방 원소가 없으면 유예를 대조 시각 + 60초로, 유예 기록을 지금 방장 버전(3)으로 건다")
    void armsGraceForAbsentHost() {
      redis.opsForHash().put(PresenceRedisKeys.roomInfo(R1), "hostVersion", "3");
      subscribe("c2", U2, R1);
      redis.delete(roomKey(R1, "host-grace"));
      repository.removeTimers(R1);
      double before = fixed("grace-armed");

      reconciler.reconcileOnce();

      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + PERIOD));
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(hash(roomKey(R1, "host-grace")))
          .isEqualTo(Map.of("absentHost", U1.toString(), "hostVersion", "3", "held", "0"));
      assertThat(fixed("grace-armed")).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("이미 맞는 방은 원소 점수를 바꾸지 않고 fixed가 늘지 않는다 — 빈 방·유예가 걸린 방, 방장 부재가 보류된 방")
    void leavesConsistentRoomsAlone() {
      long deadline = T + 30_000;
      redis
          .opsForHash()
          .putAll(
              roomKey(R1, "host-grace"),
              Map.of("absentHost", U1.toString(), "hostVersion", "0", "held", "0"));
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.EMPTY.member(R1), deadline);
      redis.opsForZSet().add(PresenceRedisKeys.TIMERS, TimerKind.GRACE.member(R1), deadline);
      roomAccess.find(R2);
      repository.memberInit(R2, 0);
      subscribe("c3", U3, R2);
      redis
          .opsForHash()
          .putAll(
              roomKey(R2, "host-grace"),
              Map.of("absentHost", U2.toString(), "hostVersion", "0", "held", "1"));
      repository.removeTimers(R2);
      double empty = fixed("empty-armed");
      double grace = fixed("grace-armed");

      reconciler.reconcileOnce();

      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) deadline);
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) deadline);
      assertThat(timer(TimerKind.GRACE, R2)).isNull();
      assertThat(timer(TimerKind.EMPTY, R2)).isNull();
      assertThat(hash(roomKey(R2, "host-grace"))).containsEntry("held", "1");
      assertThat(fixed("empty-armed")).isEqualTo(empty);
      assertThat(fixed("grace-armed")).isEqualTo(grace);
    }

    @Test
    @DisplayName("로비 점수의 시청자 몫이 어긋나 있으면 접속 상태 시청자 수로 되돌리고, 로비 집합에서 빠진 방은 되살리지 않는다")
    void resyncsLobbyViewers() {
      subscribe("c2", U2, R1);
      subscribe("c3", U3, R1);
      subscribe("c4", U4, R1);
      Double score = redis.opsForZSet().score(LOBBY_ALL, R1);
      assertThat(score).isNotNull();
      redis.opsForZSet().add(LOBBY_ALL, R1, score % 10_000_000);

      reconciler.reconcileOnce();

      verify(lobby).update(R1, 3);
      assertThat(Math.floor(redis.opsForZSet().score(LOBBY_ALL, R1) / 10_000_000)).isEqualTo(3);

      redis.opsForZSet().remove(LOBBY_ALL, R1);
      lockExpired();
      reconciler.reconcileOnce();
      assertThat(redis.opsForZSet().score(LOBBY_ALL, R1)).isNull();
    }
  }

  @Nested
  @DisplayName("청소")
  class Purge {

    @Test
    @DisplayName("종료 뒤처리 청소가 실패해 키가 남은 끝난 방은 대조가 키·색인·타이머·서버별 쌍을 지우고, 끝내기·종료 사건은 더 없다")
    void purgesEndedRoomLeftovers() {
      seedPresence(R1);
      doThrow(new RedisSystemException("down", new IllegalStateException()))
          .when(repository)
          .purgeRoom(R1);
      lifecycle.end(R1, "EMPTY_TIMEOUT");
      awaitRoomClose();
      assertThat(presenceLeftovers(R1)).isNotEmpty();
      doCallRealMethod().when(repository).purgeRoom(anyString());
      clearInvocations(lifecycle);
      int endedEvents = ended.events.size();
      double before = fixed("purged");

      reconciler.reconcileOnce();

      assertThat(presenceLeftovers(R1)).isEmpty();
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceConns("i9"))).isEmpty();
      verify(lifecycle, never()).end(anyString(), anyString());
      assertThat(ended.events).hasSize(endedEvents);
      assertThat(fixed("purged")).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("RDS 행이 없는 방 ID의 키를 지운다")
    void purgesRoomWithoutRow() {
      String gone = "r_" + UUID.randomUUID().toString().replace("-", "");
      seedPresence(gone);

      reconciler.reconcileOnce();

      assertThat(presenceLeftovers(gone)).isEmpty();
    }

    @Test
    @DisplayName("색인의 형식 이상 원소는 행 없음으로 보고 청소를 불러 지운다 — 예외 없음")
    void purgesMalformedIndexEntry() {
      redis.opsForSet().add(PresenceRedisKeys.ROOMS, "junk");

      try (CapturedLogs logs = CapturedLogs.of(PresenceReconciler.class)) {
        assertThat(reconciler.reconcileOnce()).isTrue();

        assertThat(logs.errors()).isEmpty();
      }
      verify(repository).purgeRoom("junk");
      assertThat(redis.opsForSet().isMember(PresenceRedisKeys.ROOMS, "junk")).isFalse();
    }

    @Test
    @DisplayName("RDS가 끝났는데 252 방 상태가 남은 방은 청소가 SKIPPED로 두고, 로비 대조의 끝내기 재호출 → 종료 뒤처리가 지운다")
    void leavesRoomWithStateToLobbyReconcile() {
      subscribe("c2", U2, R1);
      jdbc.sql(
              "UPDATE room SET status = 'ENDED', end_reason = 'EMPTY_TIMEOUT',"
                  + " ended_at = :at, updated_at = :at WHERE room_uid = :uid")
          .param("at", Timestamp.from(at(-120_000)))
          .param("uid", uidOf(R1))
          .update();
      double before = fixed("purged");

      reconciler.reconcileOnce();

      verify(repository).purgeRoom(R1);
      assertThat(fixed("purged")).isEqualTo(before);
      assertThat(hash(roomKey(R1, "users"))).containsKey(U2.toString());

      lobbyReconciler.reconcile();
      awaitRoomClose();

      verify(lifecycle).end(R1, "EMPTY_TIMEOUT");
      assertThat(presenceLeftovers(R1)).isEmpty();
    }

    @Test
    @DisplayName("252 방 상태가 남고 RDS 행만 없어 빈 방 처리기가 청소를 건너뛴 방은 로비 대조가 방 상태를 지운 뒤 대조가 키를 지운다")
    void purgesAfterLobbyRemovesMissingRow() {
      subscribe("c2", U2, R1);
      disconnect("c2", U2, R1);
      jdbc.sql(
              "DELETE FROM room_participation WHERE room_id ="
                  + " (SELECT id FROM room WHERE room_uid = :uid)")
          .param("uid", uidOf(R1))
          .update();
      jdbc.sql("DELETE FROM room WHERE room_uid = :uid").param("uid", uidOf(R1)).update();
      clock.setMillis(T + PERIOD);
      sweeper.sweepOnce();
      assertThat(presenceLeftovers(R1)).isNotEmpty();

      lobbyReconciler.reconcile();
      reconciler.reconcileOnce();

      assertThat(presenceLeftovers(R1)).isEmpty();
    }

    @Test
    @DisplayName("종료 실행기가 대기열 초과로 버린 뒤처리의 키는 다음 대조가 지운다")
    void purgesAfterRejectedFollowUp() throws Exception {
      seedPresence(R1);
      CountDownLatch release = new CountDownLatch(1);
      try {
        fillRoomClose(release);
        lifecycle.end(R1, "EMPTY_TIMEOUT");
      } finally {
        release.countDown();
      }
      awaitRoomClose();
      assertThat(presenceLeftovers(R1)).isNotEmpty();

      reconciler.reconcileOnce();

      assertThat(presenceLeftovers(R1)).isEmpty();
    }

    @Test
    @DisplayName("멈추며 버린 뒤처리의 키는 다른 서버의 대조가 지운다")
    void purgesAfterDroppedOnStop() {
      seedPresence(R1);
      roomClose.stop();
      try {
        lifecycle.end(R1, "EMPTY_TIMEOUT");
      } finally {
        roomClose.start();
      }
      assertThat(presenceLeftovers(R1)).isNotEmpty();

      otherServer(Duration.ofSeconds(60)).reconcileOnce();

      assertThat(presenceLeftovers(R1)).isEmpty();
    }
  }

  @Nested
  @DisplayName("읽기 순서")
  class ReadOrder {

    @Test
    @DisplayName("색인을 읽은 뒤 열린 방 목록 전에 새 방이 생기고 방장이 들어와도, 그 방 키는 그대로이고 생성 유예로 맞추지 않는다")
    void roomCreatedBetweenReads() throws Exception {
      CountDownLatch betweenReads = new CountDownLatch(1);
      CountDownLatch created = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                betweenReads.countDown();
                created.await(10, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .when(roomQueries)
          .listLiveRooms();
      UUID host = UUID.randomUUID();

      Future<Boolean> round = side.submit(reconciler::reconcileOnce);
      await(betweenReads);
      String room = createRoom(host);
      subscribe("cn", host, room);
      created.countDown();
      assertThat(round.get(10, TimeUnit.SECONDS)).isTrue();

      verify(repository, never()).purgeRoom(room);
      verify(repository, never()).removeOrphanConns(eq(room), any());
      verify(repository, times(1)).ensureTimersForCreatedRoom(eq(room), any());
      verify(repository, never()).ensureTimers(eq(room), any());
      assertThat(hash(roomKey(room, "users"))).containsKey(host.toString());
      assertThat(redis.opsForSet().isMember(PresenceRedisKeys.ROOMS, room)).isTrue();
    }

    @Test
    @DisplayName("상태 읽기에서 행 없음이던 방이 청소 직전 다시 읽을 때 열려 있으면(초기화로 되살아남) 지우지 않는다")
    void recheckSeesRoomBack() {
      subscribe("c2", U2, R1);
      UUID hidden = UUID.randomUUID();
      jdbc.sql("UPDATE room SET room_uid = :hidden WHERE room_uid = :uid")
          .param("hidden", hidden)
          .param("uid", uidOf(R1))
          .update();
      AtomicInteger reads = new AtomicInteger();
      doAnswer(
              invocation -> {
                if (reads.incrementAndGet() == 2) {
                  jdbc.sql("UPDATE room SET room_uid = :uid WHERE room_uid = :hidden")
                      .param("hidden", hidden)
                      .param("uid", uidOf(R1))
                      .update();
                }
                return invocation.callRealMethod();
              })
          .when(roomQueries)
          .findStatuses(List.of(R1));

      reconciler.reconcileOnce();

      assertThat(reads.get()).isEqualTo(2);
      verify(repository, never()).purgeRoom(R1);
      assertThat(hash(roomKey(R1, "users"))).containsKey(U2.toString());
    }
  }

  @Nested
  @DisplayName("잠금")
  class Lock {

    @Test
    @DisplayName("두 서버가 동시에 잠금을 잡으러 가도 한 서버만 대조한다")
    void onlyOneServerRuns() throws Exception {
      CountDownLatch bothTrying = new CountDownLatch(2);
      doAnswer(
              invocation -> {
                bothTrying.countDown();
                bothTrying.await(5, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .when(repository)
          .tryLock(eq(PresenceRedisKeys.RECONCILE_LOCK), anyString(), any());
      PresenceReconciler other = otherServer(Duration.ofSeconds(60));

      Future<Boolean> a = side.submit(reconciler::reconcileOnce);
      Future<Boolean> b = side.submit(other::reconcileOnce);

      assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder(true, false);
      verify(repository, times(1)).roomIndex();
    }

    @Test
    @DisplayName("성공한 회차는 잠금을 남겨 곧바로 이어진 다른 서버의 회차가 건너뛴다 — 잠금 수명은 60초 이하")
    void successfulRoundKeepsLock() {
      assertThat(reconciler.reconcileOnce()).isTrue();

      assertThat(otherServer(Duration.ofSeconds(60)).reconcileOnce()).isFalse();
      Long ttl = redis.getExpire(PresenceRedisKeys.RECONCILE_LOCK, TimeUnit.MILLISECONDS);
      assertThat(ttl).isBetween(1L, 60_000L);
    }

    @Test
    @DisplayName("단계가 실패한 회차는 자기 토큰의 잠금만 풀어 다음 서버가 곧바로 이어받고, 그새 남이 잡은 잠금은 풀지 않는다")
    void failedRoundReleasesOwnLockOnly() {
      doThrow(new RedisSystemException("down", new IllegalStateException()))
          .doCallRealMethod()
          .when(repository)
          .roomIndex();

      assertThat(reconciler.reconcileOnce()).isTrue();
      assertThat(redis.hasKey(PresenceRedisKeys.RECONCILE_LOCK)).isFalse();
      assertThat(otherServer(Duration.ofSeconds(60)).reconcileOnce()).isTrue();

      lockExpired();
      doAnswer(
              invocation -> {
                redis.opsForValue().set(PresenceRedisKeys.RECONCILE_LOCK, "other-server");
                throw new RedisSystemException("down", new IllegalStateException());
              })
          .when(repository)
          .roomIndex();
      assertThat(reconciler.reconcileOnce()).isTrue();
      assertThat(redis.opsForValue().get(PresenceRedisKeys.RECONCILE_LOCK))
          .isEqualTo("other-server");
    }

    @Test
    @DisplayName("잠금을 잡은 서버가 죽으면 잠금 수명이 지난 뒤 다른 서버가 대조한다")
    void otherServerTakesOverAfterTtl() throws Exception {
      Duration ttl = Duration.ofMillis(500);
      PresenceReconciler dying = otherServer(ttl);
      PresenceReconciler survivor = otherServer(ttl);

      assertThat(dying.reconcileOnce()).isTrue();
      assertThat(survivor.reconcileOnce()).isFalse();
      Thread.sleep(ttl.toMillis() + 200);

      assertThat(survivor.reconcileOnce()).isTrue();
    }
  }

  @Test
  @DisplayName("열린 방 셋 중 하나의 타이머 확인이 실패하면 나머지 둘은 맞추고 로그의 실패 수는 1이며, 다음 회차는 셋 다 맞춘다")
  void isolatesOneRoomFailure() {
    roomAccess.find(R2);
    String third = createRoom(UUID.randomUUID());
    clock.setMillis(T + 11_000);
    AtomicInteger calls = new AtomicInteger();
    doAnswer(
            invocation -> {
              if (calls.incrementAndGet() == 2) {
                throw new RedisSystemException("down", new IllegalStateException());
              }
              return invocation.callRealMethod();
            })
        .when(repository)
        .ensureTimers(anyString(), any());
    clearInvocations(lobby);

    try (CapturedLogs logs = CapturedLogs.of(PresenceReconciler.class)) {
      reconciler.reconcileOnce();

      assertThat(logs.events())
          .filteredOn(e -> e.message().equals("room.close.reconcile"))
          .singleElement()
          .satisfies(e -> assertThat(e.keyValues()).containsEntry("failed", 1));
    }
    assertThat(calls.get()).isEqualTo(3);
    verify(lobby, times(2)).update(anyString(), anyLong());

    lockExpired();
    clearInvocations(lobby);
    try (CapturedLogs logs = CapturedLogs.of(PresenceReconciler.class)) {
      reconciler.reconcileOnce();

      assertThat(logs.events())
          .filteredOn(e -> e.message().equals("room.close.reconcile"))
          .singleElement()
          .satisfies(e -> assertThat(e.keyValues()).containsEntry("failed", 0));
    }
    verify(lobby).update(eq(R1), anyLong());
    verify(lobby).update(eq(R2), anyLong());
    verify(lobby).update(eq(third), anyLong());
  }

  @Test
  @DisplayName("Redis가 비고 재구축이 연결을 다시 쓰기 전에 대조가 빈 방·유예를 걸어도, 재구축의 연결 추가가 두 원소를 지워 끝내기·방장 교체가 없다")
  void rebuildCancelsTimersArmedAfterFlush() {
    subscribe("c1", U1, R1);
    flushRedis();
    roomAccess.find(R1);

    reconciler.reconcileOnce();
    assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + PERIOD));
    assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + PERIOD));

    heartbeat.beatOnce();
    awaitRebuild(rebuilder);

    assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    assertThat(timer(TimerKind.GRACE, R1)).isNull();
    clock.setMillis(T + PERIOD);
    sweeper.sweepOnce();
    verify(lifecycle, never()).end(anyString(), anyString());
    verify(lifecycle, never()).changeHost(anyString(), any(), anyString(), anyLong());
  }

  @Nested
  @DisplayName("주인 없는 쌍")
  class OrphanPairs {

    /** 방장 U1 연결 없음, U2의 c9만 서버 i9의 쌍으로 남고 타이머 원소 없음. */
    private void orphanPair() {
      repository.add(R1, "c9", U2, "i9", at(0));
      repository.removeTimers(R1);
      redis.delete(roomKey(R1, "host-grace"));
      assertThat(hash(roomKey(R1, "conns"))).containsEntry("c9", U2 + "|i9");
    }

    @Test
    @DisplayName("생존 집합에 없는 서버의 쌍은 지우고 같은 회차에 빈 방·유예를 걸며, 60초 뒤 스윕이 끝낸다")
    void removesPairOfDeadServer() {
      orphanPair();
      double orphan = fixed("orphan-cleaned");
      double grace = fixed("grace-armed");

      reconciler.reconcileOnce();

      verify(repository, times(1)).removeOrphanConns(eq(R1), any());
      assertThat(hash(roomKey(R1, "conns"))).doesNotContainKey("c9");
      assertThat(hash(roomKey(R1, "users"))).doesNotContainKey(U2.toString());
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceConns("i9")))
          .doesNotContain(R1 + "|c9");
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + PERIOD));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + PERIOD));
      assertThat(fixed("orphan-cleaned")).isEqualTo(orphan + 1);
      assertThat(fixed("grace-armed")).isEqualTo(grace + 1);

      clock.setMillis(T + PERIOD);
      sweeper.sweepOnce();
      verify(lifecycle, times(1)).end(R1, "EMPTY_TIMEOUT");
    }

    @Test
    @DisplayName("쌍의 서버가 생존 집합에 있으면 쌍을 두고 빈 방은 걸지 않으며 유예만 건다")
    void keepsPairOfLiveServer() {
      orphanPair();
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, "i9", T);

      reconciler.reconcileOnce();

      assertThat(hash(roomKey(R1, "conns"))).containsEntry("c9", U2 + "|i9");
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + PERIOD));
    }
  }
}
