package com.yris.cowatch.presence;

import com.yris.cowatch.presence.config.PresenceProperties;
import java.time.Duration;

/** 단위 테스트용 접속 상태 설정 — 운영 기본값과 같고 주기 작업은 끈다. */
public final class PresenceTestProperties {

  private PresenceTestProperties() {}

  public static PresenceProperties defaults() {
    return withRetryMaxPairs(10_000);
  }

  public static PresenceProperties withRetryMaxPairs(int maxPairs) {
    return new PresenceProperties(
        Duration.ofSeconds(60),
        Duration.ofSeconds(60),
        new PresenceProperties.Sweep(Duration.ofSeconds(1), 100),
        Duration.ofSeconds(5),
        Duration.ofSeconds(10),
        new PresenceProperties.Heartbeat(
            Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofSeconds(20)),
        Duration.ofSeconds(1),
        new PresenceProperties.Publish(2, 1000),
        new PresenceProperties.Retry(maxPairs, 200),
        new PresenceProperties.DeadInstance(200),
        new PresenceProperties.Scheduling(false),
        new PresenceProperties.Handover(3),
        new PresenceProperties.HostBroadcast(1000));
  }
}
