package com.yris.cowatch.common.event.rabbit;

import com.yris.cowatch.common.event.ControlPublishException;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 제어 명령(강퇴 회수·방 종료)을 브로커로 내보내고 브로커 확인을 기다린다.
 *
 * <p>실시간 이벤트와 달리 확인을 기다리는 이유: 회수 명령이 조용히 사라지면 강퇴된 사람이 다른 서버에서 계속 보낼 수 있다. 확인이 제때 오지 않거나 거부되면 예외를 던져
 * 강퇴 요청을 실패로 끝내고, 호출자가 다시 보내게 한다. 확인은 브로커가 받았다는 뜻까지다 — 그 방을 묶은 서버가 없어도 확인은 온다. 다시 붙는 중이던 서버가 놓친 명령은
 * 그 서버의 감사가 거둔다.
 *
 * <p>발행 연결이 끊겼거나 브로커가 발행을 막은 상태면 브로커를 건드리지 않고 곧바로 실패한다 — 기다려도 확인이 오지 않는다.
 *
 * <p>발행과 확인 대기는 전용 스레드가 하고 부른 스레드는 그 결과를 시간 한도 안에서만 기다린다. 부른 스레드(요청 처리 스레드)가 느린 브로커에 한도보다 오래 묶이지
 * 않는다.
 *
 * <p>발행은 빈이 없어질 때까지 받는다. 종료 단계에서 멈추면 그 뒤에 끝나는 방의 종료 명령이 나가지 못한다.
 */
@Slf4j
@Component
@Profile("!stub")
@DependsOn("bridgeConnectionCloser")
public class RabbitControlPublisher implements ControlPublisher, DisposableBean {

  private static final int THREADS = 4;
  private static final int QUEUE_CAPACITY = 64;

  private final RabbitTemplate template;
  private final BridgeConnectionState state;
  private final BridgeMetrics metrics;
  private final BridgeTopology topology;
  private final JsonMapper jsonMapper;
  private final Clock clock;
  private final long confirmTimeoutNanos;
  private final long drainNanos;
  private final ThreadPoolExecutor executor;

  /** 보냈지만 브로커 확인(또는 거절)이 아직 처리되지 않은 발행 — 확인 처리가 끝나면 빠진다. */
  private final Set<CorrelationData> unconfirmed = ConcurrentHashMap.newKeySet();

  public RabbitControlPublisher(
      ConnectionFactory connectionFactory,
      BridgeConnectionState state,
      BridgeMetrics metrics,
      BridgeTopology topology,
      BridgeProperties properties,
      JsonMapper jsonMapper,
      Clock clock) {
    // 발행 연결 팩토리로 직접 만든다 — 발행 확인은 그 팩토리에만 켜져 있고, 템플릿은 만든 팩토리의 설정을 보고 확인을 받을 준비를 한다.
    this.template = new RabbitTemplate(BridgeConfig.publisherFactory(connectionFactory));
    this.state = state;
    this.metrics = metrics;
    this.topology = topology;
    this.jsonMapper = jsonMapper;
    this.clock = clock;
    this.confirmTimeoutNanos = properties.control().confirmTimeout().toNanos();
    this.drainNanos = properties.shutdown().publishDrain().toNanos();
    AtomicInteger sequence = new AtomicInteger();
    this.executor =
        new ThreadPoolExecutor(
            THREADS,
            THREADS,
            0,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(QUEUE_CAPACITY),
            runnable ->
                Thread.ofPlatform()
                    .name("bridge-control-" + sequence.incrementAndGet())
                    .daemon()
                    .unstarted(runnable));
    // 스레드를 미리 띄워 둔다 — 첫 발행이 스레드 만들기를 확인 예산 안에서 기다리지 않게.
    this.executor.prestartAllCoreThreads();
  }

  @Override
  public void publishRevoke(String roomId, UUID userId) {
    publish(
        "revoke",
        roomId,
        ControlMessage.encodeRevoke(
            jsonMapper, roomId, userId, topology.instanceId(), EventEnvelope.at(clock.instant())));
  }

