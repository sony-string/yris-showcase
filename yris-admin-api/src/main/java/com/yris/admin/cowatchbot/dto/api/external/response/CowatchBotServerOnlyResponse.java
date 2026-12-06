package com.yris.admin.cowatchbot.dto.api.external.response;

/** 봇 서버에 닿지 못한 상세 — 본문 키는 {@code botServer} 하나(LD-4). */
public record CowatchBotServerOnlyResponse(CowatchBotServerResponse botServer)
    implements CowatchBotDetailBody {}
