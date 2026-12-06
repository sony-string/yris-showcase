package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.room.RoomCloseDrain;
import com.yris.cowatch.presence.config.RoomCloseProperties;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 종료 실행기 — 방 종료 알림·키 청소와 회차 완료 비교를 사건 발행 스레드 밖에서 돌린다. 스레드 이름은 {@value #THREAD_PREFIX} 뒤 번호다.
 *
 * <p>실행기를 스프링 빈으로 두지 않는다 — 실행기 빈이 생기면 Boot 기본 작업 실행기가 물러난다. 이 빈이 {@link #start()}에서 만들고 {@link
 * #stop()}에서 닫으며, 멈췄다 다시 켤 수 있다.
 *
 * <p>대기열이 차거나 멈춘 동안 들어온 일은 버리고 WARN과 지표만 남긴다 — 발행자에게 예외를 올리지 않는다. 멈출 때도 대기 중인 일을 기다리지 않고 버린다. 빠진 종료
 * 알림은 각 서버의 세션 감사가, 남은 키는 1분 대조가 거둔다.
 */
@Slf4j
@Component
public class RoomCloseExecutor implements SmartLifecycle, RoomCloseDrain {

  static final String THREAD_PREFIX = "room-close-";

  /** 멈출 때 진행 중인 일이 인터럽트를 받고 빠져나오기를 기다리는 한도. 대기 중인 일은 기다리지 않는다. */
  static final Duration STOP_GRACE = Duration.ofSeconds(1);

  /** 실행기가 비었는지 다시 보는 간격. */
  private static final Duration IDLE_POLL = Duration.ofMillis(20);

  private final RoomCloseProperties.Executor settings;
  private final DropRejected rejected;

  /** 넘겨받아 아직 끝나지 않은 일(대기·진행 중). 실행기 계수는 작업이 막 넘어간 순간을 놓칠 수 있어 따로 센다. */
  private final AtomicInteger outstanding = new AtomicInteger();

  private volatile ThreadPoolExecutor pool;
  private volatile boolean running;

  public RoomCloseExecutor(RoomCloseProperties properties, RoomCloseMetrics metrics) {
    this.settings = properties.roomClose().executor();
    this.rejected = new DropRejected(metrics);
  }

  /**
   * 일을 넘긴다. 받지 못하면 버리고 WARN과 지표를 남긴다 — 예외를 던지지 않는다.
   *
   * @param event 지표 태그 — 사건 이름({@code RoomEnded}·{@code EpisodeCompleted})
   * @param roomId 로그에 싣는 방
   */
  public void submit(String event, String roomId, Runnable work) {
    Task task = new Task(event, roomId, work);
    ThreadPoolExecutor current = pool;
    if (!running || current == null) {
      rejected.drop(task, "stopped");
      return;
    }
    outstanding.incrementAndGet();
    current.execute(task);
  }

  @Override
  public boolean awaitIdle(Duration timeout) {
    long deadline = System.nanoTime() + timeout.toNanos();
    while (outstanding.get() > 0) {
      if (System.nanoTime() >= deadline) {
        return false;
      }
      try {
        Thread.sleep(IDLE_POLL.toMillis());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return true;
  }

  @Override
  public void start() {
    int size = settings.poolSize();
    AtomicInteger number = new AtomicInteger();
    pool =
        new ThreadPoolExecutor(
            size,
            size,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(settings.queueCapacity()),
            work ->
                Thread.ofPlatform()
                    .name(THREAD_PREFIX + number.incrementAndGet())
                    .daemon()
                    .unstarted(work),
            rejected);
    running = true;
  }

  @Override
  public void stop() {
    running = false;
    ThreadPoolExecutor current = pool;
    pool = null;
    if (current == null) {
      return;
    }
    List<Runnable> dropped = current.shutdownNow();
    dropped.forEach(work -> outstanding.decrementAndGet());
    if (!dropped.isEmpty()) {
      log.atWarn().setMessage("room.close.drain").addKeyValue("dropped", dropped.size()).log();
    }
    try {
      current.awaitTermination(STOP_GRACE.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return PresenceLifecycle.PHASE;
  }

  /** 넘겨받은 일 하나 — 거절 처리기가 사건 이름을 읽는다. */
  final class Task implements Runnable {

    final String event;
    final String roomId;
    private final Runnable work;

    Task(String event, String roomId, Runnable work) {
      this.event = event;
      this.roomId = roomId;
      this.work = work;
    }

    @Override
    public void run() {
      try {
        work.run();
      } catch (RuntimeException e) {
        log.atError()
            .setMessage("room.close.task.failed")
            .addKeyValue("event", event)
            .addKeyValue("roomId", roomId)
            .setCause(e)
            .log();
      } finally {
        outstanding.decrementAndGet();
      }
    }

    /** 실행기가 받지 않았다 — 넘겨받은 수에서 뺀다. */
    void discard() {
      outstanding.decrementAndGet();
    }
  }

  /** 대기열이 찬 일을 버리고 WARN과 지표만 남긴다. 발행자에게 예외를 올리지 않는다. */
  static final class DropRejected implements RejectedExecutionHandler {

    private final RoomCloseMetrics metrics;

    DropRejected(RoomCloseMetrics metrics) {
      this.metrics = metrics;
    }

    @Override
    public void rejectedExecution(Runnable work, ThreadPoolExecutor executor) {
      if (work instanceof RoomCloseExecutor.Task task) {
        task.discard();
        drop(task, executor.isShutdown() ? "stopped" : "queue-full");
      } else {
        metrics.rejected("unknown");
      }
    }

    void drop(Task task, String cause) {
      metrics.rejected(task.event);
      log.atWarn()
          .setMessage("room.close.rejected")
          .addKeyValue("event", task.event)
          .addKeyValue("roomId", task.roomId)
          .addKeyValue("cause", cause)
          .log();
    }
  }
}
