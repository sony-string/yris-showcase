package com.yris.cowatch.guest.service;

import com.yris.cowatch.guest.config.GuestPurgeProperties;
import com.yris.cowatch.guest.repository.GuestPurgeLockRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 비회원 정리 작업 — 주기마다 시도해 그날(UTC 날짜) 아직 끝나지 않았으면 실행 잠금을 잡은 한 대가 정리한다.
 *
 * <p>하루 한 번은 날짜별 완료 표지가 정한다 — 성공한 회차만 남긴다. 실행 잠금은 도는 동안만 쥐고 끝나면 푼다. 그래서 도중에 죽어도 실행 잠금의 짧은 수명이 지나면
 * 같은 날 다음 시도가 이어받는다. 실행 잠금을 잡은 뒤 완료 표지를 한 번 더 본다 — 앞 대가 막 끝내고 잠금을 푼 사이에 들어온 시도가 같은 날 두 번 돌지 않게.
 *
 * <p>공용 스케줄러에 올리지 않고 이 빈이 가진 스레드 하나에서 돌린다 — 실시간 연결의 브로커 스케줄러를 DB 일로 붙잡지 않게.
 */
@Slf4j
@Component
public class GuestPurgeJob implements SmartLifecycle {

  /** 멈출 때 도는 회차가 끝나기를 기다리는 한도. 못 끝낸 일은 다음 회차가 이어서 한다. */
  static final Duration STOP_GRACE = Duration.ofSeconds(2);

  private final GuestPurgeService purges;
  private final GuestPurgeLockRepository lock;
  private final GuestPurgeProperties properties;
  private final Clock clock;

  private volatile ScheduledExecutorService scheduler;
  private volatile boolean running;

  public GuestPurgeJob(
      GuestPurgeService purges,
      GuestPurgeLockRepository lock,
      GuestPurgeProperties properties,
      Clock clock) {
    this.purges = purges;
    this.lock = lock;
    this.properties = properties;
    this.clock = clock;
  }

  /**
   * 정리 한 회차 — 잠금을 잡지 못하면 하지 않는다.
   *
   * @return 잠금을 잡아 정리를 시작했으면 true
   */
  public boolean purgeOnce() {
    Instant now = clock.instant();
    LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
    if (lock.isDone(today)) {
      return false;
    }
    String token = UUID.randomUUID().toString();
    if (!lock.tryAcquireRun(token, properties.runLockTtl())) {
      log.debug("guest purge skipped — another instance is running");
      return false;
    }
    try {
      if (lock.isDone(today)) {
        return false;
      }
      GuestPurgeResult result = purges.purge(now);
      lock.markDone(today);
      log.atInfo()
          .setMessage("guest.purge")
          .addKeyValue("accessesDeleted", result.accessesDeleted())
          .addKeyValue("guestsDeleted", result.guestsDeleted())
          .addKeyValue("participationsDeleted", result.participationsDeleted())
          .addKeyValue("reportsAnonymized", result.reportsAnonymized())
          .addKeyValue("chatSettingsDeleted", result.chatSettingsDeleted())
          .addKeyValue("blocksDeleted", result.blocksDeleted())
          .log();
    } catch (RuntimeException e) {
      log.error("guest purge failed — retrying next round", e);
    } finally {
      lock.releaseRun(token);
    }
    return true;
  }

  private void purgeSafely() {
    try {
      purgeOnce();
    } catch (RuntimeException e) {
      log.error("guest purge failed — lock unavailable, retrying next round", e);
    }
  }

  @Override
  public void start() {
    running = true;
    if (!properties.enabled()) {
      return;
    }
    ScheduledExecutorService created =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("guest-purge").daemon().factory());
    created.scheduleWithFixedDelay(
        this::purgeSafely,
        properties.initialDelay().toMillis(),
        properties.interval().toMillis(),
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
}
