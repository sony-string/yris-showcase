package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.cowatchbot.service.CatalogTitle;
import com.yris.admin.cowatchbot.service.CatalogTitle.CatalogEpisode;
import com.yris.admin.cowatchbot.service.CowatchBotSettingsValidator;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 편성 봇 방 제목 — {@code [HH:mm 편성] {작품} {회차 범위}}, 상한 50자(코드 포인트). */
class ScheduleRoomTitleTest {

  /** 2026-10-28 21:00 KST. */
  private static final Instant NINE_PM_KST = Instant.parse("2026-10-28T12:00:00Z");

  /** 진격의 거인 — S1 1·2·12화(1·2·12), S2 1·3화(21·23). */
  private static final CatalogTitle TITAN =
      new CatalogTitle(
          3,
          "진격의 거인",
          true,
          List.of(
              episode(1, 1, 1),
              episode(2, 1, 2),
              episode(12, 1, 12),
              episode(21, 2, 1),
              episode(23, 2, 3)));

  private static CatalogEpisode episode(long id, int season, int number) {
    return new CatalogEpisode(id, season, number, "회차", 80_000L + id, 1440);
  }

  private static int length(String text) {
    return text.codePointCount(0, text.length());
  }

  @Test
  @DisplayName("같은 시즌 — [21:00 편성] 진격의 거인 1~2화 (시각은 시작 시각의 KST)")
  void sameSeason() {
    assertThat(ScheduleRoomTitle.of(NINE_PM_KST, TITAN, 1, 2)).isEqualTo("[21:00 편성] 진격의 거인 1~2화");
  }

  @Test
  @DisplayName("한 화 — 3화 꼴")
  void singleEpisode() {
    assertThat(ScheduleRoomTitle.rangeLabel(TITAN, 23, 23)).isEqualTo("3화");
    assertThat(ScheduleRoomTitle.of(NINE_PM_KST, TITAN, 12, 12)).isEqualTo("[21:00 편성] 진격의 거인 12화");
  }

  @Test
  @DisplayName("시즌이 다르면 — 1기 12화~2기 3화")
  void crossSeason() {
    assertThat(ScheduleRoomTitle.rangeLabel(TITAN, 12, 23)).isEqualTo("1기 12화~2기 3화");
    assertThat(ScheduleRoomTitle.of(NINE_PM_KST, TITAN, 12, 23))
        .isEqualTo("[21:00 편성] 진격의 거인 1기 12화~2기 3화");
  }

  @Test
  @DisplayName("자정 넘김 — UTC 15:30 은 00:30 KST, 분은 두 자리")
  void kstMidnight() {
    assertThat(ScheduleRoomTitle.of(Instant.parse("2026-10-28T15:30:00Z"), TITAN, 1, 1))
        .startsWith("[00:30 편성] ");
  }

  @Test
  @DisplayName("50자를 넘으면 작품 제목 끝을 …로 줄이고 시각 머리와 회차 범위는 둔다 — 정확히 50자")
  void truncatesTitleOnly() {
    String longName = "가".repeat(60);
    CatalogTitle title = new CatalogTitle(3, longName, true, TITAN.episodes());

    String roomTitle = ScheduleRoomTitle.of(NINE_PM_KST, title, 12, 23);

    assertThat(length(roomTitle)).isEqualTo(CowatchBotSettingsValidator.TITLE_MAX_LENGTH);
    assertThat(roomTitle).startsWith("[21:00 편성] 가").endsWith("가… 1기 12화~2기 3화");
  }

  @Test
  @DisplayName("코드 포인트로 센다 — 이모지 제목도 50자 안, 서로게이트를 반으로 자르지 않는다")
  void countsCodePoints() {
    CatalogTitle title = new CatalogTitle(3, "🎬".repeat(60), true, TITAN.episodes());

    String roomTitle = ScheduleRoomTitle.of(NINE_PM_KST, title, 1, 2);

    assertThat(length(roomTitle)).isEqualTo(CowatchBotSettingsValidator.TITLE_MAX_LENGTH);
    assertThat(roomTitle).endsWith("🎬… 1~2화");
  }

  @Test
  @DisplayName("딱 50자면 줄이지 않는다")
  void exactLimitKept() {
    // "[21:00 편성]"(10) + " " + 이름 + " " + "1~2화"(4) = 50 → 이름 34자
    CatalogTitle title = new CatalogTitle(3, "나".repeat(34), true, TITAN.episodes());

    String roomTitle = ScheduleRoomTitle.of(NINE_PM_KST, title, 1, 2);

    assertThat(length(roomTitle)).isEqualTo(50);
    assertThat(roomTitle).doesNotContain(ScheduleRoomTitle.ELLIPSIS);
  }

  @Test
  @DisplayName("한국어 제목이 없거나 작품·회차를 못 읽으면 그 조각을 뺀다")
  void missingParts() {
    CatalogTitle untitled = new CatalogTitle(3, null, true, TITAN.episodes());
    assertThat(ScheduleRoomTitle.of(NINE_PM_KST, untitled, 1, 2)).isEqualTo("[21:00 편성] 1~2화");
    assertThat(ScheduleRoomTitle.of(NINE_PM_KST, TITAN, 1, 999)).isEqualTo("[21:00 편성] 진격의 거인");
    assertThat(ScheduleRoomTitle.of(NINE_PM_KST, null, 1, 2)).isEqualTo("[21:00 편성]");
  }
}
