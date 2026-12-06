package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.realtime.TransientFailures;
import com.yris.cowatch.sync.repository.DueTimer;
import com.yris.cowatch.sync.repository.DueTimers;
import com.yris.cowatch.sync.repository.SyncReadResult;
import com.yris.cowatch.sync.repository.SyncRedisRepository;
import com.yris.cowatch.sync.repository.SyncScriptCode;
import com.yris.cowatch.sync.repository.SyncScriptResult;
import com.yris.cowatch.sync.service.SyncScriptRunner.Restore;
import com.yris.cowatch.sync.service.SyncScriptRunner.Verdict;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 침묵 스윕(SPEC §5.5, LD-4) — 한 틱의 시작에 부하 단계를 표본하고, 때가 된 침묵 예약을 최대 {@code sweep.batch}개 꺼내 섞은 뒤 원소마다
 * {@code sync-op} 침묵으로 처리한다.
 *
 * <ul>
 *   <li>방장 신호가 살아 있던 방은 {@code hostReporting} false로 바꾸고 {@code cause} {@code silence}로 한 번 방송한다.
 *       재생 상태·회차·위치는 바꾸지 않는다(SC-6)
 *   <li>처리한 예약은 스크립트가 다시 잡는다 — 끝난 방의 동기화 키는 이 처리가 {@code RESTORE_NEEDED}·{@code ROOM_ENDED}로 보고 지운다
 *   <li>꺼낸 것 가운데 배포 전 모양의 옛 멤버는 꺼내는 스크립트가 지운다(LD-15)
 * </ul>
 *
 * <p>같은 원소를 여러 서버가 읽어도 스크립트의 점수 비교로 한 서버만 바꾼다. Redis 순간 장애면 상태를 다시 읽어 그 처리가 들어갔으면 방송하고, 아니면 그 틱을
 * 끝낸다(원소는 남아 다음 틱이 처리한다). 그 밖 예외는 그 원소를 지금 + {@code retry-delay}로 미루고 다음 원소로 간다(ERROR). 옛 멤버를 지운 방에
 * 침묵 원소가 없으면 꺼내는 스크립트가 지금 + 다시 잡는 간격으로 넣는다.
 *
 * <p>스케줄은 빈이 아닌 전용 스레드 {@code sync-sweep} 하나의 1초 고정 지연이다 — 공용 스케줄러에 두면 Redis·DB 장애로 밀린 스윕이 STOMP
 * 하트비트를 늦춘다. 멈출 때 진행 중 틱을 최대 2초 기다린다. 테스트는 스케줄을 끄고 {@link #sweepOnce()}를 직접 부른다.
 */
@Slf4j(topic = "com.yris.cowatch.sync")
@Component
public class SyncTimerSweeper implements SmartLifecycle {

  static final String THREAD_NAME = "sync-sweep";
  static final String TRIGGER = "sweep";
  static final String SILENCE = "silence";
  static final String LEGACY = "legacy";
  static final Duration TICK_WAIT = Duration.ofSeconds(2);

  private final SyncRedisRepository repository;
  private final SyncScriptRunner scripts;
  private final SyncInitializer initializer;
  private final SyncBroadcaster broadcaster;
  private final SyncLoadMonitor load;
  private final SyncMetrics metrics;
  private final SyncProperties properties;
  private final AtomicBoolean ticking = new AtomicBoolean();
  private volatile ScheduledExecutorService scheduler;
  private volatile boolean running;

  SyncTimerSweeper(
      SyncRedisRepository repository,
      SyncScriptRunner scripts,
      SyncInitializer initializer,
      SyncBroadcaster broadcaster,
      SyncLoadMonitor load,
      SyncMetrics metrics,
      SyncProperties properties) {
    this.repository = repository;
    this.scripts = scripts;
    this.initializer = initializer;
    this.broadcaster = broadcaster;
    this.load = load;
    this.metrics = metrics;
    this.properties = properties;
  }

  /** 스윕 한 틱. */
  public void sweepOnce() {
    ticking.set(true);
    long started = System.nanoTime();
    try {
      load.sample();
      DueTimers read =
          repository.due(properties.sweep().batch(), properties.silence().recheck().toMillis());
      if (read.legacyRemoved() > 0) {
        metrics.timer(LEGACY, "cleaned", read.legacyRemoved());
        log.atInfo()
            .setMessage("sync.timer.legacy-removed")
            .addKeyValue("count", read.legacyRemoved())
            .log();
      }
      List<DueTimer> due = new ArrayList<>(read.timers());
      Collections.shuffle(due);
      for (DueTimer timer : due) {
        if (!fire(timer)) {
          return;
        }
      }
    } catch (RuntimeException e) {
      if (!TransientFailures.isTransient(e)) {
        log.atError()
            .setMessage("sync.error")
            .addKeyValue("op", TRIGGER)
            .addKeyValue("error", e.getClass().getName())
            .log();
      }
    } finally {
      metrics.sweepDuration(Duration.ofNanos(System.nanoTime() - started));
      ticking.set(false);
    }
  }

  /**
   * @return 순간 장애로 틱을 끝내야 하면 false
   */
  private boolean fire(DueTimer timer) {
    try {
      silence(timer, 0);
      return true;
    } catch (RuntimeException e) {
      if (TransientFailures.isTransient(e)) {
        return false;
      }
      log.atError()
          .setMessage("sync.error")
          .addKeyValue("roomId", timer.roomId())
          .addKeyValue("op", SILENCE)
          .addKeyValue("error", e.getClass().getName())
          .log();
      metrics.timer(SILENCE, "error");
      try {
        if (repository.postpone(timer, properties.retryDelay().toMillis())) {
          metrics.timer(SILENCE, "postponed");
          log.atWarn()
              .setMessage("sync.timer.postponed")
              .addKeyValue("roomId", timer.roomId())
              .addKeyValue("op", SILENCE)
              .addKeyValue("error", e.getClass().getName())
              .log();
        }
      } catch (RuntimeException ignored) {
        // 원소는 남아 다음 틱이 다시 본다.
      }
      return true;
    }
  }

  private void silence(DueTimer timer, int attempt) {
    String roomId = timer.roomId();
    SyncScriptResult result = scripts.op(scripts.silence(timer), reread -> silenced(reread, timer));
    switch (result.code()) {
      case OK -> {
        StoredSyncState state = scripts.parse(result.state());
        broadcaster.broadcast(roomId, state, result.nowMs(), SILENCE);
        broadcaster.changed(
            roomId, state, SILENCE, state.reportHostVersion(), state.reportSeq(), null);
        metrics.timer(SILENCE, "ok");
      }
      case SKIPPED -> metrics.timer(SILENCE, "skipped");
      case GONE -> metrics.timer(SILENCE, "gone");
      case NO_STATE -> {
        metrics.timer(SILENCE, "no-state");
        initializer.initFound(roomId, TRIGGER);
      }
      case RESTORE_NEEDED -> {
        Restore restore = scripts.restore(roomId);
        if (restore == Restore.RETRY && attempt == 0) {
          silence(timer, attempt + 1);
          return;
        }
        metrics.timer(SILENCE, restore == Restore.RETRY ? "error" : "cleaned");
      }
      case ROOM_ENDED -> {
        scripts.cleanup(roomId);
        metrics.timer(SILENCE, "cleaned");
      }
      default -> throw new IllegalStateException("unexpected sync-op result: " + result.code());
    }
  }

  /**
   * 침묵의 모호한 결과 판정(SPEC §8, 교체 갈래와 같은 방식) — 다시 읽은 {@code hostReporting}이 0이고 예약 점수가 읽은 값에서 옮겨졌으면 들어간
   * 것이다. 그 점수는 같은 스크립트가 같은 지금으로 쓴 마지막 방송 + 다시 잡는 간격이어야 한다 — 이미 신호가 없어 건너뛴 처리(마지막 방송을 쓰지 않음)는 방송하지
   * 않는다. 점수를 읽지 못하면 들어가지 않은 것으로 본다.
   */
  private Optional<Verdict> silenced(SyncReadResult reread, DueTimer timer) {
    Map<String, String> state = reread.state();
    String lastBroadcastAt = state.get("lastBroadcastAt");
    if (reread.code() != SyncScriptCode.OK
        || "1".equals(state.get("hostReporting"))
        || lastBroadcastAt == null) {
      return Optional.empty();
    }
    Optional<Long> score;
    try {
      score = repository.silenceScore(timer.roomId());
    } catch (RuntimeException e) {
      return Optional.empty();
    }
    boolean moved = score.isPresent() && score.get() != (long) Double.parseDouble(timer.score());
    boolean fired =
        moved
            && score.get() - Long.parseLong(lastBroadcastAt)
                == properties.silence().recheck().toMillis();
    return fired ? Optional.of(new Verdict(SyncScriptCode.OK, SILENCE)) : Optional.empty();
  }

  /** 전용 스레드에서 고정 지연으로 돈다. */
  @Override
  public void start() {
    if (properties.scheduling().enabled()) {
      ScheduledExecutorService created =
          Executors.newSingleThreadScheduledExecutor(
              Thread.ofPlatform().name(THREAD_NAME).daemon().factory());
      long interval = properties.sweep().interval().toMillis();
      created.scheduleWithFixedDelay(this::sweepOnce, interval, interval, TimeUnit.MILLISECONDS);
      scheduler = created;
    }
    running = true;
  }

  /** 스케줄을 멈추고 진행 중 틱을 최대 2초 기다린다. */
  @Override
  public void stop() {
    ScheduledExecutorService current = scheduler;
    scheduler = null;
    if (current != null) {
      current.shutdown();
    }
    awaitTickDone(TICK_WAIT);
    running = false;
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return SyncLifecycle.PHASE;
  }

  /**
   * @return 제한 안에 진행 중 틱이 끝났으면 true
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
