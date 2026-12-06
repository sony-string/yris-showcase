package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 번호 고치기 본문 {@code {seasonNumber, episodeNumber}} — 둘 다 1 이상 정수, 또는 둘 다 null(자동 번호로 되돌리기).
 *
 * <p>원문 노드로 받는다 — 소수·문자열을 정수 변환에 맡기지 않고 400으로 거른다(§8).
 */
public record EpisodeNumberRequest(JsonNode seasonNumber, JsonNode episodeNumber) {}
