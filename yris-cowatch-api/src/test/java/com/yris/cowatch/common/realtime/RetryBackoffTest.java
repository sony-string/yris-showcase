package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RetryBackoffTest {

  private static final List<Duration> INTERVALS =
      List.of(
          Duration.ofMillis(500),
          Duration.ofSeconds(1),
          Duration.ofSeconds(2),
          Duration.ofSeconds(4),
          Duration.ofSeconds(8));

  @ParameterizedTest(name = "시도 {0}, 난수 {1} → {2}ms")
  @CsvSource({
    "0, 0.0, 400",
    "0, 0.5, 500",
    "0, 1.0, 600",
    "1, 0.0, 800",
    "2, 1.0, 2400",
    "3, 0.5, 4000",
    "4, 0.0, 6400",
    "5, 1.0, 12000",
    "9, 0.5, 10000"
  })
  @DisplayName("간격을 차례대로 쓴 뒤 상한 간격을 이어 쓰고, 간격마다 ±20% 흔들림을 섞는다")
  void appliesIntervalsAndJitter(int attempt, double random, long expectedMillis) {
    RetryBackoff backoff = new RetryBackoff(INTERVALS, Duration.ofSeconds(10), 0.2, () -> random);

    assertThat(backoff.delay(attempt)).isEqualTo(Duration.ofMillis(expectedMillis));
  }
}
