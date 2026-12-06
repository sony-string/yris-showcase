package com.yris.cowatch.common.event.rabbit;

import com.yris.cowatch.common.event.RoomEndedEnvelope;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 서버 사이를 오가는 제어 명령 — 방 구독 거두기 둘.
 *
 * <ul>
 *   <li>{@link Revoke}: 그 사용자의 그 방 구독을 거둔다(강퇴 회수)
 *   <li>{@link End}: 실린 종료 알림을 그 방 구독자에게 보낸 뒤 그 방 구독을 거둔다. 알림과 거두기를 한 메시지에 실어야 받는 서버에서 순서가 지켜진다 —
 *       둘을 따로 보내면 거두기가 먼저 처리돼 알림이 닿지 않을 수 있다
 * </ul>
 */
sealed interface ControlMessage {

  /** 회수 명령의 {@code kind}. */
  String REVOKE = "REVOKE";

  /** 종료 명령의 {@code kind}. */
  String END = "END";

  /** 명령이 가리키는 방. */
  String roomId();

  /** 낸 서버의 식별자. */
  String origin();

  /**
   * 강퇴 회수.
   *
   * @param roomId 방
   * @param userId 회수할 사용자
   * @param origin 낸 서버 — 낸 서버는 자기 연결을 이미 거뒀으므로 되받은 명령을 건너뛴다
   */
  record Revoke(String roomId, UUID userId, String origin) implements ControlMessage {}

  /**
   * 방 종료.
   *
   * @param roomId 방
   * @param origin 낸 서버
   * @param event 그 방 구독자에게 보낼 종료 알림 — 모든 서버가 이 봉투 그대로 보낸다
   */
  record End(String roomId, String origin, RoomEndedEnvelope event) implements ControlMessage {}

  /**
   * 회수 명령의 바이트.
   *
   * @param at 낸 시각(ISO-8601 UTC, 밀리초)
   */
  static byte[] encodeRevoke(
      JsonMapper mapper, String roomId, UUID userId, String origin, String at) {
    ObjectNode node = mapper.createObjectNode();
    node.put("kind", REVOKE);
    node.put("roomId", roomId);
    node.put("userId", userId.toString());
    node.put("origin", origin);
    node.put("at", at);
    return mapper.writeValueAsBytes(node);
  }

  /** 종료 명령의 바이트 — 시각은 실린 알림의 것이라 따로 싣지 않는다. */
  static byte[] encodeEnd(
      JsonMapper mapper, String roomId, String origin, RoomEndedEnvelope event) {
    ObjectNode node = mapper.createObjectNode();
    node.put("kind", END);
    node.put("roomId", roomId);
    node.put("origin", origin);
    node.set("event", mapper.valueToTree(event.toWire()));
    return mapper.writeValueAsBytes(node);
  }

  /**
   * 받은 바이트를 읽는다.
   *
   * @param routedRoomId 라우팅 키가 가리킨 방 — 본문의 방과 같아야 한다
   * @throws InvalidBridgeMessageException 모양이 틀리면
   */
  static ControlMessage decode(JsonMapper mapper, byte[] body, String routedRoomId) {
    JsonNode node;
    try {
      node = mapper.readTree(body);
    } catch (JacksonException e) {
      throw new InvalidBridgeMessageException("not-json");
    }
    if (node == null || !node.isObject()) {
      throw new InvalidBridgeMessageException("not-json");
    }
    String kind = RealtimeEnvelope.text(node, "kind");
    String roomId = RealtimeEnvelope.text(node, "roomId");
    if (roomId == null || !roomId.equals(routedRoomId)) {
      throw new InvalidBridgeMessageException("room-mismatch");
    }
    String origin = RealtimeEnvelope.text(node, "origin");
    if (REVOKE.equals(kind)) {
      return new Revoke(roomId, userId(node), origin);
    }
    if (END.equals(kind)) {
      return new End(roomId, origin, endedEvent(node.get("event"), roomId));
    }
    throw new InvalidBridgeMessageException("unknown-kind");
  }

  private static UUID userId(JsonNode node) {
    String userId = RealtimeEnvelope.text(node, "userId");
    if (userId == null) {
      throw new InvalidBridgeMessageException("no-user");
    }
    try {
      return UUID.fromString(userId);
    } catch (IllegalArgumentException e) {
      throw new InvalidBridgeMessageException("bad-user");
    }
  }

  private static RoomEndedEnvelope endedEvent(JsonNode event, String roomId) {
    if (event == null || !event.isObject()) {
      throw new InvalidBridgeMessageException("no-event");
    }
    String eventId = RealtimeEnvelope.text(event, "eventId");
    if (!RoomEndedEnvelope.TYPE.equals(RealtimeEnvelope.text(event, "type"))
        || !roomId.equals(RealtimeEnvelope.text(event, "roomId"))
        || eventId == null
        || eventId.isEmpty()) {
      throw new InvalidBridgeMessageException("bad-event");
    }
    Instant at;
    try {
      at = Instant.parse(String.valueOf(RealtimeEnvelope.text(event, "at")));
    } catch (DateTimeParseException e) {
      throw new InvalidBridgeMessageException("bad-event");
    }
    JsonNode payload = event.get("payload");
    String reason =
        payload != null && payload.isObject() ? RealtimeEnvelope.text(payload, "reason") : null;
    return new RoomEndedEnvelope(eventId, roomId, at, reason);
  }
}
