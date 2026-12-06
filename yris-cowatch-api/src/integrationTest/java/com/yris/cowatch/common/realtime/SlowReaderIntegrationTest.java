package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.TestTokens;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 읽지 않는 클라이언트 — 받기 버퍼를 작게 잡은 원시 소켓이 접속·구독 뒤로 읽기를 멈춘 채 큰 메시지가 몰려도, 공용 송신 스레드가 그 소켓 쓰기에 묶이지 않아 다른
 * 사용자의 전달은 그대로이고 막힌 소켓은 송신 한도로 닫힌다.
 */
class SlowReaderIntegrationTest extends RealtimeTestSupport {

  private static final int SLOW_READERS = 12;
  private static final int MESSAGES_EACH = 400;
  private static final String BIG_PAYLOAD = "x".repeat(6 * 1024);

  /** RST로 끊는 소켓 수. */
  private static final int RESET_SOCKETS = 20;

  /** RST 시험에서 끊기 전에 소켓마다 보내는 큰 메시지 — 커널 송신 버퍼(기본 128KB)보다 커서 그 쓰기가 끝나지 않은 채 끊긴다. */
  private static final int RESET_LARGE_BYTES = 180 * 1024;

  /** RST 시험에서 끊은 뒤 소켓마다 이어 보내는 작은 메시지(1KB 아래) 수. */
  private static final int RESET_SMALL_EACH = 50;

  @Autowired RealtimeProperties properties;

  /** 받기 버퍼를 작게 잡고, 개인 큐를 구독한 뒤로는 읽지 않는 원시 WebSocket 클라이언트. */
  static final class SlowReader implements AutoCloseable {

    private final Socket socket;

    private SlowReader(Socket socket) {
      this.socket = socket;
    }

