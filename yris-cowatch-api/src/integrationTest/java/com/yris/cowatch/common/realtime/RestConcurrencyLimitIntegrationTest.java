package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.RawHttp;
import com.yris.cowatch.testsupport.TestTokens;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.apache.tomcat.util.threads.ThreadPoolExecutor;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.test.context.TestPropertySource;

/**
 * REST 동시 처리 상한 — 본문을 덜 보낸 REST 요청이 요청 스레드를 붙잡아도 실시간 몫이 남는지.
 *
 * <p>운영 비율(요청 스레드 200 · REST 상한 150 · 붙잡는 요청 230)을 1/10로 줄여 돈다 — 요청 스레드 20 · 상한 15 · 붙잡는 요청 23.
 * REST 몫과 실시간 몫의 비율이 같으면 같은 현상을 본다. 붙잡는 요청은 {@code Content-Length} 100에 본문 1바이트만 보내 컨트롤러가 본문을 읽는
 * 자리에서 스레드를 쥐고 기다리게 한다.
 *
 * <p>본문을 읽지 않고 끝나는 요청에 본문을 덜 보내면 Tomcat이 응답 뒤 남은 본문을 기다리며 스레드를 붙잡는다 — 상한을 지난 뒤의 일이라 상한이 막지 못한다. 그런
 * 요청은 응답 뒤 연결이 닫히고, 본문이 없거나 다 읽은 요청은 연결을 그대로 다시 쓰는지도 본다.
 */
@TestPropertySource(
    properties = {"server.tomcat.threads.max=20", "yris.realtime.rest-max-concurrent=15"})
class RestConcurrencyLimitIntegrationTest extends RealtimeTestSupport {

  private static final Logger LOG =
      LoggerFactory.getLogger(RestConcurrencyLimitIntegrationTest.class);

  private static final int LIMIT = 15;
  private static final int HELD = 23;
  private static final String IN_FLIGHT = "yris.web.in-flight";
  private static final String REJECTED = "yris.web.busy.rejected";

  @Autowired WebServerApplicationContext webServer;

  /** 본문을 덜 보낸 요청들 — 닫으면 서버가 본문 읽기에서 끊김을 보고 요청을 끝낸다. */
  private static final class HeldRequests implements AutoCloseable {

    private final List<Socket> sockets = new ArrayList<>();

    HeldRequests(int port, String roomId, int count) throws IOException {
      String token = TestTokens.access(UUID.randomUUID());
      for (int i = 0; i < count; i++) {
        Socket socket = new Socket(InetAddress.getLoopbackAddress(), port);
        sockets.add(socket);
        OutputStream out = socket.getOutputStream();
        out.write(
            ("POST /v1/rooms/"
                    + roomId
                    + "/join HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer "
                    + token
                    + "\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n{")
                .getBytes(StandardCharsets.US_ASCII));
        out.flush();
      }
    }

    @Override
    public void close() {
      for (Socket socket : sockets) {
        try {
          socket.close();
        } catch (IOException ignored) {
          // 이미 닫혔다.
        }
      }
    }
  }

  /** 본문을 읽지 않고 끝나는 요청. 상한이 세는 요청은 한꺼번에 몰리면 일부가 503으로 거절될 수 있다 — 그 응답도 같은 조건(닫힘·스레드 반환)을 본다. */
  enum Unread {
    UNAUTHENTICATED_JOIN("POST", "/v1/rooms/%s/join", 401, true, Duration.ZERO),
    LOBBY_GET("GET", "/v1/visitors/rooms", 200, true, Duration.ofMillis(30)),
    ACTUATOR_POST("POST", "/actuator/health", 405, false, Duration.ZERO),
    REALTIME_POST("POST", "/ws", 405, false, Duration.ZERO);

    private final String method;
    private final String target;
    private final int status;
    private final boolean counted;
    private final Duration gap;

    Unread(String method, String target, int status, boolean counted, Duration gap) {
      this.method = method;
      this.target = target;
      this.status = status;
      this.counted = counted;
      this.gap = gap;
    }

    List<Integer> answers() {
      return counted ? List.of(status, 503) : List.of(status);
    }

    String target(String roomId) {
      return target.formatted(roomId);
    }
  }

  /** 연결 하나 위의 HTTP/1.1 — 요청을 글자 그대로 보내고 응답을 하나씩 본문까지 읽는다. */
  private static final class Http11Connection implements AutoCloseable {

    /**
     * 응답 하나.
     *
     * @param status 상태 코드
     * @param headers 헤더 — 이름은 소문자
     */
    record Reply(int status, Map<String, String> headers) {}

