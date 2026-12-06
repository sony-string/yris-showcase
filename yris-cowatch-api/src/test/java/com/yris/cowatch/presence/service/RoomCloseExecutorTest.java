package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.yris.cowatch.presence.RoomCloseTestProperties;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RoomCloseExecutorTest {

  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final RoomCloseExecutor executor =
      new RoomCloseExecutor(
          RoomCloseTestProperties.withExecutor(1, 1), new RoomCloseMetrics(meters));
  private final CountDownLatch release = new CountDownLatch(1);

  @AfterEach
  void stop() {
    release.countDown();
    executor.stop();
  }

  private double rejected(String event) {
    var counter = meters.find("yris.presence.room-close.rejected").tag("event", event).counter();
    return counter == null ? 0 : counter.count();
  }

  /** 스레드 하나를 붙잡는 일을 넣고, 그 일이 시작될 때까지 기다린다. */
  private void occupyWorker() throws InterruptedException {
    CountDownLatch started = new CountDownLatch(1);
    executor.submit(
        "RoomEnded",
        "r_busy",
        () -> {
          started.countDown();
          awaitRelease();
        });
    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
  }

  private void awaitRelease() {
    try {
      release.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Test
  @DisplayName("넘긴 일은 room-close- 스레드에서 돈다")
  void runsOnRoomCloseThread() throws InterruptedException {
    executor.start();
    AtomicReference<String> thread = new AtomicReference<>();
    CountDownLatch done = new CountDownLatch(1);

    executor.submit(
        "RoomEnded",
        "r_1",
        () -> {
          thread.set(Thread.currentThread().getName());
          done.countDown();
        });

    assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(thread.get()).startsWith("room-close-");
  }

  @Test
  @DisplayName("대기열이 차면 일을 버리고 발행자에게 예외 없이 WARN과 rejected{event}만 남긴다")
  void dropsWhenQueueFullWithoutThrowing() throws InterruptedException {
    executor.start();
    occupyWorker();
    executor.submit("RoomEnded", "r_queued", this::awaitRelease);

    try (CapturedLogs logs = CapturedLogs.of(RoomCloseExecutor.class)) {
      assertThatCode(() -> executor.submit("RoomEnded", "r_dropped", () -> {}))
          .doesNotThrowAnyException();
      assertThatCode(() -> executor.submit("EpisodeCompleted", "r_dropped", () -> {}))
          .doesNotThrowAnyException();

      assertThat(logs.warnings()).containsExactly("room.close.rejected", "room.close.rejected");
    }
    assertThat(rejected("RoomEnded")).isEqualTo(1);
    assertThat(rejected("EpisodeCompleted")).isEqualTo(1);
  }

  @Test
  @DisplayName("멈출 때 대기 중인 일은 기다리지 않고 버린다")
  void stopDropsQueuedWork() throws InterruptedException {
    executor.start();
    occupyWorker();
    AtomicInteger ran = new AtomicInteger();
    executor.submit("RoomEnded", "r_queued", ran::incrementAndGet);

    long started = System.nanoTime();
    try (CapturedLogs logs = CapturedLogs.of(RoomCloseExecutor.class)) {
      executor.stop();

      assertThat(logs.warnings()).containsExactly("room.close.drain");
    }

    assertThat(Duration.ofNanos(System.nanoTime() - started))
        .isLessThan(RoomCloseExecutor.STOP_GRACE.plusMillis(500));
    assertThat(ran.get()).isZero();
    assertThat(executor.awaitIdle(Duration.ofSeconds(1))).isTrue();
  }

  @Test
  @DisplayName("멈춘 동안 넘긴 일은 버리고 WARN과 지표를 남기며, 다시 켜면 받는다")
  void dropsWhileStoppedAndAcceptsAfterRestart() throws InterruptedException {
    executor.start();
    executor.stop();

    executor.submit("RoomEnded", "r_1", () -> {});
    assertThat(rejected("RoomEnded")).isEqualTo(1);

    executor.start();
    CountDownLatch done = new CountDownLatch(1);
    executor.submit("RoomEnded", "r_1", done::countDown);
    assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(executor.isRunning()).isTrue();
  }

  @Test
  @DisplayName("비었는지 기다리기는 진행 중·대기 중 일이 끝나야 참이고, 한도를 넘기면 거짓이다")
  void awaitIdleTracksOutstandingWork() throws InterruptedException {
    executor.start();
    assertThat(executor.awaitIdle(Duration.ZERO)).isTrue();
    occupyWorker();

    assertThat(executor.awaitIdle(Duration.ofMillis(100))).isFalse();

    release.countDown();
    assertThat(executor.awaitIdle(Duration.ofSeconds(5))).isTrue();
  }

  @Test
  @DisplayName("일이 예외를 던져도 스레드는 살아 있고 다음 일을 받는다")
  void survivesFailingWork() throws InterruptedException {
    executor.start();
    try (CapturedLogs logs = CapturedLogs.of(RoomCloseExecutor.class)) {
      executor.submit(
          "RoomEnded",
          "r_1",
          () -> {
            throw new IllegalStateException("boom");
          });
      assertThat(executor.awaitIdle(Duration.ofSeconds(5))).isTrue();

      assertThat(logs.errors()).containsExactly("room.close.task.failed");
    }
    CountDownLatch done = new CountDownLatch(1);
    executor.submit("RoomEnded", "r_2", done::countDown);
    assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
  }
}
