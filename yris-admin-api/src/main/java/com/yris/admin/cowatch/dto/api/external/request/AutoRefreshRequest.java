package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/** 정기 갱신 본문 {@code {autoRefresh}} — 불리언. 원문 노드로 받아 {@code "true"}·{@code 1}을 400으로 거른다. */
public record AutoRefreshRequest(JsonNode autoRefresh) {}
