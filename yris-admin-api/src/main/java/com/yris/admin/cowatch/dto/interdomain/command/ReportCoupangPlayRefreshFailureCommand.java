package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 쿠팡플레이 다시 수집 실패 보고 — 어드민 확장의 수집이 실패하면 화면이 올린다(cowatch-extension#66).
 *
 * @param reason {@code coupang-play-input-rejected}일 때만 {@code NOT_FOUND}
 * @param coupangPlayTitleId 본문 원문 — {@code collect-timeout}이 아니면 필수
 */
public record ReportCoupangPlayRefreshFailureCommand(
    long cowatchTitleId,
    String code,
    String reason,
    JsonNode coupangPlayTitleId,
    String extensionVersion,
    String actorName) {}
