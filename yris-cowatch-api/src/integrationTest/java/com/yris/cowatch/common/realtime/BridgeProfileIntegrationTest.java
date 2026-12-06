package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.channelsByConnection;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.LocalControlPublisher;
import com.yris.cowatch.common.event.LocalRoomEventBus;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.rabbit.BridgeLifecycle;
import com.yris.cowatch.common.event.rabbit.BridgeListener;
import com.yris.cowatch.common.event.rabbit.RabbitControlPublisher;
import com.yris.cowatch.common.event.rabbit.RabbitRoomBinding;
import com.yris.cowatch.common.event.rabbit.RabbitRoomEventBus;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 프로파일마다 어느 구현이 뜨는가 — {@code stub}은 브로커를 모르고 로컬 구현 셋으로 돌며, 그 밖(기본·{@code prod})은 실제 브리지만 뜬다.
 *
 * <p>운영에 로컬 구현이 뜨면 서버 한 대 안에서만 전달돼, 서버가 둘 이상일 때 다른 서버의 접속자가 조용히 아무것도 받지 못한다.
 */
class BridgeProfileIntegrationTest {

  /** 운영 문서가 기본값 없이 받는 값 가운데 브로커 밖의 것 — 테스트가 직접 채운다. */
  private static final List<String> PROD_ENVIRONMENT =
      List.of(
          "YRIS_AUTH_ACCESS_SIGNING_SECRET=prod-profile-test-signing-secret-0123456789",
          "YRIS_ASSET_BASE_URL=https://asset.test",
          "YRIS_CORE_INTERNAL_BASE_URL=http://127.0.0.1:1",
          "YRIS_CHAT_DYNAMODB_TABLE=yris-chat-messages-local");

  private static List<String> brokerEnvironment() {
    return List.of(
        "RABBITMQ_ADDRESSES=amqp://"
            + TestcontainersConfiguration.rabbitHost()
            + ":"
            + TestcontainersConfiguration.rabbitPort(),
        "RABBITMQ_VIRTUAL_HOST=/",
        "RABBITMQ_USERNAME=" + TestcontainersConfiguration.rabbitUsername(),
        "RABBITMQ_PASSWORD=" + TestcontainersConfiguration.rabbitPassword());
  }

  /**
   * 공용 픽스처가 명령행으로 넣는 접속 계정 — prod 테스트에서는 빼서 설정 파일의 매핑(RABBITMQ_USERNAME·RABBITMQ_PASSWORD)을 타게 한다.
   * 운영 주입값의 이름이 틀려도 픽스처 계정으로 붙어 통과하지 않게.
   */
  private static final Set<String> FIXTURE_CREDENTIALS =
      Set.of("spring.rabbitmq.username", "spring.rabbitmq.password");

  private static SpringApplicationBuilder prod() {
    return BridgeServers.builder(new Class<?>[0]).profiles("prod");
  }

  private static void assertBridgeOnly(ConfigurableApplicationContext server) {
    assertThat(server.getBean(RoomEventBus.class)).isInstanceOf(RabbitRoomEventBus.class);
    assertThat(server.getBean(ControlPublisher.class)).isInstanceOf(RabbitControlPublisher.class);
    assertThat(server.getBean(RoomBinding.class)).isInstanceOf(RabbitRoomBinding.class);
    assertThat(server.getBeansOfType(BridgeListener.class)).hasSize(1);
    assertThat(server.getBeansOfType(BridgeLifecycle.class)).hasSize(1);
    assertThat(server.getBeansOfType(SimpleMessageListenerContainer.class)).hasSize(3);
    assertThat(server.getBeansOfType(LocalRoomEventBus.class)).isEmpty();
    assertThat(server.getBeansOfType(LocalControlPublisher.class)).isEmpty();
    assertThat(server.getBeansOfType(LocalRoomBinding.class)).isEmpty();
  }

