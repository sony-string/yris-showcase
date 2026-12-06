package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 한 연결의 수신 속도 — 가짜 시계. */
class FrameRateTest {

  private static final long MS = 1_000_000L;

  private final FrameRate rate =
      new FrameRate(new RealtimeProperties.Rate(0, 0, Duration.ZERO, 0), 0); // [비공개] 운영 값은 공개 저장소에서 제외

  @Test
  @DisplayName("버린 프레임 통지는 1초에 한 번이다")
  void noticesOncePerSecond() {
    assertThat(rate.claimNotice(0)).isTrue();
    assertThat(rate.claimNotice(999 * MS)).isFalse();
    assertThat(rate.claimNotice(1000 * MS)).isTrue();
  }
}
