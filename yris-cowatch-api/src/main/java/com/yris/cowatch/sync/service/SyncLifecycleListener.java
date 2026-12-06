package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.sync.repository.SyncReadResult;
import com.yris.cowatch.sync.repository.SyncRedisRepository;
import com.yris.cowatch.sync.repository.SyncScriptCode;
import com.yris.cowatch.sync.repository.SyncScriptResult;
import com.yris.cowatch.sync.service.SyncScriptRunner.Restore;
import com.yris.cowatch.sync.service.SyncScriptRunner.Verdict;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 방 수명 사건 셋(SPEC §2·ARCH §5.4).
 *
 * <ul>
 *   <li>{@link RoomCreated}: 발행 스레드에서 사건 스냅샷으로 초기 상태를 만든다. 실패는 WARN과 지표만 — 상태는 조회·보고·스윕이 다시 만든다
 *   <li>{@link HostChanged}: 전용 실행기({@code sync-host-changed}, 스레드 하나)에서 사건 방장 버전이 A의 지금 값이고 마지막 보고
 *       버전보다 클 때만 「방장 신호 없음」·새 방장 버전·순번 비움·교체 직후 간격으로 바꾸고 {@code cause} {@code host-changed}로 한 번
 *       방송한다(LD-14). 같은 사건이 다시 오거나 새 방장 보고가 먼저 들어갔으면 아무것도 바꾸지 않는다(스크립트의 버전 비교)
 *   <li>{@link RoomEnded}: 같은 실행기에 넘기고 바로 돌아온다. 실행기가 동기화 상태와 그 방 예약을 지운다. 여러 번 받아도 결과가
 *       같다(room-close §3.5와 같은 자리)
 * </ul>
 *
 * <p>두 사건 모두 대기열이 넘치거나 멈춘 동안의 것은 버리고(WARN·지표), 처리 실패는 다시 시도하지 않는다. 버린 방 끝의 남은 동기화 키는 다음 침묵 처리의
 * {@code sync-op}이 방 상태 없음으로 보고 지운다. 실행기는 빈이 아니고 수명 단계에서 만들고 닫는다(멈춘 뒤 다시 켤 수 있다). 멈출 때 대기분은 버린다.
 */
@Slf4j(topic = "com.yris.cowatch.sync")
@Component
public class SyncLifecycleListener implements SmartLifecycle {

  static final String THREAD_NAME = "sync-host-changed";
  static final String HOST_CHANGED = "host-changed";
  static final String ROOM_ENDED = "room-ended";
  static final String ROOM_CREATED = "room-created";

  private final SyncInitializer initializer;
  private final SyncRedisRepository repository;
  private final SyncScriptRunner scripts;
  private final SyncBroadcaster broadcaster;
  private final SyncMetrics metrics;
  private final SyncProperties properties;
  private volatile ThreadPoolExecutor executor;

  SyncLifecycleListener(
      SyncInitializer initializer,
      SyncRedisRepository repository,
      SyncScriptRunner scripts,
      SyncBroadcaster broadcaster,
      SyncMetrics metrics,
      SyncProperties properties) {
    this.initializer = initializer;
    this.repository = repository;
    this.scripts = scripts;
    this.broadcaster = broadcaster;
    this.metrics = metrics;
    this.properties = properties;
  }

  @EventListener
  void onRoomCreated(RoomCreated created) {
    String roomId = created.room().roomId();
    try {
      initializer.initFrom(created.room(), ROOM_CREATED);
    } catch (RuntimeException e) {
      initializer.failed(ROOM_CREATED);
      warn(roomId, ROOM_CREATED, e);
    }
  }

  @EventListener
  void onHostChanged(HostChanged changed) {
    submit(changed.roomId(), HOST_CHANGED, () -> hostChanged(changed));
  }

  @EventListener
  void onRoomEnded(RoomEnded ended) {
    submit(ended.roomId(), ROOM_ENDED, () -> roomEnded(ended));
  }

