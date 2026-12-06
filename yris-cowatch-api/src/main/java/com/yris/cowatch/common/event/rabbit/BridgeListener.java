package com.yris.cowatch.common.event.rabbit;

import com.yris.cowatch.common.event.ChatDelivery;
import com.yris.cowatch.common.realtime.ControlCommandHandler;
import com.yris.cowatch.common.realtime.Destinations;
import com.yris.cowatch.common.realtime.RealtimeMetrics;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 브로커에서 받은 메시지를 이 서버의 접속자에게 내보내거나 집행한다 — 이 서버의 큐 셋(실시간·제어·폐기)의 소비자다.
 *
 * <ul>
 *   <li>실시간: 봉투에서 받는 도메인과 낸 서버를 벗기고 내장 브로커로 그 방 토픽에 보낸다. 채팅은 봉투를 벗긴 원소를 채팅 전달에 넘긴다(묶어 보내기는 채팅 몫). 이
 *       서버가 낸 이벤트도 여기서 되받아 보낸다 — 전달 경로가 하나여야 서버가 한 대일 때와 여러 대일 때가 같은 코드를 탄다
 *   <li>제어: 강퇴 회수와 방 종료를 집행기에 넘긴다. 회수는 낸 서버가 자기 연결을 이미 거뒀으므로 되받은 것을 건너뛴다. 종료는 낸 서버도 여기서 집행한다 — 종료
 *       알림과 거두기의 순서를 모든 서버에서 같게 하려는 것이다
 *   <li>폐기: 실시간 큐가 버린 메시지를 사유별로 세기만 하고 본문은 읽지 않는다
 *   <li>티어표: 실시간 큐로 온 라우팅 키 {@code tier.{boardId}}는 봉투를 벗긴 이벤트 본문을 그 티어표 토픽에 보낸다
 * </ul>
 *
 * <p>어떤 메시지도 다시 받지 않는다. 모양이 틀린 메시지는 다시 받아도 틀리고, 놓친 강퇴·종료는 로컬 세션 감사가 거둔다. 그래서 모든 예외를 여기서 잡는다.
 *
 * <p>종료 알림 뒤에는 그 방의 실시간을 내보내지 않는다. 실시간과 제어는 소비 스레드가 달라서, 종료 집행이 알림을 보내고 구독을 거두는 사이에 실시간 전달이 끼어들 수
 * 있다 — 그러면 클라이언트가 {@code room.ended} 뒤에 그 방 이벤트를 받는다. 종료 명령을 받으면 그 방을 「끝남」으로 표시한 뒤 집행하고, 실시간 전달은
 * 표시를 확인한 뒤에만 보낸다. 표시와 「확인 + 전달」을 한 잠금으로 줄 세워, 표시 전에 확인을 통과한 전달은 알림보다 먼저 나가고 그 뒤 전달은 버려진다. 채팅 전달이
 * 쌓아 둔 그 방 원소는 집행기가 알림 전에 내보낸다(로컬 제어 경로와 같은 지점).
 */
@Slf4j
@Component
@Profile("!stub")
public class BridgeListener {

  static final Duration FAILURE_SUMMARY_EVERY = Duration.ofMinutes(1);

  /** 끝난 방 표시를 들고 있는 시간 — 끝난 방은 다시 열리지 않고, 그 방 이벤트는 실시간 큐 수명(5초) 안에 다 지나간다. */
  static final Duration ENDED_MARK_TTL = Duration.ofSeconds(30);

  private static final String DEATH_REASON_HEADER = "x-first-death-reason";

  private final JsonMapper jsonMapper;
  private final SimpMessageSendingOperations messaging;
  private final ChatDelivery chatDelivery;
  private final ControlCommandHandler handler;
  private final BridgeTopology topology;
  private final BridgeMetrics metrics;
  private final RealtimeMetrics realtimeMetrics;
  private final Clock clock;
  private final ReentrantLock deliveryLock = new ReentrantLock();
  private final Map<String, Long> endedRooms = new HashMap<>();
  private final AtomicLong failuresSinceSummary = new AtomicLong();
  private final AtomicLong lastSummaryNanos =
      new AtomicLong(System.nanoTime() - FAILURE_SUMMARY_EVERY.toNanos());

  public BridgeListener(
      JsonMapper jsonMapper,
      @Lazy SimpMessageSendingOperations messaging,
      ChatDelivery chatDelivery,
      ControlCommandHandler handler,
      BridgeTopology topology,
      BridgeMetrics metrics,
      RealtimeMetrics realtimeMetrics,
      Clock clock) {
    this.jsonMapper = jsonMapper;
    this.messaging = messaging;
    this.chatDelivery = chatDelivery;
    this.handler = handler;
    this.topology = topology;
    this.metrics = metrics;
    this.realtimeMetrics = realtimeMetrics;
    this.clock = clock;
  }

