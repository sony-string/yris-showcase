package com.yris.cowatch.common.realtime;

import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.SendResult;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;

/**
 * 한 소켓의 비동기 쓰기 — 공용 송신 스레드는 대기열에 넣고 곧바로 돌아가고, 실제 쓰기는 컨테이너의 비동기 송신이 넣은 순서대로 한 번에 하나씩 한다.
 *
 * <p>공용 송신 스레드가 소켓에 직접 쓰면, 읽지 않는 클라이언트의 쓰기에 컨테이너 블로킹 송신 제한(20초)까지 묶인다. 송신은 세션마다 순서를 지켜 같은 세션에 두 번째
 * 송신자가 오지 않으므로, 스프링 동시 송신 감싸개의 시간 한도 검사(다음 송신자가 앞 쓰기가 오래됐는지 본다)도 불리지 않는다. 그렇게 막힌 세션 몇 개가 송신 스레드를 모두
 * 붙잡으면 모든 세션의 전달이 멈춘다.
 *
 * <p>진행 중 쓰기는 하나다. 쓰기 완료 알림(컨테이너 스레드)이 다음 것을 건다. 곧바로 끝난 쓰기의 알림이 거는 스레드 안에서 오면 되부르지 않고 거는 쪽 반복이 잇는다.
 * 완료 알림은 다음 쓰기를 거는 일과 받는 쪽 알림만 한다 — 닫기처럼 기다릴 수 있는 일은 받는 쪽이 전용 실행기에 넘긴다.
 *
 * <p>진행 중 쓰기 뒤에 밀린 바이트(아직 쓰기를 시작하지 않은 것)가 상한을 넘거나 쓰기가 실패하면 멈추고(뒤에 넣는 것은 버린다) 받는 쪽에 알린다 — 스프링 동시 송신
 * 감싸개와 같은 뜻이다. 진행 중 쓰기가 시작된 때는 소켓 표가 시간 한도 검사에 쓴다.
 */
final class AsyncSocketWriter {

  /** 받는 쪽 — 컨테이너 스레드에서 불리기도 하므로 가볍게 돌아와야 한다. */
  interface Listener {

    /** 글 하나를 다 썼다. */
    void written(String text);

    /** 진행 중 쓰기 뒤에 밀린 바이트가 상한을 넘었다. 멈췄다. */
    void overflowed();

    /** 쓰기가 컨테이너의 비동기 송신 제한을 넘겨 끝나지 않았다. 멈췄다. */
    void timedOut();

    /** 그 밖의 이유로 쓰기가 실패했거나 컨테이너가 받지 않았다(끊긴·닫힌 세션). 멈췄다. */
    void failed();
  }

  private record Pending(String text, long bytes) {}

  /** 이 스레드가 지금 그 쓰기에 거는 중이다 — 곧바로 끝난 완료 알림을 가린다. */
  private static final ThreadLocal<AsyncSocketWriter> SENDING = new ThreadLocal<>();

  private final RemoteEndpoint.Async remote;
  private final long bufferLimit;
  private final Listener listener;
  private final ArrayDeque<Pending> queue = new ArrayDeque<>();
  private long queuedBytes;
  private boolean inFlight;
  private long inFlightSinceNanos;
  private boolean stopped;

  /** 대기열이 비면 할 닫기 — 스프링이 닫기를 부른 때 아직 못 쓴 것이 있었다. */
  private Runnable closeWhenIdle;

  /**
   * @param bufferLimit 아직 쓰기를 시작하지 않은 밀린 바이트의 상한 — 진행 중 쓰기는 넣지 않는다
   */
  AsyncSocketWriter(RemoteEndpoint.Async remote, long bufferLimit, Listener listener) {
    this.remote = remote;
    this.bufferLimit = bufferLimit;
    this.listener = listener;
  }

