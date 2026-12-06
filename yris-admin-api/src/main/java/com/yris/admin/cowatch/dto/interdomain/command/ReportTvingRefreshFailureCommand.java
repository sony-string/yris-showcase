package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * TVING 다시 수집 실패 보고(T5) — 어드민 확장의 수집이 실패하면 화면이 올린다.
 *
 * @param reason {@code tving-input-rejected}일 때만 {@code NOT_FOUND}
 * @param tvingTitleId 본문 원문 — {@code collect-timeout}이 아니면 필수
 */
public record ReportTvingRefreshFailureCommand(
    long cowatchTitleId,
    String code,
    String reason,
    JsonNode tvingTitleId,
    String extensionVersion,
    String actorName) {}
