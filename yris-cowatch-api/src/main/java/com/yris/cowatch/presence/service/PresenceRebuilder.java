package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Pair;
import com.yris.cowatch.common.realtime.SessionLifecycleStoppedException;
import com.yris.cowatch.common.realtime.TransientFailures;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.presence.repository.InstancePair;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 재구축·재동기화 — 로컬 세션 표로 이 서버의 접속 상태를 Redis에 다시 쓴다. 단일 전용 스레드에서 돌고, 대기 중인 같은 요청은 합친다.
 *
 * <ul>
 *   <li>재구축(생존 갱신이 {@code MISSING}): 로컬 표의 방마다 방 찾기(비었던 Redis의 방을 되살린다), 열린 방이면 쌍마다 추가(재확인 포함)·타이머
 *       확인·발행 요청. 방 찾기나 쓰기가 실패한 방은 다음 생존 갱신 때 그 방만 다시 한다. 끝난 방은 건너뛴다
 *   <li>재동기화(재시도 목록이 넘침): 자기 색인(확장·채팅 전용을 합침)과 로컬 표의 차이만 맞춘다 — Redis에만 있는 쌍은 빼고 로컬에만 있는 쌍은 더한다. 연결
 *       종류는 바뀌지 않아 (방, 연결)만 견준다. 양쪽에 있는 쌍과 생존 원소는 건드리지 않는다. 순간 장애면 멈추고 다음 틱에 다시 한다
 * </ul>
 *
 * <p>실행기는 빈이 아니다 — 접속 상태 수명 빈이 {@link #start()}·{@link #stop()}을 부른다. 멈출 때 스레드를 인터럽트한다.
 */
@Slf4j
@Component
public class PresenceRebuilder {

  private final PresenceService service;
  private final PresenceRedisRepository repository;
  private final LocalSessionRegistry registry;
  private final RoomAccess rooms;
  private final ViewerCountPublisher publisher;
  private final PresenceMetrics metrics;
  private final Clock clock;
  private final Set<String> failedRooms = ConcurrentHashMap.newKeySet();
  private final AtomicBoolean fullRebuild = new AtomicBoolean();
  private final AtomicBoolean rebuildQueued = new AtomicBoolean();
  private final AtomicBoolean resyncQueued = new AtomicBoolean();
  private final AtomicBoolean busy = new AtomicBoolean();
  private volatile ThreadPoolExecutor executor;

  public PresenceRebuilder(
      PresenceService service,
      PresenceRedisRepository repository,
      LocalSessionRegistry registry,
      RoomAccess rooms,
      ViewerCountPublisher publisher,
      PresenceMetrics metrics,
      Clock clock) {
    this.service = service;
    this.repository = repository;
    this.registry = registry;
    this.rooms = rooms;
    this.publisher = publisher;
    this.metrics = metrics;
    this.clock = clock;
  }

  /** 전체 재구축을 요청한다 — 대기 중이면 합친다. */
  void requestRebuild() {
    fullRebuild.set(true);
    submitRebuild();
  }

  /** 지난 재구축에서 실패한 방이 있으면 그 방만 다시 한다. */
  void retryFailedRooms() {
    if (!failedRooms.isEmpty()) {
      submitRebuild();
    }
  }

  /** 재동기화를 요청한다 — 재구축 스레드가 비어 있을 때만 제출한다. */
  void requestResync() {
    ThreadPoolExecutor current = executor;
    if (current == null || busy.get() || rebuildQueued.get()) {
      return;
    }
    if (resyncQueued.compareAndSet(false, true)) {
      submit(current, resyncQueued, this::runResync);
    }
  }

  /**
   * @return 재구축 스레드가 비어 있고 대기도 없는지 — 대기 표시를 내리기 전에 진행 표시를 올리므로 둘 사이에 비어 보이는 틈이 없다
   */
  boolean idle() {
    return !busy.get() && !rebuildQueued.get() && !resyncQueued.get();
  }

  private void submitRebuild() {
    ThreadPoolExecutor current = executor;
    if (current != null && rebuildQueued.compareAndSet(false, true)) {
      submit(current, rebuildQueued, this::runRebuild);
    }
  }

  private static void submit(ThreadPoolExecutor pool, AtomicBoolean queued, Runnable task) {
    try {
      pool.execute(task);
    } catch (RejectedExecutionException e) {
      queued.set(false);
    }
  }

  private void runRebuild() {
    busy.set(true);
    rebuildQueued.set(false);
    try {
      rebuild(fullRebuild.getAndSet(false));
    } catch (SessionLifecycleStoppedException e) {
      // 종료 중 — 남은 방은 다른 서버가 30초 뒤 정리한다.
    } finally {
      busy.set(false);
    }
  }

  private void rebuild(boolean full) {
    long started = System.nanoTime();
    Map<String, List<Pair>> byRoom = new LinkedHashMap<>();
    for (Pair pair : registry.pairs()) {
      byRoom.computeIfAbsent(pair.roomId(), r -> new ArrayList<>()).add(pair);
    }
    Set<String> targets = new HashSet<>(failedRooms);
    if (full) {
      targets.addAll(byRoom.keySet());
    }
    int rebuiltRooms = 0;
    int rebuiltPairs = 0;
    for (String roomId : targets) {
      if (Thread.currentThread().isInterrupted() || service.stopping()) {
        return;
      }
      Optional<RoomSnapshot> room;
      try {
        room = rooms.find(roomId);
      } catch (RuntimeException e) {
        failedRooms.add(roomId);
        continue;
      }
      failedRooms.remove(roomId);
      if (room.isEmpty() || room.get().status() == RoomStatus.ENDED) {
        continue;
      }
      List<Pair> pairs = byRoom.getOrDefault(roomId, List.of());
      try {
        for (Pair pair : pairs) {
          service.addPair(roomId, pair.connectionId(), pair.userId());
        }
        metrics.graceStarted(
            false, repository.ensureTimers(roomId, clock.instant()).graceStarted() ? 1 : 0);
        publisher.request(roomId);
      } catch (SessionLifecycleStoppedException e) {
        throw e;
      } catch (RuntimeException e) {
        failedRooms.add(roomId);
        continue;
      }
      rebuiltRooms++;
      rebuiltPairs += pairs.size();
    }
    if (full) {
      metrics.rebuild("missing");
      logRebuild("missing", rebuiltRooms, rebuiltPairs, started);
    }
  }

  private void runResync() {
    busy.set(true);
    resyncQueued.set(false);
    try {
      resync();
    } catch (SessionLifecycleStoppedException e) {
      // 종료 중 — 재동기화 대기는 남겨 둔다.
    } finally {
      busy.set(false);
    }
  }

  private void resync() {
    long started = System.nanoTime();
    long mark = service.resyncMark();
    Set<InstancePair> redisPairs;
    try {
      redisPairs = new HashSet<>(repository.instancePairs(registry.instanceId()));
      redisPairs.addAll(repository.instanceWebPairs(registry.instanceId()));
    } catch (RuntimeException e) {
      return;
    }
    Set<InstancePair> localPairs = new HashSet<>();
    for (Pair pair : registry.pairs()) {
      localPairs.add(new InstancePair(pair.roomId(), pair.connectionId()));
    }
    List<InstancePair> differing = new ArrayList<>();
    for (InstancePair pair : redisPairs) {
      if (!localPairs.contains(pair)) {
        differing.add(pair);
      }
    }
    for (InstancePair pair : localPairs) {
      if (!redisPairs.contains(pair)) {
        differing.add(pair);
      }
    }
    Set<String> touchedRooms = new HashSet<>();
    for (InstancePair pair : differing) {
      if (Thread.currentThread().isInterrupted()) {
        return;
      }
      try {
        service.reconcile(pair.roomId(), pair.connectionId());
        touchedRooms.add(pair.roomId());
      } catch (SessionLifecycleStoppedException e) {
        throw e;
      } catch (RuntimeException e) {
        if (TransientFailures.isTransient(e)) {
          return;
        }
        log.atError()
            .setMessage("presence.hook.error")
            .addKeyValue("op", "resync")
            .addKeyValue("roomId", pair.roomId())
            .addKeyValue("error", e.getClass().getName())
            .log();
      }
    }
    service.resyncDone(mark);
    metrics.rebuild("resync");
    logRebuild("resync", touchedRooms.size(), differing.size(), started);
  }

  private static void logRebuild(String trigger, int rooms, int pairs, long startedNanos) {
    log.atInfo()
        .setMessage("presence.rebuild")
        .addKeyValue("trigger", trigger)
        .addKeyValue("rooms", rooms)
        .addKeyValue("pairs", pairs)
        .addKeyValue("ms", Duration.ofNanos(System.nanoTime() - startedNanos).toMillis())
        .log();
  }

  /** 재구축 스레드를 만든다. */
  void start() {
    executor =
        new ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(),
            Thread.ofPlatform().name("presence-rebuild").daemon().factory());
  }

  /** 재구축 스레드를 인터럽트해 멈춘다. */
  void stop() {
    ThreadPoolExecutor current = executor;
    executor = null;
    if (current != null) {
      current.shutdownNow();
    }
    rebuildQueued.set(false);
    resyncQueued.set(false);
  }
}
