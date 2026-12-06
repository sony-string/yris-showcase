package com.yris.cowatch.common.realtime;

import jakarta.websocket.RemoteEndpoint;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;

/**
 * 열린 소켓 표 — 수립 때 원 세션을 connectionId로 잡아 둔다. 태스크 연결 상한·연결 수 게이지·서버발 닫기·CONNECT 대기 검사가 쓴다.
 *
 * <p>STOMP 세션이 아니라 원 WebSocket 세션을 잡는 이유: 종료 코드와 사유를 정해 닫으려면 원 세션이 필요하다. 상태는 {@code CONNECT 전} →
 * {@code 연결됨} → {@code 닫는 중} → 제거다.
 */
@Component
public class SocketTable {

  /** 소켓 상태. */
  public enum State {
    /** 업그레이드는 됐고 CONNECT를 기다린다. */
    BEFORE_CONNECT,
    /** 접속 인증을 통과했다. */
    CONNECTED,
    /** 서버가 닫기로 했다 — 이 연결의 프레임은 통지 없이 버린다. */
    CLOSING
  }

  /** 소켓 하나. */
  static final class Socket {

    final WebSocketSession session;
    final long establishedNanos;
    volatile State state = State.BEFORE_CONNECT;
    volatile String closeReason;

    /** 수신 속도 상태 — 소켓과 수명을 같이 한다. 첫 셀 프레임 때 만든다. */
    private FrameRate rate;

    /**
     * 처리한 DISCONNECT의 receipt를 인코더 규칙으로 이스케이프한 값 — 이 receipt-id를 가진 RECEIPT와, 그 앞에 넘긴 구독 RECEIPT를
     * 모두 쓴 뒤 소켓을 닫는다.
     */
    volatile String disconnectReceiptId;

    /** DISCONNECT의 RECEIPT를 썼다. 소켓 잠금 안에서만 본다. */
    private boolean disconnectReceiptWritten;

    /** 송신 채널에 넘겼지만 아직 쓰지 않은 구독 RECEIPT — 이스케이프한 receipt-id별 수. 소켓 잠금 안에서만 본다. */
    private Map<String, Integer> unwrittenReceipts;

    /** RECEIPT를 다 써서 닫기로 했다 — 두 번 닫지 않는다. 소켓 잠금 안에서만 본다. */
    private boolean receiptsDone;

    /** 닫는 중으로 표시한 때(단조 시계). */
    volatile long closingSinceNanos;

    /** 닫는 중으로 너무 오래 남아 타이머가 한 번 더 닫았다 — 두 번 닫지 않는다. */
    private boolean reclosed;

    /** 스프링 STOMP 해석기가 들고 있는 아직 끝나지 않은 프레임 바이트 수 — 소켓 읽기 스레드만 쓴다. */
    volatile int pendingBytes;

    /** 해석할 수 없거나 CONNECT 전 프레임이라 ERROR로 닫기로 했다 — 뒤따르는 메시지는 스프링에 넘기지 않는다. */
    volatile boolean rejected;

    /** 이 소켓의 비동기 쓰기 — 컨테이너 세션이 아니면(단위 테스트의 가짜 세션) 없고, 그때는 거는 스레드가 곧바로 쓴다. */
    volatile AsyncSocketWriter writer;

    Socket(WebSocketSession session, long establishedNanos) {
      this.session = session;
      this.establishedNanos = establishedNanos;
    }

    /** 구독 RECEIPT를 송신 채널에 넘긴다. 닫는 중(DISCONNECT 뒤)에 넘긴 것은 세지 않는다 — 버려지는 프레임의 응답이다. */
    synchronized void receiptQueued(String receiptId) {
      if (state == State.CLOSING) {
        return;
      }
      if (unwrittenReceipts == null) {
        unwrittenReceipts = new HashMap<>();
      }
      unwrittenReceipts.merge(receiptId, 1, Integer::sum);
    }

    /**
     * RECEIPT 하나를 썼다.
     *
     * @param receiptId 쓴 글의 receipt-id(이스케이프된 그대로)
     * @return 이제 닫을 때인지 — DISCONNECT의 RECEIPT와 그 앞에 넘긴 구독 RECEIPT를 모두 썼다. 한 번만 참이다
     */
    synchronized boolean receiptWritten(String receiptId) {
      if (!disconnectReceiptWritten && receiptId.equals(disconnectReceiptId)) {
        disconnectReceiptWritten = true;
      } else if (unwrittenReceipts != null) {
        unwrittenReceipts.computeIfPresent(receiptId, (id, count) -> count == 1 ? null : count - 1);
      }
      if (!disconnectReceiptWritten
          || receiptsDone
          || (unwrittenReceipts != null && !unwrittenReceipts.isEmpty())) {
        return false;
      }
      receiptsDone = true;
      return true;
    }
  }

