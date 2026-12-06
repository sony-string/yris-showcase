package com.yris.cowatch.common.event.rabbit;

import com.yris.cowatch.common.event.EventEnvelope;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 서버 사이를 오가는 방 이벤트 봉투 — 클라이언트 봉투에 받는 서버가 목적지를 고를 {@code domain}과 낸 서버 {@code origin}을 더한 것이다.
 *
 * <p>받는 서버는 이 둘을 벗기고 나머지를 그대로 내보낸다. 그래서 {@code eventId}·{@code at}은 낸 서버가 한 번 정하고, 방의 모든 서버가 같은 값으로
 * 방송한다 — 서버마다 새로 채우면 클라이언트의 중복 제거 키가 서버 수만큼 갈린다.
 *
 * @param eventId 받는 쪽 중복 제거 키
 * @param domain {@code room}·{@code sync}·{@code chat}
 * @param type 이벤트 이름
 * @param roomId 방
 * @param at 낸 서버의 시각(ISO-8601 UTC, 밀리초)
 * @param payload 이벤트 본문 — 없으면 null
 */
record RealtimeEnvelope(
    String eventId, String domain, String type, String roomId, String at, JsonNode payload) {

  /** 받는 도메인 — 클라이언트 목적지의 마지막 칸이다. */
  static final Set<String> DOMAINS = Set.of("room", "sync", "chat");

  /**
   * 보낼 바이트를 만든다.
   *
   * @param origin 내는 서버의 식별자
   * @param payload 이벤트 본문 — 앱 공용 JSON 매퍼로 한 번 바꾼다
   */
  static byte[] encode(
      JsonMapper mapper,
      String eventId,
      String domain,
      String type,
      String roomId,
      String at,
      String origin,
      Object payload) {
    ObjectNode node = mapper.createObjectNode();
    node.put("eventId", eventId);
    node.put("domain", domain);
    node.put("type", type);
    node.put("roomId", roomId);
    node.put("at", at);
    node.put("origin", origin);
    JsonNode body = payload == null ? null : mapper.valueToTree(payload);
    if (body == null) {
      node.putNull("payload");
    } else {
      node.set("payload", body);
    }
    return mapper.writeValueAsBytes(node);
  }

  /**
   * 받은 바이트를 읽는다.
   *
   * @param routedRoomId 라우팅 키가 가리킨 방 — 본문의 방과 같아야 한다
   * @throws InvalidBridgeMessageException JSON 객체가 아니거나, 도메인을 모르거나, 방이 없거나 라우팅 키의 방과 다르면
   */
  static RealtimeEnvelope decode(JsonMapper mapper, byte[] body, String routedRoomId) {
    JsonNode node;
    try {
      node = mapper.readTree(body);
    } catch (JacksonException e) {
      throw new InvalidBridgeMessageException("not-json");
    }
    if (node == null || !node.isObject()) {
      throw new InvalidBridgeMessageException("not-json");
    }
    String domain = text(node, "domain");
    if (domain == null || !DOMAINS.contains(domain)) {
      throw new InvalidBridgeMessageException("unknown-domain");
    }
    String roomId = text(node, "roomId");
    if (roomId == null || roomId.isEmpty()) {
      throw new InvalidBridgeMessageException("no-room");
    }
    if (!roomId.equals(routedRoomId)) {
      throw new InvalidBridgeMessageException("room-mismatch");
    }
    JsonNode payload = node.get("payload");
    return new RealtimeEnvelope(
        text(node, "eventId"),
        domain,
        text(node, "type"),
        roomId,
        text(node, "at"),
        payload == null || payload.isNull() ? null : payload);
  }

  /** 클라이언트에 내보낼 봉투 — {@code domain}·{@code origin}이 없다. */
  EventEnvelope toClient() {
    return new EventEnvelope(eventId, type, roomId, at, payload);
  }

  /**
   * @return 그 칸이 문자열이면 그 값, 없거나 문자열이 아니면 null
   */
  static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value != null && value.isString() ? value.stringValue() : null;
  }
}
