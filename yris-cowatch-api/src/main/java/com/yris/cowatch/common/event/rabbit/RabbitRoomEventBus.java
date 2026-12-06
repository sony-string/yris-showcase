package com.yris.cowatch.common.event.rabbit;

import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.TierEventBus;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 방 이벤트를 브로커로 내보낸다 — 방에 접속자가 있는 모든 서버가(이 서버도) 자기 큐로 받아 뿌린다. 이 서버 접속자에게 먼저 뿌리지 않는다.
 *
 * <p>발행은 부른 스레드를 막지 않는다. 부른 스레드는 봉투를 바이트로 한 번 바꿔 대기열에 넣고 곧바로 돌아가며, 브로커로 보내는 일은 발행 스레드 하나가 한다 — 부르는
 * 쪽은 STOMP 수신 스레드·접속 상태 발행·서버 안 사건 리스너라, 여기서 브로커를 기다리면 그 스레드들이 브로커 장애에 함께 묶인다. 발행 스레드가 하나이고 채널 하나를
 * 쥐고 넣은 순서대로 보내므로, 같은 서버가 낸 이벤트끼리는 순서가 지켜진다.
 *
 * <p>브로커 확인을 기다리지 않는다. 보내지 못한 이벤트는 지표로만 남는다 — 실시간 이벤트는 늦게 가느니 빠지는 편이 낫고(넣은 지 5초가 넘으면 보내지 않는다),
 * 클라이언트는 다음 이벤트나 스냅샷으로 따라잡는다.
 *
 * <p>발행은 빈이 없어질 때까지 받는다. 종료 단계에서 멈추면 그 뒤에 도는 접속 정리가 낸 마지막 이벤트가 버려진다.
 *
 * <p>티어표 이벤트({@link TierEventBus})도 같은 대기열·발행 스레드로 라우팅 키 {@code tier.{boardId}}에 낸다 — 방 이벤트와 같은 5초
 * 규칙을 탄다.
 */
