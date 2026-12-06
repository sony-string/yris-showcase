package com.yris.cowatch.common.usage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** 기록 거부 판정 — 앞뒤 공백을 뺀 값이 정확히 1일 때만. */
class NoTrackTest {

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(strings = {"1", " 1 "})
  @DisplayName("1·앞뒤 공백 1은 Sec-GPC든 X-Yris-No-Track이든 거부다")
  void optsOut(String value) {
    assertThat(NoTrack.signals(value)).isTrue();
    assertThat(NoTrack.optedOut(value, null)).isTrue();
    assertThat(NoTrack.optedOut(null, value)).isTrue();
  }

  @ParameterizedTest(name = "[{0}]")
  @NullAndEmptySource
  @ValueSource(strings = {"0", "true", "11", " "})
  @DisplayName("0·true·빈 값·없음은 거부가 아니다")
  void doesNotOptOut(String value) {
    assertThat(NoTrack.signals(value)).isFalse();
    assertThat(NoTrack.optedOut(value, value)).isFalse();
  }

  @Test
  @DisplayName("둘 중 하나만 1이어도 거부다")
  void eitherSignal() {
    assertThat(NoTrack.optedOut("0", "1")).isTrue();
    assertThat(NoTrack.optedOut("1", "0")).isTrue();
  }
}
