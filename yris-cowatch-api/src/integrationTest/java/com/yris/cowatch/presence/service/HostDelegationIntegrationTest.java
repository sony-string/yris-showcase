package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.realtime.LocalTables;
import com.yris.cowatch.common.record.RoomRecordSubmitter;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.presence.PresenceProbes.Published;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.room.dto.interdomain.command.CreateRoomCommand;
import com.yris.cowatch.room.repository.RoomSummary;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.room.service.RoomIds;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 위임 처리기 통합 — 실제 Redis 스크립트·방장 교체·기록 실행기로 겹친 처리, 동시 두 처리기, 위임 직후 끊김, 방 종료 경합, Redis 유실, 처리 중 서버 종료를
 * 본다. 경합은 다른 스레드를 래치로 그 지점에 세운다.
 */
class HostDelegationIntegrationTest extends PresenceIntegrationTestSupport {

  private static final long GRACE = 60_000;

  @Autowired HostDelegation hostDelegation;
  @Autowired HostChangeBroadcastListener broadcaster;
  @Autowired PresenceReconciler reconciler;
  @Autowired RoomLifecycle lifecycle;
  @Autowired JdbcClient jdbc;
  @Autowired ApplicationContext context;
  @Autowired RoomCommandService commands;

  private ExecutorService side;

  /** 고정 비번방 R2는 끝내 둔다 — 그 방장 U2가 R1의 위임에서 입장 순서 그대로 후보가 되게(다른 열린 방의 방장은 뒤로 밀린다). */
  @BeforeEach
  void prepare() {
    endFixtureR2();
    doNothing().when(publisher).request(anyString());
    repository.memberInit(R1, 0);
    side = Executors.newCachedThreadPool();
  }

  @AfterEach
  void stopSide() {
    side.shutdownNow();
    broadcaster.awaitIdle(Duration.ofSeconds(5));
  }

  private static GraceExpiry expiry() {
    return new GraceExpiry(R1, U1, 0, null);
  }

  private void disconnect(String connectionId, UUID userId) {
    LocalTables.disconnect(registry, connectionId);
    presence.onDisconnected(connectionId, userId, Set.of(R1));
  }

  /** U1·U2·U3가 접속해 있다가 T에 U1이 끊겨 유예가 걸린 상태. */
  private void hostLeftWithTwoOthers() {
    subscribe("c1", U1, R1);
    subscribe("c2", U2, R1);
    subscribe("c3", U3, R1);
    disconnect("c1", U1);
  }

  private Map<Object, Object> grace() {
    return hash(roomKey(R1, "host-grace"));
  }

  private List<Map<String, Object>> handoverRows() {
    return jdbc.sql(
            """
            SELECT h.previous_host_uid, h.new_host_uid, h.host_version FROM room_host_handover h
            JOIN room r ON r.id = h.room_id WHERE r.room_uid = :uid
            """)
        .param("uid", StubFixtures.R1_UID)
        .query()
        .listOfRows();
  }

  private long rdsHostVersion() {
    return jdbc.sql("SELECT host_version FROM room WHERE room_uid = :uid")
        .param("uid", StubFixtures.R1_UID)
        .query(Long.class)
        .single();
  }

  private List<Published> hostChanges() {
    assertThat(broadcaster.awaitIdle(Duration.ofSeconds(5))).isTrue();
    return events.ofType(HostChangeBroadcastListener.EVENT_TYPE);
  }

