package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 종료 — 연결을 나눠 1012로 닫고, 끊김 훅이 접속 상태 단계 전에 끝나며, 단계가 웹 요청 마무리 → 나눠 닫기 → 브리지 → 접속 상태 → 웹 서버 정지 → 기록
 * 드레인 순이다. 앱을 직접 띄우고 닫는다(나눠 닫기 1초).
 */
class ShutdownIntegrationTest {

  private static final Class<?>[] PROBES = {RealtimeProbes.class, ShutdownProbes.class};

  private final List<WireCloseClient> clients = new ArrayList<>();

  @BeforeEach
  @AfterEach
  void reset() {
    ShutdownProbes.reset();
    clients.forEach(WireCloseClient::close);
    clients.clear();
  }

  private static ConfigurableApplicationContext startServer() {
    return TwoServers.start(
        PROBES, "yris.realtime.drain.duration=1s", "yris.realtime.max-connections-per-user=100");
  }

  /** U1로 접속해 R1 알림 목적지를 구독한 연결을 n개 연다. */
  private void openSubscribed(int port, int count) throws Exception {
    for (int i = 0; i < count; i++) {
      WireCloseClient client = WireCloseClient.open(port);
      clients.add(client);
      client.connectAndSubscribe(TestTokens.access(U1), "/topic/rooms/" + R1 + "/room");
    }
  }

  private static long nanosOf(String name) {
    return ShutdownProbes.EVENTS.stream()
        .filter(event -> event.name().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError(name + " 없음: " + ShutdownProbes.EVENTS))
        .nanos();
  }

  @Test
  @DisplayName(
      "연결 50개를 둔 채 닫으면 50개 모두 1012로 나눠 닫히고(첫·마지막 차 0.8초 이상), 끊김 훅 50회가 접속 상태 단계 전에 끝나며, 전체가 단계 상한의 합 안에 끝난다")
  void drainsConnectionsBeforeLaterPhases() throws Exception {
    ConfigurableApplicationContext server = startServer();
    openSubscribed(TwoServers.port(server), 50);

    long started = System.nanoTime();
    server.close();
    long took = (System.nanoTime() - started) / 1_000_000;

    List<Long> closedAt = new ArrayList<>();
    for (WireCloseClient client : clients) {
      WireCloseClient.Closed closed = client.closed();
      assertThat(closed.code()).isEqualTo(1012);
      closedAt.add(closed.nanos());
    }
    closedAt.sort(null);
    assertThat((closedAt.getLast() - closedAt.getFirst()) / 1_000_000).isGreaterThanOrEqualTo(800);
    assertThat(ShutdownProbes.disconnectsAtPresence).isEqualTo(50);
    // 나눠 닫기 1초 + 닫기 여유 2초 + 브리지 1초 + 접속 상태 2초, 나머지 단계의 여유 5초.
    assertThat(took).isLessThanOrEqualTo(11_000);
  }

  @Test
  @DisplayName(
      "진행 중 REST(2초)와 연결 5개를 둔 채 닫으면 REST 응답 → 1012 닫기 → 브리지 → 접속 상태 → 웹 서버 정지 → 기록 드레인 순이고, "
          + "웹 요청 마무리가 WebSocket 연결을 15초 기다리지 않는다")
  void ordersShutdownPhases() throws Exception {
    ConfigurableApplicationContext server = startServer();
    int port = TwoServers.port(server);
    openSubscribed(port, 5);
    CompletableFuture<HttpResponse<String>> slow =
        HttpClient.newHttpClient()
            .sendAsync(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/test/slow"))
                    .build(),
                HttpResponse.BodyHandlers.ofString())
            .whenComplete((response, error) -> ShutdownProbes.record("rest-response"));
    Thread.sleep(300);

    long started = System.nanoTime();
    server.close();
    long took = (System.nanoTime() - started) / 1_000_000;

    assertThat(slow.get().statusCode()).isEqualTo(200);
    long firstClose = Long.MAX_VALUE;
    long lastClose = 0;
    for (WireCloseClient client : clients) {
      WireCloseClient.Closed closed = client.closed();
      assertThat(closed.code()).isEqualTo(1012);
      firstClose = Math.min(firstClose, closed.nanos());
      lastClose = Math.max(lastClose, closed.nanos());
    }
    assertThat(nanosOf("rest-response")).isLessThan(firstClose);
    assertThat(lastClose).isLessThan(nanosOf("bridge"));
    assertThat(nanosOf("bridge")).isLessThan(nanosOf("presence"));
    assertThat(nanosOf("presence")).isLessThan(nanosOf("web-stopped"));
    assertThat(nanosOf("web-stopped")).isLessThan(nanosOf("record-drained"));
    assertThat(took).isLessThan(15_000);
  }
}
