package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 작품 추가.
 *
 * @param tmdbId 본문 원문 — 1 이상 정수인지는 service가 본다. 키가 없으면 null
 * @param kind 본문 원문 — {@code TV}·{@code MOVIE}인지는 service가 본다. 키가 없거나 JSON null이면 {@code TV}(SD-32)
 * @param actorName 세션 계정
 */
public record CreateCowatchTitleCommand(JsonNode tmdbId, JsonNode kind, String actorName) {}
