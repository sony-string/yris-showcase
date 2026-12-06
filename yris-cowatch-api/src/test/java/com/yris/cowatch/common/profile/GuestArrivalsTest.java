package com.yris.cowatch.common.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비회원 도착 — 명부는 바로 쓰고 기록부는 작은 실행기로 넘기며, 대기열이 넘치면 버리고 WARN이다. */
class GuestArrivalsTest {

  private static final com.yris.cowatch.common.profile.DisplayName GUEST =
      new com.yris.cowatch.common.profile.DisplayName(UUID.randomUUID(), "졸린고양이", "004213");

  private final GuestDirectory directory = mock(GuestDirectory.class);
  private final GuestAccessLedger ledger = mock(GuestAccessLedger.class);
  private final CountDownLatch release = new CountDownLatch(1);

  /** 스레드 하나·대기열 하나 — 셋째 기록이 넘친다. */
  private final GuestArrivals arrivals =
      new GuestArrivals(directory, ledger, Clock.systemUTC(), 1, 1);

  @AfterEach
  void stop() {
    release.countDown();
    arrivals.destroy();
  }

  @Test
  @DisplayName("기록부가 멈춰 있어도 부르는 쪽은 기다리지 않고, 대기열이 넘친 기록은 버리며 WARN을 남긴다")
  void dropsWhenQueueIsFull() throws Exception {
    CountDownLatch writing = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              writing.countDown();
              release.await(10, TimeUnit.SECONDS);
              return null;
            })
        .when(ledger)
        .record(any());

    try (CapturedLogs logs = CapturedLogs.of(GuestArrivals.class)) {
      arrivals.connected(GUEST, "203.0.113.7", "ua");
      assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue();
      arrivals.connected(GUEST, "203.0.113.7", "ua");

      assertThatCode(() -> arrivals.connected(GUEST, "203.0.113.7", "ua"))
          .doesNotThrowAnyException();

      assertThat(logs.warnings()).anyMatch(line -> line.contains("ledger queue full"));
    }
    verify(directory, times(3)).remember(GUEST);
  }

  @Test
  @DisplayName("기록부 쓰기가 실패해도 예외를 넘기지 않는다")
  void swallowsLedgerFailure() {
    doAnswer(
            invocation -> {
              throw new IllegalStateException("db down");
            })
        .when(ledger)
        .record(any());

    assertThatCode(() -> arrivals.joining(GUEST, "r_x", "203.0.113.7", "ua"))
        .doesNotThrowAnyException();
  }
}
