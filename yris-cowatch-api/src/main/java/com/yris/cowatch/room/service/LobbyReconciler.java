package com.yris.cowatch.room.service;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.room.repository.LiveRoomCounts;
import com.yris.cowatch.room.repository.LiveRoomRef;
import com.yris.cowatch.room.repository.RoomEndState;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRow;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.repository.RoomState;
import com.yris.cowatch.room.repository.RoomSummary;
import com.yris.cowatch.room.repository.SummaryRestore;
import com.yris.cowatch.schedule.service.ScheduleRoomLinker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 로비 대조 — 30초마다 잠금을 잡은 인스턴스 하나에서 로비 요약과 RDS 열린 방을 견줘 로비를 정본에 맞춘다.
 *
 * <p>요약을 먼저 읽고 RDS를 뒤에 읽는다. 그래서 요약을 읽은 뒤 생긴 방은 RDS에서 열린 방으로 보이고, RDS에서 열린 방으로 보이는 방은 어느 단계에서도 지우지
 * 않는다. 순서는 빠진 방 복구(생성 직후는 건너뜀) → 끝난 방 청소 → RDS에 없는 방 청소 → 고아 멤버 청소 → 방장 복사본 재동기다. 회차가 주기를 넘겨 잠금이
 * 만료돼 대조가 겹쳐도 단계마다 스크립트 조건과 종료의 멱등성으로 안전하다(끝난 방의 종료 사건 재발행만 겹칠 수 있다) — 그래서 잠금 연장은 두지 않는다.
 *
 * <p>공용 스케줄러에 올리지 않고 이 빈이 가진 스레드 하나에서 돌린다. 실시간 연결이 WebSocket 브로커를 켜면 공용 스케줄러 자리를 브로커 스케줄러가 맡는데,
 * DB·Redis 장애 중 대조가 그 스레드를 붙잡으면 같은 스케줄러의 하트비트가 밀려 연결이 끊긴다. 방 하나·단계 하나가 실패하면 그것만 ERROR로 남기고 나머지는
 * 계속하며, 다음 주기에 다시 한다.
 */
@Slf4j
@Component
public class LobbyReconciler implements SmartLifecycle {

  static final String TRIGGER = "reconciler";

  /** 멈출 때 도는 대조 회차가 끝나기를 기다리는 한도. 못 끝낸 일은 다음 기동의 대조가 한다. */
  static final Duration STOP_GRACE = Duration.ofSeconds(2);

  private final RoomRedisRepository redis;
  private final RoomRowRepository rows;
  private final RoomRestorer restorer;
  private final RoomLifecycle lifecycle;
  private final CatalogClient catalog;
  private final SyncStateProvider syncStates;
  private final LobbyProperties properties;
  private final Clock clock;
  private final ScheduleRoomLinker schedules;
  private final Counter endedCleaned;
  private final Counter missingRowCleaned;
  private final Counter orphanCleaned;

  /** 열린 방 수 게이지 — 태그 {@code bot_room} 값마다 하나다. 둘의 합이 열린 방 전체다. */
  private final AtomicLong botLiveRooms = new AtomicLong();

  private final AtomicLong memberLiveRooms = new AtomicLong();

  private volatile ScheduledExecutorService scheduler;
  private volatile boolean running;

  public LobbyReconciler(
      RoomRedisRepository redis,
      RoomRowRepository rows,
      RoomRestorer restorer,
      RoomLifecycle lifecycle,
      CatalogClient catalog,
      SyncStateProvider syncStates,
      LobbyProperties properties,
      Clock clock,
      MeterRegistry meters,
      ScheduleRoomLinker schedules) {
    this.redis = redis;
    this.rows = rows;
    this.restorer = restorer;
    this.lifecycle = lifecycle;
    this.catalog = catalog;
    this.syncStates = syncStates;
    this.properties = properties;
    this.clock = clock;
    this.schedules = schedules;
    this.endedCleaned = cleaned(meters, "ended");
    this.missingRowCleaned = cleaned(meters, "missing-row");
    this.orphanCleaned = cleaned(meters, "orphan");
    liveRoomsGauge(meters, botLiveRooms, true);
    liveRoomsGauge(meters, memberLiveRooms, false);
  }

