package com.yris.admin.cowatchbot.dto.interdomain.query;

/**
 * 최근 기록 — 경로 {@code botId} 원문(검사는 서비스).
 *
 * @param botId UUID 정식 표기여야 한다(대소문자 무관)
 */
public record CowatchBotEventsQuery(String botId) {}
