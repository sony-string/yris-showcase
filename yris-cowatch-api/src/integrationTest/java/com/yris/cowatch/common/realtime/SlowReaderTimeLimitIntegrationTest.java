package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.realtime.SlowReaderIntegrationTest.SlowReader;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 읽지 않는 클라이언트의 송신 시간 한도 — 대기 바이트 상한을 크게 두어, 막힌 소켓이 시간 한도(10초)로만 닫히는 경우를 본다. */
@TestPropertySource(properties = "yris.realtime.send-buffer-limit=64MB")
class SlowReaderTimeLimitIntegrationTest extends RealtimeTestSupport {

  private static final int SLOW_READERS = 4;
  private static final String BIG_PAYLOAD = "x".repeat(6 * 1024);

  @Test
  @DisplayName("대기 바이트 상한에 닿지 않아도 진행 중 쓰기가 송신 시간 한도(10초) 넘게 끝나지 않으면 4500(send-limit)으로 닫는다")
  void closesSocketStuckLongerThanSendTimeLimit() throws Exception {
    double closedBefore = counter("yris.realtime.closed", "reason", SocketTable.SEND_LIMIT);
    int openBefore = sockets.openCount();
    List<SlowReader> readers = new ArrayList<>();
    try {
      List<UUID> users = new ArrayList<>();
      for (int i = 0; i < SLOW_READERS; i++) {
        UUID user = UUID.randomUUID();
        users.add(user);
        readers.add(SlowReader.open(port, user));
      }
      long started = System.nanoTime();
      for (int n = 0; n < 400; n++) {
        for (UUID user : users) {
          Object payload = Map.of("n", n, "big", BIG_PAYLOAD);
          messaging.convertAndSendToUser(user.toString(), "/queue/room", payload);
        }
      }

      Awaitility.await()
          .atMost(Duration.ofSeconds(16))
          .until(() -> sockets.openCount() == openBefore);
      long closedAfter = (System.nanoTime() - started) / 1_000_000;

      assertThat(closedAfter).isBetween(9_000L, 16_000L);
      // 닫힘 지표는 소켓을 표에서 뺀 뒤에 오른다.
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(
              () ->
                  counter("yris.realtime.closed", "reason", SocketTable.SEND_LIMIT)
                      >= closedBefore + SLOW_READERS);
      assertThat(counter("yris.realtime.closed", "reason", SocketTable.SEND_LIMIT))
          .isEqualTo(closedBefore + SLOW_READERS);
    } finally {
      for (SlowReader reader : readers) {
        reader.close();
      }
    }
  }
}
