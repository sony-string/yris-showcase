package com.yris.cowatch.presence.service;

import com.yris.cowatch.presence.config.RoomCloseProperties;
import com.yris.cowatch.presence.repository.EnsureResult;
import com.yris.cowatch.presence.repository.OrphanResult;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.PurgeResult;
import com.yris.cowatch.room.dto.interdomain.result.LiveRoomResult;
import com.yris.cowatch.room.dto.interdomain.result.RoomStatusResult;
import com.yris.cowatch.room.service.LobbyViewerCount;
import com.yris.cowatch.room.service.RoomQueryService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 1분 대조 — 잠금을 잡은 서버 한 대가 접속 상태를 RDS에 맞춘다. 끝난 방에 남은 접속 상태 키를 지우고, 열린 방마다 주인 없는 연결 쌍을 정리한 뒤 빈 방·방장 유예
 * 원소를 걸고 로비 시청자 수를 다시 맞춘다. 방을 끝내거나 종료 사건을 내지는 않는다.
 *
 * <p>색인을 먼저 읽고 RDS 열린 방 목록을 뒤에 읽는다. 그래서 색인을 읽은 뒤 생긴 방은 열린 방으로 보이고, RDS에서 열린 방으로 보이는 방의 키는 어느 단계에서도
 * 지우지 않는다. 끝난 방·행 없는 방도 지우기 직전에 그 방 하나를 다시 읽어 여전히 그럴 때만 지운다(대체 구현 초기화로 되살아난 방). 방 상태가 남은 끝난 방은 청소가
 * 건너뛰고, 로비 대조의 종료 재호출이 종료 뒤처리로 거둔다.
 *
 * <p>열린 방은 생성 뒤 유예(기본 10초)가 지난 것만 맞춘다 — 생성 리스너가 막 걸고 있을 수 있다. 주인 없는 쌍(생존 집합에 없는 서버의 연결)을 먼저 지워야 그 쌍
 * 때문에 접속이 남아 보이던 방에 같은 회차에서 빈 방 원소가 걸린다. 종료 중인 서버가 자기 정리 뒤에 남긴 쌍은 어느 서버의 스윕도 보지 않으므로 여기서만 거둔다. 죽은
 * 서버 정리·종료 정리는 확장 연결만 치우고 그 서버의 생존 점수를 지우므로, 그 서버의 채팅 전용 쌍도 여기서 거둔다.
 *
 * <p>성공한 회차는 잠금을 풀지 않는다 — 서버마다 주기가 따로 돌므로 끝나자마자 풀면 여러 대가 주기마다 한 번씩 모두 돈다. 잠금 수명이 주기와 같아 클러스터 전체에서
 * 주기마다 한 번이 된다. 단계가 실패한 회차만 풀어 다음 서버가 곧바로 이어받게 한다. 방 하나의 실패는 그 방만 ERROR로 남기고 나머지를 계속한다. 연장 장치는 없다 —
 * 잠금이 만료돼 겹쳐도 모든 쓰기가 조건부다.
 *
 * <p>공용 스케줄러에 올리지 않고 이 빈이 가진 스레드 하나({@value #THREAD_NAME})에서 돈다. 실시간 연결이 WebSocket 브로커를 켜면 공용 스케줄러
 * 자리를 브로커 스케줄러가 맡는데, DB·Redis 장애 중 대조가 그 스레드를 붙잡으면 같은 스케줄러의 하트비트가 밀린다.
 */
@Slf4j
@Component
public class PresenceReconciler implements SmartLifecycle {

  static final String THREAD_NAME = "presence-reconcile";

  /** 멈출 때 도는 대조 회차가 끝나기를 기다리는 한도. 못 끝낸 일은 다른 서버의 다음 회차가 한다. */
  static final Duration STOP_GRACE = Duration.ofSeconds(2);

  private static final String LIVE = "LIVE";

  private final PresenceRedisRepository repository;
  private final RoomQueryService rooms;
  private final LobbyViewerCount lobby;
  private final RoomCloseMetrics metrics;
  private final PresenceMetrics presenceMetrics;
  private final RoomCloseProperties.Reconcile settings;
  private final Clock clock;
  private volatile ScheduledExecutorService scheduler;
  private volatile boolean running;

  public PresenceReconciler(
      PresenceRedisRepository repository,
      RoomQueryService rooms,
      LobbyViewerCount lobby,
      RoomCloseMetrics metrics,
      PresenceMetrics presenceMetrics,
      RoomCloseProperties properties,
      Clock clock) {
    this.repository = repository;
    this.rooms = rooms;
    this.lobby = lobby;
    this.metrics = metrics;
    this.presenceMetrics = presenceMetrics;
    this.settings = properties.reconcile();
    this.clock = clock;
  }

  /**
   * 대조 한 회차 — 잠금을 잡지 못하면 아무것도 하지 않는다.
   *
   * @return 잠금을 잡아 대조를 시작했으면 true
   */
  public boolean reconcileOnce() {
    String token = UUID.randomUUID().toString();
    try {
      if (!repository.tryLock(PresenceRedisKeys.RECONCILE_LOCK, token, settings.lockTtl())) {
        log.debug("presence reconcile skipped — another instance holds the lock");
        return false;
      }
    } catch (RuntimeException e) {
      log.error("presence reconcile failed — lock unavailable, retrying next round", e);
      return false;
    }
    long started = System.nanoTime();
    Tally tally = new Tally();
    try {
      run(tally);
    } catch (RuntimeException e) {
      tally.failedStages++;
      log.error("presence reconcile failed — retrying next round", e);
    }
    if (tally.failedStages > 0) {
      release(token);
    }
    metrics.reconcileFixed("purged", tally.purged);
    metrics.reconcileFixed("orphan-cleaned", tally.orphanCleaned);
    metrics.reconcileFixed("empty-armed", tally.emptyArmed);
    metrics.reconcileFixed("grace-armed", tally.graceArmed);
    log.atInfo()
        .setMessage("room.close.reconcile")
        .addKeyValue("purged", tally.purged)
        .addKeyValue("orphanCleaned", tally.orphanCleaned)
        .addKeyValue("emptyArmed", tally.emptyArmed)
        .addKeyValue("graceArmed", tally.graceArmed)
        .addKeyValue("lobbySynced", tally.lobbySynced)
        .addKeyValue("failed", tally.failedRooms + tally.failedStages)
        .addKeyValue("tookMs", Duration.ofNanos(System.nanoTime() - started).toMillis())
        .log();
    return true;
  }

  /** 잠금을 푼다 — 소유 토큰이 같을 때만 풀리고, 풀지 못해도 수명이 지나면 풀린다. */
  private void release(String token) {
    try {
      repository.releaseLock(PresenceRedisKeys.RECONCILE_LOCK, token);
    } catch (RuntimeException e) {
      log.warn("presence reconcile lock not released — expires by itself cause={}", e.toString());
    }
  }

  /** 색인 → 열린 방 → 그 차이의 상태 순서로 읽고, 청소와 열린 방 맞추기를 한다. 읽기 하나가 실패하면 그것에 기대는 일만 건너뛴다. */
  private void run(Tally tally) {
    Set<String> indexed = stage(tally, "read-index", repository::roomIndex);
    if (indexed == null) {
      return;
    }
    List<LiveRoomResult> live = stage(tally, "read-live", rooms::listLiveRooms);
    if (live == null) {
      return;
    }
    Set<String> liveIds = new HashSet<>();
    live.forEach(room -> liveIds.add(room.roomId()));
    List<String> notLive = indexed.stream().filter(id -> !liveIds.contains(id)).toList();
    Map<String, String> statuses = stage(tally, "read-status", () -> statuses(notLive));
    if (statuses != null) {
      for (String roomId : notLive) {
        if (!LIVE.equals(statuses.get(roomId))) {
          room(tally, "purge", roomId, () -> purgeIfStillGone(roomId, tally));
        }
      }
    }
    Instant now = clock.instant();
    Instant graceStart = now.minus(settings.newRoomGrace());
    for (LiveRoomResult room : live) {
      if (room.createdAt().isBefore(graceStart)) {
        room(tally, "invariant", room.roomId(), () -> keepInvariant(room.roomId(), now, tally));
      }
    }
  }

  /** 상태 조회 설정 크기로 나눠 읽는다 — 행이 없는 방은 결과에 없다. */
  private Map<String, String> statuses(List<String> roomIds) {
    Map<String, String> statuses = new HashMap<>();
    int batch = settings.statusBatch();
    for (int from = 0; from < roomIds.size(); from += batch) {
      List<String> slice =
          new ArrayList<>(roomIds.subList(from, Math.min(from + batch, roomIds.size())));
      for (RoomStatusResult status : rooms.findStatuses(slice)) {
        statuses.put(status.roomId(), status.status());
      }
    }
    return statuses;
  }

  /** 끝난 방·행 없는 방 — 그 방 하나를 다시 읽어 여전히 열린 방이 아닐 때만 지운다. */
  private void purgeIfStillGone(String roomId, Tally tally) {
    boolean live =
        rooms.findStatuses(List.of(roomId)).stream().anyMatch(s -> LIVE.equals(s.status()));
    if (live) {
      log.debug("presence reconcile purge skipped — room is live again roomId={}", roomId);
      return;
    }
    if (repository.purgeRoom(roomId) == PurgeResult.PURGED) {
      tally.purged++;
    } else {
      log.debug("presence reconcile purge skipped — room state remains roomId={}", roomId);
    }
  }

  /**
   * 열린 방 하나 — 주인 없는 쌍(확장 연결, 채팅 전용 연결 차례)을 먼저 지우고 타이머를 건 뒤 로비 시청자 수를 두 집계를 합친 접속 조회 값으로 맞춘다. 방 상태가
   * 없으면 건너뛴다.
   */
  private void keepInvariant(String roomId, Instant now, Tally tally) {
    OrphanResult orphans = repository.removeOrphanConns(roomId, now);
    int removed = orphans.removed() + repository.removeOrphanWebConns(roomId, now).removed();
    if (removed > 0) {
      tally.orphanCleaned++;
      presenceMetrics.orphanCleaned(removed);
      log.atInfo()
          .setMessage("presence.orphan")
          .addKeyValue("roomId", roomId)
          .addKeyValue("pairs", removed)
          .log();
    }
    presenceMetrics.graceStarted(false, orphans.graceStarted() ? 1 : 0);
    EnsureResult ensured = repository.ensureTimers(roomId, now);
    if (ensured.roomAbsent()) {
      return;
    }
    if (ensured.emptyStarted()) {
      tally.emptyArmed++;
      // 곧 끝남이 참여자 변화분으로도 나가게 확인 발행을 예약한다 — 이 경로는 연결 변화 없이 원소를 건다.
      repository.reserveViewerCount(roomId, now);
    }
    if (ensured.graceStarted()) {
      tally.graceArmed++;
      presenceMetrics.graceStarted(false, 1);
    }
    lobby.update(roomId, repository.viewerCount(roomId));
    tally.lobbySynced++;
  }

  /** 단계 하나 — 실패하면 ERROR를 남기고 null을 돌려준다(회차는 실패로 쳐 잠금을 푼다). */
  private <T> T stage(Tally tally, String stage, Supplier<T> work) {
    try {
      return work.get();
    } catch (RuntimeException e) {
      tally.failedStages++;
      log.error("presence reconcile stage failed — retrying next round stage={}", stage, e);
      return null;
    }
  }

  /** 방 하나 — 실패하면 그 방만 ERROR로 남기고 다음 방으로 간다. */
  private void room(Tally tally, String stage, String roomId, Runnable work) {
    try {
      work.run();
    } catch (RuntimeException e) {
      tally.failedRooms++;
      log.error("presence reconcile room failed stage={} roomId={}", stage, roomId, e);
    }
  }

  /** 주기 작업 — 무엇이 새든 스케줄러가 뒤 회차를 조용히 멈추지 않게 여기서 잡아 남긴다. */
  private void reconcileSafely() {
    try {
      reconcileOnce();
    } catch (Throwable e) {
      log.error("presence reconcile failed — retrying next round", e);
      if (e instanceof VirtualMachineError fatal) {
        throw fatal;
      }
    }
  }

  @Override
  public void start() {
    running = true;
    if (!settings.enabled()) {
      return;
    }
    ScheduledExecutorService created =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name(THREAD_NAME).daemon().factory());
    created.scheduleWithFixedDelay(
        this::reconcileSafely,
        settings.initialDelay().toMillis(),
        settings.interval().toMillis(),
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
    return PresenceLifecycle.PHASE;
  }

  /** 한 회차에 한 일의 수 — 방 단위. */
  private static final class Tally {
    private int purged;
    private int orphanCleaned;
    private int emptyArmed;
    private int graceArmed;
    private int lobbySynced;
    private int failedStages;
    private int failedRooms;
  }
}
