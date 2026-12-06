package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.realtime.LocalTables;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.DeadInstanceResult;
import com.yris.cowatch.presence.repository.DueTimer;
import com.yris.cowatch.presence.repository.GraceClaim;
import com.yris.cowatch.presence.repository.HandoverResult;
import com.yris.cowatch.presence.repository.HoldResult;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 1초 스윕 — 유예 시작·복귀·만료·보류·해소, 낡은 유예, 빈 방 원소, 처리기 결과별 이어서 할 일, 죽은 서버 정리, 두 서버 겹침. 발행 요청은 세지 않고
 * 버린다(스윕의 확인 발행 경로는 실물).
 */
class TimerSweeperIntegrationTest extends PresenceIntegrationTestSupport {

  private static final long GRACE = 60_000;
  private static final String R4 = "r_00000000000070008000000000000104";
  private static final String I2 = "cw-000000000002";
  private static final String I3 = "cw-000000000003";
  private static final UUID U5 = UUID.fromString("00000000-0000-7000-8000-000000000005");

  @Autowired ApplicationContext context;
  @Autowired RoomLifecycle lifecycle;
  @Autowired JdbcClient jdbc;

  private ExecutorService side;

  @BeforeEach
  void prepare() {
    doNothing().when(publisher).request(anyString());
    repository.memberInit(R1, 0);
    side = Executors.newCachedThreadPool();
  }

  @AfterEach
  void stopSide() {
    side.shutdownNow();
  }

  /** 목록 변화분 방송의 (방장 버전) — 방장이 바뀐 것만. */
  private List<String> hostViewerCounts() {
    return events.ofType(ViewerCountPublisher.EVENT_TYPE).stream()
        .map(p -> (ViewerCountPayload) p.payload())
        .filter(p -> p.hostVersion() > 0)
        .map(p -> p.hostUserId() + " " + p.hostVersion())
        .toList();
  }

  private Map<Object, Object> grace(String roomId) {
    return hash(roomKey(roomId, "host-grace"));
  }

  private static Map<String, String> graceOf(UUID absent, long version, boolean held) {
    return Map.of(
        "absentHost", absent.toString(), "hostVersion", "" + version, "held", held ? "1" : "0");
  }

  private void disconnect(String connectionId, UUID userId, String... roomIds) {
    LocalTables.disconnect(registry, connectionId);
    presence.onDisconnected(connectionId, userId, Set.of(roomIds));
  }

  private void addTimer(TimerKind kind, String roomId, long score) {
    redis.opsForZSet().add(PresenceRedisKeys.TIMERS, kind.member(roomId), score);
  }

  private boolean lockHeld(String roomId) {
    return Boolean.TRUE.equals(redis.hasKey(PresenceRedisKeys.timerLock(roomId)));
  }

  private PresenceProperties properties() {
    return context.getBean(PresenceProperties.class);
  }

  private void await(CountDownLatch latch) throws InterruptedException {
    assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
  }

  /** U1이 T에 끊겨 유예가 걸리고, U2가 T+10000에 끊겨 빈 방이 T+70000에 걸린 뒤 T+60001 스윕이 후보 없음으로 보류한 상태. */
  private void heldGrace() {
    subscribe("c1", U1, R1);
    subscribe("c2", U2, R1);
    disconnect("c1", U1, R1);
    clock.setMillis(T + 10_000);
    disconnect("c2", U2, R1);
    delegation.next.add(e -> DelegationOutcome.NO_CANDIDATE);
    clock.setMillis(T + GRACE + 1);
    sweeper.sweepOnce();
  }

  @Nested
  @DisplayName("유예 시작·복귀")
  class GraceStart {

    @Test
    @DisplayName("방장의 마지막 연결이 끊기면 유예 기록(부재 방장·버전·보류 0)과 T+60000 유예 원소를 걸고 빈 방 원소는 걸지 않는다")
    void startsGrace() {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      double before = counter("yris.presence.grace.started", "cause", "absent");

      disconnect("c1", U1, R1);

      assertThat(grace(R1)).containsExactlyInAnyOrderEntriesOf(graceOf(U1, 0, false));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(counter("yris.presence.grace.started", "cause", "absent")).isEqualTo(before + 1);
    }

    @Test
    @DisplayName(
        "방을 만들 때 건 유예를 방장의 첫 구독이 지우면 host-back을 cause=created로 세고, 방장이 나가 건 유예는 cause=absent로 센다"
            + " — 복귀하지 않은 방장이 복귀로 세어지지 않는다")
    void separatesCreatedRoomGraceFromHostReturn() {
      double createdStarted = counter("yris.presence.grace.started", "cause", "created");
      double absentStarted = counter("yris.presence.grace.started", "cause", "absent");
      double createdBack =
          counter("yris.presence.grace.outcome", "result", "host-back", "cause", "created");
      double absentBack =
          counter("yris.presence.grace.outcome", "result", "host-back", "cause", "absent");

      context.publishEvent(
          new RoomCreated(roomAccess.find(R1).orElseThrow(), clock.instant(), false));
      assertThat(grace(R1))
          .containsEntry("absentHost", U1.toString())
          .containsEntry("cause", "created");
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      disconnect("c1", U1, R1);

      assertThat(counter("yris.presence.grace.started", "cause", "created"))
          .isEqualTo(createdStarted + 1);
      assertThat(counter("yris.presence.grace.outcome", "result", "host-back", "cause", "created"))
          .isEqualTo(createdBack + 1);
      assertThat(counter("yris.presence.grace.outcome", "result", "host-back", "cause", "absent"))
          .isEqualTo(absentBack);
      assertThat(counter("yris.presence.grace.started", "cause", "absent"))
          .isEqualTo(absentStarted + 1);
      assertThat(grace(R1)).containsExactlyInAnyOrderEntriesOf(graceOf(U1, 0, false));
    }

