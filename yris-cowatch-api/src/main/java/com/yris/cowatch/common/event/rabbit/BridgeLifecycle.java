package com.yris.cowatch.common.event.rabbit;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ShutdownSignalException;
import com.yris.cowatch.common.realtime.LocalSessionAudit;
import com.yris.cowatch.common.realtime.RealtimeLifecycle;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionBlockedEvent;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionListener;
import org.springframework.amqp.rabbit.connection.ConnectionUnblockedEvent;
import org.springframework.amqp.rabbit.listener.AbstractMessageListenerContainer;
import org.springframework.amqp.rabbit.listener.AsyncConsumerRestartedEvent;
import org.springframework.amqp.rabbit.listener.ConsumeOkEvent;
import org.springframework.amqp.rabbit.listener.ListenerContainerConsumerFailedEvent;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 브리지의 연결 사건을 받아 상태를 고치고, 다시 붙은 뒤의 뒷일을 유지 스레드 하나에서 돌린다.
 *
 * <p>소비 연결이 새로 생기면 차례로 ① 브로커 자원을 다시 선언하고 ② 접속자가 있는 방을 전부 다시 묶고 ③ 로컬 세션 감사를 한 번 돌리고 ④ 발행 연결을 연다. 이
 * 서버의 큐는 연결과 함께 사라지고 방 바인딩은 저절로 돌아오지 않으므로, 이 절차가 없으면 다시 붙은 서버의 접속자 전원이 조용히 아무것도 받지 못한다. 감사는 끊긴 동안
 * 놓친 강퇴·종료를 거둔다.
 *
 * <p>연결은 살아 있는데 소비자만 다시 시작한 경우(큐가 지워졌다 다시 선언됨)에도 ①~③을 한다. 연결이 끊겨 다시 시작하는 소비자는 새 연결이 생길 때의 절차가 맡으므로
 * 건너뛴다 — 끊긴 동안 소비자는 복구 간격마다 다시 시작을 시도한다.
 *
 * <p>사건을 알리는 스레드는 브로커 클라이언트의 스레드다. 거기서 선언·바인드·발행을 부르면 그 스레드가 기다리는 응답을 자기가 읽어야 해서 막히거나 교착한다. 그래서 사건
 * 처리기는 상태만 고치고 나머지를 유지 스레드({@code bridge-maintenance})에 넘긴다. 짧은 사이에 겹친 요청은 하나로 합친다.
 *
 * <p>유지 스레드는 그 밖에 미확인 방을 1초마다 다시 묶고(하나라도 묶이면 감사를 한 번), 끊긴 발행 연결을 5초마다 다시 열며, 기동을 마친 뒤 치명 실패(인증 실패
 * 등)로 스스로 멈춘 소비 컨테이너를 복구 간격 뒤에 다시 켠다. 발행 연결은 보낼 것이 없어도 늘 열어 둔다 — 브로커의 연결 수가 곧 서버가 브로커에 붙어 있다는 신호다.
 *
 * <p>종료 때는 연결 나눠 닫기 뒤·접속 상태 정지 앞 단계에서 멈춘다. 소비 컨테이너 셋도 같은 단계다. 실시간·제어 발행은 여기서 멈추지 않는다 — 뒤 단계가 내는 마지막
 * 이벤트와 종료 명령이 나가야 한다.
 */
@Slf4j
@Component
@Profile("!stub")
public class BridgeLifecycle implements SmartLifecycle, ConnectionListener {

  /** 브리지 정지 단계 — 연결 나눠 닫기({@link RealtimeLifecycle#DRAIN})보다 뒤, 접속 상태 정지·웹 서버 정지보다 앞. */
  public static final int PHASE = 2147481983;

  private static final String PUBLISHER_SUFFIX = ".publisher";

  /** 끊긴 까닭에 싣는 사유 이름의 최대 길이. */
  private static final int REPLY_NAME_MAX = 40;

  /** 다시 묶기를 부른 까닭 — 뒤의 것이 앞의 것을 덮는다. */
  private enum Trigger {
    CONSUMER_RESTART("consumer-restart"),
    CONNECT("connect");

    private final String tag;

    Trigger(String tag) {
      this.tag = tag;
    }
  }

