package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 쿠팡플레이 다시 수집 실패 보고 본문 {@code {code, reason, coupangPlayTitleId,
 * extensionVersion}}(cowatch-extension#66).
 *
 * <p>{@code coupangPlayTitleId}는 원문 노드로 받는다 — 검증과 코드·사유 조합은 service가 진다.
 */
public record CoupangPlayRefreshFailureRequest(
    String code, String reason, JsonNode coupangPlayTitleId, String extensionVersion) {}
