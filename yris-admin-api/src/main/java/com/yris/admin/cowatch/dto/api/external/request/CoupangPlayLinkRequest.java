package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 쿠팡플레이 링크 직접 넣기 본문 {@code {videoId, ownerCoupangPlayTitleId, runtimeSec, extensionVersion}}
 * (cowatch-extension#66).
 *
 * <p>칸은 원문 노드로 받는다. {@code ownerCoupangPlayTitleId}는 키가 없거나 null이면 「소속 작품 없음」이다. 쿠팡플레이는 구간이 없어 구간
 * 칸을 받지 않는다.
 */
public record CoupangPlayLinkRequest(
    JsonNode videoId,
    JsonNode ownerCoupangPlayTitleId,
    JsonNode runtimeSec,
    String extensionVersion) {}