  private final ConnectionFactory connectionFactory;
  private final BridgeConnectionState state;
  private final RabbitRoomBinding binding;
  private final RoomBindingChannel channel;
  private final LocalSessionAudit audit;
  private final BridgeMetrics metrics;
  private final BridgeProperties properties;
  private final AtomicReference<Trigger> pending = new AtomicReference<>();

  /** 큐마다 소비자가 마지막으로 붙은 연결 세대 — 소비자 재시작이 연결 끊김 때문인지 가른다. */
  private final Map<String, Long> consumedAt = new ConcurrentHashMap<>();

  /** 스스로 멈춰 다시 켜기를 걸어 둔 소비 컨테이너 — 한 컨테이너에 하나만 건다. */
  private final Set<AbstractMessageListenerContainer> restarting = ConcurrentHashMap.newKeySet();

  /** 앱 기동을 마쳤다 — 그 전의 소비 치명 실패는 기동 실패로 둔다. */
  private volatile boolean ready;

  private volatile ScheduledExecutorService maintenance;

  public BridgeLifecycle(
      ConnectionFactory connectionFactory,
      BridgeConnectionEvents events,
      BridgeConnectionState state,
      RabbitRoomBinding binding,
      RoomBindingChannel channel,
      LocalSessionAudit audit,
      BridgeMetrics metrics,
      BridgeProperties properties) {
    this.connectionFactory = connectionFactory;
    this.state = state;
    this.binding = binding;
    this.channel = channel;
    this.audit = audit;
    this.metrics = metrics;
    this.properties = properties;
    // 연결 사건은 다른 리스너보다 먼저 걸린 수신자를 거쳐 받는다 — 발행 연결 팩토리의 사건도 함께 온다.
    events.forwardTo(this);
  }

  @Override
  public void onCreate(Connection connection) {
    if (connection == null) {
      return;
    }
    com.rabbitmq.client.Connection delegate = connection.getDelegate();
    if (isPublisher(delegate)) {
      state.publishOpened(delegate);
      return;
    }
    // 요청을 먼저 걸고 연결 상태를 바꾼다 — 거꾸로면 그 틈에 돈 미확인 방 재시도가 방을 묶고 감사를 한 번 더 돌린다.
    mark(Trigger.CONNECT);
    state.consumeOpened(delegate);
    schedule();
  }

  @Override
  public void onClose(Connection connection) {
    closed(connection.getDelegate(), "closed");
  }

  @Override
  public void onShutDown(ShutdownSignalException signal) {
    closed(signal.getReference(), causeOf(signal));
  }

  /**
   * 끊긴 까닭 — 브로커가 연결을 닫았으면 응답 코드와 사유 이름(예: {@code 530 NOT_ALLOWED}·{@code 320 CONNECTION_FORCED}),
   * 클라이언트 쪽 원인이면 그 예외 클래스 이름(예: {@code MissedHeartbeatException}). 사유 문구의 설명 부분(노드 이름 등)과 접속값은 싣지
   * 않는다.
   */
  static String causeOf(ShutdownSignalException signal) {
    if (signal.getReason() instanceof AMQP.Connection.Close close) {
      String text = close.getReplyText() == null ? "" : close.getReplyText();
      int detail = text.indexOf(" - ");
      String name = (detail < 0 ? text : text.substring(0, detail)).strip();
      if (name.length() > REPLY_NAME_MAX) {
        name = name.substring(0, REPLY_NAME_MAX);
      }
      return name.isEmpty()
          ? String.valueOf(close.getReplyCode())
          : close.getReplyCode() + " " + name;
    }
    Throwable cause = signal.getCause();
    return cause != null ? cause.getClass().getSimpleName() : signal.getClass().getSimpleName();
  }

  /** 브로커가 발행을 막았다(메모리·디스크 부족). 소비 연결의 통지는 상태가 무시한다. */
  @EventListener
  public void onBlocked(ConnectionBlockedEvent event) {
    state.blocked(event.getConnection().getDelegate());
  }

  @EventListener
  public void onUnblocked(ConnectionUnblockedEvent event) {
    state.unblocked(event.getConnection().getDelegate());
  }

  /** 소비자가 큐에 붙었다 — 어느 연결 세대에서 붙었는지 적어 둔다. */
  @EventListener
  public void onConsumeOk(ConsumeOkEvent event) {
    consumedAt.put(event.getQueue(), state.generation());
  }

