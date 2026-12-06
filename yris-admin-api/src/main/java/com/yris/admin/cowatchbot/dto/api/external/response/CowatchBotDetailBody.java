package com.yris.admin.cowatchbot.dto.api.external.response;

/**
 * 상세 응답 본문 — 봇 서버에 닿았으면 {@link CowatchBotDetailResponse}, 아니면 {@code botServer} 하나뿐인 {@link
 * CowatchBotServerOnlyResponse}(ARCH-FDH-307 §5 ①).
 */
public sealed interface CowatchBotDetailBody
    permits CowatchBotDetailResponse, CowatchBotServerOnlyResponse {}
