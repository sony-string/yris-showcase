package com.yris.admin.cowatchbot.dto.interdomain.query;

/**
 * 상세 — 경로 {@code botId} 원문(검사는 서비스).
 *
 * @param botId UUID 정식 표기여야 한다(대소문자 무관)
 */
public record CowatchBotDetailQuery(String botId) {}
