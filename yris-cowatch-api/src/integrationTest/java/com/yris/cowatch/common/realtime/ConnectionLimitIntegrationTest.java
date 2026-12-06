package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.U1;

import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 열린 소켓 수 게이지. */
class ConnectionLimitIntegrationTest extends RealtimeTestSupport {

  @Test
  @DisplayName("열린 소켓 수 게이지는 CONNECT 전 소켓까지 세어 2이고, 하나를 닫으면 1이다")
  void gaugesOpenSockets() throws Exception {
    StompTestClient connected = connected(U1);
    open();
    Awaitility.await().atMost(Duration.ofSeconds(2)).until(() -> gauge() == 2);

    connected.close();

    Awaitility.await().atMost(Duration.ofSeconds(2)).until(() -> gauge() == 1);
  }

  private double gauge() {
    return meters.get(RealtimeMetrics.CONNECTIONS).gauge().value();
  }
}
