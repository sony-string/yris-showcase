package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.AnnounceResult;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 방장 변경 방송 — {@link HostChanged}를 받아 전용 실행기(스레드 하나)에서 새 방장 닉네임을 풀고, 방장 알림 선점 스크립트가 알리라고 할 때만 방 토픽에
 * {@code room.host-changed}를 한 번 낸다.
 *
 * <ul>
 *   <li>사건을 낸 스레드(스윕·방장 교체 요청)는 닉네임 조회에 묶이지 않는다. 한 서버 안의 사건은 받은 순서로 처리한다
 *   <li>같은 방장 버전은 두 번 알리지 않는다 — 이미 알렸거나 더 새 방장이 반영됐거나 방이 끝났으면 내지 않는다
 *   <li>닉네임을 못 풀면 두 닉네임 칸을 비운 채 낸다. 선점 스크립트가 실패하면 내지 않는다 — 목록 변화분의 확인 발행이 2초 안에 지금 방장을 싣는다
 *   <li>발행 실패·대기열 가득·멈춘 동안의 사건은 지표와 WARN만 남기고 다시 시도하지 않는다 — 재구독 스냅샷이 지금 방장을 준다
 * </ul>
 *
 * <p>실행기는 빈이 아니고 수명 단계에서 만들고 닫는다(멈춘 뒤 다시 켤 수 있다). 멈출 때 대기분은 버린다. 단계는 접속 상태 정지와 같은 값이라 Redis 연결이 닫히기
 * 전에 멈춘다. 대체 프로파일에서도 같은 빈이다.
 */
@Slf4j
@Component
public class HostChangeBroadcastListener implements SmartLifecycle {

  static final String EVENT_TYPE = "room.host-changed";

  private final DisplayNameResolver names;
  private final PresenceRedisRepository repository;
  private final RoomEventBus events;
  private final PresenceMetrics metrics;
  private final PresenceProperties properties;
  private final AtomicInteger pending = new AtomicInteger();
  private volatile ThreadPoolExecutor executor;

  public HostChangeBroadcastListener(
      DisplayNameResolver names,
      PresenceRedisRepository repository,
      RoomEventBus events,
      PresenceMetrics metrics,
      PresenceProperties properties) {
    this.names = names;
    this.repository = repository;
    this.events = events;
    this.metrics = metrics;
    this.properties = properties;
  }

  @EventListener
  void onHostChanged(HostChanged changed) {
    ThreadPoolExecutor current = executor;
    if (current == null) {
      rejected(changed, "stopped");
      return;
    }
    pending.incrementAndGet();
    try {
      current.execute(
          () -> {
            try {
              broadcast(changed);
            } finally {
              pending.decrementAndGet();
            }
          });
    } catch (RejectedExecutionException e) {
      pending.decrementAndGet();
      rejected(changed, "queue-full");
    }
  }

  private void rejected(HostChanged changed, String cause) {
    metrics.hostChangedBroadcast("rejected");
    log.atWarn()
        .setMessage("presence.host-changed")
        .addKeyValue("roomId", changed.roomId())
        .addKeyValue("hostVersion", changed.hostVersion())
        .addKeyValue("result", "rejected")
        .addKeyValue("cause", cause)
        .log();
  }

  private void broadcast(HostChanged changed) {
    DisplayName host = resolve(changed);
    AnnounceResult announce;
    try {
      announce = repository.hostAnnounce(changed.roomId(), changed.hostVersion());
    } catch (RuntimeException e) {
      failed(changed, "announce", e);
      return;
    }
    switch (announce) {
      case ANNOUNCE -> publish(changed, host);
      case DUPLICATE -> metrics.hostChangedBroadcast("duplicate");
      case STALE -> metrics.hostChangedBroadcast("stale");
      case ROOM_ABSENT -> metrics.hostChangedBroadcast("room-absent");
    }
  }

  private DisplayName resolve(HostChanged changed) {
    DisplayName unresolved = new DisplayName(changed.newHostId(), null, null);
    try {
      Map<UUID, DisplayName> resolved =
          names.resolve(changed.roomId(), Set.of(changed.newHostId()));
      return resolved.getOrDefault(changed.newHostId(), unresolved);
    } catch (RuntimeException e) {
      return unresolved;
    }
  }

  private void publish(HostChanged changed, DisplayName host) {
    try {
      events.publish(
          changed.roomId(),
          "room",
          EVENT_TYPE,
          new HostChangedPayload(host, changed.reason(), changed.hostVersion()));
      metrics.hostChangedBroadcast("sent");
    } catch (RuntimeException e) {
      failed(changed, "publish", e);
    }
  }

  private void failed(HostChanged changed, String step, RuntimeException e) {
    metrics.hostChangedBroadcast("failed");
    log.atWarn()
        .setMessage("presence.host-changed")
        .addKeyValue("roomId", changed.roomId())
        .addKeyValue("hostVersion", changed.hostVersion())
        .addKeyValue("result", "failed")
        .addKeyValue("step", step)
        .addKeyValue("error", e.getClass().getName())
        .log();
  }

  /**
   * 대기·진행 중인 방송이 없어질 때까지 기다린다 — 실행기에 넣기 전에 세고 작업이 끝난 뒤에 빼므로 사이에 비어 보이는 틈이 없다.
   *
   * @return 제한 안에 비었으면 true
   */
  boolean awaitIdle(Duration limit) {
    long deadline = System.nanoTime() + limit.toNanos();
    while (pending.get() > 0) {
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

  @Override
  public void start() {
    executor =
        new ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(properties.hostBroadcast().queueCapacity()),
            Thread.ofPlatform().name("presence-host-broadcast").daemon().factory());
  }

  @Override
  public void stop() {
    ThreadPoolExecutor current = executor;
    executor = null;
    if (current != null) {
      pending.addAndGet(-current.shutdownNow().size());
    }
  }

  @Override
  public boolean isRunning() {
    return executor != null;
  }

  @Override
  public int getPhase() {
    return PresenceLifecycle.PHASE;
  }
}
