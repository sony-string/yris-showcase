package com.yris.core.progress;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.progress.dto.interdomain.command.DeclareProgressCommand;
import com.yris.core.progress.dto.interdomain.command.SyncReadingHistoryCommand;
import com.yris.core.progress.dto.interdomain.command.SyncReadingHistoryCommand.AxisEntry;
import com.yris.core.progress.service.ProgressService;
import com.yris.core.progress.service.ReadingHistoryService;
import com.yris.core.support.ReadingHistoryIntegrationTestSupport;
import com.yris.core.support.ReadingHistoryTestData.Event;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 다중 탭·기기 동시 갱신 (NFR-1 · 케이스 30·31).
 *
 * <p>여기서만 서비스를 직접 부른다 — MockMvc는 요청을 같은 스레드에서 처리해 경합이 실제로 만들어지지 않기 때문이다. 검증 대상은 웹 계층이 아니라 <b>쓰기 경로가
 * 경합에서 무엇을 지키는가</b>이다.
 *
 * <p>2026-07-25 개정으로 <b>갱신 경합 자체가 없다</b>(append-only — ARCH §8): 두 쓰기는 서로 다른 이벤트라 둘 다 살아남고, 파생 현재
 * 값이 최신 행으로 수렴한다. 유니크가 개입하는 경우는 <b>같은 회차 · 같은 시각</b>이라는 동일 이벤트뿐이고 그때는 무시로 흡수된다(§6 D-9).
 */
class ReadingHistoryConcurrencyIntegrationTest extends ReadingHistoryIntegrationTestSupport {

  private static final Instant OLD = Instant.parse("2026-07-20T00:00:00Z");

  @Autowired private ProgressService progressService;
  @Autowired private ReadingHistoryService readingHistoryService;

  @Nested
  @DisplayName("동시 선언")
  class ConcurrentDeclaration {

    @Test
    @DisplayName("케이스 30 — 같은 작품을 동시에 선언하면 두 이벤트가 모두 남고 파생 현재 값은 최신 행이다")
    void keepsBothEvents() throws Exception {
      runInParallel(
          () -> progressService.declare(new DeclareProgressCommand(userId, frieren, 1, 3)),
          () -> progressService.declare(new DeclareProgressCommand(userId, frieren, 2, 5)));

      List<Event> events = history.progressRows(userId);
      assertThat(events).hasSize(2);
      // 어느 쪽이 나중인지는 스케줄러 몫이라 값을 단정하지 않는다 — 요구는 "유실 없음 · 최신 행으로 수렴"까지다(NFR-1).
      assertThat(history.latestProgress(userId, frieren)).isEqualTo(events.getLast());
    }

    @Test
    @DisplayName("케이스 30 — 같은 회차를 동시에 선언해도 오류·재시도 없이 끝난다")
    void absorbsIdenticalEventCollision() throws Exception {
      runInParallel(
          () -> progressService.declare(new DeclareProgressCommand(userId, frieren, 1, 3)),
          () -> progressService.declare(new DeclareProgressCommand(userId, frieren, 1, 3)));

      // 두 선언이 같은 시각에 찍히면 동일 이벤트라 유니크가 막고 무시된다(§6 D-9) — 그래서 행 수는 1 또는 2다.
      // 시각까지 겹치는지는 서버 시계 해상도에 달려 있어 단정할 수 없고, 요구도 거기까지가 아니다:
      // 사용자에게는 둘 다 성공이고 파생 현재 값이 선언한 회차라는 것이 검증 대상이다(NFR-1).
      assertThat(history.progressRows(userId)).hasSizeBetween(1, 2);
      assertThat(history.latestProgress(userId, frieren))
          .extracting(Event::season, Event::episode)
          .containsExactly(1, 3);
    }
  }

  @Nested
  @DisplayName("병합과 선언의 경합")
  class MergeVersusDeclaration {

    @Test
    @DisplayName("케이스 31 — 병합 중 다른 탭이 선언해도 두 쓰기가 모두 이벤트로 남는다")
    void keepsBothWritesUnderMixedWrites() throws Exception {
      runInParallel(
          () ->
              readingHistoryService.sync(
                  new SyncReadingHistoryCommand(
                      userId, List.of(new AxisEntry(frieren, 1, 3, OLD)), List.of())),
          () -> progressService.declare(new DeclareProgressCommand(userId, frieren, 2, 5)));

      // 데드락·유실 없이 둘 다 남는다 — 서로 다른 이벤트라 잠금이 겹치지 않는다(ARCH §8).
      assertThat(history.progressRows(userId)).hasSize(2);
      // 병합분은 로컬 시각(과거)으로, 선언분은 서버 시각으로 찍히므로 파생 현재 값은 선언분이다.
      assertThat(history.latestProgress(userId, frieren))
          .extracting(Event::season, Event::episode)
          .containsExactly(2, 5);
    }
  }

  /** 두 작업을 같은 순간에 출발시킨다 — 순차 실행이면 경합 자체가 만들어지지 않는다. */
  private void runInParallel(Runnable first, Runnable second) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
      Future<?> left = executor.submit(awaiting(start, first));
      Future<?> right = executor.submit(awaiting(start, second));
      start.countDown();
      left.get(10, TimeUnit.SECONDS);
      right.get(10, TimeUnit.SECONDS);
    }
  }

  private Runnable awaiting(CountDownLatch start, Runnable operation) {
    return () -> {
      try {
        start.await();
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(interrupted);
      }
      operation.run();
    };
  }
}
