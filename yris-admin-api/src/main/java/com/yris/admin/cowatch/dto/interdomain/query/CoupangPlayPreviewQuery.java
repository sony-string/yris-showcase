package com.yris.admin.cowatch.dto.interdomain.query;

import tools.jackson.databind.JsonNode;

/**
 * 쿠팡플레이 미리보기 — 쓰지 않는다. 본문은 붙이기와 같다(cowatch-extension#66).
 *
 * @param titles 본문 원문
 */
public record CoupangPlayPreviewQuery(
    long cowatchTitleId, JsonNode titles, String extensionVersion) {}
