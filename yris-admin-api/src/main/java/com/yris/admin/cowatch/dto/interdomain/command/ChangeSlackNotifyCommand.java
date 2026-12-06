package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 같이보기 Slack 알림 스위치 하나 켜기·끄기.
 *
 * @param enabled 본문 원문 — 불리언이어야 한다. 키가 없으면 null
 */
public record ChangeSlackNotifyCommand(JsonNode enabled) {}
