package com.yris.admin.cowatch.service;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * 외부 호출 한 번을 <strong>응답 전체를 받기까지의 시간</strong>으로 끊는다(SPEC §6.1).
 *
 * <p>HTTP 클라이언트의 읽기 타임아웃은 읽기 한 번의 상한이라, 조금씩 흘러나오는 응답은 그보다 훨씬 오래 걸릴 수 있다. 그래서 호출을 가상 스레드에 태우고 그 결과를
 * 상한만큼만 기다린다. 상한은 min(그 호출 값, 요청 마감까지 남은 시간)이다 — 남은 시간 때문에 끊겼으면 504 {@code collect-timeout}, 호출 값
 * 때문이면 그 소스의 실패다. 재시도는 없다.
 */
@Component
public class ProviderCallRunner {

  private final ExecutorService executor;

  public ProviderCallRunner(@Qualifier("externalProviderExecutor") ExecutorService executor) {
    this.executor = executor;
  }

  /**
   * @param callLimit 그 소스의 호출 상한
   * @param call 호출 본체 — 상태 코드 판정까지 여기서 끝낸다
   * @param onCallLimit 호출 값 때문에 끊겼을 때 던질 그 소스의 실패
   */
  public <T> T call(
      CollectDeadline deadline,
      Duration callLimit,
      Supplier<T> call,
      Supplier<? extends RuntimeException> onCallLimit) {
    Duration remaining = deadline.remaining();
    if (remaining.isZero()) {
      throw CollectDeadline.timeout();
    }
    boolean deadlineBound = remaining.compareTo(callLimit) < 0;
    Duration limit = deadlineBound ? remaining : callLimit;
    Future<T> future = executor.submit(call::get);
    try {
      return future.get(Math.max(1, limit.toMillis()), TimeUnit.MILLISECONDS);
    } catch (TimeoutException exception) {
      future.cancel(true);
      throw deadlineBound ? CollectDeadline.timeout() : onCallLimit.get();
    } catch (ExecutionException exception) {
      Throwable cause = exception.getCause();
      if (cause instanceof RuntimeException runtimeException) {
        throw runtimeException;
      }
      if (cause instanceof Error error) {
        throw error;
      }
      throw onCallLimit.get();
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      future.cancel(true);
      throw onCallLimit.get();
    }
  }
}
