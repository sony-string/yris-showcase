package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yris.admin.common.config.CowatchScheduleProperties;
import com.yris.admin.common.exception.YrisException;
import com.yris.admin.cowatchbot.service.CatalogTitle;
import com.yris.admin.cowatchbot.service.CatalogTitle.CatalogEpisode;
import com.yris.admin.cowatchbot.service.CowatchBotCatalogReader;
import com.yris.admin.cowatchbot.service.CowatchBotSettingsValidator;
import com.yris.admin.cowatchbot.service.ScheduledBotSettings;
import com.yris.admin.cowatchbot.service.moderation.ModerationFixtures;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 편성 봇 설정 — 편성 한 칸 → 감독 {@code settings}(7칸 + {@code schedule}, 고정 계약). */
class ScheduleBotSettingsFactoryTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID SLOT = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");

  private static final CatalogTitle FRIEREN =
      new CatalogTitle(
          7,
          "장송의 프리렌",
          true,
          List.of(
              new CatalogEpisode(70, 1, 1, "모험의 끝", 81_001L, 1440),
              new CatalogEpisode(71, 1, 2, "마법 같은 거", null, 1440),
              new CatalogEpisode(72, 1, 3, "사람을 죽이는 마법", 81_003L, 1440)));

  private final CowatchBotCatalogReader catalogReader = mock(CowatchBotCatalogReader.class);
  private final ScheduleBotSettingsFactory factory =
      new ScheduleBotSettingsFactory(
          catalogReader,
          new CowatchBotSettingsValidator(
              ModerationFixtures.moderator(), ModerationFixtures.forbiddenWords()),
          new CowatchScheduleProperties(null, null, null));

  private static DispatchSlot slot(long start, long end) {
    return new DispatchSlot(
        SLOT,
        Instant.parse("2026-10-28T12:00:00Z"),
        Instant.parse("2026-10-28T13:12:00Z"),
        7,
        start,
        end);
  }

  @Test
  @DisplayName("설정 — 범위·[21:00 편성] 제목·다시 열기 끔·앞당김 0·회차 끝 안내 없음, schedule 은 편성 ID·UTC Z 시각·입장 안내")
  void buildsPinnedShape() {
    when(catalogReader.load(7)).thenReturn(Optional.of(FRIEREN));

    ScheduledBotSettings settings = factory.build(slot(70, 72));

    assertThat(settings.roomTitle()).isEqualTo("[21:00 편성] 장송의 프리렌 1~3화");
    assertThat(settings.reopenAfterFinal()).isFalse();
    assertThat(settings.endTrimSec()).isZero();
    assertThat(settings.waitNotice().leadSec()).isEqualTo(60);
    assertThat(settings.waitNotice().nextEpisodeText()).isEmpty();
    assertThat(settings.waitNotice().finalEpisodeText()).isEmpty();
    assertThat(settings.schedule())
        .isEqualTo(
            new ScheduledBotSettings.Schedule(
                SLOT.toString(),
                "2026-10-28T12:00:00Z",
                "2026-10-28T13:12:00Z",
                "{time}에 시작해요. {remaining} 남았어요. 그대로 기다려 주세요!"));
  }

  @Test
  @DisplayName("직렬화 — settings 칸 9개(7칸 + schedule + provider), schedule 칸 이름·순서가 고정 계약 그대로")
  void serializesPinnedKeys() {
    when(catalogReader.load(7)).thenReturn(Optional.of(FRIEREN));

    @SuppressWarnings("unchecked")
    Map<String, Object> json =
        JSON.readValue(JSON.writeValueAsString(factory.build(slot(70, 70))), LinkedHashMap.class);

    assertThat(json.keySet())
        .containsExactly(
            "cowatchTitleId",
            "startCowatchEpisodeId",
            "endCowatchEpisodeId",
            "roomTitle",
            "reopenAfterFinal",
            "endTrimSec",
            "waitNotice",
            "schedule",
            "provider");
    assertThat(json.get("provider")).as("편성 칸 OTT(SPEC-FDH-409-admin §3.6)").isEqualTo("NETFLIX");
    @SuppressWarnings("unchecked")
    Map<String, Object> schedule = (Map<String, Object>) json.get("schedule");
    assertThat(schedule.keySet()).containsExactly("slotId", "startsAt", "endsAt", "joinNoticeText");
    assertThat(schedule.get("startsAt")).isEqualTo("2026-10-28T12:00:00Z");
  }

  @Test
  @DisplayName("어드민 봇 추가와 같은 값 검사 — 시작 회차 링크 없음·비공개·작품 없음은 422 와 같은 사유로 던진다")
  void validatesLikeAdminCreate() {
    when(catalogReader.load(7)).thenReturn(Optional.of(FRIEREN));
    assertThatThrownBy(() -> factory.build(slot(71, 72)))
        .isInstanceOf(YrisException.class)
        .satisfies(
            e ->
                assertThat(((YrisException) e).getProperties())
                    .containsEntry("reason", "START_EPISODE_UNLINKED"));

    when(catalogReader.load(7)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> factory.build(slot(70, 72)))
        .isInstanceOf(YrisException.class)
        .satisfies(
            e ->
                assertThat(((YrisException) e).getProperties())
                    .containsEntry("reason", "TITLE_NOT_PUBLISHED"));
  }

  @Test
  @DisplayName("입장 안내 글은 설정값 — 비우면 기본 글")
  void joinNoticeFromProperties() {
    when(catalogReader.load(7)).thenReturn(Optional.of(FRIEREN));
    ScheduleBotSettingsFactory custom =
        new ScheduleBotSettingsFactory(
            catalogReader,
            new CowatchBotSettingsValidator(
                ModerationFixtures.moderator(), ModerationFixtures.forbiddenWords()),
            new CowatchScheduleProperties(null, "  {time} 시작 · {minutes}분 남음 ", null));

    assertThat(custom.build(slot(70, 70)).schedule().joinNoticeText())
        .isEqualTo("{time} 시작 · {minutes}분 남음");
    assertThat(new CowatchScheduleProperties(null, " ", null).joinNoticeText())
        .isEqualTo(CowatchScheduleProperties.DEFAULT_JOIN_NOTICE_TEXT);
  }
}