  /** 소비자가 다시 시작한다. 그 큐의 소비자가 지금 연결에서 붙어 있었을 때만 — 연결이 끊겨 다시 시작하는 것은 새 연결의 절차가 맡는다. */
  @EventListener
  public void onConsumerRestarted(AsyncConsumerRestartedEvent event) {
    if (!(event.getSource() instanceof AbstractMessageListenerContainer container)) {
      return;
    }
    long generation = state.generation();
    for (String queue : container.getQueueNames()) {
      Long attached = consumedAt.get(queue);
      if (attached != null && attached == generation && state.consumeConnected()) {
        request(Trigger.CONSUMER_RESTART);
        return;
      }
    }
  }

  /** 기동을 마쳤다 — 이제부터 소비 컨테이너가 치명 실패로 스스로 멈추면 다시 켠다. */
  @EventListener
  public void onRefreshed(ContextRefreshedEvent event) {
    ready = true;
  }

  /**
   * 소비 컨테이너가 치명 실패로 스스로 멈췄다 — 인증 실패(비밀번호 교체 중, 브로커 재시작 직후 사용자 목록이 늦게 올라옴)는 스프링이 치명으로 보고 컨테이너를 멈춘 채
   * 다시 붙지 않는다. 기동 때는 그대로 기동 실패로 두고, 기동을 마친 뒤에는 복구 간격 뒤에 유지 스레드에서 다시 켠다. 다시 켜다 또 실패하면 컨테이너가 같은 사건을
   * 다시 내어 다음 시도가 걸린다.
   */
  @EventListener
  public void onConsumerFailed(ListenerContainerConsumerFailedEvent event) {
    if (event.isFatal()
        && ready
        && !state.stopping()
        && event.getSource() instanceof AbstractMessageListenerContainer container) {
      scheduleRestart(container);
    }
  }

