package com.yris.cowatch.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.room.dto.api.external.request.CreateRoomRequest;
import com.yris.cowatch.room.repository.RoomSummary;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 편성 방 칸(편성표 계약 「봇 방과 잇기」)의 JSON — 롤링 배포 중 옛 요약은 편성 시작 시각 없이 읽히고, 생성 요청의 편성 ID는 선택 칸이다.
 *
 * <p>공통 매퍼 설정은 {@link JacksonConfigTest}와 같게 만든다.
 */
class ScheduledSummaryJsonTest {

  private static final JsonMapper STRICT = strictMapper();

  private static final Instant STARTS_AT = Instant.parse("2026-10-28T12:00:00Z");

  private static JsonMapper strictMapper() {
    JsonMapper.Builder builder = JsonMapper.builder();
    new JacksonConfig().strictScalarTypes().customize(builder);
    return builder.build();
  }

  private static RoomSummary summary(Instant scheduledStartsAt) {
    return new RoomSummary(
        "r_0192b3c45d6e7f809a1b2c3d4e5f6a7b",
        "시계 봇 방",
        RoomVisibility.PUBLIC,
        new RoomSummary.Anime(17, 9L, new AnimeTitle("진격의 거인", null), null, null),
        new EpisodeRange(new EpisodeRef(4127, 2, 1), new EpisodeRef(4128, 2, 2)),
        new EpisodeRef(4127, 2, 1),
        UUID.randomUUID(),
        Instant.parse("2026-10-28T11:40:00.123Z"),
        true,
        scheduledStartsAt);
  }

  @Test
  @DisplayName("편성 시작 시각 칸이 없는 옛 요약·null은 null로 읽고, 다른 칸은 그대로다")
  void readsOldSummaryWithoutScheduledStartsAt() {
    RoomSummary scheduled = summary(STARTS_AT);
    ObjectNode written = (ObjectNode) STRICT.readTree(STRICT.writeValueAsString(scheduled));
    ObjectNode withoutKey = written.deepCopy();
    withoutKey.remove("scheduledStartsAt");
    ObjectNode withNull = written.deepCopy();
    withNull.putNull("scheduledStartsAt");

    RoomSummary fromOld = STRICT.treeToValue(withoutKey, RoomSummary.class);
    assertThat(fromOld.scheduledStartsAt()).as("① 키 없음").isNull();
    assertThat(fromOld)
        .usingRecursiveComparison()
        .ignoringFields("scheduledStartsAt")
        .isEqualTo(scheduled);
    assertThat(STRICT.treeToValue(withNull, RoomSummary.class).scheduledStartsAt())
        .as("② null")
        .isNull();
  }

  @Test
  @DisplayName("편성 시작 시각은 ISO-8601 UTC 문자열로 쓰고 그대로 되읽는다 — 편성 방이 아닌 요약은 키를 null로 싣는다")
  void roundTripsScheduledStartsAt() {
    RoomSummary scheduled = summary(STARTS_AT);
    ObjectNode written = (ObjectNode) STRICT.readTree(STRICT.writeValueAsString(scheduled));

    assertThat(written.get("scheduledStartsAt").asString()).isEqualTo("2026-10-28T12:00:00Z");
    assertThat(STRICT.readValue(STRICT.writeValueAsString(scheduled), RoomSummary.class))
        .isEqualTo(scheduled);

    RoomSummary plain =
        new RoomSummary(
            scheduled.roomId(),
            scheduled.title(),
            scheduled.visibility(),
            scheduled.anime(),
            scheduled.episodeRange(),
            scheduled.nowEpisode(),
            scheduled.hostId(),
            scheduled.createdAt(),
            false);
    ObjectNode plainWritten = (ObjectNode) STRICT.readTree(STRICT.writeValueAsString(plain));
    assertThat(plainWritten.has("scheduledStartsAt")).isTrue();
    assertThat(plainWritten.get("scheduledStartsAt").isNull()).isTrue();
  }