  /**
   * 컨테이너 텍스트 버퍼(자) — 넘는 텍스트 메시지는 컨테이너가 1009로 닫는다. 스프링 STOMP 처리기가 수립 때 이 값을 16,640자로 올리므로(SockJS 틀
   * 여유) 그 뒤에 되돌린다. SockJS를 쓰지 않고 STOMP 한도도 8,192바이트라 여유가 필요 없고, 되돌리지 않으면 연결마다 버퍼가 두 배로 잡힌다.
   */
  static final int TEXT_BUFFER_SIZE = 8192;

  /** 송신 한도(대기 바이트·쓰기 시간)를 넘겨 닫은 소켓의 지표 사유. */
  static final String SEND_LIMIT = "send-limit";

  /**
   * 닫힘 프레임 쓰기를 기다리는 상한 — 컨테이너 블로킹 송신 제한을 세션마다 이 값으로 둔다. 데이터는 비동기로 쓰므로 블로킹 송신은 닫힘 프레임뿐이다. 읽지 않는 소켓의
   * 닫기가 닫기 실행기 스레드를 이만큼만 붙잡고, 넘으면 컨테이너가 소켓을 끊는다.
   */
  static final Duration CLOSE_FRAME_WAIT = Duration.ofSeconds(2);

  /** 컨테이너(Tomcat) 블로킹 송신 제한의 세션 속성 이름 — 값은 밀리초 Long. */
  private static final String BLOCKING_SEND_TIMEOUT =
      "org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT";

  private final Map<String, Socket> sockets = new ConcurrentHashMap<>();
  private final RealtimeMetrics metrics;
  private final Duration sendTimeLimit;
  private final long sendBufferLimit;

  /** 서버발 닫기 — 닫기 실행기가 만들어질 때 건다. 걸리기 전이면 거는 스레드에서 곧바로 닫는다. */
  private volatile SessionCloser closer;

  public SocketTable(RealtimeMetrics metrics, RealtimeProperties properties) {
    this.metrics = metrics;
    this.sendTimeLimit = properties.sendTimeLimit();
    this.sendBufferLimit = properties.sendBufferLimit().toBytes();
    metrics.registry().gauge(RealtimeMetrics.CONNECTIONS, sockets, Map::size);
  }

  /** 서버발 닫기를 건다 — 비동기 쓰기의 완료 알림이 닫기를 전용 실행기에 넘길 수 있게. */
  void closeWith(SessionCloser closer) {
    this.closer = closer;
  }