  @Override
  public void start() {
    state.stopping(false);
    ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("bridge-maintenance").daemon().factory());
    long retry = properties.rebind().retryInterval().toNanos();
    long reopen = properties.publisherReopenInterval().toNanos();
    // 고정 주기다 — 한 회차가 응답 대기로 길어져도 다음 회차가 그만큼 밀리지 않는다(겹쳐 돌지는 않는다).
    executor.scheduleAtFixedRate(this::retryUnconfirmed, retry, retry, TimeUnit.NANOSECONDS);
    executor.scheduleWithFixedDelay(this::reopenPublisher, reopen, reopen, TimeUnit.NANOSECONDS);
    maintenance = executor;
    executor.execute(this::runPending);
  }

  @Override
  public void stop() {
    state.stopping(true);
    ScheduledExecutorService executor = maintenance;
    maintenance = null;
    if (executor != null) {
      executor.shutdownNow();
    }
  }

  @Override
  public boolean isRunning() {
    return maintenance != null;
  }

  @Override
  public int getPhase() {
    return PHASE;
  }

  private void scheduleRestart(AbstractMessageListenerContainer container) {
    ScheduledExecutorService executor = maintenance;
    if (executor == null || !restarting.add(container)) {
      return;
    }
    try {
      executor.schedule(
          () -> restart(container), BridgeConfig.RECOVERY_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
    } catch (RejectedExecutionException e) {
      // 멈추는 중이다.
      restarting.remove(container);
    }
  }

  /** 유지 스레드에서 돈다. 아직 멈추는 중이면 다음 간격에 다시 본다. */
  private void restart(AbstractMessageListenerContainer container) {
    restarting.remove(container);
    if (state.stopping()) {
      return;
    }
    if (container.isRunning()) {
      if (container instanceof SimpleMessageListenerContainer simple
          && simple.getActiveConsumerCount() == 0) {
        scheduleRestart(container);
      }
      return;
    }
    try {
      container.start();
      log.atInfo()
          .setMessage("bridge.consumer.restarted")
          .addKeyValue("queue", String.join(",", container.getQueueNames()))
          .log();
    } catch (RuntimeException e) {
      // 컨테이너가 치명 실패 사건을 다시 내어 다음 시도를 건다.
      log.atWarn()
          .setMessage("bridge.consumer.restart-failed")
          .addKeyValue("queue", String.join(",", container.getQueueNames()))
          .addKeyValue("cause", e.getClass().getSimpleName())
          .log();
    }
  }

  private void closed(Object connection, String cause) {
    if (!state.consumeClosed(connection, cause)) {
      state.publishClosed(connection, cause);
    }
  }

  private void request(Trigger trigger) {
    mark(trigger);
    schedule();
  }

  private void mark(Trigger trigger) {
    pending.accumulateAndGet(
        trigger,
        (current, next) -> current == null || next.ordinal() > current.ordinal() ? next : current);
  }

  private void schedule() {
    ScheduledExecutorService executor = maintenance;
    if (executor != null) {
      try {
        executor.execute(this::runPending);
      } catch (RejectedExecutionException e) {
        // 멈추는 중이다 — 다시 시작하면 남은 요청부터 돈다.
      }
    }
  }

  /** 유지 스레드에서 돈다. 소비 연결이 없으면 요청을 남겨 둔다 — 연결이 생길 때 다시 불린다. */
  private void runPending() {
    try {
      if (state.stopping() || !state.consumeConnected()) {
        return;
      }
      Trigger trigger = pending.getAndSet(null);
      if (trigger == null) {
        return;
      }
      long started = System.nanoTime();
      try {
        channel.redeclare();
      } catch (RuntimeException e) {
        log.atWarn()
            .setMessage("bridge.bind.failed")
            .addKeyValue("roomId", "*")
            .addKeyValue("op", "redeclare")
            .addKeyValue("result", e.getClass().getSimpleName())
            .log();
      }
      int rebound = binding.rebindAll();
      if (rebound > 0) {
        metrics.rebind(trigger.tag);
      }
      audit.runNow();
      log.atInfo()
          .setMessage("bridge.reconnected")
          .addKeyValue("connection", "consume")
          .addKeyValue("trigger", trigger.tag)
          .addKeyValue("rooms", rebound)
          .addKeyValue("ms", (System.nanoTime() - started) / 1_000_000)
          .log();
      openPublisher();
    } catch (RuntimeException e) {
      log.warn("bridge maintenance round failed cause={}", e.getClass().getName());
    }
  }

  /** 다시 묶기 요청이 걸려 있으면 건너뛴다 — 그 절차가 전부 다시 묶고 감사를 돌린다. */
  private void retryUnconfirmed() {
    try {
      if (pending.get() != null) {
        return;
      }
      if (binding.retryUnconfirmed() > 0) {
        metrics.rebind("retry");
        audit.runNow();
      }
    } catch (RuntimeException e) {
      log.warn("bridge rebind retry failed cause={}", e.getClass().getName());
    }
  }

  private void reopenPublisher() {
    try {
      openPublisher();
    } catch (RuntimeException e) {
      publisherOpenFailed(e);
    }
  }

  /** 발행 연결을 열지 못했다 — 예외 클래스 이름만 싣는다(메시지에는 접속 주소가 들 수 있다). */
  private static void publisherOpenFailed(RuntimeException failure) {
    log.atWarn()
        .setMessage("bridge.publisher.open-failed")
        .addKeyValue("cause", failure.getClass().getSimpleName())
        .log();
  }

  private void openPublisher() {
    if (state.stopping() || state.publish() != BridgeConnectionState.Publish.DISCONNECTED) {
      return;
    }
    ConnectionFactory publisher = connectionFactory.getPublisherConnectionFactory();
    if (publisher == null) {
      return;
    }
    long started = System.nanoTime();
    try {
      publisher.createConnection();
    } catch (RuntimeException e) {
      // 열지 못했으면 끊김 상태로 남아 다음 간격에 다시 연다. 연결은 열렸는데 뒤 리스너(자동 선언)가 실패한 것이면 상태는 이미 연결이다.
      publisherOpenFailed(e);
    }
    if (state.publish() != BridgeConnectionState.Publish.DISCONNECTED) {
      log.atInfo()
          .setMessage("bridge.reconnected")
          .addKeyValue("connection", "publish")
          .addKeyValue("rooms", 0)
          .addKeyValue("ms", (System.nanoTime() - started) / 1_000_000)
          .log();
    }
  }

  private static boolean isPublisher(com.rabbitmq.client.Connection connection) {
    String name = connection == null ? null : connection.getClientProvidedName();
    return name != null && name.endsWith(PUBLISHER_SUFFIX);
  }
}
