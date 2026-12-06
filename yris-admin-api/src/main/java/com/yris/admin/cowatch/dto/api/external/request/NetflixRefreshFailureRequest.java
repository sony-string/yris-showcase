package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 다시 수집 실패 보고 본문 {@code {code, reason, netflixTitleId, extensionVersion}}(§3.6) — 어드민 확장의 수집이 실패하면
 * 화면이 올린다.
 *
 * <p>{@code netflixTitleId}는 원문 노드로 받는다 — 검증과 코드·사유 조합은 service가 진다.
 */
public record NetflixRefreshFailureRequest(
    String code, String reason, JsonNode netflixTitleId, String extensionVersion) {}
