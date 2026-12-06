package com.yris.cowatch.chat.service;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.jvm.ExecutorServiceMetrics;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 채팅 전용 스레드 풀 — 전송의 닉네임 조회·방송과 입장 알림 처리가 함께 쓴다.
 *
 * <p>풀은 빈으로 두지 않는다(이 클래스는 {@code Executor}를 구현하지 않는다). {@code Executor} 빈이 생기면 Boot의 기본 작업 실행기가 물러나
 * 다른 도메인의 비동기 처리에 번진다. 빈이 아니라 Boot가 실행기 지표를 붙이지 않으므로 여기서 붙인다 — 사용 중 스레드·대기 줄이 차는지 보려는 것이다.
 */
@Component
public class ChatExecutor {

  /** 대기열 길이. TODO 부하 실험에서 거부가 보이면 설정값으로 뺀다. */
  private static final int QUEUE_CAPACITY = 1000;

  /** 실행기 지표({@code executor.*})의 태그 {@code name} — 지표 내보내기 허용 목록과 같은 값이다. */
  static final String METRICS_NAME = "chat";

  private final ExecutorService pool;

  public ChatExecutor(MeterRegistry meters, @Value("${yris.chat.executor-threads}") int threads) {
    this.pool =
        new ThreadPoolExecutor(
            threads,
            threads,
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(QUEUE_CAPACITY),
            Thread.ofPlatform().name("chat-", 0).factory());
    new ExecutorServiceMetrics(pool, METRICS_NAME, List.of()).bindTo(meters);
  }

  /**
   * 일 하나를 넘긴다.
   *
   * @throws RejectedExecutionException 대기열이 가득 찼거나 종료 중
   */
  public void execute(Runnable task) {
    pool.execute(task);
  }

  @PreDestroy
  void shutdown() {
    pool.shutdown();
  }
}