    @Test
    @DisplayName("유예 안에 방장이 돌아오면 기록과 원소가 지워지고 마감 뒤 스윕은 처리기를 부르지 않으며 host-back으로 센다")
    void resolvesWhenHostReturns() {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      disconnect("c1", U1, R1);
      double before =
          counter("yris.presence.grace.outcome", "result", "host-back", "cause", "absent");

      clock.setMillis(T + 30_000);
      subscribe("c9", U1, R1);
      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();

      assertThat(grace(R1)).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(delegation.calls).isEmpty();
      assertThat(counter("yris.presence.grace.outcome", "result", "host-back", "cause", "absent"))
          .isEqualTo(before + 1);
    }

    @Test
    @DisplayName("방장의 두 기기 중 하나만 풀리면 유예를 걸지 않는다")
    void keepsHostWithSecondDevice() {
      subscribe("c1", U1, R1);
      subscribe("c1b", U1, R1);

      release("c1", U1, R1);

      assertThat(grace(R1)).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
    }
  }

  @Nested
  @DisplayName("유예 만료")
  class GraceExpiryFlow {

    @BeforeEach
    void hostLeft() {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      disconnect("c1", U1, R1);
    }

    @Test
    @DisplayName("마감이 지나면 위임 처리기를 (방, 부재 방장, 버전, 해소 대상 없음)으로 한 번 부르고, 위임이면 스윕은 기록·원소를 두며 잠금을 푼다")
    void callsDelegation() {
      delegation.next.add(e -> DelegationOutcome.DELEGATED);
      clock.setMillis(T + GRACE + 1);

      sweeper.sweepOnce();

      assertThat(delegation.calls).containsExactly(new GraceExpiry(R1, U1, 0, null));
      assertThat(grace(R1)).containsExactlyInAnyOrderEntriesOf(graceOf(U1, 0, false));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
      assertThat(lockHeld(R1)).isFalse();
    }

    @Test
    @DisplayName("마감 1ms 전에는 처리기를 부르지 않고 원소를 둔다")
    void waitsBeforeDeadline() {
      clock.setMillis(T + GRACE - 1);

      sweeper.sweepOnce();

      assertThat(delegation.calls).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
    }

    @Test
    @DisplayName("마감 시각 그대로면 처리기를 부른다")
    void firesAtDeadline() {
      delegation.next.add(e -> DelegationOutcome.DELEGATED);
      clock.setMillis(T + GRACE);

      sweeper.sweepOnce();

      assertThat(delegation.calls).hasSize(1);
    }

    @Test
    @DisplayName("처리기가 방 끝남을 돌려주면 읽은 점수 그대로인 유예 원소를 지운다")
    void removesTimerWhenRoomEnded() {
      delegation.next.add(e -> DelegationOutcome.ROOM_ENDED);
      clock.setMillis(T + GRACE + 1);

      sweeper.sweepOnce();

      assertThat(timer(TimerKind.GRACE, R1)).isNull();
    }
  }

  @Nested
  @DisplayName("처리기 재시도")
  class HandlerRetry {

    private long s;

    @BeforeEach
    void twoExpiredRooms() {
      subscribe("c1", U1, R1);
      subscribe("c3", U3, R1);
      disconnect("c1", U1, R1);
      roomAccess.find(R2);
      repository.memberInit(R2, 0);
      subscribe("c4", U2, R2);
      subscribe("c5", U3, R2);
      disconnect("c4", U2, R2);
      s = T + GRACE + 1;
      clock.setMillis(s);
    }

    @Test
    @DisplayName("처리기가 재시도를 돌려주면 그 원소를 지금 + 5초로 미루고 잠금을 풀며 다른 방 원소 처리는 이어간다")
    void postponesOnRetry() {
      for (int i = 0; i < 2; i++) {
        delegation.next.add(
            e -> e.roomId().equals(R1) ? DelegationOutcome.RETRY : DelegationOutcome.DELEGATED);
      }

      sweeper.sweepOnce();

      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (s + 5000));
      assertThat(lockHeld(R1)).isFalse();
      assertThat(delegation.calls)
          .extracting(GraceExpiry::roomId)
          .containsExactlyInAnyOrder(R1, R2);
    }

