package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.connect;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topic;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.event.RoomEventBus;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 방 이벤트 전달이 브로커 연결 끊김을 넘겨 이어지는가 — 브리지 구현이 지켜야 하는 약속이다.
 *
 * <p>로컬 구현({@code stub})에는 끊길 브로커 연결이 없어 이 약속이 「발행하면 받는다」와 같아지므로 따로 돌리지 않는다 — 그 성질은 {@code
 * RoomEventBusIntegrationTest}가 같은 로컬 구현으로 본다.
 */
abstract class BrokerReconnectContract {

  abstract ConfigurableApplicationContext server();

  /** 구독할 방. */
  abstract String room();

  /** 그 방의 참여자. */
  abstract UUID member();

  /** 이 서버의 브로커 연결을 전부 끊는다. */
  abstract void breakBrokerConnections();

  /** 수신이 다시 이어진 뒤 구현별로 더 볼 것. */
  void afterResumed() throws Exception {}

  @Test
  @DisplayName("브로커 연결이 끊겨도 10초 안에 그 방 수신이 다시 이어진다")
  void resumesDeliveryAfterBrokerConnectionsBreak() throws Exception {
    RoomEventBus bus = server().getBean(RoomEventBus.class);
    try (StompTestClient client = connect(server(), member())) {
      client.subscribeConfirmed("contract", topic(room(), "room"));
      bus.publish(room(), "room", "before-break", Map.of());
      client.await(f -> f.is("MESSAGE") && f.body().contains("before-break"));

      breakBrokerConnections();

      long deadline = System.nanoTime() + 10_000_000_000L;
      boolean resumed = false;
      while (!resumed && System.nanoTime() < deadline) {
        bus.publish(room(), "room", "after-break", Map.of());
        Thread.sleep(200);
        resumed = client.count(f -> f.is("MESSAGE") && f.body().contains("after-break")) > 0;
      }
      assertThat(resumed).isTrue();
      afterResumed();
    }
  }
}
