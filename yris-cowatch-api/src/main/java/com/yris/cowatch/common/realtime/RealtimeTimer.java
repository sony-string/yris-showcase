package com.yris.cowatch.common.realtime;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * {@code realtime-timer} 한 스레드 — CONNECT 대기 검사·닫는 중으로 오래 남은 소켓 거두기·구독 재시도 예약·나눠 닫기 묶음. 기다리는
 * 일(Redis·소켓 닫기)은 다른 실행기에 넘긴다.
 *
 * <p>공용 스케줄러에 올리지 않는다 — 공용 스케줄러는 WebSocket 브로커가 켜지면 브로커 하트비트와 같은 스레드를 쓰게 되어, 막힌 일이 하트비트를 밀면 연결이
 * 대량으로 끊긴다.
 *
 * <p>CONNECT 대기는 스프링의 첫 메시지 대기 대신 이 검사가 맡는다 — 스프링 검사는 닫을 때 연결 단위 INFO 로그를 남기고 새 연결이 올 때만 돈다.
 */
@Component
public class RealtimeTimer implements SmartLifecycle {

  /** CONNECT 시간 초과 종료 코드. */
  static final CloseStatus CONNECT_TIMEOUT = new CloseStatus(4500);

  /**
   * 닫는 중 상태를 두는 한도 — 넘기면 타이머가 한 번 더 닫는다. 닫기로 한 소켓이 닫히지 않으면 로컬 표·하트비트 감시에서는 빠진 채 태스크 연결 칸만 차지한다 (예:
   * DISCONNECT의 RECEIPT를 쓰지 못함).
   */
  static final Duration CLOSING_TIMEOUT = Duration.ofSeconds(5);

  private final SocketTable sockets;
  private final SessionCloser closer;
  private final RealtimeProperties properties;
  private volatile ScheduledExecutorService executor;

  public RealtimeTimer(SocketTable sockets, SessionCloser closer, RealtimeProperties properties) {
    this.sockets = sockets;
    this.closer = closer;
    this.properties = properties;
  }

  /**
   * 한 번 예약한다.
   *
   * @return 취소 손잡이. 멈춘 동안이면 null
   */
  ScheduledFuture<?> schedule(Runnable task, Duration delay) {
    ScheduledExecutorService current = executor;
    if (current == null) {
      return null;
    }
    try {
      return current.schedule(task, delay.toNanos(), TimeUnit.NANOSECONDS);
    } catch (java.util.concurrent.RejectedExecutionException e) {
      return null;
    }
  }

  /** CONNECT 대기 한도가 지난 소켓을 4500으로 닫는다. */
  void closeWaitingSockets() {
    long timeout = properties.connectTimeout().toNanos();
    for (String connectionId : sockets.waitingTooLong(timeout, System.nanoTime())) {
      closer.close(connectionId, CONNECT_TIMEOUT, "connect-timeout");
    }
  }

  /**
   * 닫는 중 한도가 지난 소켓을 한 번 더 닫는다. receipt가 붙은 DISCONNECT를 처리한 소켓은 정상 종료(1000)로, 그 밖은 서버 오류(1011)로 닫는다
   * — CONNECT 시간 초과·송신 한도 초과의 4500과 가른다. 닫기로 한 까닭은 표시할 때 적어 둔 사유로 센다.
   */
  void closeStuckSockets() {
    for (SocketTable.StuckSocket stuck :
        sockets.stuckClosing(CLOSING_TIMEOUT.toNanos(), System.nanoTime())) {
      closer.closeAgain(
          stuck.session(), stuck.disconnected() ? CloseStatus.NORMAL : CloseStatus.SERVER_ERROR);
    }
  }

  /**
   * 진행 중 쓰기가 송신 시간 한도가 지나도록 끝나지 않은 소켓을 4500으로 닫는다 — 읽지 않는 클라이언트다. 컨테이너의 비동기 송신 제한도 같은 한도로 걸려 있어 먼저
   * 끝나면 쓰기 실패로 같은 닫기가 된다.
   */
  void closeSlowWriters() {
    for (String connectionId :
        sockets.slowWriters(properties.sendTimeLimit().toNanos(), System.nanoTime())) {
      closer.close(connectionId, CloseStatus.SESSION_NOT_RELIABLE, SocketTable.SEND_LIMIT);
    }
  }

  @Override
  public void start() {
    ScheduledExecutorService scheduler =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("realtime-timer").daemon().factory());
    long check = properties.connectTimeoutCheck().toNanos();
    scheduler.scheduleWithFixedDelay(this::closeWaitingSafely, check, check, TimeUnit.NANOSECONDS);
    executor = scheduler;
  }

  private void closeWaitingSafely() {
    try {
      closeWaitingSockets();
      closeStuckSockets();
      closeSlowWriters();
    } catch (RuntimeException e) {
      // 주기 작업이 서지 않게 삼킨다 — 다음 검사가 다시 본다.
    }
  }

  @Override
  public void stop() {
    ScheduledExecutorService current = executor;
    executor = null;
    if (current != null) {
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
