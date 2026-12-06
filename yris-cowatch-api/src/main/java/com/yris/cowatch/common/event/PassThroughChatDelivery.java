package com.yris.cowatch.common.event;

import com.yris.cowatch.common.realtime.Destinations;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * 기본 채팅 전달 — 받는 즉시 원소 하나짜리 배열을 봉투 없이 {@code /topic/rooms/{id}/chat}에 보낸다.
 *
 * <p>채팅 구현(방별 100ms 묶음)이 있으면 뜨지 않는다 — 기본 빈 등록은 {@code RealtimeDefaults}가 한다.
 */
public class PassThroughChatDelivery implements ChatDelivery {

  private final SimpMessageSendingOperations messaging;

  public PassThroughChatDelivery(SimpMessageSendingOperations messaging) {
    this.messaging = messaging;
  }

  @Override
  public void deliver(String roomId, JsonNode element) {
    messaging.convertAndSend(
        Destinations.topic(roomId, "chat"), JsonNodeFactory.instance.arrayNode().add(element));
  }
}