  @Test
  @DisplayName("stub 프로파일에는 브로커 빈·연결 팩토리가 없고 브로커에 붙지도 않으며, 로컬 구현 셋이 뜬다")
  void stubKnowsNoBroker() {
    try (ConfigurableApplicationContext server = TwoServers.start()) {
      assertThat(server.getBeansOfType(ConnectionFactory.class)).isEmpty();
      assertThat(server.getBeansOfType(RabbitTemplate.class)).isEmpty();
      assertThat(server.getBeansOfType(AmqpAdmin.class)).isEmpty();
      assertThat(server.getBeansOfType(SimpleMessageListenerContainer.class)).isEmpty();
      assertThat(server.getBeansOfType(RabbitRoomEventBus.class)).isEmpty();
      assertThat(server.getBeansOfType(RabbitControlPublisher.class)).isEmpty();
      assertThat(server.getBeansOfType(RabbitRoomBinding.class)).isEmpty();
      assertThat(server.getBean(RoomEventBus.class)).isInstanceOf(LocalRoomEventBus.class);
      assertThat(server.getBean(ControlPublisher.class)).isInstanceOf(LocalControlPublisher.class);
      assertThat(server.getBean(RoomBinding.class)).isInstanceOf(LocalRoomBinding.class);
      String instanceId = server.getBean(LocalSessionRegistry.class).instanceId();
      assertThat(channelsByConnection().keySet()).noneMatch(name -> name.contains(instanceId));
    }
  }

  @Test
  @DisplayName("기본 프로파일에는 실제 브리지만 뜨고 로컬 구현 빈이 없다")
  void defaultProfileRunsBridgeOnly() {
    try (ConfigurableApplicationContext server = BridgeServers.start()) {
      assertBridgeOnly(server);
    }
  }

  @Test
  @DisplayName("prod 프로파일은 환경 변수 넷(RABBITMQ_*)으로 브로커에 붙어 실제 브리지만 뜨고 로컬 구현 빈이 없다")
  void prodProfileRunsBridgeOnly() {
    List<String> properties = new ArrayList<>(PROD_ENVIRONMENT);
    properties.addAll(brokerEnvironment());

    try (ConfigurableApplicationContext server =
        prod()
            .run(
                BridgeServers.argumentsWithout(
                    FIXTURE_CREDENTIALS, properties.toArray(String[]::new)))) {
      assertBridgeOnly(server);
      awaitConnected(server);
      String instanceId = server.getBean(LocalSessionRegistry.class).instanceId();
      assertThat(channelsByConnection().keySet())
          .contains("cowatch-api-" + instanceId, "cowatch-api-" + instanceId + ".publisher");
    }
  }

  @Test
  @DisplayName("prod 프로파일은 브로커 주소(RABBITMQ_ADDRESSES)가 없으면 기동에 실패한다 — 기본값으로 조용히 뜨지 않는다")
  void prodFailsWithoutBrokerEnvironment() {
    assertThatThrownBy(
            () -> prod().run(BridgeServers.arguments(PROD_ENVIRONMENT.toArray(String[]::new))))
        .hasStackTraceContaining("RABBITMQ_ADDRESSES");
  }

  @Test
  @DisplayName("prod 프로파일은 브로커 비밀번호(RABBITMQ_PASSWORD)가 빈 값이어도 기동에 실패한다 — 빈 비밀번호로 붙기를 되풀이하며 뜨지 않는다")
  void prodFailsWithEmptyBrokerPassword() {
    List<String> properties = new ArrayList<>(PROD_ENVIRONMENT);
    properties.addAll(brokerEnvironment());
    properties.add("RABBITMQ_PASSWORD=");

    assertThatThrownBy(
            () ->
                prod()
                    .run(
                        BridgeServers.argumentsWithout(
                            FIXTURE_CREDENTIALS, properties.toArray(String[]::new))))
        .hasStackTraceContaining("브로커 접속값이 비었다: spring.rabbitmq.password");
  }
}
