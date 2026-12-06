package com.yris.admin.banner.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/** 같이보기 섹션 스위치 {@code {enabled}} — 원문 노드로 받아 {@code "true"} 같은 문자열을 400으로 거른다. */
public record MainBannerSpotlightRequest(JsonNode enabled) {}
