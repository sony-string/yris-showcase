package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.RoomMember;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ViewerCountPayloadTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID JOINED = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final UUID LEFT = UUID.fromString("00000000-0000-7000-8000-000000000003");

  @Test
  @DisplayName(
      "본문은 계약의 일곱 필드만 싣고, 들어온 사람은 userId·nickname·nicknameCode·isHost, 나간 사람은 userId 배열, 곧 끝남이 없으면 null이다")
  void serializesContractShape() {
    ViewerCountPayload payload =
        new ViewerCountPayload(
            2, 7, HOST, 1, List.of(new RoomMember(JOINED, null, null, false)), List.of(LEFT), null);

    JsonNode json = JSON.readTree(JSON.writeValueAsString(payload));

    assertThat(json.propertyNames())
        .containsExactlyInAnyOrder(
            "viewerCount",
            "memberVersion",
            "hostUserId",
            "hostVersion",
            "joined",
            "left",
            "closingAt");
    assertThat(json.get("closingAt").isNull()).isTrue();
    assertThat(json.get("viewerCount").asLong()).isEqualTo(2);
    assertThat(json.get("memberVersion").asLong()).isEqualTo(7);
    assertThat(json.get("hostUserId").asString()).isEqualTo(HOST.toString());
    assertThat(json.get("hostVersion").asLong()).isEqualTo(1);
    JsonNode joined = json.get("joined").get(0);
    assertThat(joined.propertyNames())
        .containsExactlyInAnyOrder("userId", "nickname", "nicknameCode", "isHost");
    assertThat(joined.get("nickname").isNull()).isTrue();
    assertThat(joined.get("isHost").asBoolean()).isFalse();
    assertThat(json.get("left").get(0).asString()).isEqualTo(LEFT.toString());
  }

  @Test
  @DisplayName("곧 끝남은 문자열 그대로 싣는다")
  void carriesClosingAt() {
    ViewerCountPayload payload =
        new ViewerCountPayload(1, 8, HOST, 1, List.of(), List.of(), "2026-10-29T03:12:45.120Z");

    JsonNode json = JSON.readTree(JSON.writeValueAsString(payload));

    assertThat(json.get("closingAt").asString()).isEqualTo("2026-10-29T03:12:45.120Z");
  }
}