  private static Counter cleaned(MeterRegistry meters, String kind) {
    return meters.counter("yris.lobby.reconcile.cleaned", "kind", kind);
  }

  private static void liveRoomsGauge(MeterRegistry meters, AtomicLong value, boolean botRoom) {
    Gauge.builder("yris.lobby.live.rooms", value, AtomicLong::get)
        .tag("bot_room", String.valueOf(botRoom))
        .register(meters);
  }

  /**
   * 대조 한 회차 — 잠금을 잡지 못하면 대조는 하지 않고 열린 방 수 게이지만 맞춘다.
   *
   * <p>성공한 회차는 잠금을 풀지 않는다 — 인스턴스마다 주기가 따로 돌므로, 끝나자마자 풀면 여러 대가 주기마다 한 번씩 모두 돈다. 잠금 수명이 주기와 같아 클러스터
   * 전체에서 주기마다 한 번이 된다. 단계가 실패한 회차만 풀어 다음 인스턴스가 곧바로 이어받게 한다. 방 하나의 실패는 그 방만 ERROR로 남기고 회차를 실패로 치지
   * 않는다 — 한 방이 계속 실패할 때 모든 인스턴스가 주기마다 도는 일을 막는다.
   *
   * @return 잠금을 잡아 대조를 시작했으면 true
   */
  public boolean reconcile() {
    String token = UUID.randomUUID().toString();
    try {
      if (!redis.tryReconcileLock(token, properties.reconcileLockTtl())) {
        log.debug("lobby reconcile skipped — another instance holds the lock");
        countLiveRooms();
        return false;
      }
    } catch (RuntimeException e) {
      log.error("lobby reconcile failed — lock unavailable, retrying next round", e);
      return false;
    }
    long started = System.nanoTime();
    Tally tally = new Tally();
    try {
      run(tally);
    } catch (RuntimeException e) {
      tally.failedStages++;
      log.error("lobby reconcile failed — retrying next round", e);
    }
    if (tally.failedStages > 0) {
      release(token);
    }
    log.info(
        "lobby reconciled restored={} summaryRestored={} ended={} missingRow={} orphan={}"
            + " liveRooms={} failedStages={} failedRooms={} tookMs={}",
        tally.restored,
        tally.summaryRestored,
        tally.ended,
        tally.missingRow,
        tally.orphan,
        botLiveRooms.get() + memberLiveRooms.get(),
        tally.failedStages,
        tally.failedRooms,
        Duration.ofNanos(System.nanoTime() - started).toMillis());
    return true;
  }

  /**
   * 열린 방 수만 잰다 — 잠금을 못 잡은 인스턴스도 주기마다 게이지를 맞춘다. 안 그러면 그 인스턴스의 게이지에 마지막으로 잠금을 잡았던 때의 값이 남아, 태스크마다
   * 내보내는 열린 방 수가 서로 다른 옛 값이 된다. 재지 못하면 두 값 모두 이전 값을 두고 다음 주기에 다시 잰다.
   */
  private void countLiveRooms() {
    try {
      setLiveRooms();
    } catch (RuntimeException e) {
      log.warn("lobby live rooms not counted — keeping last value cause={}", e.toString());
    }
  }

  /**
   * 열린 방 게이지 둘을 RDS 열린 방 행으로 맞춘다 — 봇이 연 방과 그 밖으로 나눠 센다. 요약이 빠진 열린 방도 센다. 집계가 실패하면 두 값을 건드리지 않고 예외를
   * 올린다.
   */
  private void setLiveRooms() {
    LiveRoomCounts counts = rows.countLiveBySystem();
    botLiveRooms.set(counts.botRooms());
    memberLiveRooms.set(counts.memberRooms());
  }

  /** 잠금을 푼다 — 풀지 못해도 수명(TTL)이 지나면 풀린다. */
  private void release(String token) {
    try {
      redis.releaseReconcileLock(token);
    } catch (RuntimeException e) {
      log.warn("lobby reconcile lock not released — expires by itself cause={}", e.toString());
    }
  }

