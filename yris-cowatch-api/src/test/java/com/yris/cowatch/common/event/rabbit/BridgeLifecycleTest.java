package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rabbitmq.client.MissedHeartbeatException;
import com.rabbitmq.client.ShutdownSignalException;
import com.rabbitmq.client.impl.AMQImpl;
import com.yris.cowatch.common.event.rabbit.BridgeConnectionState.Publish;
import com.yris.cowatch.common.realtime.LocalSessionAudit;
import com.yris.cowatch.common.realtime.RealtimeLifecycle;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionBlockedEvent;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionUnblockedEvent;
import org.springframework.amqp.rabbit.listener.AsyncConsumerRestartedEvent;
import org.springframework.amqp.rabbit.listener.ConsumeOkEvent;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;

/**
 * 연결 사건 뒤의 뒷일 — 다시 붙은 뒤의 순서(재선언 → 다시 묶기 → 감사 → 발행 연결), 소비자 재시작의 가르기, 재시도·다시 열기 주기, 멈췄다 다시 도는 것.
 * 브로커와 바인딩·감사는 가짜다.
 */
class BridgeLifecycleTest {

  private static final String QUEUE = "cowatch.bridge.cw-selfselfself.realtime";

  private final MeterRegistry meters = new SimpleMeterRegistry();
  private final BridgeMetrics metrics = new BridgeMetrics(meters);
  private final BridgeConnectionState state = new BridgeConnectionState(metrics);
  private final ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
  private final ConnectionFactory publisherFactory = mock(ConnectionFactory.class);
  private final RabbitRoomBinding binding = mock(RabbitRoomBinding.class);
  private final RoomBindingChannel channel = mock(RoomBindingChannel.class);
  private final LocalSessionAudit audit = mock(LocalSessionAudit.class);
  private final Connection publishConnection = connection("cowatch-api-cw-selfselfself.publisher");
  private BridgeLifecycle lifecycle;

  @BeforeEach
  void setUp() {
    when(connectionFactory.getPublisherConnectionFactory()).thenReturn(publisherFactory);
    lifecycle = lifecycle(Duration.ofSeconds(30), Duration.ofSeconds(30));
    // 실제 팩토리처럼, 발행 연결을 열면 연결이 생겼다는 통지가 온다.
    when(publisherFactory.createConnection())
        .thenAnswer(
            invocation -> {
              lifecycle.onCreate(publishConnection);
              return publishConnection;
            });
  }

  @AfterEach
  void stop() {
    lifecycle.stop();
  }

  private BridgeLifecycle lifecycle(Duration retry, Duration reopen) {
    return new BridgeLifecycle(
        connectionFactory,
        new BridgeConnectionEvents(),
        state,
        binding,
        channel,
        audit,
        metrics,
        new BridgeProperties(
            new BridgeProperties.Publish(10, Duration.ofSeconds(5)),
            new BridgeProperties.Control(Duration.ofMillis(150)),
            new BridgeProperties.Rebind(retry),
            reopen,
            new BridgeProperties.Shutdown(Duration.ofSeconds(1)),
            Duration.ofSeconds(3)));
  }

  private static Connection connection(String name) {
    com.rabbitmq.client.Connection delegate = mock(com.rabbitmq.client.Connection.class);
    when(delegate.getClientProvidedName()).thenReturn(name);
    Connection connection = mock(Connection.class);
    when(connection.getDelegate()).thenReturn(delegate);
    return connection;
  }

  private static Connection consumeConnection() {
    return connection("cowatch-api-cw-selfselfself");
  }

  private AsyncConsumerRestartedEvent restartOf(String queue) {
    SimpleMessageListenerContainer container = mock(SimpleMessageListenerContainer.class);
    when(container.getQueueNames()).thenReturn(new String[] {queue});
    return new AsyncConsumerRestartedEvent(container, new Object(), new Object());
  }

