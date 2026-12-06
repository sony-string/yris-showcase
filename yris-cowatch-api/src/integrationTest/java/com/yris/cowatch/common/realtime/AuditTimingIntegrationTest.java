package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 감사 주기 겹침 — 주기를 100ms로 줄인 컨텍스트. */
@TestPropertySource(properties = "yris.realtime.audit.period=100ms")
class AuditTimingIntegrationTest extends RealtimeTestSupport {

  @Test
  @DisplayName("주기 100ms에 한 번이 300ms 걸려도 감사는 겹쳐 돌지 않는다")
  void neverOverlaps() throws Exception {
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("r1", topic(R1, "sync"));
    audit.beforeEach = () -> sleep(Duration.ofMillis(300));
    int callsBefore = audit.calls.get();

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> audit.calls.get() >= callsBefore + 4);

    audit.beforeEach = null;
    assertThat(audit.maxRunning.get()).isEqualTo(1);
  }

  private static void sleep(Duration duration) {
    try {
      Thread.sleep(duration.toMillis());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
