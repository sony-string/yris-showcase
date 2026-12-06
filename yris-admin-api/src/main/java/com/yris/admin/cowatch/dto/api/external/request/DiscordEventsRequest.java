package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 디스코드 편성 이벤트 스위치 본문 {@code {enabled}} — 불리언. 원문 노드로 받아 {@code "yes"}·{@code "true"}를 400으로 거른다.
 */
public record DiscordEventsRequest(JsonNode enabled) {}
