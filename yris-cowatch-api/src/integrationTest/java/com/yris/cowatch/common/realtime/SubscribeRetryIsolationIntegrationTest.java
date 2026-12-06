package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * 재시도 격리 — Redis가 멈춰 재시도 대기가 수백 건 쌓여도 다른 방의 SEND 처리가 밀리지 않는다. 사용자당 연결 상한을 푼 컨텍스트.
 *
 * <p>SEND는 동기화 목적지로 보낸다 — 테스트 핸들러가 거기 있다(채팅 목적지는 채팅 핸들러가 잡고 있다). 전송 검사는 목적지와 무관하게 로컬 표만 본다.
 */
@TestPropertySource(properties = "yris.realtime.max-connections-per-user=200")
class SubscribeRetryIsolationIntegrationTest extends RealtimeTestSupport {

  private static final int CONNECTIONS = 100;
  private static final int ROOMS = 5;

  private long firstAttempts() {
    return rooms.threads.stream()
        .filter(name -> !name.startsWith("realtime-subscribe-retry-"))
        .count();
  }

  private double pending() {
    return meters.get("yris.realtime.subscribe.retry.pending").gauge().value();
  }

  @Test
  @DisplayName(
      "Redis를 멈추고 연결 100개가 방 다섯씩 구독해 대기 500건이 쌓인 동안 30초간 초당 10 SEND는 p99 200ms 이하·유실 0이고, "
          + "참여 검사를 부른 스레드는 재투입 실행기뿐(동시 2 이하)이며 Redis가 돌아오면 대기가 모두 끝난다")
  void isolatesRetriesFromSends() throws Exception {
    List<String> roomIds = new ArrayList<>();
    for (int i = 0; i < ROOMS; i++) {
      roomIds.add(createRoomWithU1U2());
    }
    StompTestClient sender = ready(U2);
    sender.subscribeConfirmed("r1", topic(R1, "room"));
    List<StompTestClient> waiting = new ArrayList<>();
    for (int i = 0; i < CONNECTIONS; i++) {
      waiting.add(connected(U1));
    }

    rooms.threads.clear();
    TestcontainersConfiguration.pauseRedis();
    try {
      for (StompTestClient client : waiting) {
        for (int r = 0; r < ROOMS; r++) {
          client.subscribe("room-" + r, topic(roomIds.get(r), "room"), null);
        }
      }
      // 첫 시도 500건이 모두 끝나 대기로 넘어간 뒤부터 잰다 — 첫 시도는 프레임을 받은 스레드에서 돈다.
      Awaitility.await()
          .atMost(Duration.ofSeconds(60))
          .pollInterval(Duration.ofMillis(200))
          .until(
              () -> firstAttempts() >= CONNECTIONS * ROOMS && pending() >= CONNECTIONS * ROOMS - 5);
      rooms.threads.clear();
      probe.arrivals.clear();

      int sends = 300;
      long[] sentAt = new long[sends];
      for (int i = 0; i < sends; i++) {
        sentAt[i] = System.nanoTime();
        sender.sendTo(app(R1, "sync"), "s-" + i, "{\"seq\": " + i + "}");
        Thread.sleep(100);
      }
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> probe.arrivals.size() >= sends);

      List<Long> latencies = new ArrayList<>();
      for (RealtimeProbes.Arrival arrival : probe.arrivals) {
        int seq = arrival.body().get("seq").asInt();
        latencies.add((arrival.nanos() - sentAt[seq]) / 1_000_000);
      }
      latencies.sort(null);
      assertThat(probe.arrivals).hasSize(sends);
      assertThat(latencies.get((int) Math.ceil(sends * 0.99) - 1)).isLessThanOrEqualTo(200L);
      assertThat(rooms.threads).allMatch(name -> name.startsWith("realtime-subscribe-retry-"));
      assertThat(rooms.maxRetryRunning.get()).isBetween(1, 2);
    } finally {
      TestcontainersConfiguration.unpauseRedis();
    }
    Awaitility.await()
        .atMost(Duration.ofSeconds(60))
        .pollInterval(Duration.ofMillis(500))
        .until(() -> pending() == 0);
  }
}
