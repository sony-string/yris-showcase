package com.yris.admin.tierlist.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 작품 추가.
 *
 * @param animeId 참조할 가이드 작품 — JSON 원값 그대로 넘겨 service가 1 이상 정수인지 본다. 없으면 null
 * @param firstAiredYear 첫 방영 연도 — JSON 원값, 없으면 null
 * @param firstAiredQuarter 첫 방영 분기 — JSON 원값, 없으면 null
 * @param popularity 인기도 — JSON 원값, 없으면 null
 * @param actorName 세션에서 온 어드민
 */
public record CreateTierItemCommand(
    String title,
    JsonNode animeId,
    JsonNode firstAiredYear,
    JsonNode firstAiredQuarter,
    JsonNode popularity,
    String actorName) {}
