package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.common.event.EventEnvelope;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** 서버 사이 방 이벤트 봉투 — 보낼 바이트의 모양, 받은 바이트의 검증, 클라이언트 봉투로 벗기기. */
class RealtimeEnvelopeTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final String EVENT_ID = "e_0199a0000000700080000000000000aa";
  private static final String AT = "2026-09-19T12:00:03.120Z";

  /**
   * 본문 하나.
   *
   * @param viewerCount 숫자 칸
   * @param note 값이 없을 수 있는 칸
   * @param joined 목록 칸
   */
  record Payload(int viewerCount, String note, List<Map<String, Object>> joined) {}

  private static byte[] encode(String domain, Object payload) {
    return RealtimeEnvelope.encode(
        JSON, EVENT_ID, domain, "room.viewer-count", ROOM, AT, "cw-0123456789ab", payload);
  }

  @Test
  @DisplayName("보내는 봉투는 eventId·domain·type·roomId·at·origin·payload 순서다")
  void encodesFieldsInContractOrder() {
    String json = new String(encode("room", Map.of("viewerCount", 3)), StandardCharsets.UTF_8);

    assertThat(json)
        .isEqualTo(
            "{\"eventId\":\""
                + EVENT_ID
                + "\",\"domain\":\"room\",\"type\":\"room.viewer-count\",\"roomId\":\""
                + ROOM
                + "\",\"at\":\""
                + AT
                + "\",\"origin\":\"cw-0123456789ab\",\"payload\":{\"viewerCount\":3}}");
  }

  @Test
  @DisplayName("받은 봉투에서 domain·origin을 벗긴 클라이언트 봉투는 같은 본문을 바로 직렬화한 것과 바이트가 같다")
  void stripsToClientEnvelopeWithSameBytes() {
    Map<String, Object> member = new LinkedHashMap<>();
    member.put("userId", "u-1");
    member.put("nickname", "의현");
    member.put("isHost", false);
    Payload payload = new Payload(38, null, List.of(member));

    RealtimeEnvelope received = RealtimeEnvelope.decode(JSON, encode("room", payload), ROOM);

    byte[] viaBridge = JSON.writeValueAsBytes(received.toClient());
    byte[] local =
        JSON.writeValueAsBytes(new EventEnvelope(EVENT_ID, "room.viewer-count", ROOM, AT, payload));
    assertThat(viaBridge).isEqualTo(local);
    assertThat(new String(viaBridge, StandardCharsets.UTF_8))
        .doesNotContain("domain")
        .doesNotContain("origin");
  }

  @Test
  @DisplayName("본문이 없으면 클라이언트 봉투의 payload도 null이다")
  void keepsNullPayload() {
    RealtimeEnvelope received = RealtimeEnvelope.decode(JSON, encode("sync", null), ROOM);

    assertThat(received.payload()).isNull();
    assertThat(JSON.writeValueAsBytes(received.toClient()))
        .isEqualTo(
            JSON.writeValueAsBytes(
                new EventEnvelope(EVENT_ID, "room.viewer-count", ROOM, AT, null)));
  }

  @Test
  @DisplayName("채팅 봉투의 payload는 원소 그대로다")
  void keepsChatElement() {
    RealtimeEnvelope received =
        RealtimeEnvelope.decode(JSON, encode("chat", Map.of("i", "m_1", "b", "hi")), ROOM);

    assertThat(received.domain()).isEqualTo("chat");
    assertThat(received.payload().get("i").asString()).isEqualTo("m_1");
    assertThat(received.payload().get("b").asString()).isEqualTo("hi");
    assertThat(received.payload().has("eventId")).isFalse();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "not-json",
        "[1,2]",
        "{\"domain\":\"foo\",\"roomId\":\"r_00000000000070008000000000000101\"}",
        "{\"domain\":\"room\"}",
        "{\"domain\":\"room\",\"roomId\":\"\"}",
        "{\"domain\":\"room\",\"roomId\":\"r_00000000000070008000000000000102\"}",
        "{\"domain\":1,\"roomId\":\"r_00000000000070008000000000000101\"}"
      })
  @DisplayName("JSON 객체가 아니거나, 도메인을 모르거나, 방이 없거나 라우팅 키의 방과 다르면 버릴 메시지다")
  void rejectsMalformed(String body) {
    assertThatThrownBy(
            () -> RealtimeEnvelope.decode(JSON, body.getBytes(StandardCharsets.UTF_8), ROOM))
        .isInstanceOf(InvalidBridgeMessageException.class);
  }

  @Test
  @DisplayName("라우팅 키에서 방을 읽지 못했으면(null) 어떤 본문도 버릴 메시지다")
  void rejectsWhenRoutingKeyHasNoRoom() {
    assertThatThrownBy(() -> RealtimeEnvelope.decode(JSON, encode("room", Map.of()), null))
        .isInstanceOf(InvalidBridgeMessageException.class);
  }
}
