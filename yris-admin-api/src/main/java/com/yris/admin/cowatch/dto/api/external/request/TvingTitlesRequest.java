package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * TVING 미리보기·붙이기 본문 {@code {titles[], extensionVersion}}(SPEC-FDH-409-admin §3.2).
 *
 * <p>{@code titles}는 원문 노드로 받는다 — 숫자로 온 코드를 Jackson이 문자열로 바꾸지 않게, 검증은 service가 진다.
 */
public record TvingTitlesRequest(JsonNode titles, String extensionVersion) {}
