package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * TVING 다시 수집 실패 보고 본문 {@code {code, reason, tvingTitleId, extensionVersion}}(SPEC-FDH-409-admin
 * §3.2).
 *
 * <p>{@code tvingTitleId}는 원문 노드로 받는다 — 검증과 코드·사유 조합은 service가 진다.
 */
public record TvingRefreshFailureRequest(
    String code, String reason, JsonNode tvingTitleId, String extensionVersion) {}
