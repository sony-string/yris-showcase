package com.yris.cowatch.common.realtime;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

/**
 * 서버발 닫기 — 「닫는 중」으로 표시한 뒤 전용 실행기(4스레드)에서 원 세션을 코드·사유를 정해 닫는다.
 *
 * <p>처리 스레드에서 바로 닫지 않는 이유: 송신이 막힌 소켓의 닫기는 닫힘 프레임 쓰기 대기({@link SocketTable#CLOSE_FRAME_WAIT})만큼 걸린다.
 * 표시는 곧바로 해서 그 사이 들어온 프레임은 통지 없이 버린다. 넷이 모두 막히면 다음 닫기가 줄 선다.
 *
 * <p>실행기는 {@link #start()}에서 만들고 {@link #stop()}에서 닫는다 — 다시 켤 수 있다.
 */
@Component
public class SessionCloser implements SmartLifecycle {

  static final int THREADS = 4;

  /**
   * 멈출 때 진행 중인 닫기를 기다리는 상한 — 닫기 하나는 닫힘 프레임 쓰기 대기({@link SocketTable#CLOSE_FRAME_WAIT})로 묶이므로 그만큼이다.
   * 남은 닫기는 버리고, 소켓은 컨테이너가 닫는다.
   */
  static final Duration STOP_WAIT = SocketTable.CLOSE_FRAME_WAIT;

  /** 1008 서버 보호 — 사용자 연결 상한 초과로 닫는 가장 이른 연결. */
  static final String TOO_MANY_CONNECTIONS = "too-many-connections";

  private final SocketTable sockets;
  private volatile ExecutorService executor;

  public SessionCloser(SocketTable sockets) {
    this.sockets = sockets;
    sockets.closeWith(this);
  }

  /**
   * 닫는다. 이미 닫는 중이면 아무것도 하지 않는다.
   *
   * @param status 종료 코드·사유
   * @param reason 지표 {@code closed}의 사유({@code connect-timeout}·{@code too-many-connections}·{@code
   *     frame-rate-exceeded}·{@code drain})
   * @return 이번에 닫기로 했는지
   */
  public boolean close(String connectionId, CloseStatus status, String reason) {
    return sockets
        .markClosing(connectionId, reason)
        .map(
            session -> {
              dispatch(session, status);
              return true;
            })
        .orElse(false);
  }

  /**
   * 닫는 중 표시와 무관하게 원 세션을 다시 닫는다 — 닫는 중으로 너무 오래 남은 소켓의 안전망이다. 같은 실행기에서 닫는다.
   *
   * @param status 종료 코드·사유
   */
  void closeAgain(WebSocketSession session, CloseStatus status) {
    dispatch(session, status);
  }

  private void dispatch(WebSocketSession session, CloseStatus status) {
    Runnable close = () -> closeQuietly(session, status);
    ExecutorService current = executor;
    try {
      if (current == null) {
        close.run();
      } else {
        current.execute(close);
      }
    } catch (RejectedExecutionException e) {
      close.run();
    }
  }

  private static void closeQuietly(WebSocketSession session, CloseStatus status) {
    try {
      session.close(status);
    } catch (IOException | RuntimeException e) {
      // 이미 끊겼거나 막힌 소켓이다 — 닫힘 처리는 컨테이너가 이어서 한다. 연결 단위 사건이라 로그를 남기지 않는다.
    }
  }

  @Override
  public void start() {
    executor =
        new ThreadPoolExecutor(
            THREADS,
            THREADS,
            0,
            TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(),
            Thread.ofPlatform().name("realtime-close-", 1).daemon().factory());
  }

  @Override
  public void stop() {
    ExecutorService current = executor;
    executor = null;
    if (current != null) {
      current.shutdown();
      try {
        current.awaitTermination(STOP_WAIT.toMillis(), TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      current.shutdownNow();
    }
  }

  @Override
  public boolean isRunning() {
    return executor != null;
  }

  @Override
  public int getPhase() {
    return RealtimeLifecycle.EXECUTORS;
  }
}