    @Test
    @DisplayName("처리기가 런타임 예외를 던지면 재시도와 같이 지금 + 5초로 미루고 잠금을 풀며 다른 방 원소 처리는 이어간다")
    void postponesOnHandlerException() {
      for (int i = 0; i < 2; i++) {
        delegation.next.add(
            e -> {
              if (e.roomId().equals(R1)) {
                throw new IllegalStateException("handler down");
              }
              return DelegationOutcome.DELEGATED;
            });
      }

      sweeper.sweepOnce();

      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (s + 5000));
      assertThat(lockHeld(R1)).isFalse();
      assertThat(delegation.calls)
          .extracting(GraceExpiry::roomId)
          .containsExactlyInAnyOrder(R1, R2);
    }
  }

  @Nested
  @DisplayName("보류")
  class Hold {

    @Test
    @DisplayName("후보가 없으면 보류로 바꿔 유예 원소를 지우고 빈 방 원소 T+70000은 그대로 두며 held로 센다")
    void holdsWithoutCandidate() {
      double before = counter("yris.presence.grace.outcome", "result", "held", "cause", "absent");

      heldGrace();

      assertThat(grace(R1)).containsEntry("held", "1");
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 70_000));
      assertThat(counter("yris.presence.grace.outcome", "result", "held", "cause", "absent"))
          .isEqualTo(before + 1);
    }

    @Test
    @DisplayName("보류 중 들어온 첫 사람을 해소 대상으로 적고 유예 원소를 지금으로 당겨 다음 스윕이 그를 해소 대상으로 넘긴다")
    void resolvesHoldWithFirstArrival() {
      heldGrace();
      clock.setMillis(T + 65_000);

      subscribe("c3", U3, R1);

      assertThat(grace(R1)).containsEntry("resolveTo", U3.toString());
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + 65_000));
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      delegation.next.add(e -> DelegationOutcome.DELEGATED);
      clock.setMillis(T + 65_001);
      sweeper.sweepOnce();
      assertThat(delegation.calls.getLast()).isEqualTo(new GraceExpiry(R1, U1, 0, U3));
    }

    @Test
    @DisplayName("보류 중 방장이 돌아오면 기록·유예·빈 방 원소가 모두 없어지고 이후 처리기를 부르지 않는다")
    void clearsHoldWhenHostReturns() {
      heldGrace();

      subscribe("c9", U1, R1);
      clock.setMillis(T + 200_000);
      sweeper.sweepOnce();

      assertThat(grace(R1)).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(delegation.calls).hasSize(1);
    }

    @Test
    @DisplayName("스윕 전에 둘째 사람이 들어와도 해소 대상은 첫 사람 그대로다")
    void keepsFirstResolveTarget() {
      heldGrace();

      subscribe("c3", U3, R1);
      subscribe("c2b", U2, R1);

      assertThat(grace(R1)).containsEntry("resolveTo", U3.toString());
    }

    @Test
    @DisplayName("보류 끝까지 아무도 오지 않으면 빈 방 처리기를 한 번 부르고 위임 처리기는 더 부르지 않는다")
    void endsHeldRoomWhenEmptyExpires() {
      heldGrace();
      emptyRooms.next.add(r -> EmptyRoomOutcome.ENDED);

      clock.setMillis(T + 70_001);
      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).containsExactly(R1);
      assertThat(delegation.calls).hasSize(1);
    }

    @Test
    @DisplayName(
        "처리기가 후보 없음을 돌려준 뒤 보류 스크립트 전에 누가 들어오면 RETRY로 보류하지 않고 유예 원소를 지금으로 다시 넣어 다음 스윕이 처리기를 부른다")
    void retriesHoldWhenSomeoneJoins() throws Exception {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      disconnect("c1", U1, R1);
      clock.setMillis(T + 10_000);
      disconnect("c2", U2, R1);
      delegation.next.add(e -> DelegationOutcome.NO_CANDIDATE);
      CountDownLatch beforeHold = new CountDownLatch(1);
      CountDownLatch joined = new CountDownLatch(1);
      List<HoldResult> holds = new CopyOnWriteArrayList<>();
      doAnswer(
              invocation -> {
                beforeHold.countDown();
                joined.await(5, TimeUnit.SECONDS);
                HoldResult result = (HoldResult) invocation.callRealMethod();
                holds.add(result);
                return result;
              })
          .when(repository)
          .hold(eq(R1), any(), anyLong(), any());
      clock.setMillis(T + GRACE + 1);

      Future<?> sweep = side.submit(sweeper::sweepOnce);
      await(beforeHold);
      subscribe("c2c", U2, R1);
      joined.countDown();
      sweep.get(5, TimeUnit.SECONDS);

      assertThat(holds).containsExactly(HoldResult.RETRY);
      assertThat(grace(R1)).containsEntry("held", "0");
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE + 1));
      delegation.next.add(e -> DelegationOutcome.DELEGATED);
      sweeper.sweepOnce();
      assertThat(delegation.calls).hasSize(2);
    }
  }

  @Nested
  @DisplayName("유예·빈 방 동시 만료")
  class SimultaneousExpiry {

    @BeforeEach
    void hostWasLast() {
      subscribe("c1", U1, R1);
      disconnect("c1", U1, R1);
      emptyRooms.next.add(r -> EmptyRoomOutcome.ENDED);
      clock.setMillis(T + GRACE + 1);
    }

    /** 첫 스윕이 그 종류의 원소만 보게 한다 — 스윕은 원소 순서를 섞으므로 순서는 틱을 나눠 정한다. */
    private void firstTickSees(TimerKind kind) {
      doAnswer(
              invocation -> {
                @SuppressWarnings("unchecked")
                List<DueTimer> due = (List<DueTimer>) invocation.callRealMethod();
                return due.stream().filter(t -> t.kind() == kind).toList();
              })
          .doCallRealMethod()
          .when(repository)
          .dueTimers(any(), anyInt());
    }

    @Test
    @DisplayName(
        "방장이 마지막이었으면 두 원소가 같은 마감이고, 유예가 먼저 보이면 EMPTY_FIRST로 미룬 뒤 빈 방 처리가 원소 셋을 지우며 위임 처리기는 부르지 않는다")
    void emptyWinsWhenGraceSeenFirst() {
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + GRACE));
      double before = counter("yris.presence.grace.outcome", "result", "empty", "cause", "absent");
      firstTickSees(TimerKind.GRACE);

      sweeper.sweepOnce();
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE + 1 + 5000));
      assertThat(counter("yris.presence.grace.outcome", "result", "empty", "cause", "absent"))
          .isEqualTo(before + 1);
      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).containsExactly(R1);
      assertThat(delegation.calls).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(timer(TimerKind.VC, R1)).isNull();
    }

    @Test
    @DisplayName("빈 방 원소가 먼저 보이면 빈 방 처리가 원소 셋을 지우고 위임 처리기는 부르지 않는다")
    void emptyWinsWhenEmptySeenFirst() {
      firstTickSees(TimerKind.EMPTY);

      sweeper.sweepOnce();
      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).containsExactly(R1);
      assertThat(delegation.calls).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(timer(TimerKind.VC, R1)).isNull();
    }
  }

  @Nested
  @DisplayName("낡은 유예")
  class StaleGrace {

    @BeforeEach
    void hostLeft() {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      disconnect("c1", U1, R1);
    }

    private Map<Object, Object> marks() {
      return hash(roomKey(R1, "host-stale"));
    }

    @Test
    @DisplayName(
        "접속 중인 U2로 방장이 바뀌면 방장 변경 리스너가 옛 유예 기록·원소를 지우며 복구 표시 {0: U1}을 남기고, 마감 뒤 스윕은 위임 처리기를 부르지 않고 복구를 한 번 한다")
    void listenerClearsStaleGrace() {
      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);

      assertThat(grace(R1)).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(marks()).containsExactly(Map.entry("0", U1.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) T);
      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();
      assertThat(delegation.calls).isEmpty();
      assertThat(delegation.staleCalls)
          .containsExactly(
              new com.yris.cowatch.presence.service.StaleGrace(
                  R1,
                  U2,
                  1,
                  List.of(new com.yris.cowatch.presence.service.StaleGrace.Mark(0, U1, U2))));
      assertThat(marks()).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    @Test
    @DisplayName(
        "리스너의 타이머 확인이 실패해도(예약은 그대로) 스윕이 STALE_HOST로 옛 기록을 지우며 복구 표시 {0: U1}을 남기고 타이머 확인을 다시 해, 다음 스윕 복구가 한 번 한다")
    void sweepClearsStaleGraceWhenListenerFailed() {
      doThrow(new QueryTimeoutException("redis timeout"))
          .doCallRealMethod()
          .when(repository)
          .ensureTimers(eq(R1), any());
      double before = counter("yris.presence.timer.fired", "type", "grace", "result", "stale_host");

      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);
      assertThat(grace(R1)).containsEntry("absentHost", U1.toString());
      assertThat(marks()).isEmpty();
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 1000));
      long s = T + GRACE + 1;
      clock.setMillis(s);
      sweeper.sweepOnce();

      assertThat(grace(R1)).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(delegation.calls).isEmpty();
      assertThat(counter("yris.presence.timer.fired", "type", "grace", "result", "stale_host"))
          .isEqualTo(before + 1);
      assertThat(marks()).containsExactly(Map.entry("0", U1.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) s);
      assertThat(delegation.staleCalls).isEmpty();

      sweeper.sweepOnce();

      assertThat(delegation.staleCalls)
          .containsExactly(
              new com.yris.cowatch.presence.service.StaleGrace(
                  R1,
                  U2,
                  1,
                  List.of(new com.yris.cowatch.presence.service.StaleGrace.Mark(0, U1, U2))));
      assertThat(marks()).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
    }

    @Test
    @DisplayName("리스너의 타이머 확인이 실패해도 확인 발행은 예약돼 1초 뒤 스윕이 새 방장 U2·버전 1을 목록 변화분으로 한 번 낸다")
    void reservesConfirmationWhenListenerEnsureFails() {
      doThrow(new QueryTimeoutException("redis timeout"))
          .doCallRealMethod()
          .when(repository)
          .ensureTimers(eq(R1), any());
      redis.opsForZSet().remove(PresenceRedisKeys.TIMERS, TimerKind.VC.member(R1));

      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 1000));
      clock.setMillis(T + 1000);
      sweeper.sweepOnce();

      assertThat(hostViewerCounts()).singleElement().isEqualTo(U2 + " 1");
    }

    @Test
    @DisplayName("리스너의 두 쓰기가 모두 실패했으면 스윕의 STALE_HOST가 타이머를 맞추고 확인 발행을 예약해 다음 스윕이 새 방장을 낸다")
    void staleHostSweepReservesConfirmation() {
      doThrow(new QueryTimeoutException("redis timeout"))
          .doCallRealMethod()
          .when(repository)
          .ensureTimers(eq(R1), any());
      doThrow(new QueryTimeoutException("redis timeout"))
          .doCallRealMethod()
          .when(repository)
          .reserveViewerCount(eq(R1), any());
      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);
      redis.opsForZSet().remove(PresenceRedisKeys.TIMERS, TimerKind.VC.member(R1));
      long s = T + GRACE + 1;
      clock.setMillis(s);

      sweeper.sweepOnce();
      assertThat(grace(R1)).isEmpty();
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (s + 1000));
      clock.setMillis(s + 1000);
      sweeper.sweepOnce();

      assertThat(hostViewerCounts()).singleElement().isEqualTo(U2 + " 1");
    }

    @Test
    @DisplayName(
        "연결 없는 U3로 방장이 바뀌면 리스너가 옛 유예를 복구 표시 {0: U1}로 남기고 새 방장의 유예(버전 1·보류 0)를 그 시각 + 60초로 건다")
    void listenerStartsGraceForAbsentNewHost() {
      long s = T + 20_000;
      clock.setMillis(s);
      double started = counter("yris.presence.grace.started", "cause", "absent");

      lifecycle.changeHost(R1, U3, "GRACE_EXPIRED", 0);

      assertThat(counter("yris.presence.grace.started", "cause", "absent")).isEqualTo(started + 1);
      assertThat(grace(R1)).containsExactlyInAnyOrderEntriesOf(graceOf(U3, 1, false));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (s + GRACE));
      assertThat(marks()).containsExactly(Map.entry("0", U1.toString()));
      assertThat(timer(TimerKind.STALE, R1)).isEqualTo((double) s);
    }

    @Test
    @DisplayName(
        "위임 처리기가 연결 없는 U2로 바꾸면 리스너가 건 새 유예를 위임 완료가 입력 불일치로 지우지 않되 리스너가 남긴 복구 표시 {0: U1}은 지워,"
            + " 스윕 뒤에도 유예가 하나 남고 복구 처리기는 0회다")
    void keepsGraceStartedByListenerDuringHandover() {
      LocalTables.disconnect(registry, "c2");
      presence.onDisconnected("c2", U2, Set.of(R1));
      subscribe("c3", U3, R1);
      List<HandoverResult> handovers = new ArrayList<>();
      List<Map<Object, Object>> marksAfterListener = new ArrayList<>();
      delegation.next.add(
          e -> {
            lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", e.expectedHostVersion());
            marksAfterListener.add(marks());
            handovers.add(
                repository.handoverComplete(
                    R1, e.absentHostId(), e.expectedHostVersion(), clock.instant()));
            return DelegationOutcome.DELEGATED;
          });
      long s = T + GRACE + 1;
      clock.setMillis(s);

      sweeper.sweepOnce();

      assertThat(marksAfterListener).containsExactly(Map.of("0", U1.toString()));
      assertThat(handovers).extracting(HandoverResult::graceStarted).containsExactly(false);
      assertThat(grace(R1)).containsExactlyInAnyOrderEntriesOf(graceOf(U2, 1, false));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (s + GRACE));
      assertThat(marks()).isEmpty();
      assertThat(timer(TimerKind.STALE, R1)).isNull();
      sweeper.sweepOnce();
      assertThat(delegation.staleCalls).isEmpty();
      assertThat(grace(R1)).containsExactlyInAnyOrderEntriesOf(graceOf(U2, 1, false));
    }

    @Test
    @DisplayName(
        "판정이 PROCEED를 낸 직후 처리기 전에 방장이 돌아오면 추가가 기록·원소를 지우고, 처리기의 복귀 결과에 원소 지우기는 무동작이며 방장은 그대로다")
    void hostReturnsAfterClaim() throws Exception {
      CountDownLatch claimed = new CountDownLatch(1);
      CountDownLatch returned = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                GraceClaim claim = (GraceClaim) invocation.callRealMethod();
                claimed.countDown();
                returned.await(5, TimeUnit.SECONDS);
                return claim;
              })
          .when(repository)
          .graceClaim(eq(R1), any());
      List<Boolean> done = new CopyOnWriteArrayList<>();
      doAnswer(
              invocation -> {
                Boolean removed = (Boolean) invocation.callRealMethod();
                done.add(removed);
                return removed;
              })
          .when(repository)
          .timerDone(eq(TimerKind.GRACE), eq(R1), anyString());
      delegation.next.add(e -> DelegationOutcome.HOST_BACK);
      clock.setMillis(T + GRACE + 1);

      Future<?> sweep = side.submit(sweeper::sweepOnce);
      await(claimed);
      subscribe("c9", U1, R1);
      assertThat(grace(R1)).isEmpty();
      returned.countDown();
      sweep.get(5, TimeUnit.SECONDS);

      assertThat(delegation.calls).hasSize(1);
      assertThat(done).containsExactly(false);
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(hash(PresenceRedisKeys.roomInfo(R1))).containsEntry("hostId", U1.toString());
    }
  }

  @Nested
  @DisplayName("생성 직후")
  class AfterCreate {

    @Test
    @DisplayName("접속 0으로 타이머를 확인한 뒤 다른 참여자가 먼저 들어오면 빈 방 원소만 지워지고 마감 뒤 위임 처리기를 한 번 부른다")
    void delegatesWhenOthersArriveFirst() {
      repository.ensureTimers(R1, clock.instant());
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + GRACE));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
      assertThat(grace(R1)).containsExactlyInAnyOrderEntriesOf(graceOf(U1, 0, false));

      clock.setMillis(T + 10_000);
      subscribe("c2", U2, R1);
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
      delegation.next.add(e -> DelegationOutcome.DELEGATED);
      clock.setMillis(T + GRACE + 1);
      sweeper.sweepOnce();

      assertThat(delegation.calls).containsExactly(new GraceExpiry(R1, U1, 0, null));
    }
  }

  @Nested
  @DisplayName("빈 방")
  class EmptyRoom {

    /** U2 혼자 있던 방에서 T에 U2가 끊겨 빈 방 원소가 T+60000에 걸린 상태. */
    private void emptiedAtT() {
      subscribe("c2", U2, R1);
      disconnect("c2", U2, R1);
    }

    @Test
    @DisplayName("빈 방 원소가 걸린 뒤 누가 들어오면 원소가 지워진다")
    void cancelsWhenSomeoneJoins() {
      emptiedAtT();
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + GRACE));

      clock.setMillis(T + 30_000);
      subscribe("c3", U2, R1);

      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    }

    @Test
    @DisplayName("빈 방 마감이 지나면 빈 방 처리기를 한 번 부르고, 끝남이면 빈 방·확인 발행·유예 원소 셋을 모두 지운다")
    void endsExpiredEmptyRoom() {
      subscribe("c1", U1, R1);
      disconnect("c1", U1, R1);
      assertThat(timer(TimerKind.VC, R1)).isNotNull();
      emptyRooms.next.add(r -> EmptyRoomOutcome.ENDED);
      clock.setMillis(T + GRACE + 1);

      sweeper.sweepOnce();
      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).containsExactly(R1);
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(timer(TimerKind.VC, R1)).isNull();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
    }

    @Test
    @DisplayName("빈 방 마감 1ms 전에는 처리기를 부르지 않는다")
    void waitsBeforeEmptyDeadline() {
      emptiedAtT();
      clock.setMillis(T + GRACE - 1);

      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).isEmpty();
    }

    @Test
    @DisplayName("빈 방 마감 시각 그대로면 처리기를 부른다")
    void firesAtEmptyDeadline() {
      emptiedAtT();
      emptyRooms.next.add(r -> EmptyRoomOutcome.ENDED);
      clock.setMillis(T + GRACE);

      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).containsExactly(R1);
    }

    @Test
    @DisplayName("접속자가 있는데 지난 빈 방 원소가 남아 있으면 STALE로 원소만 지우고 처리기를 부르지 않는다")
    void dropsStaleEmptyTimer() {
      subscribe("c2", U2, R1);
      addTimer(TimerKind.EMPTY, R1, T - 1);

      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).isEmpty();
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    }

    @Test
    @DisplayName("빈 방 처리기가 재시도를 돌려주면 원소를 지금 + 5초로 미룬다")
    void postponesEmptyOnRetry() {
      emptiedAtT();
      long s = T + GRACE + 1;
      clock.setMillis(s);

      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).containsExactly(R1);
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (s + 5000));
    }

    @Test
    @DisplayName("빈 방 처리기가 도는 동안 누가 들어왔다 나가 원소가 새로 걸리면 재시도의 미루기가 그 새 원소를 덮지 않는다")
    void keepsTimerRestartedDuringHandler() throws Exception {
      emptiedAtT();
      long s = T + GRACE + 1;
      clock.setMillis(s);
      CountDownLatch inHandler = new CountDownLatch(1);
      CountDownLatch rejoined = new CountDownLatch(1);
      emptyRooms.next.add(
          r -> {
            inHandler.countDown();
            try {
              rejoined.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            return EmptyRoomOutcome.RETRY;
          });

      Future<?> sweep = side.submit(sweeper::sweepOnce);
      await(inHandler);
      subscribe("c3", U2, R1);
      clock.setMillis(s + 1000);
      release("c3", U2, R1);
      rejoined.countDown();
      sweep.get(5, TimeUnit.SECONDS);

      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (s + 1000 + GRACE));
    }

    @Test
    @DisplayName("방 상태가 없는 방의 빈 방 원소는 ROOM_ABSENT로 원소 셋을 지우고 처리기를 부르지 않는다")
    void dropsTimersOfEndedRoom() {
      addTimer(TimerKind.EMPTY, R1, T - 1);
      addTimer(TimerKind.GRACE, R1, T + GRACE);
      addTimer(TimerKind.VC, R1, T + GRACE);
      redis.delete(PresenceRedisKeys.roomInfo(R1));

      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).isEmpty();
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(timer(TimerKind.VC, R1)).isNull();
    }

    @Test
    @DisplayName("빈 방 처리기가 방 없음을 돌려주면 원소 셋을 지운다")
    void removesTimersWhenRoomGone() {
      subscribe("c1", U1, R1);
      disconnect("c1", U1, R1);
      emptyRooms.next.add(r -> EmptyRoomOutcome.ROOM_GONE);
      firstTickSeesEmpty();
      clock.setMillis(T + GRACE + 1);

      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).containsExactly(R1);
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(timer(TimerKind.VC, R1)).isNull();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
    }

    private void firstTickSeesEmpty() {
      doAnswer(
              invocation -> {
                @SuppressWarnings("unchecked")
                List<DueTimer> due = (List<DueTimer>) invocation.callRealMethod();
                return due.stream().filter(t -> t.kind() == TimerKind.EMPTY).toList();
              })
          .when(repository)
          .dueTimers(any(), anyInt());
    }
  }

  @Nested
  @DisplayName("두 서버")
  class TwoServers {

    @BeforeEach
    void hostLeft() {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      disconnect("c1", U1, R1);
      clock.setMillis(T + GRACE + 1);
    }

    @Test
    @DisplayName("두 서버가 같은 틱에 만료된 유예 원소를 보면 방 처리 잠금을 잡은 한 서버만 처리기를 부른다")
    void onlyOneServerHandles() throws Exception {
      CountDownLatch inHandler = new CountDownLatch(1);
      CountDownLatch otherTicked = new CountDownLatch(1);
      delegation.next.add(
          e -> {
            inHandler.countDown();
            try {
              otherTicked.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
              Thread.currentThread().interrupt();
            }
            return DelegationOutcome.DELEGATED;
          });
      delegation.next.add(e -> DelegationOutcome.DELEGATED);

      try (PresenceBundle other = PresenceBundle.create(context, properties(), repository)) {
        Future<?> first = side.submit(sweeper::sweepOnce);
        await(inHandler);
        other.sweeper.sweepOnce();
        otherTicked.countDown();
        first.get(5, TimeUnit.SECONDS);
      }

      assertThat(delegation.calls).hasSize(1);
    }

    @Test
    @DisplayName("처리기가 잠금 수명보다 오래 멈춰 잠금이 풀리면 다른 서버도 처리기를 부르지만 둘 다 기대 버전 0이라 방장 교체는 한 번뿐이다")
    void swapsHostOnceWhenLockExpires() throws Exception {
      CountDownLatch inHandler = new CountDownLatch(1);
      CountDownLatch otherDone = new CountDownLatch(1);
      delegation.next.add(
          e -> {
            inHandler.countDown();
            try {
              otherDone.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
              Thread.currentThread().interrupt();
            }
            lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", e.expectedHostVersion());
            return DelegationOutcome.DELEGATED;
          });
      delegation.next.add(
          e -> {
            lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", e.expectedHostVersion());
            return DelegationOutcome.DELEGATED;
          });

      try (PresenceBundle other = PresenceBundle.create(context, properties(), repository)) {
        Future<?> first = side.submit(sweeper::sweepOnce);
        await(inHandler);
        redis.delete(PresenceRedisKeys.timerLock(R1));
        other.sweeper.sweepOnce();
        otherDone.countDown();
        first.get(5, TimeUnit.SECONDS);
      }

      assertThat(delegation.calls)
          .extracting(GraceExpiry::expectedHostVersion)
          .containsExactly(0L, 0L);
      assertThat(
              jdbc.sql("SELECT host_version FROM room WHERE room_uid = :uid")
                  .param("uid", StubFixtures.R1_UID)
                  .query(Long.class)
                  .single())
          .isEqualTo(1L);
    }
  }

  @Nested
  @DisplayName("죽은 서버")
  class DeadInstances {

    private void beat(String instanceId, long at) {
      redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, instanceId, at);
    }

    @Test
    @DisplayName("마지막 생존 갱신이 30초보다 오래된 서버의 쌍을 끊김 시각 T로 빼 유예·빈 방·확인 발행을 걸고 색인과 생존 원소를 지운다")
    void cleansDeadInstance() {
      roomAccess.find(R2);
      beat(I2, T);
      repository.add(R1, "c7", U1, I2, at(0));
      repository.add(R2, "c8", U5, I2, at(0));
      // i2가 살아 있을 때 건 확인 발행은 그때 이미 나갔다.
      redis
          .opsForZSet()
          .remove(PresenceRedisKeys.TIMERS, TimerKind.VC.member(R1), TimerKind.VC.member(R2));
      double before = counter("yris.presence.dead-instance.cleaned");
      double started = counter("yris.presence.grace.started", "cause", "absent");

      clock.setMillis(T + 30_001);
      sweeper.sweepOnce();

      assertThat(counter("yris.presence.grace.started", "cause", "absent")).isEqualTo(started + 1);
      assertThat(hash(roomKey(R1, "conns"))).isEmpty();
      assertThat(hash(roomKey(R2, "conns"))).isEmpty();
      assertThat(grace(R1)).containsExactlyInAnyOrderEntriesOf(graceOf(U1, 0, false));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + GRACE));
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + GRACE));
      assertThat(timer(TimerKind.EMPTY, R2)).isEqualTo((double) (T + GRACE));
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 31_001));
      assertThat(timer(TimerKind.VC, R2)).isEqualTo((double) (T + 31_001));
      assertThat(redis.hasKey(PresenceRedisKeys.instanceConns(I2))).isFalse();
      assertThat(redis.opsForZSet().score(PresenceRedisKeys.INSTANCES, I2)).isNull();
      assertThat(counter("yris.presence.dead-instance.cleaned")).isEqualTo(before + 2);
    }

    /** R1·R2·R4~R9 아홉 방에 방마다 쌍 50개 — 모두 방장이 아닌 사용자다. */
    private List<String> seedFourHundredFifty(String instanceId) {
      List<String> rooms = new ArrayList<>(List.of(R1, R2));
      for (int i = 4; i <= 10; i++) {
        String roomId = "r_0000000000007000800000000000010" + (i == 10 ? "a" : i);
        rooms.add(roomId);
      }
      roomAccess.find(R2);
      for (String roomId : rooms.subList(2, rooms.size())) {
        openRoom(roomId, U1, 0);
      }
      for (String roomId : rooms) {
        for (int n = 0; n < 50; n++) {
          repository.add(roomId, roomId + "-c" + n, UUID.randomUUID(), instanceId, at(0));
        }
      }
      return rooms;
    }

    @Test
    @DisplayName(
        "죽은 서버의 쌍 450개는 조각 200씩 세 번(PARTIAL·PARTIAL·CLEANED)에 지우고, 앞의 두 번 뒤에는 생존 원소가 남으며 아홉 방 모두 비어 빈 방 원소가 걸린다")
    void cleansInSlices() {
      beat(I2, T);
      List<String> rooms = seedFourHundredFifty(I2);
      List<DeadInstanceResult> slices = new CopyOnWriteArrayList<>();
      List<Boolean> alive = new CopyOnWriteArrayList<>();
      doAnswer(
              invocation -> {
                DeadInstanceResult result = (DeadInstanceResult) invocation.callRealMethod();
                slices.add(result);
                alive.add(redis.opsForZSet().score(PresenceRedisKeys.INSTANCES, I2) != null);
                return result;
              })
          .when(repository)
          .deadInstance(eq(I2), any());
      double before = counter("yris.presence.dead-instance.cleaned");

      clock.setMillis(T + 30_001);
      sweeper.sweepOnce();

      assertThat(slices)
          .containsExactly(
              new DeadInstanceResult(DeadInstanceResult.Outcome.PARTIAL, 200),
              new DeadInstanceResult(DeadInstanceResult.Outcome.PARTIAL, 200),
              new DeadInstanceResult(DeadInstanceResult.Outcome.CLEANED, 50));
      assertThat(alive).containsExactly(true, true, false);
      assertThat(redis.hasKey(PresenceRedisKeys.instanceConns(I2))).isFalse();
      for (String roomId : rooms) {
        assertThat(hash(roomKey(roomId, "users"))).as(roomId).isEmpty();
        assertThat(timer(TimerKind.EMPTY, roomId)).as(roomId).isEqualTo((double) (T + GRACE));
      }
      assertThat(counter("yris.presence.dead-instance.cleaned")).isEqualTo(before + 450);
    }

    @Test
    @DisplayName("마지막 갱신 뒤 정확히 30초면 아직 죽은 서버로 보지 않는다")
    void keepsInstanceAtBoundary() {
      beat(I2, T);
      repository.add(R1, "c7", U2, I2, at(0));

      clock.setMillis(T + 30_000);
      sweeper.sweepOnce();

      assertThat(hash(roomKey(R1, "conns"))).containsKey("c7");
      assertThat(redis.opsForZSet().score(PresenceRedisKeys.INSTANCES, I2)).isEqualTo((double) T);
    }

    @Test
    @DisplayName(
        "두 서버가 같은 죽은 서버를 함께 정리해도 쌍마다 한 번만 빠지고 조각 합이 450이며 CLEANED는 한 번, 늦은 쪽 마지막 호출은 ABSENT다")
    void twoServersCleanOnce() throws Exception {
      beat(I2, T);
      List<String> rooms = seedFourHundredFifty(I2);
      clock.setMillis(T + 30_001);
      CountDownLatch firstSlices = new CountDownLatch(2);
      List<DeadInstanceResult> byOne = new CopyOnWriteArrayList<>();
      List<DeadInstanceResult> byOther = new CopyOnWriteArrayList<>();
      PresenceRedisRepository one = slicingTogether(firstSlices, byOne);
      PresenceRedisRepository other = slicingTogether(firstSlices, byOther);

      try (PresenceBundle serverOne = PresenceBundle.create(context, properties(), one);
          PresenceBundle serverOther = PresenceBundle.create(context, properties(), other)) {
        Future<?> a = side.submit(serverOne.sweeper::sweepOnce);
        Future<?> b = side.submit(serverOther.sweeper::sweepOnce);
        a.get(10, TimeUnit.SECONDS);
        b.get(10, TimeUnit.SECONDS);
      }

      List<DeadInstanceResult> all = new ArrayList<>(byOne);
      all.addAll(byOther);
      assertThat(all.stream().mapToInt(DeadInstanceResult::pairs).sum()).isEqualTo(450);
      assertThat(all).filteredOn(r -> r.outcome() == DeadInstanceResult.Outcome.CLEANED).hasSize(1);
      List<DeadInstanceResult> late =
          byOne.getLast().outcome() == DeadInstanceResult.Outcome.CLEANED ? byOther : byOne;
      assertThat(late.getLast().outcome()).isEqualTo(DeadInstanceResult.Outcome.ABSENT);
      for (String roomId : rooms) {
        assertThat(hash(roomKey(roomId, "users"))).as(roomId).isEmpty();
        assertThat(hash(roomKey(roomId, "conns"))).as(roomId).isEmpty();
      }
    }

    /** 첫 조각 뒤 두 서버 모두 첫 조각을 마칠 때까지 기다리는 저장소 — 두 서버의 조각이 반드시 엇갈린다. */
    private PresenceRedisRepository slicingTogether(
        CountDownLatch firstSlices, List<DeadInstanceResult> results) {
      PresenceRedisRepository spied = spy(new PresenceRedisRepository(redis, properties()));
      doAnswer(
              invocation -> {
                DeadInstanceResult result = (DeadInstanceResult) invocation.callRealMethod();
                boolean first = results.isEmpty();
                results.add(result);
                if (first) {
                  firstSlices.countDown();
                  firstSlices.await(5, TimeUnit.SECONDS);
                }
                return result;
              })
          .when(spied)
          .deadInstance(eq(I2), any());
      return spied;
    }
  }
}
