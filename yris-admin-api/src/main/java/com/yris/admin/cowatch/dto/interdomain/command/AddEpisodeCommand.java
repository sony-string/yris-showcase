package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 회차 직접 추가(#31). 칸은 본문 원문이다 — 검증은 흐름이 한다(§3.5).
 *
 * @param titleKo 없거나 null이면 제목 없음
 * @param airDate 없거나 null이면 방영일 없음, 있으면 {@code YYYY-MM-DD}
 */
public record AddEpisodeCommand(
    long cowatchTitleId,
    JsonNode seasonNumber,
    JsonNode episodeNumber,
    JsonNode runtimeSec,
    JsonNode titleKo,
    JsonNode titleEn,
    JsonNode airDate,
    String actorName) {}
