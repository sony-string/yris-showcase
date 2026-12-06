package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.TestTokens;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 연결에 딸린 상태 정리 — 연결이 모두 빠지면 사용자별·소켓별 상태가 남지 않는다. */
class StateCleanupIntegrationTest extends RealtimeTestSupport {

  @Test
  @DisplayName("사용자 200명의 연결 1,000개를 열고 모두 닫으면 사용자별 상태와 수신 속도 상태가 하나도 남지 않는다")
  void leavesNoStateAfterManyConnectionsClose() throws Exception {
    int users = 200;
    int perUser = 5;
    List<StompTestClient> opened = new ArrayList<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(32)) {
      List<Future<StompTestClient>> pending = new ArrayList<>();
      for (int u = 0; u < users; u++) {
        String token = TestTokens.access(UUID.randomUUID());
        for (int c = 0; c < perUser; c++) {
          String receipt = "cleanup-" + u + "-" + c;
          pending.add(
              pool.submit(
                  () -> {
                    StompTestClient client = StompTestClient.open(port);
                    client.connect(token);
                    // 수신 속도 상태는 셀 프레임이 와야 생긴다 — 개인 큐 구독 하나를 보낸다.
                    client.subscribe("errors", Destinations.USER_ERRORS, receipt);
                    client.awaitReceipt(receipt);
                    return client;
                  }));
        }
      }
      for (Future<StompTestClient> future : pending) {
        opened.add(future.get());
      }
    }
    assertThat(registry.userStateCount()).isEqualTo(users);
    assertThat(sockets.frameRateCount()).isEqualTo(users * perUser);

    opened.forEach(StompTestClient::close);

    Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> sockets.openCount() == 0);
    Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> registry.connections().isEmpty());
    assertThat(registry.userStateCount()).isZero();
    assertThat(sockets.frameRateCount()).isZero();
  }

  @Test
  @DisplayName("소켓이 닫혀 합성 DISCONNECT가 처리된 뒤 순서 줄에 남아 있던 프레임은 수신 속도 상태를 되살리지 않고 버려진다")
  void leftoverFrameAfterSyntheticDisconnectDoesNotReviveState() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("sync", topic(room, "sync"));
    String u2Id = connectionIdOf(U2);
    brokerStage.hold("slow-1");

    u2.sendTo(app(room, "sync"), "slow-1", "{}");
    assertThat(brokerStage.awaitHeld()).isTrue();
    // 앞 프레임의 처리가 붙잡혀 있어 이 프레임은 세션의 순서 줄에 머문다.
    u2.sendTo(app(room, "sync"), "after-1", "{}");
    u2.close();
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> !sockets.openIds().contains(u2Id) && registry.connection(u2Id).isEmpty());
    double before = counter("yris.realtime.frames.dropped", "reason", "closing");

    brokerStage.release();

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> counter("yris.realtime.frames.dropped", "reason", "closing") == before + 1);
    assertThat(sockets.frameRateCount()).isZero();
    assertThat(sockets.socket(u2Id)).isEmpty();
    assertThat(probe.arrivals).noneMatch(a -> "after-1".equals(a.requestId()));
  }
}