  /** OTT 칸이 생기기 전 레코드 — 롤링 중 옛 태스크가 새 요약을 읽는 모양(FDH-409 케이스 39). */
  record SummaryWithoutProvider(
      String roomId,
      String title,
      RoomVisibility visibility,
      RoomSummary.Anime anime,
      EpisodeRange episodeRange,
      EpisodeRef nowEpisode,
      UUID hostId,
      Instant createdAt,
      Boolean createdBySystem,
      Instant scheduledStartsAt) {}

  private static RoomSummary tvingSummary() {
    RoomSummary base = summary(null);
    return new RoomSummary(
        base.roomId(),
        base.title(),
        base.visibility(),
        base.anime(),
        base.episodeRange(),
        base.nowEpisode(),
        base.hostId(),
        base.createdAt(),
        base.createdBySystem(),
        null,
        OttProvider.TVING);
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 38 — provider 칸이 없는 옛 요약·null은 NETFLIX로 읽고 다른 칸은 그대로이며, TVING 요약은 글자 TVING으로 쓰고 그대로"
          + " 되읽는다")
  void readsOldSummaryWithoutProvider() {
    RoomSummary tving = tvingSummary();
    ObjectNode written = (ObjectNode) STRICT.readTree(STRICT.writeValueAsString(tving));
    ObjectNode withoutKey = written.deepCopy();
    withoutKey.remove("provider");
    ObjectNode withNull = written.deepCopy();
    withNull.putNull("provider");

    assertThat(written.get("provider").asString()).isEqualTo("TVING");
    assertThat(STRICT.readValue(STRICT.writeValueAsString(tving), RoomSummary.class))
        .isEqualTo(tving);
    RoomSummary fromOld = STRICT.treeToValue(withoutKey, RoomSummary.class);
    assertThat(fromOld.provider()).as("① 키 없음").isEqualTo(OttProvider.NETFLIX);
    assertThat(fromOld).usingRecursiveComparison().ignoringFields("provider").isEqualTo(tving);
    assertThat(STRICT.treeToValue(withNull, RoomSummary.class).provider())
        .as("② null")
        .isEqualTo(OttProvider.NETFLIX);
  }

  @Test
  @DisplayName("FDH-409 케이스 39 — provider 든 새 요약을 provider 없는 옛 레코드로 읽어도 예외가 없다")
  void oldRecordIgnoresProvider() {
    RoomSummary tving = tvingSummary();

    SummaryWithoutProvider old =
        STRICT.readValue(STRICT.writeValueAsString(tving), SummaryWithoutProvider.class);

    assertThat(old.roomId()).isEqualTo(tving.roomId());
    assertThat(old.createdBySystem()).isTrue();
  }

  @Test
  @DisplayName("생성 요청의 편성 ID는 선택 칸 — 없으면 null, 문자열이면 그대로 받는다")
  void readsOptionalScheduleSlotId() {
    String body =
        """
        {"title": "시계 봇 방", "visibility": "PUBLIC", "cowatchTitleId": 17,
         "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4128}%s}
        """;

    assertThat(STRICT.readValue(body.formatted(""), CreateRoomRequest.class).scheduleSlotId())
        .isNull();
    assertThat(
            STRICT
                .readValue(
                    body.formatted(
                        ", \"scheduleSlotId\": \"0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a\""),
                    CreateRoomRequest.class)
                .scheduleSlotId())
        .isEqualTo("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");
  }

  @Test
  @DisplayName("생성 요청의 편성 ID 칸에 숫자가 오면 바꿔 받지 않는다(400 invalid-request의 근거)")
  void rejectsNumericScheduleSlotId() {
    assertThatThrownBy(
            () ->
                STRICT.readValue(
                    """
                    {"title": "t", "visibility": "PUBLIC", "cowatchTitleId": 17,
                     "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4128},
                     "scheduleSlotId": 3}
                    """,
                    CreateRoomRequest.class))
        .isInstanceOf(MismatchedInputException.class);
  }
}
