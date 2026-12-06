package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.HeartbeatResult;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import java.time.Clock;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * 서버 생존 갱신 — 5초마다 전용 스레드(고정 간격 — 스윕이 처리기에 묶여도 밀리지 않는다)에서 생존 점수를 쓴다. 로그를 남기지 않는다.
 *
 * <p>점수가 없었거나 재구축 기준보다 오래됐으면({@code MISSING}) 전체 재구축을 요청하고, 아니면 지난 재구축에서 실패한 방만 다시 한다. 첫 갱신은 빈 초기화
 * 때(웹 서버 시작 전) 한 번 한다 — 실패해도 기동은 계속한다. 테스트는 스케줄을 끄고 {@link #beatOnce()}를 직접 부른다.
 */
@Slf4j
@Component
public class InstanceHeartbeat implements InitializingBean {

  private final PresenceRedisRepository repository;
  private final LocalSessionRegistry registry;
  private final PresenceRebuilder rebuilder;
  private final PresenceProperties properties;
  private final Clock clock;
  private volatile ScheduledExecutorService scheduler;

  public InstanceHeartbeat(
      PresenceRedisRepository repository,
      LocalSessionRegistry registry,
      PresenceRebuilder rebuilder,
      PresenceProperties properties,
      Clock clock) {
    this.repository = repository;
    this.registry = registry;
    this.rebuilder = rebuilder;
    this.properties = properties;
    this.clock = clock;
  }

  /** 기동 첫 갱신 — 아직 받은 연결이 없어 재구축할 것도 없다. */
  @Override
  public void afterPropertiesSet() {
    try {
      repository.heartbeat(registry.instanceId(), clock.instant());
    } catch (RuntimeException e) {
      log.atWarn()
          .setMessage("presence.heartbeat")
          .addKeyValue("state", "first-beat-failed")
          .addKeyValue("error", e.getClass().getName())
          .log();
    }
  }

  /** 생존 갱신 한 번. */
  public void beatOnce() {
    if (repository.heartbeat(registry.instanceId(), clock.instant()) == HeartbeatResult.MISSING) {
      rebuilder.requestRebuild();
    } else {
      rebuilder.retryFailedRooms();
    }
  }

  private void beatSafely() {
    try {
      beatOnce();
    } catch (RuntimeException e) {
      // 주기 작업이 서지 않게 삼킨다 — 다음 갱신이 다시 한다.
    }
  }

  /** 생존 갱신 스케줄을 건다(고정 간격). */
  void startSchedule() {
    ScheduledExecutorService created =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("presence-heartbeat").daemon().factory());
    long interval = properties.heartbeat().interval().toMillis();
    created.scheduleAtFixedRate(this::beatSafely, interval, interval, TimeUnit.MILLISECONDS);
    scheduler = created;
  }

  /** 생존 갱신 스케줄을 취소한다. */
  void stopSchedule() {
    ScheduledExecutorService current = scheduler;
    scheduler = null;
    if (current != null) {
      current.shutdownNow();
    }
  }
}