  private double rebinds(String trigger) {
    var counter = meters.find("yris.bridge.rebind").tag("trigger", trigger).counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  @DisplayName(
      "끊긴 까닭은 브로커가 닫았으면 응답 코드와 사유 이름(설명 부분 없이), 클라이언트 쪽 원인이면 그 예외 클래스 이름, 둘 다 없으면 신호 클래스 이름이다")
  void describesDisconnectCause() {
    ShutdownSignalException channelLimit =
        new ShutdownSignalException(
            true,
            false,
            new AMQImpl.Connection.Close(
                530,
                "NOT_ALLOWED - number of channels opened on node 'rabbit@host' has reached the"
                    + " maximum allowed limit of (5)",
                0,
                0),
            null);
    ShutdownSignalException forced =
        new ShutdownSignalException(
            true,
            false,
            new AMQImpl.Connection.Close(
                320,
                "CONNECTION_FORCED - broker forced connection closure with reason 'test'",
                0,
                0),
            null);
    // 클라이언트는 하트비트 끊김을 신호를 만든 뒤 원인으로 붙인다.
    ShutdownSignalException heartbeat = new ShutdownSignalException(true, false, null, null);
    heartbeat.initCause(new MissedHeartbeatException("heartbeat missing"));

    assertThat(BridgeLifecycle.causeOf(channelLimit)).isEqualTo("530 NOT_ALLOWED");
    assertThat(BridgeLifecycle.causeOf(forced)).isEqualTo("320 CONNECTION_FORCED");
    assertThat(BridgeLifecycle.causeOf(heartbeat)).isEqualTo("MissedHeartbeatException");
    assertThat(BridgeLifecycle.causeOf(new ShutdownSignalException(true, false, null, null)))
        .isEqualTo("ShutdownSignalException");
  }

  @Test
  @DisplayName("브리지 정지 단계는 연결 나눠 닫기보다 뒤, 웹 서버 정지보다 앞이다")
  void stopsBetweenDrainAndWebServer() {
    assertThat(lifecycle.getPhase()).isEqualTo(2147481983);
    assertThat(lifecycle.getPhase())
        .isLessThan(RealtimeLifecycle.DRAIN)
        .isGreaterThan(WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE);
  }

  @Test
  @DisplayName(
      "소비 연결이 생기면 자원 재선언 → 방 다시 묶기 → 감사 한 번 → 발행 연결 열기 순으로 돌고, 다시 묶인 방이 있으면 rebind{connect}를 센다")
  void runsReconnectFlowInOrder() {
    when(binding.rebindAll()).thenReturn(2);
    lifecycle.start();

    lifecycle.onCreate(consumeConnection());

    InOrder order = inOrder(channel, binding, audit, publisherFactory);
    order.verify(channel, timeout(2000)).redeclare();
    order.verify(binding, timeout(2000)).rebindAll();
    order.verify(audit, timeout(2000)).runNow();
    order.verify(publisherFactory, timeout(2000)).createConnection();
    assertThat(state.consumeConnected()).isTrue();
    assertThat(state.publish()).isEqualTo(Publish.CONNECTED);
    assertThat(rebinds("connect")).isEqualTo(1);
    verify(audit, after(200).times(1)).runNow();
  }

  @Test
  @DisplayName("다시 묶인 방이 없으면 rebind는 세지 않고 감사는 한 번 돈다")
  void doesNotCountEmptyRebind() {
    when(binding.rebindAll()).thenReturn(0);
    lifecycle.start();

    lifecycle.onCreate(consumeConnection());

    verify(audit, timeout(2000)).runNow();
    assertThat(rebinds("connect")).isZero();
  }

  @Test
  @DisplayName("시작 전에 생긴 연결의 요청은 남아 있다가 시작하면 돈다")
  void runsPendingRequestOnStart() {
    lifecycle.onCreate(consumeConnection());
    verify(binding, after(150).never()).rebindAll();

    lifecycle.start();

    verify(binding, timeout(2000)).rebindAll();
  }

  @Test
  @DisplayName("발행 연결이 생기면 다시 묶기를 돌리지 않고 발행 상태만 연결로 둔다")
  void publisherConnectionDoesNotTriggerFlow() {
    lifecycle.start();

    lifecycle.onCreate(publishConnection);

    assertThat(state.publish()).isEqualTo(Publish.CONNECTED);
    assertThat(state.consumeConnected()).isFalse();
    verify(binding, after(200).never()).rebindAll();
  }

  @Test
  @DisplayName(
      "연결은 그대로인데 소비자가 다시 시작하면(큐가 지워졌다 다시 선언됨) 재선언·다시 묶기·감사를 하고 rebind{consumer-restart}를 센다")
  void runsFlowOnConsumerRestartInSameGeneration() {
    when(binding.rebindAll()).thenReturn(1);
    lifecycle.start();
    lifecycle.onCreate(consumeConnection());
    verify(audit, timeout(2000)).runNow();
    lifecycle.onConsumeOk(new ConsumeOkEvent(this, QUEUE, "tag-1"));

    lifecycle.onConsumerRestarted(restartOf(QUEUE));

    verify(channel, timeout(2000).times(2)).redeclare();
    verify(binding, timeout(2000).times(2)).rebindAll();
    verify(audit, timeout(2000).times(2)).runNow();
    assertThat(rebinds("consumer-restart")).isEqualTo(1);
    assertThat(rebinds("connect")).isEqualTo(1);
    // 발행 연결은 이미 열려 있어 다시 열지 않는다.
    verify(publisherFactory, times(1)).createConnection();
  }

  @Test
  @DisplayName("연결이 끊겨 다시 시작하는 소비자는 건너뛴다 — 끊긴 동안 복구 간격마다 와도 다시 묶기·감사를 돌리지 않는다")
  void ignoresConsumerRestartCausedByDisconnect() {
    Connection consume = consumeConnection();
    lifecycle.start();
    lifecycle.onCreate(consume);
    verify(audit, timeout(2000)).runNow();
    lifecycle.onConsumeOk(new ConsumeOkEvent(this, QUEUE, "tag-1"));

    lifecycle.onShutDown(new ShutdownSignalException(true, false, null, consume.getDelegate()));
    lifecycle.onConsumerRestarted(restartOf(QUEUE));
    lifecycle.onConsumerRestarted(restartOf(QUEUE));

    assertThat(state.consumeConnected()).isFalse();
    verify(binding, after(250).times(1)).rebindAll();
    verify(audit, times(1)).runNow();
  }

  @Test
  @DisplayName("새 연결에서 아직 큐에 붙지 않은 소비자의 재시작도 건너뛴다 — 새 연결의 절차가 이미 맡았다")
  void ignoresConsumerRestartBeforeAttachInNewGeneration() {
    Connection first = consumeConnection();
    lifecycle.start();
    lifecycle.onCreate(first);
    // 첫 연결의 절차가 끝난 뒤에 끊는다 — 곧바로 끊고 다시 붙으면 두 요청이 한 번으로 합쳐진다(의도한 동작).
    verify(audit, timeout(2000)).runNow();
    lifecycle.onConsumeOk(new ConsumeOkEvent(this, QUEUE, "tag-1"));
    lifecycle.onShutDown(new ShutdownSignalException(true, false, null, first.getDelegate()));
    lifecycle.onCreate(consumeConnection());
    verify(audit, timeout(2000).times(2)).runNow();

    lifecycle.onConsumerRestarted(restartOf(QUEUE));

    verify(binding, after(250).times(2)).rebindAll();
  }

  @Test
  @DisplayName("미확인 방 재시도가 하나라도 묶으면 rebind{retry}를 세고 감사를 한 번 부른다 — 묶인 것이 없으면 부르지 않는다")
  void retriesUnconfirmedRooms() {
    lifecycle = lifecycle(Duration.ofMillis(50), Duration.ofSeconds(30));
    when(binding.retryUnconfirmed()).thenReturn(0, 0, 1, 0);

    lifecycle.start();

    verify(binding, timeout(2000).atLeast(4)).retryUnconfirmed();
    verify(audit, times(1)).runNow();
    assertThat(rebinds("retry")).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "끊긴 발행 연결은 간격마다 다시 연다 — 열지 못할 때마다 WARN bridge.publisher.open-failed(예외 클래스 이름만)를 남기고, 연결되면 더 열지"
          + " 않는다")
  void reopensPublisherConnection() {
    lifecycle = lifecycle(Duration.ofSeconds(30), Duration.ofMillis(50));
    org.mockito.Mockito.reset(publisherFactory);
    org.mockito.Mockito.doThrow(
            new org.springframework.amqp.AmqpConnectException(new java.net.ConnectException()))
        .doThrow(new org.springframework.amqp.AmqpConnectException(new java.net.ConnectException()))
        .doAnswer(
            invocation -> {
              lifecycle.onCreate(publishConnection);
              return publishConnection;
            })
        .when(publisherFactory)
        .createConnection();

    try (CapturedLogs logs = CapturedLogs.of(BridgeLifecycle.class)) {
      lifecycle.start();

      verify(publisherFactory, timeout(2000).times(3)).createConnection();
      // 호출이 기록된 뒤 응답(연결 열림 알림)이 돈다 — 상태가 바뀔 때까지 기다린다.
      org.awaitility.Awaitility.await()
          .atMost(Duration.ofSeconds(2))
          .until(() -> state.publish() == Publish.CONNECTED);
      verify(publisherFactory, after(200).times(3)).createConnection();

      assertThat(logs.events())
          .filteredOn(event -> event.level().equals("WARN"))
          .extracting(event -> event.message() + " " + event.keyValues())
          .containsExactly(
              "bridge.publisher.open-failed {cause=AmqpConnectException}",
              "bridge.publisher.open-failed {cause=AmqpConnectException}");
    }
  }

  @Test
  @DisplayName("발행 연결이 닫히면 끊김으로 두고, 소비 연결의 세대는 그대로다")
  void tracksPublisherClose() {
    lifecycle.start();
    lifecycle.onCreate(consumeConnection());
    verify(publisherFactory, timeout(2000)).createConnection();
    long generation = state.generation();

    lifecycle.onClose(publishConnection);

    assertThat(state.publish()).isEqualTo(Publish.DISCONNECTED);
    assertThat(state.consumeConnected()).isTrue();
    assertThat(state.generation()).isEqualTo(generation);
  }

  @Test
  @DisplayName("브로커가 발행 연결을 막으면 차단 상태로 두고, 풀림 사건에 연결 상태로 되돌린다")
  void tracksBlockedAndUnblocked() {
    lifecycle.onCreate(publishConnection);

    lifecycle.onBlocked(new ConnectionBlockedEvent(publishConnection, "low on memory"));
    assertThat(state.publish()).isEqualTo(Publish.BLOCKED);

    lifecycle.onUnblocked(new ConnectionUnblockedEvent(publishConnection));
    assertThat(state.publish()).isEqualTo(Publish.CONNECTED);
  }

  @Test
  @DisplayName("멈추면 종료 중으로 표시하고 뒷일을 돌리지 않으며, 다시 시작하면 다시 돈다")
  void stopsAndRestarts() {
    lifecycle.start();
    lifecycle.onCreate(consumeConnection());
    verify(audit, timeout(2000)).runNow();

    lifecycle.stop();
    assertThat(lifecycle.isRunning()).isFalse();
    assertThat(state.stopping()).isTrue();
    lifecycle.onCreate(consumeConnection());
    verify(binding, after(200).times(1)).rebindAll();

    lifecycle.start();
    assertThat(lifecycle.isRunning()).isTrue();
    assertThat(state.stopping()).isFalse();
    verify(binding, timeout(2000).times(2)).rebindAll();
    verify(audit, atLeast(2)).runNow();
  }

  @Test
  @DisplayName("재선언이 실패해도 다시 묶기와 감사는 이어서 한다")
  void continuesWhenRedeclareFails() {
    org.mockito.Mockito.doThrow(new IllegalStateException("declare failed"))
        .when(channel)
        .redeclare();
    lifecycle.start();

    lifecycle.onCreate(consumeConnection());

    verify(binding, timeout(2000)).rebindAll();
    verify(audit, timeout(2000)).runNow();
    verify(channel, never()).bind(any());
  }
}
