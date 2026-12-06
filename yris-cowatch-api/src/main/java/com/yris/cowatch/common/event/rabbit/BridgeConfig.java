package com.yris.cowatch.common.event.rabbit;

import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import java.util.List;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.MessageListener;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionNameStrategy;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.amqp.autoconfigure.ConnectionFactoryCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.util.StringUtils;

/**
 * 서버 간 브리지의 브로커 자원과 소비 컨테이너 — {@code stub}이 아닌 모든 프로파일에서 뜬다.
 *
 * <p>자원은 연결이 생길 때마다 선언된다(이 서버의 큐는 연결에 묶여 있어 연결과 함께 사라진다).
 *
 * <ul>
 *   <li>익스체인지 둘은 내구 — 모든 서버가 같은 것을 쓴다
 *   <li>큐 셋은 배타·비내구·자동 삭제 없음. 자동 삭제로 두면 소비자가 잠깐 끊긴 사이 큐와 바인딩이 사라진다. 큐 유형은 classic으로 못 박는다 — 브로커 기본
 *       유형은 배타 큐로 쓸 수 없다
 *   <li>실시간 큐는 길이 5,000·수명 5초로 묶는다. 느린 서버 하나가 브로커 메모리를 채워 발행자 전체가 막히는 일을 막는다. 넘친 것은 폐기 익스체인지를 거쳐 이
 *       서버의 폐기 큐로 와서 세어진다
 *   <li>제어 큐에는 길이·수명 제한이 없다. 부하 중에 강퇴·종료 명령이 버려지면 다른 서버의 구독이 살아남는다
 * </ul>
 *
 * <p>소비자는 큐마다 하나다 — 받은 순서대로 내보내야 하고, 제어 큐를 따로 둬 실시간 적체가 강퇴·종료를 밀지 않게 한다.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!stub")
@EnableConfigurationProperties(BridgeProperties.class)
public class BridgeConfig {

  /** 실시간 큐 길이 상한 — 넘으면 가장 오래된 것부터 버린다. */
  static final int REALTIME_MAX_LENGTH = 5000;

  /** 실시간 큐 메시지 수명(ms). */
  static final int REALTIME_TTL_MILLIS = 5000;

  /** 폐기 큐 길이 상한 — 넘으면 버린 수를 적게 센다(받아들인다). */
  static final int DROPPED_MAX_LENGTH = 1000;

  private static final int PREFETCH = 250;

  /** 소비 컨테이너가 끊긴 뒤 다시 붙기를 시도하는 간격(ms) — 스스로 멈춘 컨테이너를 다시 켜는 간격으로도 쓴다. */
  static final long RECOVERY_INTERVAL_MILLIS = 5000;

  private static final long SHUTDOWN_TIMEOUT_MILLIS = 1000;

  /**
   * 연결 닫기에서 브로커의 닫기 응답을 기다리는 상한(ms) — 기본 30초. 느린 브로커에서는 종료 때 소비 연결 닫기(수명 정지 맨 끝)와 발행 연결 닫기(빈 소멸)가
   * 각각 이만큼 걸린다. 넘으면 소켓을 끊는다.
   */
  static final int CLOSE_TIMEOUT_MILLIS = 1000;

  /** 이 서버의 자원 이름 — 서버 식별자는 로컬 세션 표가 기동 때 정한 것이다. */
  @Bean
  public BridgeTopology bridgeTopology(LocalSessionRegistry registry) {
    return new BridgeTopology(registry.instanceId());
  }

  /** 브로커에 보이는 연결 이름 — 발행 연결에는 스프링이 {@code .publisher}를 붙인다. */
  @Bean
  public ConnectionNameStrategy bridgeConnectionNameStrategy(BridgeTopology topology) {
    return connectionFactory -> "cowatch-api-" + topology.instanceId();
  }

  /**
   * 발행 확인은 발행 연결에만 켜고, 발행 연결은 빈 소멸 때까지 열어 둔다.
   *
   * <p>확인: 제어 명령(강퇴 회수·방 종료)은 브로커 확인을 기다린다. 연결 팩토리에 켜면 소비 연결의 채널도 확인 모드로 열려, 채널을 열 때마다 확인 모드 켜기 왕복이
   * 한 번 더 든다. 소비 연결은 발행하지 않으므로 필요 없는 왕복이고, 느린 브로커에서는 그 왕복이 실패할 때마다 스프링이 ERROR를 남긴다.
   *
   * <p>닫기 한도: 연결 닫기에서 브로커 응답은 {@link #CLOSE_TIMEOUT_MILLIS}까지만 기다린다(발행 연결 팩토리에도 옮겨진다).
   *
   * <p>수명: 연결 팩토리는 수명 정지의 맨 마지막 단계에서 연결을 닫고, 스프링이 만들어 준 발행 팩토리의 연결도 함께 닫는다. 그러면 빈 소멸 때 하는 발행 대기열
   * 비우기와 소멸 중 종료 명령이 연결 없이 돈다. 같은 발행 팩토리를 따로 건 것으로 다시 걸어 두면 수명 정지는 소비 연결만 닫고, 발행 연결은 연결 팩토리가 소멸할 때
   * 닫힌다 — 버스·제어 발행 빈은 연결 팩토리에 기대므로 그보다 먼저 소멸한다.
   *
   * <p>발행 연결 팩토리는 연결 팩토리를 만들 때 함께 생기고 설정이 옮겨지므로, 연결 팩토리가 다 만들어진 뒤에 나눠 건다. 연결은 기동 마지막 단계에서 처음 열린다.
   */
  @Bean
  public static BeanPostProcessor bridgePublisherConfirms() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof CachingConnectionFactory factory) {
          factory.setCloseTimeout(CLOSE_TIMEOUT_MILLIS);
          factory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.NONE);
          if (factory.getPublisherConnectionFactory()
              instanceof CachingConnectionFactory publisher) {
            publisher.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
            factory.setPublisherConnectionFactory(publisher);
          }
        }
        return bean;
      }
    };
  }

  /** 연결 사건을 다른 리스너보다 먼저 받아 브리지 수명 빈에 넘긴다. */
  @Bean
  public static BridgeConnectionEvents bridgeConnectionEvents() {
    return new BridgeConnectionEvents();
  }

  /**
   * @return 발행 연결 팩토리 — 따로 두지 않은 팩토리(테스트의 가짜)면 그 팩토리
   */
  static ConnectionFactory publisherFactory(ConnectionFactory connectionFactory) {
    ConnectionFactory publisher = connectionFactory.getPublisherConnectionFactory();
    return publisher == null ? connectionFactory : publisher;
  }

  /**
   * qa·prod에서 브로커 접속값(주소·vhost·계정)이 빠졌으면 기동에 실패한다.
   *
   * <p>이 값들은 환경 변수로만 받고 기본값이 없다. 그런데 브로커에 붙지 못해도 앱은 뜨도록 돼 있어서(브로커 정비 중 재배포), 값이 빠진 채 뜨면 연결만 조용히
   * 실패하고 서버 간 전달이 전부 끊긴다. 설정 바인딩은 풀리지 않은 자리표시자를 글자 그대로 두므로 여기서 직접 확인한다.
   */
  @Bean
  @Profile("qa | prod")
  public InitializingBean bridgeBrokerSettingsCheck(Environment environment) {
    return () -> {
      for (String key :
          List.of(
              "spring.rabbitmq.addresses",
              "spring.rabbitmq.virtual-host",
              "spring.rabbitmq.username",
              "spring.rabbitmq.password")) {
        if (!StringUtils.hasText(environment.getRequiredProperty(key))) {
          throw new IllegalStateException("브로커 접속값이 비었다: " + key);
        }
      }
    };
  }

  /**
   * 브로커 응답을 그 요청의 응답 종류일 때만 받아들이게 한다.
   *
   * <p>응답에는 요청을 가리키는 번호가 없어, 클라이언트는 채널에 온 응답을 지금 기다리는 요청의 것으로 읽는다. 응답 대기를 넘겨 포기한 요청의 응답이 늦게 오면 다른
   * 요청의 응답으로 읽힌다 — 버린 채널의 번호를 새 채널이 다시 쓰므로, 새 채널의 첫 요청들이 옛 채널의 늦은 응답을 받는다. 종류가 맞지 않는 응답을 버리게 하면 새
   * 채널은 자기 응답이 올 때까지 기다린다.
   */
  @Bean
  public ConnectionFactoryCustomizer bridgeReplyTypeCheck() {
    return factory -> factory.setChannelShouldCheckRpcResponseType(true);
  }

  /**
   * 브로커 연결의 AMQP 핸드셰이크 한도 — 클라이언트는 소켓 읽기 대기를 이 값으로, 핸드셰이크 단계마다 브로커 응답 대기를 이 값의 절반으로 둔다. 소비·발행 연결
   * 팩토리가 같은 클라이언트 연결 팩토리를 쓴다.
   */
  @Bean
  public ConnectionFactoryCustomizer bridgeHandshakeTimeout(BridgeProperties properties) {
    return factory -> factory.setHandshakeTimeout((int) properties.handshakeTimeout().toMillis());
  }

  /** 익스체인지 둘·이 서버의 큐 셋·폐기 바인딩. 방 바인딩은 여기 없다 — 접속자가 있는 방만 런타임에 묶는다. */
  @Bean
  public Declarables bridgeDeclarables(BridgeTopology topology) {
    TopicExchange rooms = new TopicExchange(BridgeTopology.ROOMS_EXCHANGE, true, false);
    DirectExchange dropped = new DirectExchange(BridgeTopology.DROPPED_EXCHANGE, true, false);
    Queue realtime =
        QueueBuilder.nonDurable(topology.realtimeQueue())
            .exclusive()
            .classic()
            .maxLength(REALTIME_MAX_LENGTH)
            .overflow(QueueBuilder.Overflow.dropHead)
            .ttl(REALTIME_TTL_MILLIS)
            .deadLetterExchange(BridgeTopology.DROPPED_EXCHANGE)
            .deadLetterRoutingKey(topology.instanceId())
            .build();
    Queue control = QueueBuilder.nonDurable(topology.controlQueue()).exclusive().classic().build();
    Queue droppedQueue =
        QueueBuilder.nonDurable(topology.droppedQueue())
            .exclusive()
            .classic()
            .maxLength(DROPPED_MAX_LENGTH)
            .overflow(QueueBuilder.Overflow.dropHead)
            .build();
    Binding droppedBinding =
        BindingBuilder.bind(droppedQueue).to(dropped).with(topology.instanceId());
    return new Declarables(rooms, dropped, realtime, control, droppedQueue, droppedBinding);
  }

  /**
   * 실시간 큐 소비 — 리스너가 돌아온 뒤 확인한다. 리스너가 모든 예외를 잡으므로 늘 확인되고 다시 받지 않는다.
   *
   * <p>브로커 쪽 자동 확인으로 두지 않는 이유: 그러면 미리 가져오는 수(prefetch)가 걸리지 않아 브로커가 큐의 것을 전부 곧바로 밀어낸다. 받는 쪽이 느리면
   * 메시지가 이 서버 안에 쌓이다 연결의 수신 스레드를 멈추고, 같은 연결로 오는 강퇴·종료 명령까지 그 뒤에 선다. 큐는 늘 비어 있어 길이 상한·수명도 작동하지 않는다.
   * 확인을 기다리게 하면 브로커가 확인 안 된 것을 정해진 수까지만 내보내고, 나머지는 큐에 남아 상한과 수명으로 걸러진다.
   */
  @Bean
  public SimpleMessageListenerContainer bridgeRealtimeContainer(
      ConnectionFactory connectionFactory, BridgeTopology topology, BridgeListener listener) {
    return container(
        connectionFactory,
        topology.realtimeQueue(),
        "bridge-consume-realtime-",
        AcknowledgeMode.AUTO,
        listener::onRealtime);
  }

  /** 제어 큐 소비 — 리스너가 돌아온 뒤 확인한다. 리스너가 모든 예외를 잡으므로 늘 확인된다. */
  @Bean
  public SimpleMessageListenerContainer bridgeControlContainer(
      ConnectionFactory connectionFactory, BridgeTopology topology, BridgeListener listener) {
    return container(
        connectionFactory,
        topology.controlQueue(),
        "bridge-consume-control-",
        AcknowledgeMode.AUTO,
        listener::onControl);
  }

  /** 폐기 큐 소비 — 브로커 쪽 자동 확인. 세기만 하고 곧바로 돌아와 밀릴 일이 없다. */
  @Bean
  public SimpleMessageListenerContainer bridgeDroppedContainer(
      ConnectionFactory connectionFactory, BridgeTopology topology, BridgeListener listener) {
    return container(
        connectionFactory,
        topology.droppedQueue(),
        "bridge-consume-dropped-",
        AcknowledgeMode.NONE,
        listener::onDropped);
  }

  private static SimpleMessageListenerContainer container(
      ConnectionFactory connectionFactory,
      String queue,
      String threadPrefix,
      AcknowledgeMode acknowledgeMode,
      MessageListener listener) {
    SimpleMessageListenerContainer container =
        new SimpleMessageListenerContainer(connectionFactory);
    container.setQueueNames(queue);
    container.setConcurrentConsumers(1);
    container.setPrefetchCount(PREFETCH);
    container.setAcknowledgeMode(acknowledgeMode);
    container.setRecoveryInterval(RECOVERY_INTERVAL_MILLIS);
    container.setShutdownTimeout(SHUTDOWN_TIMEOUT_MILLIS);
    // 멈출 때 소비자마다 소비 취소 왕복을 수명 스레드에서 기다리지 않는다 — 배타 큐라 취소로 얻는 것이 없고, 느린 브로커에서는 왕복이
    // 채널 응답 한도(10초)까지 걸려 컨테이너 셋이 차례로 멈추는 동안 수명 스레드를 붙잡는다.
    container.setForceStop(true);
    container.setDefaultRequeueRejected(false);
    // 브로커 없이도 기동한다 — 큐가 없으면 복구 간격마다 다시 선언해 본다.
    container.setMissingQueuesFatal(false);
    container.setPhase(BridgeLifecycle.PHASE);
    // 소비 스레드는 컨테이너가 직접 쥔다. 빈으로 두지 않는다.
    container.setTaskExecutor(new SimpleAsyncTaskExecutor(threadPrefix));
    container.setMessageListener(listener);
    return container;
  }
}