  /** 단계를 차례로 돈다 — 단계 하나가 실패해도 뒤 단계는 돈다. 요약·열린 방을 읽지 못하면 그 둘에 기대는 복구·청소만 건너뛴다. */
  private void run(Tally tally) {
    Set<String> summarized = stage(tally, "read-summary", redis::summaryRoomIds);
    List<LiveRoomRef> live = summarized == null ? null : stage(tally, "read-live", rows::findLive);
    if (live != null) {
      restoreStage(summarized, live, tally);
      cleanupStage(summarized, live, tally);
    }
    endedCleaned.increment(tally.ended);
    missingRowCleaned.increment(tally.missingRow);

    stage(
        tally,
        "orphan",
        () -> {
          tally.orphan = (int) redis.sweepOrphans().stream().distinct().count();
          orphanCleaned.increment(tally.orphan);
        });
    stage(tally, "host-resync", () -> redis.resyncSummaryHosts(redis.summaryRoomIds()));
    stage(tally, "live-rooms", this::setLiveRooms);
  }

  /** 빠진 방 복구 — 생성 유예가 지난 열린 방 중 요약이 없는 방. */
  private void restoreStage(Set<String> summarized, List<LiveRoomRef> live, Tally tally) {
    Instant graceStart = clock.instant().minus(properties.newRoomGrace());
    for (LiveRoomRef room : live) {
      String roomId = RoomIds.of(room.roomUid());
      if (!summarized.contains(roomId) && room.createdAt().isBefore(graceStart)) {
        room(tally, "restore", roomId, () -> restoreMissing(room.roomUid(), roomId, tally));
      }
    }
  }

  /** 끝난 방·RDS에 없는 방 청소 — 요약에 있는데 열린 방이 아닌 방만 다시 읽어 가른다. */
  private void cleanupStage(Set<String> summarized, List<LiveRoomRef> live, Tally tally) {
    Set<String> liveIds = new HashSet<>();
    live.forEach(room -> liveIds.add(RoomIds.of(room.roomUid())));
    Map<UUID, String> gone = new HashMap<>();
    summarized.stream()
        .filter(roomId -> !liveIds.contains(roomId))
        .forEach(roomId -> RoomIds.parse(roomId).ifPresent(uid -> gone.put(uid, roomId)));
    if (gone.isEmpty()) {
      return;
    }
    List<RoomEndState> read = stage(tally, "read-ended", () -> rows.findEndStates(gone.keySet()));
    if (read == null) {
      return;
    }
    Map<UUID, RoomEndState> endStates = new HashMap<>();
    read.forEach(state -> endStates.put(state.roomUid(), state));
    Instant sweepBefore = clock.instant().minus(properties.endedRoomSweepAfter());
    gone.forEach(
        (uid, roomId) ->
            room(
                tally,
                "cleanup",
                roomId,
                () -> {
                  RoomEndState state = endStates.get(uid);
                  if (state == null) {
                    removeMissingRow(roomId, tally);
                  } else if (state.status() == RoomStatus.ENDED
                      && state.endedAt().isBefore(sweepBefore)) {
                    lifecycle.end(roomId, state.endReason());
                    tally.ended++;
                  }
                }));
  }

  /** 단계 하나 — 실패하면 ERROR를 남기고 null을 돌려준다(회차는 실패로 쳐 잠금을 푼다). */
  private <T> T stage(Tally tally, String stage, Supplier<T> work) {
    try {
      return work.get();
    } catch (RuntimeException e) {
      tally.failedStages++;
      log.error("lobby reconcile stage failed — retrying next round stage={}", stage, e);
      return null;
    }
  }

  private void stage(Tally tally, String stage, Runnable work) {
    stage(
        tally,
        stage,
        () -> {
          work.run();
          return Boolean.TRUE;
        });
  }

  /** 방 하나 — 실패하면 그 방만 ERROR로 남기고 다음 방으로 간다. */
  private void room(Tally tally, String stage, String roomId, Runnable work) {
    try {
      work.run();
    } catch (RuntimeException e) {
      tally.failedRooms++;
      log.error("lobby reconcile room failed stage={} roomId={}", stage, roomId, e);
    }
  }

