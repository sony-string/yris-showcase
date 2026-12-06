package com.yris.admin.cowatchbot.dto.api.external.response;

import java.util.List;

/**
 * {@code GET /v1/cowatch-bot-accounts} 200 — 감독에 닿지 못해도 200 이고 {@code botServer.reachable}이 false
 * 다.
 */
public record CowatchBotAccountListResponse(
    CowatchBotServerResponse botServer, List<CowatchBotAccountResponse> items) {}