  /** 실행기에 넘긴다 — 멈췄거나 대기열이 넘치면 버리고 WARN·지표. */
  private void submit(String roomId, String type, Runnable task) {
    ThreadPoolExecutor current = executor;
    if (current == null) {
      rejected(roomId, type, "stopped");
      return;
    }
    try {
      current.execute(task);
    } catch (RejectedExecutionException e) {
      rejected(roomId, type, "queue-full");
    }
  }

  /** 실행기에서 돈다. */
  void roomEnded(RoomEnded ended) {
    try {
      repository.cleanup(ended.roomId());
      metrics.event(ROOM_ENDED, "ok");
    } catch (RuntimeException e) {
      metrics.event(ROOM_ENDED, "error");
      warn(ended.roomId(), ROOM_ENDED, e);
    }
  }

  /** 실행기에서 돈다. */
  void hostChanged(HostChanged changed) {
    String roomId = changed.roomId();
    long hostVersion = changed.hostVersion();
    try {
      for (int attempt = 0; attempt < 2; attempt++) {
        SyncScriptResult result =
            scripts.op(
                scripts.hostChanged(roomId, hostVersion), reread -> landed(reread, hostVersion));
        switch (result.code()) {
          case OK -> {
            StoredSyncState state = scripts.parse(result.state());
            broadcaster.broadcast(roomId, state, result.nowMs(), HOST_CHANGED);
            broadcaster.changed(roomId, state, HOST_CHANGED, hostVersion, null, null);
            metrics.event(HOST_CHANGED, "ok");
            return;
          }
          case RESTORE_NEEDED -> {
            if (scripts.restore(roomId) == Restore.RETRY && attempt == 0) {
              continue;
            }
            metrics.event(HOST_CHANGED, "unchanged");
            return;
          }
          case ROOM_ENDED -> {
            scripts.cleanup(roomId);
            metrics.event(HOST_CHANGED, "unchanged");
            return;
          }
          default -> {
            // UNCHANGED · NO_STATE — 바꿀 것이 없다(상태가 없으면 다음 보고·조회가 만든다).
            metrics.event(HOST_CHANGED, "unchanged");
            return;
          }
        }
      }
    } catch (RuntimeException e) {
      metrics.event(HOST_CHANGED, "error");
      warn(roomId, HOST_CHANGED, e);
    }
  }

  /**
   * 교체의 모호한 결과 판정(SPEC §8) — 다시 읽은 {@code reportHostVersion}이 사건 값이고 {@code hostReporting}이 0이면 들어간
   * 것이다.
   */
  private static Optional<Verdict> landed(SyncReadResult reread, long hostVersion) {
    if (reread.code() == SyncScriptCode.OK
        && Long.toString(hostVersion).equals(reread.state().get("reportHostVersion"))
        && !"1".equals(reread.state().get("hostReporting"))) {
      return Optional.of(new Verdict(SyncScriptCode.OK, HOST_CHANGED));
    }
    return Optional.empty();
  }

  private void rejected(String roomId, String type, String cause) {
    metrics.event(type, "rejected");
    log.atWarn()
        .setMessage("sync." + type + ".rejected")
        .addKeyValue("roomId", roomId)
        .addKeyValue("op", type)
        .addKeyValue("error", cause)
        .log();
  }

  private static void warn(String roomId, String op, RuntimeException e) {
    log.atWarn()
        .setMessage("sync.unavailable")
        .addKeyValue("roomId", roomId)
        .addKeyValue("op", op)
        .addKeyValue("error", e.getClass().getName())
        .log();
  }

  @Override
  public void start() {
    executor =
        new ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(properties.hostChanged().queue()),
            Thread.ofPlatform().name(THREAD_NAME).daemon().factory(),
            new ThreadPoolExecutor.AbortPolicy());
  }

  @Override
  public void stop() {
    ThreadPoolExecutor current = executor;
    executor = null;
    if (current != null) {
      current.shutdownNow();
    }
  }

  @Override
  public boolean isRunning() {
    return executor != null;
  }

  @Override
  public int getPhase() {
    return SyncLifecycle.PHASE;
  }
}