  /** 요약이 빠진 열린 방 — 방 상태째 빠졌으면 방 복구({@link RoomRestorer})로, 요약만 빠졌으면 요약을 되살린다. */
  private void restoreMissing(UUID roomUid, String roomId, Tally tally) {
    Optional<RoomRow> row = rows.find(roomUid);
    if (row.isEmpty() || !row.get().isLive()) {
      return;
    }
    if (restorer.restore(row.get(), TRIGGER) == RestoreResult.RESTORED) {
      tally.restored++;
      return;
    }
    Optional<RoomState> state = redis.findState(roomId);
    if (state.isEmpty()) {
      log.debug("lobby summary restore skipped — room state gone roomId={}", roomId);
      return;
    }
    SummaryRestore result = redis.restoreSummary(state.get(), summaryOf(state.get(), row.get()));
    if (result == SummaryRestore.RESTORED) {
      tally.summaryRestored++;
      log.error("lobby summary was missing while room state existed — restored roomId={}", roomId);
    } else {
      log.debug("lobby summary restore skipped result={} roomId={}", result, roomId);
    }
  }

  /**
   * 방 상태·작품 조회·동기화 상태로 요약을 만든다 — 복구와 같은 규칙이다. 봇이 연 방 값은 방 상태에 없어 방금 읽은 방 행에서 받고, 편성 시작 시각은 편성 표에서 그
   * 방이 지금 이어진 편성으로 읽는다.
   *
   * @param row 방금 읽은 방 행
   */
  private RoomSummary summaryOf(RoomState state, RoomRow row) {
    Optional<SupportedTitle> title = catalog.findSupportedTitle(state.cowatchTitleId());
    EpisodeRange range =
        TitleEpisodes.range(title, state.startCowatchEpisodeId(), state.endCowatchEpisodeId());
    EpisodeRef nowEpisode =
        syncStates
            .current(state.roomId())
            .map(SyncState::episode)
            .map(e -> TitleEpisodes.ref(title, e.cowatchEpisodeId()))
            .orElse(range.start());
    return new RoomSummary(
        state.roomId(),
        state.title(),
        state.visibility(),
        TitleEpisodes.summaryAnime(state.cowatchTitleId(), title),
        range,
        nowEpisode,
        state.hostId(),
        Instant.ofEpochMilli(state.createdAtMs()),
        row.createdBySystem(),
        schedules.scheduledStartsAt(row.roomUid()).orElse(null),
        row.provider());
  }

  /** RDS에 행이 없는 방(대체 구현 초기화·수동 삭제) — 요약의 작품·방 종류로 키를 지운다. 사건은 내지 않는다. */
  private void removeMissingRow(String roomId, Tally tally) {
    Optional<RoomSummary> summary = redis.findSummary(roomId);
    if (summary.isEmpty()) {
      return;
    }
    redis.end(roomId, summary.get().anime().cowatchTitleId(), summary.get().visibility());
    tally.missingRow++;
  }

  /** 주기 작업 — 무엇이 새든 스케줄러가 뒤 회차를 조용히 멈추지 않게 여기서 잡아 남긴다. */
  private void reconcileSafely() {
    try {
      reconcile();
    } catch (Throwable e) {
      log.error("lobby reconcile failed — retrying next round", e);
      if (e instanceof VirtualMachineError fatal) {
        throw fatal;
      }
    }
  }

  @Override
  public void start() {
    running = true;
    if (!properties.reconcileEnabled()) {
      return;
    }
    ScheduledExecutorService created =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("lobby-reconcile").daemon().factory());
    created.scheduleWithFixedDelay(
        this::reconcileSafely,
        properties.reconcileInitialDelay().toMillis(),
        properties.reconcileInterval().toMillis(),
        TimeUnit.MILLISECONDS);
    scheduler = created;
  }

  @Override
  public void stop() {
    running = false;
    ScheduledExecutorService current = scheduler;
    scheduler = null;
    if (current == null) {
      return;
    }
    current.shutdown();
    try {
      if (!current.awaitTermination(STOP_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
        current.shutdownNow();
      }
    } catch (InterruptedException e) {
      current.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return RoomProjectionListener.PHASE;
  }

  /** 한 회차에 한 일의 수. */
  private static final class Tally {
    private int restored;
    private int summaryRestored;
    private int ended;
    private int missingRow;
    private int orphan;
    private int failedStages;
    private int failedRooms;
  }
}
