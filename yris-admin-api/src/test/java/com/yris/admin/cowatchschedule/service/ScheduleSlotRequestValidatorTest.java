package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
import com.yris.admin.cowatchschedule.service.ScheduleSlotRequestValidator.SlotRequest;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 운영 편성 넣기 본문 형식 — 400 {@code invalid-request}, 처음 어긴 칸 이름만 {@code detail}에. */
class ScheduleSlotRequestValidatorTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private static JsonNode json(String raw) {
    return JSON.readTree(raw);
  }

  @Test
  @DisplayName("형식을 지킨 본문 — 오프셋 +09:00 도 Z 도 같은 시각으로 받는다")
  void acceptsOffsets() {
    SlotRequest kst =
        ScheduleSlotRequestValidator.create(
            json(
                """
                {"cowatchTitleId":3,"episodeRange":{"startCowatchEpisodeId":49,"endCowatchEpisodeId":50},
                 "startsAt":"2026-10-28T21:00:00+09:00","extra":true}
                """));
    SlotRequest utc =
        ScheduleSlotRequestValidator.create(
            json(
                """
                {"cowatchTitleId":3,"episodeRange":{"startCowatchEpisodeId":49,"endCowatchEpisodeId":50},
                 "startsAt":"2026-10-28T12:00:00Z"}
                """));

    assertThat(kst)
        .isEqualTo(
            new SlotRequest(3, 49, 50, Instant.parse("2026-10-28T12:00:00Z"), Provider.NETFLIX));
    assertThat(utc).isEqualTo(kst);
  }

  /** 회차 범위까지 맞는 본문 — 뒤에 칸 하나를 이어 붙여 {@code startsAt}만 바꾼다. */
  private static final String RANGE_OK =
      "{\"cowatchTitleId\":3,"
          + "\"episodeRange\":{\"startCowatchEpisodeId\":49,\"endCowatchEpisodeId\":50}";

  static Stream<Arguments> invalidBodies() {
    return Stream.of(
        Arguments.of("[]", "cowatchTitleId"),
        Arguments.of("{}", "cowatchTitleId"),
        Arguments.of("{\"cowatchTitleId\":\"3\"}", "cowatchTitleId"),
        Arguments.of("{\"cowatchTitleId\":3.5}", "cowatchTitleId"),
        Arguments.of("{\"cowatchTitleId\":0}", "cowatchTitleId"),
        Arguments.of("{\"cowatchTitleId\":3}", "episodeRange"),
        Arguments.of("{\"cowatchTitleId\":3,\"episodeRange\":[49,50]}", "episodeRange"),
        Arguments.of(
            "{\"cowatchTitleId\":3,\"episodeRange\":{\"endCowatchEpisodeId\":50}}",
            "episodeRange.startCowatchEpisodeId"),
        Arguments.of(
            "{\"cowatchTitleId\":3,"
                + "\"episodeRange\":{\"startCowatchEpisodeId\":49,\"endCowatchEpisodeId\":-1}}",
            "episodeRange.endCowatchEpisodeId"),
        Arguments.of(RANGE_OK + "}", "startsAt"),
        Arguments.of(RANGE_OK + ",\"startsAt\":1}", "startsAt"),
        Arguments.of(RANGE_OK + ",\"startsAt\":\"2026-10-28T21:00:00\"}", "startsAt"),
        Arguments.of(RANGE_OK + ",\"startsAt\":\"내일 9시\"}", "startsAt"));
  }

  @ParameterizedTest(name = "[{index}] {1}")
  @MethodSource("invalidBodies")
  @DisplayName("빠진 칸·타입 틀림·오프셋 없는 시각은 400 invalid-request — 처음 어긴 칸 이름만")
  void rejects(String body, String field) {
    assertThatThrownBy(() -> ScheduleSlotRequestValidator.create(json(body)))
        .isInstanceOfSatisfying(
            CowatchScheduleException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
              assertThat(e.getMessage()).isEqualTo(field + " is invalid");
            });
  }

  @Test
  @DisplayName("본문이 null 이면 첫 칸에서 걸린다")
  void nullBody() {
    assertThatThrownBy(() -> ScheduleSlotRequestValidator.create(null))
        .isInstanceOf(CowatchScheduleException.class)
        .hasMessage("cowatchTitleId is invalid");
  }
}
