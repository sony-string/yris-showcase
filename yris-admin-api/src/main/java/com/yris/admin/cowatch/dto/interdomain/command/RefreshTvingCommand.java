package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * TVING 다시 수집(T4) — 붙은 작품마다 모은 결과.
 *
 * @param collected 본문 원문 — 작품 목록
 */
public record RefreshTvingCommand(
    long cowatchTitleId, JsonNode collected, String extensionVersion, String actorName) {}
