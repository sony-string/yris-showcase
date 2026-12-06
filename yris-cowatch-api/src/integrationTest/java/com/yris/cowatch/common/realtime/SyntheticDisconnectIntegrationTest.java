package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 합성 DISCONNECT는 수신 속도에 걸리지 않는다 — 버킷을 초당 1·용량 1로 줄여 닫는 순간 버킷이 비어 있게 한 컨텍스트. */
@TestPropertySource(
    properties = {
      "yris.realtime.rate.refill-per-second=1",
      "yris.realtime.rate.capacity=1",
      "yris.realtime.rate.overflow-limit=30s"
    })
class SyntheticDisconnectIntegrationTest extends RealtimeTestSupport {

  @Test
  @DisplayName("버킷이 빈 연결의 소켓이 닫혀도 합성 DISCONNECT는 버려지지 않아 단순 브로커 구독이 지워지고 끊김 훅은 한 번이다")
  void keepsSyntheticDisconnect() throws Exception {
    StompTestClient u1 = connected(U1);
    u1.subscribe("r1", topic(R1, "sync"), null);
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> registry.hasPair(connectionIdOf(U1), R1));
    String connectionId = connectionIdOf(U1);
    double droppedBefore = counter("yris.realtime.frames.dropped", "reason", "rate");
    for (int i = 0; i < 5; i++) {
      u1.sendTo(app(R1, "sync"), "b-" + i, "{}");
    }
    Awaitility.await()
        .atMost(Duration.ofSeconds(2))
        .until(() -> counter("yris.realtime.frames.dropped", "reason", "rate") > droppedBefore);

    try (HandlerLog log = recordHandling()) {
      u1.close();

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> log.handled.stream().anyMatch(line -> line.contains(" DISCONNECT ")));
    }
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> lifecycle.count("disconnected") == 1);
    Thread.sleep(QUIET.toMillis());
    assertThat(lifecycle.count("disconnected")).isEqualTo(1);
    assertThat(brokerSubscribers(topic(R1, "sync"))).doesNotContainKey(connectionId);
  }
}