  /** 실시간 큐의 메시지 하나. */
  public void onRealtime(Message message) {
    String boardId = BridgeTopology.boardOfTierKey(routingKey(message));
    if (boardId != null) {
      onTier(message, boardId);
      return;
    }
    RealtimeEnvelope envelope;
    try {
      envelope =
          RealtimeEnvelope.decode(
              jsonMapper, message.getBody(), BridgeTopology.roomOfRealtimeKey(routingKey(message)));
    } catch (InvalidBridgeMessageException e) {
      invalid("realtime", message);
      return;
    }
    deliveryLock.lock();
    try {
      if (endedRooms.containsKey(envelope.roomId())) {
        return;
      }
      recordLag(envelope);
      if ("chat".equals(envelope.domain())) {
        deliverChat(envelope);
        return;
      }
      try {
        messaging.convertAndSend(
            Destinations.topic(envelope.roomId(), envelope.domain()), envelope.toClient());
      } catch (RuntimeException e) {
        summarizeDeliveryFailure();
      }
    } finally {
      deliveryLock.unlock();
    }
  }

  /** 티어표 이벤트 하나 — 끝난 방 표시와 무관하다. */
  private void onTier(Message message, String boardId) {
    TierEnvelope envelope;
    try {
      envelope = TierEnvelope.decode(jsonMapper, message.getBody(), boardId);
    } catch (InvalidBridgeMessageException e) {
      invalid("realtime", message);
      return;
    }
    recordLag("tier", envelope.at());
    try {
      messaging.convertAndSend(Destinations.tierTopic(boardId), envelope.event());
    } catch (RuntimeException e) {
      summarizeDeliveryFailure();
    }
  }

  /** 제어 큐의 메시지 하나. */
  public void onControl(Message message) {
    ControlMessage command;
    try {
      command =
          ControlMessage.decode(
              jsonMapper, message.getBody(), BridgeTopology.roomOfControlKey(routingKey(message)));
    } catch (InvalidBridgeMessageException e) {
      invalid("control", message);
      return;
    }
    try {
      switch (command) {
        case ControlMessage.Revoke revoke -> {
          if (!topology.instanceId().equals(revoke.origin())) {
            handler.revoke(revoke.roomId(), revoke.userId());
          }
        }
        case ControlMessage.End end -> {
          markEnded(end.roomId());
          handler.end(end.roomId(), end.event());
        }
      }
    } catch (RuntimeException e) {
      log.atError()
          .setMessage("bridge.control.handle-failed")
          .addKeyValue("roomId", command.roomId())
          .addKeyValue("kind", command instanceof ControlMessage.Revoke ? "revoke" : "end")
          .addKeyValue("cause", e.getClass().getName())
          .log();
    }
  }

  /** 폐기 큐의 메시지 하나 — 실시간 큐가 길이 상한이나 수명 초과로 버린 것이다. */
  public void onDropped(Message message) {
    Object reason = message.getMessageProperties().getHeaders().get(DEATH_REASON_HEADER);
    if (reason == null) {
      return;
    }
    switch (reason.toString()) {
      case "maxlen" -> metrics.dropped("overflow");
      case "expired" -> metrics.dropped("ttl");
      default -> {
        // 이 큐에 올 다른 사유는 없다.
      }
    }
  }

  /** 그 방을 끝난 것으로 표시한다 — 진행 중인 실시간 전달이 끝난 뒤에 표시되고, 그 뒤 전달은 버려진다. 오래된 표시는 함께 거둔다. */
  private void markEnded(String roomId) {
    long now = System.nanoTime();
    deliveryLock.lock();
    try {
      endedRooms.values().removeIf(expiresAt -> now - expiresAt >= 0);
      endedRooms.put(roomId, now + ENDED_MARK_TTL.toNanos());
    } finally {
      deliveryLock.unlock();
    }
  }

  private void deliverChat(RealtimeEnvelope envelope) {
    try {
      chatDelivery.deliver(envelope.roomId(), envelope.payload());
    } catch (RuntimeException e) {
      realtimeMetrics.chatDeliveryFailed();
      summarizeDeliveryFailure();
    }
  }

  private void recordLag(RealtimeEnvelope envelope) {
    recordLag(envelope.domain(), envelope.at());
  }

  /** 낸 서버가 만든 때부터 지금까지. 서버 사이 시계 차이가 섞이므로 음수는 0으로 적는다. */
  private void recordLag(String domain, String at) {
    if (at == null) {
      return;
    }
    try {
      Duration elapsed = Duration.between(Instant.parse(at), clock.instant());
      metrics.lag(domain, elapsed.isNegative() ? Duration.ZERO : elapsed);
    } catch (DateTimeParseException e) {
      // 시각을 읽지 못해도 전달은 한다.
    }
  }

  /** 본문은 남기지 않는다 — 채팅 원문이 실려 있을 수 있다. */
  private void invalid(String queue, Message message) {
    metrics.invalid(queue);
    log.atWarn()
        .setMessage("bridge.message.invalid")
        .addKeyValue("queue", queue)
        .addKeyValue("routingKey", routingKey(message))
        .addKeyValue("bytes", message.getBody() == null ? 0 : message.getBody().length)
        .log();
  }

  private void summarizeDeliveryFailure() {
    long failures = failuresSinceSummary.incrementAndGet();
    long last = lastSummaryNanos.get();
    long now = System.nanoTime();
    if (now - last >= FAILURE_SUMMARY_EVERY.toNanos()
        && lastSummaryNanos.compareAndSet(last, now)) {
      failuresSinceSummary.addAndGet(-failures);
      log.atWarn().setMessage("bridge.deliver.failed").addKeyValue("count", failures).log();
    }
  }

  private static String routingKey(Message message) {
    return message.getMessageProperties().getReceivedRoutingKey();
  }
}
