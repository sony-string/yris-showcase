package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.room.service.RoomLifecycle;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 부하 단계(SPEC §5.7, LD-13) — 테스트 게이지 {@code yris.bridge.publish.queue}로 단계를 바꾼다. 표시 이름의 {@code #n}은
 * SPEC §4 케이스 번호다.
 */
class SyncLoadIntegrationTest extends SyncIntegrationTestSupport {

  @Autowired RoomLifecycle lifecycle;

  @Test
  @DisplayName(
      "#137 부하 — 게이지 1,000 표본에 방송 0, 재생 tick n 10000·interval, 멈춤 30000, 교체 10000, 50이면 5000·interval")
  void loadStage() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    queue.value.set(1_000);

    sweeper.sweepOnce();
    Thread.sleep(QUIET.toMillis());
    assertThat(bus.sync(R1)).isEmpty();
    assertThat(meters.find("yris.sync.load").gauge().value()).isEqualTo(1.0);

    u1.send(R1, report("tick", 11, "PLAYING", 727_000, 4131));
    awaitUntil(Duration.ofSeconds(5), () -> bus.sync(R1).size() == 1);
    assertThat(bus.sync(R1).getLast().cause()).isEqualTo("interval");
    assertThat(field(R1, "reportIntervalMs")).isEqualTo("10000");

    hset(R1, "status", "PAUSED", "reportIntervalMs", "30000");
    u1.send(R1, report("tick", 12, "PAUSED", 727_000, 4131));
    awaitUntil(Duration.ofSeconds(5), () -> "12".equals(field(R1, "reportSeq")));
    assertThat(field(R1, "reportIntervalMs")).isEqualTo("30000");
    assertThat(broadcasts(R1, "interval")).hasSize(1);

    lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);
    awaitUntil(Duration.ofSeconds(5), () -> !broadcasts(R1, "host-changed").isEmpty());
    assertThat(field(R1, "reportIntervalMs")).isEqualTo("10000");
    assertThat(broadcasts(R1, "host-changed").getFirst().reportIntervalMs()).isEqualTo(10_000);

    queue.value.set(50);
    sweeper.sweepOnce();
    assertThat(meters.find("yris.sync.load").gauge().value()).isZero();
    hset(R1, "status", "PLAYING", "reportIntervalMs", "10000");
    hdel(R1, "fastReportsLeft");
    Client u2 = connect(U2, R1);
    int before = bus.sync(R1).size();
    u2.send(R1, report("tick", 1, 1, "PLAYING", 730_000, 4131, "81004131"));
    awaitUntil(Duration.ofSeconds(5), () -> bus.sync(R1).size() > before);

    assertThat(bus.sync(R1).getLast().cause()).isEqualTo("interval");
    assertThat(field(R1, "reportIntervalMs")).isEqualTo("5000");
  }
}
