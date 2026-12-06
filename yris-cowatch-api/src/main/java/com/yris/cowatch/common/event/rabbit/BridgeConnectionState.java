package com.yris.cowatch.common.event.rabbit;

import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 브로커 연결 두 개의 상태 — 소비 연결(선언·바인드·소비)과 발행 연결(실시간·제어 발행).
 *
 * <p>둘을 따로 본다. 브로커가 자원이 모자라 발행을 막아도 소비 연결은 막히지 않아서, 강퇴·종료 명령은 계속 받아야 한다.
 *
 * <p>연결 세대는 소비 연결이 생기거나 닫힐 때마다 오른다. 방 바인딩은 「몇 세대에서 확인했나」를 적어 두고 지금 세대와 같을 때만 확인된 것으로 본다 — 이 서버의 큐는
 * 연결에 묶여 있어 연결이 바뀌면 바인딩이 전부 사라지기 때문이다.
 *
 * <p>둘 다 끊김에서 시작한다. 어느 연결 객체의 사건인지는 객체 자체로 가린다 — 이미 바뀐 옛 연결의 닫힘 통지가 늦게 와도 지금 연결의 상태를 건드리지 않는다.
 */
@Slf4j
@Component
@Profile("!stub")
public class BridgeConnectionState {

  /** 발행 연결 상태. */
  public enum Publish {
    /** 연결이 없다 — 실시간 발행은 버리고 제어 발행은 곧바로 실패한다. */
    DISCONNECTED,
    /** 보낼 수 있다. */
    CONNECTED,
    /** 브로커가 발행을 막았다(메모리·디스크 부족) — 연결은 살아 있다. */
    BLOCKED
  }

  private final AtomicLong generation = new AtomicLong();
  private final Object monitor = new Object();
  private Object consumeConnection;
  private Object publishConnection;
  private volatile boolean consumeConnected;
  private volatile Publish publish = Publish.DISCONNECTED;
  private volatile boolean stopping;

  public BridgeConnectionState(BridgeMetrics metrics) {
    metrics.connected("consume", this, state -> state.consumeConnected ? 1 : 0);
    metrics.connected("publish", this, state -> state.publish == Publish.DISCONNECTED ? 0 : 1);
  }

  /** 지금 연결 세대. */
  public long generation() {
    return generation.get();
  }

  public boolean consumeConnected() {
    return consumeConnected;
  }

  public Publish publish() {
    return publish;
  }

  /** 종료 단계에 들어갔는지 — 들어간 뒤로는 새로 묶거나 풀지 않는다(이 서버의 큐가 연결과 함께 곧 사라진다). */
  public boolean stopping() {
    return stopping;
  }

  void stopping(boolean value) {
    stopping = value;
  }

  /**
   * @return 지금 소비 연결(클라이언트 연결 객체) — 없으면 null
   */
  Object consumeConnection() {
    synchronized (monitor) {
      return consumeConnection;
    }
  }

  /**
   * @return 지금 발행 연결(클라이언트 연결 객체) — 없으면 null
   */
  Object publishConnection() {
    synchronized (monitor) {
      return publishConnection;
    }
  }

  /**
   * 소비 연결이 생겼다.
   *
   * @param connection 그 연결 객체
   */
  void consumeOpened(Object connection) {
    synchronized (monitor) {
      consumeConnection = connection;
      generation.incrementAndGet();
      consumeConnected = true;
    }
  }

  /**
   * 소비 연결이 닫혔다 — 지금 연결의 통지일 때만 끊김으로 두고 세대를 올린다.
   *
   * @return 상태가 바뀌었는지
   */
  boolean consumeClosed(Object connection, String cause) {
    synchronized (monitor) {
      if (connection == null || connection != consumeConnection) {
        return false;
      }
      consumeConnection = null;
      generation.incrementAndGet();
      consumeConnected = false;
    }
    logDisconnected("consume", cause);
    return true;
  }

  /** 발행 연결이 생겼다. */
  void publishOpened(Object connection) {
    synchronized (monitor) {
      publishConnection = connection;
      publish = Publish.CONNECTED;
    }
  }

  /**
   * 발행 연결이 닫혔다 — 지금 연결의 통지일 때만.
   *
   * @return 상태가 바뀌었는지
   */
  boolean publishClosed(Object connection, String cause) {
    synchronized (monitor) {
      if (connection == null || connection != publishConnection) {
        return false;
      }
      publishConnection = null;
      publish = Publish.DISCONNECTED;
    }
    logDisconnected("publish", cause);
    return true;
  }

  /** 브로커가 발행 연결을 막았다. 소비 연결의 통지는 무시한다. */
  void blocked(Object connection) {
    synchronized (monitor) {
      if (connection != null && connection == publishConnection && publish == Publish.CONNECTED) {
        publish = Publish.BLOCKED;
      }
    }
  }

  /** 막힘이 풀렸다. */
  void unblocked(Object connection) {
    synchronized (monitor) {
      if (connection != null && connection == publishConnection && publish == Publish.BLOCKED) {
        publish = Publish.CONNECTED;
      }
    }
  }

  private static void logDisconnected(String connection, String cause) {
    log.atWarn()
        .setMessage("bridge.disconnected")
        .addKeyValue("connection", connection)
        .addKeyValue("cause", cause)
        .log();
  }
}
