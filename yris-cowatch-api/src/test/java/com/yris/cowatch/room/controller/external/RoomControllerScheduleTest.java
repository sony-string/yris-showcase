package com.yris.cowatch.room.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.profile.GuestArrivals;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomHost;
import com.yris.cowatch.common.room.RoomMe;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.room.dto.interdomain.command.CreateRoomCommand;
import com.yris.cowatch.room.service.KickService;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.room.service.RoomQueryService;
import com.yris.cowatch.schedule.service.ScheduleException;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 방 생성의 편성 ID(편성표 계약 「봇 방과 잇기」) — 요청의 {@code scheduleSlotId}를 명령으로 옮기고, 응답의 {@code
 * scheduledStartsAt}을 싣는다. 회원 거부·편성 검사 자체는 서비스·통합 테스트가 본다.
 */
@WebMvcTest(controllers = RoomController.class)
class RoomControllerScheduleTest {

  private static final String ROOM = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c";
  private static final UUID BOT = UUID.fromString("00000000-0000-7000-8000-0000000000b0");
  private static final String SLOT = "0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a";
  private static final Instant STARTS_AT = Instant.parse("2026-10-28T12:00:00Z");

  private static final String BODY =
      """
      {"title": "시계 봇 방", "visibility": "PUBLIC", "cowatchTitleId": 17,
       "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4128}%s}
      """;

  @Autowired private MockMvcTester mvc;
  @MockitoBean private RoomCommandService commands;
  @MockitoBean private RoomQueryService queries;
  @MockitoBean private KickService kicks;
  @MockitoBean private GuestArrivals guestArrivals;

  private static RoomSnapshot snapshot(RoomVisibility visibility, RoomMe me, Instant startsAt) {
    return new RoomSnapshot(
        ROOM,
        "시계 봇 방",
        RoomStatus.LIVE,
        visibility,
        new RoomAnime(17, 9L, new AnimeTitle("진격의 거인", null), null, null),
        new EpisodeRange(new EpisodeRef(4127, 2, 1), new EpisodeRef(4128, 2, 2)),
        new RoomHost(BOT, "시계", "000001"),
        0,
        0,
        me,
        Instant.parse("2026-10-28T11:40:00Z"),
        null,
        null,
        null,
        null,
        null,
        null,
        startsAt);
  }

  private MvcTestResult create(String token, String body) {
    return mvc.post()
        .uri("/v1/rooms")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  @Test
  @DisplayName(
      "몸통의 scheduleSlotId를 시스템 계정 문맥과 함께 명령으로 옮기고, 응답에 scheduledStartsAt을 ISO-8601 UTC로 싣는다")
  void passesScheduleSlotId() {
    when(commands.create(any()))
        .thenReturn(snapshot(RoomVisibility.PUBLIC, new RoomMe(BOT, true), STARTS_AT));

    MvcTestResult result =
        create(
            TestTokens.systemAccess(BOT),
            BODY.formatted(", \"scheduleSlotId\": \"%s\"".formatted(SLOT)));

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.scheduledStartsAt")
        .isEqualTo("2026-10-28T12:00:00Z");
    ArgumentCaptor<CreateRoomCommand> command = ArgumentCaptor.forClass(CreateRoomCommand.class);
    verify(commands).create(command.capture());
    assertThat(command.getValue().scheduleSlotId()).isEqualTo(SLOT);
    assertThat(command.getValue().usage().systemAccount()).isTrue();
    assertThat(command.getValue().toString()).contains("scheduleSlotId=" + SLOT);
  }

  @Test
  @DisplayName("scheduleSlotId가 없거나 null이면 명령의 편성 ID는 null이고, 응답의 scheduledStartsAt 키는 null로 남는다")
  void omitsScheduleSlotId() {
    when(commands.create(any()))
        .thenReturn(snapshot(RoomVisibility.PUBLIC, new RoomMe(BOT, true), null));

    for (String extra : List.of("", ", \"scheduleSlotId\": null")) {
      MvcTestResult result = create(TestTokens.access(BOT), BODY.formatted(extra));

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().hasPath("$.scheduledStartsAt");
      assertThat(result).bodyJson().extractingPath("$.scheduledStartsAt").isNull();
    }
    verify(commands, times(2))
        .create(
            new CreateRoomCommand(
                BOT, "시계 봇 방", RoomVisibility.PUBLIC, 17, 4127, 4128, null, UsageContext.NONE));
  }

  @Test
  @DisplayName("서비스가 schedule-slot-forbidden을 던지면 403 ProblemDetail, type은 슬러그 그대로다")
  void rendersSlotForbidden() {
    when(commands.create(any())).thenThrow(ScheduleException.slotForbidden());

    MvcTestResult result =
        create(
            TestTokens.access(BOT), BODY.formatted(", \"scheduleSlotId\": \"%s\"".formatted(SLOT)));

    assertThat(result)
        .hasStatus(HttpStatus.FORBIDDEN)
        .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("schedule-slot-forbidden");
  }

  @Test
  @DisplayName("비번방 비참여자에게 가린 응답에도 scheduledStartsAt은 로비 카드 수준 값이라 싣는다")
  void keepsScheduledStartsAtWhenMasked() {
    when(queries.get(any(), any())).thenReturn(snapshot(RoomVisibility.PRIVATE, null, STARTS_AT));

    MvcTestResult result =
        mvc.get()
            .uri("/v1/rooms/{roomId}", ROOM)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(BOT))
            .exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.hostVersion").isNull();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.scheduledStartsAt")
        .isEqualTo("2026-10-28T12:00:00Z");
  }
}
