package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WarnThrottleTest {

  private static final Instant NOW = Instant.parse("2026-10-29T10:00:00Z");

  @Test
  @DisplayName("같은 키는 창(1분) 안에 한 번만 — 5초마다 불러도 처음과 1분 뒤만 true")
  void sameKeyOncePerWindow() {
    WarnThrottle throttle = new WarnThrottle(Duration.ofMinutes(1));

    assertThat(throttle.allow("list", NOW)).isTrue();
    for (int seconds = 5; seconds < 60; seconds += 5) {
      assertThat(throttle.allow("list", NOW.plusSeconds(seconds))).isFalse();
    }
    assertThat(throttle.allow("list", NOW.plusSeconds(60))).isTrue();
    assertThat(throttle.allow("list", NOW.plusSeconds(65))).isFalse();
  }

  @Test
  @DisplayName("키가 다르면 따로 센다 — 편성마다 빈 계정 경고가 한 번씩")
  void keysAreIndependent() {
    WarnThrottle throttle = new WarnThrottle(Duration.ofMinutes(1));

    assertThat(throttle.allow("account:a", NOW)).isTrue();
    assertThat(throttle.allow("account:b", NOW.plusSeconds(5))).isTrue();
    assertThat(throttle.allow("account:a", NOW.plusSeconds(10))).isFalse();
    assertThat(throttle.allow("read", NOW.plusSeconds(10))).isTrue();
  }
}
