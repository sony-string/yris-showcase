package com.yris.admin.cowatchschedule.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * {@code GET /v1/cowatch-schedule} 200 — 이번 주(월 00:00 ~ 다음 월 00:00 KST) 편성표. 칸 이름·순서는 어드민 웹과 맞춘 고정
 * 계약이다. 시각은 ISO-8601 UTC({@code Z}).
 */
public record CowatchScheduleResponse(
    Instant weekStart, Instant weekEnd, List<CowatchScheduleSlotResponse> slots) {}
