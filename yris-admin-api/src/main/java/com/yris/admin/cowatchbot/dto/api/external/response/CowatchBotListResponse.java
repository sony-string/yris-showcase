package com.yris.admin.cowatchbot.dto.api.external.response;

import java.util.List;

/**
 * {@code GET /v1/cowatch-bots} 200.
 *
 * @param runningCount {@code OPENING}·{@code RUNNING} 수 — 봇 서버에 닿지 못했으면 null
 */
public record CowatchBotListResponse(
    CowatchBotServerResponse botServer,
    Integer runningCount,
    List<CowatchBotSummaryResponse> items) {}