  /**
   * 세션 핸들 데코레이터 — 수립 때 등록하고 텍스트 버퍼를 되돌리며, 닫힘 때 뺀다. 스프링에는 비동기로 쓰고 RECEIPT를 쓴 뒤 닫을 수 있게 감싼 세션을 넘긴다.
   */
  WebSocketHandler decorate(WebSocketHandler handler) {
    return new WebSocketHandlerDecorator(handler) {
      @Override
      public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        Socket socket = new Socket(session, System.nanoTime());
        socket.writer = asyncWriter(session, socket);
        sockets.put(session.getId(), socket);
        super.afterConnectionEstablished(new WritingSession(session, socket));
        session.setTextMessageSizeLimit(TEXT_BUFFER_SIZE);
      }

      @Override
      public void afterConnectionClosed(WebSocketSession session, CloseStatus status)
          throws Exception {
        try {
          super.afterConnectionClosed(session, status);
        } finally {
          Socket socket = sockets.remove(session.getId());
          if (socket != null) {
            if (socket.writer != null) {
              socket.writer.stop();
            }
            metrics.closed(closedReason(socket, status));
          }
        }
      }
    };
  }

  /**
   * 컨테이너 세션이면 비동기 쓰기를 만든다 — 비동기 송신 제한은 송신 시간 한도로, 블로킹 송신 제한(닫힘 프레임)은 {@link #CLOSE_FRAME_WAIT}로 둔다.
   *
   * @return 컨테이너 세션이 아니면 null
   */
  private AsyncSocketWriter asyncWriter(WebSocketSession session, Socket socket) {
    WebSocketSession inner = WebSocketSessionDecorator.unwrap(session);
    if (!(inner instanceof NativeWebSocketSession nativeSession)) {
      return null;
    }
    jakarta.websocket.Session container =
        nativeSession.getNativeSession(jakarta.websocket.Session.class);
    if (container == null) {
      return null;
    }
    container.getUserProperties().put(BLOCKING_SEND_TIMEOUT, CLOSE_FRAME_WAIT.toMillis());
    RemoteEndpoint.Async remote = container.getAsyncRemote();
    remote.setSendTimeout(sendTimeLimit.toMillis());
    return new AsyncSocketWriter(
        remote, sendBufferLimit, new WriterEvents(session.getId(), socket));
  }

  /** 비동기 쓰기의 알림 — 컨테이너 스레드에서도 불리므로 닫기는 닫기 실행기에 넘긴다. */
  private final class WriterEvents implements AsyncSocketWriter.Listener {

    private final String connectionId;
    private final Socket socket;

    WriterEvents(String connectionId, Socket socket) {
      this.connectionId = connectionId;
      this.socket = socket;
    }

    @Override
    public void written(String text) {
      afterWritten(socket, text);
    }

    @Override
    public void overflowed() {
      closeForSendLimit(connectionId, socket);
    }

    @Override
    public void timedOut() {
      closeForSendLimit(connectionId, socket);
    }

    /**
     * 끊긴·닫힌 세션의 쓰기 실패 — 닫는 중(송신 한도)으로 표시하지 않고 닫기만 한다. 컨테이너는 쓰기가 실패한 소켓을 스스로 닫아 알리지 않아, 닫지 않으면 표에
     * 남는다. 닫힘 지표는 닫는 중 사유 없이 닫힘 코드대로 센다(끊김 1006·서버 오류 1011은 other, 클라이언트가 먼저 1000·1001로 닫았으면
     * client).
     */
    @Override
    public void failed() {
      closeAgain(socket.session, CloseStatus.SERVER_ERROR);
    }
  }

  /** 글 하나를 소켓에 썼다 — receipt가 붙은 DISCONNECT를 처리한 소켓은 그 RECEIPT와 앞서 넘긴 구독 RECEIPT를 다 쓴 뒤 닫는다. */
  private void afterWritten(Socket socket, String text) {
    String receiptId = receiptIdOf(text);
    if (receiptId != null && socket.receiptWritten(receiptId)) {
      closeAgain(socket.session, CloseStatus.NORMAL);
    }
  }

  /** 송신 한도를 넘긴 소켓을 4500으로 닫는다 — 이미 닫는 중이면 닫는 중 한도가 닫는다. */
  private void closeForSendLimit(String connectionId, Socket socket) {
    SessionCloser current = closer;
    if (current != null) {
      current.close(connectionId, CloseStatus.SESSION_NOT_RELIABLE, SEND_LIMIT);
    } else if (markClosing(connectionId, SEND_LIMIT).isPresent()) {
      closeQuietly(socket.session, CloseStatus.SESSION_NOT_RELIABLE);
    }
  }

  private void closeAgain(WebSocketSession session, CloseStatus status) {
    SessionCloser current = closer;
    if (current != null) {
      current.closeAgain(session, status);
    } else {
      closeQuietly(session, status);
    }
  }

  private static void closeQuietly(WebSocketSession session, CloseStatus status) {
    try {
      session.close(status);
    } catch (IOException | RuntimeException e) {
      // 이미 끊긴 소켓이다 — 닫힘 처리는 컨테이너가 이어서 한다. 연결 단위 사건이라 로그를 남기지 않는다.
    }
  }

  /**
   * 스프링에 넘기는 세션 — 글 메시지는 이 소켓의 비동기 쓰기에 넣고 곧바로 돌아간다. 공용 송신 스레드가 읽지 않는 클라이언트의 소켓 쓰기에 묶이지 않게 한다.
   *
   * <p>스프링이 닫기를 부르면(ERROR 뒤 1002 등) 넣어 둔 것을 다 쓴 뒤에 닫는다 — 곧바로 닫으면 방금 넣은 ERROR가 나가지 못한다. 닫기는 닫기 실행기에서
   * 한다.
   *
   * <p>receipt가 붙은 DISCONNECT를 처리한 소켓은 그 receipt의 RECEIPT와, DISCONNECT 전에 넘긴 구독 RECEIPT를 모두 쓴 뒤
   * 닫는다. 스프링은 receipt가 붙은 DISCONNECT에 RECEIPT만 보내고 소켓을 열어 두어, 그 소켓이 로컬 표·하트비트 감시에서 빠진 채 태스크 연결 칸만
   * 차지하고 남는다. 구독 RECEIPT와 DISCONNECT의 응답은 세션 순서 채널 밖에서 송신 스레드 여럿으로 나가, 앞서 넘긴 구독 RECEIPT가
   * DISCONNECT의 RECEIPT보다 늦게 쓰일 수 있다. 그래서 받은 receipt를 스프링 인코더와 같은 규칙으로 이스케이프해 적어 두고 쓴 글의 receipt-id
   * 줄과 맞추며, 넘긴 구독 RECEIPT는 receipt-id별로 세어 쓴 만큼 뺀다. 끝내 쓰이지 않은 것이 남으면 닫는 중 타이머가 닫는다.
   */
  private final class WritingSession extends WebSocketSessionDecorator {

    private final Socket socket;

    WritingSession(WebSocketSession session, Socket socket) {
      super(session);
      this.socket = socket;
    }

    @Override
    public void sendMessage(WebSocketMessage<?> message) throws IOException {
      AsyncSocketWriter writer = socket.writer;
      if (writer != null && message instanceof TextMessage text && text.isLast()) {
        writer.enqueue(text.getPayload());
        return;
      }
      super.sendMessage(message);
      if (message instanceof TextMessage text) {
        afterWritten(socket, text.getPayload());
      }
    }

    @Override
    public void close() throws IOException {
      close(CloseStatus.NORMAL);
    }

    @Override
    public void close(CloseStatus status) throws IOException {
      AsyncSocketWriter writer = socket.writer;
      if (writer == null) {
        super.close(status);
        return;
      }
      writer.closeAfterWrites(() -> closeAgain(socket.session, status));
    }
  }

  private static final String RECEIPT_ID_LINE = "\nreceipt-id:";

  /** RECEIPT 프레임 글의 receipt-id(이스케이프된 그대로) — RECEIPT가 아니거나 없으면 null. */
  private static String receiptIdOf(String frame) {
    if (!frame.startsWith("RECEIPT\n")) {
      return null;
    }
    int start = frame.indexOf(RECEIPT_ID_LINE);
    if (start < 0) {
      return null;
    }
    start += RECEIPT_ID_LINE.length();
    int end = frame.indexOf('\n', start);
    return end < 0 ? null : frame.substring(start, end);
  }

  /** 스프링 STOMP 인코더가 헤더 값을 쓰는 규칙 그대로 이스케이프한다. */
  static String escapeHeaderValue(String value) {
    StringBuilder escaped = new StringBuilder(value.length() + 4);
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '\\' -> escaped.append("\\\\");
        case ':' -> escaped.append("\\c");
        case '\n' -> escaped.append("\\n");
        case '\r' -> escaped.append("\\r");
        default -> escaped.append(c);
      }
    }
    return escaped.toString();
  }

  /**
   * 닫는 중으로 오래 남은 소켓 하나.
   *
   * @param connectionId 소켓
   * @param session 원 세션
   * @param disconnected receipt가 붙은 DISCONNECT를 처리한 소켓인지 — 그 RECEIPT를 쓰지 못한 채 남았다
   */
  record StuckSocket(String connectionId, WebSocketSession session, boolean disconnected) {}

  private static String closedReason(Socket socket, CloseStatus status) {
    if (socket.closeReason != null) {
      return socket.closeReason;
    }
    int code = status.getCode();
    return code == CloseStatus.NORMAL.getCode() || code == CloseStatus.GOING_AWAY.getCode()
        ? "client"
        : "other";
  }

  /**
   * @return 열린 소켓 수(CONNECT 전 포함)
   */
  public int openCount() {
    return sockets.size();
  }

  /**
   * @return 지금 열린 소켓의 connectionId
   */
  public List<String> openIds() {
    return new ArrayList<>(sockets.keySet());
  }

  /**
   * @return 그 소켓(표에 없으면 빈 값)
   */
  Optional<Socket> socket(String connectionId) {
    return Optional.ofNullable(sockets.get(connectionId));
  }

  /** 그 소켓의 수신 속도 상태 — 없으면 만든다. 소켓 표에 없는 세션(닫힘 정리 뒤 순서 줄에 남은 프레임)이면 빈 값이고 상태를 새로 만들지 않는다. */
  Optional<FrameRate> frameRate(String connectionId, Supplier<FrameRate> create) {
    Socket socket = sockets.get(connectionId);
    if (socket == null) {
      return Optional.empty();
    }
    synchronized (socket) {
      if (socket.rate == null) {
        socket.rate = create.get();
      }
      return Optional.of(socket.rate);
    }
  }

  /**
   * @return 수신 속도 상태를 가진 소켓 수
   */
  int frameRateCount() {
    int count = 0;
    for (Socket socket : sockets.values()) {
      synchronized (socket) {
        if (socket.rate != null) {
          count++;
        }
      }
    }
    return count;
  }

  /** 처리한 DISCONNECT의 receipt를 적어 둔다 — 그 RECEIPT와, 그 앞에 넘긴 구독 RECEIPT를 모두 쓴 뒤 닫는다. */
  void closeAfterReceipt(String connectionId, String receipt) {
    Socket socket = sockets.get(connectionId);
    if (socket != null) {
      socket.disconnectReceiptId = escapeHeaderValue(receipt);
    }
  }

  /** 구독 RECEIPT를 송신 채널에 넘긴다고 적는다 — receipt가 붙은 DISCONNECT를 처리한 소켓은 이것까지 쓴 뒤에 닫는다. */
  void receiptQueued(String connectionId, String receiptId) {
    Socket socket = sockets.get(connectionId);
    if (socket != null) {
      socket.receiptQueued(escapeHeaderValue(receiptId));
    }
  }

  void markConnected(String connectionId) {
    Socket socket = sockets.get(connectionId);
    if (socket != null && socket.state == State.BEFORE_CONNECT) {
      socket.state = State.CONNECTED;
    }
  }

  /**
   * 닫는 중으로 표시한다. 이미 닫는 중이면 아무것도 하지 않는다.
   *
   * @param reason 지표 {@code closed}의 사유 — null이면 닫힘 코드로 정한다(클라이언트 1000·1001은 {@code client}, 나머지는
   *     {@code other})
   * @return 이번에 표시했으면 그 원 세션
   */
  Optional<WebSocketSession> markClosing(String connectionId, String reason) {
    Socket socket = sockets.get(connectionId);
    if (socket == null) {
      return Optional.empty();
    }
    synchronized (socket) {
      if (socket.state == State.CLOSING) {
        return Optional.empty();
      }
      socket.state = State.CLOSING;
      socket.closeReason = reason;
      socket.closingSinceNanos = System.nanoTime();
    }
    return Optional.of(socket.session);
  }

  /**
   * @return 서버가 닫기로 한 소켓인지
   */
  public boolean isClosing(String connectionId) {
    Socket socket = sockets.get(connectionId);
    return socket != null && socket.state == State.CLOSING;
  }

  /**
   * 닫는 중으로 표시한 지 한도가 지나도록 남은 소켓을 고른다 — 한 소켓은 한 번만 고른다.
   *
   * @param timeoutNanos 닫는 중 한도
   * @param nowNanos 지금(단조 시계)
   */
  List<StuckSocket> stuckClosing(long timeoutNanos, long nowNanos) {
    List<StuckSocket> stuck = new ArrayList<>();
    sockets.forEach(
        (id, socket) -> {
          synchronized (socket) {
            if (socket.state == State.CLOSING
                && !socket.reclosed
                && nowNanos - socket.closingSinceNanos >= timeoutNanos) {
              socket.reclosed = true;
              stuck.add(new StuckSocket(id, socket.session, socket.disconnectReceiptId != null));
            }
          }
        });
    return stuck;
  }

  /**
   * 진행 중 쓰기가 한도가 지나도록 끝나지 않은 소켓 — 닫는 중인 소켓은 뺀다(닫는 중 한도가 따로 닫는다).
   *
   * @param limitNanos 송신 시간 한도
   * @param nowNanos 지금(단조 시계)
   */
  List<String> slowWriters(long limitNanos, long nowNanos) {
    List<String> slow = new ArrayList<>();
    sockets.forEach(
        (id, socket) -> {
          AsyncSocketWriter writer = socket.writer;
          if (writer == null || socket.state == State.CLOSING) {
            return;
          }
          long since = writer.inFlightSinceNanos();
          if (since >= 0 && nowNanos - since >= limitNanos) {
            slow.add(id);
          }
        });
    return slow;
  }

  /**
   * @param timeoutNanos CONNECT 대기 한도
   * @param nowNanos 지금(단조 시계)
   * @return 한도가 지나도록 CONNECT가 없는 소켓
   */
  List<String> waitingTooLong(long timeoutNanos, long nowNanos) {
    List<String> stale = new ArrayList<>();
    sockets.forEach(
        (id, socket) -> {
          if (socket.state == State.BEFORE_CONNECT
              && nowNanos - socket.establishedNanos >= timeoutNanos) {
            stale.add(id);
          }
        });
    return stale;
  }
}
