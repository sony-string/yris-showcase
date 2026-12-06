package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.test.context.TestPropertySource;

/** 서버 전체 재시도 대기 상한 — 상한을 3으로 줄인 컨텍스트. */
@TestPropertySource(properties = "yris.realtime.subscribe-retry.max-pending=3")
class SubscribeRetryServerCapIntegrationTest extends RealtimeTestSupport {

  @Test
  @DisplayName("서버 대기 상한이 3일 때 저장소 장애 중 서로 다른 연결 넷이 구독하면 대기는 3이고 넷째는 기다리지 않고 버려 retry-overflow를 센다")
  void capsWaitsPerServer() throws Exception {
    String room = createRoomWithU1U2();
    List<StompTestClient> clients = List.of(ready(U1), ready(U1), ready(U2), ready(U2));
    double overflowBefore = counter("yris.realtime.subscribe", "result", "retry-overflow");
    rooms.alwaysFail = () -> new QueryTimeoutException("redis timeout");

    for (StompTestClient client : clients) {
      client.subscribe("room", topic(room, "room"), null);
    }

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(
            () ->
                counter("yris.realtime.subscribe", "result", "retry-overflow")
                    == overflowBefore + 1);
    assertThat(meters.get("yris.realtime.subscribe.retry.pending").gauge().value()).isEqualTo(3);
    rooms.alwaysFail = null;
  }
}
