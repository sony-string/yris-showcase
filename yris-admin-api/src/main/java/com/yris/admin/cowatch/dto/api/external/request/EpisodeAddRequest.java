package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 회차 직접 추가 본문 {@code {seasonNumber, episodeNumber, runtimeSec, titleKo, titleEn, airDate}}(§3.5).
 * 번호·러닝타임은 필수, 제목·방영일은 없거나 null이어도 된다.
 */
public record EpisodeAddRequest(
    JsonNode seasonNumber,
    JsonNode episodeNumber,
    JsonNode runtimeSec,
    JsonNode titleKo,
    JsonNode titleEn,
    JsonNode airDate) {}
