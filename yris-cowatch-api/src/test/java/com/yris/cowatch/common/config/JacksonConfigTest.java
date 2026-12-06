package com.yris.cowatch.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.room.dto.api.external.request.CreateRoomRequest;
import com.yris.cowatch.room.dto.api.external.request.JoinRoomRequest;
import com.yris.cowatch.room.dto.api.external.request.StubHostRequest;
import com.yris.cowatch.room.repository.LobbyAnime;
import com.yris.cowatch.room.repository.RoomSummary;
import com.yris.cowatch.room.service.JoinRecord;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 공통 JSON 매퍼의 스칼라 형 변환 끄기 — 요청 본문은 타입이 맞아야 하고, 서버 안 값은 그대로 되읽힌다. */
class JacksonConfigTest {

  private static final JsonMapper STRICT = strictMapper();

  private static JsonMapper strictMapper() {
    JsonMapper.Builder builder = JsonMapper.builder();
    new JacksonConfig().strictScalarTypes().customize(builder);
    return builder.build();
  }

  private static String createBody(String cowatchTitleId, String start, String title) {
    return """
        {"title": %s, "visibility": "PUBLIC", "cowatchTitleId": %s,
         "episodeRange": {"startCowatchEpisodeId": %s, "endCowatchEpisodeId": 4138}}
        """
        .formatted(title, cowatchTitleId, start);
  }

  @Nested
  @DisplayName("요청 본문")
  class RequestBodies {

    @ParameterizedTest(name = "cowatchTitleId {0}")
    @ValueSource(strings = {"17.5", "1.7e1", "\"17\"", "\"\""})
    @DisplayName("정수 칸의 소수·숫자 문자열·빈 문자열은 바꿔 받지 않는다")
    void rejectsNonIntegerId(String value) {
      assertThatThrownBy(
              () -> STRICT.readValue(createBody(value, "4127", "\"t\""), CreateRoomRequest.class))
          .isInstanceOf(MismatchedInputException.class);
    }

    @Test
    @DisplayName("안쪽 객체의 정수 칸에 소수가 오면 바꿔 받지 않는다")
    void rejectsNestedFloat() {
      assertThatThrownBy(
              () -> STRICT.readValue(createBody("17", "4127.5", "\"t\""), CreateRoomRequest.class))
          .isInstanceOf(MismatchedInputException.class);
    }

    @ParameterizedTest(name = "title {0}")
    @ValueSource(strings = {"123", "1.5", "true"})
    @DisplayName("문자열 칸의 숫자·불리언은 바꿔 받지 않는다")
    void rejectsNonStringTitle(String value) {
      assertThatThrownBy(
              () -> STRICT.readValue(createBody("17", "4127", value), CreateRoomRequest.class))
          .isInstanceOf(MismatchedInputException.class);
    }

    @Test
    @DisplayName("입장 코드 칸에 숫자가 오면 바꿔 받지 않는다")
    void rejectsNumericJoinCode() {
      assertThatThrownBy(() -> STRICT.readValue("{\"joinCode\": 123456}", JoinRoomRequest.class))
          .isInstanceOf(MismatchedInputException.class);
    }

    @Test
    @DisplayName("모든 칸의 타입이 맞으면 그대로 받는다")
    void acceptsExactTypes() {
      assertThat(STRICT.readValue(createBody("17", "4127", "\"t\""), CreateRoomRequest.class))
          .isEqualTo(
              new CreateRoomRequest(
                  "t", "PUBLIC", 17L, new CreateRoomRequest.EpisodeRange(4127L, 4138L), null));
    }

    @Test
    @DisplayName("UUID 칸은 문자열 그대로 받는다 — 문자열 값의 해석이지 형 변환이 아니다")
    void acceptsUuidString() {
      UUID user = UUID.randomUUID();

      assertThat(STRICT.readValue("{\"userId\": \"" + user + "\"}", StubHostRequest.class))
          .isEqualTo(new StubHostRequest(user));
    }
  }

