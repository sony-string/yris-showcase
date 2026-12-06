package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.exception.ServerBusyException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * REST 동시 처리 상한 — 이 서버가 처리 중인 HTTP 요청이 상한이면 새 요청을 기다리게 하지 않고 503 {@code server-busy}로 곧바로 돌려준다.
 *
 * <p>Tomcat 요청 스레드는 REST와 WebSocket 입출력이 나눠 쓴다. 받은 STOMP 프레임 읽기와 세션별 비동기 송신의 완료 알림도 이 풀에서 돈다. 본문을 덜
 * 보낸 요청이나 느린 의존을 기다리는 REST가 풀을 다 차지하면 실시간 수신·송신이 함께 멈추고, 송신이 송신 한도를 넘게 멈추면 읽기가 멀쩡한 소켓도 닫힌다. 그래서
 * REST가 쓰는 스레드를 상한으로 묶고 나머지를 실시간 몫으로 남긴다.
 *
 * <p>WebSocket 연결 요청({@code /ws}·{@code /v1/tier-ws})과 {@code /actuator/**}는 세지 않는다. 업그레이드는 연결 상한
 * 필터가 따로 묶고, 헬스 확인이 상한에 걸려 실패하면 ALB가 바쁠 뿐인 태스크를 죽은 태스크로 보고 갈아 치운다. 경로는 컨테이너가 정규화한 서블릿 경로로 본다 — 요청
 * 줄의 원문 경로로 보면 {@code /actuator/../v1/...}가 세지 않고 지나간다.
 *
 * <p>거절 응답은 공통 오류 처리기가 쓴다 — 본문 형식과 {@code Cache-Control: no-store}가 다른 오류 응답과 같다. 허가를 돌려준 뒤 Tomcat이
 * 남은 요청 본문을 읽느라 스레드를 붙잡는 일은 컨테이너 단계({@link UnreadBodyValve})가 막는다 — 거절한 요청이든 세지 않는 요청이든 같다. 거절한 요청과
 * 세지 않는 경로의 GET 아닌 요청에는 남은 본문을 기다리지 말고 곧바로 닫으라는 표시를 단다(까닭은 그 밸브에 적었다).
 *
 * <p>허가는 요청 스레드가 필터 체인을 빠져나올 때 돌려준다. 이 앱에는 비동기 요청(응답을 나중에 채우는 컨트롤러)이 없다. 생기더라도 묶으려는 것은 요청 스레드라,
 * 스레드를 놓는 첫 디스패치 끝에서 돌려주는 것이 맞다.
 *
 * <p>거절마다 로그를 남기지 않는다 — 넘칠 때 로그까지 넘치지 않게 지표로 센다. 거절이 있던 1분마다 WARN {@code web.busy} 한 줄에 그 1분의 거절 수를
 * 싣는다. 실행기를 따로 두지 않으므로 그 줄은 1분이 지난 뒤 처음 들어온 요청이 남긴다(세지 않는 경로 포함 — 헬스 확인이 주기적으로 온다).
 */
@Slf4j
public class RestConcurrencyLimitFilter extends OncePerRequestFilter {

  /** 거절 수 카운터. 태그 없음. */
  static final String REJECTED = "yris.web.busy.rejected";

  /** 지금 허가를 쥔 요청 수 게이지. */
  static final String IN_FLIGHT = "yris.web.in-flight";

  /** 거절 수를 모아 한 줄로 남기는 창. */
  static final Duration LOG_WINDOW = Duration.ofMinutes(1);

  private static final String ACTUATOR = "/actuator";

  private final int maxConcurrent;
  private final Semaphore permits;
  private final HandlerExceptionResolver errors;
  private final Counter rejected;
  private final Clock clock;

  private final Object windowLock = new Object();

  /** 거절을 세는 창이 끝나는 시각(epoch ms). 세는 창이 없으면 최댓값이라 요청마다 이 값 하나만 읽고 지나간다. */
  private volatile long windowEndsAt = Long.MAX_VALUE;

  /** 지금 창의 거절 수. {@link #windowLock}으로 지킨다. */
  private long windowRejected;

  /**
   * @param maxConcurrent 동시에 처리하는 REST 요청 상한
   * @param errors 공통 오류 처리기로 이어지는 예외 해석기
   * @param meters 거절 카운터·처리 중 게이지를 등록할 곳
   * @param clock 거절 로그 창의 시각
   */
  public RestConcurrencyLimitFilter(
      int maxConcurrent, HandlerExceptionResolver errors, MeterRegistry meters, Clock clock) {
    this.maxConcurrent = maxConcurrent;
    this.permits = new Semaphore(maxConcurrent);
    this.errors = errors;
    this.clock = clock;
    this.rejected = meters.counter(REJECTED);
    Gauge.builder(IN_FLIGHT, this, RestConcurrencyLimitFilter::inFlight)
        .strongReference(true)
        .register(meters);
  }

  /** 지금 허가를 쥔 요청 수. */
  int inFlight() {
    return maxConcurrent - permits.availablePermits();
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    long now = clock.millis();
    logRejectedIfDue(now);
    if (uncounted(request)) {
      if (!"GET".equals(request.getMethod())) {
        request.setAttribute(UnreadBodyValve.CLOSE_WITHOUT_WAIT, Boolean.TRUE);
      }
      chain.doFilter(request, response);
      return;
    }
    if (!permits.tryAcquire()) {
      reject(request, response, now);
      return;
    }
    try {
      chain.doFilter(request, response);
    } finally {
      permits.release();
    }
  }

  private static boolean uncounted(HttpServletRequest request) {
    String path =
        request.getPathInfo() == null
            ? request.getServletPath()
            : request.getServletPath() + request.getPathInfo();
    return ConnectionLimitFilter.PATHS.contains(path)
        || ACTUATOR.equals(path)
        || path.startsWith(ACTUATOR + "/");
  }

  private void reject(HttpServletRequest request, HttpServletResponse response, long now) {
    rejected.increment();
    countRejected(now);
    request.setAttribute(UnreadBodyValve.CLOSE_WITHOUT_WAIT, Boolean.TRUE);
    ServerBusyException busy = new ServerBusyException();
    if (errors.resolveException(request, response, null, busy) == null) {
      throw busy;
    }
  }

  private void countRejected(long now) {
    synchronized (windowLock) {
      if (windowRejected == 0) {
        windowEndsAt = now + LOG_WINDOW.toMillis();
      }
      windowRejected++;
    }
  }

  private void logRejectedIfDue(long now) {
    if (now < windowEndsAt) {
      return;
    }
    long count;
    synchronized (windowLock) {
      if (now < windowEndsAt) {
        return;
      }
      count = windowRejected;
      windowRejected = 0;
      windowEndsAt = Long.MAX_VALUE;
    }
    log.atWarn()
        .setMessage("web.busy")
        .addKeyValue("rejected", count)
        .addKeyValue("limit", maxConcurrent)
        .log();
  }
}