  /** 글 하나를 넣는다. 멈췄으면 버린다. 곧바로 돌아온다. */
  void enqueue(String text) {
    boolean overflow;
    synchronized (this) {
      if (stopped) {
        return;
      }
      long bytes = utf8Length(text);
      queue.addLast(new Pending(text, bytes));
      queuedBytes += bytes;
      // 진행 중 쓰기가 없으면 곧바로 꺼내 쓰므로 밀린 것이 아니다 — 큰 메시지 하나는 넘침이 아니다.
      overflow = inFlight && queuedBytes > bufferLimit;
      if (overflow) {
        stop();
      }
    }
    if (overflow) {
      listener.overflowed();
      return;
    }
    pump();
  }

  /**
   * 넣어 둔 것을 다 쓴 뒤 닫는다 — 쓸 것이 없으면 곧바로 닫는다. 멈췄으면(한도 초과·실패) 곧바로 닫는다.
   *
   * @param close 닫기 — 거는 스레드나 완료 알림 스레드에서 불리므로 기다리지 않아야 한다
   */
  void closeAfterWrites(Runnable close) {
    synchronized (this) {
      if (!stopped && (inFlight || !queue.isEmpty())) {
        closeWhenIdle = close;
        return;
      }
    }
    close.run();
  }

  /** 멈춘다 — 넣어 둔 것은 버린다. 소켓이 닫힐 때 부른다. */
  synchronized void stop() {
    stopped = true;
    queue.clear();
    queuedBytes = 0;
    closeWhenIdle = null;
  }

  /**
   * @return 진행 중 쓰기가 시작된 때(단조 시계) — 진행 중 쓰기가 없거나 멈췄으면 -1
   */
  synchronized long inFlightSinceNanos() {
    return inFlight && !stopped ? inFlightSinceNanos : -1;
  }

  private void pump() {
    while (true) {
      Pending next;
      synchronized (this) {
        if (inFlight || stopped || queue.isEmpty()) {
          return;
        }
        next = queue.peekFirst();
        queuedBytes -= next.bytes();
        inFlight = true;
        inFlightSinceNanos = System.nanoTime();
      }
      SENDING.set(this);
      try {
        remote.sendText(next.text(), result -> completed(next, result));
      } catch (RuntimeException e) {
        // 컨테이너가 받지 않았다(닫힌 세션 등).
        synchronized (this) {
          inFlight = false;
          stop();
        }
        listener.failed();
        return;
      } finally {
        SENDING.remove();
      }
    }
  }

  private void completed(Pending done, SendResult result) {
    Runnable close = null;
    synchronized (this) {
      inFlight = false;
      if (!result.isOK()) {
        stop();
      } else if (queue.peekFirst() == done) {
        queue.pollFirst();
        if (queue.isEmpty()) {
          close = closeWhenIdle;
          closeWhenIdle = null;
        }
      }
    }
    if (!result.isOK()) {
      if (timedOut(result.getException())) {
        listener.timedOut();
      } else {
        listener.failed();
      }
      return;
    }
    listener.written(done.text());
    if (close != null) {
      close.run();
      return;
    }
    if (SENDING.get() != this) {
      pump();
    }
  }

  /** 컨테이너의 비동기 송신 제한을 넘긴 실패인지 — 원인 사슬에 소켓 시간 초과가 있다. */
  private static boolean timedOut(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof SocketTimeoutException) {
        return true;
      }
      if (cause.getCause() == cause) {
        break;
      }
    }
    return false;
  }

  /** 문자열을 UTF-8로 쓸 때의 바이트 수 — 새 배열을 만들지 않는다. */
  static long utf8Length(String text) {
    long bytes = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c < 0x80) {
        bytes += 1;
      } else if (c < 0x800) {
        bytes += 2;
      } else if (Character.isHighSurrogate(c) && i + 1 < text.length()) {
        bytes += 4;
        i++;
      } else {
        bytes += 3;
      }
    }
    return bytes;
  }
}