@Slf4j
@Component
@Profile("!stub")
@DependsOn("bridgeConnectionCloser")
public class RabbitRoomEventBus
    implements RoomEventBus, TierEventBus, InitializingBean, DisposableBean {

  /** 보낼 것이 없을 때 발행 스레드가 상태를 다시 보는 간격. */
  private static final long IDLE_POLL_MILLIS = 100;

  /** 보낼 수 없는 동안(끊김·차단) 발행 스레드가 상태를 다시 보는 간격. */
  private static final long PAUSED_POLL_MILLIS = 20;

  /** 닫을 때 보낸 것의 브로커 확인을 기다리는 한도. */
  private static final long CONFIRM_WAIT_MILLIS = 500;

  /**
   * 대기열 원소.
   *
   * @param body 봉투 바이트
   * @param routingKey 방·티어표 라우팅 키
   * @param enqueuedNanos 넣은 때(단조 시계)
   */
  private record Pending(byte[] body, String routingKey, long enqueuedNanos) {}

  private final RabbitTemplate template;
  private final BridgeConnectionState state;
  private final BridgeMetrics metrics;
  private final BridgeTopology topology;
  private final JsonMapper jsonMapper;
  private final Clock clock;
  private final BlockingDeque<Pending> queue;
  private final long maxAgeNanos;
  private final long drainNanos;
  private volatile boolean closed;
  private volatile Thread publisher;

  public RabbitRoomEventBus(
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
    this.queue = new LinkedBlockingDeque<>(properties.publish().queueCapacity());
    this.maxAgeNanos = properties.publish().maxAge().toNanos();
    this.drainNanos = properties.shutdown().publishDrain().toNanos();
    metrics.publishQueue(queue, BlockingDeque::size);
  }

  @Override
  public void afterPropertiesSet() {
    startPublisher();
  }

  @Override
  public void publish(String roomId, String domain, String type, Object payload) {
    if (!RealtimeEnvelope.DOMAINS.contains(domain)) {
      throw new IllegalArgumentException("알 수 없는 도메인입니다: " + domain);
    }
    if (state.publish() == BridgeConnectionState.Publish.DISCONNECTED) {
      metrics.publishFailed("disconnected");
      return;
    }
    byte[] body;
    try {
      Instant now = clock.instant();
      body =
          RealtimeEnvelope.encode(
              jsonMapper,
              EventEnvelope.newEventId(now),
              domain,
              type,
              roomId,
              EventEnvelope.at(now),
              topology.instanceId(),
              payload);
    } catch (RuntimeException e) {
      metrics.publishFailed("error");
      log.atError()
          .setMessage("bridge.publish.unserializable")
          .addKeyValue("roomId", roomId)
          .addKeyValue("type", type)
          .addKeyValue("cause", e.getClass().getName())
          .log();
      return;
    }
    enqueue(body, BridgeTopology.realtimeKey(roomId));
  }

  @Override
  public void publish(String boardId, Object event) {
    if (state.publish() == BridgeConnectionState.Publish.DISCONNECTED) {
      metrics.publishFailed("disconnected");
      return;
    }
    byte[] body;
    try {
      body =
          TierEnvelope.encode(
              jsonMapper, boardId, EventEnvelope.at(clock.instant()), topology.instanceId(), event);
    } catch (RuntimeException e) {
      metrics.publishFailed("error");
      log.atError()
          .setMessage("bridge.publish.unserializable")
          .addKeyValue("boardId", boardId)
          .addKeyValue("cause", e.getClass().getName())
          .log();
      return;
    }
    enqueue(body, BridgeTopology.tierKey(boardId));
  }

  private void enqueue(byte[] body, String routingKey) {
    if (!queue.offerLast(new Pending(body, routingKey, System.nanoTime()))) {
      metrics.publishFailed("queue-full");
    }
  }

  /**
   * 대기열을 최대 비우기 한도만큼 비우고 발행 스레드를 닫는다. 남은 것은 오래돼 버린 것으로 센다. 발행 스레드는 보낸 것의 브로커 확인을 잠깐 기다린 뒤 끝난다 — 확인은
   * 연결 팩토리의 실행기에서 처리되는데, 이 빈 뒤에 연결 팩토리가 소멸하며 그 실행기를 먼저 닫으므로 늦게 온 확인이 ERROR를 남긴다.
   */
  @Override
  public void destroy() {
    long deadline = System.nanoTime() + drainNanos;
    while (!queue.isEmpty()
        && state.publish() == BridgeConnectionState.Publish.CONNECTED
        && System.nanoTime() < deadline) {
      sleep(5);
    }
    closed = true;
    Thread current = publisher;
    if (current != null) {
      current.interrupt();
      try {
        current.join(CONFIRM_WAIT_MILLIS + 200);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    int left = 0;
    while (queue.poll() != null) {
      left++;
    }
    metrics.publishFailed("stale", left);
  }

  private void startPublisher() {
    Thread thread = Thread.ofPlatform().name("bridge-publish").daemon().unstarted(this::run);
    thread.setUncaughtExceptionHandler(
        (dead, failure) -> {
          // 대기열은 그대로 두고 스레드만 다시 띄운다 — 멈춘 채 두면 이 서버의 방 이벤트가 전부 조용히 사라진다.
          log.error("bridge publish thread died — restarting", failure);
          if (!closed) {
            startPublisher();
          }
        });
    publisher = thread;
    thread.start();
  }

  private void run() {
    while (!closed) {
      if (state.publish() != BridgeConnectionState.Publish.CONNECTED) {
        sleep(PAUSED_POLL_MILLIS);
        continue;
      }
      try {
        template.invoke(
            operations -> {
              pump(operations);
              return null;
            });
      } catch (RuntimeException e) {
        // 채널을 얻지 못했거나 보내다 채널이 깨졌다 — 새 채널로 이어 간다. 연결이 끊긴 것이면 위에서 기다린다.
        sleep(PAUSED_POLL_MILLIS);
      }
    }
  }

  /**
   * 채널 하나를 쥐고 넣은 순서대로 보낸다. 보낼 수 없는 상태가 되면 채널을 놓고 돌아간다.
   *
   * <p>꺼낸 뒤에 상태를 한 번 더 본다. 대기열을 기다리는 사이에 브로커가 발행을 막았으면, 그때 꺼낸 항목을 보내면 막힌 연결의 소켓에 실려 막힘이 풀린 뒤에 나간다 —
   * 넣은 지 오래됐어도 버려지지 않는다. 그런 항목은 대기열 맨 앞에 되돌려 둔다.
   */
  void pump(RabbitOperations operations) {
    try {
      send(operations);
    } finally {
      if (closed) {
        awaitConfirms(operations);
      }
    }
  }

  private void send(RabbitOperations operations) {
    while (!closed && state.publish() == BridgeConnectionState.Publish.CONNECTED) {
      Pending pending;
      try {
        pending = queue.pollFirst(IDLE_POLL_MILLIS, TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      }
      if (pending == null) {
        continue;
      }
      if (state.publish() != BridgeConnectionState.Publish.CONNECTED) {
        putBack(pending);
        return;
      }
      if (System.nanoTime() - pending.enqueuedNanos() > maxAgeNanos) {
        metrics.publishFailed("stale");
        continue;
      }
      try {
        operations.send(
            BridgeTopology.ROOMS_EXCHANGE, pending.routingKey(), message(pending.body()));
      } catch (RuntimeException e) {
        metrics.publishFailed("error");
        throw e;
      }
    }
  }

  /** 닫을 때 쥔 채널로 보낸 것의 브로커 확인이 다 올 때까지 잠깐 기다린다. 닫으며 건 인터럽트는 기다린 뒤 되살린다. */
  private static void awaitConfirms(RabbitOperations operations) {
    boolean interrupted = Thread.interrupted();
    try {
      operations.waitForConfirms(CONFIRM_WAIT_MILLIS);
    } catch (RuntimeException e) {
      // 채널이 이미 깨졌다 — 남은 확인은 오지 않는다.
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /** 꺼낸 항목을 맨 앞에 되돌린다. 그사이 대기열이 찼으면 가장 새것을 버린다 — 넣을 때 가득 찼을 때와 같은 규칙이다. */
  private void putBack(Pending pending) {
    while (!queue.offerFirst(pending)) {
      if (queue.pollLast() != null) {
        metrics.publishFailed("queue-full");
      }
    }
  }

  private static Message message(byte[] body) {
    MessageProperties properties = new MessageProperties();
    properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
    properties.setDeliveryMode(MessageDeliveryMode.NON_PERSISTENT);
    return new Message(body, properties);
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
