package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;

/** 수신 속도. SEND는 구독한 방의 동기화 목적지(테스트 핸들러)로 보낸다. */
class FrameRateIntegrationTest extends RealtimeTestSupport {

  private static final CloseStatus FRAME_RATE_EXCEEDED =
      new CloseStatus(1008, "frame-rate-exceeded");

  @Autowired SessionCloser closer;

  /** 접속·개인 큐·R1 동기화 목적지 구독 뒤 버킷이 가득 차도록 기다린다. */
  private StompTestClient readyWithFullBucket() throws Exception {
    StompTestClient client = ready(U1);
    client.subscribeConfirmed("r1", topic(R1, "sync"));
    Thread.sleep(2000);
    return client;
  }

  private static void burst(StompTestClient client, String destination, int count) {
    for (int i = 0; i < count; i++) {
      client.trySendTo(destination, "b-" + i, "{}");
    }
  }

  private Set<String> arrivedRequestIds() {
    return probe.arrivals.stream()
        .map(RealtimeProbes.Arrival::requestId)
        .collect(Collectors.toSet());
  }

  @Test
  @DisplayName("다른 연결이 하트비트를 쉼 없이 쏟아도 이 연결의 SEND가 핸들러에 닿는 지연은 늘지 않는다")
  void heartbeatFloodDoesNotDelayOtherConnections() throws Exception {
    StompTestClient u1 = readyWithFullBucket();
    List<Long> baseline = sendAndMeasure(u1, "base-");
    StompTestClient flooder = connected(U2);

    Thread flood =
        Thread.ofPlatform()
            .start(
                () -> {
                  for (int i = 0; i < 50_000 && flooder.isOpen(); i++) {
                    try {
                      flooder.sendRaw("\n");
                    } catch (Exception e) {
                      return;
                    }
                  }
                });
    List<Long> during = sendAndMeasure(u1, "flood-");
    flood.join(TimeUnit.SECONDS.toMillis(10));

    // 중앙값으로 본다 — 최댓값이면 GC 정지 한 번의 튐이 판정을 정한다.
    long baselineMedian = baseline.stream().sorted().toList().get(baseline.size() / 2);
    long duringMedian = during.stream().sorted().toList().get(during.size() / 2);
    assertThat(duringMedian)
        .as("baseline %s during %s", baseline, during)
        .isLessThan(baselineMedian + 100);
    assertThat(flooder.closeStatus(Duration.ofSeconds(5))).isEqualTo(FRAME_RATE_EXCEEDED);
  }

  /** SEND 10개를 0.1초 간격으로 보내고 핸들러에 닿기까지 걸린 밀리초를 돌려준다. */
  private List<Long> sendAndMeasure(StompTestClient client, String prefix) throws Exception {
    Map<String, Long> sent = new LinkedHashMap<>();
    for (int i = 0; i < 10; i++) {
      String requestId = prefix + i;
      sent.put(requestId, System.nanoTime());
      client.sendTo(app(R1, "sync"), requestId, "{}");
      Thread.sleep(100);
    }
    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> arrivedRequestIds().containsAll(sent.keySet()));
    List<Long> latencies = new ArrayList<>();
    for (RealtimeProbes.Arrival arrival : probe.arrivals) {
      Long at = sent.get(arrival.requestId());
      if (at != null) {
        latencies.add((arrival.nanos() - at) / 1_000_000);
      }
    }
    return latencies;
  }

  @Test
  @DisplayName("1008을 정한 뒤 닫기가 밀려 있는 동안 같은 연결로 온 SEND 10개는 핸들러에 닿지 않고 통지 없이 closing으로 버린다")
  void dropsFramesWhileClosing() throws Exception {
    StompTestClient u1 = readyWithFullBucket();
    String connectionId = connectionIdOf(U1);
    ExecutorService closers = (ExecutorService) ReflectionTestUtils.getField(closer, "executor");
    CountDownLatch release = new CountDownLatch(1);
    for (int i = 0; i < SessionCloser.THREADS; i++) {
      closers.execute(
          () -> {
            try {
              release.await();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          });
    }
    try {
      burst(u1, app(R1, "sync"), 300);
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> sockets.isClosing(connectionId));
      Thread.sleep(QUIET.toMillis());
      double closingBefore = counter("yris.realtime.frames.dropped", "reason", "closing");
      int arrivalsBefore = probe.arrivals.size();
      long noticesBefore = u1.count(f -> f.is("MESSAGE"));

      for (int i = 0; i < 10; i++) {
        u1.sendTo(app(R1, "sync"), "late-" + i, "{}");
      }

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(
              () ->
                  counter("yris.realtime.frames.dropped", "reason", "closing")
                      == closingBefore + 10);
      assertThat(probe.arrivals).hasSize(arrivalsBefore);
      assertThat(u1.count(f -> f.is("MESSAGE"))).isEqualTo(noticesBefore);
    } finally {
      release.countDown();
    }
    assertThat(u1.closeStatus(Duration.ofSeconds(5))).isEqualTo(FRAME_RATE_EXCEEDED);
  }
}