  @Override
  public void publishEnd(String roomId, RoomEndedEnvelope envelope) {
    publish(
        "end",
        roomId,
        ControlMessage.encodeEnd(jsonMapper, roomId, topology.instanceId(), envelope));
  }

  /**
   * 새 발행을 받지 않고, 보내던 발행과 그 브로커 확인 처리가 끝나기를 비우기 한도(발행 대기열과 같은 값)까지 기다린 뒤 닫는다 — 확인은 연결 팩토리의 실행기에서
   * 처리되는데, 이 빈 뒤에 연결 팩토리가 소멸하며 그 실행기를 먼저 닫으므로 늦게 온 확인이 ERROR를 남긴다. 부른 쪽의 확인 마감을 넘겨 늦게 오는 확인도 기다린다.
   */
  @Override
  public void destroy() {
    long deadline = System.nanoTime() + drainNanos;
    executor.shutdown();
    try {
      if (!executor.awaitTermination(drainNanos, TimeUnit.NANOSECONDS)) {
        executor.shutdownNow();
      }
      while (!unconfirmed.isEmpty() && System.nanoTime() < deadline) {
        TimeUnit.MILLISECONDS.sleep(5);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      executor.shutdownNow();
    }
  }

  private void publish(String kind, String roomId, byte[] body) {
    long started = System.nanoTime();
    String result = attempt(roomId, body, started + confirmTimeoutNanos);
    metrics.controlConfirm(kind, result, Duration.ofNanos(System.nanoTime() - started));
    if (!"ack".equals(result)) {
      log.atError()
          .setMessage("bridge.control.publish-failed")
          .addKeyValue("roomId", roomId)
          .addKeyValue("kind", kind)
          .addKeyValue("result", result)
          .log();
      throw new ControlPublishException(kind, result);
    }
  }

  private String attempt(String roomId, byte[] body, long deadline) {
    BridgeConnectionState.Publish publish = state.publish();
    if (publish == BridgeConnectionState.Publish.DISCONNECTED) {
      return "disconnected";
    }
    if (publish == BridgeConnectionState.Publish.BLOCKED) {
      return "blocked";
    }
    Future<String> confirm;
    try {
      confirm = executor.submit(() -> sendAndAwait(roomId, body, deadline));
    } catch (RejectedExecutionException e) {
      return "error";
    }
    try {
      return confirm.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
    } catch (TimeoutException e) {
      confirm.cancel(true);
      return "timeout";
    } catch (ExecutionException e) {
      return "error";
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      confirm.cancel(true);
      return "error";
    }
  }

  /** 제어 스레드에서 돈다 — 발행하고 브로커 확인을 마감까지 기다린다. */
  private String sendAndAwait(String roomId, byte[] body, long deadline) {
    if (System.nanoTime() >= deadline) {
      // 부른 쪽은 이미 실패로 돌아갔다.
      return "timeout";
    }
    CorrelationData correlation = new CorrelationData();
    unconfirmed.add(correlation);
    correlation.getFuture().whenComplete((confirm, failure) -> unconfirmed.remove(correlation));
    try {
      template.send(
          BridgeTopology.ROOMS_EXCHANGE,
          BridgeTopology.controlKey(roomId),
          message(body),
          correlation);
    } catch (RuntimeException e) {
      unconfirmed.remove(correlation);
      return "error";
    }
    try {
      CorrelationData.Confirm confirm =
          correlation
              .getFuture()
              .get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
      return confirm.ack() ? "ack" : "nack";
    } catch (TimeoutException e) {
      return "timeout";
    } catch (ExecutionException e) {
      return "error";
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return "timeout";
    }
  }

  private static Message message(byte[] body) {
    MessageProperties properties = new MessageProperties();
    properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
    properties.setDeliveryMode(MessageDeliveryMode.NON_PERSISTENT);
    return new Message(body, properties);
  }
}
