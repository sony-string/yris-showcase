package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/** 디스코드 초대 링크 본문 {@code {inviteUrl}} — 문자열 또는 null. 원문 노드로 받아 숫자·불리언을 400으로 거른다. */
public record DiscordInviteRequest(JsonNode inviteUrl) {}
