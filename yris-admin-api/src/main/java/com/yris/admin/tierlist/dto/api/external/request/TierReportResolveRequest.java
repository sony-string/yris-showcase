package com.yris.admin.tierlist.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 신고 처리 본문.
 *
 * @param commentId JSON 원값으로 받아 service가 1 이상 정수인지 본다
 * @param action {@code DISMISS}·{@code DELETE_COMMENT}
 */
public record TierReportResolveRequest(JsonNode commentId, String action) {}
