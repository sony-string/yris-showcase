package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.common.room.RoomVisibility;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 로비 커서 — 점수와 조건 요약을 담은 불투명 문자열. */
class LobbyCursorTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String DIGEST =
      LobbyCursor.digest(LobbySort.VIEWER_COUNT_DESC, null, null, "");

  private static String base64(String json) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  @DisplayName("1.7e15대 점수를 잃지 않고 되돌린다")
  void roundTripsLargeScores() {
    long score = 1_790_709_849_123_001L;

    String cursor = LobbyCursor.encode(JSON, score, DIGEST);

    assertThat(cursor).doesNotContain("=");
    assertThat(LobbyCursor.decode(JSON, cursor, DIGEST)).isEqualTo(score);
  }

  @Test
  @DisplayName("커서 안에는 s·q 두 키뿐이고 검색어 원문이 없다")
  void carriesOnlyScoreAndDigest() {
    String digest =
        LobbyCursor.digest(
            LobbySort.CREATED_AT_DESC, null, 17L, LobbySearchText.normalize("진격 정주행"));

    JsonNode body =
        JSON.readTree(Base64.getUrlDecoder().decode(LobbyCursor.encode(JSON, 42, digest)));

    assertThat(body.propertyNames()).containsExactlyInAnyOrder("s", "q");
    assertThat(body.toString()).doesNotContain("진격").doesNotContain("정주행");
  }

  @Nested
  @DisplayName("조건 요약")
  class Digest {

    @Test
    @DisplayName("16진 8자다")
    void isEightHexDigits() {
      assertThat(DIGEST).matches("[0-9a-f]{8}");
    }

    @Test
    @DisplayName("정렬·방 종류·작품·검색어가 하나라도 다르면 달라진다")
    void changesWithEachCondition() {
      assertThat(LobbyCursor.digest(LobbySort.CREATED_AT_DESC, null, null, ""))
          .isNotEqualTo(DIGEST);
      assertThat(LobbyCursor.digest(LobbySort.VIEWER_COUNT_DESC, RoomVisibility.PUBLIC, null, ""))
          .isNotEqualTo(DIGEST);
      assertThat(LobbyCursor.digest(LobbySort.VIEWER_COUNT_DESC, null, 17L, ""))
          .isNotEqualTo(LobbyCursor.digest(LobbySort.VIEWER_COUNT_DESC, null, 23L, ""));
      assertThat(LobbyCursor.digest(LobbySort.VIEWER_COUNT_DESC, null, null, "정주행"))
          .isNotEqualTo(DIGEST);
    }
  }

  @Nested
  @DisplayName("풀 수 없는 커서")
  class Malformed {

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "!!!not-base64!!!",
          "bm90IGpzb24",
          "eyJzIjogMX0",
          "eyJxIjogIjAwMDAwMDAwIn0",
          "WzEsMl0"
        })
    @DisplayName("base64가 아니거나 JSON이 아니거나 키가 빠지면 400이다")
    void rejectsUndecodable(String cursor) {
      assertThatThrownBy(() -> LobbyCursor.decode(JSON, cursor, DIGEST))
          .isInstanceOf(InvalidRequestException.class);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "{\"s\": \"123\", \"q\": \"%s\"}",
          "{\"s\": 1.5, \"q\": \"%s\"}",
          "{\"s\": 99999999999999999999, \"q\": \"%s\"}",
          "{\"s\": 1, \"q\": 12345678}"
        })
    @DisplayName("점수가 정수가 아니거나 조건 요약이 문자열이 아니면 400이다")
    void rejectsWrongTypes(String template) {
      String cursor = base64(template.formatted(DIGEST));

      assertThatThrownBy(() -> LobbyCursor.decode(JSON, cursor, DIGEST))
          .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    @DisplayName("조건 요약이 7자면 400이다")
    void rejectsShortDigest() {
      String cursor = base64("{\"s\": 1, \"q\": \"%s\"}".formatted(DIGEST.substring(1)));

      assertThatThrownBy(() -> LobbyCursor.decode(JSON, cursor, DIGEST.substring(1)))
          .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    @DisplayName("조건 요약이 지금 조건과 다르면 400이다")
    void rejectsOtherConditions() {
      String cursor = LobbyCursor.encode(JSON, 1, DIGEST);
      String other = LobbyCursor.digest(LobbySort.CREATED_AT_DESC, null, null, "");

      assertThatThrownBy(() -> LobbyCursor.decode(JSON, cursor, other))
          .isInstanceOf(InvalidRequestException.class);
    }
  }
}
