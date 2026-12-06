package com.yris.cowatch.common.realtime;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * 원문 STOMP 프레임 클라이언트 — 접속 헤더(하트비트·{@code x-client})·프레임 모양·종료 코드를 테스트가 직접 다룬다.
 *
 * <p>받은 프레임은 지우지 않고 모두 쌓는다 — 「오지 않음」·「한 번만」을 셀 수 있게. 서버 하트비트(빈 줄)는 쌓지 않는다.
 */
final class StompTestClient implements AutoCloseable {

  /**
   * 받은 프레임 하나.
   *
   * @param command 명령
   * @param headers 헤더
   * @param body 본문
   */
  record Frame(String command, Map<String, String> headers, String body) {

    String header(String name) {
      return headers.get(name);
    }

    boolean is(String expectedCommand) {
      return command.equals(expectedCommand);
    }
  }

  private static final Duration WAIT = Duration.ofSeconds(5);

  final WebSocketSession session;
  final List<Frame> frames;
  final CompletableFuture<CloseStatus> closed;
  private final long[] closedAt;
  private ScheduledExecutorService heartbeats;

  private StompTestClient(
      WebSocketSession session,
      List<Frame> frames,
      CompletableFuture<CloseStatus> closed,
      long[] closedAt) {
    this.session = session;
    this.frames = frames;
    this.closed = closed;
    this.closedAt = closedAt;
  }

  /** WebSocket만 연다(CONNECT 전). */
  static StompTestClient open(int port, WebSocketHttpHeaders headers) throws Exception {
    return open(port, "/ws", headers);
  }

  /** 그 엔드포인트로 WebSocket만 연다(CONNECT 전) — 티어표 엔드포인트는 {@code /v1/tier-ws}다. */
  static StompTestClient open(int port, String path, WebSocketHttpHeaders headers)
      throws Exception {
    CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
    long[] closedAt = new long[1];
    List<Frame> received = new CopyOnWriteArrayList<>();
    StandardWebSocketClient client = new StandardWebSocketClient();
    WebSocketSession session =
        client
            .execute(
                new TextWebSocketHandler() {
                  @Override
                  protected void handleTextMessage(WebSocketSession s, TextMessage message) {
                    Frame frame = parse(message.getPayload());
                    if (frame != null) {
                      received.add(frame);
                    }
                  }

                  @Override
                  public void afterConnectionClosed(WebSocketSession s, CloseStatus status) {
                    closedAt[0] = System.nanoTime();
                    closed.complete(status);
                  }
                },
                headers,
                URI.create("ws://localhost:" + port + path))
            .get(5, TimeUnit.SECONDS);
    return new StompTestClient(session, received, closed, closedAt);
  }

  static StompTestClient open(int port) throws Exception {
    return open(port, new WebSocketHttpHeaders());
  }

  static Frame parse(String text) {
    String trimmed = text;
    int nul = trimmed.indexOf('\0');
    if (nul >= 0) {
      trimmed = trimmed.substring(0, nul);
    }
    if (trimmed.isBlank()) {
      return null;
    }
    int bodyStart = trimmed.indexOf("\n\n");
    String head = bodyStart < 0 ? trimmed : trimmed.substring(0, bodyStart);
    String body = bodyStart < 0 ? "" : trimmed.substring(bodyStart + 2);
    String[] lines = head.split("\n");
    Map<String, String> headers = new LinkedHashMap<>();
    for (int i = 1; i < lines.length; i++) {
      int colon = lines[i].indexOf(':');
      if (colon > 0) {
        headers.putIfAbsent(lines[i].substring(0, colon), lines[i].substring(colon + 1));
      }
    }
    return new Frame(lines[0].strip(), headers, body);
  }

  void sendRaw(String frame) throws Exception {
    session.sendMessage(new TextMessage(frame.getBytes(StandardCharsets.UTF_8)));
  }

  /** 명령·헤더·본문으로 프레임을 보낸다. */
  void send(String command, Map<String, String> headers, String body) throws Exception {
    StringBuilder frame = new StringBuilder(command).append('\n');
    headers.forEach((name, value) -> frame.append(name).append(':').append(value).append('\n'));
    frame.append('\n').append(body == null ? "" : body).append('\0');
    sendRaw(frame.toString());
  }

  /** CONNECT를 보내고 CONNECTED 또는 ERROR를 기다린다. heartbeat·xClient가 null이면 헤더를 싣지 않는다. */
  Frame connect(String authorization, String heartbeat, String xClient) throws Exception {
    sendConnect(authorization, heartbeat, xClient);
    return await(f -> f.is("CONNECTED") || f.is("ERROR"));
  }

  /** 헤더를 더 실은 CONNECT를 보내고 CONNECTED 또는 ERROR를 기다린다. */
  Frame connectWithHeaders(String authorization, String heartbeat, Map<String, String> extra)
      throws Exception {
    Map<String, String> headers = connectHeaders(authorization, heartbeat, null);
    headers.putAll(extra);
    send("CONNECT", headers, null);
    return await(f -> f.is("CONNECTED") || f.is("ERROR"));
  }

  /** CONNECT를 보내기만 한다 — 여러 연결의 CONNECT를 한꺼번에 보낼 때 쓴다. */
  void sendConnect(String authorization, String heartbeat, String xClient) throws Exception {
    send("CONNECT", connectHeaders(authorization, heartbeat, xClient), null);
  }

