package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 다시 수집 본문 {@code {collected[], manualChecks[], extensionVersion}}(§3.5) — 붙은 작품마다 모은 결과와 직접 링크 확인
 * 답.
 *
 * <p>두 배열은 원문 노드로 받는다 — 검증은 service가 진다.
 */
public record NetflixRefreshRequest(
    JsonNode collected, JsonNode manualChecks, String extensionVersion) {}
