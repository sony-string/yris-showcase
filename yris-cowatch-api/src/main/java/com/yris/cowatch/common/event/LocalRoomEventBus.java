package com.yris.cowatch.common.event;

import com.yris.cowatch.common.realtime.Destinations;
import com.yris.cowatch.common.realtime.RealtimeMetrics;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 방 이벤트 로컬 전달 — 같은 서버의 내장 브로커로만 뿌린다(서버 한 대). {@code room}·{@code sync}는 봉투를 채워 {@code
 * /topic/rooms/{id}/{domain}}으로, {@code chat}은 원소를 앱 공용 JSON 매퍼로 JSON 트리로 한 번 바꿔 {@link
 * ChatDelivery}에 넘긴다 — 실제 브리지가 받는 서버에서 하는 것과 같은 경로다. 그 밖 도메인은 받지 않는다.
 *
 * <p>채팅 전달의 예외는 발행자에게 던지지 않고 지표로 세며, 로그는 1분에 한 번 요약만 남긴다.
 *
 * <p>대체 구현이다({@code stub} 프로파일 전용). 그 밖의 프로파일은 브로커를 거쳐 방의 모든 서버에 뿌리는 구현을 쓴다. 클라이언트가 받는 봉투는 두 구현이
 * 바이트까지 같아야 한다.
 *
 * <p>티어표 이벤트도 같은 서버의 {@code /topic/tier-boards/{boardId}}로 본문 그대로 보낸다.
 */
@Slf4j
@Component
@Profile("stub")
public class LocalRoomEventBus implements RoomEventBus, TierEventBus {

  static final Duration FAILURE_SUMMARY_EVERY = Duration.ofMinutes(1);

  private final SimpMessageSendingOperations messaging;
  private final ChatDelivery chatDelivery;
  private final JsonMapper jsonMapper;
  private final RealtimeMetrics metrics;
  private final Clock clock;
  private final AtomicLong failuresSinceSummary = new AtomicLong();
  private final AtomicLong lastSummaryNanos = new AtomicLong(System.nanoTime());

  public LocalRoomEventBus(
      @Lazy SimpMessageSendingOperations messaging,
      ChatDelivery chatDelivery,
      JsonMapper jsonMapper,
      RealtimeMetrics metrics,
      Clock clock) {
    this.messaging = messaging;
    this.chatDelivery = chatDelivery;
    this.jsonMapper = jsonMapper;
    this.metrics = metrics;
    this.clock = clock;
  }

  @Override
  public void publish(String roomId, String domain, String type, Object payload) {
    switch (domain) {
      case "room", "sync" ->
          messaging.convertAndSend(
              Destinations.topic(roomId, domain), EventEnvelope.of(type, roomId, payload, clock));
      case "chat" -> deliverChat(roomId, payload);
      default -> throw new IllegalArgumentException("알 수 없는 도메인입니다: " + domain);
    }
  }

  @Override
  public void publish(String boardId, Object event) {
    JsonNode body = jsonMapper.valueToTree(event);
    messaging.convertAndSend(Destinations.tierTopic(boardId), body);
  }

  private void deliverChat(String roomId, Object element) {
    try {
      chatDelivery.deliver(roomId, jsonMapper.valueToTree(element));
    } catch (RuntimeException e) {
      metrics.chatDeliveryFailed();
      summarizeFailure();
    }
  }

  private void summarizeFailure() {
    long failures = failuresSinceSummary.incrementAndGet();
    long last = lastSummaryNanos.get();
    long now = System.nanoTime();
    if (now - last >= FAILURE_SUMMARY_EVERY.toNanos()
        && lastSummaryNanos.compareAndSet(last, now)) {
      failuresSinceSummary.addAndGet(-failures);
      log.warn("chat delivery failed count={} in last minute", failures);
    }
  }
}
