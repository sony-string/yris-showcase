package com.yris.cowatch.common.realtime;

import java.util.concurrent.TimeUnit;

/**
 * 한 연결의 수신 속도 상태 — 토큰 버킷(초당 보충·용량), 넘침 구간, 1초 고정 창의 도착 수, 통지 간격.
 *
 * <p>시각은 단조 시계 나노초를 받는다(테스트는 가짜 시계). 버킷은 가득 찬 채로 시작한다.
 */
final class FrameRate {

  /** 도착 한 건의 판정. */
  enum Decision {
    /** 통과. */
    PASS,
    /** 버림(통지는 {@link #claimNotice}로 초당 1회). */
    DROP,
    /** 1008로 닫는다 — 넘침 구간이 한도를 넘었거나 극단 속도. */
    CLOSE
  }

  private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

  private final double refillPerNano;
  private final double capacity;
  private final long overflowLimitNanos;
  private final int extremePerSecond;

  private double tokens;
  private long lastRefill;
  private long windowStart;
  private boolean windowOpen;
  private int windowArrivals;
  private long overflowStart;
  private long lastDrop;
  private boolean overflowing;
  private long lastNotice;
  private boolean noticed;

  FrameRate(RealtimeProperties.Rate rate, long now) {
    this.refillPerNano = rate.refillPerSecond() / (double) SECOND;
    this.capacity = rate.capacity();
    this.overflowLimitNanos = rate.overflowLimit().toNanos();
    this.extremePerSecond = rate.extremePerSecond();
    this.tokens = capacity;
    this.lastRefill = now;
  }

  /**
   * 프레임 하나가 왔다.
   *
   * @param now 단조 시계 나노초
   */
  synchronized Decision arrive(long now) {
    if (!windowOpen || now - windowStart >= SECOND) {
      windowOpen = true;
      windowStart = now;
      windowArrivals = 0;
    }
    windowArrivals++;
    if (windowArrivals > extremePerSecond) {
      return Decision.CLOSE;
    }
    tokens = Math.min(capacity, tokens + (now - lastRefill) * refillPerNano);
    lastRefill = now;
    if (tokens >= 1) {
      tokens -= 1;
      return Decision.PASS;
    }
    if (!overflowing || now - lastDrop > SECOND) {
      overflowing = true;
      overflowStart = now;
    }
    lastDrop = now;
    return now - overflowStart > overflowLimitNanos ? Decision.CLOSE : Decision.DROP;
  }

  /**
   * 버린 프레임을 통지할 차례인지 — 연결당 초당 1회.
   *
   * @return 이번에 통지하면 true
   */
  synchronized boolean claimNotice(long now) {
    if (noticed && now - lastNotice < SECOND) {
      return false;
    }
    noticed = true;
    lastNotice = now;
    return true;
  }
}
