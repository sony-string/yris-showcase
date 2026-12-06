package com.yris.cowatch.schedule.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 편성표의 한 주 — 월 00:00 KST 경계. 서버 시계는 UTC라 경계가 일요일 15:00 UTC다. */
class ScheduleWeekTest {

  /** 2026-10-26(월) 00:00 KST. */
  private static final Instant MONDAY = Instant.parse("2026-10-25T15:00:00Z");

  /** 2026-11-02(월) 00:00 KST. */
  private static final Instant NEXT_MONDAY = Instant.parse("2026-11-01T15:00:00Z");

  private static Instant kst(String localDateTime) {
    return OffsetDateTime.parse(localDateTime + "+09:00").toInstant();
  }

  @Test
  @DisplayName("주 중간(수 21:00 KST)의 주는 그 주 월 00:00 KST부터 다음 월 00:00 KST까지다")
  void midWeekBelongsToItsMonday() {
    ScheduleWeek week = ScheduleWeek.of(kst("2026-10-28T21:00:00"));

    assertThat(week.start()).isEqualTo(MONDAY);
    assertThat(week.end()).isEqualTo(NEXT_MONDAY);
  }

  @Test
  @DisplayName("일요일 23:59:59 KST는 앞 주에 든다 — UTC로는 이미 일요일 14:59:59다")
  void sundayLastSecondBelongsToPreviousWeek() {
    Instant lastSecond = kst("2026-11-01T23:59:59.999999999");

    ScheduleWeek week = ScheduleWeek.of(lastSecond);

    assertThat(week.start()).isEqualTo(MONDAY);
    assertThat(week.contains(lastSecond)).isTrue();
  }

  @Test
  @DisplayName("월요일 00:00:00 KST부터 새 주다 — 앞 주의 끝과 같은 시각이고 앞 주에는 들지 않는다")
  void mondayMidnightStartsNewWeek() {
    ScheduleWeek week = ScheduleWeek.of(kst("2026-11-02T00:00:00"));

    assertThat(week.start()).isEqualTo(NEXT_MONDAY);
    assertThat(week.end()).isEqualTo(Instant.parse("2026-11-08T15:00:00Z"));
    assertThat(ScheduleWeek.of(MONDAY).contains(NEXT_MONDAY)).as("반열린 구간").isFalse();
  }

  @Test
  @DisplayName("월요일 새벽(UTC로는 일요일)도 그 월요일의 주다")
  void mondayEarlyMorningKstIsSundayUtc() {
    Instant mondayMorning = kst("2026-11-02T08:59:00");

    assertThat(mondayMorning.toString()).startsWith("2026-11-01T23:59");
    assertThat(ScheduleWeek.of(mondayMorning).start()).isEqualTo(NEXT_MONDAY);
  }
}
