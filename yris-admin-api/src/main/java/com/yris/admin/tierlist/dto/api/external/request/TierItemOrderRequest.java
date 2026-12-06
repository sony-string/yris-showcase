package com.yris.admin.tierlist.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 순서 저장 본문.
 *
 * @param itemIds DELETED 아닌 작품 전부의 새 순서 — JSON 원값으로 받아 service가 정수 배열인지 본다
 */
public record TierItemOrderRequest(JsonNode itemIds) {}
