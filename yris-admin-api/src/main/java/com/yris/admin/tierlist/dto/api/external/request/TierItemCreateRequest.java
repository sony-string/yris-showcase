package com.yris.admin.tierlist.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 작품 추가 본문.
 *
 * @param animeId 참조할 가이드 작품 — JSON 원값으로 받아 service가 1 이상 정수인지 본다
 * @param firstAiredYear 첫 방영 연도(1900~2100) — JSON 원값, 선택
 * @param firstAiredQuarter 첫 방영 분기(1~4) — JSON 원값, 선택
 * @param popularity 인기도(0 이상) — JSON 원값, 선택
 */
public record TierItemCreateRequest(
    String title,
    JsonNode animeId,
    JsonNode firstAiredYear,
    JsonNode firstAiredQuarter,
    JsonNode popularity) {}
