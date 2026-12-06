package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 디스코드 초대 링크 바꾸기.
 *
 * @param inviteUrl 본문 원문 — 문자열 또는 JSON null이어야 한다. 키가 없으면 null
 */
public record ChangeDiscordInviteCommand(JsonNode inviteUrl) {}
