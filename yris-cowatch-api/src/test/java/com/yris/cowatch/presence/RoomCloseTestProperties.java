package com.yris.cowatch.presence;

import com.yris.cowatch.presence.config.RoomCloseProperties;
import java.time.Duration;
import java.util.List;

/** 단위 테스트용 빈 방·회차 완료 종료 설정 — 운영 기본값과 같고 주기 대조는 끈다. */
public final class RoomCloseTestProperties {

  private RoomCloseTestProperties() {}

  public static RoomCloseProperties defaults() {
    return withExecutor(2, 1000);
  }

  public static RoomCloseProperties withExecutor(int poolSize, int queueCapacity) {
    return of(
        poolSize,
        queueCapacity,
        List.of(Duration.ofMillis(200), Duration.ofSeconds(1), Duration.ofSeconds(3)));
  }

  public static RoomCloseProperties withRetryDelays(List<Duration> retryDelays) {
    return of(2, 1000, retryDelays);
  }

  private static RoomCloseProperties of(
      int poolSize, int queueCapacity, List<Duration> retryDelays) {
    return new RoomCloseProperties(
        new RoomCloseProperties.Reconcile(
            false,
            Duration.ofSeconds(60),
            Duration.ofSeconds(30),
            Duration.ofSeconds(60),
            Duration.ofSeconds(10),
            500),
        new RoomCloseProperties.RoomClose(
            new RoomCloseProperties.Executor(poolSize, queueCapacity)),
        new RoomCloseProperties.EpisodeCompleted(retryDelays));
  }
}
