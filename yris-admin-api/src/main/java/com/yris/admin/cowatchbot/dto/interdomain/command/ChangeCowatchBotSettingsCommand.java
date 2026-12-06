package com.yris.admin.cowatchbot.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 설정 바꾸기 — 경로 {@code botId} 원문, 설정·{@code applyMode} 원문(JSON 그대로), 세션의 어드민 이름.
 *
 * @param applyMode 없음·null 이면 null
 */
public record ChangeCowatchBotSettingsCommand(
    String botId, JsonNode settings, JsonNode applyMode, String actorName) {}
