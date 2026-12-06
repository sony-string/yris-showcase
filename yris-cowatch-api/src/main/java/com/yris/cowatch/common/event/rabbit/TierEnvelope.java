package com.yris.cowatch.common.event.rabbit;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 서버 사이를 오가는 티어표 이벤트 봉투 — 받는 서버가 지연을 잴 {@code at}과 낸 서버 {@code origin}을 이벤트 본문에 두른 것이다. 받는 서버는 본문만
 * 내보낸다.
 *
 * @param boardId 티어표
 * @param at 낸 서버의 시각(ISO-8601 UTC, 밀리초)
 * @param event 이벤트 본문
 */
record TierEnvelope(String boardId, String at, JsonNode event) {

  static byte[] encode(JsonMapper mapper, String boardId, String at, String origin, Object event) {
    ObjectNode node = mapper.createObjectNode();
    node.put("boardId", boardId);
    node.put("at", at);
    node.put("origin", origin);
    node.set("event", mapper.valueToTree(event));
    return mapper.writeValueAsBytes(node);
  }

  /**
   * @param routedBoardId 라우팅 키가 가리킨 티어표 — 본문의 티어표와 같아야 한다
   * @throws InvalidBridgeMessageException JSON 객체가 아니거나, 티어표가 라우팅 키와 다르거나, 본문이 객체가 아니면
   */
  static TierEnvelope decode(JsonMapper mapper, byte[] body, String routedBoardId) {
    JsonNode node;
    try {
      node = mapper.readTree(body);
    } catch (JacksonException e) {
      throw new InvalidBridgeMessageException("not-json");
    }
    if (node == null || !node.isObject()) {
      throw new InvalidBridgeMessageException("not-json");
    }
    String boardId = RealtimeEnvelope.text(node, "boardId");
    if (boardId == null || !boardId.equals(routedBoardId)) {
      throw new InvalidBridgeMessageException("board-mismatch");
    }
    JsonNode event = node.get("event");
    if (event == null || !event.isObject()) {
      throw new InvalidBridgeMessageException("no-event");
    }
    return new TierEnvelope(boardId, RealtimeEnvelope.text(node, "at"), event);
  }
}
