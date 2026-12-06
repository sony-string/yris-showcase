package com.yris.cowatch.common.id;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** UUID v7 조립 — 버전·변형 비트, 상위 48비트 시각, 시각 순 정렬. */
class UuidV7Test {

  private static final Instant AT = Instant.parse("2026-09-30T00:00:00.123Z");

  @Test
  @DisplayName("버전 7·RFC 변형이고 상위 48비트가 epoch ms다")
  void carriesVersionVariantAndTime() {
    UUID uuid = UuidV7.next(AT);

    assertThat(uuid.version()).isEqualTo(7);
    assertThat(uuid.variant()).isEqualTo(2);
    assertThat(uuid.getMostSignificantBits() >>> 16).isEqualTo(AT.toEpochMilli());
  }

  @Test
  @DisplayName("늦게 만든 것이 문자열로도 뒤에 온다")
  void sortsByCreationTime() {
    UUID earlier = UuidV7.next(AT);
    UUID later = UuidV7.next(AT.plusMillis(1));

    assertThat(earlier.toString()).isLessThan(later.toString());
  }

  @Test
  @DisplayName("같은 ms에 만들어도 무작위 부분이 달라 겹치지 않는다")
  void differsWithinSameMillisecond() {
    assertThat(UuidV7.next(AT)).isNotEqualTo(UuidV7.next(AT));
  }
}
