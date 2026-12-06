package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.presence.PresenceTestProperties;
import com.yris.cowatch.presence.repository.DeadInstanceResult;
import com.yris.cowatch.presence.repository.DueTimer;
import com.yris.cowatch.presence.repository.EmptyClaim;
import com.yris.cowatch.presence.repository.GraceClaim;
import com.yris.cowatch.presence.repository.HoldResult;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.StaleClaim;
import com.yris.cowatch.presence.repository.TimerKind;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.QueryTimeoutException;

/** 스윕 한 틱의 갈래 — 판정 결과 → 처리기 결과 → 이어서 부를 스크립트, 방 처리 잠금, 순간 장애, 죽은 서버 조각. 저장소·처리기는 대역이다. */
class TimerSweeperTest {

  private static final long NOW = 1_790_000_060_001L;
  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final String SCORE = "1790000060000";
  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final String SELF = "cw-000000000001";

  private final PresenceRedisRepository repository = mock(PresenceRedisRepository.class);
  private final PresenceService service = mock(PresenceService.class);
  private final ViewerCountPublisher publisher = mock(ViewerCountPublisher.class);
  private final PresenceRebuilder rebuilder = mock(PresenceRebuilder.class);
  private final HostDelegationHandler delegation = mock(HostDelegationHandler.class);
  private final EmptyRoomHandler emptyRooms = mock(EmptyRoomHandler.class);
  private final LocalSessionRegistry registry = mock(LocalSessionRegistry.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private TimerSweeper sweeper;

  @BeforeEach
  void create() {
    when(registry.instanceId()).thenReturn(SELF);
    when(service.processRetries()).thenReturn(true);
    when(repository.tryLock(anyString(), anyString(), any())).thenReturn(true);
    sweeper =
        new TimerSweeper(
            repository,
            service,
            publisher,
            rebuilder,
            delegation,
            emptyRooms,
            registry,
            new PresenceMetrics(meters),
            PresenceTestProperties.defaults(),
            Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
  }

  private void due(TimerKind kind) {
    when(repository.dueTimers(any(), anyInt()))
        .thenReturn(List.of(new DueTimer(kind, ROOM, kind.member(ROOM), SCORE)));
  }

  private static Instant retryAt() {
    return Instant.ofEpochMilli(NOW + 5000);
  }

  @Nested
  @DisplayName("유예 원소")
  class Grace {

    @BeforeEach
    void proceed() {
      due(TimerKind.GRACE);
      when(repository.graceClaim(eq(ROOM), any()))
          .thenReturn(new GraceClaim(GraceClaim.Outcome.PROCEED, HOST, 0, null, SCORE));
    }

    @Test
    @DisplayName("위임이면 이어서 부르는 스크립트가 없고 잠금을 푼다")
    void delegated() {
      when(delegation.onGraceExpired(any())).thenReturn(DelegationOutcome.DELEGATED);

      sweeper.sweepOnce();

      verify(delegation).onGraceExpired(new GraceExpiry(ROOM, HOST, 0, null));
      verify(repository, never()).hold(anyString(), any(), anyLong(), any());
      verify(repository, never()).timerDone(any(), anyString(), anyString());
      verify(repository, never()).timerPostpone(any(), anyString(), anyString(), any());
      verify(repository).releaseLock(eq("cowatch:presence:room:" + ROOM + ":timer-lock"), any());
    }

    @Test
    @DisplayName("후보 없음이면 (부재 방장, 버전)으로 보류 스크립트를 부른다")
    void holdsWithoutCandidate() {
      when(delegation.onGraceExpired(any())).thenReturn(DelegationOutcome.NO_CANDIDATE);
      when(repository.hold(eq(ROOM), eq(HOST), eq(0L), any())).thenReturn(HoldResult.HELD);

      sweeper.sweepOnce();

      verify(repository).hold(eq(ROOM), eq(HOST), eq(0L), any());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(
        value = DelegationOutcome.class,
        names = {"HOST_BACK", "ROOM_ENDED"})
    @DisplayName("방장 복귀·방 끝남이면 읽은 점수로 원소를 지운다")
    void removesTimer(DelegationOutcome outcome) {
      when(delegation.onGraceExpired(any())).thenReturn(outcome);

      sweeper.sweepOnce();

      verify(repository).timerDone(TimerKind.GRACE, ROOM, SCORE);
    }

    @Test
    @DisplayName("재시도면 읽은 점수로 원소를 지금 + 5초로 미룬다")
    void postponesOnRetry() {
      when(delegation.onGraceExpired(any())).thenReturn(DelegationOutcome.RETRY);

      sweeper.sweepOnce();

      verify(repository).timerPostpone(TimerKind.GRACE, ROOM, SCORE, retryAt());
    }

    @Test
    @DisplayName("처리기 예외는 재시도와 같이 미루고 잠금을 푼다")
    void postponesOnHandlerException() {
      when(delegation.onGraceExpired(any())).thenThrow(new IllegalStateException("down"));

      sweeper.sweepOnce();

      verify(repository).timerPostpone(TimerKind.GRACE, ROOM, SCORE, retryAt());
      verify(repository).releaseLock(anyString(), anyString());
    }
  }

  @Nested
  @DisplayName("유예 판정 결과")
  class GraceClaims {

    @BeforeEach
    void dueGrace() {
      due(TimerKind.GRACE);
    }

    @Test
    @DisplayName("빈 방 마감이 먼저면 처리기를 부르지 않고 원소를 지금 + 5초로 미룬다")
    void postponesWhenEmptyFirst() {
      when(repository.graceClaim(eq(ROOM), any()))
          .thenReturn(new GraceClaim(GraceClaim.Outcome.EMPTY_FIRST, null, 0, null, SCORE));

      sweeper.sweepOnce();

      verify(delegation, never()).onGraceExpired(any());
      verify(repository).timerPostpone(TimerKind.GRACE, ROOM, SCORE, retryAt());
    }

    @Test
    @DisplayName("낡은 방장이면 처리기를 부르지 않고 타이머 확인과 확인 발행 예약을 지금 시각으로 부른다 — 기록·방송은 복구 원소 몫이다")
    void ensuresTimersWhenStaleHost() {
      when(repository.graceClaim(eq(ROOM), any()))
          .thenReturn(new GraceClaim(GraceClaim.Outcome.STALE_HOST, null, 0, null, null));

      sweeper.sweepOnce();

      verify(delegation, never()).onGraceExpired(any());
      verify(delegation, never()).onStaleGrace(any());
      verify(repository).ensureTimers(ROOM, Instant.ofEpochMilli(NOW));
      verify(repository).reserveViewerCount(ROOM, Instant.ofEpochMilli(NOW));
    }

    @Test
    @DisplayName("낡은 방장에서 타이머 확인이 순간 장애여도 확인 발행 예약은 하고, 그 틱은 끝낸다")
    void keepsReservationWhenStaleHostEnsureFails() {
      when(repository.graceClaim(eq(ROOM), any()))
          .thenReturn(new GraceClaim(GraceClaim.Outcome.STALE_HOST, null, 0, null, null));
      when(repository.ensureTimers(eq(ROOM), any())).thenThrow(new QueryTimeoutException("x"));

      sweeper.sweepOnce();

      verify(repository).reserveViewerCount(ROOM, Instant.ofEpochMilli(NOW));
      verify(repository).releaseLock(anyString(), anyString());
      verify(repository, never()).staleInstances(any());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(
        value = GraceClaim.Outcome.class,
        names = {"GONE", "NOT_DUE", "ROOM_ABSENT", "STALE", "HOST_BACK"})
    @DisplayName("그 밖의 판정은 처리기도 이어지는 스크립트도 부르지 않는다")
    void doesNothingElse(GraceClaim.Outcome outcome) {
      when(repository.graceClaim(eq(ROOM), any()))
          .thenReturn(new GraceClaim(outcome, null, 0, null, null));

      sweeper.sweepOnce();

      verify(delegation, never()).onGraceExpired(any());
      verify(repository, never()).timerPostpone(any(), anyString(), anyString(), any());
      verify(repository, never()).timerDone(any(), anyString(), anyString());
      verify(repository, never()).ensureTimers(anyString(), any());
    }

    @Test
    @DisplayName("방 처리 잠금을 못 잡으면 판정하지 않고 건너뛴다")
    void skipsWithoutLock() {
      when(repository.tryLock(anyString(), anyString(), any())).thenReturn(false);

      sweeper.sweepOnce();

      verify(repository, never()).graceClaim(anyString(), any());
      verify(repository, never()).releaseLock(anyString(), anyString());
    }
  }

  @Nested
  @DisplayName("복구 원소")
  class Stale {

    private static final UUID CURRENT = UUID.fromString("00000000-0000-7000-8000-000000000002");
    private final SortedMap<Long, UUID> marks = new TreeMap<>(Map.of(0L, HOST));

    @BeforeEach
    void proceed() {
      due(TimerKind.STALE);
      when(repository.staleClaim(eq(ROOM), any()))
          .thenReturn(new StaleClaim(StaleClaim.Outcome.PROCEED, SCORE, CURRENT, 1, marks));
    }

    @Test
    @DisplayName("확인 발행을 예약하고 다음 방장을 이은 복구 표시를 위임 처리기에 넘긴 뒤, 넘긴 표시를 정리한다")
    void handsMarksToDelegation() {
      sweeper.sweepOnce();

      var order = inOrder(repository, delegation);
      order.verify(repository).reserveViewerCount(ROOM, Instant.ofEpochMilli(NOW));
      order
          .verify(delegation)
          .onStaleGrace(
              new StaleGrace(ROOM, CURRENT, 1, List.of(new StaleGrace.Mark(0, HOST, CURRENT))));
      order.verify(repository).staleDone(ROOM, marks, Set.of(), retryAt());
      verify(repository, never()).timerPostpone(any(), anyString(), anyString(), any());
      verify(repository).releaseLock(eq("cowatch:presence:room:" + ROOM + ":timer-lock"), any());
    }

    @Test
    @DisplayName("다음 방장을 풀지 못한 표시는 그 버전을 복구 완료에 넘겨 풀 단서가 있으면 남게 한다")
    void passesUnresolvedVersionsToDone() {
      when(repository.staleClaim(eq(ROOM), any()))
          .thenReturn(new StaleClaim(StaleClaim.Outcome.PROCEED, SCORE, CURRENT, 2, marks));

      sweeper.sweepOnce();

      verify(delegation)
          .onStaleGrace(
              new StaleGrace(ROOM, CURRENT, 2, List.of(new StaleGrace.Mark(0, HOST, null))));
      verify(repository).staleDone(ROOM, marks, Set.of(0L), retryAt());
    }

    @Test
    @DisplayName("위임 처리기가 예외를 던지면 표시를 남긴 채 읽은 점수로 원소를 지금 + 5초로 미루고 잠금을 푼다")
    void postponesOnHandlerException() {
      doThrow(new IllegalStateException("down")).when(delegation).onStaleGrace(any());

      sweeper.sweepOnce();

      verify(repository).timerPostpone(TimerKind.STALE, ROOM, SCORE, retryAt());
      verify(repository, never()).staleDone(anyString(), any(), any(), any());
      verify(repository).releaseLock(anyString(), anyString());
    }

    @Test
    @DisplayName("확인 발행 예약이 순간 장애면 처리기를 부르지 않고 표시·원소를 그대로 둔 채 그 틱을 끝낸다")
    void leavesMarksWhenReservationFails() {
      doThrow(new QueryTimeoutException("x")).when(repository).reserveViewerCount(eq(ROOM), any());

      sweeper.sweepOnce();

      verify(delegation, never()).onStaleGrace(any());
      verify(repository, never()).staleDone(anyString(), any(), any(), any());
      verify(repository, never()).timerPostpone(any(), anyString(), anyString(), any());
      verify(repository).releaseLock(anyString(), anyString());
      verify(repository, never()).staleInstances(any());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(
        value = StaleClaim.Outcome.class,
        names = {"GONE", "NOT_DUE", "ROOM_ABSENT", "STALE"})
    @DisplayName("그 밖의 판정은 처리기도 이어지는 스크립트도 부르지 않는다")
    void doesNothingElse(StaleClaim.Outcome outcome) {
      when(repository.staleClaim(eq(ROOM), any()))
          .thenReturn(new StaleClaim(outcome, null, null, 0, new TreeMap<>()));

      sweeper.sweepOnce();

      verify(delegation, never()).onStaleGrace(any());
      verify(repository, never()).staleDone(anyString(), any(), any(), any());
      verify(repository, never()).timerPostpone(any(), anyString(), anyString(), any());
      verify(repository, never()).reserveViewerCount(anyString(), any());
    }

    @Test
    @DisplayName("방 처리 잠금을 못 잡으면 판정하지 않고 건너뛴다")
    void skipsWithoutLock() {
      when(repository.tryLock(anyString(), anyString(), any())).thenReturn(false);

      sweeper.sweepOnce();

      verify(repository, never()).staleClaim(anyString(), any());
    }
  }

  @Nested
  @DisplayName("빈 방 원소")
  class Empty {

    @BeforeEach
    void proceed() {
      due(TimerKind.EMPTY);
      when(repository.emptyClaim(eq(ROOM), any()))
          .thenReturn(new EmptyClaim(EmptyClaim.Outcome.PROCEED, SCORE, 0));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(
        value = EmptyRoomOutcome.class,
        names = {"ENDED", "ROOM_GONE"})
    @DisplayName("끝남·방 없음이면 원소 셋을 지운다")
    void removesTimers(EmptyRoomOutcome outcome) {
      when(emptyRooms.onEmptyExpired(ROOM)).thenReturn(outcome);

      sweeper.sweepOnce();

      verify(repository).removeTimers(ROOM);
    }

    @Test
    @DisplayName("재시도면 읽은 점수로 원소를 지금 + 5초로 미루고, 미룬 마감(곧 끝남)을 내도록 확인 발행을 예약한다")
    void postponesOnRetry() {
      when(emptyRooms.onEmptyExpired(ROOM)).thenReturn(EmptyRoomOutcome.RETRY);
      when(repository.timerPostpone(TimerKind.EMPTY, ROOM, SCORE, retryAt())).thenReturn(true);

      sweeper.sweepOnce();

      verify(repository).timerPostpone(TimerKind.EMPTY, ROOM, SCORE, retryAt());
      verify(repository).reserveViewerCount(eq(ROOM), any());
      verify(repository, never()).removeTimers(anyString());
    }

    @Test
    @DisplayName("그 사이 원소가 바뀌어 미루지 못했으면 확인 발행을 예약하지 않는다")
    void skipsReserveWhenNotPostponed() {
      when(emptyRooms.onEmptyExpired(ROOM)).thenReturn(EmptyRoomOutcome.RETRY);
      when(repository.timerPostpone(TimerKind.EMPTY, ROOM, SCORE, retryAt())).thenReturn(false);

      sweeper.sweepOnce();

      verify(repository, never()).reserveViewerCount(anyString(), any());
    }

    @Test
    @DisplayName("처리기 예외는 재시도와 같이 미룬다")
    void postponesOnHandlerException() {
      when(emptyRooms.onEmptyExpired(ROOM)).thenThrow(new IllegalStateException("down"));

      sweeper.sweepOnce();

      verify(repository).timerPostpone(TimerKind.EMPTY, ROOM, SCORE, retryAt());
    }
  }

  @Nested
  @DisplayName("틱")
  class Tick {

    @Test
    @DisplayName("확인 발행 원소는 읽은 점수와 함께 발행 흐름으로 넘기고 잠금을 잡지 않는다")
    void handsViewerCountToPublisher() {
      due(TimerKind.VC);
      when(publisher.processDue(ROOM, SCORE)).thenReturn("published");

      sweeper.sweepOnce();

      verify(publisher).processDue(ROOM, SCORE);
      verify(repository, never()).tryLock(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("재시도 목록이 순간 장애로 멈추면 그 틱은 원소를 읽지 않는다")
    void endsTickWhenRetriesStop() {
      when(service.processRetries()).thenReturn(false);

      sweeper.sweepOnce();

      verify(repository, never()).dueTimers(any(), anyInt());
    }

    @Test
    @DisplayName("원소 처리 중 순간 장애가 나면 그 틱을 끝내 죽은 서버를 보지 않는다")
    void endsTickOnTransientFailure() {
      due(TimerKind.GRACE);
      when(repository.graceClaim(eq(ROOM), any())).thenThrow(new QueryTimeoutException("x"));

      sweeper.sweepOnce();

      verify(repository, never()).staleInstances(any());
    }

    @Test
    @DisplayName("재동기화를 기다리면 재구축 스레드에 재동기화를 요청한다")
    void requestsResync() {
      when(service.resyncPending()).thenReturn(true);

      sweeper.sweepOnce();

      verify(rebuilder).requestResync();
    }

    @Test
    @DisplayName("죽은 서버는 자기를 빼고 PARTIAL이 아닐 때까지 조각 정리를 이어 부른다")
    void cleansDeadInstancesUntilDone() {
      when(repository.staleInstances(any())).thenReturn(Set.of(SELF, "cw-000000000002"));
      when(repository.deadInstance(eq("cw-000000000002"), any()))
          .thenReturn(
              new DeadInstanceResult(DeadInstanceResult.Outcome.PARTIAL, 200),
              new DeadInstanceResult(DeadInstanceResult.Outcome.CLEANED, 50));

      sweeper.sweepOnce();

      verify(repository, times(2)).deadInstance(eq("cw-000000000002"), any());
      verify(repository, never()).deadInstance(eq(SELF), any());
      assertThat(meters.get("yris.presence.dead-instance.cleaned").counter().count())
          .isEqualTo(250);
    }
  }
}
