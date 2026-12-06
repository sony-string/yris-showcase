package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * 방장 유예 길이 {@code hostGraceMs}(SPEC §2, SD-31) — 접속 상태 설정 {@code yris.presence.grace-period}를
 * 자리표시자로 받는지 본다. 기본값 60,000은 #12·#98이 본다.
 */
@TestPropertySource(properties = "yris.presence.grace-period=45s")
class SyncHostGraceIntegrationTest extends SyncIntegrationTestSupport {

  @Test
  @DisplayName("#145 yris.presence.grace-period=45s면 방송·REST hostGraceMs 45000")
  void hostGraceFollowsPresenceSetting() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);

    u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
    awaitUntil(Duration.ofSeconds(5), () -> bus.sync(R1).size() == 1);
    JsonNode rest = JSON.readTree(getSync(R1, U2).body());

    assertThat(bus.sync(R1).getFirst().hostGraceMs()).isEqualTo(45_000);
    assertThat(rest.get("hostGraceMs").asLong()).isEqualTo(45_000);
  }
}
