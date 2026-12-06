package com.yris.admin.cowatchbot.dto.api.external.response;

/**
 * {@code botServer} 칸 — 봇 서버(감독)에 닿았는가(LD-4).
 *
 * @param instanceId 닿지 못했으면 null
 * @param startedAt ISO 문자열 그대로 — 닿지 못했거나 명령 응답이면 null
 */
public record CowatchBotServerResponse(boolean reachable, String instanceId, String startedAt) {}
