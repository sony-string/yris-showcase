package com.yris.cowatch.tierlist.service;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 티어표 주기 실행 — 반영(5초)·정리(60초)·보는 사람 수(10초). 공용 스케줄러에 올리지 않고 이 빈이 가진 스레드 둘에서 돌린다(공용 스케줄러 자리는 실시간 브로커의
 * 하트비트가 쓴다).
 *
 * <p>웹 서버가 멈춘 뒤 멈춘다 — 그 뒤 들어올 이동이 없으므로 마지막 반영 한 번이 남은 {@code dirty}를 RDS에 쓴다. Redis·DB 연결은 그 뒤 빈
 * 소멸에서 닫힌다. 통합 테스트는 주기 실행을 끄고 회차를 직접 부른다.
 */
@Slf4j
@Component
public class TierScheduler implements SmartLifecycle {

  /** 끄는 단계 — 웹 서버 정지 뒤. */
  static final int PHASE = WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE - 1024;

  /** 멈출 때 진행 중 회차가 끝나기를 기다리는 한도. */
  static final Duration STOP_GRACE = Duration.ofSeconds(2);

  private final TierFlusher flusher;
  private final TierSweeper sweeper;
  private final TierViewerCounter viewers;
  private final TierProperties properties;

  private volatile ScheduledExecutorService scheduler;
  private volatile boolean running;

  TierScheduler(
      TierFlusher flusher,
      TierSweeper sweeper,
      TierViewerCounter viewers,
      TierProperties properties) {
    this.flusher = flusher;
    this.sweeper = sweeper;
    this.viewers = viewers;
    this.properties = properties;
  }

  @Override
  public void start() {
    running = true;
    if (!properties.scheduling().enabled()) {
      return;
    }
    ScheduledExecutorService created =
        Executors.newScheduledThreadPool(
            2, Thread.ofPlatform().name("tier-scheduler-", 0).daemon().factory());
    every(created, properties.flush().interval(), "flush", flusher::flushOnce);
    every(created, properties.sweep().interval(), "sweep", sweeper::sweepOnce);
    every(created, properties.viewers().interval(), "viewers", viewers::refreshOnce);
    scheduler = created;
  }

  private static void every(
      ScheduledExecutorService executor, Duration interval, String name, Runnable task) {
    executor.scheduleWithFixedDelay(
        () -> {
          try {
            task.run();
          } catch (RuntimeException e) {
            log.warn("tier {} round failed — retrying next round cause={}", name, e.toString());
          }
        },
        interval.toMillis(),
        interval.toMillis(),
        TimeUnit.MILLISECONDS);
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
    try {
      flusher.flushOnce();
    } catch (RuntimeException e) {
      log.warn("tier final flush failed — last moves stay in Redis cause={}", e.toString());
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
