package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 쿠팡플레이 다시 수집 — 붙은 작품마다 모은 결과(cowatch-extension#66).
 *
 * @param collected 본문 원문 — 작품 목록
 */
public record RefreshCoupangPlayCommand(
    long cowatchTitleId, JsonNode collected, String extensionVersion, String actorName) {}
