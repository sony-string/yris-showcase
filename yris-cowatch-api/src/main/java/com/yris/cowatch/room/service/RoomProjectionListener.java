package com.yris.cowatch.room.service;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.syncstate.EpisodeChanged;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 로비 요약 투영 — 방장이 바뀌거나 회차가 바뀌었다는 서버 안 사건을 받아 로비 요약의 방장·지금 회차를 정본에 맞춘다.
 *
 * <p>사건이 실어 온 값은 쓰지 않고 정본을 다시 읽는다 — 방장은 방 상태 hash(스크립트 안에서 읽는다), 회차는 동기화 상태의 지금 값. 그래서 옛 사건이 늦게
 * 도착해도 되돌아가지 않는다. 요약이 없는 방·방 상태가 없는 방·동기화 상태가 비어 있는 방은 쓰지 않는다.
 *
 * <p>발행 스레드를 붙잡지 않도록 이 빈이 가진 스레드 하나에 넘긴다 — 한 스레드가 차례로 처리하므로 회차는 매번 최신 값을 읽는다. 실행기는 스프링 빈으로 두지
 * 않는다(실행기 빈이 생기면 Boot 기본 작업 실행기가 물러난다). 대기열이 넘치거나 처리가 실패하면 WARN만 남긴다 — 방장은 대조 작업이 30초 안에 다시 맞추고,
 * 회차는 다음 회차 사건까지 옛 값이 보인다.
 */
@Slf4j
@Component
public class RoomProjectionListener implements SmartLifecycle {

  /** 웹 서버 정지 뒤, Redis 연결을 끄기 전 — 기록 반영과 같은 자리다. */
  static final int PHASE = WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE - 1024;

  static final int QUEUE_CAPACITY = 1_000;

  /** 멈출 때 대기열의 남은 투영을 기다리는 한도. 못 끝낸 방장은 대조 작업이 맞춘다. */
  static final Duration DRAIN_GRACE = Duration.ofSeconds(2);

  private final RoomRedisRepository redis;
  private final SyncStateProvider syncStates;
  private volatile ThreadPoolExecutor executor;

  public RoomProjectionListener(RoomRedisRepository redis, SyncStateProvider syncStates) {
    this.redis = redis;
    this.syncStates = syncStates;
  }

  @EventListener
  public void onHostChanged(HostChanged event) {
    String roomId = event.roomId();
    submit("host", roomId, () -> redis.patchSummaryHost(roomId));
  }

  @EventListener
  public void onEpisodeChanged(EpisodeChanged event) {
    String roomId = event.roomId();
    submit(
        "episode",
        roomId,
        () ->
            syncStates
                .current(roomId)
                .map(SyncState::episode)
                .ifPresent(episode -> redis.patchSummaryEpisode(roomId, episode)));
  }

  private void submit(String kind, String roomId, Runnable projection) {
    ThreadPoolExecutor current = executor;
    if (current == null) {
      log.warn("lobby projection dropped — not running kind={} roomId={}", kind, roomId);
      return;
    }
    try {
      current.execute(() -> project(kind, roomId, projection));
    } catch (RejectedExecutionException e) {
      log.warn("lobby projection dropped — queue full kind={} roomId={}", kind, roomId);
    }
  }

  private static void project(String kind, String roomId, Runnable projection) {
    try {
      projection.run();
    } catch (RuntimeException e) {
      log.warn("lobby projection failed kind={} roomId={} cause={}", kind, roomId, e.toString());
    }
  }

  @Override
  public void start() {
    executor =
        new ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(QUEUE_CAPACITY),
            Thread.ofPlatform().name("lobby-projection").daemon().factory(),
            new ThreadPoolExecutor.AbortPolicy());
  }

  @Override
  public void stop() {
    ThreadPoolExecutor current = executor;
    executor = null;
    if (current == null) {
      return;
    }
    current.shutdown();
    try {
      if (!current.awaitTermination(DRAIN_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
        current.shutdownNow();
      }
    } catch (InterruptedException e) {
      current.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public boolean isRunning() {
    return executor != null;
  }

  @Override
  public int getPhase() {
    return PHASE;
  }
}
