package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.TestTokens;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 서버 식별자 — 함께 뜬 두 서버의 instanceId가 다르고 connectionId는 겹치지 않는다. 앱을 직접 띄운다. instanceId의 모양·기동마다 새 값은 단위
 * {@code LocalSessionRegistryTest}가 본다.
 */
class InstanceIdIntegrationTest {

  private static final String INSTANCE_ID = "^cw-[0-9a-f]{12}$";

  private static String instanceIdOf(ConfigurableApplicationContext server) {
    return server.getBean(LocalSessionRegistry.class).instanceId();
  }

  @Test
  @DisplayName("두 서버를 함께 띄워 연결을 100개씩 열면 connectionId 200개가 모두 다른 36자 UUID이고 두 instanceId가 다르다")
  void keepsIdsApartAcrossServers() throws Exception {
    List<StompTestClient> clients = new ArrayList<>();
    try (ConfigurableApplicationContext serverA = TwoServers.start();
        ConfigurableApplicationContext serverB = TwoServers.start()) {
      for (ConfigurableApplicationContext server : List.of(serverA, serverB)) {
        for (int i = 0; i < 100; i++) {
          StompTestClient client = StompTestClient.open(TwoServers.port(server));
          clients.add(client);
          assertThat(client.connect(TestTokens.access(UUID.randomUUID())).command())
              .isEqualTo("CONNECTED");
        }
      }

      List<String> ids = new ArrayList<>(serverA.getBean(SocketTable.class).openIds());
      ids.addAll(serverB.getBean(SocketTable.class).openIds());
      Set<String> distinct = new HashSet<>(ids);

      assertThat(ids).hasSize(200);
      assertThat(distinct).hasSize(200);
      assertThat(ids)
          .allSatisfy(id -> assertThat(UUID.fromString(id).toString()).isEqualTo(id).hasSize(36));
      assertThat(instanceIdOf(serverA)).isNotEqualTo(instanceIdOf(serverB));
    } finally {
      clients.forEach(StompTestClient::close);
    }
  }
}