    private final Socket socket;
    private final InputStream in;

    Http11Connection(int port) throws IOException {
      socket = new Socket(InetAddress.getLoopbackAddress(), port);
      socket.setSoTimeout(5_000);
      in = new BufferedInputStream(socket.getInputStream());
    }

    /**
     * 요청 하나를 보낸다 — {@code Content-Length}는 붙이지 않으니 본문이 있으면 헤더 줄로 싣는다.
     *
     * <p>머리와 본문을 한 번에 쓴다. 나눠 쓰면 본문 바이트가 따로 도착해 서버가 머리만 읽은 뒤 커널 수신 버퍼에 남고, 서버가 읽지 않은 바이트를 둔 채 연결을
     * 닫으면 FIN 대신 RST가 나가 응답 읽기와 닫힘 확인이 흔들린다.
     */
    void send(String method, String target, String body, String... headerLines) throws IOException {
      StringBuilder head = new StringBuilder();
      head.append(method).append(' ').append(target).append(" HTTP/1.1\r\nHost: localhost\r\n");
      for (String line : headerLines) {
        head.append(line).append("\r\n");
      }
      head.append("\r\n");
      if (body != null) {
        head.append(body);
      }
      OutputStream out = socket.getOutputStream();
      out.write(head.toString().getBytes(StandardCharsets.UTF_8));
      out.flush();
    }

    /** 본문만 따로 보낸다 — 머리를 먼저 보낸 요청의 뒤를 잇는다. */
    void sendBody(String body) throws IOException {
      OutputStream out = socket.getOutputStream();
      out.write(body.getBytes(StandardCharsets.UTF_8));
      out.flush();
    }

    /** 응답 하나를 본문까지 읽는다 — {@code Content-Length}와 chunked를 안다. */
    Reply read() throws IOException {
      int status = Integer.parseInt(line().split(" ")[1]);
      Map<String, String> headers = new LinkedHashMap<>();
      for (String line = line(); !line.isEmpty(); line = line()) {
        int colon = line.indexOf(':');
        headers.put(
            line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
            line.substring(colon + 1).trim());
      }
      if ("chunked".equalsIgnoreCase(headers.get("transfer-encoding"))) {
        for (int size = chunkSize(); size > 0; size = chunkSize()) {
          in.readNBytes(size);
          line();
        }
        line();
      } else if (headers.containsKey("content-length")) {
        in.readNBytes(Integer.parseInt(headers.get("content-length")));
      }
      return new Reply(status, headers);
    }

    /**
     * 서버가 연결을 닫았는지 — 닫혔으면 곧바로 끝을 읽고, 열려 있으면 읽기 제한 시간 뒤 false. 서버가 읽지 않은 바이트를 둔 채 닫아 RST가 와도 닫힌 것이다.
     */
    boolean closedByServer() throws IOException {
      try {
        return in.read() == -1;
      } catch (SocketTimeoutException stillOpen) {
        return false;
      } catch (SocketException reset) {
        return true;
      }
    }

    private int chunkSize() throws IOException {
      return Integer.parseInt(line().trim(), 16);
    }

    private String line() throws IOException {
      ByteArrayOutputStream buffer = new ByteArrayOutputStream();
      for (int b = in.read(); b != '\n'; b = in.read()) {
        if (b < 0) {
          throw new EOFException("응답 중간에 연결이 닫혔다");
        }
        if (b != '\r') {
          buffer.write(b);
        }
      }
      return buffer.toString(StandardCharsets.ISO_8859_1);
    }

    @Override
    public void close() {
      try {
        socket.close();
      } catch (IOException ignored) {
        // 이미 닫혔다.
      }
    }
  }

  /** 지금 요청을 처리 중인 Tomcat 요청 스레드 수 — 상한 필터와 무관하게 잰다. */
  private int busyRequestThreads() {
    TomcatWebServer tomcat = (TomcatWebServer) webServer.getWebServer();
    return ((ThreadPoolExecutor)
            tomcat.getTomcat().getConnector().getProtocolHandler().getExecutor())
        .getActiveCount();
  }

  private double inFlight() {
    return meters.get(IN_FLIGHT).gauge().value();
  }

  /** 붙잡은 요청이 스레드를 쥘 때까지 기다린다 — 상한이 있으면 상한까지, 없으면 스레드 전부. */
  private void awaitHeld() {
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .pollInterval(Duration.ofMillis(10))
        .until(() -> busyRequestThreads() >= LIMIT);
  }

