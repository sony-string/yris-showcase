package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.DeadInstanceResult;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 접속 상태 수명 — 발행·재구축 실행기와 스윕·생존 갱신 스케줄을 켜고 끈다. 멈춘 뒤 다시 켤 수 있다.
 *
 * <p>끄는 단계는 서버 간 브리지 뒤·웹 서버 정지 앞이다(나눠 닫기가 연결을 먼저 닫고 끊김 훅이 끝난 뒤). 순서:
 *
 * <ol>
 *   <li>정지 표시를 켠다 — 이후 추가는 거부된다
 *   <li>스윕·생존 갱신 스케줄을 취소하고 재구축 스레드를 인터럽트해 멈춘다
 *   <li>진행 중 틱과 이미 스크립트에 들어간 추가를 합쳐 최대 2초 기다린다
 *   <li>자기 쌍을 정지 시각을 끊김 시각으로 조각마다 지운다 — 최대 3초. 넘기거나 실패하면 멈춘다(남은 쌍은 다른 서버가 30초 뒤 정리한다)
 * </ol>
 *
 * <p>정리 뒤에 쓰인 쌍은 어느 서버의 스윕도 치우지 않으므로 정리를 맨 뒤에 둔다. 발행 대기열은 버린다(예약이 다른 서버 스윕으로 잇는다). 대기를 넘겨 정리 뒤에 끝난
 * 추가의 쌍은 1분 대조의 주인 없는 쌍 정리가 거둔다.
 */
@Component
public class PresenceLifecycle implements SmartLifecycle {

  /** 끄는 단계 — 서버 간 브리지(2147481983) 뒤, 웹 서버 정지(2147481599) 앞. */
  public static final int PHASE = 2147481855;

  static final Duration IN_FLIGHT_WAIT = Duration.ofSeconds(2);
  static final Duration CLEANUP_LIMIT = Duration.ofSeconds(3);

  private final PresenceService service;
  private final TimerSweeper sweeper;
  private final InstanceHeartbeat heartbeat;
  private final PresenceRebuilder rebuilder;
  private final ViewerCountPublisher publisher;
  private final PresenceRedisRepository repository;
  private final LocalSessionRegistry registry;
  private final PresenceMetrics metrics;
  private final PresenceProperties properties;
  private final Clock clock;
  private volatile boolean running;

  public PresenceLifecycle(
      PresenceService service,
      TimerSweeper sweeper,
      InstanceHeartbeat heartbeat,
      PresenceRebuilder rebuilder,
      ViewerCountPublisher publisher,
      PresenceRedisRepository repository,
      LocalSessionRegistry registry,
      PresenceMetrics metrics,
      PresenceProperties properties,
      Clock clock) {
    this.service = service;
    this.sweeper = sweeper;
    this.heartbeat = heartbeat;
    this.rebuilder = rebuilder;
    this.publisher = publisher;
    this.repository = repository;
    this.registry = registry;
    this.metrics = metrics;
    this.properties = properties;
    this.clock = clock;
  }

  @Override
  public void start() {
    service.resume();
    publisher.start();
    rebuilder.start();
    if (properties.scheduling().enabled()) {
      sweeper.startSchedule();
      heartbeat.startSchedule();
    }
    running = true;
  }

  @Override
  public void stop() {
    Instant stoppedAt = clock.instant();
    service.markStopping();
    sweeper.stopSchedule();
    heartbeat.stopSchedule();
    rebuilder.stop();
    long deadline = System.nanoTime() + IN_FLIGHT_WAIT.toNanos();
    sweeper.awaitTickDone(IN_FLIGHT_WAIT);
    service.awaitAddsDone(Duration.ofNanos(Math.max(0, deadline - System.nanoTime())));
    publisher.stop();
    cleanOwnPairs(stoppedAt);
    running = false;
  }

  private void cleanOwnPairs(Instant stoppedAt) {
    long deadline = System.nanoTime() + CLEANUP_LIMIT.toNanos();
    try {
      DeadInstanceResult result;
      do {
        result = repository.cleanOwnInstance(registry.instanceId(), stoppedAt);
        metrics.graceStarted(false, result.gracesStarted());
      } while (result.outcome() == DeadInstanceResult.Outcome.PARTIAL
          && System.nanoTime() < deadline);
    } catch (RuntimeException e) {
      // 생존 원소와 남은 쌍은 다른 서버가 30초 뒤 정리한다.
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return PHASE;
  }
}
