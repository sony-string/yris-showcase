package com.yris.cowatch.schedule.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 이번 주 편성표.
 *
 * @param weekStart 이번 주 월 00:00 KST
 * @param weekEnd 다음 주 월 00:00 KST
 * @param slots 시작 시각 순 — 이번 주에 시작한 편성과, 지난 주에 시작해 아직 안 끝난 편성
 */
public record ScheduleResult(Instant weekStart, Instant weekEnd, List<ScheduleSlotResult> slots) {

  public ScheduleResult {
    slots = List.copyOf(slots);
  }
}
