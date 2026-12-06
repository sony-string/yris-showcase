package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.testsupport.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 호출 상한 = min(그 호출 값, 남은 시간) — 무엇 때문에 끊겼는지가 응답을 가른다(SPEC §6.1, 케이스 16·52·157). */
class ProviderCallRunnerTest {

  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
  private final ProviderCallRunner runner = new ProviderCallRunner(executor);
  private final MutableClock clock = new MutableClock(Instant.parse("2026-09-29T03:00:00Z"));

  @AfterEach
  void tearDown() {
    executor.close();
  }

  @Test
  @DisplayName("호출 값 때문에 끊기면 그 소스의 실패다")
  void callLimitMeansSourceFailure() {
    CollectDeadline deadline = CollectDeadline.startingNow(clock);

    assertThatThrownBy(
            () ->
                runner.call(
                    deadline,
                    Duration.ofMillis(100),
                    () -> sleep(2_000),
                    () -> CowatchException.tmdbUnavailable("limit")))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TMDB_UNAVAILABLE));
  }

  @Test
  @DisplayName("남은 시간이 호출 값보다 짧아 끊기면 504 collect-timeout이다")
  void remainingTimeMeansTimeout() {
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    clock.advance(CollectDeadline.BUDGET.minusMillis(100));

    assertThatThrownBy(
            () ->
                runner.call(
                    deadline,
                    Duration.ofSeconds(10),
                    () -> sleep(2_000),
                    () -> CowatchException.tmdbUnavailable("limit")))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COLLECT_TIMEOUT));
  }

  @Test
  @DisplayName("마감이 이미 지났으면 부르지도 않고 504다")
  void refusesAfterDeadline() {
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    clock.advance(Duration.ofSeconds(46));

    assertThatThrownBy(
            () ->
                runner.call(
                    deadline,
                    Duration.ofSeconds(1),
                    () -> "never",
                    () -> new IllegalStateException()))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COLLECT_TIMEOUT));
    assertThat(deadline.passed()).isTrue();
  }

  @Test
  @DisplayName("호출 안의 실패는 그대로 나간다")
  void propagatesCallFailure() {
    CollectDeadline deadline = CollectDeadline.startingNow(clock);

    assertThatThrownBy(
            () ->
                runner.call(
                    deadline,
                    Duration.ofSeconds(1),
                    () -> {
                      throw CowatchException.tmdbTitleNotFound(209_867L);
                    },
                    () -> new IllegalStateException()))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
  }

  private static String sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
    return "late";
  }
}
