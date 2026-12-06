package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 디스코드 편성 이벤트 스위치 켜기·끄기.
 *
 * @param enabled 본문 원문 — 불리언이어야 한다. 키가 없으면 null
 */
public record ChangeDiscordEventsCommand(JsonNode enabled) {}