  /** U1 개인 큐로 알림을 한꺼번에 보내고 저마다 도착까지 걸린 ms를 돌려준다. 오지 않으면 -1. */
  private long[] notifyU1(StompTestClient u1, String tag, int count, Duration wait)
      throws InterruptedException {
    long[] sentAt = new long[count];
    long[] latency = new long[count];
    Arrays.fill(latency, -1);
    for (int i = 0; i < count; i++) {
      sentAt[i] = System.nanoTime();
      messaging.convertAndSendToUser(
          U1.toString(), "/queue/room", Map.of("probe", tag + "-" + i + "-end"));
    }
    long deadline = System.nanoTime() + wait.toNanos();
    while (System.nanoTime() < deadline) {
      boolean all = true;
      for (int i = 0; i < count; i++) {
        if (latency[i] >= 0) {
          continue;
        }
        String marker = tag + "-" + i + "-end";
        if (u1.frames.stream().anyMatch(f -> f.is("MESSAGE") && f.body().contains(marker))) {
          latency[i] = (System.nanoTime() - sentAt[i]) / 1_000_000;
        } else {
          all = false;
        }
      }
      if (all) {
        break;
      }
      Thread.sleep(1);
    }
    return latency;
  }

  @Test
  @DisplayName(
      "REST 요청이 상한까지 스레드를 붙잡은 동안에도 개인 큐 알림 20개가 모두 100ms 안에 오고 연결이 유지되며, 새 REST는 50ms 안에 503"
          + " server-busy, 헬스는 200, 새 연결은 CONNECTED, 처리 중 수는 상한이다")
  void realtimeSurvivesSaturatedRest() throws Exception {
    String roomId = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.keepAlive(Duration.ofSeconds(5));
    notifyU1(u1, "warm", 20, Duration.ofSeconds(5));
    double sendLimitBefore = counter("yris.realtime.closed", "reason", SocketTable.SEND_LIMIT);
    double rejectedBefore = counter(REJECTED);

    try (HeldRequests held = new HeldRequests(port, roomId, HELD)) {
      awaitHeld();
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> inFlight() == LIMIT && counter(REJECTED) - rejectedBefore == HELD - LIMIT);

      long[] latency = notifyU1(u1, "held", 20, Duration.ofSeconds(2));
      LOG.info(
          "case75 notifyLatencyMs={} maxNotifyMs={}",
          Arrays.toString(latency),
          Arrays.stream(latency).max().orElse(-1));
      assertThat(Arrays.stream(latency).boxed().toList())
          .as("알림 도착 ms(-1은 안 옴)")
          .allSatisfy(ms -> assertThat(ms).isBetween(0L, 100L));
      Awaitility.await()
          .alias("넘쳐 거절된 요청은 남은 본문을 기다리며 스레드를 붙잡지 않는다")
          .atMost(Duration.ofSeconds(2))
          .until(() -> busyRequestThreads() == LIMIT);

      long restStarted = System.nanoTime();
      RawHttp.Response rest =
          RawHttp.get(port, "/v1/visitors/rooms", "Origin: http://localhost:5173");
      long restMs = (System.nanoTime() - restStarted) / 1_000_000;
      LOG.info("case75 rest503Ms={} restStatus={}", restMs, rest.status());
      assertThat(rest.status()).isEqualTo(503);
      assertThat(restMs).as("새 REST 응답 ms").isLessThanOrEqualTo(50);
      assertThat(rest.headers().get("content-type")).startsWith("application/problem+json");
      assertThat(rest.headers().get("cache-control")).isEqualTo("no-store");
      assertThat(rest.headers())
          .as("교차 출처 웹이 503을 읽을 수 있다")
          .containsKey("access-control-allow-origin");
      assertThat(json(rest.body()).get("type").asString()).isEqualTo("server-busy");
      assertThat(json(rest.body()).get("status").asInt()).isEqualTo(503);

      assertThat(RawHttp.get(port, "/actuator/health").status()).isEqualTo(200);
      assertThat(open().connect(TestTokens.access(U2)).command()).isEqualTo("CONNECTED");
      assertThat(inFlight()).isEqualTo(LIMIT);
      assertThat(counter(REJECTED) - rejectedBefore).isEqualTo(HELD - LIMIT + 1);
      assertThat(u1.isOpen()).isTrue();
      assertThat(counter("yris.realtime.closed", "reason", SocketTable.SEND_LIMIT))
          .isEqualTo(sendLimitBefore);
    }
  }

  @Test
  @DisplayName("붙잡은 요청이 모두 끝나면 처리 중 수가 0으로 돌아오고 새 REST는 200이다")
  void limitClearsAfterHeldRequestsEnd() throws Exception {
    String roomId = createRoomWithU1U2();
    try (HeldRequests held = new HeldRequests(port, roomId, HELD)) {
      awaitHeld();
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> inFlight() == LIMIT);
    }

    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> inFlight() == 0);
    RawHttp.Response rest = RawHttp.get(port, "/v1/visitors/rooms");

    assertThat(rest.status()).isEqualTo(200);
    assertThat(inFlight()).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(Unread.class)
  @DisplayName(
      "본문을 덜 보낸 요청이 본문을 읽지 않고 끝나면 응답 뒤 연결이 닫히고 요청 스레드가 묶이지 않는다 — 그동안 알림 20개가 100ms 안에 오고 헬스"
          + " 200, 새 REST 200 또는 503")
  void unreadBodiesDoNotHoldThreads(Unread unread) throws Exception {
    String roomId = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.keepAlive(Duration.ofSeconds(5));
    notifyU1(u1, "warm", 20, Duration.ofSeconds(5));
    double sendLimitBefore = counter("yris.realtime.closed", "reason", SocketTable.SEND_LIMIT);
    List<Http11Connection> connections = new ArrayList<>();
    try {
      long started = System.nanoTime();
      List<Long> sentAt = new ArrayList<>();
      for (int i = 0; i < HELD; i++) {
        Http11Connection connection = new Http11Connection(port);
        connections.add(connection);
        connection.send(
            unread.method,
            unread.target(roomId),
            "{",
            "Content-Type: application/json",
            "Content-Length: 100");
        sentAt.add(System.nanoTime());
        Thread.sleep(unread.gap.toMillis());
      }
      // 연결을 차례로 읽으므로 앞 연결을 읽는 동안 뒤 연결의 닫힘은 늦게 보인다. 보낸 뒤 닫히기까지의 시간은 그 가운데 가장 짧은 값이 실제에 가장
      // 가깝다. 몰림으로 거절된 503은 기다리지 않고 닫히니 뺀다.
      Map<Integer, Integer> statuses = new LinkedHashMap<>();
      long closeAfterSendMs = Long.MAX_VALUE;
      for (int i = 0; i < HELD; i++) {
        Http11Connection connection = connections.get(i);
        int status = connection.read().status();
        statuses.merge(status, 1, Integer::sum);
        assertThat(status).isIn(unread.answers());
        assertThat(connection.closedByServer()).as("응답 뒤 연결이 닫힌다").isTrue();
        if (status == unread.status) {
          closeAfterSendMs =
              Math.min(closeAfterSendMs, (System.nanoTime() - sentAt.get(i)) / 1_000_000);
        }
      }
      assertThat(statuses).containsKey(unread.status);
      long answeredMs = (System.nanoTime() - started) / 1_000_000;
      Awaitility.await()
          .alias("바쁜 요청 스레드가 상한 아래로 돌아온다")
          .atMost(Duration.ofSeconds(2))
          .pollInterval(Duration.ofMillis(10))
          .until(() -> busyRequestThreads() < LIMIT);
      int busy = busyRequestThreads();

      long[] latency = notifyU1(u1, "unread", 20, Duration.ofSeconds(2));
      int health = RawHttp.get(port, "/actuator/health").status();
      int rest = RawHttp.get(port, "/v1/visitors/rooms").status();
      LOG.info(
          "case75a variant={} statuses={} closeAfterSendMs={} answeredAndClosedMs={} busy={}"
              + " maxNotifyMs={} health={} rest={}",
          unread,
          statuses,
          closeAfterSendMs,
          answeredMs,
          busy,
          Arrays.stream(latency).max().orElse(-1),
          health,
          rest);

      assertThat(Arrays.stream(latency).boxed().toList())
          .as("알림 도착 ms(-1은 안 옴)")
          .allSatisfy(ms -> assertThat(ms).isBetween(0L, 100L));
      assertThat(health).isEqualTo(200);
      assertThat(rest).isIn(200, 503);
      if (unread.counted) {
        assertThat(closeAfterSendMs).as("남은 본문을 상한까지 기다린 뒤 닫는다").isBetween(150L, 1_000L);
      } else {
        assertThat(closeAfterSendMs).as("세지 않는 경로의 GET 아닌 요청은 기다리지 않고 닫는다").isLessThan(100);
      }
      assertThat(u1.isOpen()).isTrue();
      assertThat(counter("yris.realtime.closed", "reason", SocketTable.SEND_LIMIT))
          .isEqualTo(sendLimitBefore);
    } finally {
      connections.forEach(Http11Connection::close);
    }
  }

  @Test
  @DisplayName("본문이 없는 요청과 본문을 다 읽은 요청은 연결을 닫지 않는다 — 한 연결로 로비 GET·입장 POST·헬스 GET을 이어 보낸다")
  void keepsConnectionForBodilessAndFullyReadRequests() throws Exception {
    String roomId = createRoomWithU1U2();
    String body = "{}";
    try (Http11Connection connection = new Http11Connection(port)) {
      connection.send("GET", "/v1/visitors/rooms", null);
      Http11Connection.Reply lobby = connection.read();
      connection.send(
          "POST",
          "/v1/rooms/" + roomId + "/join",
          body,
          "Authorization: Bearer " + TestTokens.access(UUID.randomUUID()),
          "Content-Type: application/json",
          "Content-Length: " + body.length());
      Http11Connection.Reply join = connection.read();
      connection.send("GET", "/actuator/health", null);
      Http11Connection.Reply health = connection.read();

      assertThat(List.of(lobby.status(), join.status(), health.status()))
          .containsExactly(200, 200, 200);
      assertThat(List.of(lobby, join, health))
          .allSatisfy(reply -> assertThat(reply.headers().get("connection")).isNotEqualTo("close"));
    }
  }

  @ParameterizedTest(name = "{0}ms")
  @ValueSource(longs = {1, 5, 50, 150})
  @DisplayName(
      "인증 없는 정상 POST가 머리와 본문을 나눠 보내도 본문이 기다리는 상한 안에 오면, 401 뒤 남은 본문을 읽고 연결을 이어 쓴다 — RST 없이 다음 요청이 200이다")
  void splitBodyWithinWaitKeepsConnection(long gapMs) throws Exception {
    String roomId = createRoomWithU1U2();
    String body = "{}";
    try (Http11Connection connection = new Http11Connection(port)) {
      long sent = sendHeadOfJoin(connection, roomId, body);
      sleepUntil(sent, gapMs);
      connection.sendBody(body);
      Http11Connection.Reply denied = connection.read();
      connection.send("GET", "/v1/visitors/rooms", null);
      Http11Connection.Reply next = connection.read();
      LOG.info(
          "case75a split-post gapMs={} denied={} deniedConnection={} next={}",
          gapMs,
          denied.status(),
          denied.headers().get("connection"),
          next.status());

      assertThat(denied.status()).isEqualTo(401);
      assertThat(next.status()).isEqualTo(200);
    }
  }

  @Test
  @DisplayName("본문이 기다리는 상한보다 늦게 오면(300ms) 401을 끝내고 상한이 지나 연결이 닫힌다")
  void splitBodyBeyondWaitClosesConnection() throws Exception {
    String roomId = createRoomWithU1U2();
    String body = "{}";
    try (Http11Connection connection = new Http11Connection(port)) {
      long sent = sendHeadOfJoin(connection, roomId, body);
      // 300ms에 보낼 본문은 보내지 않는다 — 상한(200ms)에 닫힌 연결로 보내면 서버가 RST로 답해 이 쪽 읽기가 흔들린다. 상한 안에 오지 않았다는 것만
      // 같으면 된다.
      Http11Connection.Reply denied = connection.read();
      boolean closed = connection.closedByServer();
      long closeAfterSendMs = (System.nanoTime() - sent) / 1_000_000;
      LOG.info(
          "case75a split-post gapMs=300 denied={} closed={} closeAfterSendMs={}",
          denied.status(),
          closed,
          closeAfterSendMs);

      assertThat(denied.status()).isEqualTo(401);
      assertThat(closed).isTrue();
      assertThat(closeAfterSendMs).isBetween(150L, 300L);
    }
  }

  /** 인증 없는 입장 요청의 머리만 보내고 보낸 시각을 돌려준다. */
  private static long sendHeadOfJoin(Http11Connection connection, String roomId, String body)
      throws IOException {
    connection.send(
        "POST",
        "/v1/rooms/" + roomId + "/join",
        null,
        "Content-Type: application/json",
        "Content-Length: " + body.length());
    return System.nanoTime();
  }

  /** 기준 시각에서 그 ms가 지날 때까지 잔다. */
  private static void sleepUntil(long since, long ms) throws InterruptedException {
    long leftMs = ms - (System.nanoTime() - since) / 1_000_000;
    if (leftMs > 0) {
      Thread.sleep(leftMs);
    }
  }
}
