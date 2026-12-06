package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 정기 갱신 켜기·끄기(SD-40).
 *
 * @param autoRefresh 본문 원문 — 불리언이어야 한다. 키가 없으면 null
 */
public record ChangeAutoRefreshCommand(
    long cowatchTitleId, JsonNode autoRefresh, String actorName) {}
