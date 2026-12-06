package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 쿠팡플레이 미리보기·붙이기 본문 {@code {titles[], extensionVersion}}(cowatch-extension#66, TVING {@link
 * TvingTitlesRequest}와 같은 꼴).
 *
 * <p>{@code titles}는 원문 노드로 받는다 — 작품마다 {@code {collected, startCowatchEpisodeId}}. 판 칸은 없다. 검증은
 * service가 진다.
 */
public record CoupangPlayTitlesRequest(JsonNode titles, String extensionVersion) {}
