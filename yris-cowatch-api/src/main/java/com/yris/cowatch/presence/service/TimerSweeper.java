package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.realtime.TransientFailures;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.DeadInstanceResult;
import com.yris.cowatch.presence.repository.DueTimer;
import com.yris.cowatch.presence.repository.EmptyClaim;
import com.yris.cowatch.presence.repository.GraceClaim;
import com.yris.cowatch.presence.repository.HoldResult;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.StaleClaim;
import com.yris.cowatch.presence.repository.TimerKind;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 1초 스윕 — 한 틱에 재동기화 제출, 재시도 목록, 마감 지난 타이머 원소, 죽은 서버 정리를 차례로 한다.
 *
 * <ol>
 *   <li>재동기화 대기이고 재구축 스레드가 비어 있으면 재동기화를 제출한다
 *   <li>재시도 목록을 맞춘다
 *   <li>마감이 지난 원소 최대 {@code sweep.batch}개를 섞어 원소마다 — 확인 발행은 발행 흐름으로, 유예·빈 방·복구는 방 처리 잠금(못 잡으면 건너뜀)
 *       → 판정 → 처리기 → 이어서 할 일 → 잠금 풀기
 *   <li>마지막 생존 갱신이 기준보다 오래된 다른 서버마다 죽은 서버 정리를 조각이 남지 않을 때까지
 * </ol>
 *
 * <p>순간 장애가 나면 그 틱을 끝낸다. 처리기 예외는 그 원소만 미루고 계속한다. 원소를 옮기거나 지우는 것은 읽은 점수 그대로일 때만이다.
 *
 * <p>스케줄은 빈이 아닌 전용 단일 스레드(고정 지연)다 — 공용 스케줄러에 두면 Redis·DB 장애로 밀린 스윕이 STOMP 하트비트를 늦춘다. 테스트는 스케줄을 끄고
 * {@link #sweepOnce()}를 직접 부른다.
 */
@Slf4j
@Component
public class TimerSweeper {

  private final PresenceRedisRepository repository;
  private final PresenceService service;
  private final ViewerCountPublisher publisher;
  private final PresenceRebuilder rebuilder;
  private final HostDelegationHandler delegation;
  private final EmptyRoomHandler emptyRooms;
  private final LocalSessionRegistry registry;
  private final PresenceMetrics metrics;
  private final PresenceProperties properties;
  private final Clock clock;
  private final AtomicBoolean ticking = new AtomicBoolean();
  private volatile ScheduledExecutorService scheduler;

  public TimerSweeper(
      PresenceRedisRepository repository,
      PresenceService service,
      ViewerCountPublisher publisher,
      PresenceRebuilder rebuilder,
      HostDelegationHandler delegation,
      EmptyRoomHandler emptyRooms,
      LocalSessionRegistry registry,
      PresenceMetrics metrics,
      PresenceProperties properties,
      Clock clock) {
    this.repository = repository;
    this.service = service;
    this.publisher = publisher;
    this.rebuilder = rebuilder;
    this.delegation = delegation;
    this.emptyRooms = emptyRooms;
    this.registry = registry;
    this.metrics = metrics;
    this.properties = properties;
    this.clock = clock;
  }

  /** 스윕 한 틱. */
  public void sweepOnce() {
    ticking.set(true);
    try {
      Instant now = clock.instant();
      if (service.resyncPending()) {
        rebuilder.requestResync();
      }
      if (!service.processRetries()) {
        return;
      }
      List<DueTimer> due = new ArrayList<>(repository.dueTimers(now, properties.sweep().batch()));
      Collections.shuffle(due);
      for (DueTimer timer : due) {
        if (!fire(timer, now)) {
          return;
        }
      }
      cleanDeadInstances(now);
    } catch (RuntimeException e) {
      if (!TransientFailures.isTransient(e)) {
        log.atError()
            .setMessage("presence.sweep.error")
            .addKeyValue("error", e.getClass().getName())
            .log();
      }
    } finally {
      ticking.set(false);
    }
  }

  /**
   * @return 순간 장애로 틱을 끝내야 하면 false
   */
  private boolean fire(DueTimer timer, Instant now) {
    try {
      switch (timer.kind()) {
        case VC ->
            metrics.timerFired(TimerKind.VC, publisher.processDue(timer.roomId(), timer.score()));
        case GRACE -> withRoomLock(timer.roomId(), () -> grace(timer.roomId(), now));
        case EMPTY -> withRoomLock(timer.roomId(), () -> empty(timer.roomId(), now));
        case STALE -> withRoomLock(timer.roomId(), () -> stale(timer.roomId(), now));
      }
      return true;
    } catch (RuntimeException e) {
      if (TransientFailures.isTransient(e)) {
        return false;
      }
      log.atError()
          .setMessage("presence.timer.error")
          .addKeyValue("roomId", timer.roomId())
          .addKeyValue("type", timer.kind().tag())
          .addKeyValue("error", e.getClass().getName())
          .log();
      return true;
    }
  }

  private void withRoomLock(String roomId, Runnable work) {
    String key = PresenceRedisKeys.timerLock(roomId);
    String token = UUID.randomUUID().toString();
    if (!repository.tryLock(key, token, properties.timerLockTtl())) {
      return;
    }
    try {
      work.run();
    } finally {
      repository.releaseLock(key, token);
    }
  }

  private void grace(String roomId, Instant now) {
    GraceClaim claim = repository.graceClaim(roomId, now);
    RuntimeException failure = null;
    switch (claim.outcome()) {
      case GONE, NOT_DUE -> {
        return;
      }
      case PROCEED -> {
        record(TimerKind.GRACE, roomId, onGraceExpired(roomId, claim).name());
        return;
      }
      case EMPTY_FIRST -> {
        repository.timerPostpone(TimerKind.GRACE, roomId, claim.score(), retryAt());
        metrics.graceOutcome("empty", claim.createdRoomGrace());
      }
      case STALE_HOST -> failure = staleHost(roomId, now);
      case HOST_BACK -> metrics.graceOutcome("host-back", claim.createdRoomGrace());
      case ROOM_ABSENT -> metrics.graceOutcome("ended", claim.createdRoomGrace());
      case STALE -> {
        // 스크립트가 원소를 지웠다.
      }
    }
    record(TimerKind.GRACE, roomId, claim.outcome().name());
    if (failure != null) {
      throw failure;
    }
  }

  /**
   * 방장이 바뀌었는데 그 사건의 처리(타이머 맞추기·확인 발행 예약)가 빠졌을 수 있다. 판정이 이미 유예를 지워 이 분기는 다시 오지 않으므로 둘을 서로 기대지 않게 모두
   * 부르고, 실패는 모아 돌려준다. 빠진 기록·방송은 판정이 남긴 복구 원소가 다음 틱에 잇는다.
   *
   * @return 첫 실패 — 없으면 null
   */
  private RuntimeException staleHost(String roomId, Instant now) {
    RuntimeException failure = null;
    try {
      repository.reserveViewerCount(roomId, now);
    } catch (RuntimeException e) {
      failure = e;
    }
    try {
      metrics.graceStarted(false, repository.ensureTimers(roomId, now).graceStarted() ? 1 : 0);
    } catch (RuntimeException e) {
      failure = merge(failure, e);
    }
    return failure;
  }

  private static RuntimeException merge(RuntimeException first, RuntimeException next) {
    if (first == null) {
      return next;
    }
    first.addSuppressed(next);
    return first;
  }

  private DelegationOutcome onGraceExpired(String roomId, GraceClaim claim) {
    DelegationOutcome outcome;
    try {
      outcome =
          delegation.onGraceExpired(
              new GraceExpiry(
                  roomId, claim.absentHostId(), claim.hostVersion(), claim.resolveTo()));
    } catch (RuntimeException e) {
      handlerFailed(TimerKind.GRACE, roomId, e);
      outcome = DelegationOutcome.RETRY;
    }
    switch (outcome) {
      case DELEGATED -> metrics.graceOutcome("delegated", claim.createdRoomGrace());
      case NO_CANDIDATE -> {
        HoldResult hold =
            repository.hold(roomId, claim.absentHostId(), claim.hostVersion(), clock.instant());
        if (hold == HoldResult.HELD) {
          metrics.graceOutcome("held", claim.createdRoomGrace());
        }
      }
      case HOST_BACK -> {
        repository.timerDone(TimerKind.GRACE, roomId, claim.score());
        metrics.graceOutcome("host-back", claim.createdRoomGrace());
      }
      case ROOM_ENDED -> {
        repository.timerDone(TimerKind.GRACE, roomId, claim.score());
        metrics.graceOutcome("ended", claim.createdRoomGrace());
      }
      case RETRY -> repository.timerPostpone(TimerKind.GRACE, roomId, claim.score(), retryAt());
    }
    return outcome;
  }

  /**
   * 복구 원소 — 낡은 유예를 지운 스크립트가 남긴 복구 표시를 위임 처리기에 넘겨 빠진 기록·방송을 잇게 한다. 확인 발행을 먼저 예약해 방장이 바뀐 시청자 수가 처리기와
   * 무관하게 나가게 한다. 처리기가 끝나면 넘긴 표시를 정리하고(다음 방장을 풀지 못한 표시는 풀 단서가 있으면 남는다), 예외면 표시를 남긴 채 원소를 미룬다.
   */
  private void stale(String roomId, Instant now) {
    StaleClaim claim = repository.staleClaim(roomId, now);
    switch (claim.outcome()) {
      case GONE, NOT_DUE -> {
        return;
      }
      case ROOM_ABSENT, STALE -> {
        // 스크립트가 원소를 지웠다.
        record(TimerKind.STALE, roomId, claim.outcome().name());
        return;
      }
      case PROCEED -> {
        // 아래에서 처리한다.
      }
    }
    repository.reserveViewerCount(roomId, now);
    StaleGrace stale =
        StaleGrace.resolve(
            roomId, claim.currentHostId(), claim.currentHostVersion(), claim.marks());
    boolean handled;
    try {
      delegation.onStaleGrace(stale);
      handled = true;
    } catch (RuntimeException e) {
      handlerFailed(TimerKind.STALE, roomId, e);
      handled = false;
    }
    if (handled) {
      repository.staleDone(roomId, claim.marks(), stale.unresolved(), retryAt());
    } else {
      repository.timerPostpone(TimerKind.STALE, roomId, claim.score(), retryAt());
    }
    record(TimerKind.STALE, roomId, handled ? "recovered" : "retry");
  }

  private void empty(String roomId, Instant now) {
    EmptyClaim claim = repository.emptyClaim(roomId, now);
    switch (claim.outcome()) {
      case GONE, NOT_DUE -> {
        return;
      }
      case PROCEED -> {
        EmptyRoomOutcome outcome;
        try {
          outcome = emptyRooms.onEmptyExpired(roomId);
        } catch (RuntimeException e) {
          handlerFailed(TimerKind.EMPTY, roomId, e);
          outcome = EmptyRoomOutcome.RETRY;
        }
        switch (outcome) {
          case ENDED, ROOM_GONE -> repository.removeTimers(roomId);
          case RETRY -> {
            // 미룬 마감이 곧 끝남 시각이므로 참여자 변화분으로 다시 낸다.
            if (repository.timerPostpone(TimerKind.EMPTY, roomId, claim.score(), retryAt())) {
              repository.reserveViewerCount(roomId, clock.instant());
            }
          }
        }
        record(TimerKind.EMPTY, roomId, outcome.name(), claim.guestsLeft());
        return;
      }
      case ROOM_ABSENT, STALE -> {
        // 스크립트가 원소를 지웠다.
      }
    }
    record(TimerKind.EMPTY, roomId, claim.outcome().name());
  }

  private Instant retryAt() {
    return clock.instant().plus(properties.retryDelay());
  }

  private void record(TimerKind type, String roomId, String result) {
    record(type, roomId, result, null);
  }

  /**
   * @param guestsLeft 빈 방 처리기를 부른 원소면 그때 확장으로 연결해 있던 비회원 수 — 회원이 모두 나가 비회원만 남은 채 끝난 방을 로그로 가른다. 그
   *     밖은 null
   */
  private void record(TimerKind type, String roomId, String result, Long guestsLeft) {
    String tag = result.toLowerCase(Locale.ROOT);
    metrics.timerFired(type, tag);
    var event =
        log.atInfo()
            .setMessage("presence.timer")
            .addKeyValue("roomId", roomId)
            .addKeyValue("type", type.tag())
            .addKeyValue("result", tag);
    if (guestsLeft != null) {
      event = event.addKeyValue("guestsLeft", guestsLeft);
    }
    event.log();
  }

  private static void handlerFailed(TimerKind type, String roomId, RuntimeException e) {
    log.atWarn()
        .setMessage("presence.timer.handler-failed")
        .addKeyValue("roomId", roomId)
        .addKeyValue("type", type.tag())
        .addKeyValue("error", e.getClass().getName())
        .log();
  }

  private void cleanDeadInstances(Instant now) {
    String self = registry.instanceId();
    for (String instance : repository.staleInstances(now)) {
      if (instance.equals(self)) {
        continue;
      }
      int total = 0;
      DeadInstanceResult result;
      do {
        result = repository.deadInstance(instance, now);
        total += result.pairs();
        metrics.deadInstanceCleaned(result.pairs());
        metrics.graceStarted(false, result.gracesStarted());
      } while (result.outcome() == DeadInstanceResult.Outcome.PARTIAL);
      if (result.outcome() == DeadInstanceResult.Outcome.CLEANED) {
        log.atInfo()
            .setMessage("presence.dead-instance")
            .addKeyValue("instanceId", instance)
            .addKeyValue("pairs", total)
            .log();
      }
    }
  }

  /** 스윕 스케줄을 건다(고정 지연). */
  void startSchedule() {
    ScheduledExecutorService created =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("presence-sweep").daemon().factory());
    long interval = properties.sweep().interval().toMillis();
    created.scheduleWithFixedDelay(this::sweepOnce, interval, interval, TimeUnit.MILLISECONDS);
    scheduler = created;
  }

  /** 스윕 스케줄을 취소한다 — 진행 중 틱은 끝까지 돈다. */
  void stopSchedule() {
    ScheduledExecutorService current = scheduler;
    scheduler = null;
    if (current != null) {
      current.shutdown();
    }
  }

  /**
   * 진행 중 틱이 끝나기를 기다린다.
   *
   * @return 제한 안에 끝났으면 true
   */
  boolean awaitTickDone(Duration limit) {
    long deadline = System.nanoTime() + limit.toNanos();
    while (ticking.get()) {
      if (System.nanoTime() >= deadline) {
        return false;
      }
      try {
        TimeUnit.MILLISECONDS.sleep(10);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return true;
  }
}
