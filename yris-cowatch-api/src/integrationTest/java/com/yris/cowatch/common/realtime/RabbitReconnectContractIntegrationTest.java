package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.realtime.BridgeProbes.CountingAudit;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.context.ConfigurableApplicationContext;

/** 실제 브리지 — 브로커가 모든 연결을 끊은 뒤 다시 붙어 방을 다시 묶고, 감사를 한 번 돌린다. */
class RabbitReconnectContractIntegrationTest extends BrokerReconnectContract {

  private static ConfigurableApplicationContext server;
  private static String room;
  private int auditsBeforeBreak;

  @BeforeAll
  static void startServer() throws Exception {
    server = BridgeServers.start();
    awaitConnected(server);
    room = createRoom(server, U1);
  }

  @AfterAll
  static void stopServer() {
    server.close();
    // 닫은 문맥을 정적 필드에 남기면 테스트 JVM이 끝날 때까지 힙에서 빠지지 않는다.
    server = null;
  }

  @Override
  ConfigurableApplicationContext server() {
    return server;
  }

  @Override
  String room() {
    return room;
  }

  @Override
  UUID member() {
    return U1;
  }

  @Override
  void breakBrokerConnections() {
    auditsBeforeBreak = server.getBean(CountingAudit.class).runNowCalls.get();
    TestcontainersConfiguration.rabbitCtl("close_all_connections", "test");
  }

  @Override
  void afterResumed() throws Exception {
    // 감사가 늦게 한 번 더 도는지 본다 — 재시도 주기(1초)를 넘겨 기다린다.
    Thread.sleep(1500);
    assertThat(server.getBean(CountingAudit.class).runNowCalls.get() - auditsBeforeBreak)
        .isEqualTo(1);
  }
}
