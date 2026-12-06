package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 편성표의 한 주 — 월 00:00 KST ~ 다음 월 00:00 KST(반열린 구간). */
class ScheduleWeekTest {

  /** 2026-10-26(월) 00:00 KST. */
  private static final Instant MONDAY = Instant.parse("2026-10-25T15:00:00Z");

  private static final Instant NEXT_MONDAY = Instant.parse("2026-11-01T15:00:00Z");

  @Test
  @DisplayName("주 안의 아무 시각이든 그 주 월 00:00 KST ~ 다음 월 00:00 KST")
  void midWeek() {
    ScheduleWeek week = ScheduleWeek.of(Instant.parse("2026-10-28T12:00:00Z"));

    assertThat(week.start()).isEqualTo(MONDAY);
    assertThat(week.end()).isEqualTo(NEXT_MONDAY);
  }

  @Test
  @DisplayName("월 00:00:00 KST 정각부터 새 주, 일 23:59:59 KST 는 앞 주")
  void edges() {
    assertThat(ScheduleWeek.of(MONDAY).start()).isEqualTo(MONDAY);
    assertThat(ScheduleWeek.of(NEXT_MONDAY.minusSeconds(1)).start()).isEqualTo(MONDAY);
    assertThat(ScheduleWeek.of(NEXT_MONDAY).start()).isEqualTo(NEXT_MONDAY);
    // UTC 로는 일요일 15:00 이 KST 월요일 00:00 이다 — UTC 요일로 세면 하루 어긋난다.
    assertThat(ScheduleWeek.of(Instant.parse("2026-10-25T14:59:59Z")).start())
        .isEqualTo(Instant.parse("2026-10-18T15:00:00Z"));
  }

  @Test
  @DisplayName("contains — 시작은 들고 끝은 들지 않는다")
  void halfOpen() {
    ScheduleWeek week = ScheduleWeek.of(MONDAY);

    assertThat(week.contains(MONDAY)).isTrue();
    assertThat(week.contains(NEXT_MONDAY.minusNanos(1))).isTrue();
    assertThat(week.contains(NEXT_MONDAY)).isFalse();
    assertThat(week.contains(MONDAY.minusNanos(1))).isFalse();
  }
}