  private static Map<String, String> connectHeaders(
      String authorization, String heartbeat, String xClient) {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("accept-version", "1.2");
    headers.put("host", "localhost");
    if (authorization != null) {
      headers.put("Authorization", authorization);
    }
    if (heartbeat != null) {
      headers.put("heart-beat", heartbeat);
    }
    if (xClient != null) {
      headers.put("x-client", xClient);
    }
    return headers;
  }

  /** 대체 토큰·하트비트 10000으로 접속한다. */
  Frame connect(String accessToken) throws Exception {
    return connect("Bearer " + accessToken, "10000,10000", null);
  }

  void subscribe(String id, String destination, String receipt) throws Exception {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("id", id);
    headers.put("destination", destination);
    if (receipt != null) {
      headers.put("receipt", receipt);
    }
    send("SUBSCRIBE", headers, null);
  }

  /** 구독하고 RECEIPT를 기다린다. */
  void subscribeConfirmed(String id, String destination) throws Exception {
    String receipt = "r-" + id;
    subscribe(id, destination, receipt);
    awaitReceipt(receipt);
  }

  void unsubscribe(String id) throws Exception {
    send("UNSUBSCRIBE", Map.of("id", id), null);
  }

  void sendTo(String destination, String requestId, String body) throws Exception {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("destination", destination);
    headers.put("content-type", "application/json");
    if (requestId != null) {
      headers.put("x-request-id", requestId);
    }
    send("SEND", headers, body);
  }

  Frame awaitReceipt(String receiptId) throws Exception {
    return await(f -> f.is("RECEIPT") && receiptId.equals(f.header("receipt-id")));
  }

  /** 조건에 맞는 프레임이 올 때까지 기다린다(지우지 않는다). */
  Frame await(Predicate<Frame> matcher) throws Exception {
    return await(matcher, WAIT);
  }

  Frame await(Predicate<Frame> matcher, Duration wait) throws Exception {
    long deadline = System.nanoTime() + wait.toNanos();
    while (System.nanoTime() < deadline) {
      for (Frame frame : frames) {
        if (matcher.test(frame)) {
          return frame;
        }
      }
      Thread.sleep(10);
    }
    throw new AssertionError("frame not received within " + wait + ", got " + frames);
  }

  /** 조건에 맞는 프레임 수. */
  long count(Predicate<Frame> matcher) {
    return frames.stream().filter(matcher).count();
  }

  /** 그 목적지로 온 MESSAGE 본문. */
  List<String> messages(String destination) {
    List<String> bodies = new ArrayList<>();
    frames.stream()
        .filter(f -> f.is("MESSAGE") && destination.equals(f.header("destination")))
        .forEach(f -> bodies.add(f.body()));
    return bodies;
  }

  static Predicate<Frame> errorOfType(String type) {
    return f ->
        f.is("MESSAGE")
            && "/user/queue/errors".equals(f.header("destination"))
            && f.body().contains("\"type\":\"" + type + "\"");
  }

  static Predicate<Frame> roomNotice(String type) {
    return f ->
        f.is("MESSAGE")
            && "/user/queue/room".equals(f.header("destination"))
            && f.body().contains("\"type\":\"" + type + "\"");
  }

  static Predicate<Frame> receipt(String receiptId) {
    return f -> f.is("RECEIPT") && receiptId.equals(f.header("receipt-id"));
  }

  /** 서버가 닫을 때까지 기다린다. */
  CloseStatus closeStatus(Duration wait) throws Exception {
    return closed.get(wait.toMillis(), TimeUnit.MILLISECONDS);
  }

  /** 닫힘을 받은 시각(단조 시계 나노초) — {@link #closeStatus}가 돌아온 뒤에 읽는다. */
  long closedNanos() {
    return closedAt[0];
  }

  /** 보내다 닫혀 있으면 조용히 그만둔다 — 서버가 닫는 순간을 재는 테스트용. */
  boolean trySendTo(String destination, String requestId, String body) {
    try {
      sendTo(destination, requestId, body);
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  boolean isOpen() {
    return session.isOpen() && !closed.isDone();
  }

  /** 마지막으로 보낸 클라이언트 하트비트의 때(단조 시계) — 보낸 적이 없으면 0. */
  private volatile long lastHeartbeatNanos;

  /** 클라이언트 하트비트(빈 줄)를 주기로 보낸다. */
  void keepAlive(Duration interval) {
    heartbeats =
        Executors.newSingleThreadScheduledExecutor(
            r -> {
              Thread t = new Thread(r, "test-heartbeat");
              t.setDaemon(true);
              return t;
            });
    heartbeats.scheduleAtFixedRate(
        () -> {
          try {
            if (session.isOpen()) {
              session.sendMessage(new TextMessage("\n"));
              lastHeartbeatNanos = System.nanoTime();
            }
          } catch (Exception ignored) {
            // 닫힌 뒤다.
          }
        },
        interval.toMillis(),
        interval.toMillis(),
        TimeUnit.MILLISECONDS);
  }

  /** 클라이언트 하트비트를 멈춘다 — 조용히 끊긴 클라이언트를 흉내 낸다. */
  void stopKeepAlive() {
    if (heartbeats != null) {
      heartbeats.shutdownNow();
      try {
        heartbeats.awaitTermination(1, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /** 마지막으로 보낸 클라이언트 하트비트의 때 — {@link #stopKeepAlive()} 뒤에 읽으면 그 뒤로 더 보내지 않는다. */
  long lastHeartbeatNanos() {
    return lastHeartbeatNanos;
  }

  @Override
  public void close() {
    if (heartbeats != null) {
      heartbeats.shutdownNow();
    }
    try {
      if (session.isOpen()) {
        session.close();
      }
    } catch (Exception ignored) {
      // 이미 닫혔다.
    }
  }
}