  @Nested
  @DisplayName("서버 안 값")
  class InternalValues {

    @Test
    @DisplayName("로비 요약은 쓴 그대로 되읽힌다 — null 작품 값·회차 번호 포함")
    void roundTripsSummary() {
      RoomSummary summary =
          new RoomSummary(
              "r_0192b3c45d6e7f809a1b2c3d4e5f6a7b",
              "방",
              RoomVisibility.PRIVATE,
              new RoomSummary.Anime(23, null, new AnimeTitle("예시 작품", null), null, null),
              new EpisodeRange(new EpisodeRef(2301, 1, 1), new EpisodeRef(2303, null, null)),
              new EpisodeRef(2302, 1, 2),
              UUID.randomUUID(),
              Instant.parse("2026-09-30T01:00:00.123Z"),
              false);

      assertThat(STRICT.readValue(STRICT.writeValueAsString(summary), RoomSummary.class))
          .isEqualTo(summary);
    }

    @Test
    @DisplayName(
        "FDH-336 케이스 16 — 봇이 연 방 칸이 없는 옛 요약·null은 거짓으로, true는 그대로 예외 없이 되읽힌다"
            + " (yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md §4)")
    void readsCreatedBySystemOfOldSummary() {
      RoomSummary botRoom =
          new RoomSummary(
              "r_0192b3c45d6e7f809a1b2c3d4e5f6a7b",
              "방",
              RoomVisibility.PUBLIC,
              new RoomSummary.Anime(23, 9L, new AnimeTitle("예시 작품", null), null, null),
              new EpisodeRange(new EpisodeRef(2301, 1, 1), new EpisodeRef(2303, 1, 3)),
              new EpisodeRef(2301, 1, 1),
              UUID.randomUUID(),
              Instant.parse("2026-09-30T01:00:00.123Z"),
              true);
      ObjectNode written = (ObjectNode) STRICT.readTree(STRICT.writeValueAsString(botRoom));
      ObjectNode withoutKey = written.deepCopy();
      withoutKey.remove("createdBySystem");
      ObjectNode withNull = written.deepCopy();
      withNull.putNull("createdBySystem");

      assertThat(STRICT.treeToValue(withoutKey, RoomSummary.class).createdBySystem())
          .as("① 키 없음")
          .isFalse();
      assertThat(STRICT.treeToValue(withNull, RoomSummary.class).createdBySystem())
          .as("② null")
          .isFalse();
      assertThat(STRICT.readValue(STRICT.writeValueAsString(botRoom), RoomSummary.class))
          .as("③ true 왕복")
          .isEqualTo(botRoom);
      assertThat(written.get("createdBySystem").isBoolean()).isTrue();
    }

    @Test
    @DisplayName("보류 기록은 보류 목록의 모양(종류 칸을 더하고 빼기)을 거쳐도 쓴 그대로 되읽힌다")
    void roundTripsPendingRecord() {
      JoinRecord record =
          new JoinRecord(
              "r_0192b3c45d6e7f809a1b2c3d4e5f6a7b",
              UUID.randomUUID(),
              Instant.parse("2026-09-30T01:00:00.123456Z"));
      ObjectNode withType = STRICT.createObjectNode().put("type", "JOIN");
      withType.setAll((ObjectNode) STRICT.valueToTree(record));
      ObjectNode read = (ObjectNode) STRICT.readTree(STRICT.writeValueAsString(withType));
      read.remove("type");

      assertThat(STRICT.treeToValue(read, JoinRecord.class)).isEqualTo(record);
    }

    @Test
    @DisplayName("작품 집계 값은 쓴 그대로 되읽힌다 — null 이은 작품 포함")
    void roundTripsLobbyAnime() {
      LobbyAnime anime = new LobbyAnime(null, new AnimeTitle("예시 작품", null));

      assertThat(STRICT.readValue(STRICT.writeValueAsString(anime), LobbyAnime.class))
          .isEqualTo(anime);
    }
  }
}
