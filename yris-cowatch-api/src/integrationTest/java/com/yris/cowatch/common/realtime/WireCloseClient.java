package com.yris.cowatch.common.realtime;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * 닫힘 코드를 선 위 값 그대로 받는 STOMP 클라이언트(JDK WebSocket) — 톰캣 클라이언트는 받은 1012를 1002로 바꿔 알려 주므로, 나눠 닫기처럼
 * 1012를 보는 테스트가 쓴다. 접속·구독만 한다.
 */
final class WireCloseClient implements AutoCloseable {

  /**
   * 받은 닫힘.
   *
   * @param code 선 위의 닫힘 코드
   * @param nanos 받은 시각(단조 시계)
   */
  record Closed(int code, long nanos) {}

  private static final Duration WAIT = Duration.ofSeconds(5);

  private final WebSocket socket;
  private final List<String> frames;
  private final CompletableFuture<Closed> closed;

  private WireCloseClient(WebSocket socket, List<String> frames, CompletableFuture<Closed> closed) {
    this.socket = socket;
    this.frames = frames;
    this.closed = closed;
  }

  static WireCloseClient open(int port) throws Exception {
    List<String> frames = new CopyOnWriteArrayList<>();
    CompletableFuture<Closed> closed = new CompletableFuture<>();
    WebSocket socket =
        HttpClient.newHttpClient()
            .newWebSocketBuilder()
            .buildAsync(
                URI.create("ws://localhost:" + port + "/ws"),
                new WebSocket.Listener() {
                  private final StringBuilder partial = new StringBuilder();

                  @Override
                  public CompletionStage<?> onText(
                      WebSocket webSocket, CharSequence data, boolean last) {
                    partial.append(data);
                    if (last) {
                      frames.add(partial.toString());
                      partial.setLength(0);
                    }
                    webSocket.request(1);
                    return null;
                  }

                  @Override
                  public CompletionStage<?> onClose(
                      WebSocket webSocket, int statusCode, String reason) {
                    closed.complete(new Closed(statusCode, System.nanoTime()));
                    return null;
                  }

                  @Override
                  public void onError(WebSocket webSocket, Throwable error) {
                    closed.completeExceptionally(error);
                  }
                })
            .get(5, TimeUnit.SECONDS);
    return new WireCloseClient(socket, frames, closed);
  }

  /** 접속하고 한 목적지를 구독해 RECEIPT까지 기다린다. */
  void connectAndSubscribe(String accessToken, String destination) throws Exception {
    send(
        "CONNECT\naccept-version:1.2\nhost:localhost\nAuthorization:Bearer "
            + accessToken
            + "\nheart-beat:10000,10000\n\n\0");
    awaitFrame("CONNECTED");
    send("SUBSCRIBE\nid:s-1\ndestination:" + destination + "\nreceipt:r-1\n\n\0");
    awaitFrame("RECEIPT");
  }

  private void send(String frame) throws Exception {
    socket.sendText(frame, true).get(5, TimeUnit.SECONDS);
  }

  private void awaitFrame(String command) throws Exception {
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (System.nanoTime() < deadline) {
      if (frames.stream().anyMatch(frame -> frame.startsWith(command))) {
        return;
      }
      Thread.sleep(10);
    }
    throw new AssertionError(command + " not received, got " + frames);
  }

  /** 받은 글 프레임 — 받은 순서대로. */
  List<String> frames() {
    return frames;
  }

  /** 닫힘을 받았는지. */
  boolean isClosed() {
    return closed.isDone();
  }

  Closed closed() throws Exception {
    return closed.get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
  }

  @Override
  public void close() {
    socket.abort();
  }
}