    static SlowReader open(int port, UUID user) throws Exception {
      Socket socket = new Socket();
      socket.setReceiveBufferSize(1024);
      socket.setSoTimeout(5000);
      socket.connect(new InetSocketAddress("localhost", port));
      OutputStream out = socket.getOutputStream();
      InputStream in = socket.getInputStream();
      out.write(
          ("GET /ws HTTP/1.1\r\nHost: localhost:"
                  + port
                  + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                  + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
      out.flush();
      readUntil(in, "\r\n\r\n");
      sendText(
          out,
          "CONNECT\naccept-version:1.2\nhost:localhost\nAuthorization:Bearer "
              + TestTokens.access(user)
              + "\nheart-beat:10000,10000\n\n\0");
      readUntil(in, "CONNECTED");
      sendText(out, "SUBSCRIBE\nid:q\ndestination:/user/queue/room\nreceipt:r\n\n\0");
      readUntil(in, "RECEIPT");
      return new SlowReader(socket);
    }

    private static void readUntil(InputStream in, String marker) throws Exception {
      ByteArrayOutputStream seen = new ByteArrayOutputStream();
      while (!seen.toString(StandardCharsets.ISO_8859_1).contains(marker)) {
        int b;
        try {
          b = in.read();
        } catch (java.net.SocketTimeoutException e) {
          throw new AssertionError(marker + " 를 기다리다 시간 초과, 받은 것: " + seen, e);
        }
        if (b < 0) {
          throw new AssertionError(marker + " 전에 끊겼다: " + seen);
        }
        seen.write(b);
      }
    }

    /** 가려 보내는 텍스트 프레임 하나(클라이언트 프레임은 가려야 한다). */
    private static void sendText(OutputStream out, String text) throws Exception {
      byte[] payload = text.getBytes(StandardCharsets.UTF_8);
      ByteArrayOutputStream frame = new ByteArrayOutputStream();
      frame.write(0x81);
      if (payload.length < 126) {
        frame.write(0x80 | payload.length);
      } else {
        frame.write(0x80 | 126);
        frame.write(payload.length >> 8);
        frame.write(payload.length & 0xff);
      }
      byte[] mask = {1, 2, 3, 4};
      frame.write(mask);
      for (int i = 0; i < payload.length; i++) {
        frame.write(payload[i] ^ mask[i % 4]);
      }
      out.write(frame.toByteArray());
      out.flush();
    }

    /** 닫힘 핸드셰이크 없이 RST로 끊는다 — 피어가 사라진 경우다. */
    void reset() throws Exception {
      socket.setSoLinger(true, 0);
      socket.close();
    }

    @Override
    public void close() throws Exception {
      socket.close();
    }
  }

  /** 다른 방 사용자에게 시각을 실은 방 이벤트를 보내고 받기까지 걸린 시간(ms) — 받은 프레임을 1ms 간격으로 살핀다. */
  private long deliveryMillis(StompTestClient receiver, String roomTopic, int probe)
      throws Exception {
    String marker = "probe-" + probe + "-end";
    long sent = System.nanoTime();
    Object payload = Map.of("probe", marker);
    messaging.convertAndSend(roomTopic, payload);
    while (receiver.frames.stream().noneMatch(f -> f.is("MESSAGE") && f.body().contains(marker))) {
      if (System.nanoTime() - sent > Duration.ofSeconds(30).toNanos()) {
        throw new AssertionError("probe " + probe + " not received");
      }
      Thread.sleep(1);
    }
    return (System.nanoTime() - sent) / 1_000_000;
  }

  /** 닫힘 지표를 사유별로 — 실패 때 어느 사유로 닫혔는지 보이게 한다. */
  private Map<String, Double> closedByReason() {
    Map<String, Double> byReason = new TreeMap<>();
    meters
        .find("yris.realtime.closed")
        .counters()
        .forEach(c -> byReason.put(c.getId().getTag("reason"), c.count()));
    return byReason;
  }

  @Test
  @DisplayName(
      "읽지 않는 클라이언트 12개에 6KB 메시지 400개씩이 몰려도 다른 방 사용자의 전달 지연은 기준 +100ms 안이고, 막힌 소켓은 송신 한도로 모두 닫힌다")
  void slowReadersDoNotStallOtherDeliveries() throws Exception {
    String room = createRoomWithU1U2();
    String roomTopic = topic(room, "room");
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("room", roomTopic);
    int probe = 0;
    long baseline = 0;
    for (int i = 0; i < 20; i++) {
      baseline = Math.max(baseline, deliveryMillis(u1, roomTopic, probe++));
    }
    // 닫힘 지표는 문맥 전역이라, 이 테스트의 소켓(U1과 느린 독자 12개)만 열린 뒤에 센다 — 앞 테스트가 남긴 소켓이 이 사이에
    // 닫히면 사유가 무엇이든 섞인다.
    Awaitility.await().atMost(Duration.ofSeconds(15)).until(() -> sockets.openCount() == 1);
    Map<String, Double> closedBefore = closedByReason();
    Set<String> before = new HashSet<>(sockets.openIds());

    List<UUID> slowUsers = new ArrayList<>();
    List<SlowReader> slowReaders = new ArrayList<>();
    try {
      for (int i = 0; i < SLOW_READERS; i++) {
        UUID user = UUID.randomUUID();
        slowUsers.add(user);
        slowReaders.add(SlowReader.open(port, user));
      }
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> sockets.openCount() == before.size() + SLOW_READERS);
      Set<String> slowIds = new HashSet<>(sockets.openIds());
      slowIds.removeAll(before);
      AtomicBoolean flooding = new AtomicBoolean(true);
      CompletableFuture<Void> flood =
          CompletableFuture.runAsync(
              () -> {
                for (int n = 0; n < MESSAGES_EACH && flooding.get(); n++) {
                  for (UUID user : slowUsers) {
                    Object payload = Map.of("n", n, "big", BIG_PAYLOAD);
                    messaging.convertAndSendToUser(user.toString(), "/queue/room", payload);
                  }
                }
              });
      List<Long> samples = new ArrayList<>();
      try {
        for (int i = 0; i < 40; i++) {
          samples.add(deliveryMillis(u1, roomTopic, probe++));
          Thread.sleep(50);
        }
      } finally {
        flooding.set(false);
        flood.get();
      }

      // 40회 중 두 번째로 큰 값으로 본다 — GC 정지 한 번의 튐이 판정을 정하지 않게.
      List<Long> sorted = samples.stream().sorted().toList();
      long during = sorted.get(sorted.size() - 2);
      assertThat(during)
          .as("기준 %dms, 표본 %s", baseline, samples)
          .isLessThanOrEqualTo(baseline + 100);
      // 송신 한도는 대기 바이트 초과 아니면 쓰기 시간 한도(10초)로 걸린다 — 느린 러너에서도 시간 한도 몫이 들어오게 넉넉히 기다린다.
      Awaitility.await()
          .atMost(Duration.ofSeconds(30))
          .until(() -> sockets.openIds().stream().noneMatch(slowIds::contains));
      // 닫힘 지표는 소켓을 표에서 뺀 뒤에 오른다 — 사유와 무관하게 12개 몫이 다 오르기를 기다린다.
      double closedTotalBefore =
          closedBefore.values().stream().mapToDouble(Double::doubleValue).sum();
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(
              () ->
                  closedByReason().values().stream().mapToDouble(Double::doubleValue).sum()
                      >= closedTotalBefore + SLOW_READERS);
      Map<String, Double> closedAfter = closedByReason();
      assertThat(closedAfter.getOrDefault(SocketTable.SEND_LIMIT, 0.0))
          .as("닫힘 사유별 증가 — 전: %s, 후: %s", closedBefore, closedAfter)
          .isEqualTo(closedBefore.getOrDefault(SocketTable.SEND_LIMIT, 0.0) + SLOW_READERS);
      assertThat(u1.isOpen()).isTrue();
    } finally {
      for (SlowReader reader : slowReaders) {
        reader.close();
      }
    }
  }

