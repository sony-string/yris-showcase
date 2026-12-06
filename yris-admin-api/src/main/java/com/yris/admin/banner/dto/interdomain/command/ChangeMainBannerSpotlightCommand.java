package com.yris.admin.banner.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 같이보기 섹션 스위치 켜기·끄기.
 *
 * @param enabled 본문 원문 — 불리언이어야 한다. 키가 없으면 null
 */
public record ChangeMainBannerSpotlightCommand(JsonNode enabled, String actorName) {}