  private void awaitRows(int expected) {
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(handoverRows()).hasSize(expected));
  }

  private void await(CountDownLatch latch) throws InterruptedException {
    assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
  }

  /**
   * 봇이 연 방의 위임 — 표시 이름의 {@code FDH-336 케이스 n}은 {@code
   * yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md} §4 케이스 표 번호다.
   */
  @Nested
  @DisplayName("봇이 연 방")
  class BotRoom {

    @Test
    @DisplayName(
        "FDH-336 케이스 12 — 봇이 연 방에 회원이 들어온 뒤 봇 연결이 끊겨 유예 만료로 회원에게 넘어가도 방 행·요약의 createdBySystem은"
            + " 참 그대로이고 요약은 방장만 회원으로 바뀐다")
    void keepsCreatedBySystemAfterDelegation() {
      UUID bot = UUID.randomUUID();
      String room =
          commands
              .create(
                  new CreateRoomCommand(
                      bot,
                      "시계 봇 방",
                      RoomVisibility.PUBLIC,
                      17,
                      4127,
                      4138,
                      null,
                      new UsageContext(null, false, null, true)))
              .roomId();
      RoomSummary before = roomRedis.findSummary(room).orElseThrow();
      commands.join(room, U3, null, UsageContext.NONE, null);
      subscribe("b1", bot, room);
      subscribe("c3", U3, room);
      LocalTables.disconnect(registry, "b1");
      presence.onDisconnected("b1", bot, Set.of(room));
      delegation.next.add(hostDelegation::onGraceExpired);

      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();

      assertThat(hash(PresenceRedisKeys.roomInfo(room))).containsEntry("hostId", U3.toString());
      assertThat(
              jdbc.sql("SELECT host_uid, created_by_system FROM room WHERE room_uid = :uid")
                  .param("uid", RoomIds.parse(room).orElseThrow())
                  .query()
                  .singleRow())
          .containsEntry("host_uid", U3)
          .containsEntry("created_by_system", true);
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(
              () -> assertThat(roomRedis.findSummary(room).orElseThrow().hostId()).isEqualTo(U3));
      RoomSummary after = roomRedis.findSummary(room).orElseThrow();
      assertThat(after.createdBySystem()).isTrue();
      assertThat(after).usingRecursiveComparison().ignoringFields("hostId").isEqualTo(before);
      Object json = redis.opsForHash().get("cowatch:room:lobby:summary", room);
      assertThat(json.toString()).contains("\"createdBySystem\":true");
    }
  }

  @Nested
  @DisplayName("후보 거르기")
  class Candidates {

    @Test
    @DisplayName("부재 방장 말고 접속자가 없으면 교체 없이 NO_CANDIDATE이고 스윕이 보류로 바꾼다")
    void holdsWhenNoCandidate() {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      disconnect("c1", U1);
      clock.setMillis(T + 10_000);
      disconnect("c2", U2);
      delegation.next.add(hostDelegation::onGraceExpired);

      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();

      assertThat(grace()).containsEntry("held", "1");
      assertThat(hash(PresenceRedisKeys.roomInfo(R1)))
          .containsEntry("hostId", U1.toString())
          .containsEntry("hostVersion", "0");
      assertThat(rdsHostVersion()).isZero();
    }

    @Test
    @DisplayName("강퇴돼 입장 순서에서 빠졌지만 아직 접속으로 남은 U2는 후보가 아니라 U3에게 한 번의 시도로 넘긴다")
    void skipsKickedMemberStillConnected() {
      hostLeftWithTwoOthers();
      assertThat(roomRedis.kick(R1, U1, U2).name()).isEqualTo("KICKED");
      assertThat(hash(roomKey(R1, "users"))).containsEntry(U2.toString(), "1");

      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        assertThat(hostDelegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);

        assertThat(logs.events().getFirst().keyValues())
            .containsEntry("tried", 1)
            .containsEntry("newHostId", U3);
      }
      assertThat(hash(PresenceRedisKeys.roomInfo(R1))).containsEntry("hostId", U3.toString());
    }

    @Test
    @DisplayName("보류 해소 대상 U3이 강퇴돼 입장 순서에 없으면 접속 중이어도 부르지 않고 U2에게 넘긴다")
    void skipsKickedResolveTarget() {
      hostLeftWithTwoOthers();
      assertThat(roomRedis.kick(R1, U1, U3).name()).isEqualTo("KICKED");

      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        assertThat(hostDelegation.onGraceExpired(new GraceExpiry(R1, U1, 0, U3)))
            .isEqualTo(DelegationOutcome.DELEGATED);

        assertThat(logs.events().getFirst().keyValues())
            .containsEntry("tried", 1)
            .containsEntry("newHostId", U2);
      }
    }
  }

  @Nested
  @DisplayName("다른 방 방장")
  class OtherRoomHosts {

    /** 다른 열린 방 하나를 RDS에 넣는다 — 그 방의 방장은 R1의 위임에서 다른 후보 뒤로 밀린다. */
    private void openRoomHostedBy(UUID host) {
      jdbc.sql(
              """
              INSERT INTO room (room_uid, title, visibility, cowatch_title_id, start_cowatch_episode_id,
                                end_cowatch_episode_id, created_by, host_uid, host_version, status,
                                created_at, updated_at)
              VALUES (:uid, '다른 방', 'PUBLIC', 17, 4127, 4138, :host, :host, 0, 'LIVE', now(), now())
              """)
          .param("uid", UUID.randomUUID())
          .param("host", host)
          .update();
    }

    private long liveRoomsHostedBy(UUID user) {
      return jdbc.sql("SELECT count(*) FROM room WHERE host_uid = :u AND status = 'LIVE'")
          .param("u", user)
          .query(Long.class)
          .single();
    }

    private void sweepAt(long offset) {
      delegation.next.add(hostDelegation::onGraceExpired);
      clock.setMillis(T + offset);
      sweeper.sweepOnce();
    }

    @Test
    @DisplayName("입장이 이른 U2가 다른 방의 방장이면 뒤로 미루고 U3에게 넘긴다 — U2는 두 방의 방장이 되지 않는다")
    void defersHostOfAnotherRoom() {
      openRoomHostedBy(U2);
      hostLeftWithTwoOthers();

      sweepAt(GRACE + 1);

      assertThat(hash(PresenceRedisKeys.roomInfo(R1)))
          .containsEntry("hostId", U3.toString())
          .containsEntry("hostVersion", "1");
      assertThat(liveRoomsHostedBy(U2)).isEqualTo(1);
      awaitRows(1);
      assertThat(handoverRows().getFirst()).containsEntry("new_host_uid", U3);
    }

    @Test
    @DisplayName("접속 후보가 모두 다른 방의 방장이면 입장이 가장 이른 U2에게 넘긴다 — U2는 두 방의 방장이 되고 방은 그대로 열려 있다")
    void delegatesToEarliestWhenAllHostElsewhere() {
      openRoomHostedBy(U2);
      openRoomHostedBy(U3);
      hostLeftWithTwoOthers();

      sweepAt(GRACE + 1);

      assertThat(hash(PresenceRedisKeys.roomInfo(R1)))
          .containsEntry("hostId", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(rdsHostVersion()).isEqualTo(1);
      assertThat(liveRoomsHostedBy(U2)).isEqualTo(2);
      assertThat(liveRoomsHostedBy(U3)).isEqualTo(1);
      assertThat(grace()).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(emptyRooms.calls).isEmpty();
      awaitRows(1);
      assertThat(handoverRows().getFirst())
          .containsEntry("previous_host_uid", U1)
          .containsEntry("new_host_uid", U2)
          .containsEntry("host_version", 1L);
      assertThat(hostChanges()).hasSize(1);
    }

    @Test
    @DisplayName(
        "교체가 RDS에만 커밋된 방(Redis는 옛 방장)에서 접속 후보가 없으면 Redis를 RDS 방장에 맞춰 그 위임을 기록하고 새 방장의 유예를 건다")
    void alignsCommittedHandoverWithoutCandidate() {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      disconnect("c1", U1);
      // 앞선 처리의 교체가 RDS에만 커밋되고 스크립트는 돌지 않은 상태 — 그 새 방장 U2는 곧 끊겼다.
      jdbc.sql("UPDATE room SET host_uid = :host, host_version = 1 WHERE room_uid = :uid")
          .param("host", U2)
          .param("uid", StubFixtures.R1_UID)
          .update();
      // 빈 방 원소가 유예 원소보다 늦게 만료되게 조금 뒤에 끊는다 — 유예 판정이 빈 방보다 먼저 오게.
      clock.setMillis(T + 5_000);
      disconnect("c2", U2);

      sweepAt(GRACE + 1);

      assertThat(hash(PresenceRedisKeys.roomInfo(R1)))
          .containsEntry("hostId", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(grace())
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1");
      awaitRows(1);
      assertThat(handoverRows().getFirst())
          .containsEntry("previous_host_uid", U1)
          .containsEntry("new_host_uid", U2)
          .containsEntry("host_version", 1L);
      assertThat(hostChanges()).hasSize(1);
    }
  }

  @Nested
  @DisplayName("교체 스크립트 시간 초과")
  class ScriptTimeout {

    /** 목록 변화분 방송 중 방장이 바뀐 것만 (방장 버전)으로. */
    private List<String> hostViewerCounts() {
      return events.ofType(ViewerCountPublisher.EVENT_TYPE).stream()
          .map(p -> (ViewerCountPayload) p.payload())
          .filter(p -> p.hostVersion() > 0)
          .map(p -> p.hostUserId() + " " + p.hostVersion())
          .toList();
    }

    @Test
    @DisplayName(
        "Redis가 멈칫해 교체 스크립트가 클라이언트 시간 초과 뒤 서버에서 돌아도 위임이 끝나 기록 한 행·room.host-changed 한 번·2초 안 목록 변화분이 나간다")
    void completesWhenScriptRunsAfterClientTimeout() {
      hostLeftWithTwoOthers();
      // 교체 스크립트를 미리 올려 둔다 — 멈춤 중 처음 부르면 스크립트 적재 재전송까지 시간 초과에 걸린다.
      roomRedis.changeHost(R1, U1, 0);
      redis.opsForZSet().remove(PresenceRedisKeys.TIMERS, TimerKind.VC.member(R1));
      AtomicBoolean pauseOnce = new AtomicBoolean(true);
      doAnswer(
              invocation -> {
                if (!pauseOnce.getAndSet(false)) {
                  return invocation.callRealMethod();
                }
                // 고정 멈춤 시간 대신 사건으로 푼다 — 클라이언트 시간 초과가 난 뒤에 풀어야, 쌓인 교체 스크립트가 시간 초과 뒤 서버에서
                // 먼저 돌고 다시 읽기가 그 결과를 본다.
                TestcontainersConfiguration.pauseRedis();
                try {
                  return invocation.callRealMethod();
                } finally {
                  TestcontainersConfiguration.unpauseRedis();
                }
              })
          .when(roomRedis)
          .changeHost(eq(R1), eq(U2), anyLong());

      try (CapturedLogs logs = CapturedLogs.of(RoomLifecycle.class)) {
        assertThat(hostDelegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);

        assertThat(logs.warnings()).containsExactly("room.host.script-timeout-applied");
      }
      awaitRows(1);
      assertThat(handoverRows().getFirst())
          .containsEntry("previous_host_uid", U1)
          .containsEntry("new_host_uid", U2)
          .containsEntry("host_version", 1L);
      assertThat(hostChanges()).hasSize(1);
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 1000));
      clock.setMillis(T + 1000);
      sweeper.sweepOnce();
      assertThat(hostViewerCounts()).containsExactly(U2 + " 1");
    }

    /** 방장 변경 방송을 (새 방장, 방장 버전)으로. */
    private List<String> hostChangeVersions() {
      return hostChanges().stream()
          .map(p -> (HostChangedPayload) p.payload())
          .map(p -> p.host().userId() + " " + p.hostVersion())
          .toList();
    }

    /**
     * U1이 끊겨 유예가 끝난 뒤 첫 스윕의 위임에서 교체 스크립트가 Redis에 반영됐는데 클라이언트는 시간 초과이고, 바로 뒤 다시 읽기도 실패해 처리기가 RETRY다
     * — 방장은 (U2, 1)인데 기록·방송이 없고 U1의 유예가 5초 뒤로 미뤄져 남는다.
     */
    private void retriedAfterAppliedChange() {
      hostLeftWithTwoOthers();
      redis.opsForZSet().remove(PresenceRedisKeys.TIMERS, TimerKind.VC.member(R1));
      AtomicBoolean timeoutOnce = new AtomicBoolean(true);
      AtomicBoolean rereadFails = new AtomicBoolean();
      doAnswer(
              invocation -> {
                Object result = invocation.callRealMethod();
                if (timeoutOnce.getAndSet(false)) {
                  rereadFails.set(true);
                  throw new QueryTimeoutException("redis command timed out");
                }
                return result;
              })
          .when(roomRedis)
          .changeHost(eq(R1), eq(U2), anyLong());
      // 시간 초과 바로 뒤의 다시 읽기만 실패시킨다 — 교체 앞의 방 찾기도 같은 읽기를 쓴다.
      doAnswer(
              invocation -> {
                if (rereadFails.getAndSet(false)) {
                  throw new QueryTimeoutException("still timing out");
                }
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .findState(R1);
      delegation.next.add(hostDelegation::onGraceExpired);
      delegation.staleTarget = hostDelegation;

      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();
      assertThat(delegation.calls).hasSize(1);
      assertThat(hash(PresenceRedisKeys.roomInfo(R1))).containsEntry("hostId", U2.toString());
      assertThat(hostChanges()).isEmpty();
      assertThat(grace()).containsEntry("absentHost", U1.toString());
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE + 1 + 5000));
    }

    /** 복구가 끝난 뒤 — 기록 한 행(U1→U2·1), room.host-changed (U2, 1) 한 번, 표시·복구 원소 없음. */
    private void assertRecovered() {
      awaitRows(1);
      assertThat(handoverRows().getFirst())
          .containsEntry("previous_host_uid", U1)
          .containsEntry("new_host_uid", U2)
          .containsEntry("host_version", 1L);
      assertThat(hostChangeVersions()).containsExactly(U2 + " 1");
      assertThat(hash(roomKey(R1, "host-stale"))).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    @Test
    @DisplayName(
        "다시 읽기까지 실패해 처리기가 RETRY여도 다음 스윕의 낡은 유예 판정이 남긴 복구 표시로 위임 기록·room.host-changed·확인 발행을 잇는다")
    void recoversThroughStaleGraceWhenRereadFails() {
      retriedAfterAppliedChange();

      long s = T + GRACE + 1 + 5000;
      clock.setMillis(s);
      sweeper.sweepOnce();
      assertThat(grace()).isEmpty();
      assertThat(delegation.staleCalls).isEmpty();
      assertThat(hash(roomKey(R1, "host-stale"))).containsExactly(Map.entry("0", U1.toString()));
      sweeper.sweepOnce();

      assertThat(delegation.calls).hasSize(1);
      assertThat(delegation.staleCalls)
          .containsExactly(new StaleGrace(R1, U2, 1, List.of(new StaleGrace.Mark(0, U1, U2))));
      assertRecovered();
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (s + 1000));
      clock.setMillis(s + 1000);
      sweeper.sweepOnce();
      assertThat(hostViewerCounts()).containsExactly(U2 + " 1");
    }

    @Test
    @DisplayName(
        "RETRY 뒤 새 방장 U2가 연결을 하나 더 열어 낡은 유예가 지워져도 복구 표시로 기록 한 행·room.host-changed 한 번·2초 안 목록 변화분이 나간다")
    void recoversWhenNewHostOpensAnotherConnection() {
      retriedAfterAppliedChange();
      long t = T + GRACE + 1 + 2000;
      clock.setMillis(t);

      subscribe("c2b", U2, R1);
      assertThat(grace()).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) t);
      sweeper.sweepOnce();

      assertThat(delegation.calls).hasSize(1);
      assertRecovered();
      clock.setMillis(t + 1000);
      sweeper.sweepOnce();
      assertThat(hostViewerCounts()).containsExactly(U2 + " 1");
    }

    @Test
    @DisplayName("RETRY 뒤 새 방장 U2가 나가 유예가 (U2, 1)로 덮여도 복구 표시로 버전 1 기록이 남고, 그 유예가 끝나면 버전 2 기록도 남는다")
    void recoversWhenNewHostLeaves() {
      retriedAfterAppliedChange();
      long t = T + GRACE + 1 + 2000;
      clock.setMillis(t);

      disconnect("c2", U2);
      assertThat(grace())
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(hash(roomKey(R1, "host-stale"))).containsExactly(Map.entry("0", U1.toString()));
      clock.setMillis(t + 1000);
      sweeper.sweepOnce();
      sweeper.sweepOnce();

      assertRecovered();
      clock.setMillis(t + 2000);
      sweeper.sweepOnce();
      assertThat(hostViewerCounts()).containsExactly(U2 + " 1");

      delegation.next.add(hostDelegation::onGraceExpired);
      clock.setMillis(t + GRACE + 1);
      sweeper.sweepOnce();

      awaitRows(2);
      assertThat(handoverRows())
          .extracting(row -> row.get("previous_host_uid") + ">" + row.get("new_host_uid"))
          .containsExactlyInAnyOrder(U1 + ">" + U2, U2 + ">" + U3);
      assertThat(handoverRows()).extracting(row -> row.get("host_version")).contains(1L, 2L);
      assertThat(hostChangeVersions()).containsExactly(U2 + " 1", U3 + " 2");
    }

    @Test
    @DisplayName("RETRY 뒤 1분 대조가 낡은 유예를 지워도 복구 표시로 기록 한 행·room.host-changed 한 번·2초 안 목록 변화분이 나간다")
    void recoversWhenReconcileClearsGrace() {
      retriedAfterAppliedChange();
      long t = T + GRACE + 1 + 2000;
      clock.setMillis(t);
      heartbeat.beatOnce();

      reconciler.reconcileOnce();
      assertThat(grace()).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) t);
      sweeper.sweepOnce();

      assertThat(delegation.calls).hasSize(1);
      assertRecovered();
      clock.setMillis(t + 1000);
      sweeper.sweepOnce();
      assertThat(hostViewerCounts()).containsExactly(U2 + " 1");
    }
  }

  @Nested
  @DisplayName("강퇴자 방장 갈라짐")
  class KickedHostSplit {

    @Test
    @DisplayName(
        "RDS는 강퇴된 U2가 (U2, 1)이고 Redis는 (U1, 0)이면 U3 교체가 강퇴 보정으로 (U3, 2)가 돼 기록 한 행(U1→U3·2)을 남기고 다음 스윕은 되풀이하지 않는다")
    void delegatesOnceOverKickedRdsHost() {
      hostLeftWithTwoOthers();
      jdbc.sql("UPDATE room SET host_uid = :host, host_version = 1 WHERE room_uid = :uid")
          .param("host", U2)
          .param("uid", StubFixtures.R1_UID)
          .update();
      assertThat(roomRedis.kick(R1, U1, U2).name()).isEqualTo("KICKED");
      assertThat(hash(roomKey(R1, "users"))).containsEntry(U2.toString(), "1");
      delegation.next.add(hostDelegation::onGraceExpired);
      delegation.next.add(hostDelegation::onGraceExpired);

      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();

      assertThat(delegation.calls).hasSize(1);
      assertThat(hash(PresenceRedisKeys.roomInfo(R1)))
          .containsEntry("hostId", U3.toString())
          .containsEntry("hostVersion", "2");
      awaitRows(1);
      assertThat(handoverRows().getFirst())
          .containsEntry("previous_host_uid", U1)
          .containsEntry("new_host_uid", U3)
          .containsEntry("host_version", 2L);
      assertThat(grace()).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();

      clock.setMillis(T + 200_000);
      sweeper.sweepOnce();
      assertThat(delegation.calls).hasSize(1);
      assertThat(handoverRows()).hasSize(1);
    }
  }

  @Nested
  @DisplayName("겹친 처리")
  class Overlap {

    @Test
    @DisplayName(
        "후보를 읽은 뒤 다른 처리가 (U2, 1)로 먼저 넘기고 U2가 끊기면, U3 교체는 SAME·(U2, 1)이라 그 값으로 한 번 기록하고 방송은 합계 1회이며 다른 처리가 건 유예는 남는다")
    void recordsOtherHandoverOnce() throws Exception {
      hostLeftWithTwoOthers();
      CountDownLatch read = new CountDownLatch(1);
      CountDownLatch otherDone = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                Object result = invocation.callRealMethod();
                read.countDown();
                otherDone.await(5, TimeUnit.SECONDS);
                return result;
              })
          .when(repository)
          .candidates(eq(R1), eq(U1), eq(U3));

      Future<DelegationOutcome> ours =
          side.submit(() -> hostDelegation.onGraceExpired(new GraceExpiry(R1, U1, 0, U3)));
      await(read);
      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);
      disconnect("c2", U2);
      assertThat(grace()).containsEntry("absentHost", U2.toString());
      otherDone.countDown();

      assertThat(ours.get(5, TimeUnit.SECONDS)).isEqualTo(DelegationOutcome.DELEGATED);
      awaitRows(1);
      assertThat(handoverRows().getFirst())
          .containsEntry("previous_host_uid", U1)
          .containsEntry("new_host_uid", U2)
          .containsEntry("host_version", 1L);
      assertThat(hostChanges()).hasSize(1);
      assertThat(grace())
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
    }

    @Test
    @DisplayName("두 처리기가 같은 만료를 동시에 처리해도 방장 교체는 한 번(버전 1)이고 위임 기록 한 행, 방송 한 번이다")
    void handlesConcurrentProcessorsOnce() throws Exception {
      hostLeftWithTwoOthers();
      CyclicBarrier bothRead = new CyclicBarrier(2);
      doAnswer(
              invocation -> {
                Object result = invocation.callRealMethod();
                bothRead.await(5, TimeUnit.SECONDS);
                return result;
              })
          .when(repository)
          .candidates(eq(R1), eq(U1), eq(null));

      Future<DelegationOutcome> first = side.submit(() -> hostDelegation.onGraceExpired(expiry()));
      Future<DelegationOutcome> second = side.submit(() -> hostDelegation.onGraceExpired(expiry()));

      assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(DelegationOutcome.DELEGATED);
      assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(DelegationOutcome.DELEGATED);
      assertThat(rdsHostVersion()).isEqualTo(1);
      assertThat(hash(PresenceRedisKeys.roomInfo(R1))).containsEntry("hostVersion", "1");
      awaitRows(1);
      assertThat(hostChanges()).hasSize(1);
    }
  }

  @Nested
  @DisplayName("위임 직후 새 방장 끊김")
  class NewHostLeaves {

    private void blockAfterRead(CountDownLatch read, CountDownLatch injected) {
      doAnswer(
              invocation -> {
                Object result = invocation.callRealMethod();
                read.countDown();
                injected.await(5, TimeUnit.SECONDS);
                return result;
              })
          .when(repository)
          .candidates(eq(R1), eq(U1), eq(null));
    }

    @Test
    @DisplayName("후보를 읽은 뒤 교체 전에 U2의 마지막 연결이 끊기면 위임 뒤 U2 몫 유예(버전 1)가 T + 60초로 걸린다")
    void startsGraceForNewHostWhoLeft() throws Exception {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      subscribe("c3", U3, R1);
      disconnect("c1", U1);
      CountDownLatch read = new CountDownLatch(1);
      CountDownLatch injected = new CountDownLatch(1);
      blockAfterRead(read, injected);

      Future<DelegationOutcome> outcome =
          side.submit(() -> hostDelegation.onGraceExpired(expiry()));
      await(read);
      disconnect("c2", U2);
      injected.countDown();

      assertThat(outcome.get(5, TimeUnit.SECONDS)).isEqualTo(DelegationOutcome.DELEGATED);
      assertThat(grace())
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1")
          .containsEntry("held", "0");
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
    }

    @Test
    @DisplayName("끊긴 U2가 마지막 접속자라 빈 방 원소가 걸려 있어도 위임 뒤 U2 몫 유예를 똑같이 건다")
    void startsGraceEvenWithEmptyTimer() throws Exception {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      disconnect("c1", U1);
      CountDownLatch read = new CountDownLatch(1);
      CountDownLatch injected = new CountDownLatch(1);
      blockAfterRead(read, injected);

      Future<DelegationOutcome> outcome =
          side.submit(() -> hostDelegation.onGraceExpired(expiry()));
      await(read);
      disconnect("c2", U2);
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + GRACE));
      injected.countDown();

      assertThat(outcome.get(5, TimeUnit.SECONDS)).isEqualTo(DelegationOutcome.DELEGATED);
      assertThat(grace())
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + GRACE));
    }

    @Test
    @DisplayName("새 방장 U2가 접속해 있으면 위임 뒤 유예가 없다")
    void noGraceWhenNewHostConnected() {
      hostLeftWithTwoOthers();

      assertThat(hostDelegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);

      assertThat(grace()).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
    }
  }

  @Nested
  @DisplayName("방 종료와 경합")
  class EndRace {

    @Test
    @DisplayName("방이 먼저 끝났으면 ROOM_ENDED이고 위임 기록은 없다")
    void endsBeforeDelegation() {
      hostLeftWithTwoOthers();
      lifecycle.end(R1, "EMPTY_TIMEOUT");

      assertThat(hostDelegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.ROOM_ENDED);

      assertThat(handoverRows()).isEmpty();
    }

    @Test
    @DisplayName("교체가 커밋된 뒤 방이 끝나고 방송 리스너가 종료 스크립트 뒤에 돌면, 기록 한 행·방 ENDED이고 방송은 없다(room-absent)")
    void endsAfterChangeBeforeBroadcast() throws Exception {
      hostLeftWithTwoOthers();
      CountDownLatch resolving = new CountDownLatch(1);
      CountDownLatch ended = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                resolving.countDown();
                ended.await(5, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .when(names)
          .resolve(any());
      double roomAbsent = counter("yris.presence.host-changed.broadcast", "result", "room-absent");

      assertThat(hostDelegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);
      await(resolving);
      lifecycle.end(R1, "EMPTY_TIMEOUT");
      ended.countDown();

      awaitRows(1);
      assertThat(
              jdbc.sql("SELECT status FROM room WHERE room_uid = :uid")
                  .param("uid", StubFixtures.R1_UID)
                  .query(String.class)
                  .single())
          .isEqualTo("ENDED");
      assertThat(hostChanges()).isEmpty();
      assertThat(counter("yris.presence.host-changed.broadcast", "result", "room-absent"))
          .isEqualTo(roomAbsent + 1);
    }
  }

  @Nested
  @DisplayName("Redis 유실 뒤")
  class AfterRedisLoss {

    @Test
    @DisplayName("Redis를 비운 뒤 재구축이 RDS 버전 0으로 유예를 다시 건 방은 만료 스윕에서 기대값 0으로 교체해 (U2, 1)이다")
    void delegatesAfterRebuild() {
      LocalTables.subscribe(registry, "c2", U2, R1);
      LocalTables.subscribe(registry, "c3", U3, R1);
      flushRedis();
      heartbeat.beatOnce();
      awaitRebuild(rebuilder);
      assertThat(grace())
          .containsEntry("absentHost", U1.toString())
          .containsEntry("hostVersion", "0");
      delegation.next.add(hostDelegation::onGraceExpired);

      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();

      assertThat(delegation.calls).containsExactly(expiry());
      assertThat(hash(PresenceRedisKeys.roomInfo(R1)))
          .containsEntry("hostId", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(rdsHostVersion()).isEqualTo(1);
    }

    @Test
    @DisplayName("후보 읽기 직전 방 상태만 비면 방 찾기로 한 번 되살린 뒤 다시 읽어 위임한다")
    void restoresRoomStateBeforeReading() {
      hostLeftWithTwoOthers();
      doAnswer(
              invocation -> {
                redis.delete(PresenceRedisKeys.roomInfo(R1));
                return invocation.callRealMethod();
              })
          .doCallRealMethod()
          .when(repository)
          .candidates(eq(R1), eq(U1), eq(null));
      clearInvocations(roomAccess);

      assertThat(hostDelegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);

      verify(roomAccess, times(1)).find(R1);
      assertThat(hash(PresenceRedisKeys.roomInfo(R1))).containsEntry("hostId", U2.toString());
    }
  }

  @Nested
  @DisplayName("처리 중 서버 종료")
  class ServerKilled {

    /** 서버가 죽었음을 흉내 내는 오류 — 처리기 밖으로 새어 스레드가 끝난다. */
    private static final class Killed extends Error {
      Killed() {
        super("server killed");
      }
    }

    @Test
    @DisplayName(
        "교체 커밋 직후 기록 제출 전에 서버가 죽으면 다음 스윕이 낡은 유예로 정리하며 방장 (U2, 1)을 두고 두 번째 교체 없이 빠진 위임 기록을 잇는다")
    void staleGraceAfterKilledServer() throws Exception {
      hostLeftWithTwoOthers();
      doThrow(new QueryTimeoutException("listener ensure failed"))
          .doCallRealMethod()
          .when(repository)
          .ensureTimers(eq(R1), any());
      RoomRecordSubmitter dying =
          record -> {
            throw new Killed();
          };
      HostDelegation killedServer =
          new HostDelegation(
              repository,
              lifecycle,
              roomAccess,
              dying,
              context.getBean(PresenceMetrics.class),
              context.getBean(PresenceProperties.class),
              new Random(7),
              context,
              context.getBean(Clock.class));

      Future<DelegationOutcome> dead = side.submit(() -> killedServer.onGraceExpired(expiry()));
      assertThatThrownBy(() -> dead.get(5, TimeUnit.SECONDS))
          .isInstanceOf(ExecutionException.class)
          .hasCauseInstanceOf(Killed.class);
      assertThat(grace()).containsEntry("absentHost", U1.toString());
      double staleHost =
          counter("yris.presence.timer.fired", "type", "grace", "result", "stale_host");
      delegation.next.add(hostDelegation::onGraceExpired);
      delegation.staleTarget = hostDelegation;

      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();
      sweeper.sweepOnce();

      assertThat(delegation.calls).isEmpty();
      assertThat(delegation.staleCalls)
          .containsExactly(new StaleGrace(R1, U2, 1, List.of(new StaleGrace.Mark(0, U1, U2))));
      assertThat(counter("yris.presence.timer.fired", "type", "grace", "result", "stale_host"))
          .isEqualTo(staleHost + 1);
      assertThat(grace()).isEmpty();
      assertThat(hash(PresenceRedisKeys.roomInfo(R1)))
          .containsEntry("hostId", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(rdsHostVersion()).isEqualTo(1);
      awaitRows(1);
      assertThat(handoverRows().getFirst())
          .containsEntry("previous_host_uid", U1)
          .containsEntry("new_host_uid", U2)
          .containsEntry("host_version", 1L);
      assertThat(hostChanges()).hasSize(1);
    }
  }

  @Nested
  @DisplayName("정상 위임의 자기 표시")
  class OwnMark {

    @Test
    @DisplayName(
        "정상 위임에서 방장 변경 리스너가 옛 유예 {U1, 0}을 복구 표시 {0: U1}로 남겨도 위임 완료가 표시와 복구 원소를 지워,"
            + " 복구 처리기는 0회이고 기록 1행·room.host-changed 1회다")
    void handoverClearsListenerMark() {
      hostLeftWithTwoOthers();
      List<Map<Object, Object>> marksBeforeCompletion = new ArrayList<>();
      doAnswer(
              invocation -> {
                marksBeforeCompletion.add(hash(roomKey(R1, "host-stale")));
                return invocation.callRealMethod();
              })
          .when(repository)
          .handoverComplete(eq(R1), eq(U1), eq(0L), any());
      delegation.next.add(hostDelegation::onGraceExpired);
      delegation.staleTarget = hostDelegation;

      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();

      assertThat(marksBeforeCompletion).containsExactly(Map.of("0", U1.toString()));
      assertThat(hash(roomKey(R1, "host-stale"))).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
      sweeper.sweepOnce();
      assertThat(delegation.calls).hasSize(1);
      assertThat(delegation.staleCalls).isEmpty();
      awaitRows(1);
      assertThat(handoverRows().getFirst())
          .containsEntry("previous_host_uid", U1)
          .containsEntry("new_host_uid", U2)
          .containsEntry("host_version", 1L);
      assertThat(hostChanges()).hasSize(1);
    }
  }

  @Nested
  @DisplayName("복구가 다음 교체보다 늦음")
  class DelayedRecovery {

    /** 다음 교체 호출에서 교체 스크립트를 반영한 뒤 시간 초과를 던질 새 방장 — 바로 뒤 다시 읽기도 한 번 실패한다. */
    private final Set<UUID> timeoutFor = ConcurrentHashMap.newKeySet();

    private final AtomicBoolean rereadFails = new AtomicBoolean();
    private final AtomicBoolean staleFails = new AtomicBoolean();

    /** 다음 타이머 확인 한 번을 순간 장애로 실패시킨다 — 방장 변경 리스너의 실패는 사건 오류 처리기가 삼킨다. */
    private final AtomicBoolean ensureFailsOnce = new AtomicBoolean();

    @BeforeEach
    void stubTimeouts() {
      doAnswer(
              invocation -> {
                Object result = invocation.callRealMethod();
                if (timeoutFor.remove(invocation.<UUID>getArgument(1))) {
                  rereadFails.set(true);
                  throw new QueryTimeoutException("redis command timed out");
                }
                return result;
              })
          .when(roomRedis)
          .changeHost(eq(R1), any(UUID.class), anyLong());
      doAnswer(
              invocation -> {
                if (rereadFails.getAndSet(false)) {
                  throw new QueryTimeoutException("still timing out");
                }
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .findState(R1);
      doAnswer(
              invocation -> {
                if (ensureFailsOnce.getAndSet(false)) {
                  throw new RedisConnectionFailureException("ensure failed");
                }
                return invocation.callRealMethod();
              })
          .when(repository)
          .ensureTimers(eq(R1), any());
      delegation.staleTarget =
          new HostDelegationHandler() {
            @Override
            public DelegationOutcome onGraceExpired(GraceExpiry expiry) {
              throw new UnsupportedOperationException();
            }

            @Override
            public void onStaleGrace(StaleGrace stale) {
              if (staleFails.get()) {
                throw new IllegalStateException("stale handler failing");
              }
              hostDelegation.onStaleGrace(stale);
            }
          };
    }

    /** 위임 기록을 방장 버전 순 「v버전 이전>새」로. */
    private List<String> records() {
      return handoverRows().stream()
          .sorted(Comparator.comparingLong(row -> (Long) row.get("host_version")))
          .map(
              row ->
                  "v"
                      + row.get("host_version")
                      + " "
                      + name(row.get("previous_host_uid"))
                      + ">"
                      + name(row.get("new_host_uid")))
          .toList();
    }

    private String name(Object userId) {
      return Map.of(U1, "U1", U2, "U2", U3, "U3", U4, "U4").get((UUID) userId);
    }

    private void awaitRecords(String... expected) {
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(records()).containsExactly(expected));
      assertThat(hash(roomKey(R1, "host-stale"))).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    /**
     * 첫 위임 U1→U2가 교체 반영 뒤 시간 초과·다시 읽기 실패로 RETRY가 되고, 2초 뒤 U2가 나가 복구 표시 {0: U1}과 U2의 유예(버전 1)가 남은
     * 상태. 반환은 U2가 나간 시각.
     */
    private long firstDelegationRetriedThenNewHostLeft() {
      hostLeftWithTwoOthers();
      redis.opsForZSet().remove(PresenceRedisKeys.TIMERS, TimerKind.VC.member(R1));
      timeoutFor.add(U2);
      delegation.next.add(hostDelegation::onGraceExpired);
      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();
      assertThat(hash(PresenceRedisKeys.roomInfo(R1))).containsEntry("hostVersion", "1");
      long left = T + GRACE + 1 + 2000;
      clock.setMillis(left);
      disconnect("c2", U2);
      assertThat(hash(roomKey(R1, "host-stale"))).containsExactly(Map.entry("0", U1.toString()));
      delegation.next.add(hostDelegation::onGraceExpired);
      return left;
    }

    @Test
    @DisplayName("복구 처리기가 다음 위임(U2→U3)이 끝날 때까지 실패해도, 위임 완료가 앞 칸이 기다리는 자기 표시를 남겨 버전 1·2 기록이 모두 남는다")
    void keepsBothRecordsWhenRecoveryFailsPastNextDelegation() {
      long left = firstDelegationRetriedThenNewHostLeft();
      staleFails.set(true);
      clock.setMillis(left + 1000);
      sweeper.sweepOnce();
      clock.setMillis(left + GRACE + 1);
      sweeper.sweepOnce();
      assertThat(hash(PresenceRedisKeys.roomInfo(R1))).containsEntry("hostId", U3.toString());
      assertThat(hash(roomKey(R1, "host-stale")))
          .containsOnly(Map.entry("0", U1.toString()), Map.entry("1", U2.toString()));

      staleFails.set(false);
      clock.setMillis(left + GRACE + 1 + 6000);
      sweeper.sweepOnce();
      sweeper.sweepOnce();

      awaitRecords("v1 U1>U2", "v2 U2>U3");
    }

    @RepeatedTest(value = 6, name = RepeatedTest.LONG_DISPLAY_NAME)
    @DisplayName("스윕이 60초 넘게 멈췄다가 한 틱에 복구 원소와 U2의 유예를 함께 처리해도 순서와 무관하게 버전 1·2 기록이 모두 남는다")
    void keepsBothRecordsWhenSweepStalls() {
      long left = firstDelegationRetriedThenNewHostLeft();

      clock.setMillis(left + GRACE + 1);
      sweeper.sweepOnce();
      clock.setMillis(left + GRACE + 2);
      sweeper.sweepOnce();
      sweeper.sweepOnce();

      awaitRecords("v1 U1>U2", "v2 U2>U3");
    }

    @RepeatedTest(value = 6, name = RepeatedTest.LONG_DISPLAY_NAME)
    @DisplayName(
        "두 번째 위임(U2→U3)도 교체 반영 뒤 RETRY여서 복구가 풀지 못한 표시를 낼 때 같은 처리가 한 칸 위 표시를 남기면, 순서와 무관하게 버전 1·2 기록이 모두 남는다")
    void keepsBothRecordsWhenSecondDelegationAlsoRetries() {
      long left = firstDelegationRetriedThenNewHostLeft();
      timeoutFor.add(U3);

      clock.setMillis(left + GRACE + 1);
      sweeper.sweepOnce();
      clock.setMillis(left + GRACE + 1 + 5001);
      sweeper.sweepOnce();
      sweeper.sweepOnce();
      clock.setMillis(left + GRACE + 1 + 5002);
      sweeper.sweepOnce();

      awaitRecords("v1 U1>U2", "v2 U2>U3");
    }

    @Test
    @DisplayName(
        "U2의 유예가 복구보다 먼저 처리돼 두 번째 교체도 RETRY면, 복구가 풀지 못한 표시 {0: U1}을 같은 처리가 남긴 {1: U2}와 함께 남겨 다음 스윕에서 버전 1·2 기록이 모두 남는다")
    void keepsUnresolvedMarkWhenSameRecoveryLeavesNextMark() {
      long left = firstDelegationRetriedThenNewHostLeft();
      timeoutFor.add(U3);
      clock.setMillis(left + 500);
      assertThat(hostDelegation.onGraceExpired(new GraceExpiry(R1, U2, 1, null)))
          .isEqualTo(DelegationOutcome.RETRY);
      assertThat(hash(PresenceRedisKeys.roomInfo(R1))).containsEntry("hostVersion", "2");
      assertThat(grace()).containsEntry("absentHost", U2.toString());

      clock.setMillis(left + 1000);
      sweeper.sweepOnce();
      assertThat(hash(roomKey(R1, "host-stale")))
          .containsOnly(Map.entry("0", U1.toString()), Map.entry("1", U2.toString()));
      sweeper.sweepOnce();

      awaitRecords("v1 U1>U2", "v2 U2>U3");
    }

    @Test
    @DisplayName(
        "다음 위임(U2→U3) 순간 방장 변경 리스너의 타이머 확인이 실패해도, 위임 완료가 앞 칸이 기다리는 자기 유예를 표시로 남겨 버전 1·2 기록이 모두 남는다")
    void keepsBothRecordsWhenListenerEnsureFailsAtNextDelegation() {
      long left = firstDelegationRetriedThenNewHostLeft();
      staleFails.set(true);
      clock.setMillis(left + 1000);
      sweeper.sweepOnce();
      ensureFailsOnce.set(true);
      clock.setMillis(left + GRACE + 1);
      sweeper.sweepOnce();
      assertThat(ensureFailsOnce).isFalse();
      assertThat(hash(PresenceRedisKeys.roomInfo(R1))).containsEntry("hostId", U3.toString());
      assertThat(hash(roomKey(R1, "host-stale")))
          .containsOnly(Map.entry("0", U1.toString()), Map.entry("1", U2.toString()));

      staleFails.set(false);
      clock.setMillis(left + GRACE + 1 + 6000);
      sweeper.sweepOnce();
      sweeper.sweepOnce();

      awaitRecords("v1 U1>U2", "v2 U2>U3");
    }

    @Test
    @DisplayName(
        "복구가 풀지 못한 표시를 낼 때 방장 변경 리스너의 타이머 확인이 실패하면, 한 칸 위 버전의 유예를 단서로 표시를 남긴 채 원소를 미뤘다가 다음 처리에서 버전 1·2 기록을 모두 남긴다")
    void keepsUnresolvedMarkOnNextGraceWhenListenerEnsureFails() {
      long left = firstDelegationRetriedThenNewHostLeft();
      timeoutFor.add(U3);
      clock.setMillis(left + 500);
      assertThat(hostDelegation.onGraceExpired(new GraceExpiry(R1, U2, 1, null)))
          .isEqualTo(DelegationOutcome.RETRY);
      ensureFailsOnce.set(true);
      clock.setMillis(left + 1000);
      sweeper.sweepOnce();
      assertThat(ensureFailsOnce).isFalse();
      assertThat(hash(roomKey(R1, "host-stale"))).containsExactly(Map.entry("0", U1.toString()));
      assertThat(grace())
          .containsEntry("absentHost", U2.toString())
          .containsEntry("hostVersion", "1");
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) (left + 1000 + 5000));

      clock.setMillis(left + 1000 + 5000);
      sweeper.sweepOnce();
      sweeper.sweepOnce();

      awaitRecords("v1 U1>U2", "v2 U2>U3");
    }

    @Test
    @DisplayName("죽은 서버 정리가 60초 넘게 늦어 U2의 유예가 이미 마감된 채 걸려도, 다음 위임(U2→U3) 뒤 버전 1·2 기록이 모두 남는다")
    void keepsBothRecordsWhenDeadInstanceCleanupIsLate() {
      subscribe("c1", U1, R1);
      repository.add(R1, "d2", U2, "cw-dead00000001", clock.instant());
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, "cw-dead00000001", T);
      subscribe("c3", U3, R1);
      disconnect("c1", U1);
      redis.opsForZSet().remove(PresenceRedisKeys.TIMERS, TimerKind.VC.member(R1));
      timeoutFor.add(U2);
      delegation.next.add(hostDelegation::onGraceExpired);
      delegation.next.add(hostDelegation::onGraceExpired);

      clock.setMillis(T + GRACE + 1);
      // 이 서버의 생존 원소만 넣는다 — 비운 뒤의 갱신은 MISSING이라 재구축이 스윕과 겹쳐 돈다.
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, registry.instanceId(), clock.millis());
      sweeper.sweepOnce();
      assertThat(hash(roomKey(R1, "host-stale"))).containsExactly(Map.entry("0", U1.toString()));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
      clock.setMillis(T + GRACE + 2);
      sweeper.sweepOnce();
      clock.setMillis(T + GRACE + 1 + 1000);
      sweeper.sweepOnce();
      sweeper.sweepOnce();

      awaitRecords("v1 U1>U2", "v2 U2>U3");
    }
  }
}
