package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.TestTokens;
import java.time.Duration;
import java.util.Set;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 조용한 끊김 감지 — 서버 하트비트를 1초로 줄인 컨텍스트. 단순 브로커는 클라이언트 송신 간격의 3배 동안 읽은 것이 없으면 닫는다. */
@TestPropertySource(properties = "yris.realtime.heartbeat=1000")
class SilentDisconnectIntegrationTest extends RealtimeTestSupport {

  @Test
  @DisplayName(
      "하트비트 1초에서 클라이언트가 프레임·하트비트를 멈추면 3~4초 안에 ERROR Session closed. 뒤 1002로 닫고 끊김 훅을 그 방과 함께 한 번 부른다")
  void detectsSilentClient() throws Exception {
    StompTestClient u2 = open();
    assertThat(u2.connect("Bearer " + TestTokens.access(U2), "1000,1000", null).command())
        .isEqualTo("CONNECTED");
    u2.keepAlive(Duration.ofMillis(300));
    u2.subscribeConfirmed("r1", topic(R1, "room"));
    String connectionId = connectionIdOf(U2);

    u2.stopKeepAlive();
    // 서버의 「마지막 읽음」은 마지막으로 보낸 하트비트다 — 멈춘 때가 아니라 그때부터 잰다.
    long silentFrom = u2.lastHeartbeatNanos() > 0 ? u2.lastHeartbeatNanos() : System.nanoTime();

    StompTestClient.Frame error = u2.await(f -> f.is("ERROR"), Duration.ofSeconds(6));
    long detectedMillis = (System.nanoTime() - silentFrom) / 1_000_000;
    assertThat(error.header("message")).isEqualTo("Session closed.");
    // 감시는 1초 고정 지연으로 「마지막 읽음 + 3초 초과」를 본다 — 상한은 3초 + 감시 주기 1초 + 여유.
    assertThat(detectedMillis).isBetween(2700L, 4800L);
    assertThat(u2.closeStatus(Duration.ofSeconds(5)).getCode()).isEqualTo(1002);
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> lifecycle.count("disconnected") == 1);
    assertThat(lifecycle.calls).contains("disconnected " + connectionId + " " + Set.of(R1));
  }
}
