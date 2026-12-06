package com.yris.cowatch.schedule.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 이번 주 편성표.
 *
 * @param weekStart 이번 주 월 00:00 KST(UTC로 싣는다)
 * @param weekEnd 다음 주 월 00:00 KST
 * @param slots 시작 시각 순
 */
public record ScheduleResponse(
    Instant weekStart, Instant weekEnd, List<ScheduleSlotResponse> slots) {}
