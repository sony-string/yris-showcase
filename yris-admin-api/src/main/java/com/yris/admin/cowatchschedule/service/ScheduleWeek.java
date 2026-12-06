package com.yris.admin.cowatchschedule.service;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;

/**
 * 편성표의 한 주 — 월요일 00:00 KST부터 다음 월요일 00:00 KST 직전까지(반열린 구간). cowatch-api {@code ScheduleWeek}와 같은
 * 규칙이다.
 *
 * <p>서버 시계는 UTC라 한국 시각으로 바꿔 요일을 센다. 한국은 서머타임이 없어 한 주는 늘 7일이다.
 *
 * @param start 이번 주 월 00:00 KST
 * @param end 다음 주 월 00:00 KST
 */
record ScheduleWeek(Instant start, Instant end) {

  static final ZoneId KST = ZoneId.of("Asia/Seoul");

  private static final Duration LENGTH = Duration.ofDays(7);

  /** 그 시각이 속한 주 — 일요일 23:59:59 KST는 앞 주, 월요일 00:00:00 KST부터 새 주다. */
  static ScheduleWeek of(Instant at) {
    LocalDate monday =
        at.atZone(KST).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    Instant start = monday.atStartOfDay(KST).toInstant();
    return new ScheduleWeek(start, start.plus(LENGTH));
  }

  /** 이 주 안의 시각인지 — 시작은 들고 끝은 들지 않는다. */
  boolean contains(Instant at) {
    return !at.isBefore(start) && at.isBefore(end);
  }
}
