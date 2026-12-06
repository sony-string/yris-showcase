package com.yris.admin.cowatchschedule.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * {@code GET /v1/cowatch-schedule}의 재료 — 이번 주(월 00:00 ~ 다음 월 00:00 KST)의 취소 안 된 편성, 시작 시각 순.
 *
 * @param weekStart 이번 주 월 00:00 KST
 * @param weekEnd 다음 주 월 00:00 KST
 */
public record CowatchScheduleResult(
    Instant weekStart, Instant weekEnd, List<CowatchScheduleSlotResult> slots) {

  public CowatchScheduleResult {
    slots = List.copyOf(slots);
  }
}
