package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/** TVING 다시 수집 본문 {@code {collected[], extensionVersion}}(SPEC-FDH-409-admin §3.2). 원문 노드로 받는다. */
public record TvingRefreshRequest(JsonNode collected, String extensionVersion) {}
