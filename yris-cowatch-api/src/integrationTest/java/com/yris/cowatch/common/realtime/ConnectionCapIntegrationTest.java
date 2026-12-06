package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 태스크 연결 상한 — 상한을 3으로 줄이고 CONNECT 대기를 늘린 컨텍스트(CONNECT 전 소켓이 도중에 닫히지 않게). */
@TestPropertySource(
    properties = {"yris.realtime.max-connections=3", "yris.realtime.connect-timeout=30s"})
class ConnectionCapIntegrationTest extends RealtimeTestSupport {

  @Test
  @DisplayName("열린 소켓이 3(하나는 CONNECT 전)이면 넷째 업그레이드는 본문 없는 503이고 소켓은 3 그대로다. 하나를 닫으면 업그레이드가 101이다")
  void rejectsUpgradeBeyondCap() throws Exception {
    StompTestClient first = connected(U1);
    connected(U2);
    open();
    double rejectedBefore = counter("yris.realtime.upgrade.rejected");

    RawHandshake.Response rejected = RawHandshake.upgrade(port, Map.of());

    assertThat(rejected.status()).isEqualTo(503);
    assertThat(rejected.body()).isEmpty();
    assertThat(sockets.openCount()).isEqualTo(3);
    assertThat(counter("yris.realtime.upgrade.rejected")).isEqualTo(rejectedBefore + 1);
    first.close();
    Awaitility.await().atMost(Duration.ofSeconds(2)).until(() -> sockets.openCount() == 2);
    RawHandshake.Response accepted = RawHandshake.upgrade(port, Map.of());
    try {
      assertThat(accepted.status()).isEqualTo(101);
    } finally {
      accepted.socket().close();
    }
  }
}