  @Test
  @DisplayName("진행 중 쓰기가 없으면 송신 버퍼 상한(256KB)보다 큰 프레임 하나(약 300KB)도 다 보내고 연결을 유지한다")
  void sendsSingleFrameLargerThanBufferLimit() throws Exception {
    UUID user = UUID.randomUUID();
    try (WireCloseClient client = WireCloseClient.open(port)) {
      client.connectAndSubscribe(TestTokens.access(user), "/user/queue/room");
      Object payload = Map.of("big", "y".repeat(300 * 1024));

      messaging.convertAndSendToUser(user.toString(), "/queue/room", payload);

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> client.frames().stream().anyMatch(frame -> frame.length() > 300 * 1024));
      Thread.sleep(QUIET.toMillis());
      assertThat(client.isClosed()).isFalse();
    }
  }

  @Test
  @DisplayName("끊긴 소켓(RST)에 쓰다 실패해도 send-limit으로 세지 않고 컨테이너 닫힘 코드대로 other로 센다")
  void resetSocketsAreNotCountedAsSendLimit() throws Exception {
    // 읽지 않는 소켓이라 밀린 양이 상한을 넘으면 넘침(send-limit)이 맞는 셈이다. 소켓마다 보내는 양의 합을 상한 아래로 묶어, 어떤 순서로 쓰여도
    // 끊김 말고는 닫힐 까닭이 없게 한다.
    assertThat((long) RESET_LARGE_BYTES + 1024 + RESET_SMALL_EACH * 1024L)
        .isLessThan(properties.sendBufferLimit().toBytes());
    double sendLimitBefore = counter("yris.realtime.closed", "reason", SocketTable.SEND_LIMIT);
    double otherBefore = counter("yris.realtime.closed", "reason", "other");
    int openBefore = sockets.openCount();
    List<UUID> users = new ArrayList<>();
    List<SlowReader> readers = new ArrayList<>();
    for (int i = 0; i < RESET_SOCKETS; i++) {
      UUID user = UUID.randomUUID();
      users.add(user);
      readers.add(SlowReader.open(port, user));
    }

    for (UUID user : users) {
      Object payload = Map.of("big", "z".repeat(RESET_LARGE_BYTES));
      messaging.convertAndSendToUser(user.toString(), "/queue/room", payload);
    }
    Thread.sleep(100);
    for (SlowReader reader : readers) {
      reader.reset();
    }
    // 끊긴 줄 모르고 이어 쓰는 쓰기도 실패하게 한다.
    for (int n = 0; n < RESET_SMALL_EACH; n++) {
      for (UUID user : users) {
        Object payload = Map.of("n", n, "pad", "z".repeat(512));
        messaging.convertAndSendToUser(user.toString(), "/queue/room", payload);
      }
    }
    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> sockets.openCount() == openBefore);

    assertThat(counter("yris.realtime.closed", "reason", SocketTable.SEND_LIMIT))
        .isEqualTo(sendLimitBefore);
    assertThat(counter("yris.realtime.closed", "reason", "other"))
        .isEqualTo(otherBefore + RESET_SOCKETS);
  }
}
