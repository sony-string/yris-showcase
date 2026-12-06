package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;

import com.rabbitmq.client.ConnectionFactory;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * 브리지 설정 값 — {@code application.yaml}에 적힌 값이 설정 클래스에 그대로 묶이는지와 브로커 연결 값.
 *
 * <p>값은 다른 서버·브로커와 맞물려 있다(채널 수는 브로커 한도를 태스크 수로 나눈 것이고, 확인 대기는 강퇴 응답 시간의 일부다). 바뀌면 여기서 드러나게 한다.
 */
class BridgeSettingsTest {

  private static final List<PropertySource<?>> MAIN = load("application.yaml");
  private static final List<PropertySource<?>> STUB = load("application-stub.yaml");

  private static List<PropertySource<?>> load(String name) {
    try {
      return new YamlPropertySourceLoader().load(name, new ClassPathResource(name));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Object common(String key) {
    return MAIN.getFirst().getProperty(key);
  }

  /** 클라우드 프로파일(qa·prod) 문서. */
  private static PropertySource<?> cloud() {
    return MAIN.stream()
        .filter(
            source -> "qa | prod".equals(source.getProperty("spring.config.activate.on-profile")))
        .findFirst()
        .orElseThrow();
  }

  @Test
  @DisplayName(
      "yris.bridge 값이 설정 클래스에 묶인다 — 대기열 10000·5초, 확인 150ms, 재시도 1초, 다시 열기 5초, 비우기 1초, 핸드셰이크 6초")
  void bindsBridgeProperties() {
    BridgeProperties properties =
        new Binder(
                ConfigurationPropertySources.from(MAIN.getFirst()),
                null,
                ApplicationConversionService.getSharedInstance())
            .bind("yris.bridge", BridgeProperties.class)
            .get();

    assertThat(properties.publish().queueCapacity()).isEqualTo(10000);
    assertThat(properties.publish().maxAge()).isEqualTo(Duration.ofSeconds(5));
    assertThat(properties.control().confirmTimeout()).isEqualTo(Duration.ofMillis(150));
    assertThat(properties.rebind().retryInterval()).isEqualTo(Duration.ofSeconds(1));
    assertThat(properties.publisherReopenInterval()).isEqualTo(Duration.ofSeconds(5));
    assertThat(properties.shutdown().publishDrain()).isEqualTo(Duration.ofSeconds(1));
    assertThat(properties.handshakeTimeout()).isEqualTo(Duration.ofSeconds(6));
  }

  @Test
  @DisplayName("브로커 연결 값 — 하트비트 10초, 연결 대기 2초, 연결 전체 응답 대기 10초, 연결당 채널 8·대기 100ms, 발행 확인은 설정에 없다")
  void declaresBrokerConnectionSettings() {
    assertThat(common("spring.rabbitmq.requested-heartbeat")).isEqualTo("10s");
    assertThat(common("spring.rabbitmq.connection-timeout")).isEqualTo("2s");
    assertThat(common("spring.rabbitmq.channel-rpc-timeout")).isEqualTo("10s");
    assertThat(common("spring.rabbitmq.cache.channel.size")).isEqualTo(8);
    assertThat(common("spring.rabbitmq.cache.channel.checkout-timeout")).isEqualTo("100ms");
    assertThat(common("spring.rabbitmq.publisher-confirm-type")).isNull();
    assertThat(common("spring.rabbitmq.publisher-returns")).isNull();
  }

  @Test
  @DisplayName("발행 확인(correlated)은 발행 연결 팩토리에만 켜지고 소비 연결 팩토리는 끈다")
  void confirmsOnlyOnPublisherConnection() {
    CachingConnectionFactory factory = new CachingConnectionFactory(new ConnectionFactory());
    factory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
    try {
      BridgeConfig.bridgePublisherConfirms()
          .postProcessAfterInitialization(factory, "rabbitConnectionFactory");

      assertThat(factory.isPublisherConfirms()).isFalse();
      assertThat(factory.getPublisherConnectionFactory().isPublisherConfirms()).isTrue();
    } finally {
      factory.destroy();
    }
  }

  @Test
  @DisplayName("브로커 헬스는 꺼져 있다 — 브로커가 멈춰도 헬스체크가 태스크를 바꾸지 않는다")
  void keepsBrokerOutOfHealth() {
    assertThat(common("management.health.rabbit.enabled")).isEqualTo(false);
  }

  @Test
  @DisplayName("공통 문서에는 브로커 주소·계정이 없고, qa·prod 문서는 기본값 없는 환경 변수 넷으로만 받는다")
  void cloudProfileRequiresBrokerEnvironment() {
    assertThat(common("spring.rabbitmq.addresses")).isNull();
    assertThat(common("spring.rabbitmq.username")).isNull();

    PropertySource<?> cloud = cloud();
    assertThat(cloud.getProperty("spring.rabbitmq.addresses")).isEqualTo("${RABBITMQ_ADDRESSES}");
    assertThat(cloud.getProperty("spring.rabbitmq.virtual-host"))
        .isEqualTo("${RABBITMQ_VIRTUAL_HOST}");
    assertThat(cloud.getProperty("spring.rabbitmq.username")).isEqualTo("${RABBITMQ_USERNAME}");
    assertThat(cloud.getProperty("spring.rabbitmq.password")).isEqualTo("${RABBITMQ_PASSWORD}");
  }

  @Test
  @DisplayName("stub 문서는 브로커 자동 구성을 뺀다")
  void stubExcludesBrokerAutoConfiguration() {
    assertThat(STUB.getFirst().getProperty("spring.autoconfigure.exclude"))
        .isEqualTo("org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration");
  }
}
