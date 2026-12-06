package com.yris.cowatch.common.realtime;

import java.time.Duration;
import java.util.List;
import java.util.function.DoubleSupplier;

/**
 * 구독 재시도 간격 — 차례대로 쓴 뒤 상한 간격을 계속 쓰고, 간격마다 ±흔들림을 섞는다.
 *
 * <p>흔들림은 Redis가 돌아왔을 때 쌓인 대기가 한꺼번에 다시 들어오지 않게 한다.
 */
final class RetryBackoff {

  private final List<Duration> intervals;
  private final Duration maxInterval;
  private final double jitter;
  private final DoubleSupplier random;

  /**
   * @param random [0, 1) 난수 — 테스트는 고정 값을 준다
   */
  RetryBackoff(
      List<Duration> intervals, Duration maxInterval, double jitter, DoubleSupplier random) {
    this.intervals = List.copyOf(intervals);
    this.maxInterval = maxInterval;
    this.jitter = jitter;
    this.random = random;
  }

  /**
   * @param attempt 지금까지 실패한 재시도 수(첫 실패 뒤면 0)
   * @return 다음 시도까지 기다릴 시간
   */
  Duration delay(int attempt) {
    Duration base = attempt < intervals.size() ? intervals.get(attempt) : maxInterval;
    double factor = 1 + jitter * (2 * random.getAsDouble() - 1);
    return Duration.ofNanos(Math.round(base.toNanos() * factor));
  }
}
