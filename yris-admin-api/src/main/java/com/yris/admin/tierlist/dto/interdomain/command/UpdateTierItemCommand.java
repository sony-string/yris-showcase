package com.yris.admin.tierlist.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 작품 고치기 — 온 칸만 바꾼다.
 *
 * @param title 없으면 null
 * @param status {@code ACTIVE}·{@code ARCHIVED} 중 하나, 없으면 null
 * @param firstAiredYear 첫 방영 연도 — JSON 원값, 없으면 null
 * @param firstAiredQuarter 첫 방영 분기 — JSON 원값, 없으면 null
 * @param popularity 인기도 — JSON 원값, 없으면 null
 * @param actorName 세션에서 온 어드민
 */
public record UpdateTierItemCommand(
    long itemId,
    String title,
    String status,
    JsonNode firstAiredYear,
    JsonNode firstAiredQuarter,
    JsonNode popularity,
    String actorName) {}
