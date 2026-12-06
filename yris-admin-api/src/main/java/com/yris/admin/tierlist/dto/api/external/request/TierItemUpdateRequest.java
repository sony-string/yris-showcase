package com.yris.admin.tierlist.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 작품 고치기 본문 — 온 칸만 바꾼다. {@code status}는 {@code ACTIVE}·{@code ARCHIVED}. JSON null은 안 온 것과 같다.
 *
 * @param firstAiredYear 첫 방영 연도(1900~2100) — JSON 원값
 * @param firstAiredQuarter 첫 방영 분기(1~4) — JSON 원값
 * @param popularity 인기도(0 이상) — JSON 원값
 */
public record TierItemUpdateRequest(
    String title,
    String status,
    JsonNode firstAiredYear,
    JsonNode firstAiredQuarter,
    JsonNode popularity) {}
