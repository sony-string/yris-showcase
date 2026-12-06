package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 링크 직접 넣기 본문 {@code {netflixVideoId, ownerNetflixTitleId, extensionVersion}}(§3.6).
 *
 * <p>숫자 칸은 원문 노드로 받는다. {@code ownerNetflixTitleId}는 키가 없거나 null이면 「소속 작품 없음」이다.
 */
public record NetflixLinkRequest(
    JsonNode netflixVideoId, JsonNode ownerNetflixTitleId, String extensionVersion) {}
