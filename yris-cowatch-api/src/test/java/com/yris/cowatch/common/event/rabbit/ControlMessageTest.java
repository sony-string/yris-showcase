package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.common.event.RoomEndedEnvelope;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 서버 사이 제어 명령 — 회수·종료의 모양과 받은 바이트의 검증. */
class ControlMessageTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final String OTHER_ROOM = "r_00000000000070008000000000000102";
  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final RoomEndedEnvelope ENDED =
      new RoomEndedEnvelope(
          "e_0199a0000000700080000000000000bb",
          ROOM,
          Instant.parse("2026-09-19T12:00:03.120Z"),
          "EMPTY_TIMEOUT");

  @Test
  @DisplayName("회수 명령은 kind·roomId·userId·origin·at을 싣고, 읽으면 같은 값이 나온다")
  void roundTripsRevoke() {
    byte[] body =
        ControlMessage.encodeRevoke(
            JSON, ROOM, USER, "cw-aaaaaaaaaaaa", "2026-09-19T12:00:03.120Z");

    JsonNode node = JSON.readTree(body);
    assertThat(node.propertyNames()).containsExactly("kind", "roomId", "userId", "origin", "at");
    assertThat(node.get("kind").asString()).isEqualTo("REVOKE");
    assertThat(ControlMessage.decode(JSON, body, ROOM))
        .isEqualTo(new ControlMessage.Revoke(ROOM, USER, "cw-aaaaaaaaaaaa"));
  }

  @Test
  @DisplayName("종료 명령은 room.ended 봉투 전체를 싣고 시각은 따로 싣지 않으며, 읽으면 같은 eventId·시각·사유가 나온다")
  void roundTripsEnd() {
    byte[] body = ControlMessage.encodeEnd(JSON, ROOM, "cw-aaaaaaaaaaaa", ENDED);

    JsonNode node = JSON.readTree(body);
    assertThat(node.propertyNames()).containsExactly("kind", "roomId", "origin", "event");
    assertThat(node.get("event").get("type").asString()).isEqualTo("room.ended");
    assertThat(node.get("event").get("payload").get("reason").asString())
        .isEqualTo("EMPTY_TIMEOUT");
    assertThat(ControlMessage.decode(JSON, body, ROOM))
        .isEqualTo(new ControlMessage.End(ROOM, "cw-aaaaaaaaaaaa", ENDED));
  }

  @Test
  @DisplayName("사유가 없는 종료 봉투는 사유 null로 읽힌다")
  void readsEndWithoutReason() {
    RoomEndedEnvelope noReason = new RoomEndedEnvelope(ENDED.eventId(), ROOM, ENDED.at(), null);

    ControlMessage decoded =
        ControlMessage.decode(JSON, ControlMessage.encodeEnd(JSON, ROOM, "cw-x", noReason), ROOM);

    assertThat(decoded).isEqualTo(new ControlMessage.End(ROOM, "cw-x", noReason));
  }

  @Test
  @DisplayName("보낸 종료 봉투를 다시 와이어로 바꾸면 낸 서버의 것과 바이트가 같다")
  void keepsEndedEnvelopeBytes() {
    ControlMessage.End decoded =
        (ControlMessage.End)
            ControlMessage.decode(JSON, ControlMessage.encodeEnd(JSON, ROOM, "cw-x", ENDED), ROOM);

    assertThat(JSON.writeValueAsBytes(decoded.event().toWire()))
        .isEqualTo(JSON.writeValueAsBytes(ENDED.toWire()));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "not-json",
        "\"REVOKE\"",
        "{\"kind\":\"X\",\"roomId\":\"r_00000000000070008000000000000101\"}",
        "{\"roomId\":\"r_00000000000070008000000000000101\"}",
        "{\"kind\":\"REVOKE\",\"roomId\":\"r_00000000000070008000000000000101\",\"origin\":\"o\"}",
        "{\"kind\":\"REVOKE\",\"roomId\":\"r_00000000000070008000000000000101\",\"userId\":\"nope\"}",
        "{\"kind\":\"REVOKE\",\"userId\":\"00000000-0000-7000-8000-000000000003\"}",
        "{\"kind\":\"END\",\"roomId\":\"r_00000000000070008000000000000101\"}",
        "{\"kind\":\"END\",\"roomId\":\"r_00000000000070008000000000000101\",\"event\":"
            + "{\"eventId\":\"e_1\",\"type\":\"room.viewer-count\","
            + "\"roomId\":\"r_00000000000070008000000000000101\",\"at\":\"2026-09-19T12:00:03.120Z\"}}",
        "{\"kind\":\"END\",\"roomId\":\"r_00000000000070008000000000000101\",\"event\":"
            + "{\"eventId\":\"e_1\",\"type\":\"room.ended\","
            + "\"roomId\":\"r_00000000000070008000000000000102\",\"at\":\"2026-09-19T12:00:03.120Z\"}}",
        "{\"kind\":\"END\",\"roomId\":\"r_00000000000070008000000000000101\",\"event\":"
            + "{\"type\":\"room.ended\","
            + "\"roomId\":\"r_00000000000070008000000000000101\",\"at\":\"2026-09-19T12:00:03.120Z\"}}",
        "{\"kind\":\"END\",\"roomId\":\"r_00000000000070008000000000000101\",\"event\":"
            + "{\"eventId\":\"e_1\",\"type\":\"room.ended\","
            + "\"roomId\":\"r_00000000000070008000000000000101\",\"at\":\"yesterday\"}}"
      })
  @DisplayName("kind를 모르거나, 회수에 사용자가 없거나 UUID가 아니거나, 종료에 room.ended 봉투가 제대로 실리지 않았으면 버릴 메시지다")
  void rejectsMalformed(String body) {
    assertThatThrownBy(
            () -> ControlMessage.decode(JSON, body.getBytes(StandardCharsets.UTF_8), ROOM))
        .isInstanceOf(InvalidBridgeMessageException.class);
  }

  @Test
  @DisplayName("본문의 방이 라우팅 키의 방과 다르면 버릴 메시지다")
  void rejectsRoomMismatch() {
    byte[] body = ControlMessage.encodeRevoke(JSON, ROOM, USER, "cw-x", "2026-09-19T12:00:03Z");

    assertThatThrownBy(() -> ControlMessage.decode(JSON, body, OTHER_ROOM))
        .isInstanceOf(InvalidBridgeMessageException.class);
  }
}
