package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.realtime.LocalSessionRegistry.Connection;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Pair;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAudit;
import com.yris.cowatch.common.room.RoomAuditResult;
import com.yris.cowatch.common.room.RoomAuditStatus;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 로컬 세션 감사 — 로컬 (연결, 방) 쌍을 방별로 방 상태·강퇴 표시·참여 기록과 대조해 끝난 방·강퇴·비참여 구독을 거둔다. 제어 명령을 놓친 서버의 안전망이다.
 *
 * <p>전용 단일 스레드({@code realtime-audit})의 고정 지연 주기라 겹쳐 돌지 않는다. {@link #runNow()}(브리지 재연결 뒤)는 같은 스레드에
 * 한 번 더 예약하고, 이미 예약돼 있으면 합친다. 방마다 대조를 한 번 부르고, 저장소 오류가 난 방만 다음 주기로 넘긴다.
 *
 * <p>감사는 종료 사유를 알 수 없어 이 경로의 {@code room.ended}는 사유가 null이다.
 */
@Slf4j
@Component
public class LocalSessionAudit implements SmartLifecycle {

  private final LocalSessionRegistry registry;
  private final RoomAudit audit;
  private final RoomAccess rooms;
  private final RoomDetacher detacher;
  private final RoomNotices notices;
  private final RealtimeMetrics metrics;
  private final RealtimeProperties properties;
  private final AtomicBoolean extraQueued = new AtomicBoolean();
  private volatile ScheduledExecutorService executor;

  public LocalSessionAudit(
      LocalSessionRegistry registry,
      RoomAudit audit,
      RoomAccess rooms,
      RoomDetacher detacher,
      RoomNotices notices,
      RealtimeMetrics metrics,
      RealtimeProperties properties) {
    this.registry = registry;
    this.audit = audit;
    this.rooms = rooms;
    this.detacher = detacher;
    this.notices = notices;
    this.metrics = metrics;
    this.properties = properties;
  }

  /** 한 번 더 돈다 — 이미 예약돼 있으면 합친다. */
  public void runNow() {
    ScheduledExecutorService current = executor;
    if (current == null || !extraQueued.compareAndSet(false, true)) {
      return;
    }
    try {
      current.execute(
          () -> {
            extraQueued.set(false);
            runSafely();
          });
    } catch (RejectedExecutionException e) {
      extraQueued.set(false);
    }
  }

  private void runSafely() {
    try {
      runOnce();
    } catch (RuntimeException e) {
      log.warn("local session audit round failed cause={}", e.getClass().getName());
    }
  }

  /** 한 주기. */
  void runOnce() {
    Map<String, Map<UUID, List<String>>> byRoom = new LinkedHashMap<>();
    for (Pair pair : registry.pairs()) {
      byRoom
          .computeIfAbsent(pair.roomId(), r -> new LinkedHashMap<>())
          .computeIfAbsent(pair.userId(), u -> new java.util.ArrayList<>())
          .add(pair.connectionId());
    }
    byRoom.forEach(this::auditRoom);
  }

  private void auditRoom(String roomId, Map<UUID, List<String>> users) {
    try {
      RoomAuditResult result = audit.check(roomId, new HashSet<>(users.keySet()));
      if (result.status() == RoomAuditStatus.ABSENT) {
        Optional<RoomSnapshot> snapshot = rooms.find(roomId);
        if (snapshot.isEmpty() || snapshot.get().status() == RoomStatus.ENDED) {
          detachAll(roomId, users);
          return;
        }
        result = audit.check(roomId, new HashSet<>(users.keySet()));
      }
      switch (result.status()) {
        case ENDED -> detachAll(roomId, users);
        case LIVE -> detachMisplaced(roomId, users, result);
        default -> {
          // 다시 봐도 방 상태가 없다 — 다음 주기에 본다.
        }
      }
    } catch (RuntimeException e) {
      metrics.auditFailed();
      log.warn("local session audit failed roomId={}", roomId);
    }
  }

  private void detachAll(String roomId, Map<UUID, List<String>> users) {
    users.values().stream()
        .flatMap(List::stream)
        .forEach(
            connectionId ->
                detach(
                    connectionId,
                    roomId,
                    "ended",
                    (sessionId, removed) -> notices.roomEndedWithoutReason(sessionId, roomId)));
  }

  private void detachMisplaced(
      String roomId, Map<UUID, List<String>> users, RoomAuditResult result) {
    Set<UUID> kicked = result.kicked();
    Set<UUID> nonMembers = result.nonMembers();
    users.forEach(
        (userId, connectionIds) -> {
          if (kicked.contains(userId)) {
            connectionIds.forEach(
                connectionId ->
                    detach(
                        connectionId,
                        roomId,
                        "kicked",
                        (sessionId, removed) -> notices.youWereKicked(sessionId, roomId)));
          } else if (nonMembers.contains(userId)) {
            connectionIds.forEach(
                connectionId ->
                    detach(
                        connectionId,
                        roomId,
                        "not-a-member",
                        (sessionId, removed) ->
                            notices.error(
                                sessionId,
                                RoomErrorCode.NOT_A_MEMBER,
                                Destinations.roomTopic(roomId),
                                null)));
          }
        });
  }

  private void detach(
      String connectionId, String roomId, String reason, RoomDetacher.Notice notice) {
    Connection connection = registry.connection(connectionId).orElse(null);
    if (connection != null && detacher.detach(connection, roomId, notice)) {
      metrics.auditDetached(reason);
    }
  }

  @Override
  public void start() {
    ScheduledExecutorService scheduler =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("realtime-audit").daemon().factory());
    long period = properties.audit().period().toNanos();
    scheduler.scheduleWithFixedDelay(this::runSafely, period, period, TimeUnit.NANOSECONDS);
    executor = scheduler;
  }

  @Override
  public void stop() {
    ScheduledExecutorService current = executor;
    executor = null;
    extraQueued.set(false);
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
    return RealtimeLifecycle.EXECUTORS;
  }
}
