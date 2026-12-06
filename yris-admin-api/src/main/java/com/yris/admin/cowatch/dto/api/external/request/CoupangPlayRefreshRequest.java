package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/** 쿠팡플레이 다시 수집 본문 {@code {collected[], extensionVersion}}(cowatch-extension#66). 원문 노드로 받는다. */
public record CoupangPlayRefreshRequest(JsonNode collected, String extensionVersion) {}
